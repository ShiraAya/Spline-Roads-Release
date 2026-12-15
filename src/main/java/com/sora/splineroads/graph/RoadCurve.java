package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** A cubic span with explicit 3-D control handles. Handles never create graph nodes. */
public record RoadCurve(Point3 start, Point3 out, Point3 in, Point3 end) {
    public RoadCurve {
        Objects.requireNonNull(start);
        Objects.requireNonNull(out);
        Objects.requireNonNull(in);
        Objects.requireNonNull(end);
    }

    public static RoadCurve line(Point3 start, Point3 end) {
        return new RoadCurve(start, start.mix(end, 1.0 / 3), start.mix(end, 2.0 / 3), end);
    }

    public record Sample(double t,Point3 at){}
    public record Split(RoadCurve first,RoadCurve second){}
    public Split split(double f){
        var a=start.mix(out,f);var b=out.mix(in,f);var c=in.mix(end,f);
        var u=a.mix(b,f);var v=b.mix(c,f);var mid=u.mix(v,f);
        return new Split(new RoadCurve(start,a,u,mid),new RoadCurve(mid,v,c,end));
    }
    public Point3 at(double f){var a=start.mix(out,f);var b=out.mix(in,f);var c=in.mix(end,f);return a.mix(b,f).mix(b.mix(c,f),f);}
    public Point3 tangent(double t){
        var a=out.mix(in,t).mix(in.mix(end,t),t);var b=start.mix(out,t).mix(out.mix(in,t),t);
        return new Point3(3*(a.x()-b.x()),3*(a.y()-b.y()),3*(a.z()-b.z()));
    }
    public List<Point3> samples(double tolerance){return parameterSamples(tolerance).stream().map(Sample::at).toList();}
    public List<Sample> parameterSamples(double tolerance) {
        if (!(tolerance > 0) || !Double.isFinite(tolerance)) {
            throw new IllegalArgumentException("无效的采样精度");
        }
        List<Sample> result = new ArrayList<>();
        result.add(new Sample(0,start));
        subdivide(result, tolerance, 0,0,1);
        return List.copyOf(result);
    }

    private void subdivide(List<Sample> result, double tolerance, int depth,double t0,double t1) {
        // The difference from the cubic representation of the chord is another
        // Bezier curve. Its control hull bounds error, including collinear overshoot.
        double error = Math.max(out.distance(start.mix(end, 1.0 / 3)),
                                in.distance(start.mix(end, 2.0 / 3)));
        if (result.size() >= 16384) throw new IllegalArgumentException("曲线采样超出资源预算");
        if (error <= tolerance) {
            result.add(new Sample(t1,end));
            return;
        }
        if (depth == 24) throw new IllegalArgumentException("曲线采样未达到精度");
        var halves=split(.5);double mid=(t0+t1)*.5;
        halves.first().subdivide(result,tolerance,depth+1,t0,mid);
        halves.second().subdivide(result,tolerance,depth+1,mid,t1);
    }
}
