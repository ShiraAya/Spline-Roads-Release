package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** Compiles against the unmodified 15.26.1 main sources as well as the new build. */
public final class CustomFacilityLegacyScene {
    public static final String WORLD="SR-Facility-Legacy";
    public static final Point3 STUDIO=new Point3(8,-60,8);
    private static final UUID BENCH=UUID.fromString("6f628646-410a-4e34-892d-3dd02a66ab8e");
    private static final UUID BLOCK=UUID.fromString("5c2ed4b5-afa8-4282-b389-7ad3fd7a8896");
    public static void build(ServerPlayer p){
        var level=p.serverLevel();var store=StreetDecorStore.server(level);
        store.replace(p,null,new StreetDecor(BENCH,p.getUUID(),StreetDecor.Kind.BENCH,new Point3(15,-60,8),2));
        var at=new Point3(16,-60,8);var snap=DecorBlockSnapshot.registered(p,Blocks.OAK_STAIRS,at);
        store.replace(p,null,StreetDecor.block(BLOCK,p.getUUID(),at,6,snap.material(),false,at.y(),false,"ground",snap));
        var graph=GraphStorage.in(level);
        for(boolean left:List.of(false,true))for(boolean three:List.of(false,true)){
            var center=new Point3(128+(left?320:0),-59.96,128+(three?320:0));
            var ring=Roundabouts.create(p.getUUID(),center,30,1,left,false,RoadGraph.Structure.GROUND,5);
            var pieces=new ArrayList<>(ring);
            var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_yellow")).findFirst().orElseThrow();
            if(left){var bands=new ArrayList<>(profile.bands());Collections.reverse(bands);profile=new CrossSection("left_test",1,bands);}
            for(int idx:three?new int[]{0,3,5}:new int[]{0,2,4,6}){
                var a=ring.get(idx).start();var end=a.position().add(a.position().sub(center).mul(3));
                var b=new RoadGraph.Node(UUID.randomUUID(),end);var c=RoadCurve.line(a.position(),end);
                pieces.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND)));
            }
            for(var s:pieces)graph.graph.insert(graph.graph.revision(),s);
            graph.spatial.installAll(pieces);
        }
        graph.setDirty();aimAtSign(p);
    }
    public static void aimAtSign(ServerPlayer p){
        var graph=GraphStorage.in(p.serverLevel());var h=graph.spatial.hubs().stream().min(Comparator.comparingDouble(v->v.node().position().distance(new Point3(128,-60,98)))).orElseThrow();
        var sign=h.furniture().stream().filter(s->s.key().slot()==0).findFirst().orElseThrow();
        var pos=sign.foot();var all=sign.faces().stream().flatMap(f->java.util.stream.Stream.of(f.a(),f.b(),f.c())).filter(v->v.y()>pos.y()+5.23).toList();
        double x=(all.stream().mapToDouble(Point3::x).min().orElseThrow()+all.stream().mapToDouble(Point3::x).max().orElseThrow())*.5;
        p.getAbilities().flying=true;p.onUpdateAbilities();p.teleportTo(p.serverLevel(),x,pos.y()+4.62,pos.z()-8,0,0);
    }
    public static void verify(ServerPlayer p){
        var store=StreetDecorStore.server(p.serverLevel());
        if(store.get(BENCH).kind!=StreetDecor.Kind.BENCH||store.get(BENCH).rotation!=2||store.get(BLOCK).snapshot==null||!store.get(BLOCK).material.equals("minecraft:oak_stairs"))throw new AssertionError("Legacy facility or stair snapshot lost");
        var graph=GraphStorage.in(p.serverLevel());int checks=0;
        for(var hub:graph.spatial.hubs()){
            var local=graph.spatial.incident(hub.node().id()).stream().map(graph.graph::segment).toList();
            if(local.stream().noneMatch(s->Roundabouts.ring(s.edge().profile())))continue;
            int expected=hub.node().position().z()>280?2:3;
            var sign=hub.furniture().stream().filter(s->s.key().slot()==0).findFirst().orElseThrow();
            var fields=sign.fields().stream().filter(f->f.startsWith("arm:")).map(f->f.split("/")[0]).distinct().toList();
            if(fields.size()!=expected||fields.contains("arm:"+sign.key().port()))throw new AssertionError("sign destinations "+fields+" expected "+expected);
            if(hub.furniture().size()!=2)throw new AssertionError("unexpected in-ring sign");
            checks++;
        }
        if(checks!=14)throw new AssertionError("expected 14 posted approaches, got "+checks);
    }
}
