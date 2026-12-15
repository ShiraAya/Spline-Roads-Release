package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class JunctionTopologyWorldTests {
    private record Site(GraphStorage store,ServerPlayer player,Point3 base){}
    private static Site site(GameTestHelper h,int offset){
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var site=h.absolutePos(new BlockPos(1024+offset,0,-4710));
        var base=new BlockPos(site.getX(),level.getMinBuildHeight()+4,site.getZ());
        var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"RoadJunctionQA"));
        p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);p.moveTo(base.getX(),base.getY(),base.getZ());
        var tag=new CompoundTag();tag.putInt("Schema",1);
        return new Site(GraphStorage.read(tag),p,new Point3(base.getX()+.5,base.getY(),base.getZ()+.5));
    }
    private static RoadGraph.Segment road(Site s,double ax,double az,double bx,double bz,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),s.base.add(new Point3(ax,0,az)));
        var b=new RoadGraph.Node(UUID.randomUUID(),s.base.add(new Point3(bx,0,bz)));
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),s.player.getUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void load(Site site,RoadGraph.Segment road){
        for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
            site.player.serverLevel().getChunk(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
    }
    private static EditorServer.Candidate commit(Site site,RoadGraph.Segment road,boolean oneSide){
        load(site,road);
        var candidate=EditorServer.candidate(site.player,site.store,SpatialRoads.Geometry.of(road),null,null,oneSide);
        EditorServer.finish(site.player,candidate,site.store,new CompoundTag());
        return candidate;
    }
    private static EditHistory.Change copy(Site s,List<RoadGraph.Segment> roads,Point3 offset){
        var msg=new CompoundTag();msg.putString("Op","copy");msg.put("Offset",GraphStorage.point(offset));var selected=new ListTag();
        for(var road:roads){
            var row=new CompoundTag();var id=road.edge().id();row.putUUID("Id",id);row.putLong("Version",s.store.graph.versionOf(id));selected.add(row);
        }
        msg.put("Selected",selected);var change=EditorServer.changes(s.player,s.store,msg);
        for(var road:change.after())load(s,road);
        change=EditorServer.planStructures(s.player.serverLevel(),s.store,change);
        var after=EditorServer.validateChange(s.player,s.store,change);
        var full=TerrainEdits.prepare(s.player,s.store,change,after);
        EditorServer.applyChange(s.player,s.store,s.store.graph.revision(),full,after);
        return full;
    }

    @GameTest(template="slope_plot",timeoutTicks=500)
    public static void oppositeSingleSideArmsKeepIndependentTurns(GameTestHelper h){
        var s=site(h,0);var profile=CrossSection.TWO_LANE;
        var main=road(s,-40,0,40,0,profile);commit(s,main,false);
        commit(s,road(s,0,-35,0,0,profile),true);
        commit(s,road(s,0,35,0,0,profile),false);
        var hub=s.store.spatial.hubs().iterator().next();
        h.assertTrue(hub.node().oneSide()&&hub.cuts().size()==4,"双侧接入没有保留单边路口");
        var segments=hub.cuts().keySet().stream().map(s.store.graph::segment).toList();
        var sides=RoadJunctions.sideBranches(hub.node(),segments.stream().map(v->RoadJunctions.Arm.at(v,hub.node())).toList());
        var ports=sides.stream().map(TrafficSignals::port).collect(java.util.stream.Collectors.toSet());
        h.assertTrue(ports.size()==2&&hub.options().stream().noneMatch(t->ports.contains(t.key().from())&&ports.contains(t.key().to())),"两条支路出现横穿主路的转向");
        for(var port:ports)h.assertTrue(hub.turns().stream().anyMatch(t->t.key().from().equals(port))&&hub.turns().stream().anyMatch(t->t.key().to().equals(port)),"单侧进出车道断开");
        copy(s,segments,new Point3(95,0,0));
        var loaded=GraphStorage.read(s.store.save(new CompoundTag()));
        var twin=loaded.spatial.hubs().stream().filter(v->v.node().position().x()>s.base.x()+80).findFirst().orElseThrow();
        h.assertTrue(twin.node().mainPort()!=null&&!twin.node().mainPort().equals(hub.node().mainPort())&&twin.turns().size()==hub.turns().size(),"复制的双单边路口丢失主路或引用了原端口");
        var onlyRoad=segments.stream().filter(v->v.edge().alignment().equals(main.edge().alignment())).toList();
        var detached=copy(s,onlyRoad,new Point3(0,0,95));
        h.assertTrue(detached.after().stream().flatMap(v->List.of(v.start(),v.end()).stream()).noneMatch(RoadGraph.Node::oneSide),"单独复制主路带走了原来的路口限制");
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=500)
    public static void straightDepartureFromFiveArmSurface(GameTestHelper h){
        var s=site(h,512);var profile=CrossSection.TWO_LANE;
        commit(s,road(s,-33.443,-4.667,33.601,4.689,profile),false);
        for(double[] end:new double[][]{{-7.107,57.062},{23.004,33.356},{.244,-28.289}})
            commit(s,road(s,0,0,end[0],end[1],profile),false);
        var far=34.9;var angle=Math.toRadians(238);
        var exact=commit(s,road(s,far*Math.cos(angle),far*Math.sin(angle),-4,3,profile),false);
        var hub=exact.junctions().stream().filter(v->v.cuts().size()==6).findFirst().orElseThrow();
        var added=exact.change().after().stream().filter(v->v.start().position().distance(s.base)>34&&v.end().id().equals(hub.node().id())).findFirst().orElseThrow();
        var chord=RoadCurve.line(added.start().position(),added.end().position());
        h.assertTrue(added.edge().out().distance(chord.out())<1e-6&&added.edge().in().distance(chord.in())<1e-6,"路口表面吸附改变了直线线形");
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=900)
    public static void queuedCrossingOfCopiedWideRoad(GameTestHelper h){
        queuedCrossing(h,false);
    }
    @GameTest(template="slope_plot",timeoutTicks=900)
    public static void savedCrossingJobReplansBeforeCommit(GameTestHelper h){
        queuedCrossing(h,true);
    }
    private static void queuedCrossing(GameTestHelper h,boolean legacy){
        var s=site(h,legacy?1536:1024);var hostProfile=new CrossSection("wide_host",1,List.of(
            new CrossSection.Band("west",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,28,0,"splineroads:road/asphalt"),
            new CrossSection.Band("east",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,28,0,"splineroads:road/asphalt")));
        var first=road(s,-110,-60,-115,5,hostProfile);commit(s,first,false);
        var bed=road(s,-134,-30,-91,-30,CrossSection.TWO_LANE);var be=bed.edge();
        var rail=new RoadGraph.Edge(be.id(),be.owner(),be.start(),be.end(),be.out(),be.in(),be.profile(),5,RoadGraph.Structure.GROUND,
            new RoadGraph.RailPath(List.of("fixture"),List.of(bed.start().position(),bed.end().position())),be.leftBoundary(),be.rightBoundary());
        commit(s,new RoadGraph.Segment(bed.start(),bed.end(),rail),false);
        var original=s.store.graph.segment(first.edge().id());h.assertTrue(!original.edge().crossings().isEmpty(),"未创建原公铁道口");
        var duplicate=copy(s,List.of(original),new Point3(113,0,40)).after().get(0);
        h.assertTrue(duplicate.edge().crossings().isEmpty(),"复制件残留源公铁道口");
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_rail")).findFirst().orElseThrow();
        var proposed=road(s,81,4,-69,-3.4,section);load(s,proposed);
        var input=GraphStorage.writeSegment(proposed);
        input.putUUID("DraftId",UUID.randomUUID());input.putBoolean("ManualQueue",true);
        var queued=s.store.jobs.enqueueDraft(s.player,s.store,List.of(proposed),input,new CompoundTag());
        var store=s.store;
        if(legacy){
            var saved=store.save(new CompoundTag());var row=saved.getList("Jobs",Tag.TAG_COMPOUND).getCompound(0);
            var oldCuts=new ListTag();
            for(var old:RoadJunctions.workSections(proposed,64,true))oldCuts.add(GraphStorage.writeSegment(old));
            row.put("Sections",oldCuts);row.putString("Phase","CANCELLED");row.putString("Speed","FAST");
            store=GraphStorage.read(saved);
            var op=new CompoundTag();op.putString("Op","reviewAgain");op.putUUID("JobId",queued.id);
            var replanned=store.jobs.command(s.player,store,op,new CompoundTag());
            h.assertTrue(replanned.id.equals(queued.id)&&replanned.speed==ConstructionJobs.Speed.FAST&&replanned.buildWhenClear&&
                    replanned.draft.equals(queued.draft)&&replanned.applied==0,"复核改变了任务身份或施工设置");
            h.assertTrue(replanned.sections.get(0).edge().startPort().equals(proposed.edge().startPort())&&
                    replanned.sections.get(replanned.sections.size()-1).edge().endPort().equals(proposed.edge().endPort()),"复核改变了原道路外端口");
            queued=replanned;
        }
        var job=queued;var activeStore=store;
        h.assertTrue(job.sections.size()>1,"未实际经过后台施工分段");
        h.succeedWhen(()->{
            if(job.needed!=null)for(long key:job.needed)s.player.serverLevel().getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            for(int i=0;i<4&&job.active()&&!job.paused;i++){
                ConstructionJobs.advance(s.player.serverLevel(),activeStore,s.player,job);
                TerrainJournal.finishQueued(s.player.serverLevel());
            }
            if(job.paused)throw new IllegalStateException(job.message);
            if(job.phase==ConstructionJobs.Phase.REVIEW)job.phase=ConstructionJobs.Phase.BUILD;
            h.assertTrue(job.phase==ConstructionJobs.Phase.DONE,"等待跨路施工完成");
            h.assertTrue(activeStore.spatial.hubs().stream().anyMatch(v->v.cuts().size()==4&&v.node().position().distance(s.base)<4),"已建四臂路口缺失");
            h.assertTrue(activeStore.graph.segment(first.edge().id()).edge().crossings().size()==1,"影响了源公铁道口");
            if(legacy){
                var op=new CompoundTag();op.putString("Op","reviewAgain");op.putUUID("JobId",job.id);
                boolean refused=false;
                try{activeStore.jobs.command(s.player,activeStore,op,new CompoundTag());}
                catch(IllegalArgumentException expected){refused=expected.getMessage().contains("先回滚");}
                h.assertTrue(refused&&job.applied==job.steps.size(),"已施工任务允许重复开工");
            }
        });
    }
    private JunctionTopologyWorldTests(){}
}
