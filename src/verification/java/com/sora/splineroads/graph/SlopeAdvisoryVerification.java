package com.sora.splineroads.graph;

import java.util.*;
import com.sora.splineroads.legacy22.RailwayCrossings;
import com.sora.splineroads.legacy22.RoadGeometry.*;

/** Steep authored roads are valid; their geometry and clearance still have to exist. */
public final class SlopeAdvisoryVerification {
    private static final UUID OWNER=new UUID(0,11);
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection section,RoadGraph.Structure structure){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);
        var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,start.id(),end.id(),curve.out(),curve.in(),section,5,structure));
    }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static int run(){
        var steep=road(new Point3(0,10,0),new Point3(40,70,0),CrossSection.TWO_LANE,RoadGraph.Structure.AUTO);
        var mesh=ClassicRoads.mesh(steep);
        check(mesh.samples().size()>=2&&Math.abs(mesh.last().center().y()-mesh.first().center().y()-60)<1e-7,
                "steep native road was rejected or flattened by the shared geometry kernel");
        var profile=CrossSection.TWO_LANE.withBridge(new BridgeDesign.Settings(BridgeDesign.Type.STANDARD,24,0,.08));
        var elevated=road(steep.start().position(),steep.end().position(),profile,RoadGraph.Structure.ELEVATED);
        var prepared=BridgeDesign.prepare(List.of(elevated));
        check(prepared.get(0).start().equals(elevated.start())&&prepared.get(prepared.size()-1).end().equals(elevated.end()),
                "a grade suggestion changed fixed bridge endpoints");
        var tunnel=road(new Point3(0,60,0),new Point3(60,60,0),CrossSection.TWO_LANE.withBridge(
                new BridgeDesign.Settings(BridgeDesign.Type.STANDARD,24,0,.05,30)),RoadGraph.Structure.TUNNEL);
        var dipping=BridgeDesign.prepare(List.of(tunnel));
        check(dipping.stream().flatMap(s->s.ribbon().stations().stream()).anyMatch(s->s.center().y()<31),
                "short tunnel dip was blocked by a grade suggestion");
        var first=road(new Point3(0,10,0),new Point3(150,10,0),CrossSection.TWO_LANE,RoadGraph.Structure.AUTO);
        var last=road(new Point3(90,70,-50),new Point3(90,70,90),CrossSection.TWO_LANE,RoadGraph.Structure.AUTO);
        var from=new LaneJunctions.Target(first,LaneTapers.lanes(first.edge().profile()).get(1),0,0,0);
        var to=new LaneJunctions.Target(last,LaneTapers.lanes(last.edge().profile()).get(1),1,0,0);
        var ramp=road(first.start().position(),last.end().position(),StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(s->s.id().equals("r1")).findFirst().orElseThrow(),RoadGraph.Structure.AUTO);
        var route=RampRouting.fit(ramp,from,to,(p,r,y)->Double.NEGATIVE_INFINITY);
        check(route.get(0).start().equals(ramp.start())&&route.get(route.size()-1).end().equals(ramp.end()),"steep ramp lost its attachments");
        var clearing=RampRouting.fit(ramp,from,to,(p,r,y)->p.x()>50&&p.x()<55?100:Double.NEGATIVE_INFINITY);
        check(clearing.stream().flatMap(s->s.ribbon().stations().stream()).anyMatch(s->s.center().y()>=99.99),
                "removing the slope limit also removed required obstacle clearance");
        try{RampRouting.fit(ramp,from,to,(p,r,y)->p.x()<3?30:Double.NEGATIVE_INFINITY);
            throw new AssertionError("obstructed fixed mouth was silently allowed");}
        catch(RoadEnvelope.Conflict expected){check(expected.getMessage().contains("净空"),"fixed mouth must fail on clearance, not grade");}
        var shortUnderpass=CycleUnderpass.fit("cycle",4,8,List.of(new CycleUnderpass.Core(8,12,5.15)),-.1,20);
        check(shortUnderpass.size()==1&&shortUnderpass.get(0).start()==0&&shortUnderpass.get(0).end()==20,
                "a steep but connected bicycle approach was rejected by its advisory grade");
        return 7+railwayApproaches();
    }
    private static Mesh straightCrossingRoad(double halfLength,boolean rail){
        var settings=new Settings(Mode.STRAIGHT,rail?Style.RAILBED:Style.O2_YELLOW,rail?4:9,.5,.35,90)
                .structure(Structure.GROUND);
        settings=settings.options(settings.options().infrastructure(settings.options().infrastructure().grade(.0001)));
        V first=rail?new V(0,50.7,-halfLength):new V(-halfLength,50,0);
        V last=rail?new V(0,50.7,halfLength):new V(halfLength,50,0);
        V right=rail?new V(1,0,0):new V(0,0,-1);
        return com.sora.splineroads.legacy22.RoadRibbon.mesh(List.of(
                new Sample(first,right,0,settings.width()/2),
                new Sample(last,right,2*halfLength,settings.width()/2)),settings);
    }
    private static int railwayApproaches(){
        var rail=straightCrossingRoad(10,true);
        for(double halfLength:new double[]{10,2.25}){
            var road=straightCrossingRoad(halfLength,false);
            var surfaces=RailwayCrossings.surfaces(road,List.of(rail));
            check(surfaces.size()==1,"rail crossing was lost when its advisory approach could not fit");
            var configured=new Mesh(road.samples(),road.settings().options(road.settings().options().levelCrossings(surfaces)),
                    road.min(),road.max(),road.length(),road.closed());
            var shaped=RailwayCrossings.shape(configured);
            check(shaped.first().center().equals(road.first().center())&&shaped.last().center().equals(road.last().center()),
                    "short rail crossing changed its fixed road endpoints");
            var crossing=surfaces.get(0);
            for(double at:new double[]{crossing.from(),(crossing.from()+crossing.to())/2,crossing.to()})
                check(Math.abs(com.sora.splineroads.legacy22.RoadStructures.sample(shaped,at).center().y()-50.7)<1e-7,
                        "short approach sampling left a gap or lip at the rail bed");
            double maxGrade=0;for(int i=1;i<shaped.samples().size();i++){
                var delta=shaped.samples().get(i).center().sub(shaped.samples().get(i-1).center());
                maxGrade=Math.max(maxGrade,Math.abs(delta.y())/delta.horizontalLength());
            }
            check(maxGrade>.0001,"crossing did not exercise a grade above its suggestion");
            if(halfLength<3)check(maxGrade>2,"sub-metre approach no longer exercises the old steep-grade gate");
        }
        try{RailwayCrossings.surfaces(straightCrossingRoad(2,false),List.of(rail));
            throw new AssertionError("a rail bed above a fixed endpoint was accepted with zero connection space");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("端点"),
                "zero-space railway crossing should fail on its fixed endpoint, not a grade limit");}
        return 3;
    }
    public static void main(String[] args){System.out.println("Slope advisory checks: "+run());}
    private SlopeAdvisoryVerification(){}
}
