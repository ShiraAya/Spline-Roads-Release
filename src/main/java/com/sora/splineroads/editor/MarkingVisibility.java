package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Predicate;

/** Exact visible intervals of a world-space line, evaluated once when a marking drag is released. */
public final class MarkingVisibility {
    public record Range(double from,double to){}
    private static final double DEPTH_EPS=1e-4;
    private final Point3 eye;
    private final List<Occluder> blockers;
    private final Point3 forward,right,up;
    private final Map<Long,List<Integer>> cells=new HashMap<>();
    private final List<Integer> broad=new ArrayList<>();
    private final int[] seen;
    private int query;
    private static final double TILE=.05;
    private record Plane(double x,double y,double z,double constant){
        double at(Point3 p){return x*p.x()+y*p.y()+z*p.z()+constant;}
    }
    private record Occluder(RoadEnvelope.Deck face,Plane depth,Plane first,Plane second,Plane third){}

    /** Clip in screen space, then undo perspective to retain the exact authored metre interval. */
    public static Range withinBox(double[] start,double[] end,double left,double top,double right,double bottom){
        if(start==null||end==null||start[2]<=0||end[2]<=0)return null;
        double lo=0,hi=1;
        for(int axis=0;axis<2;axis++){
            double first=start[axis],delta=end[axis]-first,min=axis==0?left:top,max=axis==0?right:bottom;
            if(Math.abs(delta)<1e-10){if(first<min||first>max)return null;continue;}
            double a=(min-first)/delta,b=(max-first)/delta;
            lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));
            if(hi<=lo+1e-8)return null;
        }
        return new Range(perspective(lo,start[2],end[2]),perspective(hi,start[2],end[2]));
    }
    private static double perspective(double at,double z0,double z1){return at*z0/((1-at)*z1+at*z0);}

    public MarkingVisibility(Point3 eye,Collection<RoadEnvelope.Deck> faces){this(eye,null,faces);}
    public MarkingVisibility(Point3 eye,Point3 direction,Collection<RoadEnvelope.Deck> faces){
        this.eye=eye;forward=direction==null?null:direction.mul(1/length(direction));
        var axis=forward==null?null:cross(forward,Math.abs(forward.y())>.9?new Point3(0,0,1):new Point3(0,1,0));
        right=axis==null?null:axis.mul(1/length(axis));up=axis==null?null:cross(right,forward);
        var result=new ArrayList<Occluder>();
        for(var face:faces){
            var a=face.a().sub(eye);var b=face.b().sub(eye);var c=face.c().sub(eye);
            var normal=cross(b.sub(a),c.sub(a));double length=length(normal);
            if(length<1e-10)continue;
            normal=normal.mul(1/length);double side=dot(normal,a);
            if(Math.abs(side)<DEPTH_EPS)continue;
            double facing=Math.signum(side);
            var depth=new Plane(normal.x()*facing,normal.y()*facing,normal.z()*facing,-Math.abs(side)-DEPTH_EPS);
            var p=edge(a,b,c);var q=edge(b,c,a);var r=edge(c,a,b);
            if(p!=null&&q!=null&&r!=null)result.add(new Occluder(face,depth,p,q,r));
        }
        blockers=List.copyOf(result);
        seen=new int[blockers.size()];
        if(forward!=null)for(int i=0;i<blockers.size();i++){
            var face=blockers.get(i).face();var a=project(face.a().sub(eye));var b=project(face.b().sub(eye));var c=project(face.c().sub(eye));
            if(a==null||b==null||c==null){broad.add(i);continue;}
            int x0=tile(Math.min(a[0],Math.min(b[0],c[0]))),x1=tile(Math.max(a[0],Math.max(b[0],c[0])));
            int y0=tile(Math.min(a[1],Math.min(b[1],c[1]))),y1=tile(Math.max(a[1],Math.max(b[1],c[1])));
            if((long)x1-x0>64||(long)y1-y0>64||((long)x1-x0+1)*((long)y1-y0+1)>64){broad.add(i);continue;}
            for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)cells.computeIfAbsent(key(x,y),k->new ArrayList<>()).add(i);
        }
    }
    static MarkingVisibility collect(SpatialRoads index,Point3 eye,Point3 direction,double minX,double minZ,double maxX,double maxZ,Predicate<UUID> drawn){
        if(index==null)return new MarkingVisibility(eye,direction,List.of());
        minX=Math.min(minX,eye.x());maxX=Math.max(maxX,eye.x());minZ=Math.min(minZ,eye.z());maxZ=Math.max(maxZ,eye.z());
        var faces=new ArrayList<RoadEnvelope.Deck>();var hubs=new HashSet<RoadJunctions.Hub>();
        for(var road:index.query(minX,minZ,maxX,maxZ)){
            if(!drawn.test(road.segment().edge().id()))continue;
            for(var face:index.solid(road.segment().edge().id())){
                if(Math.max(face.a().x(),Math.max(face.b().x(),face.c().x()))<minX||Math.min(face.a().x(),Math.min(face.b().x(),face.c().x()))>maxX
                        ||Math.max(face.a().z(),Math.max(face.b().z(),face.c().z()))<minZ||Math.min(face.a().z(),Math.min(face.b().z(),face.c().z()))>maxZ)continue;
                faces.add(face);
            }
            index.gatherHubs(road,hubs);
        }
        for(var hub:hubs)faces.addAll(hub.deck());
        return new MarkingVisibility(eye,direction,faces);
    }
    private static Plane edge(Point3 a,Point3 b,Point3 inside){
        var n=cross(a,b);double size=length(n);if(size<1e-10)return null;
        double sign=Math.signum(dot(n,inside));if(sign==0)return null;
        double scale=sign/size;return new Plane(n.x()*scale,n.y()*scale,n.z()*scale,0);
    }
    public List<Range> visible(Point3 start,Point3 end){
        var a=start.sub(eye);var b=end.sub(eye);var hidden=new ArrayList<Range>();
        var bounds=new double[2];
        for(var blocker:candidates(a,b)){
            bounds[0]=0;bounds[1]=1;
            if(!clip(blocker.depth(),a,b,bounds)||!clip(blocker.first(),a,b,bounds)
                    ||!clip(blocker.second(),a,b,bounds)||!clip(blocker.third(),a,b,bounds))continue;
            // Verify against the same actual deck ray intersection used by road picking.
            var middle=start.mix(end,(bounds[0]+bounds[1])/2);var ray=middle.sub(eye);double distance=length(ray);
            if(distance<=DEPTH_EPS||blocker.face().ray(eye,ray.mul(1/distance))>=distance-DEPTH_EPS)continue;
            if(bounds[0]<=0&&bounds[1]>=1)return List.of();
            hidden.add(new Range(bounds[0],bounds[1]));
        }
        if(hidden.isEmpty())return List.of(new Range(0,1));
        hidden.sort(Comparator.comparingDouble(Range::from));
        var result=new ArrayList<Range>();double cursor=0;
        for(var h:hidden){
            if(h.from()>cursor+1e-8)result.add(new Range(cursor,h.from()));
            cursor=Math.max(cursor,h.to());
        }
        if(cursor<1-1e-8)result.add(new Range(cursor,1));
        return List.copyOf(result);
    }
    private List<Occluder> candidates(Point3 start,Point3 end){
        if(forward==null)return blockers;
        var a=project(start);var b=project(end);if(a==null||b==null)return blockers;
        int x0=tile(Math.min(a[0],b[0])),x1=tile(Math.max(a[0],b[0]));
        int y0=tile(Math.min(a[1],b[1])),y1=tile(Math.max(a[1],b[1]));
        if((long)x1-x0>64||(long)y1-y0>64||((long)x1-x0+1)*((long)y1-y0+1)>256)return blockers;
        if(++query==0){Arrays.fill(seen,0);query=1;}
        var found=new ArrayList<Occluder>();
        for(int id:broad){seen[id]=query;found.add(blockers.get(id));}
        for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++){
            var list=cells.get(key(x,y));if(list==null)continue;
            for(int id:list)if(seen[id]!=query){seen[id]=query;found.add(blockers.get(id));}
        }
        return found;
    }
    private double[] project(Point3 relative){
        double depth=dot(relative,forward);if(depth<1e-4)return null;
        double x=dot(relative,right)/depth,y=dot(relative,up)/depth;
        return Math.abs(x)>1e6||Math.abs(y)>1e6?null:new double[]{x,y};
    }
    private static int tile(double value){return (int)Math.floor(value/TILE);}
    private static long key(int x,int y){return ((long)x<<32)^(y&0xffffffffL);}
    private static boolean clip(Plane plane,Point3 a,Point3 b,double[] bounds){
        double first=plane.at(a),last=plane.at(b);
        if(first>=0&&last>=0)return true;
        if(first<0&&last<0)return false;
        double t=first/(first-last);
        if(first<0)bounds[0]=Math.max(bounds[0],t);else bounds[1]=Math.min(bounds[1],t);
        return bounds[1]>bounds[0]+1e-10;
    }
    private static Point3 cross(Point3 a,Point3 b){return new Point3(a.y()*b.z()-a.z()*b.y(),a.z()*b.x()-a.x()*b.z(),a.x()*b.y()-a.y()*b.x());}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    private static double length(Point3 a){return Math.sqrt(dot(a,a));}
}
