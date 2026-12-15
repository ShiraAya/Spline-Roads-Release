package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadCurve;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Keeps the surveyed cubic shape separate from the points explicitly placed by the player. */
public final class RampControlEditor {
    public static final int MAX_CURVES=1024;
    public static final int MAX_CONTROLS=254;
    private final ArrayList<RoadCurve> curves=new ArrayList<>();
    private final ArrayList<Double> knots=new ArrayList<>();
    private final TreeSet<Integer> controls=new TreeSet<>();
    private boolean needsRefit;

    public record Added(int index,boolean created,Point3 point) {}
    private record Nearest(int curve,double parameter,Point3 point,double distance) {}

    public RampControlEditor(List<RoadCurve> source,List<Point3> authored){
        if(source.isEmpty()||source.size()>MAX_CURVES)throw new IllegalArgumentException("匝道曲线数量超出编辑范围");
        if(authored.size()>MAX_CONTROLS)throw new IllegalArgumentException("匝道控制点过多");
        double length=0,extent=0;RoadCurve previous=null;knots.add(0.0);
        for(var curve:source){
            if(previous!=null&&previous.end().distance(curve.start())>1e-6)
                throw new IllegalArgumentException("匝道曲线没有连续接合");
            double geometricLength=0;var samples=curve.parameterSamples(.01);
            for(int i=1;i<samples.size();i++)geometricLength+=samples.get(i-1).at().distance(samples.get(i).at());
            if(geometricLength<1e-8)throw new IllegalArgumentException("匝道曲线长度退化");
            // Match PLAN speed across a join. A fitted vertical profile may change
            // grade at a mouth even though the horizontal tangents are continuous.
            // Using 3-D handle lengths there gives adjacent spans different plan
            // speeds, so even a tiny horizontal drag introduces an overlap wedge.
            double before=previous==null?0:Math.hypot(previous.end().x()-previous.in().x(),previous.end().z()-previous.in().z());
            double after=Math.hypot(curve.out().x()-curve.start().x(),curve.out().z()-curve.start().z());
            extent=before>1e-9&&after>1e-9?extent*after/before:geometricLength;
            if(!Double.isFinite(extent)||extent<1e-8||extent>1e8)extent=geometricLength;
            length+=extent;knots.add(length);curves.add(curve);previous=curve;
        }
        for(var point:authored){
            var nearest=nearest(point);
            if(nearest.distance()>.002)throw new IllegalArgumentException("手动控制点未落在服务端匝道曲线上");
            var added=add(nearest);
            if(!added.created())throw new IllegalArgumentException("匝道控制点重复");
        }
    }

    public List<RoadCurve> curves(){requireFitted();return List.copyOf(curves);}
    public List<Point3> points(){return controls.stream().map(knot->curves.get(knot-1).end()).toList();}

    /** Exact De Casteljau subdivision: adding a handle never refits the road. */
    public Added add(Point3 near){requireFitted();return add(nearest(near));}
    private Added add(Nearest nearest){
        for(int knot:controls)if(curves.get(knot-1).end().distance(nearest.point())<.05)
            return new Added(controls.headSet(knot).size(),false,curves.get(knot-1).end());
        if(controls.size()>=MAX_CONTROLS)throw new IllegalArgumentException("控制点已达 254 个，请先删除不需要的控制点");
        int curve=nearest.curve(),knot;
        if(nearest.parameter()<1e-7)knot=curve;
        else if(nearest.parameter()>1-1e-7)knot=curve+1;
        else{
            if(curves.size()>=MAX_CURVES)throw new IllegalArgumentException("匝道曲线已达编辑上限，请先简化路线");
            var split=curves.get(curve).split(nearest.parameter());
            curves.set(curve,split.first());curves.add(curve+1,split.second());
            knots.add(curve+1,knots.get(curve)+(knots.get(curve+1)-knots.get(curve))*nearest.parameter());
            var shifted=new TreeSet<Integer>();for(int at:controls)shifted.add(at>curve?at+1:at);
            controls.clear();controls.addAll(shifted);knot=curve+1;
        }
        if(knot==0||knot==curves.size())throw new IllegalArgumentException("接入点由所选车道固定，请在匝道中间添加控制点");
        controls.add(knot);
        return new Added(controls.headSet(knot).size(),true,curves.get(knot-1).end());
    }

    /** Move all internal shape nodes smoothly between the neighbouring authored handles. */
    public void move(int index,Point3 point){
        requireFitted();
        int knot=controlKnot(index);var delta=point.sub(curves.get(knot-1).end());
        if(delta.distance(new Point3(0,0,0))<1e-12)return;
        Integer left=controls.lower(knot),right=controls.higher(knot);
        int first=left==null?0:left,last=right==null?curves.size():right;
        double start=knots.get(first),middle=knots.get(knot),end=knots.get(last);
        for(int i=first;i<last;i++){
            var curve=curves.get(i);double a=knots.get(i),b=knots.get(i+1),span=(b-a)/3;
            double wa=weight(a,start,middle,end),wb=weight(b,start,middle,end);
            double da=derivative(a,start,middle,end),db=derivative(b,start,middle,end);
            curves.set(i,new RoadCurve(curve.start().add(delta.mul(wa)),curve.out().add(delta.mul(wa+da*span)),
                    curve.in().add(delta.mul(wb-db*span)),curve.end().add(delta.mul(wb))));
        }
    }

    /** Deleting a handle also invalidates its hidden deformation. Only the remaining
     * authored points may be submitted until the host-aware fitter returns a new shape. */
    public void remove(int index){controls.remove(controlKnot(index));needsRefit=true;}
    private void requireFitted(){
        if(needsRefit)throw new IllegalStateException("控制点已删除，需要按剩余控制点重新拟合匝道");
    }
    private int controlKnot(int index){
        if(index<0||index>=controls.size())throw new IllegalArgumentException("没有选中的匝道控制点");
        return controls.stream().skip(index).findFirst().orElseThrow();
    }
    private static double weight(double s,double a,double p,double b){
        if(s<=a||s>=b)return 0;
        double t=s<=p?(s-a)/(p-a):(b-s)/(b-p);
        return t*t*(3-2*t);
    }
    private static double derivative(double s,double a,double p,double b){
        if(s<=a||s>=b)return 0;
        double t=s<=p?(s-a)/(p-a):(b-s)/(b-p);
        return 6*t*(1-t)/(s<=p?p-a:p-b);
    }
    private Nearest nearest(Point3 point){
        Nearest best=null;
        for(int i=0;i<curves.size();i++){
            var curve=curves.get(i);var samples=curve.parameterSamples(.01);
            for(int j=1;j<samples.size();j++){
                var a=samples.get(j-1);var b=samples.get(j);var line=b.at().sub(a.at());
                double squared=line.x()*line.x()+line.y()*line.y()+line.z()*line.z();
                var relative=point.sub(a.at());
                double t=squared<1e-18?0:Math.max(0,Math.min(1,(relative.x()*line.x()+relative.y()*line.y()+relative.z()*line.z())/squared));
                double distance=a.at().mix(b.at(),t).distance(point);
                if(best!=null&&distance>best.distance()+.025)continue;
                double low=a.t(),high=b.t();
                for(int k=0;k<36;k++){
                    double x=low+(high-low)/3,y=high-(high-low)/3;
                    if(curve.at(x).distance(point)<curve.at(y).distance(point))high=y;else low=x;
                }
                double parameter=(low+high)/2;var candidate=curve.at(parameter);distance=candidate.distance(point);
                if(curve.start().distance(point)<distance){parameter=0;candidate=curve.start();distance=candidate.distance(point);}
                if(curve.end().distance(point)<distance){parameter=1;candidate=curve.end();distance=candidate.distance(point);}
                if(best==null||distance<best.distance())best=new Nearest(i,parameter,candidate,distance);
            }
        }
        if(best==null)throw new IllegalArgumentException("匝道曲线未就绪");
        return best;
    }
}
