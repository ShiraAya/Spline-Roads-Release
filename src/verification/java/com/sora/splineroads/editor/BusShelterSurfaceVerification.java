package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.world.phys.AABB;

/** Detects overlapping outward faces independently of draw order or polygon offset. */
public final class BusShelterSurfaceVerification {
    private static int checks;
    private static final double EPS=1e-7;
    private record Face(int part,int axis,int sign,double plane,double u0,double u1,double v0,double v1){}
    public record DrawFace(int part,String surface,int color,List<Point3> vertices,Point3 normal){
        DrawFace(int part,String surface,int color,List<Point3> vertices){
            this(part,surface,color,vertices,BusShelterSurfaceVerification.normal(vertices));
        }
    }
    public record Scene(int rotation,Point3 foot,List<DrawFace> faces){}
    private static void require(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static Point3 normal(List<Point3> face){
        var a=face.get(1).sub(face.get(0));var b=face.get(2).sub(face.get(0));
        var n=new Point3(a.y()*b.z()-a.z()*b.y(),a.z()*b.x()-a.x()*b.z(),a.x()*b.y()-a.y()*b.x());
        return n.mul(1/Math.sqrt(n.x()*n.x()+n.y()*n.y()+n.z()*n.z()));
    }
    private static Point3 local(StreetDecor model,Point3 p){
        double angle=Math.toRadians(15*model.rotation),c=Math.rint(Math.cos(angle)*1e10)/1e10,s=Math.rint(Math.sin(angle)*1e10)/1e10;
        var d=p.sub(model.foot);
        return new Point3(d.x()*c+d.z()*s,d.y(),-d.x()*s+d.z()*c);
    }
    private static AABB box(StreetDecor model,RoadFixtures.Part part){
        double[] low={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] high={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        var corners=new ArrayList<>(part.bottom());corners.addAll(part.top());
        for(var p:corners){
            var q=local(model,p);double[] v={q.x(),q.y(),q.z()};
            for(int axis=0;axis<3;axis++){low[axis]=Math.min(low[axis],v[axis]);high[axis]=Math.max(high[axis],v[axis]);}
        }
        return new AABB(low[0],low[1],low[2],high[0],high[1],high[2]);
    }
    private static List<Face> faces(List<AABB> boxes){
        var faces=new ArrayList<Face>();
        for(int part=0;part<boxes.size();part++){
            var b=boxes.get(part);double[] low={b.minX,b.minY,b.minZ},high={b.maxX,b.maxY,b.maxZ};
            for(int axis=0;axis<3;axis++){
                int u=(axis+1)%3,v=(axis+2)%3;
                for(int side:new int[]{-1,1})faces.add(new Face(part,axis,side,side<0?low[axis]:high[axis],low[u],high[u],low[v],high[v]));
            }
        }
        return faces;
    }
    private static List<String> competingFaces(List<AABB> boxes){
        var faces=faces(boxes);var collisions=new ArrayList<String>();
        for(int i=0;i<faces.size();i++)for(int j=i+1;j<faces.size();j++){
            var a=faces.get(i);var b=faces.get(j);
            if(a.part==b.part||a.axis!=b.axis||a.sign!=b.sign||Math.abs(a.plane-b.plane)>EPS)continue;
            double u=Math.min(a.u1,b.u1)-Math.max(a.u0,b.u0),v=Math.min(a.v1,b.v1)-Math.max(a.v0,b.v0);
            // Opposing faces are allowed at a solid joint. Shared edges have no
            // overlapping surface area and cannot cover a patch of the adjacent part.
            if(u>EPS&&v>EPS)collisions.add("parts "+a.part+"/"+b.part+" axis "+a.axis+" side "+a.sign+" area "+u*v);
        }
        return collisions;
    }
    private static void check(StreetDecor model){
        var boxes=model.parts().stream().filter(RoadFixtures.Part::visible).map(p->box(model,p)).toList();
        var conflicts=competingFaces(boxes);
        require(conflicts.isEmpty(),"No co-facing coplanar patches may compete across shelter parts (rotation "+model.rotation+", foot "+model.foot+"): "+conflicts);
        var back=boxes.stream().filter(b->b.contains(-.68,.82,.55)).findFirst().orElseThrow();
        for(double x:new double[]{-1.22,-.13}){
            var support=boxes.stream().filter(b->b.contains(x,.66,.55)).findFirst().orElseThrow();
            require(Math.abs(support.maxY-back.minY)<EPS,"Each upright reaches the backrest underside without leaving a gap");
            require(support.minZ>=back.minZ-EPS&&support.maxZ<=back.maxZ+EPS,"Support footprint fits the solid backrest joint");
            require(Math.min(support.maxX,back.maxX)-Math.max(support.minX,back.minX)>.05,
                    "Backrest and upright meet across a real face, not merely at a corner");
        }
        require(Math.abs(back.minY-.75)<EPS&&Math.abs(back.maxY-.91)<EPS,
                "Removing the conflicting support patch does not move or shrink the wood");
    }
    public static int run(){
        checks=0;
        for(var foot:List.of(new Point3(0,0,0),new Point3(476.25,-60.1,1062.4),new Point3(-1000000.25,83.2,999999.4)))
            for(int rotation=0;rotation<24;rotation++)check(new StreetDecor(UUID.randomUUID(),UUID.randomUUID(),StreetDecor.Kind.BUS_SHELTER,foot,rotation));
        return checks;
    }
    /** Same face winding and part surfaces as the ordinary fixture renderer. */
    private static Scene scene(int rotation){
        var model=StreetDecor.preview(StreetDecor.Kind.BUS_SHELTER,new Point3(0,0,0),rotation);
        var faces=new ArrayList<DrawFace>();
        for(int i=0;i<model.parts().size();i++){
            var p=model.parts().get(i);if(!p.visible())continue;
            var a=p.bottom();var b=p.top();String surface=p.surface().name();int color=p.color();
            faces.add(new DrawFace(i,surface,color,List.of(b.get(0),b.get(1),b.get(2),b.get(3))));
            faces.add(new DrawFace(i,surface,color,List.of(a.get(3),a.get(2),a.get(1),a.get(0))));
            for(int k=0;k<4;k++){int next=(k+1)%4;faces.add(new DrawFace(i,surface,color,List.of(a.get(k),a.get(next),b.get(next),b.get(k))));}
        }
        return new Scene(rotation,model.foot,List.copyOf(faces));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--export")){
            var scenes=new ArrayList<Scene>();for(int rotation=0;rotation<24;rotation++)scenes.add(scene(rotation));
            Files.writeString(Path.of(args[1]),new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(scenes));
            System.out.println("Exported "+scenes.size()+" actual bus shelter models to "+args[1]);return;
        }
        System.out.println("Bus shelter surface joins: "+run()+" checks passed");
    }
    private BusShelterSurfaceVerification(){}
}
