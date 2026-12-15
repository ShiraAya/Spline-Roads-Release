package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.editor.client.RampControlEditor;
import java.util.*;

/** The canonical remaining-point request removes the deleted deformation.
 * EditorScreen's invalidation of RampPlanCurves is reviewed separately; this
 * class exercises the server's fresh-fit result, not an emulated mouse click. */
public final class Fix16ControlDeletionVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(0,1618);
    private static final CrossSection HOST=new CrossSection("fix16_delete_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("fix16_delete_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),p,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment road,double t){return new LaneJunctions.Target(road,LaneTapers.lanes(HOST).get(1),t,0,0);}
    private static void validate(List<RoadGraph.Segment> hosts,List<RoadGraph.Segment> route,LaneJunctions.Target from,LaneJunctions.Target to){
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:hosts)data.put(r.edge().id(),r);
        var a=new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0);var b=new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),a,b,false,RampOptions.DEFAULT,route);
            for(var r:edit.before())data.remove(r.edge().id());for(var r:edit.after())data.put(r.edge().id(),r);
        }
        try(var index=new SpatialRoads()){
            index.installAll(data.values());for(var r:data.values())index.validate(index.get(r.edge().id()),Set.of(r.edge().id()));
        }
        check(true,"remaining-point refit installs with real socket surfaces");
    }
    public static int run(){
        checks=0;var a=road(new Point3(-80,64,0),new Point3(40,64,0),HOST);
        var b=road(new Point3(220,64,100),new Point3(220,64,280),HOST);
        var from=target(a,2d/3);var to=target(b,1d/3);var hosts=List.of(a,b);
        var draft=road(new Point3(0,64,2),new Point3(218,64,160),RAMP);
        RampRouting.ClearanceSurvey free=(p,r,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of());
        var one=new Point3(40,64,16);var two=new Point3(85,64,40);var deleted=new Point3(130,74,75);
        var four=new Point3(175,64,110);var five=new Point3(205,64,140);
        var before=RampRouting.fitClearance(draft,from,to,List.of(one,two,deleted,four,five),RampOptions.DEFAULT,free,hosts).segments();
        check(before.stream().anyMatch(r->r.end().position().distance(deleted)<1e-8),"fixture's deleted control produces an actual 10m vertical deformation");
        validate(hosts,before,from,to);
        var editing=new RampControlEditor(before.stream().map(RoadGraph.Segment::curve).toList(),List.of(one,two,deleted,four,five));
        editing.remove(2);var remaining=editing.points();
        var expectedRemaining=List.of(one,two,four,five);
        check(remaining.size()==expectedRemaining.size(),"client deletion changed remaining control count");
        for(int i=0;i<remaining.size();i++)check(remaining.get(i).distance(expectedRemaining.get(i))<1e-8,"client deletion changed remaining control positions or order");
        boolean staleRejected=false;try{editing.curves();}catch(IllegalStateException expected){staleRejected=true;}
        check(staleRejected,"client deletion still permits submission of the old fitted bend");
        var after=RampRouting.fitClearance(draft,from,to,remaining,RampOptions.DEFAULT,free,hosts).segments();
        for(var p:remaining)check(after.stream().anyMatch(r->r.start().position().distance(p)<1e-8||r.end().position().distance(p)<1e-8),"remaining authored XYZ is unchanged");
        for(var r:after)for(var p:List.of(r.start().position(),r.edge().out(),r.edge().in(),r.end().position()))
            check(Math.abs(p.y()-64)<1e-8,"deleted control's old vertical deformation survives as hidden geometry");
        check(after.stream().flatMap(r->r.curve().samples(.01).stream()).mapToDouble(p->p.distance(deleted)).min().orElseThrow()>9,"deleted point is not retained as an invisible knot");
        validate(hosts,after,from,to);
        var refreshed=new RampControlEditor(after.stream().map(RoadGraph.Segment::curve).toList(),remaining);
        var inserted=refreshed.add(after.get(after.size()/2).curve().at(.5));
        check(inserted.created()&&refreshed.points().size()==5,"the refreshed route cannot accept a new control after deletion");
        var automatic=RampRouting.fitClearance(draft,from,to,List.of(),RampOptions.DEFAULT,free,hosts).segments();
        check(automatic.stream().flatMap(r->r.curve().samples(.01).stream()).allMatch(p->Math.abs(p.y()-64)<1e-8),"deleting all controls returns to the unconstrained automatic profile");
        validate(hosts,automatic,from,to);
        System.out.println("PASS fix16 deleted 10m bend disappears, four remaining XYZ preserved, clearing all resumes automatic; checks="+checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private Fix16ControlDeletionVerification(){}
}
