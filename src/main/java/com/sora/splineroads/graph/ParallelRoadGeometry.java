package com.sora.splineroads.graph;

import java.util.*;

/** A horizontal offset of an authored alignment, projected into the chosen world-Y plane. */
public final class ParallelRoadGeometry {
    public static final double TOLERANCE=.015;
    private record Offset(Point3 point,Point3 derivative) {}
    /** Position is curve index + local parameter, so a short draft retains its own endpoints. */
    public record Projection(double position,double lateral,Point3 point) {}
    public record Range(double from,double to,double lateral,double y) {
        public Range {
            if(!Double.isFinite(from)||!Double.isFinite(to)||!Double.isFinite(lateral)||!Double.isFinite(y))
                throw new IllegalArgumentException("平行道路参数无效");
        }
        public Range moveEndpoint(List<RoadCurve> reference,boolean start,Point3 pointer,boolean vertical){
            if(vertical)return new Range(from,to,lateral,pointer.y());
            var at=project(reference,pointer);
            return new Range(start?at.position():from,start?to:at.position(),at.lateral(),y);
        }
    }

    /** Re-establish the constraint after a completed build supplies the next start node. */
    public static Range resume(List<RoadCurve> reference,Point3 start,Point3 end,Double fixedY){
        if(start==null)return null;
        var first=project(reference,start);
        double to=end==null?first.position():project(reference,end).position();
        return new Range(first.position(),to,first.lateral(),fixedY==null?start.y():fixedY);
    }

    public static List<RoadCurve> sources(List<RoadGraph.Segment> reference){
        var result=new ArrayList<RoadCurve>();
        for(var road:reference){
            if(road.edge().form()==null&&road.edge().interchange()==null)result.add(road.curve());
            else{
                var rows=road.ribbon().stations();
                for(int i=1;i<rows.size();i++){
                    var a=rows.get(i-1);var b=rows.get(i);double length=horizontal(a.center(),b.center());
                    if(length<=1e-7)continue;
                    // Saved forms and interchange paths carry one surveyed bearing per row.
                    // Reuse it on both incident Hermite spans: independent chord normals leave
                    // gaps proportional to the parallel distance at every bend in the ribbon.
                    double first=Math.hypot(a.rightX(),a.rightZ()),last=Math.hypot(b.rightX(),b.rightZ());
                    if(first<1e-9||last<1e-9)throw new IllegalArgumentException("参考道路切线退化，请选择其他参考道路");
                    double scale=length/3,dy=(b.center().y()-a.center().y())/3;
                    var out=a.center().add(new Point3(a.rightZ()*scale/first,dy,-a.rightX()*scale/first));
                    var in=b.center().sub(new Point3(b.rightZ()*scale/last,dy,-b.rightX()*scale/last));
                    result.add(new RoadCurve(a.center(),out,in,b.center()));
                }
            }
        }
        if(result.isEmpty()||result.size()>8192)throw new IllegalArgumentException("参考道路没有有效长度或超出采样预算");
        return List.copyOf(result);
    }
    public static Projection project(List<RoadCurve> reference,Point3 pointer){
        if(reference.isEmpty())throw new IllegalArgumentException("请先选择平行参考道路");
        double best=Double.POSITIVE_INFINITY,position=0,lateral=0;Point3 point=null;
        for(int index=0;index<reference.size();index++){
            var curve=reference.get(index);var rows=curve.parameterSamples(.08);
            for(int i=1;i<rows.size();i++){
                var left=rows.get(i-1).at();var right=rows.get(i).at();
                double dx=right.x()-left.x(),dz=right.z()-left.z(),den=dx*dx+dz*dz;
                double f=den<1e-12?0:Math.max(0,Math.min(1,((pointer.x()-left.x())*dx+(pointer.z()-left.z())*dz)/den));
                // The adaptive cubic's chord error is bounded by .08 m.
                if(horizontal(left.mix(right,f),pointer)>best+.0800001)continue;
                double low=rows.get(i-1).t(),high=rows.get(i).t();
                // Search each adaptive interval: a curved alignment can have more than one local minimum.
                for(int step=0;step<28;step++){
                    double a=(2*low+high)/3,b=(low+2*high)/3;
                    if(horizontal(curve.at(a),pointer)<=horizontal(curve.at(b),pointer))high=b;else low=a;
                }
                for(double t:new double[]{rows.get(i-1).t(),(low+high)/2,rows.get(i).t()}){
                    var at=curve.at(t);double error=horizontal(at,pointer);
                    if(error>=best)continue;
                    var tangent=curve.tangent(t);double length=Math.hypot(tangent.x(),tangent.z());if(length<1e-9)continue;
                    best=error;position=index+t;point=at;
                    lateral=((pointer.z()-at.z())*tangent.x()-(pointer.x()-at.x())*tangent.z())/length;
                }
            }
        }
        if(point==null)throw new IllegalArgumentException("参考道路切线退化，请选择其他参考道路");
        return new Projection(position,lateral,point);
    }
    public static Point3 point(List<RoadCurve> reference,double position,double lateral,double y){
        if(!Double.isFinite(position)||position<0||position>reference.size()||reference.isEmpty())throw new IllegalArgumentException("平行端点超出参考道路");
        int index=Math.min(reference.size()-1,(int)Math.floor(position));
        return offset(reference.get(index),position-index,lateral,y).point();
    }
    public static List<RoadCurve> curves(List<RoadCurve> reference,Range range){
        double low=Math.min(range.from(),range.to()),high=Math.max(range.from(),range.to());
        if(low<0||high>reference.size()||high-low<1e-9)throw new IllegalArgumentException("请选择不同的平行道路起终点");
        var result=new ArrayList<RoadCurve>();
        for(int i=(int)Math.floor(low);i<reference.size()&&i<high;i++)
            fit(reference.get(i),range.lateral(),range.y(),Math.max(0,low-i),Math.min(1,high-i),0,result);
        if(range.from()>range.to()){
            Collections.reverse(result);
            result.replaceAll(c->new RoadCurve(c.end(),c.in(),c.out(),c.start()));
        }
        if(result.isEmpty())throw new IllegalArgumentException("请选择不同的平行道路起终点");
        return List.copyOf(result);
    }

    public static List<RoadGraph.Segment> alignment(Collection<RoadGraph.Segment> roads,UUID reference){
        var selected=roads.stream().filter(r->r.edge().id().equals(reference)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("平行参考道路已删除，请重新选择"));
        var result=roads.stream().filter(r->r.edge().alignment().equals(selected.edge().alignment()))
                .sorted(Comparator.comparingDouble((RoadGraph.Segment r)->r.edge().paintPhase()).thenComparing(r->r.edge().id())).toList();
        for(int i=1;i<result.size();i++)if(horizontal(result.get(i-1).end().position(),result.get(i).start().position())>.05)
            return List.of(selected); // Disconnected copies must never be joined across empty space.
        return result;
    }
    public static List<RoadCurve> curves(List<RoadGraph.Segment> reference,double distance,int side,double y){
        if(reference.isEmpty()||!Double.isFinite(distance)||distance<0||Math.abs(side)!=1||!Double.isFinite(y))
            throw new IllegalArgumentException("请填写有效的平行距离与高度");
        var result=new ArrayList<RoadCurve>();
        for(var road:reference){
            if(road.edge().form()!=null||road.edge().interchange()!=null){
                var points=road.ribbon().stations();
                for(int i=1;i<points.size();i++){
                    var a=points.get(i-1);var b=points.get(i);
                    var from=new Point3(a.center().x()+a.rightX()*distance*side,y,a.center().z()+a.rightZ()*distance*side);
                    var to=new Point3(b.center().x()+b.rightX()*distance*side,y,b.center().z()+b.rightZ()*distance*side);
                    if(horizontal(from,to)>1e-7)result.add(RoadCurve.line(from,to));
                }
            }else fit(road.curve(),distance*side,y,0,1,0,result);
            if(result.size()>8192)throw new IllegalArgumentException("平行道路采样超出资源预算");
        }
        if(result.isEmpty())throw new IllegalArgumentException("参考道路没有有效长度");
        return List.copyOf(result);
    }
    public static int side(List<RoadGraph.Segment> reference,Point3 pointer){
        double best=Double.POSITIVE_INFINITY,lateral=0;
        for(var road:reference){
            var rows=road.ribbon().stations();
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1).center();var b=rows.get(i).center();double dx=b.x()-a.x(),dz=b.z()-a.z(),den=dx*dx+dz*dz;
                if(den<1e-12)continue;
                double f=Math.max(0,Math.min(1,((pointer.x()-a.x())*dx+(pointer.z()-a.z())*dz)/den));
                double x=pointer.x()-a.x()-dx*f,z=pointer.z()-a.z()-dz*f,error=x*x+z*z;
                if(error<best){best=error;lateral=-dz*x+dx*z;}
            }
        }
        return lateral<0?-1:1;
    }
    private static void fit(RoadCurve source,double distance,double y,double from,double to,int depth,List<RoadCurve> result){
        var a=offset(source,from,distance,y);var b=offset(source,to,distance,y);double scale=(to-from)/3;
        var curve=new RoadCurve(a.point(),a.point().add(a.derivative().mul(scale)),b.point().sub(b.derivative().mul(scale)),b.point());
        double error=0;
        for(double f:new double[]{.125,.25,.5,.75,.875})error=Math.max(error,horizontal(curve.at(f),offset(source,from+(to-from)*f,distance,y).point()));
        if(error>TOLERANCE&&depth<20){double middle=(from+to)/2;fit(source,distance,y,from,middle,depth+1,result);fit(source,distance,y,middle,to,depth+1,result);return;}
        if(error>TOLERANCE)throw new IllegalArgumentException("参考曲线局部退化，请调整平行距离");
        if(horizontal(curve.start(),curve.end())>1e-7)result.add(curve);
        if(result.size()>8192)throw new IllegalArgumentException("平行道路采样超出资源预算");
    }
    private static Offset offset(RoadCurve c,double t,double distance,double y){
        var p=c.at(t);var v=c.tangent(t);double length=Math.hypot(v.x(),v.z());
        if(length<1e-9)throw new IllegalArgumentException("参考道路切线退化，请选择其他参考道路");
        var left=c.in().sub(c.out().mul(2)).add(c.start());var right=c.end().sub(c.in().mul(2)).add(c.out());
        var acceleration=left.mix(right,t).mul(6);double rate=(v.x()*acceleration.x()+v.z()*acceleration.z())/(length*length*length);
        var point=new Point3(p.x()-distance*v.z()/length,y,p.z()+distance*v.x()/length);
        var derivative=new Point3(v.x()+distance*(-acceleration.z()/length+v.z()*rate),0,v.z()+distance*(acceleration.x()/length-v.x()*rate));
        return new Offset(point,derivative);
    }
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private ParallelRoadGeometry(){}
}
