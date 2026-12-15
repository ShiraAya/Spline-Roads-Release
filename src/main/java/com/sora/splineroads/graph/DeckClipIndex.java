package com.sora.splineroads.graph;

import java.util.*;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Native broad phase for repeatedly clipping small paint faces against a road's masks. */
public final class DeckClipIndex {
    private static final int CELL=8, MAX_REFERENCES=32_768, MAX_CELLS_PER_FACE=256;
    private static final int RUN_THRESHOLD=1024, LEAF_SIZE=12;
    private static final double EPS=1e-7;
    private record Bounds(RoadEnvelope.Deck face,double minX,double minZ,double maxX,double maxZ){
        boolean overlaps(double x0,double z0,double x1,double z1){
            return x0<=maxX+EPS&&x1>=minX-EPS&&z0<=maxZ+EPS&&z1>=minZ-EPS;
        }
    }
    private final List<Bounds> faces;
    private final Long2ObjectOpenHashMap<IntArrayList> cells=new Long2ObjectOpenHashMap<>();
    private final BitSet wide=new BitSet();
    // Long connected approaches can exceed the grid's reference budget. Their
    // triangles follow the alignment, so bound contiguous runs without sorting
    // or changing subtraction order (including repeated faces).
    private record Run(double minX,double minZ,double maxX,double maxZ,int from,int to,Run left,Run right){}
    private final Run root;
    private Run run(int from,int to){
        if(to-from<=LEAF_SIZE){
            var box=faces.get(from);
            double x0=box.minX,z0=box.minZ,x1=box.maxX,z1=box.maxZ;
            for(int i=from+1;i<to;i++){
                var b=faces.get(i);
                x0=Math.min(x0,b.minX);z0=Math.min(z0,b.minZ);
                x1=Math.max(x1,b.maxX);z1=Math.max(z1,b.maxZ);
            }
            return new Run(x0,z0,x1,z1,from,to,null,null);
        }
        int mid=(from+to)>>>1;
        var left=run(from,mid);var right=run(mid,to);
        return new Run(Math.min(left.minX,right.minX),Math.min(left.minZ,right.minZ),
                Math.max(left.maxX,right.maxX),Math.max(left.maxZ,right.maxZ),from,to,left,right);
    }
    private void collect(Run node,double x0,double z0,double x1,double z1,Collection<RoadEnvelope.Deck> out){
        if(x0>node.maxX+EPS||x1<node.minX-EPS||z0>node.maxZ+EPS||z1<node.minZ-EPS)return;
        if(node.left!=null){
            collect(node.left,x0,z0,x1,z1,out);
            collect(node.right,x0,z0,x1,z1,out);
        }else for(int i=node.from;i<node.to;i++){
            var b=faces.get(i);
            if(b.overlaps(x0,z0,x1,z1))out.add(b.face);
        }
    }
    public DeckClipIndex(List<RoadEnvelope.Deck> masks){
        faces=new ArrayList<>(masks.size());
        if(masks.size()>=RUN_THRESHOLD){
            for(var mask:masks)faces.add(bounds(mask));
            root=run(0,faces.size());
            return;
        }
        root=null;
        int references=0;
        for(var mask:masks){
            int index=faces.size();
            var bounds=bounds(mask);
            faces.add(bounds);
            int x0=cell(bounds.minX-EPS),x1=cell(bounds.maxX+EPS),z0=cell(bounds.minZ-EPS),z1=cell(bounds.maxZ+EPS);
            long count=(1L+x1-x0)*(1L+z1-z0);
            if(masks.size()<24||count>MAX_CELLS_PER_FACE||references+count>MAX_REFERENCES){wide.set(index);continue;}
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                long tile=key(x,z);
                var local=cells.get(tile);
                if(local==null){local=new IntArrayList(4);cells.put(tile,local);}
                local.add(index);
            }
            references+=count;
        }
    }
    private static Bounds bounds(RoadEnvelope.Deck face){
        var a=face.a();var b=face.b();var c=face.c();
        return new Bounds(face,Math.min(a.x(),Math.min(b.x(),c.x())),Math.min(a.z(),Math.min(b.z(),c.z())),
                Math.max(a.x(),Math.max(b.x(),c.x())),Math.max(a.z(),Math.max(b.z(),c.z())));
    }
    /** For strips queried only once or twice, screen in order without first indexing every mask. */
    static void collectDirect(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> masks,Collection<RoadEnvelope.Deck> out){
        var query=bounds(face);
        for(var mask:masks)if(bounds(mask).overlaps(query.minX,query.minZ,query.maxX,query.maxZ))out.add(mask);
    }
    private static int cell(double value){return (int)Math.floor(value/CELL);}
    private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    /** Conservative candidates in their original order; the existing exact clipper owns the result. */
    public void collect(Point3 a,Point3 b,Point3 c,Point3 d,Collection<RoadEnvelope.Deck> out){
        if(faces.isEmpty())return;
        double minX=Math.min(Math.min(a.x(),b.x()),Math.min(c.x(),d.x())),maxX=Math.max(Math.max(a.x(),b.x()),Math.max(c.x(),d.x()));
        double minZ=Math.min(Math.min(a.z(),b.z()),Math.min(c.z(),d.z())),maxZ=Math.max(Math.max(a.z(),b.z()),Math.max(c.z(),d.z()));
        if(root!=null){collect(root,minX,minZ,maxX,maxZ,out);return;}
        var candidates=(BitSet)wide.clone();int x0=cell(minX),x1=cell(maxX),z0=cell(minZ),z1=cell(maxZ);
        if((1L+x1-x0)*(1L+z1-z0)>MAX_CELLS_PER_FACE)candidates.set(0,faces.size());
        else for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var local=cells.get(key(x,z));
            if(local!=null)for(int j=0;j<local.size();j++)candidates.set(local.getInt(j));
        }
        for(int i=candidates.nextSetBit(0);i>=0;i=candidates.nextSetBit(i+1)){
            var bounds=faces.get(i);if(bounds.overlaps(minX,minZ,maxX,maxZ))out.add(bounds.face);
        }
    }
    /** Split only long, heavily masked triangles. Every child stays in the original
     * triangle's plane, including banking; empty distant areas remain one face. */
    public List<RoadEnvelope.Deck> clip(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> before,List<RoadEnvelope.Deck> after){
        var candidates=new ArrayList<RoadEnvelope.Deck>();collect(face.a(),face.b(),face.c(),face.c(),candidates);
        // A long diagonal stripe has a much wider AABB than its painted footprint.
        // Nearby nose masks must not make its entire untouched length split into
        // two-metre slabs. Refine only an otherwise expensive broad-phase result.
        var contacts=candidates.size()>24?refine(face,candidates):List.<Overlap>of();
        var source=candidates.size()>24?partition(face,contacts,before,after):List.of(face);var result=new ArrayList<RoadEnvelope.Deck>();
        for(var part:source){
            var local=source.size()==1?candidates:new ArrayList<RoadEnvelope.Deck>();
            if(source.size()!=1){
                collect(part.a(),part.b(),part.c(),part.c(),local);
                if(local.size()>24)local.removeIf(mask->separated(part,mask));
            }
            var masks=new ArrayList<RoadEnvelope.Deck>(before.size()+local.size()+after.size());
            masks.addAll(before);masks.addAll(local);masks.addAll(after);
            result.addAll(clipOrdered(part,masks));
        }
        return result;
    }
    /** Same ordered subtraction as LaneJunctions.clip; retain unchanged lists and
     * copy a prefix only when a cut really changes it. In particular, addAll on
     * every unchanged singleton must not allocate an Object[] for each mask. */
    private static List<RoadEnvelope.Deck> clipOrdered(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> masks){
        List<RoadEnvelope.Deck> pieces=List.of(face);
        for(var mask:masks){
            ArrayList<RoadEnvelope.Deck> next=null;
            for(int i=0;i<pieces.size();i++){
                var piece=pieces.get(i);var clipped=RoadEnvelope.subtract(piece,mask);
                boolean same=clipped.size()==1&&clipped.get(0)==piece;
                if(next==null){
                    if(same)continue;
                    next=new ArrayList<>(pieces.size()+2);
                    for(int previous=0;previous<i;previous++)next.add(pieces.get(previous));
                }
                if(same)next.add(piece);
                else for(int child=0;child<clipped.size();child++)next.add(clipped.get(child));
            }
            if(next!=null)pieces=next;
            if(pieces.isEmpty())break;
        }
        return pieces;
    }
    /** Reject only masks that cannot cut any later fragment. A crossing plane is
     * retained: an earlier cut can leave a smaller coplanar overlap even when the
     * whole source overlap is not coplanar. This preserves ordered clip semantics. */
    private static List<Overlap> refine(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> candidates){
        var contacts=new ArrayList<Overlap>();int kept=0;
        for(var mask:candidates){
            var contact=overlap(face,mask);
            if(contact!=null&&contact.min<=1e-5+EPS&&contact.max>=-1e-5-EPS){
                candidates.set(kept++,mask);contacts.add(contact);
            }
        }
        if(kept<candidates.size())candidates.subList(kept,candidates.size()).clear();
        return contacts;
    }
    /** Conservative separating axes need no clipped polygons. Near-contact cases
     * still go through the original exact overlap and height checks. */
    private static boolean separated(RoadEnvelope.Deck one,RoadEnvelope.Deck two){
        var a=one.a();var b=one.b();var c=one.c();var p=two.a();var q=two.b();var r=two.c();
        if(Math.max(a.x(),Math.max(b.x(),c.x()))<Math.min(p.x(),Math.min(q.x(),r.x()))-EPS
                ||Math.max(p.x(),Math.max(q.x(),r.x()))<Math.min(a.x(),Math.min(b.x(),c.x()))-EPS
                ||Math.max(a.z(),Math.max(b.z(),c.z()))<Math.min(p.z(),Math.min(q.z(),r.z()))-EPS
                ||Math.max(p.z(),Math.max(q.z(),r.z()))<Math.min(a.z(),Math.min(b.z(),c.z()))-EPS
                ||Math.max(a.y(),Math.max(b.y(),c.y()))<Math.min(p.y(),Math.min(q.y(),r.y()))-1e-5-EPS
                ||Math.max(p.y(),Math.max(q.y(),r.y()))<Math.min(a.y(),Math.min(b.y(),c.y()))-1e-5-EPS)return true;
        double area=one.area(),other=two.area();
        if(Math.abs(area)<1e-12||Math.abs(other)<1e-12)return true;
        double sign=Math.signum(area),otherSign=Math.signum(other);
        return outside(a,b,p,q,r,sign)||outside(b,c,p,q,r,sign)||outside(c,a,p,q,r,sign)
            ||outside(p,q,a,b,c,otherSign)||outside(q,r,a,b,c,otherSign)||outside(r,p,a,b,c,otherSign);
    }
    private static boolean outside(Point3 a,Point3 b,Point3 p,Point3 q,Point3 r,double sign){
        double dx=(b.x()-a.x())*sign,dz=(b.z()-a.z())*sign;
        double max=Math.max(dx*(p.z()-a.z())-dz*(p.x()-a.x()),
            Math.max(dx*(q.z()-a.z())-dz*(q.x()-a.x()),dx*(r.z()-a.z())-dz*(r.x()-a.x())));
        double scale=Math.max(Math.max(Math.abs(a.x()),Math.abs(a.z())),Math.max(Math.abs(b.x()),Math.abs(b.z())));
        double tolerance=EPS+32*Math.ulp(scale)*(Math.abs(dx)+Math.abs(dz));
        return max<-tolerance;
    }
    /** Vertex Y bounds cover every point in either triangle, so common level
     * surfaces and separated bridge levels need no allocated overlap polygon. */
    private static boolean stableHeights(RoadEnvelope.Deck one,RoadEnvelope.Deck two){
        double low=Math.min(one.a().y(),Math.min(one.b().y(),one.c().y()))-Math.max(two.a().y(),Math.max(two.b().y(),two.c().y()));
        double high=Math.max(one.a().y(),Math.max(one.b().y(),one.c().y()))-Math.min(two.a().y(),Math.min(two.b().y(),two.c().y()));
        return low>=-1e-5+EPS&&high<=1e-5-EPS||low>1e-5+EPS||high<-1e-5-EPS;
    }
    private record Overlap(List<Point3> points,double min,double max){
        // If only some of the overlap is within the clipper's height tolerance,
        // subdivision could turn an ignored mask into a cut. Keep exact ordering.
        boolean stable(){return min>=-1e-5&&max<=1e-5||min>1e-5+EPS||max<-1e-5-EPS;}
    }
    private static Overlap overlap(RoadEnvelope.Deck face,RoadEnvelope.Deck mask){
        if(separated(face,mask))return null;
        var shared=RoadEnvelope.overlap(face,mask);if(!RoadEnvelope.hasArea(shared))return null;
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        for(var point:shared){double height=face.yAt(point)-mask.yAt(point);min=Math.min(min,height);max=Math.max(max,height);}
        return new Overlap(shared,min,max);
    }
    private static List<RoadEnvelope.Deck> partition(RoadEnvelope.Deck face,List<Overlap> contacts,
            List<RoadEnvelope.Deck> before,List<RoadEnvelope.Deck> after){
        var points=List.of(face.a(),face.b(),face.c());
        double x0=Math.min(face.a().x(),Math.min(face.b().x(),face.c().x())),x1=Math.max(face.a().x(),Math.max(face.b().x(),face.c().x()));
        double z0=Math.min(face.a().z(),Math.min(face.b().z(),face.c().z())),z1=Math.max(face.a().z(),Math.max(face.b().z(),face.c().z()));
        boolean x=x1-x0>=z1-z0;double from=x?x0:z0,to=x?x1:z1;
        if(to-from<=4)return List.of(face);
        int count=Math.min(256,(int)Math.ceil((to-from)/2));double step=(to-from)/count;
        var touched=new BitSet(count);
        for(var contact:contacts){
            if(!contact.stable())return List.of(face);
            double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            for(var point:contact.points){double value=x?point.x():point.z();low=Math.min(low,value);high=Math.max(high,value);}
            int first=Math.max(0,(int)Math.floor((low-from-EPS)/step));
            int last=Math.min(count-1,(int)Math.floor((high-from+EPS)/step));
            if(first<=last)touched.set(first,last+1);
        }
        for(var group:List.of(before,after))for(var mask:group){
            if(stableHeights(face,mask))continue;
            var contact=overlap(face,mask);if(contact!=null&&!contact.stable())return List.of(face);
        }
        var result=new ArrayList<RoadEnvelope.Deck>();
        // Slabs, rather than recursive longest-edge bisection, keep the number of
        // small faces linear even for a very long and narrow road-edge stripe.
        // Consecutive untouched slabs remain a single polygon, so a dense local
        // nose does not subdivide tens of metres of unmodified stripe beside it.
        for(int i=0;i<count;){
            int end=touched.get(i)?i+1:touched.nextSetBit(i);if(end<0)end=count;
            var polygon=half(half(points,x,from+(to-from)*i/count,true),x,from+(to-from)*end/count,false);
            for(int k=2;k<polygon.size();k++){
                var part=child(face,polygon.get(0),polygon.get(k-1),polygon.get(k));
                if(Math.abs(part.area())>1e-12)result.add(part);
            }
            i=end;
        }
        return result;
    }
    private static List<Point3> half(List<Point3> points,boolean x,double cut,boolean above){
        if(points.isEmpty())return points;var result=new ArrayList<Point3>();var previous=points.get(points.size()-1);
        double before=(x?previous.x():previous.z())-cut;if(!above)before=-before;
        for(var point:points){
            double distance=(x?point.x():point.z())-cut;if(!above)distance=-distance;
            if((distance>=0)!=(before>=0))result.add(previous.mix(point,before/(before-distance)));
            if(distance>=0)result.add(point);previous=point;before=distance;
        }
        return result;
    }
    private static RoadEnvelope.Deck child(RoadEnvelope.Deck source,Point3 a,Point3 b,Point3 c){
        return new RoadEnvelope.Deck(a,b,c,source.clearance(),source.strip(),source.thickness(),source.plantingSeat(),source.pier(),source.contact());
    }
}
