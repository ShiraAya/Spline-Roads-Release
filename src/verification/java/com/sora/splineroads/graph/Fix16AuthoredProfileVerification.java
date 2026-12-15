package com.sora.splineroads.graph;

import java.util.*;

/** Editing height alone must not move the plan or create a hill outside the authored levels. */
public final class Fix16AuthoredProfileVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static CrossSection preset(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals(id)).findFirst().orElseThrow();}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection section){
        var first=new RoadGraph.Node(UUID.randomUUID(),a);var last=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(first,last,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1620),first.id(),last.id(),c.out(),c.in(),section,5,RoadGraph.Structure.AUTO));
    }
    public static int run(){
        checks=0;
        var host=road(new Point3(-100,64,0),new Point3(350,64,0),preset("r1"));
        var lane=LaneTapers.lanes(host.edge().profile()).get(0);
        var from=new LaneJunctions.Target(host,lane,.2,0,0);
        var endHost=road(new Point3(-100,64,80),new Point3(350,64,80),preset("r1"));
        var to=new LaneJunctions.Target(endHost,lane,.8,0,0);
        var draft=road(new Point3(0,64,0),new Point3(240,64,80),preset("r1"));
        var flat=List.of(new Point3(35,64,12),new Point3(90,64,32),new Point3(155,64,55),new Point3(205,64,70));
        var baseline=RampRouting.plan(draft,from,to,flat,RampOptions.Connection.DIRECTIONAL);
        for(var levels:List.of(new double[]{64,84,84,64},new double[]{64,44,44,64},new double[]{90,50,78,60})){
            var controls=new ArrayList<Point3>();for(int i=0;i<flat.size();i++){var p=flat.get(i);controls.add(new Point3(p.x(),levels[i],p.z()));}
            var raised=RampRouting.plan(draft,from,to,controls,RampOptions.Connection.DIRECTIONAL);
            check(raised.size()==baseline.size(),"height edit changes horizontal segment count");
            for(int i=0;i<raised.size();i++){
                var c=raised.get(i);var r=baseline.get(i);
                double min=Math.min(c.start().y(),c.end().y()),max=Math.max(c.start().y(),c.end().y());
                for(int j=0;j<=128;j++){
                    var p=c.at(j/128d);var q=r.at(j/128d);
                    check(Math.hypot(p.x()-q.x(),p.z()-q.z())<1e-10,"height-only edit moves the horizontal alignment");
                    check(p.y()>=min-1e-10&&p.y()<=max+1e-10,"authored profile overshoots a level and creates an unrequested hump");
                }
            }
            for(var p:controls)check(raised.stream().anyMatch(c->c.start().equals(p)||c.end().equals(p)),"authored XYZ must remain exact");
        }
        for(double length:new double[]{1.5,4097}){
            var first=road(new Point3(-20,64,0),new Point3(0,64,0),preset("r1"));
            var last=road(new Point3(length,64,0),new Point3(length+20,64,0),preset("r1"));
            var startLane=LaneTapers.lanes(first.edge().profile()).get(0);
            var finishLane=LaneTapers.lanes(last.edge().profile()).get(0);
            var f=new LaneJunctions.Target(first,startLane,1,0,0);var t=new LaneJunctions.Target(last,finishLane,0,0,0);
            var request=road(new Point3(0,64,startLane.center()),new Point3(length,64,finishLane.center()),preset("r1"));
            var routed=RampRouting.fitClearance(request,f,t,List.of(),RampOptions.DEFAULT,
                    (p,r,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of()),List.of(first,last)).segments();
            check(!routed.isEmpty(),"valid straight ramp rejected by arbitrary endpoint-distance guard");
            check(routed.get(0).start().position().distance(request.start().position())<1e-9&&
                    routed.get(routed.size()-1).end().position().distance(request.end().position())<1e-9,"short/long ramp endpoints moved");
            for(var segment:routed)for(var point:segment.curve().samples(.025))check(Math.abs(point.y()-64)<1e-8,"flat short/long route rises gratuitously");
        }
        System.out.println("Fix16 authored profile: "+checks+" checks; XZ invariant under Y edits, no height overshoot");return checks;
    }
    public static void main(String[] args){run();}
    private Fix16AuthoredProfileVerification(){}
}
