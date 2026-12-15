package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Real deck validation for automatic overpasses, underpasses and self-crossing ramps. */
public final class ClearanceRouteVerification {
    private static int checks;
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static final CrossSection HOST=new CrossSection("clearance_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("clearance_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,140002),x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double fraction){return new LaneJunctions.Target(host,
            LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow(),fraction,0,0);}
    private static Point3 point(LaneJunctions.Target t){var r=t.host().ribbon();return r.station(r.length()*t.parameter()).at(t.lane().center());}
    private record Scene(RoadGraph.Segment a,RoadGraph.Segment b,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft){}
    private static Scene scene(){
        var a=road(new Point3(-240,64,0),new Point3(-24,64,0),HOST);var b=road(new Point3(0,64,24),new Point3(0,64,240),HOST);
        var from=target(a,.6);var to=target(b,.4);return new Scene(a,b,from,to,road(point(from),point(to),RAMP));
    }
    private static RampRouting.ClearanceSurvey survey(Collection<RoadGraph.Segment> roads,double min,double max,double ground,boolean excavatable){
        record Host(UUID alignment,List<RoadEnvelope.Deck> faces){}
        var hosts=roads.stream().map(r->new Host(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var host:hosts)for(var face:host.faces()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,host.alignment(),"测试道路",face));
            }
            return new RampRouting.Clearance(min,max,ground,excavatable,obstacles);
        };
    }
    private static void validate(Scene scene,List<RoadGraph.Segment> route,List<RoadGraph.Segment> context){
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:context)roads.put(host.edge().id(),host);
        var from=new LaneJunctions.Choice(scene.a().edge().id(),scene.from().lane().id(),0,0);
        var to=new LaneJunctions.Choice(scene.b().edge().id(),scene.to().lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),roads.values(),i==0,i+1==route.size(),from,to,false,RampOptions.DEFAULT);
            for(var old:edit.before())roads.remove(old.edge().id());for(var next:edit.after())roads.put(next.edge().id(),next);
        }
        try(var index=new SpatialRoads()){
            index.installAll(roads.values());for(var road:roads.values())index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
            check(true,"committed deck geometry clears every other road and its own spans");
        }
    }
    private static void crossing(String name,double obstacleY,double min,double max,double ground,boolean excavatable,boolean above){
        var scene=scene();var cross=road(new Point3(-180,obstacleY,56),new Point3(-12,obstacleY,56),HOST);
        var context=List.of(scene.a(),scene.b(),cross);
        var fitted=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),RampOptions.DEFAULT,survey(context,min,max,ground,excavatable),context);
        var route=fitted.segments();
        check(fitted.generatedVia().size()<=254,"automatic crossing controls fit the existing Via budget");
        check(fitted.generatedVia().equals(route.subList(0,route.size()-1).stream().map(r->r.end().position()).toList()),"automatic handles retain actual fitted span nodes in route order");
        check(fitted.generatedVia().stream().anyMatch(p->Math.abs(p.y()-64)>1),"automatic height avoidance returns editable raised or lowered controls");
        validate(scene,route,context);
        var path=CircularRoute.ribbon(route.stream().map(RoadGraph.Segment::curve).toList());
        double near=path.stations().stream().filter(s->s.center().z()>=52&&s.center().z()<=60).mapToDouble(s->s.center().y()).average().orElseThrow();
        check(above?near>obstacleY+5.35:near<obstacleY-5.35,"correct crossing layer: "+name+" at "+near);
        check(route.stream().allMatch(r->r.edge().structure()==RoadGraph.Structure.AUTO),"automatic excavation/bridge planning remains enabled");
        System.out.printf(Locale.ROOT,"clearance %s: crossing average Y %.3f, %d spans%n",name,near,route.size());
    }
    private static void authoredAndSelf(){
        var scene=scene();var context=List.of(scene.a(),scene.b());
        var via=List.of(new Point3(-100,64,20),new Point3(-80,64,35),new Point3(-40,64,75),
                new Point3(-40,64,90),new Point3(-60,64,100),new Point3(-85,64,90),new Point3(-85,64,75),
                new Point3(-40,64,30),new Point3(-20,64,30),new Point3(-10,64,50),new Point3(-12,64,85));
        var loop=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,RampOptions.Connection.LOOP);
        var fitted=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),via,loop,survey(context,0,100,0,true),context);var route=fitted.segments();
        check(fitted.generatedVia().isEmpty(),"explicit controls are not replaced by automatically inserted handles");
        validate(scene,route,context);
        for(var p:via)check(route.stream().anyMatch(r->r.start().position().distance(p)<1e-7||r.end().position().distance(p)<1e-7),"self crossing keeps explicit control XYZ");
        check(route.stream().anyMatch(r->Math.abs(r.start().position().y()-64)>1),"self crossing actually changes height between controls");
        var cross=road(new Point3(-180,64,56),new Point3(-12,64,56),HOST);var all=List.of(scene.a(),scene.b(),cross);
        boolean blocked=false;
        try{RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(new Point3(-42,64,56)),RampOptions.DEFAULT,survey(all,0,100,0,true),all);}
        catch(RoadEnvelope.Conflict failure){blocked=failure.getMessage().contains("控制点");}
        check(blocked,"impossible explicit height reports the authored control instead of moving it");
        var pinned=new ArrayList<>(via);pinned.add(2,new Point3(-60,64,55));pinned.add(8,new Point3(-60,64,55));blocked=false;
        try{RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),pinned,loop,survey(context,0,100,0,true),context);}
        catch(RoadEnvelope.Conflict failure){blocked=failure.getMessage().contains("控制点")&&failure.getMessage().contains("自身交叉");}
        check(blocked,"two fixed crossing controls report their impossible self-clearance");
        var start=scene.draft().start().position();var mouthPoint=new Point3(start.x()+3,start.y()+.01,start.z());blocked=false;
        var lead=new Point3(start.x()+12,start.y(),start.z());var leaving=new Point3(start.x()+26,start.y(),start.z()+12);
        try{RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(mouthPoint,lead,leaving),RampOptions.DEFAULT,survey(context,0,100,0,true),context);}
        catch(RoadEnvelope.Conflict failure){blocked=failure.getMessage().contains("控制点")&&failure.getMessage().contains("接入区");}
        check(blocked,"a one-centimetre authored height conflict in the mouth is not silently flattened");
        var precise=new Point3(start.x()+3,start.y()+.0000005,start.z());
        var exact=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(precise,lead,leaving),RampOptions.DEFAULT,survey(context,0,100,0,true),context).segments();
        check(exact.stream().anyMatch(r->r.start().position().distance(precise)<1e-10||r.end().position().distance(precise)<1e-10),"even a control within numeric mouth tolerance retains its authored Y");
        System.out.println("clearance self crossing and locked authored height: PASS");
    }
    private static void editableMode(RampOptions.Connection connection){
        var scene=scene();var cross=road(new Point3(-180,64,56),new Point3(-12,64,56),HOST);var context=List.of(scene.a(),scene.b(),cross);
        var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,connection);var survey=survey(context,0,120,0,true);
        var fitted=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),options,survey,context);
        check(!fitted.generatedVia().isEmpty()&&fitted.generatedVia().size()<=254,"outer automatic controls fit the existing Via budget");
        validate(scene,fitted.segments(),context);
        var edited=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),fitted.generatedVia(),options,survey,context);
        for(var point:fitted.generatedVia())check(edited.segments().stream().anyMatch(r->r.start().position().distance(point)<1e-8||r.end().position().distance(point)<1e-8),"outer edit keeps every generated control XYZ");
        validate(scene,edited.segments(),context);
        System.out.printf(Locale.ROOT,"outer %s editable round trip: %d automatic spans, %d controls, %d edited spans%n",connection,fitted.segments().size(),fitted.generatedVia().size(),edited.segments().size());
    }
    public static int run(){
        checks=0;crossing("forced overpass",64,62,120,60,true,true);crossing("forced underpass",64,0,66,0,true,false);
        crossing("lower detour in air",66,0,100,0,true,false);crossing("automatic excavation",64,0,66,63,true,false);authoredAndSelf();
        editableMode(RampOptions.Connection.NON_DIRECTIONAL);editableMode(RampOptions.Connection.LOOP);
        checks+=RampBoundaryClearanceVerification.run();
        System.out.println("Clearance route checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private ClearanceRouteVerification(){}
}
