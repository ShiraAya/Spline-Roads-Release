package com.sora.splineroads.graph;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.SpatialRoads;
import java.io.IOException;
import java.util.*;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Frozen fix9 input, actual float mesh positions, and a software subpixel raster.
 * This is not a GPU capture. The old independent-half clipping is a negative
 * control, so changing the template cannot silently move the failing seam away. */
public final class PavementSeamRasterVerification {
    private static final int WIDTH=2048,HEIGHT=1152,SUB=256;
    private static final Point3 TARGET=new Point3(4483.295629358568,-55,2578.4226260220576);
    private record Triangle(Point3 a,Point3 b,Point3 c,Point3 origin){}
    private record Screen(double ax,double ay,double bx,double by,double cx,double cy){}
    private static int checks;
    private static void check(boolean valid,String why){checks++;if(!valid)throw new AssertionError(why);}

    private static List<RoadGraph.Segment> frozenRoads(){
        try(var stream=PavementSeamRasterVerification.class.getResourceAsStream("/fix9-clover-ordinary-seam.nbt")){
            if(stream==null)throw new AssertionError("Frozen fix9 pavement seam input is missing");
            var tag=NbtIo.readCompressed(stream);var roads=new ArrayList<RoadGraph.Segment>();
            var list=tag.getList("Roads",Tag.TAG_COMPOUND);
            for(int i=0;i<list.size();i++)roads.add(GraphStorage.readSegment(list.getCompound(i)));
            check(tag.getString("Source").startsWith("immutable fix9 classes"),"The negative-control fixture must retain its provenance");
            check(roads.size()==86,"Frozen fix9 fixture must contain all 86 road pieces, not just selected masks");
            return roads;
        }catch(IOException e){throw new AssertionError("Cannot read frozen fix9 pavement seam input",e);}
    }
    private static long key(Point3 p){return ((long)(((int)Math.floor(p.x()))>>6)<<32)^((((int)Math.floor(p.z()))>>6)&0xffffffffL);}
    private static void add(List<Triangle> result,RoadEnvelope.Deck d,Point3 origin){
        var u=d.b().sub(d.a());var v=d.c().sub(d.a());
        double area=Math.pow(u.y()*v.z()-u.z()*v.y(),2)+Math.pow(u.z()*v.x()-u.x()*v.z(),2)+Math.pow(u.x()*v.y()-u.y()*v.x(),2);
        if(area>1e-20)result.add(new Triangle(d.a(),d.b(),d.c(),origin));
    }
    private static void add(List<Triangle> result,JunctionFaces surface,Point3 origin,JunctionFaces.Layer layer){
        for(var q:surface.quads())if(q.layer()==layer){
            add(result,new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0),origin);
            add(result,new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,0),origin);
        }
    }
    /** This is the old, independently clipped source-triangle path. It uses the
     * same real masks and exact clipping routine, without the new seam stitch. */
    private static void oldTriangles(List<Triangle> raw,List<Triangle> clipped,RoadRibbon path,CrossSection profile,
                                     Map<Integer,List<RoadEnvelope.Deck>> masks,Point3 origin){
        double left=-profile.width()/2;
        for(var band:profile.bands()){
            double right=left+band.width();
            for(var face:RoadEnvelope.strip(path,left,right,band.height(),0)){
                add(raw,face,origin);
                for(var piece:LaneJunctions.clip(face,masks.getOrDefault(face.strip(),List.of())))add(clipped,piece,origin);
            }
            left=right;
        }
    }
    private static double[] project(Point3 p,Point3 origin,Matrix4f view,Matrix4f projection,Point3 eye){
        // Match LocalBuilder upload, region translation, and the raised BAND face.
        var modelView=new Matrix4f(view).translate((float)(origin.x()-eye.x()),(float)(origin.y()-eye.y()),(float)(origin.z()-eye.z()));
        var v=new Vector4f((float)(p.x()-origin.x()),(float)(p.y()+.008-origin.y()),(float)(p.z()-origin.z()),1);
        modelView.transform(v);projection.transform(v);if(v.w<=.05)return null;
        float x=(v.x/v.w*.5f+.5f)*WIDTH,y=(.5f-v.y/v.w*.5f)*HEIGHT;
        return new double[]{x,y};
    }
    private static List<Screen> near(List<Triangle> source,Point3 eye){
        var direction=TARGET.sub(eye);
        var view=new Matrix4f().lookAt(0,0,0,(float)direction.x(),(float)direction.y(),(float)direction.z(),0,1,0);
        var projection=new Matrix4f().perspective((float)Math.toRadians(70),(float)WIDTH/HEIGHT,.05f,2048f);
        var result=new ArrayList<Screen>();
        for(var t:source){
            var a=project(t.a(),t.origin(),view,projection,eye);var b=project(t.b(),t.origin(),view,projection,eye);var c=project(t.c(),t.origin(),view,projection,eye);
            if(a==null||b==null||c==null)continue;
            double minX=Math.min(a[0],Math.min(b[0],c[0])),maxX=Math.max(a[0],Math.max(b[0],c[0]));
            double minY=Math.min(a[1],Math.min(b[1],c[1])),maxY=Math.max(a[1],Math.max(b[1],c[1]));
            if(minX>WIDTH/2+2||maxX<WIDTH/2-2||minY>HEIGHT/2+2||maxY<HEIGHT/2-2)continue;
            result.add(new Screen(a[0],a[1],b[0],b[1],c[0],c[1]));
        }
        return result;
    }
    private static long cross(long ax,long ay,long bx,long by,long px,long py){return (bx-ax)*(py-ay)-(by-ay)*(px-ax);}
    private static boolean covers(Screen s,double shiftX,double shiftY){
        long ax=Math.round((s.ax()+shiftX)*SUB),ay=Math.round((s.ay()+shiftY)*SUB);
        long bx=Math.round((s.bx()+shiftX)*SUB),by=Math.round((s.by()+shiftY)*SUB);
        long cx=Math.round((s.cx()+shiftX)*SUB),cy=Math.round((s.cy()+shiftY)*SUB);
        long px=WIDTH/2*SUB+SUB/2,py=HEIGHT/2*SUB+SUB/2;
        long determinant=cross(ax,ay,bx,by,cx,cy);if(determinant==0)return false;
        int sign=determinant>0?1:-1;
        // Inclusive edges avoid attributing the failure to a top-left tie rule.
        return sign*cross(ax,ay,bx,by,px,py)>=0&&sign*cross(bx,by,cx,cy,px,py)>=0&&sign*cross(cx,cy,ax,ay,px,py)>=0;
    }
    private static boolean covers(List<Screen> faces,double x,double y){for(var f:faces)if(covers(f,x,y))return true;return false;}
    private static void frozenRaster(){
        var roads=frozenRoads();var index=new SpatialRoads();roads.forEach(index::install);
        try{
            var origins=new HashMap<Long,Point3>();for(var road:roads)origins.putIfAbsent(key(road.start().position()),road.start().position());
            var raw=new ArrayList<Triangle>();var before=new ArrayList<Triangle>();var after=new ArrayList<Triangle>();var walls=new ArrayList<Triangle>();
            for(var road:roads){
                var path=index.ribbon(road.edge().id());var origin=origins.get(key(road.start().position()));var masks=index.laneMasks(road.edge().id());
                oldTriangles(raw,before,path,road.edge().profile(),masks,origin);
                var surface=new JunctionFaces(path,road.edge().profile(),List.of(),masks,index.mouthPaint(road.edge().id()));
                add(after,surface,origin,JunctionFaces.Layer.BAND);add(walls,surface,origin,JunctionFaces.Layer.WALL);
            }
            int phases=0,oldFailedViews=0,oldMisses=0,oldWallOnly=0;
            for(double altitude:new double[]{3,6,10})for(double side:new double[]{-5,0,5}){
                var eye=TARGET.add(new Point3(side,altitude,6));var expected=near(raw,eye);var old=near(before,eye);var displayed=near(after,eye);var dark=near(walls,eye);
                if(altitude==6&&side==0){
                    check(expected.size()==2&&old.size()==3,"The frozen target must still be the original two-half quad with three independently clipped fragments");
                    check(displayed.size()==4,"Stitch only the long T edge: this target needs exactly one additional triangle");
                }
                int missing=0,legacyMissing=0;
                for(int sx=0;sx<SUB;sx++)for(int sy=0;sy<SUB;sy++){
                    double x=(sx+.37)/SUB,y=(sy+.29)/SUB;
                    if(covers(expected,x,y)){
                        if(!covers(old,x,y)){legacyMissing++;if(covers(dark,x,y))oldWallOnly++;}
                        if(!covers(displayed,x,y))missing++;
                    }
                    phases++;
                }
                if(legacyMissing>0)oldFailedViews++;oldMisses+=legacyMissing;
                check(missing==0,"A frozen pavement T seam still exposes its dark underside: altitude="+altitude+" side="+side+" missed phases="+missing);
            }
            check(phases==589824&&oldFailedViews==5&&oldMisses==255,"The old path must reproduce the real float seam instead of passing vacuously");
            check(oldWallOnly==oldMisses,"Every old pavement gap in this fixture reveals the dark underside");
            System.out.println("Pavement seam frozen raster: "+phases+" phases; legacy "+oldFailedViews+"/9 failed views, "+oldMisses+" underside pixels; stitched 0/9; BAND triangles "+before.size()+" -> "+after.size());
        }finally{index.close();}
    }

    private static RoadEnvelope.Deck face(Point3 a,Point3 b,Point3 c,int strip){
        return new RoadEnvelope.Deck(a,b,c,6,strip,.35,true,false,RoadEnvelope.Contact.SIDEWALK);
    }
    private static void conserved(List<RoadEnvelope.Deck> input,List<RoadEnvelope.Deck> output){
        var vertices=new HashSet<Point3>();var originals=new HashMap<Integer,RoadEnvelope.Deck>();var areas=new HashMap<Integer,Double>();
        for(var f:input){vertices.add(f.a());vertices.add(f.b());vertices.add(f.c());originals.put(f.strip(),f);areas.merge(f.strip(),Math.abs(f.area()),Double::sum);}
        for(var f:output){
            var original=originals.get(f.strip());
            check(vertices.containsAll(List.of(f.a(),f.b(),f.c())),"Stitching may only reuse existing vertices");
            check(f.clearance()==original.clearance()&&f.thickness()==original.thickness()&&f.plantingSeat()==original.plantingSeat()
                &&f.pier()==original.pier()&&f.contact()==original.contact(),"Stitching retains physical deck metadata");
            for(var p:List.of(f.a(),f.b(),f.c()))check(Math.abs(p.y()-original.yAt(p))<1e-7,"A seam cut must remain on its original 3D plane");
            areas.merge(f.strip(),-Math.abs(f.area()),Double::sum);
        }
        check(areas.values().stream().allMatch(a->Math.abs(a)<1e-8),"Stitching must not expand, shrink, or duplicate a pavement footprint");
    }
    private static void geometricCases(){
        for(double translation:new double[]{0,4500,-30000000,30000000})for(boolean reverse:new boolean[]{false,true}){
            var a=new Point3(translation,-55,translation);var b=new Point3(translation+4,-55,translation);
            var c=new Point3(translation+4,-54,translation+4);var d=new Point3(translation,-55,translation+4);
            var p=a.mix(c,.5);
            var source=face(reverse?c:a,b,reverse?a:c,1);
            var pieces=List.of(source,face(a,p,d,2),face(p,c,d,3));var joined=PavementSeams.stitch(pieces);
            check(joined.size()==4,"One 3D diagonal T cut adds exactly one triangle");conserved(pieces,joined);
            check(joined.stream().filter(f->f.strip()==1).allMatch(f->List.of(f.a(),f.b(),f.c()).contains(p)),"Both sides of the split must reference the shared point");
        }
        var a=new Point3(0,0,0);var b=new Point3(6,0,0);var c=new Point3(0,0,6);
        var p=new Point3(3,0,0);var q=new Point3(3,0,3);var r=new Point3(0,0,3);
        var several=List.of(face(a,b,c,1),face(p,new Point3(0,0,-1),new Point3(6,0,-1),2),
            face(q,new Point3(7,0,0),new Point3(0,0,7),3),face(r,new Point3(-1,0,6),new Point3(-1,0,0),4));
        var joined=PavementSeams.stitch(several);conserved(several,joined);
        check(joined.stream().filter(f->f.strip()==1).count()==4,"Three boundary cuts require the minimal four triangles, without a centroid fan");
        var separate=List.of(face(a,b,c,1),face(new Point3(3,.001,3),new Point3(6,.001,0),new Point3(6,.001,6),2));
        check(PavementSeams.stitch(separate)==separate,"Near projected points on another grade must not be welded");
        var coherent=List.of(face(a,b,c,1),face(b,new Point3(6,0,6),c,2));
        check(PavementSeams.stitch(coherent)==coherent,"Already conforming faces retain their fast path and original objects");
    }
    public static int run(){checks=0;geometricCases();frozenRaster();System.out.println("Pavement seam geometry/raster checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private PavementSeamRasterVerification(){}
}
