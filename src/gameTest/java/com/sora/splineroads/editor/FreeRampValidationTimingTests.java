package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import jdk.jfr.*;
import jdk.jfr.consumer.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Identical full-pipeline benchmark source also runs against the unchanged freeform3 production classes.
 * Chunk loading, fixture construction, warmup and commit I/O are outside measured previews. */
@GameTestHolder("sr_free_ramp_timing") @PrefixGameTestTemplate(false)
public final class FreeRampValidationTimingTests {
    private static final int WARMUPS=2, SAMPLES=5;
    private static final TicketType<UUID> TICKET=TicketType.create("sr_ramp_timing",UUID::compareTo);

    @GameTest(template="flat_plot",batch="free_ramp_timing",timeoutTicks=200000)
    public static void loadedOrdinaryAndDenseCompletePreviews(GameTestHelper helper)throws Exception{
        var run=new Run(helper);
        try{run.setup();helper.onEachTick(run::tick);}catch(Throwable failure){run.close();throw failure;}
    }

    private static final class Client extends Connection {
        final PreviewTransfer transfer=new PreviewTransfer();CompoundTag reply;long request;
        Client(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){
            if(!(packet instanceof ClientboundCustomPayloadPacket frame)||!frame.getIdentifier().toString().equals("splineroads:editor"))return;
            var data=frame.getData();
            try{
                if(data.readVarInt()!=1)throw new AssertionError("Unexpected editor reply");
                var next=data.readNbt();
                if(next!=null&&next.getString("Action").equals("status")&&next.getLong("Request")==request)
                    reply=next.contains("PreviewPart")?transfer.receive(next):next;
            }finally{data.release();}
        }
        CompoundTag ask(ServerPlayer player,CompoundTag command){
            transfer.reset();reply=null;command.putLong("Request",++request);EditorServer.handle(player,command);
            require(reply!=null&&!reply.getBoolean("Error"),"editor request failed: "+reply);
            return reply;
        }
    }

    private static final class Run {
        final GameTestHelper helper;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        final Client client=new Client();final ServerGamePacketListenerImpl priorConnection;
        final Map<UUID,ServerPlayer> players;final ServerPlayer priorPlayer;
        final Point3 origin;final Set<Long> held=new HashSet<>();
        final long began=System.nanoTime();
        final List<Double> cpuSamples=new ArrayList<>(),wallSamples=new ArrayList<>();
        final List<Double> sliceSamples=new ArrayList<>(),allSlices=new ArrayList<>(),prepareSamples=new ArrayList<>(),replySamples=new ArrayList<>(),bakedSamples=new ArrayList<>();
        RoadGraph.Segment host;FreeRampDraft draft;ConstructionJobs.Job job;UUID draftId;
        Map<UUID,RoadGraph.Segment> original;long revision,start,cpu,prepareNanos,advanceNanos,pollNanos;
        long commitAdvanceNanos,commitAdvanceMaxNanos,testCheckpointDrainNanos;
        int scene,iteration,ticks,previewTicks,advances,commitAdvances;boolean finished,committing;

        @SuppressWarnings("unchecked")
        Run(GameTestHelper helper)throws Exception{
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var at=helper.absolutePos(BlockPos.ZERO).offset(1100,0,1200);
            origin=new Point3(at.getX(),level.getMinBuildHeight()+4.25,at.getZ());
            player=FakePlayerFactory.get(level,new GameProfile(new UUID(3003,411),"SRRampTiming"));
            player.setGameMode(GameType.CREATIVE);player.moveTo(origin.x()+110,origin.y()+12,origin.z()+65);
            var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
            players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());priorPlayer=players.put(player.getUUID(),player);
            priorConnection=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        void setup(){
            host=road(new UUID(3003,1000),origin,origin.add(new Point3(240,0,0)),profile("o6_green"),RoadGraph.Structure.GROUND);
            hold(List.of(host));var initial=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(host));
            initial=EditorServer.planStructures(level,store,initial);hold(initial.after());
            var geometry=EditorServer.validateChange(player,store,initial);
            initial=TerrainEdits.prepare(player,store,initial,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),initial,geometry);EditorServer.checkpoint(player,initial);
            // Neither version may charge fixture durability to a preview sample.
            TerrainJournal.finishQueued(level);
            host=store.graph.segment(host.edge().id());
            var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).reduce((a,b)->b).orElseThrow();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),64,lane.id(),1,TaperMode.AUXILIARY,32,14,origin.add(new Point3(64,0,0)),null);
            draft=new FreeRampDraft(new UUID(3003,2000),terminal,TerminalSpec.free(origin.add(new Point3(205,0,125))),
                    List.of(new RampWaypoint(origin.add(new Point3(140,0,80)),ElevationMode.LOCKED_Y,1)),profile("r1"),RoadGraph.Structure.GROUND,5,false,false);
            prepareScene();
        }
        void prepareScene(){
            if(scene==1){
                var roads=new ArrayList<RoadGraph.Segment>();int id=0;
                // Native road decks and installed lamps above and beside the same preview footprint.
                // These are immutable fixture data, installed before timing, with no simulated traffic.
                for(int layer=1;layer<=3;layer++)for(int row=0;row<6;row++)for(int piece=0;piece<4;piece++){
                    var a=origin.add(new Point3(-8+piece*64,layer*24,-32+row*32));
                    var b=a.add(new Point3(64,0,0));
                    var road=road(new UUID(3003,3000+id++),a,b,profile("o2_one"),RoadGraph.Structure.ELEVATED);
                    roads.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withStreetLights(StreetLights.candidates(road,1,1))));
                }
                hold(roads);for(var road:roads)store.graph.insert(store.graph.revision(),road);store.spatial.installAll(roads);
            }
            var plan=FreeRampPlanner.plan(store.graph,player.getUUID(),draft);hold(plan.before());hold(plan.after());
            original=snapshot();revision=store.graph.revision();iteration=0;cpuSamples.clear();wallSamples.clear();allSlices.clear();prepareSamples.clear();replySamples.clear();bakedSamples.clear();
            System.out.println("FREE_RAMP_TIMING_SCENE variant="+System.getenv().getOrDefault("SR_TIMING_VARIANT","unspecified")+" name="+name()+" roads="+store.graph.edges().size()+" warmups="+WARMUPS+" samples="+SAMPLES+" chunkIO=excluded path=loaded-background");
        }
        String name(){return scene==0?"ordinary":"dense72";}
        void tick(){
            if(finished)return;
            try{
                // GameTestServer accelerates empty ticks: an independent worker
                // may legitimately span thousands of them in under one second.
                // Bound actual elapsed time instead of treating those empty
                // callback invocations as seconds of player-visible waiting.
                ticks++;require(System.nanoTime()-began<120_000_000_000L,"full preview benchmark exceeded 120 seconds");
                if(committing){finishCommit();return;}
                if(job==null){beginPreview();return;}
                previewTicks++;
                require(job.phase==ConstructionJobs.Phase.PLAN||job.phase==ConstructionJobs.Phase.REVIEW,"unexpected preview phase "+job.phase);
                if(job.needed!=null)for(long key:job.needed)
                    require(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))!=null,"timed preview attempted cold chunk I/O");
                job.paused=false;
                long mark=System.nanoTime();store.jobs.tick(level,store);long used=System.nanoTime()-mark;
                cpu+=used;advanceNanos+=used;advances++;sliceSamples.add(used/1e6);
                require(!job.paused,"full planning rejected valid fixture: "+job.message);
                if(job.phase!=ConstructionJobs.Phase.REVIEW){job.paused=true;return;}
                mark=System.nanoTime();var reply=client.ask(player,jobCommand(job.id,"list"));used=System.nanoTime()-mark;cpu+=used;pollNanos+=used;
                double wall=(System.nanoTime()-start)/1e6;
                verifyPreview(reply);
                // Background elapsed belongs to its own column; it can overlap
                // queue work and must not be added as server work or CPU time.
                double bakedWork=reply.getLong("BakedWorkNanos")/1e6;
                if("freeform4".equals(System.getenv("SR_TIMING_VARIANT")))require(bakedWork>0,"candidate preview did not report its prepared native-deck work");
                if(iteration>=WARMUPS){cpuSamples.add(cpu/1e6);wallSamples.add(wall);allSlices.addAll(sliceSamples);prepareSamples.add(prepareNanos/1e6);replySamples.add(pollNanos/1e6);bakedSamples.add(bakedWork);}
                System.out.printf(Locale.ROOT,"FREE_RAMP_TIMING_SAMPLE name=%s sample=%d warmup=%s workMs=%.3f wallMs=%.3f prepareMs=%.3f advanceMs=%.3f replyMs=%.3f queueTickP95Ms=%.3f queueTickMaxMs=%.3f bakedWorkMs=%.3f ticks=%d queueCalls=%d sections=%d after=%d deltas=%d%n",
                        name(),iteration,iteration<WARMUPS,cpu/1e6,wall,prepareNanos/1e6,advanceNanos/1e6,pollNanos/1e6,percentile(sliceSamples,.95),percentile(sliceSamples,1),bakedWork,previewTicks,advances,job.sections.size(),job.steps.get(0).after().size(),job.steps.get(0).deltas().size());
                if(++iteration<WARMUPS+SAMPLES){discard();return;}
                summarize();phaseBreakdown();rejectUnrelatedContact();
                if(scene==0){discard();scene=1;prepareScene();return;}
                // Last preview is committed by the actual job path, using the same validated change.
                client.ask(player,jobCommand(job.id,"build"));job.paused=true;committing=true;
            }catch(Throwable failure){failure.printStackTrace();close();helper.fail(failure.toString());}
        }
        void beginPreview(){
            require(snapshot().equals(original)&&store.graph.revision()==revision,"prior preview altered live roads");
            draftId=UUID.randomUUID();var command=request();command.putUUID("DraftId",draftId);command.putBoolean("ManualQueue",true);
            cpu=prepareNanos=advanceNanos=pollNanos=0;previewTicks=advances=0;sliceSamples.clear();start=System.nanoTime();
            long mark=System.nanoTime();var reply=client.ask(player,command);prepareNanos=System.nanoTime()-mark;cpu=prepareNanos;
            require(reply.getBoolean("Queued")&&reply.getBoolean("FreeRamp")&&reply.hasUUID("JobId"),"benchmark did not reach real free-ramp queue");
            job=store.jobs.command(player,store,jobCommand(reply.getUUID("JobId"),"list"),new CompoundTag());
            require(job!=null&&!job.buildWhenClear&&job.applied==0,"preview started construction without confirmation");
            // Prevent the automatic queue tick from doing unmeasured work between these measured calls.
            job.paused=true;
        }
        void verifyPreview(CompoundTag reply){
            require(snapshot().equals(original)&&store.graph.revision()==revision,"complete preview mutated live graph");
            require(job.steps.size()==1&&job.applied==0,"free ramp preview ceased to be atomic");
            require(!reply.getList("LanePreviewRoads",Tag.TAG_COMPOUND).isEmpty()&&!reply.getList("PreviewSegments",Tag.TAG_COMPOUND).isEmpty(),"full reply omitted preview meshes");
            var all=new ArrayList<>(original.values());var change=job.steps.get(0);var replaced=new HashSet<UUID>();
            for(var road:change.before())replaced.add(road.edge().id());all.removeIf(r->replaced.contains(r.edge().id()));all.addAll(change.after());
            var ramps=change.after().stream().filter(r->r.edge().alignment().equals(draft.alignmentId())).toList();
            require(!ramps.isEmpty()&&ramps.stream().allMatch(r->r.edge().freeRamp()!=null),"preview omitted authored ramp data");
            require(change.after().stream().flatMap(r->r.edge().gantries().stream()).anyMatch(g->g.id().equals(InterchangeSigns.freeRampSignId(draft.alignmentId()))),"full preview lost departure sign");
            for(var ramp:ramps){
                require(GraphStorage.readSegment(GraphStorage.writeSegment(ramp)).equals(ramp),"preview codec altered the geometry");
                for(var node:List.of(ramp.start(),ramp.end()))if(node.socket()!=null)
                    require(all.stream().anyMatch(host->LaneJunctions.sitsOnLane(node,host)),"preview socket left the host lane");
            }
            var actual=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var value:reply.getList("PreviewSegments",Tag.TAG_COMPOUND)){var road=GraphStorage.readSegment((CompoundTag)value);actual.put(road.edge().id(),road);}
            for(var road:change.after())require(road.equals(actual.get(road.edge().id())),"reply disagreed with final queued change");
        }
        void phaseBreakdown(){
            var input=request();long a=System.nanoTime();var change=EditorServer.changes(player,store,input);long b=System.nanoTime();
            change=ConstructionJobs.editWorkSections(change,64);long c=System.nanoTime();
            change=EditorServer.planStructures(level,store,change);long d=System.nanoTime();
            var geometry=EditorServer.validateChange(player,store,change);long e=System.nanoTime();
            change=TerrainEdits.prepare(player,store,change,geometry);long f=System.nanoTime();
            ContinuousCollision.snapshot(level,geometry);long g=System.nanoTime();
            require(snapshot().equals(original),"phase timing mutated live graph");
            System.out.printf(Locale.ROOT,"FREE_RAMP_TIMING_PHASES name=%s plannerMs=%.3f workCutsMs=%.3f structureMs=%.3f validateMs=%.3f terrainMs=%.3f snapshotMs=%.3f totalMs=%.3f pieces=%d decks=%d fixtures=%d%n",
                    name(),(b-a)/1e6,(c-b)/1e6,(d-c)/1e6,(e-d)/1e6,(f-e)/1e6,(g-f)/1e6,(g-a)/1e6,geometry.size(),geometry.stream().mapToInt(r->r.decks().size()).sum(),geometry.stream().mapToInt(r->r.fixtures().size()).sum());
        }
        void rejectUnrelatedContact(){
            var changed=EditorServer.changes(player,store,request());
            var ramp=changed.after().stream().filter(r->r.edge().alignment().equals(draft.alignmentId())).max(Comparator.comparingDouble(r->r.edge().paintPhase())).orElseThrow();
            var point=ramp.curve().at(.55);var tangent=ramp.curve().tangent(.55);double length=Math.hypot(tangent.x(),tangent.z());
            var side=new Point3(-tangent.z()/length*12,0,tangent.x()/length*12);
            var blocker=road(new UUID(3003,9999),point.sub(side),point.add(side),profile("o1_one"),RoadGraph.Structure.GROUND);
            // This index-only obstacle uses a genuine road deck. Keep graph revision unchanged so
            // the previously accepted preview can subsequently prove commit revision consistency.
            hold(List.of(blocker));store.spatial.install(blocker);boolean rejected=false;
            try{EditorServer.validateChange(player,store,changed);}catch(RoadEnvelope.Conflict expected){rejected=true;}
            finally{store.spatial.remove(blocker.edge().id());}
            require(rejected,"exact validator accepted an unrelated same-height crossing");
            require(snapshot().equals(original)&&store.graph.revision()==revision,"rejected contact changed live graph");
            System.out.println("FREE_RAMP_TIMING_SAFETY name="+name()+" exactCrossingRejected=true previewAtomic=true socketsAndCodec=true");
        }
        void finishCommit(){
            job.paused=false;
            commitAdvances++;
            var profile=Boolean.parseBoolean(System.getenv("SR_FREE_RAMP_COMMIT_PROFILE"))?new CommitProfile(commitAdvances):null;
            long used,mark=System.nanoTime();
            try{ConstructionJobs.advance(level,store,player,job);}
            finally{used=System.nanoTime()-mark;if(profile!=null)profile.finish(used);}
            commitAdvanceNanos+=used;commitAdvanceMaxNanos=Math.max(commitAdvanceMaxNanos,used);
            // The fixture explicitly drains durable I/O before restoring its
            // fake player. This is separate from the production job's advance.
            mark=System.nanoTime();TerrainJournal.finishQueued(level);testCheckpointDrainNanos+=System.nanoTime()-mark;
            require(!job.paused,"commit failed after validated preview: "+job.message);
            if(job.phase!=ConstructionJobs.Phase.DONE){job.paused=true;return;}
            require(job.applied==1&&store.graph.revision()==revision+1,"confirmed full ramp was not one atomic commit");
            for(var road:job.steps.get(0).after())require(road.equals(store.graph.segment(road.edge().id())),"commit differs from accepted preview");
            var completed=client.ask(player,jobCommand(job.id,"list"));
            if("freeform4".equals(System.getenv("SR_TIMING_VARIANT")))require(completed.getInt("BakedReuses")==1,"candidate commit did not reuse its exact prepared native deck");
            System.out.printf(Locale.ROOT,"FREE_RAMP_TIMING_COMMIT exactPreview=true revisions=1 transactions=1 validationReuses=%d bakedReuses=%d advanceWorkMs=%.3f advanceMaxMs=%.3f testCheckpointDrainMs=%.3f%n",
                    completed.getInt("ValidationReuses"),completed.getInt("BakedReuses"),commitAdvanceNanos/1e6,commitAdvanceMaxNanos/1e6,testCheckpointDrainNanos/1e6);
            close();helper.succeed();
        }
        void summarize(){
            var cpu=new ArrayList<>(cpuSamples);var wall=new ArrayList<>(wallSamples);Collections.sort(cpu);Collections.sort(wall);
            System.out.printf(Locale.ROOT,"FREE_RAMP_TIMING_SUMMARY name=%s n=%d workMedianMs=%.3f workMaxMs=%.3f wallMedianMs=%.3f wallMaxMs=%.3f queueTickP95Ms=%.3f queueTickMaxMs=%.3f prepareMedianMs=%.3f replyMedianMs=%.3f bakedWorkMedianMs=%.3f bakedWorkMaxMs=%.3f queueTicks=%d%n",
                    name(),cpu.size(),cpu.get(cpu.size()/2),cpu.get(cpu.size()-1),wall.get(wall.size()/2),wall.get(wall.size()-1),
                    percentile(allSlices,.95),percentile(allSlices,1),percentile(prepareSamples,.5),percentile(replySamples,.5),percentile(bakedSamples,.5),percentile(bakedSamples,1),allSlices.size());
        }
        static double percentile(List<Double> values,double fraction){
            if(values.isEmpty())return 0;
            var ordered=new ArrayList<>(values);Collections.sort(ordered);
            return ordered.get(Math.min(ordered.size()-1,Math.max(0,(int)Math.ceil(ordered.size()*fraction)-1)));
        }
        CompoundTag request(){
            var command=EditorNetwork.message("batchPrepare");command.putString("Op","freeRamp");command.put("FreeRampDraft",FreeRampCodec.write(draft));
            var versions=new ListTag();var row=new CompoundTag();row.putUUID("Id",host.edge().id());row.putLong("Version",store.graph.versionOf(host.edge().id()));versions.add(row);command.put("HostVersions",versions);return command;
        }
        void discard(){
            if(job!=null&&job.phase!=ConstructionJobs.Phase.DONE){job.paused=false;var cancel=EditorNetwork.message("cancel");cancel.putUUID("FreeRampDraftId",draftId);EditorServer.handle(player,cancel);}
            job=null;
        }
        Map<UUID,RoadGraph.Segment> snapshot(){
            var values=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())values.put(edge.id(),store.graph.segment(edge.id()));return values;
        }
        void hold(Collection<RoadGraph.Segment> roads){
            for(var road:roads)for(long chunk:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var key=ChunkPos.asLong(ChunkPos.getX(chunk)+dx,ChunkPos.getZ(chunk)+dz);var pos=new ChunkPos(key);
                if(held.add(key))level.getChunkSource().addRegionTicket(TICKET,pos,0,player.getUUID());
                if(level.getChunkSource().getChunkNow(pos.x,pos.z)==null)level.getChunk(pos.x,pos.z);
            }
        }
        RoadGraph.Segment road(UUID id,Point3 a,Point3 b,CrossSection section,RoadGraph.Structure structure){
            var start=new RoadGraph.Node(new UUID(id.getMostSignificantBits()+1,id.getLeastSignificantBits()*2),a);
            var end=new RoadGraph.Node(new UUID(id.getMostSignificantBits()+1,id.getLeastSignificantBits()*2+1),b);var line=RoadCurve.line(a,b);
            return new RoadGraph.Segment(start,end,new RoadGraph.Edge(id,player.getUUID(),start.id(),end.id(),line.out(),line.in(),section,5,structure));
        }
        void close(){
            if(finished)return;finished=true;
            try{discard();}finally{
                for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());
                player.connection=priorConnection;if(priorPlayer==null)players.remove(player.getUUID());else players.put(player.getUUID(),priorPlayer);
            }
        }
    }
    /** Diagnose the measured production commit without moving any world access
     * off-thread. Recording startup, dump and analysis are outside advanceWorkMs. */
    private static final class CommitProfile {
        final Recording recording;
        final Instant started;
        final long thread=Thread.currentThread().getId();
        final int number;
        final String variant=System.getenv().getOrDefault("SR_TIMING_VARIANT","unspecified").replaceAll("[^A-Za-z0-9_.-]","_");
        CommitProfile(int number){
            this.number=number;require(FlightRecorder.isAvailable(),"JFR unavailable for the commit regression diagnosis");
            recording=new Recording();recording.setName("SR free-ramp commit "+variant+" "+number);recording.setToDisk(true);
            var events=new HashSet<String>();for(var event:FlightRecorder.getFlightRecorder().getEventTypes())events.add(event.getName());
            for(var event:List.of("jdk.ExecutionSample","jdk.NativeMethodSample"))
                if(events.contains(event))recording.enable(event).withPeriod(Duration.ofMillis(2)).withStackTrace();
            for(var event:List.of("jdk.FileWrite","jdk.FileForce","jdk.JavaMonitorEnter","jdk.JavaMonitorWait","jdk.ThreadPark"))
                if(events.contains(event))recording.enable(event).withThreshold(Duration.ZERO).withStackTrace();
            for(var event:List.of("jdk.GarbageCollection","jdk.GCPhasePause"))if(events.contains(event))recording.enable(event);
            recording.start();started=Instant.now();
        }
        void finish(long elapsed){
            var ended=Instant.now();
            try{
                recording.stop();var folder=evidence();Files.createDirectories(folder);
                String suffix=variant+(number==1?"":"-"+number);
                var path=folder.resolve("commit-"+suffix+".jfr");recording.dump(path);
                var text=report(path,started,ended,thread,elapsed,variant,number);
                var report=folder.resolve("commit-profile-"+variant+".txt");
                if(number==1)Files.writeString(report,text);else Files.writeString(report,text,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                System.out.println("FREE_RAMP_TIMING_PROFILE variant="+variant+" advance="+number+" report="+report+" recording="+path);
            }catch(IOException error){throw new IllegalStateException("Cannot preserve the measured commit profile",error);}
            finally{recording.close();}
        }
        private static Path evidence(){
            var workspace=System.getenv("GITHUB_WORKSPACE");
            if(workspace!=null&&!workspace.isBlank())return Path.of(workspace).resolve("build/freeform-evidence");
            var current=Path.of("").toAbsolutePath();var root=current;
            while(root!=null&&!Files.isRegularFile(root.resolve("build.gradle")))root=root.getParent();
            return (root==null?current:root).resolve("build/freeform-evidence");
        }
        private static String report(Path path,Instant started,Instant ended,long thread,long elapsed,String variant,int number)throws IOException{
            var stages=new TreeMap<String,Long>();var inclusive=new HashMap<String,Long>();var leaves=new HashMap<String,Long>();var stacks=new HashMap<String,Long>();
            var waits=new HashMap<String,long[]>();var io=new HashMap<String,long[]>();var pauses=new HashMap<String,long[]>();
            int execution=0,nativeSamples=0;
            try(var file=new RecordingFile(path)){
                while(file.hasMoreEvents()){
                    var event=file.readEvent();
                    if(event.getStartTime().isBefore(started)||event.getStartTime().isAfter(ended))continue;
                    String type=event.getEventType().getName();
                    if(type.equals("jdk.GarbageCollection")||type.equals("jdk.GCPhasePause")){
                        aggregate(pauses,type+(event.hasField("name")?" "+event.getString("name"):""),event.getDuration().toNanos(),0);continue;
                    }
                    var sampled=event.hasField("sampledThread")?event.getThread("sampledThread"):event.getThread();
                    if(sampled==null||sampled.getJavaThreadId()!=thread)continue;
                    var trace=event.getStackTrace();var frames=new ArrayList<String>();
                    if(trace!=null)for(var frame:trace.getFrames()){
                        var method=frame.getMethod();frames.add(method.getType().getName()+"."+method.getName());
                    }
                    if(type.equals("jdk.ExecutionSample")||type.equals("jdk.NativeMethodSample")){
                        if(type.equals("jdk.ExecutionSample"))execution++;else nativeSamples++;
                        stages.merge(stage(frames),1L,Long::sum);
                        if(!frames.isEmpty())leaves.merge(frames.get(0),1L,Long::sum);
                        for(var name:new LinkedHashSet<>(frames))inclusive.merge(name,1L,Long::sum);
                        stacks.merge(String.join(" <- ",frames.stream().limit(18).toList()),1L,Long::sum);
                    }else if(type.equals("jdk.FileWrite")||type.equals("jdk.FileForce")){
                        String filename=event.hasField("path")?Objects.toString(event.getString("path"),""):"";
                        long bytes=event.hasField("bytesWritten")?event.getLong("bytesWritten"):0;
                        aggregate(io,type+" "+filename,event.getDuration().toNanos(),bytes);
                    }else{
                        String frame=frames.stream().filter(name->name.startsWith("com.sora.")).findFirst().orElse(frames.isEmpty()?"":frames.get(0));
                        aggregate(waits,type+" "+frame,event.getDuration().toNanos(),0);
                    }
                }
            }
            var out=new StringBuilder("SR free-ramp commit profile\n");
            out.append("variant=").append(variant).append(" advance=").append(number).append(" java=").append(System.getProperty("java.version"))
                    .append(" serverThread=").append(thread).append(" advanceWorkMs=").append(String.format(Locale.ROOT,"%.3f",elapsed/1e6)).append('\n');
            out.append("window=").append(started).append(" .. ").append(ended).append('\n');
            out.append("executionSamples=").append(execution).append(" nativeSamples=").append(nativeSamples).append(" samplingPeriodMs=2\n")
                    .append("Samples are statistical call-stack evidence, not exact stage duration or CPU utilization.\n")
                    .append("The timed scope excludes JFR startup/dump/reporting and the fixture's explicit checkpoint drain.\n")
                    .append("File/lock durations cover this server thread; GC rows are JVM-wide and must not be added to each other.\n\n");
            counts(out,"Application stage sampled events",stages,40);
            counts(out,"Inclusive frames (one count per sample)",inclusive,35);
            counts(out,"Leaf frames",leaves,25);
            counts(out,"Exact top stacks",stacks,15);
            durations(out,"Server-thread file I/O",io);durations(out,"Server-thread locks and parks",waits);durations(out,"JVM GC events",pauses);
            return out.append('\n').toString();
        }
        private static String stage(List<String> frames){
            if(frames.stream().anyMatch(s->s.startsWith("com.sora.splineroads.editor.BakedRoadDecks.")))return "BakedRoadDecks.plan/surfaces/raster";
            if(frames.contains("com.sora.splineroads.editor.TerrainJournal.begin"))return "TerrainJournal.begin";
            if(frames.contains("com.sora.splineroads.editor.TerrainJournal.finishQueued"))return "TerrainJournal.finishQueued";
            if(frames.contains("com.sora.splineroads.editor.TerrainJournal.queueCheckpoint"))return "TerrainJournal.queueCheckpoint/graph save";
            if(frames.contains("com.sora.splineroads.editor.TerrainEdits.write"))return "TerrainEdits.write";
            if(frames.stream().anyMatch(s->s.startsWith("com.sora.splineroads.editor.EditorServer$ChangeValidation.")||s.equals("com.sora.splineroads.editor.EditorServer.validateChange")))return "commit exact validation";
            if(frames.stream().anyMatch(s->s.startsWith("com.sora.splineroads.editor.TerrainEdits$Preparation.")||s.equals("com.sora.splineroads.editor.TerrainEdits.prepare")))return "commit terrain preparation";
            if(frames.stream().anyMatch(s->s.startsWith("com.sora.splineroads.editor.EditorServer.publish")))return "publish";
            if(frames.contains("com.sora.splineroads.editor.ContinuousCollision.prepareVehicles"))return "prepareVehicles";
            if(frames.contains("com.sora.splineroads.editor.SpatialRoads.replaceGeometry")||frames.contains("com.sora.splineroads.editor.SpatialRoads.refreshGuides"))return "SpatialRoads.replaceGeometry/refreshGuides";
            if(frames.contains("com.sora.splineroads.graph.RoadGraph.replace"))return "RoadGraph.replace";
            if(frames.contains("com.sora.splineroads.editor.EditorServer.applyChange"))return "other applyChange/preflight";
            return "outside applyChange";
        }
        private static void aggregate(Map<String,long[]> values,String key,long nanos,long bytes){
            var value=values.computeIfAbsent(key,k->new long[4]);value[0]++;value[1]+=nanos;value[2]=Math.max(value[2],nanos);value[3]+=bytes;
        }
        private static void counts(StringBuilder out,String title,Map<String,Long> values,int limit){
            out.append(title).append("\ncount\tframe/stage\n");
            values.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(limit)
                    .forEach(entry->out.append(entry.getValue()).append('\t').append(entry.getKey()).append('\n'));
            out.append('\n');
        }
        private static void durations(StringBuilder out,String title,Map<String,long[]> values){
            out.append(title).append("\ncount\ttotalMs\tmaxMs\tbytes\tevent/location\n");
            values.entrySet().stream().sorted(Comparator.<Map.Entry<String,long[]>>comparingLong(entry->entry.getValue()[1]).reversed()).limit(30).forEach(entry->{
                var v=entry.getValue();out.append(String.format(Locale.ROOT,"%d\t%.3f\t%.3f\t%d\t%s%n",v[0],v[1]/1e6,v[2]/1e6,v[3],entry.getKey()));
            });out.append('\n');
        }
    }
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static CompoundTag jobCommand(UUID id,String op){var command=EditorNetwork.message("draftJob");command.putUUID("JobId",id);command.putString("Op",op);command.putBoolean("FreeRampPreview",true);return command;}
    private static void require(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private FreeRampValidationTimingTests(){}
}
