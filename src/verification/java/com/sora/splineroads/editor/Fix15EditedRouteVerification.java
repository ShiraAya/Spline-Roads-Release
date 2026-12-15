package com.sora.splineroads.editor;

import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Exercises the actual client cubic editor through the server routing and installed geometry paths. */
public final class Fix15EditedRouteVerification {
    private static int checks;
    private static final CrossSection HOST=new CrossSection("fix15_edit_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("fix15_edit_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,150002),x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double fraction){
        return new LaneJunctions.Target(host,LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow(),fraction,0,0);
    }
    private static Point3 point(LaneJunctions.Target t){var r=t.host().ribbon();return r.station(r.length()*t.parameter()).at(t.lane().center());}
    private record Scene(RoadGraph.Segment a,RoadGraph.Segment b,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft,List<RoadGraph.Segment> context){}
    private static Scene scene(double rise,boolean crossing){
        var a=road(new Point3(-240,64,0),new Point3(-24,64,0),HOST);
        var b=road(new Point3(0,64+rise,24),new Point3(0,64+rise,240),HOST);
        var from=target(a,.6);var to=target(b,.4);var context=new ArrayList<>(List.of(a,b));
        if(crossing)context.add(road(new Point3(-180,64,56),new Point3(-12,64,56),HOST));
        return new Scene(a,b,from,to,road(point(from),point(to),RAMP),List.copyOf(context));
    }
    private static RampRouting.ClearanceSurvey survey(Scene scene,double min,double max){
        record Faces(UUID alignment,List<RoadEnvelope.Deck> decks){}
        var hosts=scene.context().stream().map(r->new Faces(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var host:hosts)for(var face:host.decks()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,host.alignment(),"测试道路",face));
            }
            return new RampRouting.Clearance(min,max,0,true,obstacles);
        };
    }
    private static void validate(Scene scene,List<RoadGraph.Segment> route,RampOptions options){
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:scene.context())roads.put(host.edge().id(),host);
        var from=new LaneJunctions.Choice(scene.a().edge().id(),scene.from().lane().id(),0,0);
        var to=new LaneJunctions.Choice(scene.b().edge().id(),scene.to().lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),roads.values(),i==0,i+1==route.size(),from,to,false,options,route);
            for(var old:edit.before())roads.remove(old.edge().id());for(var next:edit.after())roads.put(next.edge().id(),next);
        }
        try(var index=new SpatialRoads()){
            index.installAll(roads.values());for(var road:roads.values())index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
            check(true,"edited plan passes final installed deck clearance");
        }
    }
    private static void fixture(RampOptions.Connection mode,double rise,boolean crossing,boolean under){
        var scene=scene(rise,crossing);var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,mode);
        var survey=survey(scene,under?0:62,under?66:140);
        var automatic=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),options,survey,scene.context());
        var source=automatic.segments().stream().map(RoadGraph.Segment::curve).toList();
        var editor=new RampControlEditor(source,List.of());
        editor.add(source.get(source.size()/2).at(.37));
        check(editor.points().size()==1,"one click creates exactly one authored control regardless of fitted span count");
        var expected=editor.curves();
        var fitted=RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),editor.points(),expected,options,survey,scene.context());
        var result=fitted.segments().stream().map(RoadGraph.Segment::curve).toList();
        check(result.size()==expected.size(),"adding one control preserves the actual cubic subdivision count: "+mode+" "+rise+" "+crossing+" got "+result.size()+" expected "+expected.size());
        for(int i=0;i<result.size();i++){
            var a=result.get(i);var b=expected.get(i);
            check(a.start().distance(b.start())<1e-8&&a.out().distance(b.out())<1e-8&&a.in().distance(b.in())<1e-8&&a.end().distance(b.end())<1e-8,
                    "adding an edit point does not alter automatic geometry or grade");
        }
        check(fitted.generatedVia().isEmpty(),"server never promotes automatic nodes to authored controls");
        validate(scene,fitted.segments(),options);
        for(int i=0;i<3;i++){
            editor=new RampControlEditor(result,editor.points());
            check(editor.points().size()==1,"repeated server responses retain one control");
        }
        if(!crossing&&mode==RampOptions.Connection.DIRECTIONAL){
            var moved=editor.points().get(0).add(new Point3(0,.5,0));editor.move(0,moved);
            var edited=RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),editor.points(),editor.curves(),options,survey,scene.context());
            check(edited.segments().stream().anyMatch(r->r.start().position().distance(moved)<1e-8||r.end().position().distance(moved)<1e-8),"dragged user control keeps its exact XYZ");
            validate(scene,edited.segments(),options);
        }
        System.out.printf(Locale.ROOT,"fix15 edit %s rise=%.1f crossing=%s under=%s: %d automatic spans, one explicit control, exact retained geometry%n",mode,rise,crossing,under,source.size());
    }
    private static void rejectsPinnedCollision(){
        var scene=scene(0,true);var options=RampOptions.DEFAULT;var survey=survey(scene,62,140);
        var automatic=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),options,survey,scene.context());
        validate(scene,automatic.segments(),options);
        var editor=new RampControlEditor(automatic.segments().stream().map(RoadGraph.Segment::curve).toList(),List.of());
        editor.add(new Point3(-55,70,56));
        // Place the explicit point inside the third road, not in either permitted host mouth.
        editor.move(0,new Point3(-55,64,56));
        boolean rejected=false;
        try{RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),editor.points(),editor.curves(),options,survey,scene.context());}
        catch(IllegalArgumentException failure){rejected=true;}
        check(rejected,"a pinned user control cannot bypass a third road's real clearance");
    }
    public static int run(){
        checks=0;
        fixture(RampOptions.Connection.DIRECTIONAL,0,false,false);
        fixture(RampOptions.Connection.DIRECTIONAL,10.4,false,false);
        fixture(RampOptions.Connection.DIRECTIONAL,0,true,false);
        fixture(RampOptions.Connection.DIRECTIONAL,0,true,true);
        fixture(RampOptions.Connection.NON_DIRECTIONAL,0,true,false);
        fixture(RampOptions.Connection.LOOP,0,true,false);
        rejectsPinnedCollision();
        checks+=Fix15EditedMouthNegativeVerification.run();
        System.out.println("Fix15 edited route checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private Fix15EditedRouteVerification(){}
}
