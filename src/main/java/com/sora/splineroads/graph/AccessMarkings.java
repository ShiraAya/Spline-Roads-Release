package com.sora.splineroads.graph;

import java.util.*;

/** Native access paint: closed outlines and a single parallel hatch lattice for each island. */
final class AccessMarkings {
    private static final double BORDER=.14, INSET=.13;
    record Wedge(double start,double end,double boundary,double other,boolean closure,RoadRibbon.Station frame,double endLateral) {
        double fraction(double station){return Math.max(0,Math.min(1,(station-start)/(end-start)));}
        double length(){return Math.abs(end-start);}
        int travel(){return end>start?1:-1;}
        Point3 first(RoadRibbon.Station row){return row.at(boundary);}
        Point3 last(RoadRibbon.Station row,double station){
            double f=fraction(station);
            if(closure)return row.at(boundary).mix(row.at(other),f);
            f=f*f*(3-2*f);
            return row.at(boundary).add(new Point3(row.rightX()*other*f,other*f*row.crossGrade(),row.rightZ()*other*f));
        }
        Point3 axis(){return unit(new Point3(frame.rightZ()*travel(),0,-frame.rightX()*travel()));}
        Point3 normal(){
            double sign=closure?Math.signum(other-boundary):Math.signum(other);
            return unit(new Point3(frame.rightX()*sign,0,frame.rightZ()*sign));
        }
    }
    record Result(List<RoadEnvelope.Deck> masks,List<RoadForm.Face> faces){}
    private record Vertex(Point3 point,double stripe){
        Vertex mix(Vertex b,double f){return new Vertex(point.mix(b.point,f),stripe+(b.stripe-stripe)*f);}
    }
    static Result build(Point3 origin,RoadRibbon path,double offset,List<Wedge> wedges){
        var masks=new ArrayList<RoadEnvelope.Deck>();var faces=new ArrayList<RoadForm.Face>();
        for(var wedge:wedges)build(origin,path,offset,wedge,masks,faces);
        return new Result(List.copyOf(masks),List.copyOf(faces));
    }
    private static void build(Point3 origin,RoadRibbon path,double offset,Wedge wedge,
                              List<RoadEnvelope.Deck> masks,List<RoadForm.Face> faces){
        double low=Math.max(0,Math.min(wedge.start,wedge.end)-offset);
        double high=Math.min(path.length(),Math.max(wedge.start,wedge.end)-offset);
        if(high-low<1e-7)return;
        var axis=wedge.axis();var normal=wedge.normal();var reference=wedge.frame.center();
        var cuts=new TreeSet<Double>();cuts.add(low);cuts.add(high);
        for(var row:path.stations())if(row.length()>low+1e-7&&row.length()<high-1e-7)cuts.add(row.length());
        double step=wedge.closure?1:.5;
        for(double d=low+step;d<high-1e-7;d+=step)cuts.add(d);
        // Each short nose uses the same three complete parallel bars. The long
        // closed-end approach uses the same physical pitch across all work sections.
        var stripes=new ArrayList<Double>();
        if(!wedge.closure)for(double f:new double[]{.56,.73,.90}){
            // All work sections use this exact frame and phase. Computing an
            // angle from each truncated bar gave each diagonal a different slope.
            double smooth=f*f*(3-2*f);
            var center=wedge.frame.at(wedge.endLateral).add(axis.mul(-wedge.length()*(1-f)))
                    .add(normal.mul(Math.abs(wedge.other)*smooth/2));
            stripes.add(coordinate(center,reference,axis,normal));
        }
        Double before=null;
        for(double d:cuts){
            if(before==null){before=d;continue;}
            double a=before,b=d;before=d;if(b-a<1e-7)continue;
            var rowA=path.station(a);var rowB=path.station(b);
            var a0=wedge.first(rowA);var a1=wedge.last(rowA,offset+a);
            var b0=wedge.first(rowB);var b1=wedge.last(rowB,offset+b);
            addMask(masks,List.of(a0,a1,b1,b0));
            // Mask the whole old divider, including the half lying just outside
            // the island. Otherwise a white dash remains under the new solid line.
            addMask(masks,stroke(a0,b0,.26));addMask(masks,stroke(a1,b1,.26));
            paint(faces,origin,stroke(a0,b0,BORDER),RoadPaint.WHITE_COLOR);
            paint(faces,origin,stroke(a1,b1,BORDER),RoadPaint.WHITE_COLOR);
            double wa=horizontal(a0,a1),wb=horizontal(b0,b1);
            if(Math.min(wa,wb)<=INSET*2+.01)continue;
            var interior=List.of(a0.mix(a1,INSET/wa),a1.mix(a0,INSET/wa),b1.mix(b0,INSET/wb),b0.mix(b1,INSET/wb));
            var polygon=interior.stream().map(p->new Vertex(p,coordinate(p,reference,axis,normal))).toList();
            double min=polygon.stream().mapToDouble(Vertex::stripe).min().orElseThrow();
            double max=polygon.stream().mapToDouble(Vertex::stripe).max().orElseThrow();
            double thickness=(wedge.closure?.32:.14)*Math.sqrt(2);
            if(wedge.closure){
                double pitch=2.8*Math.sqrt(2);
                for(long k=(long)Math.ceil((min-thickness/2)/pitch);k<=(long)Math.floor((max+thickness/2)/pitch);k++)
                    hatch(faces,origin,polygon,k*pitch,thickness);
            }else for(double stripe:stripes)if(stripe+thickness/2>=min&&stripe-thickness/2<=max)
                hatch(faces,origin,polygon,stripe,thickness);
        }
        double end=wedge.end-offset;
        if(wedge.closure&&end>=low-1e-7&&end<=high+1e-7){
            var row=path.station(end);var a=wedge.first(row);var b=wedge.last(row,wedge.end);
            addMask(masks,stroke(a,b,.26));paint(faces,origin,stroke(a,b,BORDER),RoadPaint.WHITE_COLOR);
        }
    }
    private static void hatch(List<RoadForm.Face> faces,Point3 origin,List<Vertex> polygon,double stripe,double thickness){
        var clipped=clip(clip(polygon,stripe-thickness/2,true),stripe+thickness/2,false);
        if(clipped.size()>2)paint(faces,origin,clipped.stream().map(Vertex::point).toList(),RoadPaint.WHITE_COLOR);
    }
    private static Point3 unit(Point3 p){return p.mul(1/Math.hypot(p.x(),p.z()));}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static double coordinate(Point3 p,Point3 reference,Point3 axis,Point3 normal){
        var d=p.sub(reference);return d.x()*(axis.x()-normal.x())+d.z()*(axis.z()-normal.z());
    }
    private static List<Vertex> clip(List<Vertex> polygon,double bound,boolean above){
        var out=new ArrayList<Vertex>();if(polygon.isEmpty())return out;
        var a=polygon.get(polygon.size()-1);
        for(var b:polygon){
            boolean in=above?a.stripe>=bound:a.stripe<=bound,next=above?b.stripe>=bound:b.stripe<=bound;
            if(in!=next)out.add(a.mix(b,(bound-a.stripe)/(b.stripe-a.stripe)));
            if(next)out.add(b);a=b;
        }
        return out;
    }
    private static List<Point3> stroke(Point3 a,Point3 b,double width){
        double length=horizontal(a,b);if(length<1e-7)return List.of();
        var d=b.sub(a);var side=new Point3(-d.z(),0,d.x()).mul(width/(2*length));
        return List.of(a.sub(side),a.add(side),b.add(side),b.sub(side));
    }
    private static void addMask(List<RoadEnvelope.Deck> target,List<Point3> polygon){
        for(int i=1;i+1<polygon.size();i++){
            var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i),polygon.get(i+1),0,-1);
            if(Math.abs(face.area())>1e-9)target.add(face);
        }
    }
    private static void paint(List<RoadForm.Face> target,Point3 origin,List<Point3> polygon,int color){
        for(int i=1;i+1<polygon.size();i++){
            var a=polygon.get(0);var b=polygon.get(i);var c=polygon.get(i+1);
            var ab=b.sub(a);var ac=c.sub(a);
            if(Math.abs(ab.x()*ac.z()-ab.z()*ac.x())>1e-9)
                target.add(new RoadForm.Face(a.sub(origin),b.sub(origin),c.sub(origin),color,RoadForm.Layer.PAINT));
        }
    }
    private AccessMarkings(){}
}
