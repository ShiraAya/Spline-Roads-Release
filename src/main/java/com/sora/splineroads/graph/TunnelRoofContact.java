package com.sora.splineroads.graph;

import java.util.*;

/** The exposed soil edge left between a fractional tunnel crown and an intact voxel above it.
 * Only the boundary of that contact is drawn: there are no roof sheets or per-height slices. */
public final class TunnelRoofContact {
    public record Shell(List<RoadFixtures.Part> parts,double width){}
    public record Cover(double bottom,String material){}
    @FunctionalInterface public interface Terrain { Cover above(int x,int z,double low,double high); }
    private record Edge(Point3 a,Point3 b){}
    private static final double EPS=1e-7,PROBE=1e-5;
    private static final class Column {
        final List<RoadEnvelope.Deck> tops=new ArrayList<>();
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        boolean sampled;Cover cover;
        void add(RoadEnvelope.Deck top,double[] h){tops.add(top);low=Math.min(low,h[0]);high=Math.max(high,h[1]);}
    }
    private static final class Roof {
        final Map<Footprint.Cell,Column> columns=new HashMap<>();
        final List<Edge> perimeter=new ArrayList<>();
        Roof(Shell shell){this(shell,null);}
        Roof(Shell shell,ColumnFilter filter){
            double outer=shell.width()/2+RoadCut.LINING;
            for(var part:shell.parts()){
                var run=part.lining();
                // Retaining walls are 0.05 m wider; lights have the concrete roof above them.
                if(run==null||!part.solid()||part.surface()!=RoadFixtures.Surface.CONCRETE
                        ||!run.roofPanel(outer))continue;
                if(filter!=null&&!filter.intersects(part))continue;
                var top=part.top();
                add(new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,-1,0),filter);
                add(new RoadEnvelope.Deck(top.get(0),top.get(2),top.get(3),0,-1,0),filter);
                if(filter!=null)continue;
                if(run.startCap())perimeter.add(new Edge(top.get(0),top.get(1)));
                if(run.endCap())perimeter.add(new Edge(top.get(2),top.get(3)));
                if(run.inset()||Math.abs(run.left()+outer)<EPS)perimeter.add(new Edge(top.get(3),top.get(0)));
                if(run.inset()||Math.abs(run.right()-outer)<EPS)perimeter.add(new Edge(top.get(1),top.get(2)));
            }
        }
        private void add(RoadEnvelope.Deck top,ColumnFilter filter){
            var cells=new HashSet<Footprint.Cell>();
            if(filter==null)Footprint.visit(new Footprint.Triangle(top.a(),top.b(),top.c()),cells,16384);
            else filter.candidates(top,cells);
            for(var cell:cells){
                var h=top.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);
                if(h!=null)columns.computeIfAbsent(cell,k->new Column()).add(top,h);
            }
        }
    }
    /** Neighbouring roads can be kilometres long. Inspect only the columns this roof can touch. */
    private static final class ColumnFilter {
        final Map<Long,List<Footprint.Cell>> chunks=new HashMap<>();
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        ColumnFilter(Set<Footprint.Cell> own){
            var cells=new HashSet<Footprint.Cell>();
            for(var c:own)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)cells.add(new Footprint.Cell(c.x()+dx,c.z()+dz));
            for(var c:cells){
                minX=Math.min(minX,c.x());minZ=Math.min(minZ,c.z());maxX=Math.max(maxX,c.x()+1);maxZ=Math.max(maxZ,c.z()+1);
                chunks.computeIfAbsent(chunk(c.x()>>4,c.z()>>4),k->new ArrayList<>()).add(c);
            }
        }
        boolean intersects(RoadFixtures.Part p){
            double aX=p.width()*.5*Math.abs(p.startRight()==null?1:p.startRight().x()),aZ=p.width()*.5*Math.abs(p.startRight()==null?1:p.startRight().z());
            double bX=p.width()*.5*Math.abs(p.endRight()==null?1:p.endRight().x()),bZ=p.width()*.5*Math.abs(p.endRight()==null?1:p.endRight().z());
            return Math.min(p.a().x()-aX,p.b().x()-bX)<maxX&&Math.max(p.a().x()+aX,p.b().x()+bX)>minX
                    &&Math.min(p.a().z()-aZ,p.b().z()-bZ)<maxZ&&Math.max(p.a().z()+aZ,p.b().z()+bZ)>minZ;
        }
        void candidates(RoadEnvelope.Deck top,Set<Footprint.Cell> result){
            int x0=Math.max(minX,(int)Math.floor(Math.min(top.a().x(),Math.min(top.b().x(),top.c().x()))));
            int z0=Math.max(minZ,(int)Math.floor(Math.min(top.a().z(),Math.min(top.b().z(),top.c().z()))));
            int x1=Math.min(maxX,(int)Math.ceil(Math.max(top.a().x(),Math.max(top.b().x(),top.c().x()))));
            int z1=Math.min(maxZ,(int)Math.ceil(Math.max(top.a().z(),Math.max(top.b().z(),top.c().z()))));
            for(int x=x0>>4;x<=(x1-1)>>4;x++)for(int z=z0>>4;z<=(z1-1)>>4;z++)
                for(var c:chunks.getOrDefault(chunk(x,z),List.of()))if(c.x()>=x0&&c.x()<x1&&c.z()>=z0&&c.z()<z1)result.add(c);
        }
        private static long chunk(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    }
    public static List<BoundaryMesh.Face> generate(Shell shell,Terrain terrain,List<Shell> neighbors){
        var roof=new Roof(shell);if(roof.columns.isEmpty())return List.of();
        var filter=neighbors.isEmpty()?null:new ColumnFilter(roof.columns.keySet());
        var peers=new ArrayList<Roof>();for(var other:neighbors)peers.add(new Roof(other,filter));
        var all=new ArrayList<>(peers);all.add(roof);
        var result=new ArrayList<BoundaryMesh.Face>();
        for(var edge:roof.perimeter)outline(result,roof,all,terrain,edge);
        // An earth overhang can start partway along a roof, not just at its structural portal.
        // Its voxel perimeter is exposed too; covered neighbours share the same solid volume.
        for(var entry:roof.columns.entrySet()){
            var cell=entry.getKey();var current=entry.getValue();
            var cover=cover(cell,current,all,terrain);if(cover==null)continue;
            int x=cell.x(),z=cell.z();
            interior(result,roof,all,terrain,cell,current,cover,new Footprint.Cell(x-1,z),new Edge(new Point3(x,0,z),new Point3(x,0,z+1)));
            interior(result,roof,all,terrain,cell,current,cover,new Footprint.Cell(x+1,z),new Edge(new Point3(x+1,0,z+1),new Point3(x+1,0,z)));
            interior(result,roof,all,terrain,cell,current,cover,new Footprint.Cell(x,z-1),new Edge(new Point3(x+1,0,z),new Point3(x,0,z)));
            interior(result,roof,all,terrain,cell,current,cover,new Footprint.Cell(x,z+1),new Edge(new Point3(x,0,z+1),new Point3(x+1,0,z+1)));
        }
        return List.copyOf(result);
    }
    private static Cover cover(Footprint.Cell cell,Column column,List<Roof> all,Terrain terrain){
        if(column.sampled)return column.cover;
        column.sampled=true;double high=column.high;
        // A contiguous peer panel can be 0.05 m thicker at a portal. Both displace the same
        // voxel; use its actual cleared ceiling while keeping separate stacked tunnels apart.
        for(var roof:all){var other=roof.columns.get(cell);
            if(other!=null&&other.low<=column.high+.25&&other.high>=column.low-.25)high=Math.max(high,other.high);
        }
        var found=terrain.above(cell.x(),cell.z(),column.low,high);
        if(found!=null&&found.bottom()>=high-EPS&&found.bottom()<=Math.ceil(high-EPS)+EPS)column.cover=found;
        return column.cover;
    }
    private static void outline(List<BoundaryMesh.Face> out,Roof roof,List<Roof> all,Terrain terrain,Edge edge){
        var cuts=new TreeSet<Double>();cuts.add(0d);cuts.add(1d);
        gridCuts(cuts,edge.a().x(),edge.b().x());gridCuts(cuts,edge.a().z(),edge.b().z());
        double last=0;
        for(double next:new ArrayList<>(cuts)){
            if(next-last<=EPS)continue;
            var outside=cell(probe(edge,edge.a().mix(edge.b(),(last+next)*.5),false));
            for(var candidate:all){var column=candidate.columns.get(outside);
                if(column!=null)for(var top:column.tops)triangleCuts(cuts,edge,top);
            }
            last=next;
        }
        double old=0;
        for(double next:cuts){
            if(next-old<=EPS)continue;
            var a=edge.a().mix(edge.b(),old);var b=edge.a().mix(edge.b(),next);var mid=a.mix(b,.5);
            var inside=probe(edge,mid,true);var outside=probe(edge,mid,false);var cell=cell(inside);
            var column=roof.columns.get(cell);
            if(column!=null){
                var cover=cover(cell,column,all,terrain);
                if(cover!=null&&!continues(all,terrain,outside,mid.y()))emit(out,a,b,cover,cell);
            }
            old=next;
        }
    }
    private static boolean continues(List<Roof> roofs,Terrain terrain,Point3 at,double near){
        var cell=cell(at);
        for(var roof:roofs){
            var column=roof.columns.get(cell);if(column==null)continue;
            var top=topAt(column,at);if(top==null||Math.abs(top.yAt(at)-near)>.25)continue;
            if(cover(cell,column,roofs,terrain)!=null)return true;
        }
        return false;
    }
    private static void interior(List<BoundaryMesh.Face> out,Roof roof,List<Roof> all,Terrain terrain,
                                 Footprint.Cell cell,Column current,Cover cover,Footprint.Cell next,Edge edge){
        var other=roof.columns.get(next);
        if(other==null||cover(next,other,all,terrain)!=null)return;
        var cuts=new TreeSet<Double>();cuts.add(0d);cuts.add(1d);
        for(var top:current.tops)triangleCuts(cuts,edge,top);
        for(var top:other.tops)triangleCuts(cuts,edge,top);
        for(var peer:all){var column=peer.columns.get(next);
            if(column!=null)for(var top:column.tops)triangleCuts(cuts,edge,top);
        }
        double old=0;
        for(double fraction:cuts){
            if(fraction-old<=EPS)continue;
            var a=edge.a().mix(edge.b(),old);var b=edge.a().mix(edge.b(),fraction);var mid=a.mix(b,.5);
            var own=topAt(current,probe(edge,mid,true));var outside=probe(edge,mid,false);
            var beyond=topAt(other,outside);
            if(own!=null&&beyond!=null&&!continues(all,terrain,outside,own.yAt(mid))){
                a=new Point3(a.x(),Math.max(own.yAt(a),beyond.yAt(a)),a.z());
                b=new Point3(b.x(),Math.max(own.yAt(b),beyond.yAt(b)),b.z());
                emit(out,a,b,cover,cell);
            }
            old=fraction;
        }
    }
    private static RoadEnvelope.Deck topAt(Column column,Point3 p){
        RoadEnvelope.Deck best=null;double height=Double.NEGATIVE_INFINITY;
        for(var top:column.tops)if(top.containsXZ(p)&&top.yAt(p)>height){best=top;height=top.yAt(p);}
        return best;
    }
    private static Point3 probe(Edge e,Point3 p,boolean inside){
        double dx=e.b().x()-e.a().x(),dz=e.b().z()-e.a().z(),length=Math.hypot(dx,dz);
        double scale=(inside?PROBE:-PROBE)/Math.max(EPS,length);
        return new Point3(p.x()+dz*scale,p.y(),p.z()-dx*scale);
    }
    private static Footprint.Cell cell(Point3 p){return new Footprint.Cell((int)Math.floor(p.x()),(int)Math.floor(p.z()));}
    private static void gridCuts(Set<Double> cuts,double a,double b){
        if(Math.abs(b-a)<EPS)return;
        for(int k=(int)Math.floor(Math.min(a,b))+1;k<Math.max(a,b)-EPS;k++)cuts.add((k-a)/(b-a));
    }
    private static void triangleCuts(Set<Double> cuts,Edge edge,RoadEnvelope.Deck top){
        double sign=Math.signum(top.area()),low=0,high=1;
        var vertices=List.of(top.a(),top.b(),top.c());
        for(int i=0;i<3;i++){
            var a=vertices.get(i);var b=vertices.get((i+1)%3);
            double from=sign*cross(a,b,edge.a()),to=sign*cross(a,b,edge.b()),delta=to-from;
            if(Math.abs(delta)<EPS){if(from < -EPS)return;continue;}
            double t=-from/delta;
            if(delta>0)low=Math.max(low,t);else high=Math.min(high,t);
        }
        if(high-low>EPS){cuts.add(Math.max(0,low));cuts.add(Math.min(1,high));}
    }
    private static double cross(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
    private static void emit(List<BoundaryMesh.Face> out,Point3 a,Point3 b,Cover cover,Footprint.Cell cell){
        double top=cover.bottom();
        if(top<=Math.min(a.y(),b.y())+EPS)return;
        if(a.y()>top)a=a.mix(b,(a.y()-top)/(a.y()-b.y()));
        if(b.y()>top)b=b.mix(a,(b.y()-top)/(b.y()-a.y()));
        var highA=new Point3(a.x(),top,a.z());var highB=new Point3(b.x(),top,b.z());
        String material=cover.material();
        if(material.equals("minecraft:grass_block")||material.equals("minecraft:mycelium")||material.equals("minecraft:podzol"))material="minecraft:dirt";
        if(top>b.y()+EPS)out.add(new BoundaryMesh.Face(a,b,highB,cell.x(),cell.z(),material,0,true));
        if(top>a.y()+EPS)out.add(new BoundaryMesh.Face(a,highB,highA,cell.x(),cell.z(),material,0,true));
    }
    /** The sky-facing side of one clipped soil riser. The upper corners lie exactly
     * inside the intact opaque voxel and cannot supply the light for this face. */
    public static Point3 exposedSample(BoundaryMesh.Face face){
        var a=face.a();var b=face.b();var c=face.c();
        double nx=(b.y()-a.y())*(c.z()-a.z())-(b.z()-a.z())*(c.y()-a.y());
        double nz=(b.x()-a.x())*(c.y()-a.y())-(b.y()-a.y())*(c.x()-a.x());
        double d=PROBE/Math.max(1e-15,Math.hypot(nx,nz));
        return new Point3((a.x()+b.x()+c.x())/3+nx*d,(a.y()+b.y()+c.y())/3,(a.z()+b.z()+c.z())/3+nz*d);
    }
    private TunnelRoofContact(){}
}
