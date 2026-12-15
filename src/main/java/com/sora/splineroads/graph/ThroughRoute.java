package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;

/** Cubic interpolation through every clicked position, including its elevation. */
public final class ThroughRoute {
    public static List<RoadCurve> curves(Point3 start,List<Point3> via,Point3 end){
        if(via.size()>254)throw new IllegalArgumentException("单次曲线最多支持 256 个点");
        var points=new ArrayList<Point3>();points.add(start);points.addAll(via);points.add(end);
        var knots=new double[points.size()];
        for(int i=1;i<points.size();i++){
            double run=points.get(i).distance(points.get(i-1));
            if(run<.001)throw new IllegalArgumentException("相邻经过点重合");
            knots[i]=knots[i-1]+Math.sqrt(run);
        }
        var tangents=new ArrayList<Point3>();
        for(int i=0;i<points.size();i++){
            var before=Math.max(0,i-1);var after=Math.min(points.size()-1,i+1);
            if(i==0||i==points.size()-1)tangents.add(rate(points.get(before),points.get(after),knots[after]-knots[before]));
            else{
                double a=knots[i]-knots[before],b=knots[after]-knots[i];
                tangents.add(rate(points.get(before),points.get(i),a).mix(rate(points.get(i),points.get(after),b),a/(a+b)));
            }
        }
        var result=new ArrayList<RoadCurve>();
        for(int i=1;i<points.size();i++){
            var a=points.get(i-1);var b=points.get(i);double run=(knots[i]-knots[i-1])/3;
            result.add(new RoadCurve(a,step(a,tangents.get(i-1),run),step(b,tangents.get(i),-run),b));
        }
        return List.copyOf(result);
    }
    private static Point3 rate(Point3 a,Point3 b,double time){return new Point3((b.x()-a.x())/time,(b.y()-a.y())/time,(b.z()-a.z())/time);}
    private static Point3 step(Point3 p,Point3 v,double amount){return RoadFixtures.offset(p,v.x()*amount,v.y()*amount,v.z()*amount);}
    private ThroughRoute(){}
}
