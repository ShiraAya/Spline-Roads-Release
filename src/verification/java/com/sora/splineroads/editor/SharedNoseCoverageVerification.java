package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.Method;
import java.util.*;

/** Dense visual coverage of every actual shared single-lane fork and merge. */
public final class SharedNoseCoverageVerification {
    private static int checks,mouths,samples;
    private static final Method SHARED;
    static {
        try {
            SHARED=RampGore.Layout.class.getDeclaredMethod("sharedConnectorLane",RampMouths.Mouth.class);
            SHARED.setAccessible(true);
        } catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private static boolean shared(RampMouths.Mouth mouth){
        try{return (boolean)SHARED.invoke(null,mouth);}
        catch(ReflectiveOperationException e){throw new AssertionError("cannot inspect the actual shared-lane paint domain",e);}
    }
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private record Paint(RoadEnvelope.Deck face,double minX,double minZ,double maxX,double maxZ){
        Paint(RoadEnvelope.Deck f){this(f,Math.min(f.a().x(),Math.min(f.b().x(),f.c().x())),
            Math.min(f.a().z(),Math.min(f.b().z(),f.c().z())),Math.max(f.a().x(),Math.max(f.b().x(),f.c().x())),
            Math.max(f.a().z(),Math.max(f.b().z(),f.c().z())));}
        boolean contains(Point3 p){
            // This generous broad phase does not change the existing exact thresholds.
            if(p.x()<minX-.001||p.x()>maxX+.001||p.z()<minZ-.001||p.z()>maxZ+.001)return false;
            var a=face.a();var b=face.b();var c=face.c();
            double det=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
            if(Math.abs(det)<1e-10)return false;
            double v=((p.x()-a.x())*(c.z()-a.z())-(p.z()-a.z())*(c.x()-a.x()))/det;
            double w=((b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x()))/det;
            return v>=-1e-7&&w>=-1e-7&&v+w<=1.0000001&&Math.abs(a.y()+v*(b.y()-a.y())+w*(c.y()-a.y())-p.y())<.2;
        }
    }
    private static void face(List<Paint> out,Point3 a,Point3 b,Point3 c){out.add(new Paint(new RoadEnvelope.Deck(a,b,c,0,-1)));}
    private static List<Paint> paint(SpatialRoads index,RoadGraph.Segment road){
        var id=road.edge().id();var path=index.ribbon(id);var out=new ArrayList<Paint>();
        var mesh=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),
            index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
        for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.PAINT){face(out,q.a(),q.b(),q.c());face(out,q.a(),q.c(),q.d());}
        for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
            var p=part.top();face(out,p.get(0),p.get(1),p.get(2));face(out,p.get(0),p.get(2),p.get(3));
        }
        return out;
    }
    private static boolean contains(List<Paint> paint,Point3 point){for(var triangle:paint)if(triangle.contains(point))return true;return false;}
    private static Point3 edge(RampMouths.Alignment alignment,RoadRibbon.Station row,int side){
        var line=RoadPaint.lines(alignment.profile()).stream().filter(l->l.key().startsWith("outer:")&&l.x()*side>0).findFirst().orElseThrow();
        return row.at(line.x());
    }
    private static void scene(InterchangeLayout.Style style,boolean mirror,boolean left){
        var options=new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false);
        var roads=InterchangeLayout.place(style,new UUID(0,193),new Point3(143,20,-97),.37,mirror,style.defaultLoops(),left,options).roads();
        var geometry=RampMouths.layout(roads);var index=new SpatialRoads();roads.forEach(index::install);index.epoch();
        try {
            var cache=new HashMap<UUID,List<Paint>>();int starts=0,ends=0;
            for(var mouth:geometry.mouths())if(shared(mouth)){
                mouths++;if(mouth.start())starts++;else ends++;
                var pieces=new ArrayList<>(mouth.host().pieces());pieces.addAll(mouth.ramp().pieces());
                var paint=new ArrayList<Paint>();for(var road:pieces)paint.addAll(cache.computeIfAbsent(road.edge().id(),id->paint(index,road)));
                String label=style+", mirror="+mirror+", left="+left+", start="+mouth.start()+", host="+
                    mouth.host().pieces().get(0).edge().interchange().name()+", branch="+mouth.ramp().pieces().get(0).edge().interchange().name();
                double first=Math.max(1,mouth.nose()-6),maskStart=Math.max(0,mouth.nose()-8);int between=0,local=0;
                for(int sample=0;;sample++){
                    double d=first+sample*.125;if(d>=mouth.nose()-.5)break;
                    var h=mouth.hostAt(d);var r=mouth.rampAt(d);var delta=h.center().sub(r.center());
                    int inner=delta.x()*r.rightX()+delta.z()*r.rightZ()>0?1:-1;
                    check(!contains(paint,edge(mouth.host(),h,mouth.side())),"host white tip remains: "+label+", d="+d);
                    check(!contains(paint,edge(mouth.ramp(),r,inner)),"branch white tip remains: "+label+", d="+d);
                    double fraction=d-maskStart-Math.floor(d-maskStart);if(fraction>.001&&fraction<.999)between++;
                    local++;samples++;
                }
                check(local>=16&&between>=8,"nose samples did not cover the intervals between one-metre masks: "+label);
            }
            check(starts>0&&ends>0,"no actual shared fork and merge inspected: "+style+", mirror="+mirror+", left="+left);
        } finally {index.close();}
    }
    public static int run(){
        checks=0;mouths=0;samples=0;
        for(var style:List.of(InterchangeLayout.Style.TURBINE,InterchangeLayout.Style.DIRECTIONAL_FIVE))
            for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})scene(style,mirror,left);
        return checks;
    }
    public static void main(String[] args){System.out.println("dense shared nose checks="+run()+", mouths="+mouths+", samples="+samples);}
    private SharedNoseCoverageVerification(){}
}
