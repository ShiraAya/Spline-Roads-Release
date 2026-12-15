package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** A single connected ramp must choose the crossing level locally for each road. */
public final class Fix16MixedClearanceVerification {
    private static final UUID OWNER=new UUID(0,1617);
    private static int checks;
    private static final CrossSection HOST=new CrossSection("fix16_mixed_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("fix16_mixed_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment road,double fraction){return new LaneJunctions.Target(road,
            LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow(),fraction,0,0);}
    private static Point3 at(LaneJunctions.Target target){var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());}
    private static RampRouting.ClearanceSurvey survey(List<RoadGraph.Segment> roads){
        record Contact(UUID alignment,List<RoadEnvelope.Deck> faces){}
        var contacts=roads.stream().map(r->new Contact(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),5))).toList();
        return(p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var contact:contacts)for(var face:contact.faces()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,contact.alignment(),"crossing",face));
            }
            return new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,obstacles);
        };
    }
    private static void fixture(boolean firstUnder,boolean authored){
        var a=road(new Point3(-80,64,0),new Point3(40,64,0),HOST);
        var b=road(new Point3(260,64,80),new Point3(380,64,80),HOST);
        double firstY=firstUnder?66:62,secondY=firstUnder?62:66;
        var first=road(new Point3(90,firstY,-80),new Point3(90,firstY,160),HOST);
        var second=road(new Point3(210,secondY,-80),new Point3(210,secondY,160),HOST);
        var context=List.of(a,b,first,second);var from=target(a,2d/3);var to=target(b,1d/3);var draft=road(at(from),at(to),RAMP);
        var options=RampOptions.DEFAULT;var survey=survey(context);
        var controls=authored?List.of(new Point3(90,firstY+(firstUnder?-6:6),20),
                new Point3(210,secondY+(firstUnder?6:-6),100)):List.<Point3>of();
        var route=RampRouting.fitClearance(draft,from,to,controls,options,survey,context).segments();
        for(var control:controls)check(route.stream().anyMatch(r->r.start().position().distance(control)<1e-9||r.end().position().distance(control)<1e-9),
                "local over/under height controls retain their exact XYZ");
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:context)data.put(r.edge().id(),r);
        var fromPick=new LaneJunctions.Choice(a.edge().id(),from.lane().id(),0,0);var toPick=new LaneJunctions.Choice(b.edge().id(),to.lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),fromPick,toPick,false,options,route);
            for(var old:edit.before())data.remove(old.edge().id());for(var added:edit.after())data.put(added.edge().id(),added);
        }
        try(var index=new SpatialRoads()){
            index.installAll(data.values());for(var r:data.values())index.validate(index.get(r.edge().id()),Set.of(r.edge().id()));
            check(true,"all actual connected ramp and crossing deck faces clear");
        }
        var path=CircularRoute.ribbon(route.stream().map(RoadGraph.Segment::curve).toList());
        var one=path.stations().stream().filter(s->Math.abs(s.center().x()-90)<=4).toList();
        var two=path.stations().stream().filter(s->Math.abs(s.center().x()-210)<=4).toList();
        check(!one.isEmpty()&&!two.isEmpty(),"both crossing intervals sampled");
        check(one.stream().allMatch(s->firstUnder?s.center().y()<firstY-5.35:s.center().y()>firstY+5.35),"first crossing chooses its requested local level");
        check(two.stream().allMatch(s->firstUnder?s.center().y()>secondY+5.35:s.center().y()<secondY-5.35),"second crossing takes opposite level on same ramp");
        check(route.stream().anyMatch(r->r.start().position().y()>64)&&route.stream().anyMatch(r->r.start().position().y()<64),"profile actually rises and falls between mouths");
        double maxGrade=0;for(var r:route)for(int i=0;i<=16;i++){
            var t=r.curve().tangent(i/16d);maxGrade=Math.max(maxGrade,Math.abs(t.y())/Math.hypot(t.x(),t.z()));
        }
        check(maxGrade<.17,"widely separated crossings need no gratuitous vertical spike, got "+maxGrade);
        System.out.printf(Locale.ROOT,"PASS fix16 mixed %s %s then %s, first Y %.3f, second Y %.3f, max grade %.3f%%%n",authored?"authored":"automatic",firstUnder?"under":"over",firstUnder?"over":"under",one.get(one.size()/2).center().y(),two.get(two.size()/2).center().y(),maxGrade*100);
        boolean blocked=false;
        try{RampRouting.fitClearance(draft,from,to,List.of(new Point3(90,firstY,20)),options,survey,context);}
        catch(IllegalArgumentException expected){blocked=true;}
        check(blocked,"an authored knot in the first crossing deck is still rejected");
    }
    public static int run(){checks=0;for(boolean authored:new boolean[]{false,true}){fixture(true,authored);fixture(false,authored);}System.out.println("Fix16 mixed clearance checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private Fix16MixedClearanceVerification(){}
}
