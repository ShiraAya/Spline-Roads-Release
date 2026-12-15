package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** A lower road's real lamps must not erase the central lamps of a separate upper deck. */
public final class StackedStreetLightingVerification {
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static RoadGraph.Segment road(double y,boolean raised){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,y,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(120,y,0));
        var curve=RoadCurve.line(a.position(),b.position());
        var p=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.DEFAULT);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1212),a.id(),b.id(),curve.out(),curve.in(),p,5,
                raised?RoadGraph.Structure.ELEVATED:RoadGraph.Structure.GROUND));
    }
    private static void installed(GraphStorage store,RoadGraph.Segment road){store.graph.insert(store.graph.revision(),road);store.spatial.install(road);}
    private static void stacked(boolean upperFirst,boolean split){
        var empty=new net.minecraft.nbt.CompoundTag();empty.putInt("Schema",1);var store=GraphStorage.read(empty);
        try{
            var old=road(upperFirst?50:40,upperFirst);
            old=new RoadGraph.Segment(old.start(),old.end(),old.edge().withStreetLights(StreetLights.candidates(old,1,1)));
            installed(store,old);
            var next=road(upperFirst?40:50,!upperFirst);
            var route=split?RoadJunctions.workSections(next,64):List.of(next);int lamps=0;
            for(var part:route){
                var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(part));
                // Elevated outside lamps carry their own brackets; every ground
                // candidate is on its planted median, so no world stub is needed.
                var planned=StreetLighting.plan(null,store,change,Map.of(),p->{throw new AssertionError("unexpected ground lookup");},route);
                var actual=planned.after().get(0);
                lamps+=actual.edge().streetLights().stream().filter(l->l.style()==1&&Math.abs(l.foot().z())<.1).count();
                installed(store,actual);
            }
            check(lamps==5,"separate roadway level lost central lamps: upperFirst="+upperFirst+", split="+split+", got="+lamps);
            check(store.graph.segment(old.edge().id()).edge().streetLights().equals(old.edge().streetLights()),"planning the other level changed existing lamps");
        }finally{store.spatial.close();}
    }
    private static void realCollisionStillBlocks(){
        var empty=new net.minecraft.nbt.CompoundTag();empty.putInt("Schema",1);var store=GraphStorage.read(empty);
        try{
            var old=road(40,false);
            old=new RoadGraph.Segment(old.start(),old.end(),old.edge().withStreetLights(StreetLights.candidates(old,1,1)));
            installed(store,old);
            var upper=road(46,true);var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(upper));
            var planned=StreetLighting.plan(null,store,change,Map.of(),p->{throw new AssertionError("unexpected ground lookup");});
            check(planned.after().get(0).edge().streetLights().stream().noneMatch(l->l.style()==1&&Math.abs(l.foot().z())<.1),
                    "different road levels exempted lamp bodies that physically intersect");
        }finally{store.spatial.close();}
    }
    public static int run(){for(boolean upperFirst:new boolean[]{false,true})for(boolean split:new boolean[]{false,true})stacked(upperFirst,split);realCollisionStillBlocks();return 5;}
    public static void main(String[] args){System.out.println("Stacked street lighting scenarios="+run());}
    private StackedStreetLightingVerification(){}
}
