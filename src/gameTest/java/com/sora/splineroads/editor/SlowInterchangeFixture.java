package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** A real skew, already-built ordinary-road site for native slow-route review. */
public final class SlowInterchangeFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_slow_interchange",UUID::compareTo);
    public record Site(Point3 center,List<UUID> upper,List<UUID> lower,List<RoadGraph.Segment> original,boolean upperSlow,boolean leftTraffic){}
    public record View(String name,Point3 focus,float yaw,float pitch,double distance){}
    public record Inspection(List<View> views,int slowMouths,int cyclePieces,int cycleFloorSamples,int cycleSeams,int dividerOpenings,int walkCutSamples){}

    public static Site install(ServerPlayer player,Point3 ground,boolean upperSlow,boolean leftTraffic){
        DiamondFeedbackFixture.daylight(player);
        // The native smoke world has only four default flat layers. Give the
        // actual cycle excavation twelve metres of real, editable soil; do not
        // relax world bounds or turn the entire lower main road into a bridge.
        var center=ground.add(new Point3(0,12,0));
        var groups=new ArrayList<List<RoadGraph.Segment>>();
        for(int axis=0;axis<2;axis++){
            boolean slow=!Boolean.getBoolean("sr.slowControl")&&(axis==1||upperSlow);
            var profile=DiamondFeedbackFixture.sixLaneSlowSection(slow,slow,leftTraffic);
            double yaw=axis==0?0:Math.toRadians(75),height=axis==0?10:0;
            var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-240*Math.cos(yaw),height,-240*Math.sin(yaw))));
            var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(240*Math.cos(yaw),height,240*Math.sin(yaw))));
            var curve=RoadCurve.line(a.position(),b.position());
            var edge=new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO);
            groups.add(RoadJunctions.workSections(new RoadGraph.Segment(a,b,edge),80));
        }
        var upper=groups.get(0).stream().map(s->s.edge().id()).toList();var lower=groups.get(1).stream().map(s->s.edge().id()).toList();
        var sources=groups.stream().flatMap(Collection::stream).toList();var site=new Site(center,upper,lower,sources,upperSlow,leftTraffic);
        var level=player.serverLevel();var chunks=new HashSet<Long>();
        try{
            prepareGround(player,site,chunks);
            DiamondFeedbackFixture.build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),sources));
            var graph=GraphStorage.in(level).graph;var original=java.util.stream.Stream.concat(upper.stream(),lower.stream()).map(graph::segment).toList();
            return new Site(center,upper,lower,original,upperSlow,leftTraffic);
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    public static CompoundTag request(ServerPlayer player,Site site){
        return request(GraphStorage.in(player.serverLevel()),site);
    }
    private static CompoundTag request(GraphStorage store,Site site){
        var selected=new ListTag();
        for(var ids:List.of(site.upper(),site.lower())){
            var id=ids.get(ids.size()/2);var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
        }
        var input=new CompoundTag();input.putString("Op","interchange");input.putString("Style","CLOVERLEAF");input.put("Selected",selected);
        input.putBoolean("AdjustEndpoints",true);input.putBoolean("AllowLowering",false);return input;
    }
    private static void prepareGround(ServerPlayer player,Site site,Set<Long> chunks){
        var empty=new CompoundTag();empty.putInt("Schema",1);var planning=GraphStorage.read(empty);var affected=new ArrayList<>(site.original());
        try{
            for(var road:site.original())planning.graph.insert(planning.graph.revision(),road);
            planning.spatial.installAll(site.original());
            var fitted=InterchangeEditor.plan(player,planning,request(planning,site));
            for(var road:fitted.after())if(!road.edge().profile().roadClass().connector())affected.add(road);
        }finally{planning.spatial.close();}
        var cells=new HashSet<Footprint.Cell>();
        for(var road:affected)Footprint.visit(road.ribbon(),road.edge().profile().width()+4,cells,262144);
        var level=player.serverLevel();
        for(var cell:cells){
            var chunk=new ChunkPos(cell.x()>>4,cell.z()>>4);
            if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
        }
        int top=(int)Math.floor(site.center().y())-1;var position=new BlockPos.MutableBlockPos();
        for(var cell:cells){
            int from=Math.max(level.getMinBuildHeight()+1,level.getHeight(Heightmap.Types.WORLD_SURFACE,cell.x(),cell.z()));
            for(int y=from;y<=top;y++)level.setBlock(position.set(cell.x(),y,cell.z()),
                    (y==top?Blocks.GRASS_BLOCK:Blocks.DIRT).defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        }
    }
    /** Only this site's complete group and its four exterior approaches belong
     * to the review. A preceding native case must never satisfy these checks. */
    public static List<RoadGraph.Segment> installed(ServerPlayer player,Site site,int expectedTemplatePieces,UUID inspectionId){
        var status=constructionStatus(player,site,inspectionId,false);
        if(!status.done())return List.of();
        var graph=GraphStorage.in(player.serverLevel()).graph;
        if(site.original().stream().anyMatch(s->s.equals(graph.segment(s.edge().id()))))return List.of();
        var roads=group(graph,site.center());
        long count=roads.stream().filter(s->s.edge().interchange()!=null).count();
        boolean complete=count>=expectedTemplatePieces&&EndpointFeedbackFixture.approaches(roads).size()==4;
        if(complete)stopConstructionProfile();
        return complete?roads:List.of();
    }
    public static void stopConstructionProfile(){ConstructionProfile.finish();}
    /** Read-only diagnostics for the exact site and owner; never resume or
     * mutate a stalled job in order to make the native check pass. */
    public static String installationStatus(ServerPlayer player,Site site,int expectedTemplatePieces,UUID inspectionId){
        var status=constructionStatus(player,site,inspectionId,true);var graph=GraphStorage.in(player.serverLevel()).graph;
        var unchanged=site.original().stream().filter(s->s.equals(graph.segment(s.edge().id()))).map(s->s.edge().id()).toList();
        var roads=group(graph,site.center());long pieces=roads.stream().filter(s->s.edge().interchange()!=null).count();
        return "unchanged original IDs="+unchanged+", template pieces="+pieces+"/"+expectedTemplatePieces
                +", exterior approaches="+EndpointFeedbackFixture.approaches(roads).size()+"/4, job="+status.description()
                +", checkpoint="+checkpointState(player.serverLevel());
    }
    /** Observe the real server inspection without loading chunks, advancing
     * planning/checkpoints, or changing any part of the native success gate. */
    public static String preflightStatus(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        try{
            var inspections=ConstructionJobs.class.getDeclaredField("inspections");inspections.setAccessible(true);
            var scan=((Map<?,?>)inspections.get(store.jobs)).get(player.getUUID());
            if(scan==null)return "No inspection for owner="+player.getUUID()+" gameTime="+level.getGameTime();
            var jobField=scan.getClass().getDeclaredField("job");jobField.setAccessible(true);
            var job=(ConstructionJobs.Job)jobField.get(scan);
            require(job.owner.equals(player.getUUID()),"Read-only inspection diagnostic selected a different owner");
            int missing=0;var missingAt=new ArrayList<String>();
            if(job.needed!=null)for(long key:job.needed){
                int x=ChunkPos.getX(key),z=ChunkPos.getZ(key);
                if(level.getChunkSource().getChunkNow(x,z)==null){missing++;if(missingAt.size()<4)missingAt.add(missingChunkState(level,key,missingAt.size()<2));}
            }
            int cursor=job.steps.size();var current=cursor<job.sections.size()?job.sections.get(cursor):null;
            return "id="+job.id+" phase="+job.phase+" progress="+(Object)job.progress()+" paused="+job.paused+" message="+job.message
                    +" gameTime="+level.getGameTime()+" averageTickMs="+level.getServer().getAverageTickTime()
                    +" held="+job.held.size()+" needed="+(job.needed==null?"null":job.needed.size())+" actualMissing="+missing+" firstMissing="+missingAt
                    +" current="+(current==null?"none":current.edge().id())+" removal="+(cursor<job.removalCount)+" total="+job.sections.size()
                    +" shadow="+(job.shadow==null?"null":job.shadow.graph.edges().size()+" roads/revision "+job.shadow.graph.revision())
                    +" editBase="+(job.editBase==null?"null":job.editBase.before().size()+" before/"+job.editBase.after().size()+" after")
                    +" validation="+(job.validation==null?"null":job.validation.progress())
                    +" terrain="+(job.terrainPlan==null?"null":job.terrainPlan.progress()+" progress/"+job.terrainPlan.planned()+" planned/"+job.terrainPlan.total()+" total")
                    +" baked="+(job.bakedPlan==null?"null":job.bakedPlan.progress())
                    +(missing==0?"":" workers="+chunkWorkerState());
        }catch(ReflectiveOperationException error){throw new IllegalStateException("Cannot read actual native preflight status",error);}
    }
    private static net.minecraft.server.level.ChunkHolder visibleChunkHolder(net.minecraft.server.level.ServerLevel level,long key)throws ReflectiveOperationException{
        var visible=net.minecraft.server.level.ChunkMap.class.getDeclaredMethod("getVisibleChunkIfPresent",long.class);visible.setAccessible(true);
        return (net.minecraft.server.level.ChunkHolder)visible.invoke(level.getChunkSource().chunkMap,key);
    }
    private static String missingChunkState(net.minecraft.server.level.ServerLevel level,long key,boolean detail)throws ReflectiveOperationException{
        var holder=visibleChunkHolder(level,key);
        String at=ChunkPos.getX(key)+","+ChunkPos.getZ(key);
        if(holder==null)return at+" {visible holder=null}";
        var oldLevel=net.minecraft.server.level.ChunkHolder.class.getDeclaredField("oldTicketLevel");oldLevel.setAccessible(true);
        return at+" {ticketLevel="+holder.getTicketLevel()+" oldTicketLevel="+oldLevel.getInt(holder)+" status="+holder.getFullStatus()
                +" FULL="+chunkFutureState(holder.getFutureIfPresent(net.minecraft.world.level.chunk.ChunkStatus.FULL))
                +" fullChunk="+chunkFutureState(holder.getFullChunkFuture())
                +(detail?" chain="+firstPendingStatus(holder)+" neighbors="+neighborChunkStates(level,key):"")+"}";
    }
    private static String firstPendingStatus(net.minecraft.server.level.ChunkHolder holder){
        String previous="none";
        for(var status:net.minecraft.world.level.chunk.ChunkStatus.getStatusList()){
            var future=holder.getFutureIfPresentUnchecked(status);
            if(!future.isDone())return "{firstPending="+status+" previous="+previous+" lastAvailable="+holder.getLastAvailableStatus()+"}";
            previous=status+"="+chunkFutureState(future);
        }
        return "{allFuturesDone last="+previous+" lastAvailable="+holder.getLastAvailableStatus()+"}";
    }
    private static String neighborChunkStates(net.minecraft.server.level.ServerLevel level,long key)throws ReflectiveOperationException{
        var result=new ArrayList<String>();int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            int x=cx+dx,z=cz+dz;var holder=visibleChunkHolder(level,ChunkPos.asLong(x,z));
            if(holder==null){result.add(x+","+z+"=absent");continue;}
            var text=new StringBuilder().append(x).append(',').append(z).append("{ticket=").append(holder.getTicketLevel())
                    .append(" last=").append(holder.getLastAvailableStatus());
            for(var status:List.of(net.minecraft.world.level.chunk.ChunkStatus.INITIALIZE_LIGHT,net.minecraft.world.level.chunk.ChunkStatus.LIGHT,net.minecraft.world.level.chunk.ChunkStatus.FULL))
                text.append(' ').append(status).append('=').append(compactChunkFuture(holder.getFutureIfPresentUnchecked(status)));
            result.add(text.append('}').toString());
        }
        return result.toString();
    }
    private static String compactChunkFuture(java.util.concurrent.CompletableFuture<?> future){
        if(!future.isDone())return "pending";
        try{
            var value=future.getNow(null);
            if(value instanceof com.mojang.datafixers.util.Either<?,?> either)
                return either.left().map(v->"left:"+v.getClass().getSimpleName()).orElseGet(()->"right:"+either.right().map(String::valueOf).orElse("empty"));
            return value==null?"done:null":"done:"+value.getClass().getSimpleName();
        }catch(java.util.concurrent.CompletionException|java.util.concurrent.CancellationException error){return "failure:"+error.getClass().getSimpleName();}
    }
    /** A point-in-time read of existing worker stacks, not a sampler thread.
     * An empty light stack sample does not establish that its queues are empty. */
    private static String chunkWorkerState(){
        var states=new TreeMap<String,Integer>();var groups=new TreeMap<String,Integer>();
        for(var entry:Thread.getAllStackTraces().entrySet()){
            var thread=entry.getKey();var stack=entry.getValue();boolean worker=thread.getName().contains("Worker");int relevant=-1;
            for(int i=0;i<stack.length;i++){
                var name=stack[i].getClassName();
                if(name.startsWith("net.minecraft.world.level.lighting.")||name.equals("net.minecraft.server.level.ThreadedLevelLightEngine")
                        ||name.equals("net.minecraft.server.level.ChunkTaskPriorityQueueSorter")){relevant=i;break;}
            }
            if(worker||relevant>=0)states.merge(thread.getState().name(),1,Integer::sum);
            if(relevant<0&&(!worker||thread.getState()!=Thread.State.RUNNABLE))continue;
            int from=relevant<0?0:Math.max(0,relevant-1);var frames=new ArrayList<String>();
            for(int i=from;i<stack.length&&frames.size()<5;i++)frames.add(stack[i].toString());
            groups.merge((relevant<0?"worker ":"light/queue ")+thread.getState()+" "+String.join(" <- ",frames),1,Integer::sum);
        }
        return "{states="+states+" snapshots="+groups.entrySet().stream().sorted(Comparator.<Map.Entry<String,Integer>>comparingInt(Map.Entry::getValue).reversed())
                .limit(5).map(e->e.getValue()+"x "+e.getKey()).toList()+"}";
    }
    /** getNow observes only an already completed value. It never schedules
     * generation, joins a future, or changes the holder's status. */
    private static String chunkFutureState(java.util.concurrent.CompletableFuture<?> future){
        if(future==null)return "null";
        if(!future.isDone())return "{done=false}";
        try{
            var value=future.getNow(null);
            if(value instanceof com.mojang.datafixers.util.Either<?,?> either)
                return "{done=true left="+either.left().map(v->v.getClass().getName()).orElse("empty")
                        +" right="+either.right().map(String::valueOf).orElse("empty")+"}";
            return "{done=true value="+(value==null?"null":value.getClass().getName()+":"+value)+"}";
        }catch(java.util.concurrent.CompletionException|java.util.concurrent.CancellationException error){return "{done=true failure="+error+"}";}
    }
    private record BuildStatus(boolean done,String description){}
    private static BuildStatus constructionStatus(ServerPlayer player,Site site,UUID inspectionId,boolean details){
        var store=GraphStorage.in(player.serverLevel());
        var query=new CompoundTag();query.putString("Op","list");query.putUUID("JobId",inspectionId);
        var job=store.jobs.command(player,store,query,new CompoundTag());
        // The first poll can arrive before the server processes Confirm Build.
        if(job==null)return new BuildStatus(false,"awaiting "+inspectionId);
        var sourceIds=new HashSet<UUID>();for(var road:site.original())sourceIds.add(road.edge().id());
        require(job.owner.equals(player.getUUID())&&job.sections.stream().anyMatch(s->sourceIds.contains(s.edge().id())),
                "Confirmed inspection does not match the native owner and site: "+inspectionId);
        ConstructionProfile.observe(job);
        String state="id="+job.id+" phase="+job.phase+" paused="+job.paused+" message="+job.message
                +" applied="+job.applied+" steps="+job.steps.size()+" sections="+job.sections.size();
        if(details)state+=" "+constructionState(player.serverLevel(),job);
        require(!job.paused&&job.phase!=ConstructionJobs.Phase.ROLLBACK&&job.phase!=ConstructionJobs.Phase.CANCELLED,
                "Native construction stopped before completing this site: "+state);
        return new BuildStatus(job.phase==ConstructionJobs.Phase.DONE,state);
    }
    private static String constructionState(net.minecraft.server.level.ServerLevel level,ConstructionJobs.Job job){
        int missing=0;var first=new ArrayList<String>();
        if(job.needed!=null)for(long key:job.needed)if(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))==null){
            missing++;if(first.size()<4)first.add(ChunkPos.getX(key)+","+ChunkPos.getZ(key));
        }
        var phaseMillis=new ArrayList<String>();
        for(var p:ConstructionJobs.Phase.values())phaseMillis.add(p+"="+String.format(Locale.ROOT,"%.3f",job.nanos[p.ordinal()]/1e6));
        return "progress="+(Object)job.progress()+" held="+job.held.size()+" needed="+(job.needed==null?"null":job.needed.size())
                +" ready="+(job.needed==null?"null":job.needed.size()-missing)+" missing="+missing+" firstMissing="+first
                +" phaseAdvanceMillis="+phaseMillis+" elapsedMillis="+job.elapsedMillis+" writes="+job.writes
                +" validationReuses="+job.validationReuses+" bakedReuses="+job.bakedReuses+" bakedWorkMillis="+job.bakedWorkNanos/1e6
                +" averageTickMs="+level.getServer().getAverageTickTime()+" gameTime="+level.getGameTime();
    }
    private static Object diagnosticField(Object target,String name)throws ReflectiveOperationException{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(target);
    }
    private static String checkpointState(net.minecraft.server.level.ServerLevel level){
        try{
            var field=TerrainJournal.class.getDeclaredField("pending");field.setAccessible(true);
            var pending=((Map<?,?>)field.get(null)).get(level);if(pending==null)return "none";
            var chunks=(Collection<?>)diagnosticField(pending,"chunks");var writes=(List<?>)diagnosticField(pending,"writes");
            long waiting=writes.stream().map(java.util.concurrent.CompletableFuture.class::cast).filter(f->!f.isDone()).count();
            var flush=(java.util.concurrent.CompletableFuture<?>)diagnosticField(pending,"flush");
            return "id="+diagnosticField(pending,"id")+" queued="+diagnosticField(pending,"queued")+" chunksRemaining="+chunks.size()
                    +" writes="+writes.size()+" writesPending="+waiting+" flush="+(flush==null?"none":flush.isDone()?"done":"pending")
                    +" failure="+diagnosticField(pending,"failure");
        }catch(ReflectiveOperationException error){throw new IllegalStateException("Cannot read actual native checkpoint status",error);}
    }
    /** Test-only phase-BUILD sampler. Sampling never calls world/job methods;
     * stack reads occur every 20 ms, while output occurs only every 30 seconds
     * and on completion/shutdown. No production timing or success gate changes. */
    private static final class ConstructionProfile {
        private static final Map<UUID,Sample> samples=new LinkedHashMap<>();
        private static boolean hookAdded;
        static synchronized void observe(ConstructionJobs.Job job){
            var known=samples.get(job.id);
            if(job.phase==ConstructionJobs.Phase.BUILD&&!job.paused){
                if(known==null){
                    if(!hookAdded){Runtime.getRuntime().addShutdownHook(new Thread(ConstructionProfile::shutdown,"SR-native-profile-shutdown"));hookAdded=true;}
                    var sample=new Sample(job.id,Thread.currentThread());samples.put(job.id,sample);sample.start();
                }
            }else if(known!=null&&known.running){known.running=false;dump("completed-or-paused");}
        }
        private static synchronized void shutdown(){for(var sample:samples.values())sample.running=false;dump("shutdown");}
        static synchronized void finish(){if(samples.isEmpty())return;for(var sample:samples.values())sample.running=false;dump("phase-6-ended");}
        private static synchronized void dump(String reason){
            var text=new StringBuilder("Native phase-BUILD read-only stack profile: ").append(reason).append('\n');
            for(var sample:samples.values())text.append(sample.report());
            try{Files.writeString(Path.of("slow-construction-profile.txt"),text.toString());}
            catch(java.io.IOException error){System.out.println("[SR native build profile] output failed: "+error);}
            System.out.println("[SR native build profile] "+reason+" "+samples.values().stream().map(s->s.id+" samples="+s.count.get()).toList());
        }
        private static final class Sample implements Runnable {
            final UUID id;final Thread server;final long started=System.nanoTime();
            final java.util.concurrent.atomic.AtomicLong count=new java.util.concurrent.atomic.AtomicLong();
            final java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.LongAdder> stacks=new java.util.concurrent.ConcurrentHashMap<>();
            volatile boolean running=true;volatile long sampledAt=started;
            Sample(UUID id,Thread server){this.id=id;this.server=server;}
            void start(){var thread=new Thread(this,"SR-native-construction-profiler");thread.setDaemon(true);thread.start();}
            public void run(){
                List<Thread> watched=List.of(server);long refreshed=0,printed=started;
                try{
                    while(running&&server.isAlive()){
                        long now=System.nanoTime();
                        if(now-refreshed>=1_000_000_000L){
                            watched=Thread.getAllStackTraces().keySet().stream().filter(t->t==server||t!=Thread.currentThread()&&t.getName().startsWith("SplineRoads"))
                                    .toList();refreshed=now;
                        }
                        for(var thread:watched){
                            var frames=thread.getStackTrace();var chain=new ArrayList<String>();
                            for(int i=0;i<frames.length&&i<8;i++)chain.add(frames[i].toString());
                            String key=thread.getName()+" "+thread.getState()+" "+String.join(" <- ",chain);
                            stacks.computeIfAbsent(key,k->new java.util.concurrent.atomic.LongAdder()).increment();
                        }
                        sampledAt=now;count.incrementAndGet();
                        if(now-printed>=30_000_000_000L){dump("interval");printed=now;}
                        Thread.sleep(20);
                    }
                }catch(InterruptedException ignored){Thread.currentThread().interrupt();}
                finally{running=false;dump("stopped");}
            }
            String report(){
                var text=new StringBuilder("job=").append(id).append(" seconds=").append(String.format(Locale.ROOT,"%.3f",(sampledAt-started)/1e9))
                        .append(" samples=").append(count.get()).append(" running=").append(running).append('\n');
                stacks.entrySet().stream().sorted(Comparator.<Map.Entry<String,java.util.concurrent.atomic.LongAdder>>comparingLong(e->e.getValue().sum()).reversed())
                        .limit(60).forEach(e->text.append(e.getValue().sum()).append(" x ").append(e.getKey()).append('\n'));
                return text.toString();
            }
        }
    }
    private static List<RoadGraph.Segment> group(RoadGraph graph,Point3 center){
        var candidate=graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().style()==InterchangeLayout.Style.CLOVERLEAF&&!e.profile().roadClass().connector())
                .map(e->graph.segment(e.id())).min(Comparator.comparingDouble(s->RampMouths.project(s.ribbon(),center).distance())).orElse(null);
        if(candidate==null||RampMouths.project(candidate.ribbon(),center).distance()>100)return List.of();
        var id=candidate.edge().interchange().group();
        var main=graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().group().equals(id)).map(e->graph.segment(e.id())).toList();
        var nodes=new HashSet<UUID>();for(var road:main){nodes.add(road.start().id());nodes.add(road.end().id());}
        var result=new ArrayList<>(main);
        for(var edge:graph.edges())if(edge.interchange()==null){var road=graph.segment(edge.id());if(nodes.contains(road.start().id())||nodes.contains(road.end().id()))result.add(road);}
        return List.copyOf(result);
    }
    public static Inspection verify(Collection<RoadGraph.Segment> input,Site site){
        for(var original:site.original()){
            var profile=original.edge().profile();
            require(profile.roadClass()==CrossSection.RoadClass.ORDINARY&&LaneTapers.lanes(profile).size()==6,"Native source must retain six ordinary motor lanes");
            require(profile.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.PLANTING),"Native source is missing the actual central planting band");
        }
        var roads=List.copyOf(input);var geometry=DiamondFeedbackFixture.verifyGeometry(roads);var actual=DiamondFeedbackFixture.verifySlowGeometry(roads);
        if(Boolean.getBoolean("sr.slowControl")){
            var layout=RampMouths.layout(roads);
            require(geometry.slowMouths().isEmpty()&&actual.walkCutSamples()==0&&actual.cycleFloors().isEmpty()
                &&roads.stream().noneMatch(r->!r.edge().cycleSpans().isEmpty()),"Unexpected slow cuts or floors on control");
            var views=new ArrayList<View>();
            for(boolean exit:List.of(true,false)){
                var mouth=layout.mouths().stream().filter(m->m.start()==exit&&m.origin().y()<site.center().y()+5).findFirst().orElseThrow();
                var at=mouth.rampAt(Math.max(18,mouth.nose()-8));
                views.add(new View(exit?"plain-exit":"plain-merge",at.center(),yaw(at)+25,58,88));
            }
            return new Inspection(List.copyOf(views),0,0,0,0,0,0);
        }
        require(!geometry.slowMouths().isEmpty(),"Completed cloverleaf has no actual native slow crossing");
        require(actual.walkCutSamples()>0&&!actual.cycleFloors().isEmpty(),"Actual ramp surfaces at sidewalk cuts or lowered cycle floors are missing");
        var layout=RampMouths.layout(roads);var views=new ArrayList<View>();int pieces=0,samples=0,seams=0,openings=0,hosts=0;
        for(var road:roads)openings+=(int)road.edge().tapers().stream().filter(LaneTapers.Span::opening).count();
        for(var run:layout.alignments()){
            if(run.laneConnector()||run.pieces().stream().noneMatch(r->!r.edge().cycleSpans().isEmpty()))continue;
            hosts++;boolean upper=run.path().station(run.path().length()/2).center().y()>site.center().y()+5;
            String level=upper?"upper":"lower";boolean entrance=false;
            for(var road:run.pieces()){
                var path=road.ribbon();if(road.edge().cycleSpans().isEmpty())continue;pieces++;
                var decks=road.edge().form()==null?RoadEnvelope.decks(path,road.edge().profile(),5):road.edge().surfaceForm().decks(road.start().position(),5);
                var index=new DeckClipIndex(decks);
                for(var span:road.edge().cycleSpans()){
                    var band=road.edge().profile().bands().stream().filter(b->b.id().equals(span.band())).findFirst().orElseThrow();
                    for(var row:path.stations())if(row.length()>=Math.max(0,span.start())&&row.length()<=Math.min(path.length(),span.end())){
                        for(double fraction:new double[]{.2,.5,.8}){
                            double lateral=span.left()+(span.right()-span.left())*fraction;
                            var point=path.band(row,lateral).at(lateral).add(new Point3(0,band.height(),0));
                            var nearby=new ArrayList<RoadEnvelope.Deck>();index.collect(point,point,point,point,nearby);
                            require(nearby.stream().anyMatch(f->covers(f,point,.04)),"Actual cycle underpass floor is missing: "+point);samples++;
                        }
                    }
                    if(!entrance&&span.start()>=0&&span.start()<path.length()){
                        double meter=Math.min(path.length(),(span.start()+span.from())/2),lateral=(span.left()+span.right())/2;
                        var row=path.station(meter);var point=path.band(row,lateral).at(lateral).add(new Point3(0,band.height(),0));
                        views.add(new View(level+"-cycle-entrance",point,yaw(row),43,78));entrance=true;
                        var before=run.path().station(Math.max(8,RampMouths.project(run.path(),path.station(span.start()).center()).station().length()-18));
                        views.add(new View(level+"-six-lane-green-cycle-walk",before.center(),yaw(before)+20,55,82));
                    }
                }
            }
            for(int i=1;i<run.pieces().size();i++){
                var a=run.pieces().get(i-1);var b=run.pieces().get(i);double x=-a.edge().profile().width()/2;
                for(var band:a.edge().profile().bands()){
                    double middle=x+band.width()/2;x+=band.width();if(band.kind()!=CrossSection.Kind.CYCLE)continue;
                    if(a.edge().cycleSpans().isEmpty()&&b.edge().cycleSpans().isEmpty())continue;
                    double other=bandMiddle(b.edge().profile(),band.id());var pa=a.ribbon();var pb=b.ribbon();
                    var left=pa.band(pa.station(pa.length()),middle).at(middle).add(new Point3(0,band.height(),0));
                    var right=pb.band(pb.station(0),other).at(other).add(new Point3(0,band.height(),0));
                    require(left.distance(right)<.025,"Cycle floor jumps across a saved work seam: "+left+" / "+right);seams++;
                }
            }
            var mouth=layout.mouths().stream().filter(m->m.host().pieces().get(0).edge().alignment().equals(run.pieces().get(0).edge().alignment()))
                    .filter(m->{var tip=m.start()?m.ramp().pieces().get(0).start():m.ramp().pieces().get(m.ramp().pieces().size()-1).end();return tip.socket()!=null&&tip.socket().slowCrossing();}).findFirst().orElseThrow();
            var at=mouth.hostAt(Math.max(18,mouth.nose()-8));var near=mouth.rampAt(Math.max(18,mouth.nose()-8)).center();
            var crossing=actual.crossings().stream().min(Comparator.comparingDouble(p->p.distance(near))).orElseThrow();
            views.add(new View(level+"-walk-crossing",crossing,yaw(at)+35,58,88));
        }
        require(hosts==(site.upperSlow()?2:1),"Cycle underpasses did not survive on every selected slow main road: "+hosts);
        require(samples>0&&seams>0&&openings>0,"Slow routing did not create continuous floors and opened separators");
        return new Inspection(List.copyOf(views),geometry.slowMouths().size(),pieces,samples,seams,openings,actual.walkCutSamples());
    }
    /** Exercise the real atomic graph file writer and complete-world reader,
     * without redirecting or marking the active world's own storage clean. */
    public static Inspection verifySaved(ServerPlayer player,Site site)throws java.io.IOException{
        var store=GraphStorage.in(player.serverLevel());var original=group(store.graph,site.center());
        var snapshot=GraphStorage.read(store.save(new CompoundTag()));snapshot.setDirty();
        var file=Files.createTempFile("sr-slow-interchange-",".dat");
        try{
            snapshot.save(file.toFile());var restored=GraphStorage.read(NbtIo.readCompressed(file.toFile()).getCompound("data"));
            var after=group(restored.graph,site.center());require(original.size()==after.size(),"Saved slow interchange lost a road");
            for(var road:original){
                var loaded=restored.graph.segment(road.edge().id());require(loaded!=null&&GraphStorage.writeSegment(road).equals(GraphStorage.writeSegment(loaded)),"Saved slow geometry/socket/marking metadata changed");
            }
            return verify(after,site);
        }finally{Files.deleteIfExists(file);}
    }
    private static double bandMiddle(CrossSection profile,String id){double x=-profile.width()/2;for(var b:profile.bands()){if(b.id().equals(id))return x+b.width()/2;x+=b.width();}throw new IllegalStateException("Saved cycle band disappeared: "+id);}
    private static float yaw(RoadRibbon.Station row){var forward=RampMouths.tangent(row);return (float)Math.toDegrees(Math.atan2(-forward.z(),forward.x()));}
    private static boolean covers(RoadEnvelope.Deck face,Point3 p,double tolerance){
        var a=face.a();var b=face.b();var c=face.c();double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z(),area=bx*cz-bz*cx;
        if(Math.abs(area)<1e-12)return false;double px=p.x()-a.x(),pz=p.z()-a.z(),u=(px*cz-pz*cx)/area,v=(bx*pz-bz*px)/area;
        return u>=-1e-7&&v>=-1e-7&&u+v<=1+1e-7&&Math.abs(a.y()+(b.y()-a.y())*u+(c.y()-a.y())*v-p.y())<tolerance;
    }
    private static void require(boolean value,String why){if(!value)throw new IllegalStateException(why);}
    private SlowInterchangeFixture(){}
}
