package com.sora.splineroads.graph;

import java.util.*;

/** Refuge bounded by the two real approaches and the inside of the turning lane. */
public final class SlipRefuges {
    public static List<RoadEnvelope.Deck> envelope(RoadGraph.Segment s,RoadRibbon path){
        if(s.edge().profile().roadClass()!=CrossSection.RoadClass.TURN_LANE||s.start().socket()==null||s.end().socket()==null)return List.of();
        if(s.edge().form()!=null&&s.edge().form().classic())return List.of();
        var curve=s.curve();var a=s.start().position();var b=s.end().position();
        var start=curve.tangent(0);var end=curve.tangent(1);
        double det=start.x()*end.z()-start.z()*end.x();
        if(Math.abs(det)<1e-7)return List.of();
        double along=((b.x()-a.x())*end.z()-(b.z()-a.z())*end.x())/det;
        if(along<0||along>a.distance(b)*1.6)return List.of();
        var corner=new Point3(a.x()+along*start.x(),(a.y()+b.y())*.5,a.z()+along*start.z());
        var form=s.edge().form();
        if(form!=null&&form.islandAnchor()!=null)corner=a.add(form.islandAnchor());
        var result=new ArrayList<RoadEnvelope.Deck>();var rows=path.stations();
        for(int i=1;i<rows.size();i++){
            var prev=rows.get(i-1);var next=rows.get(i);
            var p=prev.center();var q=next.center();
            if(form!=null&&form.islandAnchor()!=null){
                double inside=s.edge().profile().id().endsWith("_left")?1:-1;
                p=prev.at(inside*s.edge().profile().width()/2);q=next.at(inside*s.edge().profile().width()/2);
            }
            var face=new RoadEnvelope.Deck(p,q,corner,0,-1);
            if(Math.abs(face.area())>1e-7)result.add(face);
        }
        return result;
    }
    public static List<RoadFixtures.Part> parts(List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> masks,boolean walk){
        return parts(faces,masks,walk,List.of());
    }
    public static List<RoadFixtures.Part> parts(List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> masks,boolean walk,List<RoadGraph.Segment> approaches){
        var result=new ArrayList<RoadFixtures.Part>();var island=new ArrayList<RoadEnvelope.Deck>();
        for(var face:faces){
            List<RoadEnvelope.Deck> free=List.of(face);
            for(var mask:masks){
                if(free.isEmpty())break;
                if(!RoadEnvelope.hasArea(RoadEnvelope.overlap(face,mask)))continue;
                // Project the horizontal footprint onto the island plane so raised footways also clip it.
                var cut=new RoadEnvelope.Deck(on(face,mask.a()),on(face,mask.b()),on(face,mask.c()),0,-1);
                var next=new ArrayList<RoadEnvelope.Deck>();for(var piece:free)next.addAll(RoadEnvelope.subtract(piece,cut));free=next;
            }
            for(var piece:free){
                if(Math.abs(piece.area())<1e-6)continue;
                stamp(result,piece,walk?.2:.04,walk?0xffb6b1aa:0xff5d5f5c,walk?RoadFixtures.Surface.CONCRETE:RoadFixtures.Surface.PAINT);
                if(walk){island.add(piece);continue;}
                var up=new Point3(0,.054,0);
                hatch(List.of(piece.a(),piece.b(),piece.c()),polygon->{
                    for(int j=2;j<polygon.size();j++){
                        var tri=new RoadEnvelope.Deck(polygon.get(0).add(up),polygon.get(j-1).add(up),polygon.get(j).add(up),0,-1);
                        if(Math.abs(tri.area())>1e-6)stamp(result,tri,.003,0xffedeee2,RoadFixtures.Surface.ROAD_MARKING);
                    }
                });
            }
        }
        if(!island.isEmpty())tactile(result,island,approaches);
        return result;
    }
    /** Clip each diagonal paint band to its refuge polygon, interpolating heights on the pavement. */
    static void hatch(List<Point3> polygon,java.util.function.Consumer<List<Point3>> emit){
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        for(var vertex:polygon){
            double axis=vertex.x()+vertex.z();
            min=Math.min(min,axis);
            max=Math.max(max,axis);
        }
        double half=.175*Math.sqrt(2);
        for(double center=3*Math.ceil((min-half)/3);center<max+half;center+=3){
            var stripe=halfPlane(halfPlane(polygon,center-half,1),center+half,-1);
            if(RoadEnvelope.hasArea(stripe))emit.accept(stripe);
        }
    }
    private static List<Point3> halfPlane(List<Point3> polygon,double limit,int direction){
        if(polygon.isEmpty())return polygon;
        var kept=new ArrayList<Point3>();
        var previous=polygon.get(polygon.size()-1);
        double a=direction*(previous.x()+previous.z()-limit);
        for(var next:polygon){
            double b=direction*(next.x()+next.z()-limit);
            if(a*b<0)kept.add(previous.mix(next,a/(a-b)));
            if(b>=0)kept.add(next);
            previous=next;
            a=b;
        }
        return kept;
    }

    private static Point3 center(RoadEnvelope.Deck face){
        return face.a().add(face.b()).add(face.c()).mul(1.0/3);
    }
    private static void tactile(List<RoadFixtures.Part> result,List<RoadEnvelope.Deck> island,List<RoadGraph.Segment> approaches){
        var origin=center(island.stream().max(Comparator.comparingDouble(f->Math.abs(f.area()))).orElseThrow());
        var targets=new ArrayList<Point3>();
        for(var approach:approaches){
            var section=approach.edge().profile();var path=approach.ribbon();
            var st=path.station(Gantries.project(path,origin));double left=-section.width()/2;
            Point3 best=null;
            for(var band:section.bands()){
                if(band.tactile()){
                    double at=left+band.width()/2;at+=Math.signum(at)*(band.width()/2-.8);
                    var target=st.at(at);
                    if(best==null||target.distance(origin)<best.distance(origin))best=target;
                }
                left+=band.width();
            }
            if(best!=null)targets.add(best);
        }
        var directions=new ArrayList<Point3>();
        for(var target:targets){
            var d=target.sub(origin);double length=Math.hypot(d.x(),d.z());if(length<.6)continue;
            var dir=new Point3(d.x()/length,0,d.z()/length);
            if(directions.stream().anyMatch(v->v.x()*dir.x()+v.z()*dir.z()>.98))continue;
            directions.add(dir);
            var end=origin.add(dir.mul(length+1));var side=dir.left();
            paintStrip(result,island,origin,end,side,.60,.202,.015,0xffe1b849);
            for(double x:new double[]{-.18,0,.18})
                paintStrip(result,island,origin.add(side.mul(x)),end.add(side.mul(x)),side,.06,.217,.02,0xffe7c363);
        }
    }
    private static void paintStrip(List<RoadFixtures.Part> out,List<RoadEnvelope.Deck> island,Point3 from,Point3 to,Point3 side,double width,double up,double height,int color){
        var offset=side.mul(width/2);
        var a=from.sub(offset);var b=from.add(offset);var c=to.add(offset);var d=to.sub(offset);
        for(var face:island)for(var strip:List.of(new RoadEnvelope.Deck(a,b,c,0,-1),new RoadEnvelope.Deck(a,c,d,0,-1))){
            var patch=RoadEnvelope.overlap(strip,face);
            if(!RoadEnvelope.hasArea(patch))continue;
            for(int i=2;i<patch.size();i++){
                var h=new Point3(0,up,0);
                var piece=new RoadEnvelope.Deck(on(face,patch.get(0)).add(h),on(face,patch.get(i-1)).add(h),on(face,patch.get(i)).add(h),0,-1);
                stamp(out,piece,height,color,RoadFixtures.Surface.ROAD_MARKING);
            }
        }
    }
    private static Point3 on(RoadEnvelope.Deck d,Point3 p){return new Point3(p.x(),d.yAt(p),p.z());}
    static void stamp(List<RoadFixtures.Part> parts,RoadEnvelope.Deck t,double height,int color,RoadFixtures.Surface mat){
        var p=t.area()>0?t.b():t.a();var q=t.area()>0?t.a():t.b();var tip=t.c();
        double w=Math.hypot(q.x()-p.x(),q.z()-p.z());if(w<1e-6)return;
        var mid=p.mix(q,.5);var right=new Point3((q.x()-p.x())/w,0,(q.z()-p.z())/w);
        parts.add(new RoadFixtures.Part(mid,tip,w,height,color,height>.01,true,right,new Point3(0,0,0),mat));
    }
    private SlipRefuges(){}
}

