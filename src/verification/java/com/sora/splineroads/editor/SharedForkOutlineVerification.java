package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.Method;
import java.util.*;

/** Full five-way networks must retain exposed shared-R1 outlines before the deliberately erased nose. */
public final class SharedForkOutlineVerification {
    private static int checks,mouths,exposed;
    private static final Method SHARED;
    static {
        try{SHARED=RampGore.Layout.class.getDeclaredMethod("sharedConnectorLane",RampMouths.Mouth.class);SHARED.setAccessible(true);}
        catch(ReflectiveOperationException error){throw new ExceptionInInitializerError(error);}
    }
    private static boolean shared(RampMouths.Mouth mouth){
        try{return (boolean)SHARED.invoke(null,mouth);}catch(ReflectiveOperationException error){throw new AssertionError(error);}
    }
    private static void check(boolean ok,String text){checks++;if(!ok)throw new AssertionError(text);}
    private static final class Faces {
        private final Map<Long,List<RoadEnvelope.Deck>> grid=new HashMap<>();
        private final List<RoadEnvelope.Deck> broad=new ArrayList<>();
        private static int cell(double coordinate){return (int)Math.floor(coordinate/4);}
        private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
        void add(RoadEnvelope.Deck face){
            int x0=cell(Math.min(face.a().x(),Math.min(face.b().x(),face.c().x()))),x1=cell(Math.max(face.a().x(),Math.max(face.b().x(),face.c().x())));
            int z0=cell(Math.min(face.a().z(),Math.min(face.b().z(),face.c().z()))),z1=cell(Math.max(face.a().z(),Math.max(face.b().z(),face.c().z())));
            if(((long)x1-x0+1)*((long)z1-z0+1)>256){broad.add(face);return;}
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)grid.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(face);
        }
        void triangle(Point3 a,Point3 b,Point3 c){add(new RoadEnvelope.Deck(a,b,c,0,-1));}
        boolean contains(Point3 p,double height){
            for(var face:grid.getOrDefault(key(cell(p.x()),cell(p.z())),List.of()))if(contains(face,p,height))return true;
            for(var face:broad)if(contains(face,p,height))return true;
            return false;
        }
        private static boolean contains(RoadEnvelope.Deck face,Point3 p,double height){
            double distance=face.ray(p.add(new Point3(0,height,0)),new Point3(0,-1,0));
            return Double.isFinite(distance)&&distance<height*2;
        }
    }
    private static Faces paint(SpatialRoads index,List<RoadGraph.Segment> roads){
        var output=new Faces();
        for(var road:roads){
            var id=road.edge().id();var path=index.ribbon(id);
            var mesh=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
            for(var quad:mesh.quads())if(quad.layer()==JunctionFaces.Layer.PAINT){output.triangle(quad.a(),quad.b(),quad.c());output.triangle(quad.a(),quad.c(),quad.d());}
            for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                var points=part.top();output.triangle(points.get(0),points.get(1),points.get(2));output.triangle(points.get(0),points.get(2),points.get(3));
            }
        }
        return output;
    }
    private static void outline(Faces paint,Faces pavement,RampMouths.Alignment owner,RoadRibbon.Station row,String context){
        var profile=owner.profileAt(row.length());
        for(var line:RoadPaint.lines(profile))if(line.key().startsWith("outer:")){
            double side=Math.signum(line.x());var lift=new Point3(0,line.height(),0);
            // Only an actual outside edge is required. A line inside the paved union is not a silhouette.
            var outside=row.at(side*(profile.width()/2+.025)).add(lift);
            if(pavement.contains(outside,.04))continue;
            var point=row.at(line.x()).add(lift);exposed++;
            check(paint.contains(point,.2),"Missing exposed shared-fork outline: "+context+", owner="+owner.pieces().get(0).edge().interchange().name()+", side="+side+", point="+point);
        }
    }
    private static void scene(boolean mirror,boolean left){
        var style=InterchangeLayout.Style.DIRECTIONAL_FIVE;
        var roads=InterchangeLayout.place(style,new UUID(0,91),new Point3(0,0,0),0,mirror,style.defaultLoops(),left,
                new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false)).roads();
        var layout=RampMouths.layout(roads);var index=new SpatialRoads();roads.forEach(index::install);index.epoch();
        try{
            var ink=paint(index,roads);var pavement=new Faces();
            for(var road:roads)for(var face:index.solid(road.edge().id()))pavement.add(face);
            for(var hub:index.hubs())for(var face:hub.deck())pavement.add(face);
            int before=exposed,shared=0;
            for(var mouth:layout.mouths())if(shared(mouth)){
                shared++;mouths++;
                double end=Math.min(12,mouth.nose()-8-1e-6);
                for(double d=.5;d<=end;d+=.5){
                    String context="mirror="+mirror+", left="+left+", start="+mouth.start()+", d="+d+", nose="+mouth.nose();
                    outline(ink,pavement,mouth.ramp(),mouth.rampAt(d),context);
                    outline(ink,pavement,mouth.host(),mouth.hostAt(d),context);
                }
            }
            check(shared>0&&exposed>before,"No exposed shared-R1 outline covered in a complete five-way network");
        }finally{index.close();}
    }
    public static int run(){checks=mouths=exposed=0;for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})scene(mirror,left);return checks;}
    public static void main(String[] args){
        if(args.length>0){checks=mouths=exposed=0;scene(false,false);}else run();
        System.out.println("shared fork outline checks="+checks+", mouths="+mouths+", exposed="+exposed);
    }
    private SharedForkOutlineVerification(){}
}
