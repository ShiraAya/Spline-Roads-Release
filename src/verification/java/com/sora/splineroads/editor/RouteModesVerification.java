package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Builds the three automatic ramp alignments through the same surface validation used by the editor. */
public final class RouteModesVerification {
    private static int checks,fixtures;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static final CrossSection HOST=new CrossSection("route_host",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("route_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,140001),x.id(),y.id(),c.out(),c.in(),profile,5));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double fraction){
        return target(host,fraction,false);
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double fraction,boolean reverse){return new LaneJunctions.Target(host,
            LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==(reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD)).findFirst().orElseThrow(),fraction,0,0);}
    private static Point3 at(LaneJunctions.Target t){var path=t.host().ribbon();return path.station(path.length()*t.parameter()).at(t.lane().center()).add(new Point3(0,t.lane().height(),0));}
    private record Scene(String name,RoadGraph.Segment a,RoadGraph.Segment b,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft){}
    private static Scene scene(String name,Point3 a0,Point3 a1,Point3 b0,Point3 b1){
        var a=road(a0,a1,HOST);var b=road(b0,b1,HOST);var from=target(a,.6);var to=target(b,.4);
        return new Scene(name,a,b,from,to,road(at(from),at(to),RAMP));
    }
    private static Point3 transform(Point3 p,double angle,double dy){return new Point3(8192.25+p.x()*Math.cos(angle)-p.z()*Math.sin(angle),p.y()+dy,-4096.75+p.x()*Math.sin(angle)+p.z()*Math.cos(angle));}
    private static Scene transform(Scene scene,double angle,boolean reverse,boolean graded){
        return transform(scene,angle,reverse,graded,false);
    }
    private static Scene transform(Scene scene,double angle,boolean reverse,boolean graded,boolean sloped){
        var a0=transform(scene.a().start().position(),angle,0);var a1=transform(scene.a().end().position(),angle,sloped?4:0);
        var b0=transform(scene.b().start().position(),angle,graded?12:0);var b1=transform(scene.b().end().position(),angle,(graded?12:0)+(sloped?4:0));
        var a=road(reverse?a1:a0,reverse?a0:a1,HOST);var b=road(reverse?b1:b0,reverse?b0:b1,HOST);
        var from=target(a,reverse?.4:.6,reverse);var to=target(b,reverse?.6:.4,reverse);
        return new Scene(scene.name()+"/"+(reverse?"reverse":sloped?"sloped":"graded"),a,b,from,to,road(at(from),at(to),RAMP));
    }
    private static List<RoadGraph.Segment> connected(Scene scene,List<RoadGraph.Segment> route,RampOptions options){
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();data.put(scene.a().edge().id(),scene.a());data.put(scene.b().edge().id(),scene.b());
        var from=new LaneJunctions.Choice(scene.a().edge().id(),scene.from().lane().id(),0,0);
        var to=new LaneJunctions.Choice(scene.b().edge().id(),scene.to().lane().id(),0,0);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i==route.size()-1,from,to,false,options);
            for(var old:edit.before())data.remove(old.edge().id());for(var next:edit.after())data.put(next.edge().id(),next);
        }
        return List.copyOf(data.values());
    }
    private static double dot(Point3 a,Point3 b){return (a.x()*b.x()+a.z()*b.z())/Math.hypot(a.x(),a.z())/Math.hypot(b.x(),b.z());}
    private static Point3 travel(LaneJunctions.Target target){return target.host().curve().tangent(target.parameter()).mul(target.lane().flow()==CrossSection.Flow.REVERSE?-1:1);}
    private static void tangents(Scene scene,List<RoadGraph.Segment> route){
        check(dot(route.get(0).curve().tangent(0),travel(scene.from()))>1-1e-7,"departure follows lane flow");
        check(dot(route.get(route.size()-1).curve().tangent(1),travel(scene.to()))>1-1e-7,"arrival follows lane flow");
        for(int i=1;i<route.size();i++){
            check(route.get(i-1).end().position().distance(route.get(i).start().position())<1e-7,"fitted pieces meet exactly");
            check(dot(route.get(i-1).curve().tangent(1),route.get(i).curve().tangent(0))>1-1e-7,"horizontal tangent remains continuous at every fit/control split");
        }
    }
    private static void surfaces(Scene scene,List<RoadGraph.Segment> route,RampOptions options){
        try(var index=new SpatialRoads()){
            index.installAll(route);
            for(var road:route)index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
            check(true,"standalone route surfaces do not fold or overlap");
        }catch(IllegalArgumentException ex){throw new IllegalArgumentException("before joining: "+ex.getMessage(),ex);}
        try(var index=new SpatialRoads()){
            var built=connected(scene,route,options);index.installAll(built);
            for(var road:built)index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
            check(true,"real spatial validation accepts both ramp sockets");
        }
    }
    private static void verify(Scene scene,RampOptions.Connection mode){
        var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,mode);
        var plan=RampRouting.plan(scene.draft(),scene.from(),scene.to(),List.of(),mode);
        var route=RampRouting.fit(scene.draft(),scene.from(),scene.to(),List.of(),options,(p,r,y)->Double.NEGATIVE_INFINITY);
        tangents(scene,route);surfaces(scene,route,options);fixtures++;
        if(mode==RampOptions.Connection.LOOP){
            double sweep=0,largest=0;var samples=CircularRoute.ribbon(plan).stations();
            for(int i=1;i<samples.size();i++){
                var a=samples.get(i-1);var b=samples.get(i);double angle=Math.atan2(a.rightX()*b.rightZ()-a.rightZ()*b.rightX(),a.rightX()*b.rightX()+a.rightZ()*b.rightZ());
                sweep=angle*sweep<0?angle:sweep+angle;largest=Math.max(largest,Math.abs(sweep));
            }
            check(largest>Math.PI+.01,"loop includes an actual turn exceeding 180 degrees");
        }
        System.out.printf(Locale.ROOT,"route %s/%s: %d controls, %d plan spans, %d fitted spans%n",scene.name(),mode,RampRouting.automaticVia(scene.draft(),scene.from(),scene.to(),mode).size(),plan.size(),route.size());
    }
    private static void controls(Scene scene){
        var points=List.of(new Point3(-86,66,20),new Point3(-65,70,38),new Point3(-42,73.25,57),new Point3(-22,69.5,80),new Point3(-8,65.75,96));
        for(var mode:RampOptions.Connection.values()){
            var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,mode);
            var route=RampRouting.fit(scene.draft(),scene.from(),scene.to(),points,options,(p,r,y)->Double.NEGATIVE_INFINITY);
            for(var point:points)check(route.stream().anyMatch(road->road.start().position().distance(point)<1e-7||road.end().position().distance(point)<1e-7),"five authored controls retain exact X/Y/Z for "+mode);
            tangents(scene,route);surfaces(scene,route,options);fixtures++;
        }
        var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,RampOptions.Connection.LOOP);
        var auto=RampRouting.fit(scene.draft(),scene.from(),scene.to(),List.of(),options,(p,r,y)->Double.NEGATIVE_INFINITY);
        var handles=new ArrayList<Point3>();
        for(var p:RampRouting.automaticVia(scene.draft(),scene.from(),scene.to(),options.connection())){
            var found=auto.stream().flatMap(r->java.util.stream.Stream.of(r.start().position(),r.end().position()))
                    .filter(q->Math.hypot(q.x()-p.x(),q.z()-p.z())<1e-6).findFirst().orElseThrow();handles.add(found);
        }
        int middle=handles.size()/2;handles.set(middle,handles.get(middle).add(new Point3(0,2.125,0)));
        var edited=RampRouting.fit(scene.draft(),scene.from(),scene.to(),handles,options,(p,r,y)->Double.NEGATIVE_INFINITY);
        check(handles.size()>5,"loop handles are not limited to two controls");
        for(var point:handles)check(edited.stream().anyMatch(road->road.start().position().distance(point)<1e-7||road.end().position().distance(point)<1e-7),"editing a generated loop keeps every handle and its height");
        tangents(scene,edited);surfaces(scene,edited,options);fixtures++;
        boolean rejected=false;
        try{RampRouting.fit(scene.draft(),scene.from(),scene.to(),points,RampOptions.DEFAULT,(p,r,y)->p.distance(points.get(2))<.001?80:Double.NEGATIVE_INFINITY);}
        catch(RoadEnvelope.Conflict conflict){rejected=true;}
        check(rejected,"an obstacle at an authored control is rejected instead of silently lifting that control");
    }
    public static int run(){return run(false,false);}
    private static int run(boolean probe,boolean sloped){
        checks=fixtures=0;
        var scenes=List.of(
                scene("left",new Point3(-240,64,0),new Point3(-24,64,0),new Point3(0,64,24),new Point3(0,64,240)),
                scene("right",new Point3(-240,64,0),new Point3(-24,64,0),new Point3(0,64,-24),new Point3(0,64,-240)),
                scene("parallel",new Point3(-240,64,0),new Point3(-24,64,0),new Point3(24,64,64),new Point3(240,64,64)),
                scene("opposed",new Point3(-240,64,0),new Point3(-24,64,0),new Point3(24,64,64),new Point3(-192,64,64)));
        var all=new ArrayList<Scene>();for(var scene:scenes){all.add(scene);all.add(transform(scene,.63,true,false));all.add(transform(scene,-.91,false,true,sloped));}
        long totalSelection=0,maxSelection=0;
        for(var scene:all){
            var signatures=new HashSet<List<Point3>>();
            for(var mode:RampOptions.Connection.values())try{
                long before=System.nanoTime();var via=RampRouting.automaticVia(scene.draft(),scene.from(),scene.to(),mode);long elapsed=System.nanoTime()-before;
                totalSelection+=elapsed;maxSelection=Math.max(maxSelection,elapsed);
                check(signatures.add(via),"connection choices produce distinct horizontal routes");verify(scene,mode);
            }catch(RuntimeException|AssertionError failure){
            if(!probe)throw new AssertionError(scene.name()+"/"+mode,failure);System.out.println("FAILED "+scene.name()+"/"+mode+": "+failure);
            }
        }
        controls(scenes.get(0));
        System.out.println("Route mode fixtures: "+fixtures+", checks: "+checks);
        System.out.printf(Locale.ROOT,"Automatic route selection: average %.3f ms, maximum %.3f ms (cold JVM included)%n",totalSelection/1e6/(all.size()*3),maxSelection/1e6);
        return checks;
    }
    public static void main(String[] args){run(Arrays.asList(args).contains("--probe"),Arrays.asList(args).contains("--sloped"));}
    private RouteModesVerification(){}
}
