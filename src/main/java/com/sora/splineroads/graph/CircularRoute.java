package com.sora.splineroads.graph;

import java.util.*;

/** Circular horizontal alignment through three authored points. Vertical ordinates interpolate by arc length. */
public final class CircularRoute {
    public static List<RoadCurve> through(Point3 a,Point3 mid,Point3 b){
        double mx=mid.x()-a.x(),mz=mid.z()-a.z(),bx=b.x()-a.x(),bz=b.z()-a.z();
        double det=2*(mx*bz-mz*bx);
        if(Math.abs(det)<=Math.ulp(Math.max(1,Math.abs(mx*bz)+Math.abs(mz*bx)))*8)throw new IllegalArgumentException("三点共线，无法确定圆弧");
        double mm=mx*mx+mz*mz,bb=bx*bx+bz*bz;
        double cx=a.x()+(mm*bz-bb*mz)/det,cz=a.z()+(mx*bb-bx*mm)/det;
        double radius=Math.hypot(a.x()-cx,a.z()-cz);double start=Math.atan2(a.z()-cz,a.x()-cx);
        double middle=Math.atan2(mid.z()-cz,mid.x()-cx);double end=Math.atan2(b.z()-cz,b.x()-cx);
        double direction=det>0?1:-1;
        var parts=new ArrayList<RoadCurve>();append(parts,cx,cz,radius,start,direction*positive(direction*(middle-start)),a,mid);
        append(parts,cx,cz,radius,middle,direction*positive(direction*(end-middle)),mid,b);return List.copyOf(parts);
    }
    private static double positive(double angle){double value=angle%(2*Math.PI);return value<0?value+2*Math.PI:value;}
    private static void append(List<RoadCurve> out,double cx,double cz,double radius,double start,double sweep,Point3 first,Point3 last){
        double limit=(Math.PI/2)*Math.min(1,Math.pow(.01/(radius*.00028),1d/6));
        int steps=Math.max(1,(int)Math.ceil(Math.abs(sweep)/limit));if(steps>8192)throw new IllegalArgumentException("圆弧超出采样预算");
        double step=sweep/steps,handle=4d/3*Math.tan(step/4)*radius;var a=first;
        for(int i=1;i<=steps;i++){
            double t0=start+(i-1)*step,t1=start+i*step,y=first.y()+(last.y()-first.y())*i/steps;
            var b=i==steps?last:new Point3(cx+radius*Math.cos(t1),y,cz+radius*Math.sin(t1));double dy=(b.y()-a.y())/3;
            var o=new Point3(a.x()-Math.sin(t0)*handle,a.y()+dy,a.z()+Math.cos(t0)*handle);
            var in=new Point3(b.x()+Math.sin(t1)*handle,b.y()-dy,b.z()-Math.cos(t1)*handle);
            out.add(new RoadCurve(a,o,in,b));a=b;
        }
    }
    public static RoadRibbon ribbon(List<RoadCurve> spans){
        var all=new ArrayList<Point3>();for(var curve:spans){var part=curve.samples(.025);if(all.isEmpty())all.add(part.get(0));all.addAll(part.subList(1,part.size()));}
        return RoadRibbon.fromPoints(all);
    }
    public static List<RoadGraph.Segment> segments(RoadGraph.Segment source,List<RoadCurve> spans){
        var result=new ArrayList<RoadGraph.Segment>();var e=source.edge();var a=source.start();double station=0;
        for(int i=0;i<spans.size();i++){
            var c=spans.get(i);var b=i+1==spans.size()?source.end():new RoadGraph.Node(UUID.randomUUID(),c.end(),Map.of(),null,TrafficSignals.NONE,true);
            var id=i==0?e.id():UUID.randomUUID();double length=RoadRibbon.of(c).length();
            var edge=new RoadGraph.Edge(id,e.owner(),a.id(),b.id(),c.out(),c.in(),e.profile(),e.clearance(),e.structure(),e.rail(),
                e.leftBoundary().within(station,station+length),e.rightBoundary().within(station,station+length),e.terrainWork(),
                i==0?e.startPort():RoadGraph.Edge.port(id,true),i+1==spans.size()?e.endPort():RoadGraph.Edge.port(id,false),e.paintPhase()+station);
            result.add(new RoadGraph.Segment(a,b,edge.withAlignment(e.alignment()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp())));a=b;station+=length;
        }return List.copyOf(result);
    }
    private CircularRoute(){}
}
