package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import static com.sora.splineroads.editor.FreeRampPlannerVerification.*;

/** Free-ramp Y/taper joins, with and without an emergency shoulder. */
public final class RampSeamVerification {
    private static Point3 point(double x,double z){return new Point3(x,20,z);}
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static void main(String... args){
        for(var mode:ElevationMode.values()){
            var wp=new RampWaypoint(point(0,0),mode,.7).movedXZ(new Point3(42,99,16));
            require(wp.position().equals(point(42,16))&&wp.elevationMode()==mode&&wp.tension()==.7,"horizontal drag changed elevation");
        }
        for(int side:new int[]{-1,1})fork(side);
        for(var type:List.of(CrossSection.RoadClass.ORDINARY,CrossSection.RoadClass.HIGHWAY))loop(type);
        System.out.println("Ramp seam verification passed");
    }
    private static void fork(int side){
        var host=road(point(-150,0),point(126,0),profile(1,CrossSection.RoadClass.RAMP));
        var start=terminal(host,150,TerminalKind.RAMP_FORK,TaperMode.AUXILIARY);
        var branch=draft(start,free(point(0,side*70)),List.of(new RampWaypoint(point(26,side*4.2)),
                new RampWaypoint(point(40,side*35)),new RampWaypoint(point(26,side*66.5)))).withAutoElevation(true);
        var plan=FreeRampPlanner.plan(graph(host),host.edge().owner(),branch);
        var signs=plan.after().stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.kind()==Gantries.Kind.FORK).toList();
        require(signs.size()==1,"fork needs exactly one sign");
        var g=signs.get(0);
        require(!g.post().pavement().isEmpty()&&g.anchor().z()*side>0&&g.anchor().x()>0,"wrong footing");
        require(g.routes().size()==2&&g.routes().get(0).side()==side&&g.routes().get(0).id().startsWith("exit:")
                &&g.routes().get(1).id().equals("continue:"+host.edge().alignment()),"fork routes");
    }
    private static void loop(CrossSection.RoadClass type){
        var section=StandardSections.divided(4,type,"yellow");
        var host=road(point(-80,0),point(80,0),profile(1,CrossSection.RoadClass.RAMP));
        var main=road(point(80,70),point(-80,70),section);
        var graph=graph(host,main);
        var start=terminal(host,80,TerminalKind.RAMP_FORK,TaperMode.AUXILIARY);
        var end=terminal(main,80,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY);
        var branch=draft(start,end,List.of(new RampWaypoint(point(40,3)),new RampWaypoint(point(65,29)),
                new RampWaypoint(point(40,57)))).withAutoElevation(true);
        apply(graph,FreeRampPlanner.plan(graph,host.edge().owner(),branch));
        var roads=graph.edges().stream().map(e->graph.segment(e.id())).toList();
        var markings=new ArrayList<RoadEnvelope.Deck>();
        var posts=new ArrayList<Point3>();
        var bases=new ArrayList<RoadFixtures.Part>();
        int widened=0;
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            for(var r:roads){
                if(r.edge().alignment().equals(main.edge().alignment())&&Math.abs(r.start().position().x())<1e-5){
                    widened++;
                    double lip=r.ribbon().station(0).at(r.edge().profile().width()/2).z();
                    require(Math.abs(lip-(type==CrossSection.RoadClass.HIGHWAY?56.5:57.5))<1e-5,"taper edge step "+type+" "+lip);
                }
                for(var part:index.fixtures(r.edge().id())){
                    if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                        var top=part.top();
                        markings.add(new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,0));
                    }
                    if(part.surface()==RoadFixtures.Surface.CONCRETE&&part.a().distance(part.b())>1e-6
                            &&(Math.abs(part.width()-.42)<1e-6||Math.abs(part.width()-.62)<1e-6)){
                        require(part.visible()&&part.solid()&&!part.collision().isEmpty(),"invalid rail base");
                        bases.add(part);
                    }
                    if(part.surface()!=RoadFixtures.Surface.METAL||part.a().distance(part.b())>1e-6||part.height()<.5)continue;
                    var a=part.a();
                    for(var b:posts)require(Math.hypot(a.x()-b.x(),a.z()-b.z())>=.8,"double pole at "+a);
                    posts.add(a);
                }
            }
        }
        if(type==CrossSection.RoadClass.HIGHWAY){
            // The nominal gore starts at 16 m. Its borders first separate at
            // 34.5 m in this loop. Check both sides of the same 15 cm divider,
            // including the last gap before the tip, on the actual paint mesh.
            for(double x=.25;x<34.5;x+=.5)for(double dz:new double[]{-.06,.06,.11,-.11}){
                boolean expected=x%3<1.5&&Math.abs(dz)<.075;
                require(painted(markings,x,61+dz)==expected,"auxiliary divider at x="+x+" offset="+dz);
            }
            require(painted(markings,37.25,61)&&painted(markings,38.25,61),"broken solid gore border");
            require(!painted(markings,51.25,61),"auxiliary divider past the separated ramp");
        }
        require(widened==1&&bases.size()>100,"missing widened section or rail bases");
        for(var base:bases)for(var tip:List.of(base.a(),base.b())){
            // The two host roads deliberately stop at x = ±80.
            if(Math.abs(tip.x())<79.9)require(connected(tip,base,bases),"rail gap at "+tip);
        }
        require(posts.size()>100,"missing barriers");
    }
    private static boolean painted(List<RoadEnvelope.Deck> markings,double x,double z){
        var eye=point(x,z).add(new Point3(0,.2,0));var down=new Point3(0,-1,0);
        return markings.stream().anyMatch(face->face.ray(eye,down)<.4);
    }
    private static boolean connected(Point3 tip,RoadFixtures.Part base,List<RoadFixtures.Part> bases){
        for(var other:bases){
            if(other==base||Math.min(other.a().distance(tip),other.b().distance(tip))>.5)continue;
            for(var face:other.collision())
                if(face.heights(tip.x()-.015,tip.z()-.015,tip.x()+.015,tip.z()+.015)!=null)return true;
        }
        return false;
    }
}
