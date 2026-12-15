package com.sora.splineroads.editor;

import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Independent adversarial checks for the exact edited-cubic clearance path. */
public final class Fix15EditedMouthNegativeVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(0,150003);
    private static final CrossSection HOST=new CrossSection("fix15_mouth_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("fix15_mouth_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private record Scene(RoadGraph.Segment source,RoadGraph.Segment destination,LaneJunctions.Target from,LaneJunctions.Target to,
                         RoadGraph.Segment draft,List<RoadGraph.Segment> context){}

    private static void check(boolean condition,String why){checks++;if(!condition)throw new AssertionError(why);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment road,double parameter){
        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
        return new LaneJunctions.Target(road,lane,parameter,0,0);
    }
    private static Point3 socket(LaneJunctions.Target target){
        var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());
    }
    private static Scene scene(List<RoadGraph.Segment> other){
        var source=road(new Point3(-200,64,0),new Point3(400,64,0),HOST);
        var destination=road(new Point3(160,64,80),new Point3(160,64,240),HOST);
        var from=target(source,1d/3);var to=target(destination,.5);var context=new ArrayList<>(List.of(source,destination));context.addAll(other);
        return new Scene(source,destination,from,to,road(socket(from),socket(to),RAMP),List.copyOf(context));
    }
    private static RampRouting.ClearanceSurvey survey(Scene scene){
        record ObstacleRoad(UUID alignment,List<RoadEnvelope.Deck> decks){}
        var roads=scene.context().stream().map(r->new ObstacleRoad(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var road:roads)for(var face:road.decks()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,road.alignment(),"adversarial road",face));
            }
            return new RampRouting.Clearance(0,140,0,true,obstacles);
        };
    }
    private static List<Point3> through(boolean reenter){
        return List.of(new Point3(40,64,22),new Point3(80,64,40),new Point3(120,64,reenter?2:60),new Point3(148,64,100));
    }
    private static List<RoadCurve> curves(Scene scene,List<Point3> authored){
        var result=new ArrayList<>(ThroughRoute.curves(scene.draft().start().position(),authored,scene.draft().end().position()));
        var first=result.get(0);result.set(0,new RoadCurve(first.start(),first.start().add(new Point3(14,0,0)),first.in(),first.end()));
        int n=result.size()-1;var last=result.get(n);result.set(n,new RoadCurve(last.start(),last.out(),last.end().sub(new Point3(0,0,20)),last.end()));
        return List.copyOf(result);
    }
    private static RampRouting.Routed fit(Scene scene,List<Point3> authored,List<RoadCurve> plan){
        return RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),authored,plan,RampOptions.DEFAULT,survey(scene),scene.context());
    }
    private static void rejected(String name,Scene scene,List<Point3> authored,List<RoadCurve> plan){
        rejected(name,scene,authored,plan,survey(scene));
    }
    private static void rejected(String name,Scene scene,List<Point3> authored,List<RoadCurve> plan,RampRouting.ClearanceSurvey survey){
        try{RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),authored,plan,RampOptions.DEFAULT,survey,scene.context());throw new AssertionError(name+": a pinned collision was accepted");}
        catch(IllegalArgumentException expected){checks++;System.out.println("fix15 edited mouth negative "+name+": "+expected.getMessage());}
    }
    private static void exact(String name,List<RoadCurve> expected,RampRouting.Routed actual){
        check(actual.segments().size()==expected.size(),name+": changed cubic subdivision count");
        for(int i=0;i<expected.size();i++){
            var a=expected.get(i);var b=actual.segments().get(i).curve();
            check(a.start().distance(b.start())<1e-8&&a.out().distance(b.out())<1e-8&&a.in().distance(b.in())<1e-8&&a.end().distance(b.end())<1e-8,
                    name+": changed cubic geometry");
        }
    }
    private static void positiveAndMovedInterior(){
        var scene=scene(List.of());var authored=through(false);var plan=curves(scene,authored);
        exact("legal explicit flat route",plan,fit(scene,authored,plan));
        var editor=new RampControlEditor(plan,authored);
        var moved=editor.points().get(1).add(new Point3(0,.5,0));editor.move(1,moved);
        var result=fit(scene,editor.points(),editor.curves());
        check(result.segments().stream().anyMatch(r->r.start().position().distance(moved)<1e-8||r.end().position().distance(moved)<1e-8),
                "a moved interior authored point retains its exact XYZ");
        exact("a legal deformation wholly between authored points",editor.curves(),result);
        System.out.println("fix15 edited mouth positive: exact legal cubic, local movement and authored XYZ retained");
    }
    private static void thirdRoadAtGap(double gap){
        var extra=road(new Point3(50,64-gap,40),new Point3(105,64-gap,40),HOST);
        var scene=scene(List.of(extra));var authored=through(false);var plan=curves(scene,authored);
        if(gap<5+RoadEnvelope.THICKNESS)rejected("third road, surface gap="+gap,scene,authored,plan);
        else exact("third road with legal clearance",plan,fit(scene,authored,plan));
    }
    private static void thirdRoadInMouth(){
        // Deliberately overlap a different alignment inside the otherwise permitted source mouth.
        var extra=road(new Point3(-20,64,2),new Point3(12,64,2),HOST);
        var scene=scene(List.of(extra));var authored=through(false);
        rejected("unrelated alignment inside initial mouth",scene,authored,curves(scene,authored));
    }
    private static void reentersSource(){
        var scene=scene(List.of());var authored=through(true);
        rejected("left source then reentered same alignment",scene,authored,curves(scene,authored));
    }
    private static void unownedGeometry(){
        var extra=road(new Point3(50,64,40),new Point3(105,64,40),HOST);
        var scene=scene(List.of(extra));var authored=through(false);var base=survey(scene);
        RampRouting.ClearanceSurvey unowned=(p,r,y)->{
            var raw=base.sample(p,r,y);var obstacles=raw.obstacles().stream().map(o->extra.edge().alignment().equals(o.pavement())
                    ?new RampRouting.Obstacle(o.below(),o.above(),null,"unowned geometry",o.face()):o).toList();
            return new RampRouting.Clearance(raw.minY(),raw.maxY(),raw.terrainFloor(),raw.excavatable(),obstacles);
        };
        rejected("unowned collision triangle",scene,authored,curves(scene,authored),unowned);
    }
    private static void coincidentProvenance(){
        var scene=scene(List.of());var authored=through(false);var base=survey(scene);var stranger=UUID.randomUUID();
        RampRouting.ClearanceSurvey duplicate=(p,r,y)->{
            var raw=base.sample(p,r,y);var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var o:raw.obstacles()){
                if(scene.source().edge().alignment().equals(o.pavement()))obstacles.add(new RampRouting.Obstacle(o.below(),o.above(),stranger,"coincident unrelated alignment",o.face()));
                // The host is intentionally last: collision provenance cannot depend on query order.
                obstacles.add(o);
            }
            return new RampRouting.Clearance(raw.minY(),raw.maxY(),raw.terrainFloor(),raw.excavatable(),obstacles);
        };
        rejected("equal deck geometry with different alignment provenance",scene,authored,curves(scene,authored),duplicate);
    }
    public static int run(){
        checks=0;positiveAndMovedInterior();
        thirdRoadAtGap(0);thirdRoadAtGap(.07);thirdRoadAtGap(5);thirdRoadAtGap(5+RoadEnvelope.THICKNESS-.07);thirdRoadAtGap(6);
        thirdRoadInMouth();reentersSource();unownedGeometry();coincidentProvenance();
        System.out.println("Fix15 edited mouth negative checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private Fix15EditedMouthNegativeVerification(){}
}
