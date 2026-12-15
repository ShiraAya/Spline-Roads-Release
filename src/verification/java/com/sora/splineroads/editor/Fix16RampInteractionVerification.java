package com.sora.splineroads.editor;

import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Small end-to-end regressions for the actual fix16 screenshot interactions. */
public final class Fix16RampInteractionVerification {
    private static final UUID OWNER=new UUID(0,1616);
    private static long sequence;
    private static int checks,scenarios,failures;
    private static UUID id(){return new UUID(1616,++sequence);}
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static CrossSection preset(String name){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(name)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(id(),a);var end=new RoadGraph.Node(id(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(id(),OWNER,start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,Point3 center,String lane){
        for(var road:roads){var path=road.ribbon();double distance=Gantries.project(path,center);
            if(path.station(distance).center().distance(center)>1e-6)continue;
            var picked=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(lane)).findFirst().orElseThrow();
            return new LaneJunctions.Target(road,picked,distance/path.length(),0,0);
        }
        throw new AssertionError("target outside host: "+center);
    }
    private static Point3 at(LaneJunctions.Target t){var path=t.host().ribbon();return path.station(path.length()*t.parameter()).at(t.lane().center()).add(new Point3(0,t.lane().height(),0));}
    private record Scene(List<RoadGraph.Segment> roads,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft,RampOptions options){}
    private static Scene scene(RampOptions.Exit exit,double rise){
        var a=road(new Point3(-160,56,0),new Point3(80,56,0),preset("o6_green"));
        var b=road(new Point3(100,56+rise,-60),new Point3(100,56+rise,220),preset("o6_green"));
        var left=RoadJunctions.workSections(a,64,false);var right=RoadJunctions.workSections(b,64,false);
        var from=target(left,new Point3(0,56,0),"lane_5");var to=target(right,new Point3(100,56+rise,86),"lane_5");
        var context=new ArrayList<>(left);context.addAll(right);
        var options=new RampOptions(exit,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL);
        var draft=RampSections.moveEndpoints(road(at(from),at(to),preset("r1")),from,to,options);
        return new Scene(List.copyOf(context),from,to,draft,options);
    }
    private record Contact(UUID alignment,List<RoadEnvelope.Deck> decks){}
    private static RampRouting.ClearanceSurvey survey(Collection<RoadGraph.Segment> roads,double min,double max){
        var contacts=roads.stream().map(r->new Contact(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var host:contacts)for(var deck:host.decks()){
                var h=deck.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-deck.thickness()-5-.25,h[1]+deck.clearance()+RoadEnvelope.THICKNESS+.25,host.alignment(),"road",deck));
            }
            return new RampRouting.Clearance(min,max,Double.NEGATIVE_INFINITY,true,obstacles);
        };
    }
    private static LaneJunctions.Choice choice(LaneJunctions.Target target,RampOptions options,boolean departure,CrossSection ramp){
        return RampSections.choice(new LaneJunctions.Choice(target.host().edge().id(),target.lane().id(),0,0,target.host().edge().alignment()),target.host(),options,departure,ramp);
    }
    private static List<RoadGraph.Segment> connect(Scene scene,List<RoadGraph.Segment> route){
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:scene.roads())data.put(r.edge().id(),r);
        var from=choice(scene.from(),scene.options(),true,scene.draft().edge().profile());
        var to=choice(scene.to(),scene.options(),false,scene.draft().edge().profile());
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),from,to,false,scene.options(),route);
            for(var before:edit.before())data.remove(before.edge().id());for(var after:edit.after())data.put(after.edge().id(),after);
        }
        return List.copyOf(data.values());
    }
    private static void installed(List<RoadGraph.Segment> roads){
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            for(var road:roads)try{index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));}
            catch(RoadEnvelope.Conflict problem){
                if(Boolean.getBoolean("fix16.trace")){
                    System.out.println("trace invalid installed segment "+road.edge().id()+" alignment="+road.edge().alignment()+" from="+road.start()+" to="+road.end());
                    var g=index.get(road.edge().id());
                    for(var peer:roads)if(!peer.edge().id().equals(road.edge().id())){
                        var h=index.get(peer.edge().id());boolean printed=false;
                        for(var a:g.decks())for(var b:h.decks()){
                            var issue=RoadEnvelope.check(a,b);if(issue==null)continue;
                            if(issue.at().distance(problem.at)<.5){
                                if(!printed){System.out.println("trace peer "+peer.edge().id()+" alignment="+peer.edge().alignment()+" from="+peer.start()+" to="+peer.end());printed=true;}
                                var polygon=RoadEnvelope.overlap(a,b);
                                System.out.println("trace overlap strip="+a.strip()+"/"+b.strip()+" coplanar="+RoadEnvelope.coplanarOverlap(a,b)+" delta="+polygon.stream().map(p->height(a,p)-height(b,p)).toList());
                            }
                        }
                    }
                }
                throw problem;
            }
        }
        check(true,"actual installed deck validation");
    }
    private static double height(RoadEnvelope.Deck d,Point3 p){
        var a=d.a();var b=d.b();var c=d.c();
        double denominator=(b.z()-c.z())*(a.x()-c.x())+(c.x()-b.x())*(a.z()-c.z());
        double u=((b.z()-c.z())*(p.x()-c.x())+(c.x()-b.x())*(p.z()-c.z()))/denominator;
        double v=((c.z()-a.z())*(p.x()-c.x())+(a.x()-c.x())*(p.z()-c.z()))/denominator;
        return a.y()*u+b.y()*v+c.y()*(1-u-v);
    }
    private static double dot(Point3 a,Point3 b){return (a.x()*b.x()+a.z()*b.z())/Math.hypot(a.x(),a.z())/Math.hypot(b.x(),b.z());}
    private static void joints(Scene scene,List<RoadGraph.Segment> route){
        check(route.get(0).start().position().distance(scene.draft().start().position())<1e-8,"departure stays fixed");
        check(route.get(route.size()-1).end().position().distance(scene.draft().end().position())<1e-8,"arrival stays fixed");
        var f=scene.from().host().curve().tangent(scene.from().parameter()).mul(scene.from().lane().flow()==CrossSection.Flow.REVERSE?-1:1);
        var t=scene.to().host().curve().tangent(scene.to().parameter()).mul(scene.to().lane().flow()==CrossSection.Flow.REVERSE?-1:1);
        check(dot(route.get(0).curve().tangent(0),f)>1-1e-8,"departure tangent follows picked lane");
        check(dot(route.get(route.size()-1).curve().tangent(1),t)>1-1e-8,"arrival tangent follows picked lane");
        for(int i=1;i<route.size();i++){
            check(route.get(i-1).end().position().distance(route.get(i).start().position())<1e-8,"exact neighboring endpoints");
            check(dot(route.get(i-1).curve().tangent(1),route.get(i).curve().tangent(0))>1-1e-8,"horizontal tangent continuous");
        }
    }
    private static void drag(RampOptions.Exit exit,double rise,Point3 delta){
        var scene=scene(exit,rise);var survey=survey(scene.roads(),-64,320);
        var automatic=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),scene.options(),survey,scene.roads());
        var route=automatic.segments();installed(connect(scene,route));
        var source=route.stream().map(RoadGraph.Segment::curve).toList();var editor=new RampControlEditor(source,List.of());
        var middle=CircularRoute.ribbon(source);editor.add(middle.station(middle.length()*.45).center());
        check(editor.points().size()==1,"one click creates one authored point");
        var moved=editor.points().get(0).add(delta);editor.move(0,moved);
        if(Boolean.getBoolean("fix16.trace")){
            double worst=0;int at=-1;var curves=editor.curves();
            for(int i=1;i<curves.size();i++){
                var a=curves.get(i-1).tangent(1);var b=curves.get(i).tangent(0);
                double angle=Math.abs(Math.atan2(a.x()*b.z()-a.z()*b.x(),a.x()*b.x()+a.z()*b.z()));
                if(angle>worst){worst=angle;at=i;}
            }
            if(at>=0)System.out.printf(Locale.ROOT,"trace edited kink %.12g rad at span %d %s, before=%s after=%s%n",worst,at,curves.get(at).start(),curves.get(at-1).tangent(1),curves.get(at).tangent(0));
        }
        var result=RampRouting.fitEditedClearance(scene.draft(),scene.from(),scene.to(),editor.points(),editor.curves(),scene.options(),survey,scene.roads()).segments();
        check(result.stream().anyMatch(r->r.start().position().distance(moved)<1e-8||r.end().position().distance(moved)<1e-8),"small dragged point retains exact XYZ");
        joints(scene,result);installed(connect(scene,result));
    }
    private static void nested(double fraction,double rise){
        var first=scene(RampOptions.Exit.DROP_LANE,rise);
        var fitted=RampRouting.fitClearance(first.draft(),first.from(),first.to(),List.of(),first.options(),survey(first.roads(),-64,320),first.roads()).segments();
        var built=connect(first,fitted);installed(built);
        double total=fitted.stream().mapToDouble(r->r.ribbon().length()).sum(),distance=total*fraction;
        RoadGraph.Segment source=null;double meter=0;
        for(var candidate:fitted){
            double length=candidate.ribbon().length();
            if(distance<=length){var key=candidate.edge().id();source=built.stream().filter(r->r.edge().id().equals(key)).findFirst().orElseThrow();meter=distance;break;}
            distance-=length;
        }
        if(source==null)throw new AssertionError("missing installed first ramp");
        var lane=LaneTapers.lanes(source.edge().profile()).get(0);var position=source.ribbon().station(meter).at(lane.center()).add(new Point3(0,lane.height(),0));
        var picked=LaneJunctions.find(new RoadGraph.Node(id(),position),built,new LaneJunctions.Choice(source.edge().id(),lane.id(),0,0,source.edge().alignment()));
        var arrivals=built.stream().filter(r->r.edge().alignment().equals(first.to().host().edge().alignment())).toList();
        var to=target(arrivals,new Point3(100,56+rise,150),"lane_5");
        var options=new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL);
        var draft=RampSections.moveEndpoints(road(position,at(to),preset("r1")),picked,to,options);
        var second=new Scene(built,picked,to,draft,options);
        if(Boolean.getBoolean("fix16.trace"))System.out.printf(Locale.ROOT,"nested source %s, curve t %.9f, span %.3fm, total fraction %.3f%n",position,picked.parameter(),source.ribbon().length(),fraction);
        var branch=RampRouting.fitClearance(draft,picked,to,List.of(),options,survey(built,-64,320),built).segments();
        joints(second,branch);installed(connect(second,branch));
    }
    private static void runCase(String name,Runnable work,boolean probe){
        scenarios++;
        try{work.run();System.out.println("PASS fix16 "+name);}
        catch(RuntimeException|AssertionError failure){failures++;System.out.println("FAIL fix16 "+name+": "+failure);if(!probe)throw new AssertionError(name,failure);}
    }
    public static int run(boolean probe){
        checks=scenarios=failures=0;
        if(!"nested".equals(System.getProperty("fix16.only")))for(var exit:List.of(RampOptions.Exit.DIRECT,RampOptions.Exit.DROP_LANE))
            for(var delta:List.of(new Point3(.25,0,0),new Point3(0,0,.25),new Point3(-.25,0,0),new Point3(0,0,-.25)))
                runCase("small-drag/"+exit+"/rise10.4/"+delta,()->drag(exit,10.4,delta),probe);
        if(!"drag".equals(System.getProperty("fix16.only")))for(double rise:new double[]{0,10.4})for(double fraction:new double[]{.2,.35,.5})
            runCase("built-ramp-branch/rise"+rise+"/at"+fraction,()->nested(fraction,rise),probe);
        System.out.printf(Locale.ROOT,"Fix16 interactions: %d scenarios, %d failed, %d checks%n",scenarios,failures,checks);
        if(failures>0)throw new AssertionError("fix16 interactions failed: "+failures);
        return checks;
    }
    public static void main(String[] args){run(Arrays.asList(args).contains("--probe"));}
    private Fix16RampInteractionVerification(){}
}
