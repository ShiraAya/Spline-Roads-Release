package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Grade is independent of the end plane of a snapped approach. */
public final class StructureEndVerification {
    private static final UUID OWNER=UUID.randomUUID();
    private static final CrossSection PROFILE=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"rail").withLighting(StreetLights.Config.OFF);
    private static int checks;
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));}
    private static RoadGraph.Segment make(RoadGraph.Node a,RoadGraph.Node b,RoadCurve c,CrossSection profile,RoadGraph.Structure type){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),profile,5,type));
    }
    private static void verify(boolean tunnel,boolean curve,boolean reverse,double side){
        var a=node(-96,25,0);var b=node(0,25,0);double angle=Math.toRadians(side*(curve?4.2:1.35));
        var end=node(131.15*Math.cos(angle),2,131.15*Math.sin(angle)+(curve?8*side:0));
        var host=make(a,b,RoadCurve.line(a.position(),b.position()),
                tunnel?PROFILE:PROFILE.withBridge(new BridgeDesign.Settings(BridgeDesign.Type.VIADUCT,64,0,0)),
                tunnel?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
        if(tunnel)host=new RoadGraph.Segment(a,b,host.edge().withExcavation(
                new RoadCut.Layout(true,List.of(new RoadCut.Span(0,96,6,6,6,true)))));
        var path=curve?new RoadCurve(b.position(),new Point3(44*Math.cos(angle),17,44*Math.sin(angle)),
                new Point3(end.position().x()-44,14,end.position().z()-14*side),end.position()):RoadCurve.line(b.position(),end.position());
        var approach=reverse?make(end,b,new RoadCurve(path.end(),path.in(),path.out(),path.start()),PROFILE,RoadGraph.Structure.AUTO)
                :make(b,end,path,PROFILE,RoadGraph.Structure.AUTO);
        var raw=SpatialRoads.Geometry.of(approach);
        try(var spatial=new SpatialRoads()){
            spatial.installAll(List.of(host));var structure=spatial.get(host.edge().id());
            var hits=structure.fixtures().stream().filter(p->p.surface()==RoadFixtures.Surface.CONCRETE&&
                    (tunnel?p.lining()!=null:p.width()==2.4&&p.height()==1.2)).flatMap(p->p.collision().stream())
                    .flatMap(f->raw.decks().stream().map(d->RoadEnvelope.check(f,d))).filter(Objects::nonNull).toList();
            require(!hits.isEmpty(),"unjoined slab did not strike concrete");
            if(!tunnel)require(Math.abs(hits.stream().mapToDouble(RoadEnvelope.Violation::available).min().orElseThrow()
                    +(curve?.113:.038))<.002,"unexpected beam intrusion");
            spatial.validate(raw);spatial.install(approach);
            var joined=spatial.solid(approach.edge().id());
            require(structure.fittings().stream().noneMatch(f->joined.stream().anyMatch(d->RoadEnvelope.check(f,d)!=null)),
                    "installed geometry still crosses the solid structure");
            var frame=spatial.ribbon(approach.edge().id());
            var at=frame.station(reverse?frame.length():0);
            require(Math.abs(at.at(13).x())<1e-7&&Math.abs(at.at(-13).x())<1e-7,"cross section left the actual end face");
            require(Math.abs(frame.length()-approach.ribbon().length())<1e-7,"changed authored grade or stationing");
        }
        try(var spatial=new SpatialRoads()){
            spatial.installAll(List.of(host));
            var unrelated=node(0,25,0);
            var other=make(unrelated,end,path,PROFILE,RoadGraph.Structure.AUTO);
            try{spatial.validate(SpatialRoads.Geometry.of(other));throw new AssertionError("unrelated road was allowed to pierce structure");}
            catch(RoadEnvelope.Conflict blocked){require(blocked.getMessage().contains("CONCRETE"),"unrelated solid must block");}
        }
    }
    public static void main(String[] args){
        for(boolean tunnel:new boolean[]{false,true})for(boolean curve:new boolean[]{false,true})
            for(boolean reverse:new boolean[]{false,true})for(double side:new double[]{-1,1})verify(tunnel,curve,reverse,side);
        System.out.println("Structure endpoint checks="+checks);
    }
    private StructureEndVerification(){}
}
