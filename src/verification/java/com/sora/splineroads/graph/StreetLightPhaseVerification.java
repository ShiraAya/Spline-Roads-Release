package com.sora.splineroads.graph;

import java.util.*;

/** Lamp spacing must survive reversing a drawing and splitting it for streamed construction. */
public final class StreetLightPhaseVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64,z));}
    private static RoadGraph.Segment road(UUID owner,RoadGraph.Node a,RoadGraph.Node b){
        var path=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.DEFAULT);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),path.out(),path.in(),profile,5));
    }
    private static List<Double> locations(Collection<RoadGraph.Segment> roads,Map<UUID,Double> phases){
        var result=new ArrayList<Double>();
        for(var road:roads)for(var lamp:StreetLights.candidates(road,0,0,null,phases.get(road.edge().id())))
            if(lamp.style()==1)result.add(lamp.foot().x());
        result.sort(Double::compare);return result;
    }
    private static List<Double> streamed(List<RoadGraph.Segment> parts,RoadGraph.Segment old,boolean fullRoute){
        var installed=new ArrayList<RoadGraph.Segment>();installed.add(old);var positions=new ArrayList<Double>();
        for(var part:parts){
            var phase=StreetLights.phases(List.of(part),installed,fullRoute?parts:List.of()).get(part.edge().id());
            var lights=StreetLights.candidates(part,0,0,null,phase);
            lights.stream().filter(l->l.style()==1).forEach(l->positions.add(l.foot().x()));
            installed.add(new RoadGraph.Segment(part.start(),part.end(),part.edge().withStreetLights(lights)));
        }
        positions.sort(Double::compare);return positions;
    }
    public static int run(){
        checks=0;var owner=UUID.randomUUID();var a=node(0,0);var joint=node(60,0);var far=node(120,0);
        var base=road(owner,a,joint);var old=new RoadGraph.Segment(base.start(),base.end(),base.edge().withStreetLights(StreetLights.candidates(base,0,0)));
        var reverse=RoadJunctions.continueMarkings(List.of(road(owner,far,joint)),List.of(old)).get(0);
        var raw=StreetLights.candidates(reverse,0,0).stream().filter(l->l.style()==1).mapToDouble(l->l.foot().x()).min().orElseThrow();
        check(Math.abs(raw-56-11)<1e-8,"Regression did not reproduce the 11 m gap from reversed paint phase");
        for(boolean split:new boolean[]{false,true}){
            var parts=split?RoadJunctions.workSections(reverse,40):List.of(reverse);
            var positions=locations(parts,StreetLights.phases(parts,List.of(old)));
            check(positions.size()==2&&Math.abs(positions.get(0)-80)<1e-8&&Math.abs(positions.get(1)-104)<1e-8,
                    "Reverse drawing did not continue the existing 24 m lamp grid");
            check(parts.stream().mapToDouble(s->s.edge().paintPhase()).min().orElseThrow()==reverse.edge().paintPhase(),
                    "Lamp continuity rewrote the dashed marking phase");
        }
        var stages=RoadJunctions.workSections(reverse,40);
        check(!streamed(stages,old,false).equals(List.of(80d,104d)),"Streamed regression did not cover planning the distant section first");
        check(streamed(stages,old,true).equals(List.of(80d,104d)),"Streamed sections lost the existing lamp grid at the far endpoint");
        var forward=RoadJunctions.continueMarkings(List.of(road(owner,joint,far)),List.of(old));
        check(locations(forward,StreetLights.phases(forward,List.of(old))).equals(List.of(80d,104d)),"Forward continuation changed its regular lamp grid");
        var narrower=new RoadGraph.Segment(old.start(),old.end(),old.edge().withProfile(StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.DEFAULT)));
        check(streamed(stages,narrower,true).equals(List.of(80d,104d)),"Changing the number of mainline lanes reset the lamp grid across sections");
        var side=road(owner,joint,node(60,60));
        check(StreetLights.phases(List.of(side),List.of(old)).get(side.edge().id())==side.edge().paintPhase(),
                "A perpendicular crossing inherited another road's lamp phase");
        var repeat=new RoadGraph.Segment(old.start(),old.end(),old.edge().withStreetLights(List.of()));
        check(locations(List.of(repeat),StreetLights.phases(List.of(repeat),List.of(old))).equals(List.of(8d,32d,56d)),
                "Replanning a lit road shifted its existing lamp grid");
        System.out.println("Street light phase checks="+checks);return checks;
    }
    public static void main(String[]args){run();}
    private StreetLightPhaseVerification(){}
}
