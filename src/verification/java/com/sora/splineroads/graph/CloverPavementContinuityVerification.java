package com.sora.splineroads.graph;

import com.sora.splineroads.editor.SpatialRoads;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.*;

/** Independent polygon oracle for the reported hairline at an ordinary-road clover mouth.
 * Compare actual emitted BAND triangles, not paint, masks or selected test points. */
public final class CloverPavementContinuityVerification {
    private static int checks,faces,seams;
    private static void check(boolean valid,String why){checks++;if(!valid)throw new AssertionError(why);}
    private static Area polygon(List<Point3> points){
        var path=new Path2D.Double();var first=points.get(0);path.moveTo(first.x(),first.z());
        for(int i=1;i<points.size();i++){var p=points.get(i);path.lineTo(p.x(),p.z());}
        path.closePath();return new Area(path);
    }
    private static Area polygon(RoadEnvelope.Deck face){return polygon(List.of(face.a(),face.b(),face.c()));}
    private static double area(Area shape){
        var path=shape.getPathIterator(null);double[] xy=new double[6];double x=0,z=0,sx=0,sz=0,sum=0;
        while(!path.isDone()){
            int kind=path.currentSegment(xy);
            if(kind==PathIterator.SEG_MOVETO){x=sx=xy[0];z=sz=xy[1];}
            else if(kind==PathIterator.SEG_LINETO){sum+=(x-sx)*(xy[1]-sz)-(z-sz)*(xy[0]-sx);x=xy[0];z=xy[1];}
            else if(kind!=PathIterator.SEG_CLOSE)throw new AssertionError("Pavement oracle unexpectedly contains a curve");
            path.next();
        }
        return Math.abs(sum)/2;
    }
    private static List<RoadEnvelope.Deck> triangles(JunctionFaces surface){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var q:surface.quads())if(q.layer()==JunctionFaces.Layer.BAND)
            for(var face:List.of(new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0),new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,0)))
                if(Math.abs(face.area())>1e-14)result.add(face);
        return result;
    }
    private static int[] bounds(RoadEnvelope.Deck d){
        return new int[]{(int)Math.floor(Math.min(d.a().x(),Math.min(d.b().x(),d.c().x()))/16),
            (int)Math.floor(Math.max(d.a().x(),Math.max(d.b().x(),d.c().x()))/16),
            (int)Math.floor(Math.min(d.a().z(),Math.min(d.b().z(),d.c().z()))/16),
            (int)Math.floor(Math.max(d.a().z(),Math.max(d.b().z(),d.c().z()))/16)};
    }
    private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    private static void add(Map<Long,List<RoadEnvelope.Deck>> grid,RoadEnvelope.Deck d){
        var b=bounds(d);for(int x=b[0];x<=b[1];x++)for(int z=b[2];z<=b[3];z++)
            grid.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(d);
    }
    private static Set<RoadEnvelope.Deck> near(Map<Long,List<RoadEnvelope.Deck>> grid,RoadEnvelope.Deck d){
        var result=new LinkedHashSet<RoadEnvelope.Deck>();var b=bounds(d);
        for(int x=b[0];x<=b[1];x++)for(int z=b[2];z<=b[3];z++)result.addAll(grid.getOrDefault(key(x,z),List.of()));
        return result;
    }
    /** Preserve the existing exact pavement height tolerance; a lower bridge must
     * not make an empty upper road appear covered in the projected-area check. */
    private static List<Point3> heightClip(List<Point3> points,RoadEnvelope.Deck plane,double limit,boolean below){
        var out=new ArrayList<Point3>();if(points.isEmpty())return out;
        var a=points.get(points.size()-1);double av=(a.y()-plane.yAt(a)-limit)*(below?1:-1);
        for(var b:points){
            double bv=(b.y()-plane.yAt(b)-limit)*(below?1:-1);
            if((av<0)!=(bv<0))out.add(a.mix(b,av/(av-bv)));
            if(bv<=0)out.add(b);a=b;av=bv;
        }
        return out;
    }
    private static void verify(String label,List<RoadGraph.Segment> roads){
        var index=new SpatialRoads();roads.forEach(index::install);
        try{
            var raw=new ArrayList<RoadEnvelope.Deck>();var displayed=new HashMap<Long,List<RoadEnvelope.Deck>>();
            for(var road:roads){
                var path=index.ribbon(road.edge().id());var profile=road.edge().profile();
                raw.addAll(triangles(new JunctionFaces(path,profile,List.of(),Map.of(),List.of())));
                for(var d:triangles(new JunctionFaces(path,profile,List.of(),index.laneMasks(road.edge().id()),List.of())))add(displayed,d);
            }
            for(var face:raw){
                var uncovered=polygon(face);
                for(var cover:near(displayed,face)){
                    var points=heightClip(List.of(cover.a(),cover.b(),cover.c()),face,1e-5,true);
                    points=heightClip(points,face,-1e-5,false);
                    if(points.size()>=3)uncovered.subtract(polygon(points));
                }
                double missing=area(uncovered);
                check(missing<=1e-8,"native clover pavement disappears after overlap ownership: "+label+" area="+missing+" bounds="+uncovered.getBounds2D());
                faces++;
            }
            var starts=new HashMap<UUID,RoadGraph.Segment>();for(var road:roads)starts.put(road.start().id(),road);
            for(var road:roads){
                var next=starts.get(road.end().id());
                if(next==null||!road.edge().alignment().equals(next.edge().alignment()))continue;
                var a=index.ribbon(road.edge().id());var b=index.ribbon(next.edge().id());
                for(int side:new int[]{-1,1}){
                    var one=a.station(a.length()).at(side*road.edge().profile().width()/2);
                    var two=b.station(0).at(side*next.edge().profile().width()/2);
                    check(one.distance(two)<=1e-7,"clover work-cut pavement edges detach: "+label+" "+road.edge().interchange().name()+" gap="+one.distance(two));
                }
                seams++;
            }
        }finally{index.close();}
    }
    public static int run(){
        checks=faces=seams=0;var owner=new UUID(0,145907);var style=InterchangeLayout.Style.CLOVERLEAF;
        for(int lanes:new int[]{4,6,8}){
            var options=new InterchangeLayout.Options(lanes,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false);
            verify("ordinary "+lanes,InterchangeLayout.place(style,owner,new Point3(4500,-55,2500),0,false,style.defaultLoops(),false,options).roads());
        }
        var mixed=InterchangeLayout.MainRoadOptions.defaults(style);int i=0;
        for(var road:InterchangeLayout.mainRoads(style))mixed=mixed.with(road.id(),i++==0
            ?new InterchangeLayout.Options(8,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false)
            :new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false));
        verify("mixed rotated",InterchangeLayout.place(style,owner,new Point3(-4500,-55,2500),.37,true,style.defaultLoops(),true,mixed).roads());
        check(faces>20000&&seams>250,"clover continuity matrix did not inspect its full pavement and work seams");
        System.out.println("Clover native pavement continuity: "+faces+" triangles, "+seams+" work seams, "+checks+" checks");
        return checks;
    }
    public static void main(String[] args){run();}
    private CloverPavementContinuityVerification(){}
}
