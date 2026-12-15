package com.sora.splineroads.graph;

import java.util.*;

/** Keep the fragments of one clipped pavement quad conforming before float upload.
 * A point on an existing edge is shared by both sides; no pavement is enlarged. */
final class PavementSeams {
    private record Cut(double fraction,Point3 point){}
    private static final class Vertices {
        final List<Point3> all;
        final Map<Long,List<Point3>> cells;
        Vertices(List<RoadEnvelope.Deck> faces){
            var unique=new LinkedHashSet<Point3>();for(var f:faces){unique.add(f.a());unique.add(f.b());unique.add(f.c());}
            all=List.copyOf(unique);
            if(all.size()<=24){cells=null;return;}
            cells=new HashMap<>();for(var p:all)cells.computeIfAbsent(key(cell(p.x()),cell(p.z())),k->new ArrayList<>()).add(p);
        }
        void collect(Point3 a,Point3 b,List<Cut> cuts){
            double scale=Math.max(Math.max(Math.abs(a.x()),Math.abs(a.y())),Math.abs(a.z()));
            scale=Math.max(scale,Math.max(Math.max(Math.abs(b.x()),Math.abs(b.y())),Math.abs(b.z())));
            double epsilon=Math.max(1e-12,64*Math.ulp(scale));
            var direction=b.sub(a);double lengthSquared=dot(direction,direction);if(lengthSquared==0)return;
            if(cells==null){for(var p:all)candidate(p,a,b,direction,lengthSquared,epsilon,cuts);return;}
            int x0=cell(Math.min(a.x(),b.x())-epsilon),x1=cell(Math.max(a.x(),b.x())+epsilon);
            int z0=cell(Math.min(a.z(),b.z())-epsilon),z1=cell(Math.max(a.z(),b.z())+epsilon);
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)
                for(var p:cells.getOrDefault(key(x,z),List.of()))candidate(p,a,b,direction,lengthSquared,epsilon,cuts);
        }
    }
    private static int cell(double value){return (int)Math.floor(value/8);}
    private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    private static double area(Point3 a,Point3 b,Point3 c){return (b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());}
    private static void candidate(Point3 p,Point3 a,Point3 b,Point3 direction,double lengthSquared,double epsilon,List<Cut> cuts){
        if(p.equals(a)||p.equals(b))return;
        double fraction=dot(p.sub(a),direction)/lengthSquared;
        if(fraction<=0||fraction>=1||p.distance(a)<=epsilon||p.distance(b)<=epsilon)return;
        // Coordinate roundoff only: a nearby road at another height is not a seam.
        if(p.distance(a.mix(b,fraction))<=epsilon)cuts.add(new Cut(fraction,p));
    }
    static List<RoadEnvelope.Deck> stitch(List<RoadEnvelope.Deck> faces){
        if(faces.size()<2)return faces;
        var vertices=new Vertices(faces);ArrayList<RoadEnvelope.Deck> result=null;
        var cuts=new ArrayList<Cut>();
        for(int index=0;index<faces.size();index++){
            var face=faces.get(index);var corners=List.of(face.a(),face.b(),face.c());
            ArrayList<Point3> ring=null;
            for(int edge=0;edge<3;edge++){
                var a=corners.get(edge);var b=corners.get((edge+1)%3);cuts.clear();vertices.collect(a,b,cuts);
                if(!cuts.isEmpty()&&ring==null){ring=new ArrayList<>();for(int prior=0;prior<edge;prior++)ring.add(corners.get(prior));}
                if(ring==null)continue;
                ring.add(a);cuts.sort(Comparator.comparingDouble(Cut::fraction));
                Point3 last=a;
                for(var cut:cuts){
                    double epsilon=Math.max(1e-12,64*Math.ulp(Math.max(Math.abs(cut.point().x()),Math.max(Math.abs(cut.point().y()),Math.abs(cut.point().z())))));
                    if(cut.point().distance(last)>epsilon){ring.add(cut.point());last=cut.point();}
                }
            }
            if(ring==null){if(result!=null)result.add(face);continue;}
            if(result==null){result=new ArrayList<>();result.addAll(faces.subList(0,index));}
            triangulate(face,ring,result);
        }
        return result==null?faces:result;
    }
    /** Convex fragments with collinear boundary cuts need n-2 triangles. Choose a
     * real corner first so an almost-collinear ear cannot discard a shared cut. */
    private static void triangulate(RoadEnvelope.Deck source,ArrayList<Point3> ring,List<RoadEnvelope.Deck> output){
        double sign=Math.signum(source.area());
        while(ring.size()>3){
            int best=-1;double largest=0;
            for(int i=0;i<ring.size();i++){
                int previous=(i+ring.size()-1)%ring.size(),next=(i+1)%ring.size();
                var from=ring.get(previous);var to=ring.get(next);
                double a=sign*area(from,ring.get(i),to);
                if(a<=largest)continue;
                // An ear that jumps over another boundary cut would emit the old
                // long edge again and leave that cut in a zero-area triangle.
                boolean skipsCut=false;var direction=to.sub(from);double lengthSquared=dot(direction,direction);
                double scale=Math.max(Math.max(Math.abs(from.x()),Math.abs(from.y())),Math.abs(from.z()));
                scale=Math.max(scale,Math.max(Math.max(Math.abs(to.x()),Math.abs(to.y())),Math.abs(to.z())));
                double epsilon=Math.max(1e-12,64*Math.ulp(scale));
                for(int j=0;j<ring.size();j++)if(j!=i&&j!=previous&&j!=next){
                    var p=ring.get(j);double fraction=dot(p.sub(from),direction)/lengthSquared;
                    if(fraction>0&&fraction<1&&p.distance(from.mix(to,fraction))<=epsilon){skipsCut=true;break;}
                }
                if(!skipsCut){largest=a;best=i;}
            }
            if(best<0){
                // Preserve even a numerically collinear residual; never discard
                // a piece of pavement if roundoff leaves no positive ear.
                for(int i=2;i<ring.size();i++)output.add(triangle(source,ring.get(0),ring.get(i-1),ring.get(i)));
                return;
            }
            output.add(triangle(source,ring.get((best+ring.size()-1)%ring.size()),ring.get(best),ring.get((best+1)%ring.size())));
            ring.remove(best);
        }
        if(ring.size()==3)output.add(triangle(source,ring.get(0),ring.get(1),ring.get(2)));
    }
    private static RoadEnvelope.Deck triangle(RoadEnvelope.Deck source,Point3 a,Point3 b,Point3 c){
        return new RoadEnvelope.Deck(a,b,c,source.clearance(),source.strip(),source.thickness(),source.plantingSeat(),source.pier(),source.contact());
    }
    private PavementSeams(){}
}
