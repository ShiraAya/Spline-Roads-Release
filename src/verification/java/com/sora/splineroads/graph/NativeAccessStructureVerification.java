package com.sora.splineroads.graph;

import com.sora.splineroads.editor.SpatialRoads;
import java.util.*;

/** Rotating an access must not create full-height geometry from numerical station slivers. */
public final class NativeAccessStructureVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private record Scene(RoadGraph.Segment host,RoadGraph.Segment target,List<RoadGraph.Segment> roads,
                         SpatialRoads index,double angle,double mouth,boolean below) implements AutoCloseable {
        public void close(){index.close();}
        double station(Point3 p){return (p.x()+135)*Math.cos(angle)+(p.z()-1413)*Math.sin(angle);}
        double lateral(Point3 p){return -(p.x()+135)*Math.sin(angle)+(p.z()-1413)*Math.cos(angle);}
        Point3 point(double d,double lateral){return new Point3(-135+d*Math.cos(angle)-lateral*Math.sin(angle),63,
                1413+d*Math.sin(angle)+lateral*Math.cos(angle));}
        List<RoadGraph.Segment> hosts(){return roads.stream().filter(r->r.edge().alignment().equals(host.edge().alignment())).toList();}
        List<RoadEnvelope.Deck> decks(){return hosts().stream().flatMap(r->DrawnAccessVerification.decks(r).stream()).toList();}
    }
    private static Scene scene(double angle,boolean reverseHost,boolean reverseDraw,boolean below,double rise,boolean split){
        double x=Math.cos(angle),z=Math.sin(angle);var profile=DrawnAccessVerification.profile("o6_green");
        var a=DrawnAccessVerification.node(-135,63,1413);var b=DrawnAccessVerification.node(-135+360*x,63,1413+360*z);
        var host=DrawnAccessVerification.road(reverseHost?b:a,reverseHost?a:b,
                reverseHost?DrawnAccessVerification.reverse(profile):profile,RoadGraph.Structure.GROUND);
        var t=DrawnAccessVerification.node(-135+240*x,63+(below?-rise:rise),1413+240*z);
        var te=DrawnAccessVerification.node(-135+310*x,63+(below?-rise:rise),1413+310*z);
        var target=DrawnAccessVerification.road(t,te,profile,below?RoadGraph.Structure.OPEN_CUT:RoadGraph.Structure.ELEVATED);
        var chain=split?RoadJunctions.splitAtMeters(host,reverseHost?192.75:137.125,reverseHost?222.875:167.25):List.of(host);
        var landing=new Point3(-135+120*x,63,1413+120*z);
        var selected=chain.stream().min(Comparator.comparingDouble(r->r.ribbon().station(Gantries.project(r.ribbon(),landing)).center().distance(landing))).orElseThrow();
        double local=Gantries.project(selected.ribbon(),landing);
        var drawn=DrawnAccessVerification.connector(selected,local,target,reverseHost,reverseDraw,false);
        var roads=DrawnAccess.plan(chain,selected,local,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var index=new SpatialRoads();index.installAll(roads);index.install(target);
        return new Scene(host,target,roads,index,angle,120,below);
    }
    private static double area3(Point3 a,Point3 b,Point3 c){
        var u=b.sub(a);var v=c.sub(a);
        return Math.sqrt(Math.pow(u.y()*v.z()-u.z()*v.y(),2)+Math.pow(u.z()*v.x()-u.x()*v.z(),2)+Math.pow(u.x()*v.y()-u.y()*v.x(),2))/2;
    }
    private static List<String> faults(Scene scene){
        var failures=new ArrayList<String>();double closed=Double.NEGATIVE_INFINITY;
        int bentFaces=0,terminalCaps=0;double terminalLow=Double.POSITIVE_INFINITY,terminalHigh=Double.NEGATIVE_INFINITY;
        for(var road:scene.hosts()){
            var form=road.edge().form();if(form==null)continue;
            var path=road.ribbon();
            for(int i=1;i<path.stations().size();i++)
                if(path.stations().get(i).length()-path.stations().get(i-1).length()<=1e-6)failures.add("numerical row");
            for(var gap:form.medianGaps())if(gap.low()<0&&gap.high()>0){
                closed=Math.max(closed,Math.max(scene.station(path.station(Math.max(0,gap.from())).center()),
                        scene.station(path.station(Math.min(path.length(),gap.to())).center())));
            }
            for(var part:scene.index.fixtures(road.edge().id())){
                if((part.surface()==RoadFixtures.Surface.SOIL||part.surface()==RoadFixtures.Surface.LEAVES)&&part.a().distance(part.b())<=1e-6)
                    failures.add("numerical planting prism");
                if(part.surface()==RoadFixtures.Surface.CONCRETE&&part.a().distance(part.b())>1&&part.width()<=1e-6)
                    failures.add("numerical planter cap");
            }
        }
        for(var road:scene.hosts()){
            var form=road.edge().form();if(form==null)continue;
            for(var face:form.faces()){
                var a=road.start().position().add(face.a());var b=road.start().position().add(face.b());var c=road.start().position().add(face.c());
                double d=(scene.station(a)+scene.station(b)+scene.station(c))/3;
                if(face.layer()==RoadForm.Layer.WALL&&d>scene.mouth()+.2&&d<closed-.2&&
                        Math.max(Math.abs(scene.lateral(a)),Math.max(Math.abs(scene.lateral(b)),Math.abs(scene.lateral(c))))<10&&
                        Math.max(scene.station(a),Math.max(scene.station(b),scene.station(c)))-Math.min(scene.station(a),Math.min(scene.station(b),scene.station(c)))<1e-6&&
                        Math.max(a.y(),Math.max(b.y(),c.y()))-Math.min(a.y(),Math.min(b.y(),c.y()))>.2&&area3(a,b,c)>.01)
                    failures.add("transverse slab in open trench");
                if(face.layer()==RoadForm.Layer.METAL&&d>=scene.mouth()-1e-5&&d<scene.mouth()+.55){
                    double low=Math.min(a.y(),Math.min(b.y(),c.y())),high=Math.max(a.y(),Math.max(b.y(),c.y()));
                    terminalLow=Math.min(terminalLow,low);terminalHigh=Math.max(terminalHigh,high);
                    if(high-low>.15&&Math.max(scene.station(a),Math.max(scene.station(b),scene.station(c)))-
                            Math.min(scene.station(a),Math.min(scene.station(b),scene.station(c)))>.03)bentFaces++;
                    if(Math.abs(d-scene.mouth())<1e-6&&high<63.21&&area3(a,b,c)>.001)terminalCaps++;
                }
            }
        }
        if(bentFaces<4||terminalCaps<4||terminalLow>63.09||terminalHigh<63.8)failures.add("missing closed downward rail returns");
        if(scene.below()){
            var decks=scene.decks();
            for(double d:new double[]{scene.mouth()+4,(scene.mouth()+closed)/2,closed-2}){
                for(int side:new int[]{-1,1})for(double gap:new double[]{.025,.125,.225}){
                    var probe=scene.point(d,side*(scene.target().edge().profile().width()/2+RoadCut.WALL_WIDTH+gap));
                    var ray=probe.add(new Point3(0,.5,0));var down=new Point3(0,-1,0);
                    if(decks.stream().noneMatch(f->f.thickness()>=RoadEnvelope.THICKNESS&&f.ray(ray,down)<.51))
                        failures.add("uncovered wall-side gap");
                    boolean asphalt=false;
                    for(var host:scene.hosts())if(host.edge().form()!=null)for(var face:host.edge().form().faces())
                        if(face.layer()==RoadForm.Layer.DECK&&face.material().equals("splineroads:road/asphalt")&&
                                new RoadEnvelope.Deck(host.start().position().add(face.a()),host.start().position().add(face.b()),
                                        host.start().position().add(face.c()),0,0).ray(ray,down)<.51)asphalt=true;
                    if(!asphalt)failures.add("wall-side fill is not asphalt");
                }
                for(double lateral:new double[]{-9,-5,0,5,9}){
                    var probe=scene.point(d,lateral).add(new Point3(0,.5,0));
                    if(decks.stream().anyMatch(f->f.ray(probe,new Point3(0,-1,0))<.51))
                        failures.add("wall-side fill covered trench traffic lanes");
                }
            }
        }
        if(!Double.isFinite(closed))failures.add("missing physical opening");
        boolean guard=false;
        for(var road:scene.hosts())if(road.edge().form()!=null)for(var face:road.edge().form().faces()){
            if(face.layer()!=RoadForm.Layer.METAL||face.solidDepth()<.1||face.solidDepth()>.2)continue;
            var a=face.a().add(road.start().position());var b=face.b().add(road.start().position());var c=face.c().add(road.start().position());
            if(Math.abs((scene.station(a)+scene.station(b)+scene.station(c))/3-closed)<.1&&
                    Math.max(scene.lateral(a),Math.max(scene.lateral(b),scene.lateral(c)))-Math.min(scene.lateral(a),Math.min(scene.lateral(b),scene.lateral(c)))>20)guard=true;
        }
        if(!guard)failures.add("real closed-end guard removed");
        return failures;
    }
    private static void shortPhysicalStrip(){
        var profile=DrawnAccessVerification.profile("o6_green");
        var road=DrawnAccessVerification.road(DrawnAccessVerification.node(0,20,0),DrawnAccessVerification.node(10,20,0),profile,RoadGraph.Structure.GROUND);
        var raw=road.ribbon();
        var shortPath=new RoadRibbon(List.of(raw.station(0),raw.station(3),raw.station(3.001),raw.station(10)));
        var parts=Streetscape.parts(road,shortPath,List.of(),(start,at)->true);
        check(parts.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.SOIL&&
                        p.a().distance(p.b())>.00099&&p.a().distance(p.b())<.00101),
                "a real one-millimetre bed was discarded with the floating-point slivers");
    }
    private static void coincidentMaskEdges(){
        for(double angle:new double[]{0,.3,Math.PI/4,1.7}){
            double x=Math.cos(angle),z=Math.sin(angle);
            var a=new Point3(-135,63,1413);var b=a.add(new Point3(30*x,0,30*z));
            var inside=new Point3(-z,0,x);var c=a.add(inside.mul(8));
            var mask=new RoadEnvelope.Deck(a,b,c,0,0);
            var p=a.mix(b,.19);var q=a.mix(b,.79);
            var range=RoadEnvelope.projectedLine(p,q,mask);
            check(range!=null&&range[0]<1e-9&&range[1]>1-1e-9,"rotated coincident edge escaped its opening mask");
            // Ten micrometres is many orders above the rounding error in this scene.
            // It must not be swallowed by a convenient fixed geometry epsilon.
            check(RoadEnvelope.projectedLine(p.sub(inside.mul(1e-5)),q.sub(inside.mul(1e-5)),mask)==null,
                    "line clipping erased a real ten-micrometre gap");
        }
    }
    private static void curvedWallFill(){
        var profile=DrawnAccessVerification.profile("o6_green");
        var a=DrawnAccessVerification.node(-135,63,-1413);var b=DrawnAccessVerification.node(225,63,-1413);
        var host=DrawnAccessVerification.road(a,b,new RoadCurve(a.position(),new Point3(-15,63,-1383),
                new Point3(105,63,-1443),b.position()),profile,RoadGraph.Structure.GROUND);
        var mouth=host.ribbon().station(120);var forward=new Point3(mouth.rightZ(),0,-mouth.rightX());
        var target=DrawnAccessVerification.road(new RoadGraph.Node(UUID.randomUUID(),mouth.center().add(forward.mul(120)).add(new Point3(0,-12,0))),
                new RoadGraph.Node(UUID.randomUUID(),mouth.center().add(forward.mul(180)).add(new Point3(0,-12,0))),profile,RoadGraph.Structure.OPEN_CUT);
        var drawn=DrawnAccessVerification.connector(host,120,target,false,false,false);
        var roads=DrawnAccess.plan(List.of(host),host,120,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var hosts=roads.stream().filter(r->r.edge().alignment().equals(host.edge().alignment())).toList();
        var decks=hosts.stream().flatMap(r->DrawnAccessVerification.decks(r).stream()).toList();
        var link=DrawnAccessVerification.link(roads).ribbon();
        for(double at:new double[]{12,24,36,48})for(int side:new int[]{-1,1}){
            var row=link.station(at);var right=new Point3(row.rightX(),0,row.rightZ());
            var edge=row.at(side*profile.width()/2);
            var fill=edge.add(right.mul(side*(RoadCut.WALL_WIDTH+.10)));
            var probe=new Point3(fill.x(),63.5,fill.z());
            check(decks.stream().anyMatch(f->f.ray(probe,new Point3(0,-1,0))<.51),
                    "curved host left an unpaved gap at the actual retaining-wall crest at="+at+", side="+side+", probe="+probe);
            var lane=edge.sub(right.mul(side));var inside=new Point3(lane.x(),63.5,lane.z());
            check(decks.stream().noneMatch(f->f.ray(inside,new Point3(0,-1,0))<.51),
                    "curved wall-side fill extended into the open trench lane");
        }
    }
    private static void replaceDeleteRestore(){
        try(var scene=scene(.7853981633974483,false,true,true,12,true)){
            var host=scene.hosts().stream().filter(r->r.edge().form()!=null&&r.edge().form().medianGaps().stream().anyMatch(g->g.low()<0&&g.high()>0)).findFirst().orElseThrow();
            checks+=com.sora.splineroads.editor.NativeAccessLifecycleVerification.run(scene.roads(),scene.target(),host);
            check(faults(scene).isEmpty(),"restoring the access regenerated a stale transverse wall or planting sliver");
        }
    }
    private static Map<String,Integer> inspect(boolean verify){
        var totals=new TreeMap<String,Integer>();double[] angles={0,.3,Math.PI/4,1.7};
        for(int i=0;i<angles.length;i++)for(boolean reverseHost:new boolean[]{false,true})for(boolean reverseDraw:new boolean[]{false,true})
            for(boolean below:new boolean[]{false,true}){
                double rise=new double[]{8,12,24}[i%3];
                try(var scene=scene(angles[i],reverseHost,reverseDraw,below,rise,(i&1)==1)){
                    var faults=faults(scene);for(var fault:faults)totals.merge(fault,1,Integer::sum);
                    if(verify)check(faults.isEmpty(),"native access structures angle="+angles[i]+", reverseHost="+reverseHost+", reverseDraw="+reverseDraw+", below="+below+": "+faults);
                }
            }
        return totals;
    }
    public static int run(){checks=0;inspect(true);shortPhysicalStrip();coincidentMaskEdges();curvedWallFill();replaceDeleteRestore();return checks;}
    public static void main(String[] args){
        if(args.length>0&&args[0].equals("diagnose")){System.out.println(inspect(false));return;}
        System.out.println("Native access structure checks="+run());
    }
    private NativeAccessStructureVerification(){}
}
