package com.sora.splineroads.graph;

import java.util.*;

/** Interactive snapping only affects the draft. A node hit carries its authored graph ID to the server. */
public final class RoadSnapping {
    public enum Mode {
        NODE("节点"),EDGE("边缘"),LANE("车道"),TANGENT("切线"),GRADE("坡度"),ANGLE("角度"),PARALLEL("平行"),GRID("网格");
        public final String label;Mode(String label){this.label=label;}
    }
    public record Hit(Point3 point,Point3 tangent,UUID node,Mode mode,double error,UUID road,String band,int side){
        public Hit(Point3 p,Point3 tangent,UUID node,Mode mode,double error){this(p,tangent,node,mode,error,null,"",0);}
    }
    private record Offset(double x,double lift,Mode kind,String band,int side,double width){}
    public static Hit find(Point3 pointer,Collection<RoadGraph.Segment> roads,Set<Mode> modes,double radius){
        return find(pointer,roads,modes,radius,false);
    }
    public static Hit find(Point3 pointer,Collection<RoadGraph.Segment> roads,Set<Mode> modes,double radius,boolean motorOnly){
        Hit best=null;
        for(var road:roads){
            if(!road.edge().rail().sources().isEmpty())continue;
            var ribbon=road.ribbon();var p=road.edge().profile();var stations=ribbon.stations();
            if(modes.contains(Mode.NODE)){
                for(int index:new int[]{0,stations.size()-1}){
                    var n=index==0?road.start():road.end();double d=n.position().distance(pointer);
                    if(!motorOnly)d=Math.min(d,endDistance(pointer,stations.get(index),p));
                    if(d<=radius&&(best==null||best.mode()!=Mode.NODE||d<best.error()))
                        best=new Hit(n.position(),road.curve().tangent(index==0?0:1),n.id(),Mode.NODE,d,road.edge().id(),"",0);
                }
            }
            if(best!=null&&best.mode()==Mode.NODE)continue;
            var offsets=new ArrayList<Offset>();double x=-p.width()/2;
            if(modes.contains(Mode.EDGE)){offsets.add(new Offset(x,p.bands().get(0).height(),Mode.EDGE,"",-1,0));offsets.add(new Offset(-x,p.bands().get(p.bands().size()-1).height(),Mode.EDGE,"",1,0));}
            for(var b:p.bands()){
                if(modes.contains(Mode.LANE)&&b.direction()!=CrossSection.Flow.NONE&&(!motorOnly||b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS))offsets.add(new Offset(x+b.width()/2,b.height(),Mode.LANE,b.id(),0,b.width()));x+=b.width();
            }
            if(modes.contains(Mode.TANGENT)||modes.contains(Mode.GRADE)||modes.contains(Mode.PARALLEL))offsets.add(new Offset(0,0,Mode.TANGENT,"",0,0));
            for(int i=1;i<stations.size();i++)for(var offset:offsets){
                var a=stations.get(i-1).at(offset.x());var b=stations.get(i).at(offset.x());
                var v=new Point3(b.x()-a.x(),b.y()-a.y(),b.z()-a.z());double l=v.x()*v.x()+v.y()*v.y()+v.z()*v.z();
                if(l<1e-14)continue;
                double f=((pointer.x()-a.x())*v.x()+(pointer.y()-a.y()-offset.lift())*v.y()+(pointer.z()-a.z())*v.z())/l;
                var q=a.mix(b,Math.max(0,Math.min(1,f)));q=new Point3(q.x(),q.y()+offset.lift(),q.z());double d=q.distance(pointer);
                if(d<=radius&&(best==null||d<best.error())){
                    // A completed merge has no lane left here, even though its
                    // band remains in the profile so the operation can be undone.
                    if(offset.kind()==Mode.LANE){
                        double t=Math.max(0,Math.min(1,f)),left=offset.x()-offset.width()/2,right=offset.x()+offset.width()/2;
                        var lo=stations.get(i-1).at(left).mix(stations.get(i).at(left),t);
                        var hi=stations.get(i-1).at(right).mix(stations.get(i).at(right),t);
                        if(lo.distance(hi)<1e-5)continue;
                    }
                    best=new Hit(q,v,null,offset.kind(),d,road.edge().id(),offset.band(),offset.side());
                }
            }
        }
        return best;
    }
    /** A wide bridge end is one node across its full cross section, not a 1.5 m dot at the median. */
    private static double endDistance(Point3 pointer,RoadRibbon.Station row,CrossSection section){
        double best=Double.POSITIVE_INFINITY,left=-section.width()/2;
        for(var band:section.bands()){
            var a=row.at(left).add(new Point3(0,band.height(),0));left+=band.width();
            var b=row.at(left).add(new Point3(0,band.height(),0));var v=b.sub(a);
            double length=v.x()*v.x()+v.y()*v.y()+v.z()*v.z();
            if(length<1e-12)continue;
            var delta=pointer.sub(a);double t=Math.max(0,Math.min(1,(delta.x()*v.x()+delta.y()*v.y()+delta.z()*v.z())/length));
            best=Math.min(best,pointer.distance(a.mix(b,t)));
        }
        return best;
    }
    public static Point3 constrain(Point3 p,Point3 start,Hit reference,Set<Mode> modes,double angleStep,double grid){
        return constrain(p,start,reference,modes,angleStep,grid,false);
    }
    /** Cardinal drawing has priority over relative angle/parallel snapping; grade remains independent. */
    public static Point3 constrain(Point3 p,Point3 start,Hit reference,Set<Mode> modes,double angleStep,double grid,boolean cardinal){
        if(modes.contains(Mode.GRID))p=new Point3(Math.rint(p.x()/grid)*grid,p.y(),Math.rint(p.z()/grid)*grid);
        if(start==null)return p;
        if(cardinal)p=cardinal(p,start);
        double x=p.x()-start.x(),z=p.z()-start.z(),distance=Math.hypot(x,z),angle=Math.atan2(z,x),y=p.y();
        if(!cardinal&&reference!=null&&modes.contains(Mode.PARALLEL)){
            var v=reference.tangent();angle=Math.atan2(v.z(),v.x());if(x*v.x()+z*v.z()<0)angle+=Math.PI;
        }else if(!cardinal&&modes.contains(Mode.ANGLE)){double step=Math.toRadians(angleStep);angle=Math.rint(angle/step)*step;}
        if(reference!=null&&modes.contains(Mode.GRADE)){
            var v=reference.tangent();double l=Math.hypot(v.x(),v.z());
            if(l>1e-8)y=start.y()+Math.copySign(distance,x*v.x()+z*v.z())*v.y()/l;
        }
        if(cardinal||!modes.contains(Mode.PARALLEL)&&!modes.contains(Mode.ANGLE))return new Point3(p.x(),y,p.z());
        return new Point3(start.x()+distance*Math.cos(angle),y,start.z()+distance*Math.sin(angle));
    }
    /** Project onto the nearest world X/Z axis through the anchor, without altering elevation. */
    public static Point3 cardinal(Point3 point,Point3 anchor){
        if(point==null||anchor==null)return point;
        if(Math.abs(point.x()-anchor.x())>=Math.abs(point.z()-anchor.z()))
            return point.z()==anchor.z()?point:new Point3(point.x(),point.y(),anchor.z());
        return point.x()==anchor.x()?point:new Point3(anchor.x(),point.y(),point.z());
    }
    /** A snap may retain a node/road identity only when it lies exactly on the chosen axis. */
    public static boolean cardinalHit(Point3 point,Point3 anchor,Point3 aimed){
        if(point==null||anchor==null||aimed==null)return false;
        if(aimed.x()==anchor.x()&&aimed.z()==anchor.z())return point.x()==anchor.x()&&point.z()==anchor.z();
        return aimed.x()==anchor.x()?point.x()==anchor.x():point.z()==anchor.z();
    }
    public static Point3 align(Point3 endpoint,Point3 handle,Point3 tangent){
        double length=endpoint.distance(handle),l=Math.hypot(Math.hypot(tangent.x(),tangent.y()),tangent.z());
        if(l<1e-8)return handle;
        double dot=(handle.x()-endpoint.x())*tangent.x()+(handle.y()-endpoint.y())*tangent.y()+(handle.z()-endpoint.z())*tangent.z();
        double f=Math.copySign(length/l,dot);return new Point3(endpoint.x()+f*tangent.x(),endpoint.y()+f*tangent.y(),endpoint.z()+f*tangent.z());
    }
    private RoadSnapping(){}
}
