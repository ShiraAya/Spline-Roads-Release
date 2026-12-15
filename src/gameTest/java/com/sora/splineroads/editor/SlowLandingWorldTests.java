package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Real editor request, terrain inspection, single confirmation and history replay.
 * -PslowInterchangeWorld=DIRECTIONAL_T:walk,Y:cycle,DIAMOND:both,STACK:mixed,TURBINE:both */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class SlowLandingWorldTests {
    @GameTest(template="flat_plot",batch="sr_slow_landings",timeoutTicks=100000)
    public static void directLandings(GameTestHelper h){
        String cases=System.getProperty("sr.slowInterchangeWorld","");
        if(cases.isBlank()){h.succeed();return;}
        var runner=new Runner(h,cases.split(","));
        if(cases.equals("signals")){
            runner.signals(false);runner.signals(true);h.succeed();return;
        }
        h.onEachTick(runner::tick);
    }
    static class Runner {
        final GameTestHelper h;
        final GraphStorage store;
        final ServerPlayer p;
        final String[] cases;
        int index,prior;
        long start;
        ConstructionJobs queue;
        ConstructionJobs.Job job;
        List<RoadGraph.Segment> original;
        Runner(GameTestHelper h,String[] cases){
            this.h=h;this.cases=cases;store=GraphStorage.in(h.getLevel());
            p=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRLanding"));
            p.setGameMode(GameType.CREATIVE);
        }
        void signals(boolean turn){
            var center=WideSignalFixture.install(p,turn);
            var hub=store.spatial.hub(center.id());var selected=new ListTag();
            var request=EditorNetwork.message("batchPrepare");request.putString("Op","signal");request.putUUID("Node",center.id());
            for(var id:hub.cuts().keySet()){
                var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
            }
            request.put("Selected",selected);
            var mounts=new LinkedHashMap<UUID,TrafficSignals.Mount>();
            for(var arm:TrafficSignals.approaches(hub,store.graph::segment))
                mounts.put(TrafficSignals.port(arm),new TrafficSignals.Mount(mounts.size(),hub.cuts().get(arm.segment().edge().id())));
            request.put("Signal",GraphStorage.signals(new TrafficSignals(true,23,3,1,5,mounts)));
            var preview=EditorServer.changes(p,store,request);
            DiamondFeedbackFixture.build(p,preview);
            var saved=store.graph.node(center.id()).signals();
            h.assertTrue(saved.enabled()&&saved.mounts().size()==4,"Missing saved traffic signals");
            for(var port:mounts.keySet()){
                var m=saved.mounts().get(port);
                h.assertTrue(m.installation()!=null&&m.phase()==mounts.get(port).phase(),"Changed signal phase");
            }
            System.out.println("SR_SIGNAL arms=4 lanes=8 turn="+turn+" preview=ok apply=ok");
        }
        void begin(){
            var mode=cases[index].split(":");var style=Style.valueOf(mode[0]);boolean site=mode.length>2;
            System.out.println("SR_LANDING preparing "+cases[index]);
            var center=new Point3(2000+index*2000,-60,2200);
            p.moveTo(center.x(),center.y()+10,center.z());
            var tag=EditorNetwork.message("batchPrepare");tag.putString("Op","interchange");tag.putBoolean("LayoutPreview",true);
            tag.putString("Style",style.name());tag.putBoolean("Place",!site);tag.put("Center",GraphStorage.point(center));
            var options=MainRoadOptions.defaults(style);
            for(var main:InterchangeLayout.mainRoads(style)){
                boolean enabled=!mode[1].equals("plain")&&(!mode[1].equals("mixed")||main.id().equals("main_1"));
                options=options.with(main.id(),new Options(4,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false,
                    enabled&&!mode[1].equals("cycle"),enabled&&!mode[1].equals("walk")));
            }
            original=new ArrayList<>();
            if(!site)InterchangeOptions.writeRoads(tag,style,options);
            else{
                tag.putBoolean("AdjustEndpoints",true);tag.putBoolean("AllowLowering",true);var selected=new ListTag();
                for(int i=0;i<2;i++){
                    var profile=options.get("main_"+(i+1)).profile(false);
                    double upper=i==0?(style==Style.SPUI?10:style==Style.TURBINE?14:style==Style.STACK?19:10):0;
                    boolean horizontal=i==0||style==Style.SPUI;
                    var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(horizontal?-440:0,upper,horizontal?0:-440)));
                    var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(horizontal?440:0,upper,horizontal||style.arms==3?0:440)));
                    var line=RoadCurve.line(a.position(),b.position());
                    var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),line.out(),line.in(),
                            profile,5,upper==0?RoadGraph.Structure.GROUND:RoadGraph.Structure.ELEVATED));
                    original.addAll(RoadJunctions.workSections(road,80,true));
                }
                original=DiamondFeedbackFixture.build(p,new EditHistory.Change(UUID.randomUUID(),List.of(),original)).after();
                var ids=new HashSet<UUID>();
                for(var r:original.stream().sorted(Comparator.comparingDouble(segment->segment.start().position().mix(segment.end().position(),.5).distance(center))).toList())if(ids.add(r.edge().alignment())){
                    var row=new CompoundTag();row.putUUID("Id",r.edge().id());row.putLong("Version",store.graph.versionOf(r.edge().id()));selected.add(row);
                }
                tag.put("Selected",selected);
            }
            var change=EditorServer.changes(p,store,tag);
            queue=new ConstructionJobs();queue.inspect(p,store,change,tag,new CompoundTag());
            job=InterchangeSubmissionWorldTests.inspectedJob(queue,p);prior=-1;
        }
        void tick(){
            if(job==null){begin();return;}
            var level=h.getLevel();
            if(job.phase==ConstructionJobs.Phase.PLAN&&job.needed!=null)
                for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            ConstructionJobs.advanceWithin(level,store,p,job,System.nanoTime()+8_000_000);
            if(job.paused){
                var r=job.sections.get(Math.min(job.cursor(),job.sections.size()-1));
                var piece=r.edge().interchange();
                throw new IllegalStateException(cases[index]+" "+job.phase+" "+job.cursor()+"/"+job.sections.size()+" "+
                        (piece==null?r.edge().profile().id():piece.name())+" "+job.message);
            }
            if(job.steps.size()/25>prior){prior=job.steps.size()/25;System.out.println("SR_LANDING inspection "+job.steps.size()+"/"+job.sections.size());}
            if(job.phase==ConstructionJobs.Phase.REVIEW){
                start=System.nanoTime();queue.acceptInspection(p,store,job.id,new CompoundTag());
                h.assertTrue(InterchangeConstruction.applies(job),"Expected whole transaction");
            }else if(job.phase==ConstructionJobs.Phase.DONE){
                TerrainJournal.finishQueued(level);
                double seconds=(System.nanoTime()-start)/1e9;
                var built=job.sections.subList(job.removalCount,job.sections.size()).stream().map(s->store.graph.segment(s.edge().id())).toList();
                var gap=InterchangeLandings.verify(built);
                var saved=GraphStorage.read(store.save(new CompoundTag()));
                try{
                    for(var road:built)h.assertTrue(road.equals(saved.graph.segment(road.edge().id())),"Changed after reload "+road.edge().id());
                }finally{saved.spatial.close();}
                System.out.printf(Locale.ROOT,"SR_LANDING completed %s roads=%d clearance=%.4f confirmToCheckpoint=%.3fs graphReload=ok%n",cases[index],built.size(),gap,seconds);
                queue.replay(p,store,job.id,true,new CompoundTag());
            }else if(job.phase==ConstructionJobs.Phase.CANCELLED){
                TerrainJournal.finishQueued(level);
                for(var road:original)h.assertTrue(road.equals(store.graph.segment(road.edge().id())),"Undo lost approach");
                for(var road:job.sections.subList(job.removalCount,job.sections.size()))
                    if(original.stream().noneMatch(r->r.edge().id().equals(road.edge().id())))
                        h.assertTrue(store.graph.segment(road.edge().id())==null,"Undo left road");
                System.out.println("SR_LANDING undo "+cases[index]+" ok");
                job=null;if(++index==cases.length)h.succeed();
            }
        }
    }
    private SlowLandingWorldTests(){}
}
