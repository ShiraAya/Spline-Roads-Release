package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** The same fixture runs against unmodified freeform9 and the repair. All
 * timings call the production inspect/accept/build queue on a real Forge level.
 * Queue calls are driven synchronously, not presented as 20 Hz waiting time. */
@GameTestHolder("sr_freeform10_pipeline") @PrefixGameTestTemplate(false)
public final class Freeform10PipelineWorldTests {
    private static final int WARMUPS=1,SAMPLES=Math.max(1,Integer.getInteger("sr.pipeline.samples",3));
    private static final long PHASE_LIMIT=240_000_000_000L;
    private static final TicketType<UUID> TICKET=TicketType.create("sr_pipeline_timing",UUID::compareTo);

    @GameTest(template="flat_plot",batch="pipeline_timing",timeoutTicks=200000)
    public static void realInspectionAndBuildOfOrdinaryRoadAndSpui(GameTestHelper helper)throws Exception{
        try(var run=new Run(helper)){
            run.scene(false);run.rejectUnrelatedCrossing();run.rejectChangedTerrainAfterInspection();run.scene(true);
        }
        helper.succeed();
        System.out.println("FREEFORM10_PIPELINE_PASS variant="+System.getenv().getOrDefault("SR_TIMING_VARIANT","unspecified")
                +" scenes=ordinary4,spui warmups="+WARMUPS+" measuredInspectionsPerScene="+SAMPLES
                +" actualBuilds=2 safetyChecks=2 graphTerrainAndSaveVerified=true");
    }

    private static final class Client extends Connection {
        long request;CompoundTag complete;int reports;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket frame)||!frame.getIdentifier().toString().equals("splineroads:editor"))return;
            var data=frame.getData();
            try{
                require(data.readVarInt()==1,"unexpected editor packet kind");var reply=data.readNbt();
                if(reply==null||!reply.getBoolean("InspectionUpdate")||reply.getLong("Request")!=request)return;
                if(reply.contains("IssueAt"))reports++;
                reports+=reply.getList("Issues",Tag.TAG_COMPOUND).size();
                require(!reply.getBoolean("InspectionInvalid"),"inspection became invalid: "+reply);
                if(reply.getBoolean("InspectionComplete"))complete=reply.copy();
            }finally{data.release();}
        }
        void begin(CompoundTag request){this.request= request.getLong("Request");complete=null;reports=0;}
    }

    private record Sample(double planMs,double inspectWorkMs,double inspectWallMs,double inspectMaxMs,int inspectCalls,int sections,int deltas){}
    private record Measured(long work,long wall,long max,int calls,int coldChunks){}
    private record Receipt(long revision,Map<Long,Long> chunks,List<SpatialRoads.Geometry> geometry){}
    private record BuildBatch(int first,int count,int reuses,boolean firstTerrainChanged){}

    private static final class Run implements AutoCloseable {
        final GameTestHelper helper;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        final Client client=new Client();final ServerGamePacketListenerImpl priorConnection;
        final Map<UUID,ServerPlayer> players;final ServerPlayer priorPlayer;
        final Point3 origin;final Set<Long> held=new LinkedHashSet<>();final Map<BlockPos,TerrainEdits.State> sentinels=new LinkedHashMap<>();
        final String variant=System.getenv().getOrDefault("SR_TIMING_VARIANT","unspecified");
        long requestNumber;ConstructionJobs.Job active;boolean closed;

        @SuppressWarnings("unchecked")
        Run(GameTestHelper helper)throws Exception{
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var at=helper.absolutePos(BlockPos.ZERO).offset(62000,0,58000);
            origin=new Point3(at.getX()+.25,level.getMinBuildHeight()+4.25,at.getZ()+.25);
            player=FakePlayerFactory.get(level,new GameProfile(new UUID(61210,9051),"SRPipelineTiming"));
            player.setGameMode(GameType.CREATIVE);player.moveTo(origin.x()+40,origin.y()+24,origin.z()+32);
            Field field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
            players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());priorPlayer=players.put(player.getUUID(),player);
            priorConnection=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
            TerrainJournal.finishQueued(level);
        }

        void scene(boolean spui)throws Exception{
            String name=spui?"spui":"ordinary4";var center=spui?origin.add(new Point3(1600,0,1600)):origin;
            player.moveTo(center.x()+40,center.y()+24,center.z()+32);
            var seed=proposal(spui,center,new CompoundTag());hold(seed.after(),2);
            if(!spui){
                // Three real removable blocks make preview atomicity and the
                // eventual cut transaction observable, beyond empty flat air.
                for(int x:new int[]{40,120,200}){
                    var pos=BlockPos.containing(center.add(new Point3(x,2,0)).x(),center.y()+2,center.z());
                    level.setBlock(pos,Blocks.STONE.defaultBlockState(),3);sentinels.put(pos,TerrainEdits.State.raw(level,pos));
                }
            }
            var original=roads(store);long revision=store.graph.revision();var samples=new ArrayList<Sample>();
            System.out.println("PIPELINE_SCENE variant="+variant+" name="+name+" warmups="+WARMUPS+" samples="+SAMPLES+" scheduler=production-jobs.tick queueCallsAreNot20HzTime=true chunkIO=preloaded");
            for(int iteration=0;iteration<WARMUPS+SAMPLES;iteration++){
                var request=new CompoundTag();request.putLong("Request",++requestNumber);
                long start=System.nanoTime();var change=proposal(spui,center,request);long plan=System.nanoTime()-start;
                require(roads(store).equals(original)&&store.graph.revision()==revision,"geometry planning changed live graph");
                var watched=watchAllHeld();var reply=new CompoundTag();client.begin(request);
                start=System.nanoTime();store.jobs.inspect(player,store,change,request,reply);long enqueue=System.nanoTime()-start;
                require(reply.hasUUID("Inspection"),"inspect did not return a real inspection ID");
                active=inspectionJob(reply.getUUID("Inspection"));
                var measured=drainInspection(iteration<WARMUPS);
                require(client.complete!=null&&client.complete.getBoolean("Clear")&&client.reports==0,"valid "+name+" inspection failed: "+client.complete);
                require(active.phase==ConstructionJobs.Phase.REVIEW&&active.applied==0,"inspection started building before acceptance");
                require(roads(store).equals(original)&&store.graph.revision()==revision,"inspection changed live graph");
                require(ContinuousCollision.current(level,watched),"inspection changed live terrain in its loaded footprint");
                for(var delta:active.deltas())require(TerrainEdits.State.at(level,delta.pos()).equals(delta.before()),"inspection wrote a planned terrain delta before acceptance: "+delta.pos());
                if(!spui)for(var sentinel:sentinels.entrySet())require(TerrainEdits.State.raw(level,sentinel.getKey()).equals(sentinel.getValue()),"inspection removed a sentinel before acceptance");
                if(iteration>=WARMUPS)require(measured.coldChunks()==0,"measured inspection performed cold chunk loading");
                var sample=new Sample(plan/1e6,(measured.work()+enqueue)/1e6,(measured.wall()+enqueue)/1e6,measured.max()/1e6,measured.calls(),active.sections.size(),active.deltas().size());
                if(iteration>=WARMUPS)samples.add(sample);
                System.out.printf(Locale.ROOT,"PIPELINE_SAMPLE variant=%s name=%s sample=%d warmup=%s planMs=%.3f inspectWorkMs=%.3f inspectWallMs=%.3f inspectQueueMaxMs=%.3f inspectQueueCalls=%d sections=%d deltas=%d coldChunks=%d graphUnchanged=true terrainUnchanged=true%n",
                        variant,name,iteration,iteration<WARMUPS,sample.planMs(),sample.inspectWorkMs(),sample.inspectWallMs(),sample.inspectMaxMs(),sample.inspectCalls(),sample.sections(),sample.deltas(),measured.coldChunks());
                if(iteration+1<WARMUPS+SAMPLES){store.jobs.dropInspection(player);active=null;}
            }
            summarize(name,samples);
            commit(name,original,revision);
        }

        EditHistory.Change proposal(boolean spui,Point3 center,CompoundTag request){
            if(spui){
                request.putString("Style","SPUI");request.putBoolean("Place",true);request.put("Center",GraphStorage.point(center));
                request.putBoolean("Mirror",false);request.putInt("Angle",0);
                var options=InterchangeLayout.MainRoadOptions.defaults(InterchangeLayout.Style.SPUI)
                        .with("main_1",new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,false));
                InterchangeOptions.writeRoads(request,InterchangeLayout.Style.SPUI,options);
                return InterchangeEditor.plan(player,store,request);
            }
            request.putString("Op","pipelineOrdinary");
            var profile=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
            var road=road(center,center.add(new Point3(240,0,0)),profile);
            return new EditHistory.Change(UUID.randomUUID(),List.of(),RoadJunctions.workSections(road,64));
        }

        Measured drainInspection(boolean allowCold)throws Exception{
            long start=System.nanoTime(),work=0,max=0;int calls=0,cold=0;
            while(client.complete==null){
                require(System.nanoTime()-start<PHASE_LIMIT,"inspection exceeded its real-time budget");
                cold+=loadNeeded(allowCold);
                long mark=System.nanoTime();store.jobs.tick(level,store);long used=System.nanoTime()-mark;
                work+=used;max=Math.max(max,used);calls++;
                require(active.phase==ConstructionJobs.Phase.PLAN||active.phase==ConstructionJobs.Phase.REVIEW,"unexpected inspection phase "+active.phase);
            }
            return new Measured(work,System.nanoTime()-start,max,calls,cold);
        }

        int loadNeeded(boolean allowCold){
            int loaded=0;if(active==null||active.needed==null)return 0;
            for(long key:List.copyOf(active.needed)){
                var chunk=new ChunkPos(key);
                if(level.getChunkSource().getChunkNow(chunk.x,chunk.z)!=null)continue;
                require(allowCold,"timed queue requested an unloaded chunk "+chunk);
                holdChunk(key);level.getChunk(chunk.x,chunk.z);loaded++;
            }
            return loaded;
        }

        void commit(String name,Map<UUID,RoadGraph.Segment> original,long revision)throws Exception{
            var expected=active.previewChange();var expectedTerrain=List.copyOf(active.deltas());int steps=active.steps.size();
            require(steps>1,"pipeline fixture did not contain multiple real construction steps");
            if(name.equals("ordinary4"))require(!expectedTerrain.isEmpty(),"ordinary pipeline fixture did not exercise terrain edits");
            var receipts=receipts(active);var earlierChunks=new HashSet<Long>();int sharedChunkSteps=0;
            for(var step:active.steps){
                var receipt=receipts.get(step.id());require(receipt!=null,"completed inspection lacks its real validation receipt");
                if(receipt.chunks().keySet().stream().anyMatch(earlierChunks::contains))sharedChunkSteps++;
                earlierChunks.addAll(receipt.chunks().keySet());
            }
            require(sharedChunkSteps>0,"pipeline fixture has no subsequent steps sharing watched chunks");
            var piers=active.steps.stream().flatMap(s->s.after().stream()).flatMap(s->s.edge().supports().piers().stream()).toList();
            int firstStepPiers=active.steps.get(0).after().stream().mapToInt(s->s.edge().supports().piers().size()).sum();
            if(name.equals("spui"))require(firstStepPiers>0,"SPUI first construction step lost its actual bridge piers");
            var seatFaces=new ArrayList<RoadEnvelope.Deck>();
            for(var receipt:receipts.values())for(var geometry:receipt.geometry())if(!geometry.segment().edge().structure().tunnel())
                for(var face:geometry.decks())if(face.plantingSeat())seatFaces.add(face);
            for(var road:original.values())if(!road.edge().structure().tunnel())
                for(var face:store.spatial.solid(road.edge().id()))if(face.plantingSeat())seatFaces.add(face);
            var seats=new DeckClipIndex(seatFaces);int nativeFootCount=0;
            for(var pier:piers)for(var foot:pier.foundations()){
                double width=pier.rightFloor()!=null?2.15:pier.single()?1.5:1.9;
                double seat=BridgePiers.seatHeight(foot.add(new Point3(0,1,0)),width,seats,pier.rightX(),pier.rightZ());
                if(Double.isFinite(seat)&&Math.abs(seat-foot.y())<1e-7)nativeFootCount++;
            }
            System.out.println("PIPELINE_PIERS variant="+variant+" name="+name+" inspectedPiers="+piers.size()+" firstStepPiers="+firstStepPiers
                    +" nativeFootCount="+nativeFootCount+" nativeFeetMeasuredAgainst=completeInspectedTopology");
            var batches=new ArrayList<BuildBatch>();var changedSteps=new HashSet<Integer>();
            int sharedChangedSingleSteps=0,sharedChangedSingleReuses=0,multiStepCalls=0;
            var reply=new CompoundTag();long start=System.nanoTime();store.jobs.acceptInspection(player,store,active.id,reply);long accept=System.nanoTime()-start;
            require(reply.getBoolean("Queued")&&active.phase==ConstructionJobs.Phase.BUILD,"acceptInspection did not enter BUILD");
            long work=accept,max=0,wallStart=start;int calls=0;
            while(active.phase!=ConstructionJobs.Phase.DONE){
                require(System.nanoTime()-wallStart<PHASE_LIMIT,"confirmed build exceeded its real-time budget");
                loadNeeded(false);
                int beforeApplied=active.applied,beforeReuses=active.validationReuses;
                var receipt=receipts.get(active.steps.get(beforeApplied).id());
                boolean changed=beforeApplied>0&&receipt.revision()==store.graph.revision()&&!ContinuousCollision.current(level,receipt.chunks());
                if(changed)changedSteps.add(beforeApplied);
                long mark=System.nanoTime();store.jobs.tick(level,store);long used=System.nanoTime()-mark;
                work+=used;max=Math.max(max,used);calls++;
                require(!active.paused,"confirmed build paused: "+active.message+" [applied="+active.applied+"/"+steps+"]");
                require(active.phase==ConstructionJobs.Phase.BUILD||active.phase==ConstructionJobs.Phase.DONE,"confirmed build changed to unexpected phase "+active.phase);
                int applied=active.applied-beforeApplied,reuses=active.validationReuses-beforeReuses;
                if(applied>0){
                    require(reuses>=0&&reuses<=applied,"validation reuse counter does not match real applied steps");
                    batches.add(new BuildBatch(beforeApplied+1,applied,reuses,changedSteps.contains(beforeApplied)));
                    if(applied==1&&changedSteps.contains(beforeApplied)){sharedChangedSingleSteps++;sharedChangedSingleReuses+=reuses;}
                    if(applied>1)multiStepCalls++;
                }
            }
            long wall=System.nanoTime()-wallStart;
            long mark=System.nanoTime();TerrainJournal.finishQueued(level);long durability=System.nanoTime()-mark;
            require(active.applied==steps,"confirmed job did not apply every inspected step");
            require(store.graph.revision()==revision+steps,"construction graph revision count differs from applied steps");
            var finalGraph=new LinkedHashMap<>(original);for(var before:expected.before())finalGraph.remove(before.edge().id());for(var after:expected.after())finalGraph.put(after.edge().id(),after);
            require(roads(store).equals(finalGraph),"built graph differs from the accepted inspection");
            for(var delta:expectedTerrain)require(TerrainEdits.State.at(level,delta.pos()).equals(delta.after()),"built terrain differs from accepted inspection: "+delta.pos());
            if(name.equals("ordinary4"))for(var sentinel:sentinels.keySet())require(!level.getBlockState(sentinel).is(Blocks.STONE),"confirmed ordinary road left its removable obstacle");
            int saved=verifySaved(finalGraph);
            var completed=new CompoundTag();var command=EditorNetwork.message("draftJob");command.putUUID("JobId",active.id);command.putString("Op","list");
            require(store.jobs.command(player,store,command,completed)==active,"completed job disappeared before metrics were read");
            require(completed.getInt("ValidationReuses")==active.validationReuses,"reported validation reuse count disagrees with the real job");
            for(var batch:batches)System.out.println("PIPELINE_BUILD_BATCH variant="+variant+" name="+name+" firstStep="+batch.first()
                    +" applied="+batch.count()+" validationReuses="+batch.reuses()+" firstStepTerrainChanged="+batch.firstTerrainChanged());
            System.out.printf(Locale.ROOT,"PIPELINE_BUILD variant=%s name=%s samples=1 buildWorkMs=%.3f buildWallMs=%.3f buildQueueMaxMs=%.3f buildQueueCalls=%d checkpointDrainMs=%.3f steps=%d applied=%d validationReuses=%d sharedChunkSteps=%d changedChunkObservedSteps=%d sharedChangedSingleSteps=%d sharedChangedSingleReuses=%d multiStepCalls=%d inspectedPiers=%d firstStepPiers=%d nativeFootCount=%d terrainDeltas=%d savedRoads=%d graphExact=true terrainExact=true atomicFileRoundTrip=true queueCallsAreNot20HzTime=true%n",
                    variant,name,work/1e6,wall/1e6,max/1e6,calls,durability/1e6,steps,active.applied,active.validationReuses,sharedChunkSteps,changedSteps.size(),sharedChangedSingleSteps,sharedChangedSingleReuses,multiStepCalls,piers.size(),firstStepPiers,nativeFootCount,expectedTerrain.size(),saved);
            active=null;
        }

        @SuppressWarnings("unchecked")
        Map<UUID,Receipt> receipts(ConstructionJobs.Job job)throws Exception{
            // Observe existing private receipts in both releases. No cached
            // result, phase or queue step is manufactured by this fixture.
            var result=new HashMap<UUID,Receipt>();Map<?,?> snapshots=job.terrainSnapshots;
            for(var entry:snapshots.entrySet()){
                Object value=entry.getValue();var type=value.getClass();
                var revision=type.getDeclaredMethod("graphRevision");revision.setAccessible(true);
                var chunks=type.getDeclaredMethod("chunks");chunks.setAccessible(true);
                var geometry=type.getDeclaredMethod("geometry");geometry.setAccessible(true);
                result.put((UUID)entry.getKey(),new Receipt((long)revision.invoke(value),(Map<Long,Long>)chunks.invoke(value),(List<SpatialRoads.Geometry>)geometry.invoke(value)));
            }
            return result;
        }

        void rejectUnrelatedCrossing()throws Exception{
            var profile=StandardSections.divided(2,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
            var crossing=road(origin.add(new Point3(150,0,-30)),origin.add(new Point3(150,0,30)),profile);hold(List.of(crossing),1);
            var before=roads(store);long revision=store.graph.revision();var terrain=watchAllHeld();
            var request=new CompoundTag();request.putLong("Request",++requestNumber);request.putString("Op","pipelineIllegalCrossing");client.begin(request);
            var reply=new CompoundTag();store.jobs.inspect(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(crossing)),request,reply);
            active=inspectionJob(reply.getUUID("Inspection"));drainInspection(true);
            require(client.complete!=null&&!client.complete.getBoolean("Clear")&&client.reports>0,"inspection accepted an unrelated same-height crossing");
            boolean rejected=false;try{store.jobs.acceptInspection(player,store,active.id,new CompoundTag());}catch(IllegalArgumentException expected){rejected=true;}
            require(rejected,"acceptInspection accepted an explicitly conflicting crossing");
            require(roads(store).equals(before)&&store.graph.revision()==revision&&ContinuousCollision.current(level,terrain),"rejected crossing changed graph or terrain");
            System.out.println("PIPELINE_SAFETY variant="+variant+" unrelatedSameHeightCrossingRejected=true acceptRejected=true graphUnchanged=true terrainUnchanged=true reports="+client.reports);
            store.jobs.dropInspection(player);active=null;
        }

        void rejectChangedTerrainAfterInspection()throws Exception{
            var from=origin.add(new Point3(0,0,160));
            var profile=StandardSections.divided(2,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
            var proposed=RoadJunctions.workSections(road(from,from.add(new Point3(96,0,0)),profile),64);hold(proposed,2);
            var at=BlockPos.containing(from.x()+16,from.y()+2,from.z());level.setBlock(at,Blocks.STONE.defaultBlockState(),3);
            var graph=roads(store);long revision=store.graph.revision();
            var request=new CompoundTag();request.putLong("Request",++requestNumber);request.putString("Op","pipelineTerrainInvalidation");client.begin(request);
            var reply=new CompoundTag();store.jobs.inspect(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(),proposed),request,reply);
            active=inspectionJob(reply.getUUID("Inspection"));drainInspection(true);
            require(client.complete.getBoolean("Clear")&&client.reports==0,"terrain invalidation fixture did not first obtain a valid inspection");
            require(active.steps.get(0).deltas().stream().anyMatch(d->d.pos().equals(at)&&d.before().block().is(Blocks.STONE)&&!d.after().block().is(Blocks.STONE)),
                    "terrain invalidation fixture did not inspect its actual first-step obstacle");
            var terrain=watchAllHeld();level.setBlock(at,Blocks.GOLD_BLOCK.defaultBlockState(),3);
            require(!ContinuousCollision.current(level,terrain),"external block write did not invalidate the real watched terrain");
            store.jobs.acceptInspection(player,store,active.id,new CompoundTag());
            long start=System.nanoTime();int calls=0;
            while(!active.paused&&active.phase!=ConstructionJobs.Phase.DONE){
                require(System.nanoTime()-start<PHASE_LIMIT,"terrain invalidation check exceeded its real-time budget");
                loadNeeded(true);store.jobs.tick(level,store);calls++;
            }
            require(active.paused&&active.applied==0,"changed terrain receipt was silently applied using cached geometry");
            require(roads(store).equals(graph)&&store.graph.revision()==revision,"rejected terrain receipt changed the live graph");
            require(level.getBlockState(at).is(Blocks.GOLD_BLOCK),"rejected terrain receipt removed the external replacement block");
            System.out.println("PIPELINE_SAFETY variant="+variant+" terrainChangedAfterInspection=true staleReceiptRejected=true externalBlockPreserved=true graphUnchanged=true queueCalls="+calls+" reason="+active.message);
            var cancel=EditorNetwork.message("draftJob");cancel.putUUID("JobId",active.id);cancel.putString("Op","cancel");store.jobs.command(player,store,cancel,new CompoundTag());
            require(active.phase==ConstructionJobs.Phase.CANCELLED,"rejected terrain fixture did not cancel cleanly");active=null;
        }

        @SuppressWarnings("unchecked")
        ConstructionJobs.Job inspectionJob(UUID id)throws Exception{
            // The existing production API exposes completion packets, not its
            // private pending Job. Reflection observes that same real job; it
            // does not inject geometry, completion, cursors or phase changes.
            var field=ConstructionJobs.class.getDeclaredField("inspections");field.setAccessible(true);
            var inspections=(Map<UUID,?>)field.get(store.jobs);var scan=inspections.get(player.getUUID());
            require(scan!=null,"inspect did not register a pending scan");var jobField=scan.getClass().getDeclaredField("job");jobField.setAccessible(true);
            var result=(ConstructionJobs.Job)jobField.get(scan);require(result.id.equals(id),"inspection ID differs from registered job");return result;
        }

        Map<Long,Long> watchAllHeld(){
            var positions=new ArrayList<BlockPos>();for(long key:held)positions.add(new BlockPos(ChunkPos.getX(key)*16,level.getMinBuildHeight(),ChunkPos.getZ(key)*16));
            return ContinuousCollision.snapshot(level,List.of(),positions);
        }
        void hold(Collection<RoadGraph.Segment> roads,int margin){
            for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-margin;dx<=margin;dx++)for(int dz=-margin;dz<=margin;dz++){
                long chunk=ChunkPos.asLong(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);holdChunk(chunk);var pos=new ChunkPos(chunk);
                if(level.getChunkSource().getChunkNow(pos.x,pos.z)==null)level.getChunk(pos.x,pos.z);
            }
        }
        void holdChunk(long key){if(held.add(key))level.getChunkSource().addRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
        RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
            var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var line=RoadCurve.line(a,b);
            return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND));
        }
        int verifySaved(Map<UUID,RoadGraph.Segment> expected)throws Exception{
            var snapshot=GraphStorage.read(store.save(new CompoundTag()));snapshot.setDirty();Path path=Files.createTempFile("sr-pipeline-", ".dat");
            try{
                snapshot.save(path.toFile());var restored=GraphStorage.read(NbtIo.readCompressed(path.toFile()).getCompound("data"));
                try{
                    require(roads(restored).equals(expected),"atomic saved graph differs from the completed build");
                    require(restored.terrain.equals(store.terrain),"saved terrain ownership differs from completed build");return expected.size();
                }finally{restored.spatial.close();}
            }finally{snapshot.spatial.close();Files.deleteIfExists(path);}
        }
        @Override public void close(){
            if(closed)return;closed=true;
            try{store.jobs.dropInspection(player);if(active!=null&&!active.finished())active.paused=true;TerrainJournal.finishQueued(level);}
            finally{
                for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());
                player.connection=priorConnection;if(priorPlayer==null)players.remove(player.getUUID());else players.put(player.getUUID(),priorPlayer);
            }
        }
    }

    private static void summarize(String name,List<Sample> samples){
        String variant=System.getenv().getOrDefault("SR_TIMING_VARIANT","unspecified");
        System.out.printf(Locale.ROOT,"PIPELINE_SUMMARY variant=%s name=%s n=%d planMedianMs=%.3f inspectWorkMedianMs=%.3f inspectWallMedianMs=%.3f inspectQueueMaxMs=%.3f inspectQueueCallsMedian=%.0f%n",
                variant,name,samples.size(),median(samples.stream().map(Sample::planMs).toList()),median(samples.stream().map(Sample::inspectWorkMs).toList()),median(samples.stream().map(Sample::inspectWallMs).toList()),
                samples.stream().mapToDouble(Sample::inspectMaxMs).max().orElseThrow(),median(samples.stream().map(s->(double)s.inspectCalls()).toList()));
    }
    private static double median(List<Double> values){var sorted=new ArrayList<>(values);Collections.sort(sorted);return sorted.get(sorted.size()/2);}
    private static Map<UUID,RoadGraph.Segment> roads(GraphStorage store){var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())result.put(edge.id(),store.graph.segment(edge.id()));return result;}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private Freeform10PipelineWorldTests(){}
}
