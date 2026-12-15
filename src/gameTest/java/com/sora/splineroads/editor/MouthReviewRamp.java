package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public final class MouthReviewRamp {
    public record Site(UUID id,Point3 lane,Point3 mid,Point3 end,Point3 focus,boolean arrival){}
    public static Site install(ServerPlayer p,boolean left,boolean slow,boolean arrival,int location){
        var origin=new Point3(520+location*460,-49,110);
        // Keep the flat test embankment stable during the editor's terrain review.
        p.serverLevel().getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_RANDOMTICKING).set(0,p.getServer());
        var base=DiamondFeedbackFixture.sixLaneSlowSection(slow,slow,false);
        var bands=new ArrayList<>(base.bands());
        if(slow){
            Collections.swap(bands,1,2);Collections.swap(bands,bands.size()-2,bands.size()-3);
            for(int i:new int[]{0,bands.size()-1}){
                var w=bands.get(i);
                bands.set(i,new CrossSection.Band(w.id(),w.kind(),CrossSection.Flow.NONE,6,.15,"minecraft:smooth_stone"));
            }
        }
        var shape=slow?new CrossSection("review_slow",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY):base;
        var profile=left?StandardSections.mirror(shape):shape;
        var a=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(-180,0,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(180,0,0)));
        double side=left?-1:1;
        var out=origin.add(new Point3(-60,0,side*8));var in=origin.add(new Point3(60,0,side*8));
        var edge=new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),out,in,profile,5,RoadGraph.Structure.GROUND);
        var road=new RoadGraph.Segment(a,b,edge);var level=p.serverLevel();
        var pos=new BlockPos.MutableBlockPos();
        for(int x=-182;x<=182;x++)for(int z=-30;z<=30;z++)
            for(int y=-60;y<-49;y++)level.setBlock(pos.set((int)origin.x()+x,y,(int)origin.z()+z),
                    (y==-50?Blocks.GRASS_BLOCK:Blocks.DIRT).defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        DiamondFeedbackFixture.daylight(p);
        var sections=RoadJunctions.workSections(road,72);
        DiamondFeedbackFixture.build(p,new EditHistory.Change(UUID.randomUUID(),List.of(),sections));
        var lane=LaneTapers.lanes(profile).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD)
                .max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
        int direction=arrival?-1:1;
        var socket=road.ribbon().station(180-direction*76).at(lane.center());
        var mid=origin.add(new Point3(direction*14,-11,side*62));
        var end=origin.add(new Point3(direction*88,-11,side*114));
        var host=sections.stream().min(Comparator.comparingDouble(r->RampMouths.project(r.ribbon(),socket).distance())).orElseThrow();
        return new Site(host.edge().id(),socket,mid,end,socket.add(new Point3(direction*45,0,side*8)),arrival);
    }
    public static void verify(ServerPlayer p,UUID alignment,boolean slow){
        var store=GraphStorage.in(p.serverLevel());
        var all=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();
        var built=all.stream().filter(s->s.edge().alignment().equals(alignment)).toList();
        if(built.isEmpty())throw new AssertionError("missing ramp "+alignment);
        var origin=built.get(0).start().position();
        var profile=all.stream().filter(r->!r.edge().laneConnector())
                .min(Comparator.comparingDouble(r->r.start().position().mix(r.end().position(),.5).distance(origin))).orElseThrow();
        var connected=new ArrayList<>(built);
        for(var r:all)if(r.edge().alignment().equals(profile.edge().alignment()))connected.add(r);
        var geometry=DiamondFeedbackFixture.verifySlowGeometry(connected);
        int spans=connected.stream().mapToInt(r->r.edge().cycleSpans().size()).sum();
        System.out.println("SR-MANUAL built="+built.size()+" cycle spans="+spans+" slow floor samples="+geometry.floorSamples()
                +" ramp/walk cuts="+geometry.walkCutSamples());
        if(slow&&(spans==0||geometry.walkCutSamples()==0))throw new AssertionError("no slow-band crossing");
        if(!slow&&(spans!=0||geometry.walkCutSamples()!=0))throw new AssertionError("unexpected slow-band crossing");
        store.setDirty();
    }
    public static boolean finished(ServerPlayer player){
        var store=GraphStorage.in(player.serverLevel());
        var t=new net.minecraft.nbt.CompoundTag();t.putString("Op","list");
        var job=store.jobs.command(player,store,t,new net.minecraft.nbt.CompoundTag());
        if(job==null)return true;
        System.out.println("SR-REPLAY job="+job.id+" phase="+job.phase+" applied="+job.applied+"/"+job.sections.size()+" "+job.message);
        if(job.active()&&job.paused){
            if(!job.message.contains("建造者离开"))throw new AssertionError(job.message);
            t.putString("Op","resume");t.putUUID("JobId",job.id);
            store.jobs.command(player,store,t,new net.minecraft.nbt.CompoundTag());
        }
        return !job.active();
    }
    public record Probe(UUID road,Point3 at){}
    /** Observe the real SR voxel cache after a fresh integrated-server world load. */
    public static List<Probe> probe(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);var index=store.spatial;
        var probes=new ArrayList<Probe>();int total=0;
        for(var e:store.graph.edges()){
            if(e.laneConnector())continue;
            var masks=index.laneMasks(e.id()).values().stream().flatMap(Collection::stream)
                    .filter(m->m.clearance()==0&&m.contact()==RoadEnvelope.Contact.SIDEWALK&&m.thickness()>.05).toList();
            if(masks.isEmpty())continue;
            var solid=index.solid(e.id());
            for(var m:masks){
                var q=m.a().add(m.b()).add(m.c()).mul(1./3);var v=q.add(new Point3(0,-m.thickness(),0));
                if(probes.stream().anyMatch(p->p.at().distance(v)<28))continue;
                if(solid.stream().anyMatch(f->f.contact()==RoadEnvelope.Contact.SIDEWALK&&
                        f.heights(v.x()-.65,v.z()-.65,v.x()+.65,v.z()+.65)!=null))continue;
                level.getChunkAt(BlockPos.containing(v.x(),v.y(),v.z()));
                var body=new net.minecraft.world.phys.AABB(v.x()-.22,v.y()-.12,v.z()-.22,v.x()+.22,v.y()+.45,v.z()+.22);
                double top=index.collisionShapes(level,body).stream().flatMap(shape->shape.toAabbs().stream())
                    .filter(a->a.intersects(body)).mapToDouble(a->a.maxY).max().orElseThrow();
                if(Math.abs(top-v.y())>.05)throw new AssertionError("collision step at "+v+" top "+top);
                var above=body.move(0,.19,0);
                if(!index.collisionShapes(level,above).isEmpty())throw new AssertionError("obstruction "+v);
                System.out.println("SR-REPLAY road="+e.id()+" motor="+v+" originalWalkY="+q.y()+" voxelTop="+top+" freeAbove=true");
                total++;probes.add(new Probe(e.id(),v));
            }
        }
        var all=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();
        boolean plain=all.stream().noneMatch(r->r.edge().profile().bands().stream().anyMatch(b->
                b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.CYCLE));
        if(!plain&&total==0)throw new AssertionError("no sidewalk cuts in save");
        if(plain||level.getServer().getWorldData().getLevelName().startsWith("SR-manual-")){
            // Pair the manual crossings with their two ordinary six-lane controls.
            int checked=0;
            for(var mouth:RampMouths.layout(all).mouths()){
                if(mouth.host().laneConnector()||mouth.host().profile().bands().stream().anyMatch(b->
                        b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.CYCLE))continue;
                var v=mouth.rampAt(14).center();
                var id=mouth.start()?mouth.ramp().pieces().get(0).edge().id()
                        :mouth.ramp().pieces().get(mouth.ramp().pieces().size()-1).edge().id();
                level.getChunkAt(BlockPos.containing(v.x(),v.y(),v.z()));
                var body=new net.minecraft.world.phys.AABB(v.x()-.22,v.y()-.15,v.z()-.22,v.x()+.22,v.y()+.45,v.z()+.22);
                double top=index.collisionShapes(level,body).stream().flatMap(shape->shape.toAabbs().stream())
                        .filter(a->a.intersects(body)).mapToDouble(a->a.maxY).max().orElseThrow();
                if(Math.abs(top-v.y())>.10)throw new AssertionError("control collision "+v+" top "+top);
                System.out.println("SR-REPLAY control="+id+" motor="+v+" voxelTop="+top);
                probes.add(new Probe(id,v));checked++;
            }
            if(checked<2)throw new AssertionError("missing plain ramp controls");
        }
        probes.sort(Comparator.comparingDouble(a->a.at().z()));
        System.out.println("SR-REPLAY verified "+total+" separated walk probes, controls="+(probes.size()-total)+", roads="+store.graph.edges().size());
        return List.copyOf(probes);
    }
    private MouthReviewRamp(){}
}
