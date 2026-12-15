package com.sora.splineroads.graph;

import com.sora.splineroads.editor.SpatialRoads;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Real shared-node end faces and final BAND meshes, including the renderer's
 * local float coordinates and subpixel coverage. This is a software raster,
 * not a Minecraft or GPU screenshot. */
public final class CollectorEndFaceVerification {
    private static final int WIDTH=2048,HEIGHT=1152,SUB=256,PHASES=32;
    private record Join(RampMouths.Alignment loop,boolean loopStart,RampMouths.Alignment collector,boolean collectorStart){}
    private record Triangle(RoadEnvelope.Deck face,Point3 origin){}
    private record Screen(long ax,long ay,long bx,long by,long cx,long cy){}
    private static int checks,joins,samples,uncovered,rasterPhases,rasterMisses;
    private static double maximumEdgeError;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static String name(RampMouths.Alignment a){return a.pieces().get(0).edge().interchange().name();}
    private static RoadGraph.Node endpoint(RampMouths.Alignment a,boolean start){return start?a.pieces().get(0).start():a.pieces().get(a.pieces().size()-1).end();}
    private static List<Join> joins(List<RoadGraph.Segment> roads){
        var alignments=RampMouths.layout(roads).alignments();var result=new ArrayList<Join>();
        for(var loop:alignments)if(name(loop).endsWith("环绕"))for(boolean start:new boolean[]{true,false}){
            var node=endpoint(loop,start);int found=0;
            for(var collector:alignments)if(InterchangeLayout.weavingSide(collector.profile())!=0)for(boolean other:new boolean[]{true,false}){
                var join=endpoint(collector,other);if(node.position().distance(join.position())>1e-6)continue;
                check(node.id().equals(join.id()),"Coincident loop/collector centers must be the same graph node");
                var a=loop.fromEnd(start,0);var b=collector.fromEnd(other,0);double lw=loop.profile().width(),cw=collector.profile().width();
                check(Math.abs(lw-cw)<1e-9,"Collector and loop end faces need the same physical width");
                var al=a.at(-lw/2);var ar=a.at(lw/2);var bl=b.at(-cw/2);var br=b.at(cw/2);
                double error=Math.min(Math.max(al.distance(bl),ar.distance(br)),Math.max(al.distance(br),ar.distance(bl)));
                maximumEdgeError=Math.max(maximumEdgeError,error);
                // Keep collecting the old negative control's pixel evidence before
                // asserting the final error, instead of failing on the first corner.
                result.add(new Join(loop,start,collector,other));found++;joins++;
            }
            check(found==1,"Every loop endpoint must have exactly one native collector continuation: "+name(loop));
        }
        check(result.size()==8,"Cloverleaf must expose all eight real loop/collector joins");return result;
    }
    private static long key(Point3 p){return ((long)(((int)Math.floor(p.x()))>>6)<<32)^((((int)Math.floor(p.z()))>>6)&0xffffffffL);}
    private static void add(List<Triangle> output,Point3 a,Point3 b,Point3 c,Point3 origin){var f=new RoadEnvelope.Deck(a,b,c,0,0);if(Math.abs(f.area())>1e-12)output.add(new Triangle(f,origin));}
    private static List<Triangle> finalMesh(List<RoadGraph.Segment> roads){
        var output=new ArrayList<Triangle>();var origins=new HashMap<Long,Point3>();for(var road:roads)origins.putIfAbsent(key(road.start().position()),road.start().position());
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            for(var road:roads){var id=road.edge().id();var origin=origins.get(key(road.start().position()));
                var mesh=new JunctionFaces(index.ribbon(id),road.edge().profile(),List.of(),index.laneMasks(id),index.mouthPaint(id));
                for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.BAND){add(output,q.a(),q.b(),q.c(),origin);add(output,q.a(),q.c(),q.d(),origin);}
            }
        }
        return output;
    }
    private static double distanceXZ(Point3 p,Point3 a,Point3 b){var d=b.sub(a);double n=d.x()*d.x()+d.z()*d.z();double t=n==0?0:Math.max(0,Math.min(1,((p.x()-a.x())*d.x()+(p.z()-a.z())*d.z())/n));var q=a.mix(b,t);return Math.hypot(q.x()-p.x(),q.z()-p.z());}
    private static boolean nearby(RoadEnvelope.Deck f,Point3 target){return f.containsXZ(target)||Math.min(distanceXZ(target,f.a(),f.b()),Math.min(distanceXZ(target,f.b(),f.c()),distanceXZ(target,f.c(),f.a())))<1;}
    private static Vector4f project(Point3 p,Point3 origin,Point3 eye,Matrix4f view,Matrix4f projection){
        var mv=new Matrix4f(view).translate((float)(origin.x()-eye.x()),(float)(origin.y()-eye.y()),(float)(origin.z()-eye.z()));
        var v=new Vector4f((float)(p.x()-origin.x()),(float)(p.y()+.008-origin.y()),(float)(p.z()-origin.z()),1);mv.transform(v);projection.transform(v);return v;
    }
    private static List<Vector4f> nearPlane(List<Vector4f> triangle){
        var result=new ArrayList<Vector4f>();var last=triangle.get(triangle.size()-1);float previous=last.z+last.w;
        for(var current:triangle){float d=current.z+current.w;if((d<0)!=(previous<0))result.add(new Vector4f(last).lerp(current,previous/(previous-d)));if(d>=0)result.add(current);last=current;previous=d;}
        return result;
    }
    private static long[] pixel(Vector4f v){float x=(v.x/v.w*.5f+.5f)*WIDTH,y=(.5f-v.y/v.w*.5f)*HEIGHT;return new long[]{Math.round((double)x*SUB),Math.round((double)y*SUB)};}
    private static List<Screen> screen(List<Triangle> mesh,Point3 target,Point3 eye){
        var direction=target.add(new Point3(0,.008,0)).sub(eye);var view=new Matrix4f().lookAt(0,0,0,(float)direction.x(),(float)direction.y(),(float)direction.z(),0,1,0);
        var projection=new Matrix4f().perspective((float)Math.toRadians(70),(float)WIDTH/HEIGHT,.05f,2048f);var result=new ArrayList<Screen>();
        for(var t:mesh){if(!nearby(t.face(),target)||Math.abs(t.face().yAt(target)-target.y())>.2)continue;
            var polygon=nearPlane(List.of(project(t.face().a(),t.origin(),eye,view,projection),project(t.face().b(),t.origin(),eye,view,projection),project(t.face().c(),t.origin(),eye,view,projection)));
            for(int i=2;i<polygon.size();i++){
                var a=pixel(polygon.get(0));var b=pixel(polygon.get(i-1));var c=pixel(polygon.get(i));
                if(Math.min(a[0],Math.min(b[0],c[0]))>(WIDTH/2+2)*SUB||Math.max(a[0],Math.max(b[0],c[0]))<(WIDTH/2-2)*SUB
                        ||Math.min(a[1],Math.min(b[1],c[1]))>(HEIGHT/2+2)*SUB||Math.max(a[1],Math.max(b[1],c[1]))<(HEIGHT/2-2)*SUB)continue;
                result.add(new Screen(a[0],a[1],b[0],b[1],c[0],c[1]));
            }
        }return result;
    }
    private static long cross(long ax,long ay,long bx,long by,long px,long py){return (bx-ax)*(py-ay)-(by-ay)*(px-ax);}
    private static boolean covers(List<Screen> mesh,long px,long py){
        for(var f:mesh){long det=cross(f.ax(),f.ay(),f.bx(),f.by(),f.cx(),f.cy());if(det==0)continue;long sign=det>0?1:-1;
            if(sign*cross(f.ax(),f.ay(),f.bx(),f.by(),px,py)>=0&&sign*cross(f.bx(),f.by(),f.cx(),f.cy(),px,py)>=0&&sign*cross(f.cx(),f.cy(),f.ax(),f.ay(),px,py)>=0)return true;}
        return false;
    }
    private static void meshSamples(List<Triangle> mesh,Join join){
        var at=join.collector().fromEnd(join.collectorStart(),0);var tangent=RampMouths.tangent(at).mul(join.collectorStart()?-1:1);
        int outside=-InterchangeLayout.weavingSide(join.collector().profile());
        for(double lateral:new double[]{-2.1,-1.8,-1.4,-1,1,1.4,1.8,2.1})for(double d:new double[]{-.03,-.015,0,.015,.03}){
            var point=at.at(outside*lateral).add(tangent.mul(d));boolean covered=false;
            for(var f:mesh)if(f.face().containsXZ(point)&&Math.abs(f.face().yAt(point)-point.y())<1e-5){covered=true;break;}
            samples++;if(!covered)uncovered++;
        }
        // Inspection stays safely inside the native lane, so an uncovered pixel
        // is an actual transverse joint gap, not its legitimate outer silhouette.
        for(int side:new int[]{-1,1})for(double height:new double[]{.6,1.5}){
            var target=at.at(side*1.8).add(tangent.mul(.005));
            var eye=target.add(tangent.mul(-2)).add(new Point3(0,height,0));var actual=screen(mesh,target,eye);
            for(int sx=0;sx<PHASES;sx++)for(int sy=0;sy<PHASES;sy++){
                long px=WIDTH/2*SUB+Math.round((sx+.37)/PHASES*SUB),py=HEIGHT/2*SUB+Math.round((sy+.29)/PHASES*SUB);
                rasterPhases++;if(!covers(actual,px,py))rasterMisses++;
            }
        }
    }
    public static int run(){
        checks=joins=samples=uncovered=rasterPhases=rasterMisses=0;maximumEdgeError=0;int layouts=0,meshes=0;
        var style=InterchangeLayout.Style.CLOVERLEAF;
        for(int lanes:new int[]{4,6})for(double angle:new double[]{0,.37})for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true}){
            var roads=InterchangeLayout.place(style,new UUID(0,120602),new Point3(4500,-55,2500),angle,mirror,style.defaultLoops(),left,
                new InterchangeLayout.Options(lanes,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false)).roads();
            check(roads.stream().noneMatch(r->r.edge().interchange().junctionFill()),"End-face correction must not add roadInfill sheets");
            var connections=joins(roads);layouts++;
            if(angle==(mirror?.37:0)&&left==mirror){var mesh=finalMesh(roads);for(var join:connections)meshSamples(mesh,join);meshes++;}
        }
        System.out.printf(Locale.ROOT,"Collector end faces: %d layouts, %d joins, max corner difference %.12g m; %d final meshes, %d/%d uncovered native samples, %d/%d uncovered float subpixel phases%n",layouts,joins,maximumEdgeError,meshes,uncovered,samples,rasterMisses,rasterPhases);
        check(maximumEdgeError<1e-8,"Common centers still have mismatching real end faces: "+maximumEdgeError+" m");
        check(uncovered==0&&samples==1280,"Native final pavement has a positive-area loop/collector crack");
        check(rasterMisses==0&&rasterPhases==131072,"Actual float BAND projection leaves a transverse joint pixel uncovered");
        return checks;
    }
    public static void main(String[] args){System.out.println("Collector end-face checks: "+run());}
    private CollectorEndFaceVerification(){}
}
