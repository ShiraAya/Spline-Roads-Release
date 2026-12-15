package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Actual generated plaques and the production text transform, without a GPU or Minecraft window. */
public final class TollTextDepthVerification {
    private static int checks;
    private static void require(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}
    public record Geometry(String scenario,String text,Point3 center,Point3 normal,Point3 up,
                           List<Point3> board,List<Point3> lettering,double clearance,double visible,
                           String surface,Point3 meshOrigin){}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    private static Point3 unit(Point3 p){return p.mul(1/Math.sqrt(dot(p,p)));}
    private static Point3 normal(Gantries.Inscription s){
        return new Point3(-Math.sin(s.yaw())*Math.cos(s.pitch()),-Math.sin(s.pitch()),Math.cos(s.yaw())*Math.cos(s.pitch()));
    }
    private static Point3 up(Gantries.Inscription s){
        return new Point3(-Math.sin(s.yaw())*Math.sin(s.pitch()),Math.cos(s.pitch()),Math.cos(s.yaw())*Math.sin(s.pitch()));
    }
    private static RoadGraph.Segment road(double heading,double grade,boolean curved,double shift,boolean reverse){
        double yaw=Math.toRadians(heading);var axis=new Point3(Math.cos(yaw),grade,Math.sin(yaw));
        var right=new Point3(-Math.sin(yaw),0,Math.cos(yaw));var begin=new Point3(137.125+shift,-56,824.375-shift);
        var end=begin.add(axis.mul(28));var bend=right.mul(curved?1.8:0);
        var curve=new RoadCurve(begin,begin.mix(end,1./3).add(bend),begin.mix(end,2./3).add(bend),end);
        var cfg=new TollStation.Config("距离测试站",true,reverse,false,false,new TollStation.Direction(2,2,1,2),new TollStation.Direction(2,2,1,1),3,4,4,6);
        var a=new RoadGraph.Node(UUID.randomUUID(),begin);var b=new RoadGraph.Node(UUID.randomUUID(),end);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),new UUID(4,20261205),a.id(),b.id(),curve.out(),curve.in(),cfg.section(TollStation.Zone.CORE),5)
                .withToll(new TollStation.Piece(cfg,TollStation.Zone.CORE,0,1,true));
        return new RoadGraph.Segment(a,b,edge);
    }
    private static Geometry geometry(String scenario,Gantries.Inscription sign,List<RoadFixtures.Part> parts,Point3 meshOrigin){
        var n=normal(sign);var u=up(sign);var r=new Point3(Math.cos(sign.yaw()),0,Math.sin(sign.yaw()));
        RoadFixtures.Part selected=null;Point3 face=null;double smallest=Double.POSITIVE_INFINITY;
        for(var part:parts){
            if(part.surface()!=RoadFixtures.Surface.SIGN_BOARD)continue;
            var axis=unit(part.b().sub(part.a()));
            if(Math.abs(dot(n,axis))<.999999)continue;
            var point=dot(n,axis)>0?part.b():part.a();var delta=sign.center().sub(point);
            double gap=dot(delta,n),height=dot(delta,part.up()),lateral=dot(delta,part.startRight());
            if(gap>0&&gap<.04&&height>0&&height<part.height()&&Math.abs(lateral)<part.width()/2&&gap<smallest){
                smallest=gap;selected=part;face=point;
            }
        }
        require(selected!=null,"Every inscription has a matching physical SIGN_BOARD front face: "+scenario+" / "+sign.text());
        var right=selected.startRight().mul(selected.width()/2);var rise=selected.up().mul(selected.height());
        var board=List.of(face.sub(right),face.add(right),face.add(right).add(rise),face.sub(right).add(rise));
        var horizontal=r.mul(sign.width()/2);var vertical=u.mul(sign.height()/2);var p=sign.center();
        var lettering=List.of(p.sub(horizontal).sub(vertical),p.add(horizontal).sub(vertical),p.add(horizontal).add(vertical),p.sub(horizontal).add(vertical));
        for(var corner:lettering){
            var local=corner.sub(face);
            require(Math.abs(dot(local,selected.startRight()))<selected.width()/2+1e-7,"Text fits within its plaque width");
            require(dot(local,selected.up())>0&&dot(local,selected.up())<selected.height(),"Text fits within its plaque height");
            require(Math.abs(dot(local,n)-smallest)<1e-7,"Text stays parallel to its plaque on bends and grades");
        }
        return new Geometry(scenario,sign.text(),p,n,u,board,lettering,smallest,sign.visible(),selected.surface().name(),meshOrigin);
    }
    private static void checkOffset(Geometry geometry,double scale){
        // Test 2 recessed both sign faces. Verify the exact visible-face offset for each
        // type, including the station-to-world length scale on grades and bends.
        double gap=geometry.text().equals("距离测试站")?.018:.017;
        require(Math.abs(geometry.clearance()-gap*scale)<1e-6,
                "Incorrect toll inscription offset: "+geometry.scenario()+" / "+geometry.text());
    }
    public static List<Geometry> geometryCases(){
        var cases=new ArrayList<Geometry>();
        for(double heading:new double[]{0,17,90,222})for(double grade:new double[]{0,.08,-.15})for(boolean curved:new boolean[]{false,true}){
            var road=road(heading,grade,curved,0,false);var model=TollFurniture.build(road,road.ribbon());
            String name="heading="+heading+",grade="+grade+",curved="+curved;
            double scale=road.ribbon().length()/28;
            for(var sign:model.signs()){
                var g=geometry(name,sign,model.parts(),road.start().position());
                checkOffset(g,scale);cases.add(g);
            }
            var divided=RoadJunctions.workSections(road,3.25);var parts=new ArrayList<RoadFixtures.Part>();var signs=new ArrayList<Gantries.Inscription>();
            for(var piece:divided){var m=TollFurniture.build(piece,piece.ribbon());parts.addAll(m.parts());signs.addAll(m.signs());}
            require(signs.size()==model.signs().size(),"Construction slicing retains every toll inscription");
            for(var sign:signs)checkOffset(geometry(name+",sliced",sign,parts,road.start().position()),scale);
        }
        return List.copyOf(cases);
    }
    private static Vec3 camera(Geometry g,double distance,double angle){
        var right=new Point3(-g.normal().z(),0,g.normal().x());right=unit(right);
        var direction=g.normal().mul(Math.cos(angle)).add(right.mul(Math.sin(angle)));
        var eye=g.center().add(direction.mul(distance));return new Vec3(eye.x(),eye.y(),eye.z());
    }
    private static double perspectiveDepth(double distance,double near,double far){return far/(far-near)-far*near/((far-near)*distance);}
    private static void depth(List<Geometry> cases){
        int oldHidden=0,comparisons=0;
        for(var g:cases){
            require(g.visible()==256,"Real generated labels use the requested 256 m radius");
            // Compare the depth of the intersected board, not merely each object's centre.
            for(double distance:new double[]{16,32,40,64,128,255.5,255.999})for(double far:new double[]{512,1024,2048})for(double angle:new double[]{0,.6,1.05}){
                var eye=camera(g,distance,angle);var sign=new Gantries.Inscription(g.center(),Math.atan2(-g.normal().x(),g.normal().z()),1,1,g.text(),0xffffff,g.visible(),Math.asin(-g.normal().y()));
                require(SignTextLayout.inRange(sign,eye),"Loaded text remains eligible throughout the configured view radius");
                var textPose=SignTextLayout.pose(new Matrix4f(),new Matrix4f(),sign,eye,1);
                require(SignTextLayout.frontFacing(textPose),"Incoming view faces the printed side for every tested angle and grade");
                var reverse=new Vec3(g.center().x()*2-eye.x,g.center().y()*2-eye.y,g.center().z()*2-eye.z);
                require(!SignTextLayout.frontFacing(SignTextLayout.pose(new Matrix4f(),new Matrix4f(),sign,reverse,1)),"The back of the plaque never emits reversed floating lettering");
                double behind=g.clearance()/Math.cos(angle),text=perspectiveDepth(distance,.05,far),board=perspectiveDepth(distance+behind,.05,far);
                require(text<=board,"Unbiased plaque cannot hide the lettering in front of it");
                if(text>board-8./0xffffff)oldHidden++;
                comparisons++;
                double wall=perspectiveDepth(distance-.5,.05,far);
                require(text>wall,"A physical wall in front continues to hide the text");
                var outside=eye.subtract(g.center().x(),g.center().y(),g.center().z()).normalize().scale(256.001).add(g.center().x(),g.center().y(),g.center().z());
                require(!SignTextLayout.inRange(sign,outside),"The real radius test stops text outside 256 m");
            }
        }
        require(oldHidden>comparisons/2,"This fixture must reproduce the old biased-board loss, not just inspect a distance constant");
        System.out.println("Toll text depth: "+cases.size()+" real plaques, "+comparisons+" analytic distance/angle/far-plane cases; old -8 depth units reverse plane order in "+oldHidden+"; near plane 0.05 m, far planes 512/1024/2048 m (raster precision checked separately in offscreen GL)");
    }
    private static void transforms(){
        double worst=0,previousWorst=0;
        for(double world:new double[]{0,10000,1000000,29000000})for(double heading:new double[]{0,17,90,222}){
            var road=road(heading,.08,true,world,false);var model=TollFurniture.build(road,road.ribbon());
            for(var sign:model.signs()){
                var n=normal(sign);var eye=sign.center().add(n.mul(64));var camera=new Vec3(eye.x(),eye.y(),eye.z());
                var view=new Matrix4f().rotateY(.53f).rotateX(-.17f);
                var relative=new Vector3f((float)(sign.center().x()-eye.x()),(float)(sign.center().y()-eye.y()),(float)(sign.center().z()-eye.z()));
                var expected=view.transformPosition(new Vector3f(relative));
                var actual=SignTextLayout.pose(new Matrix4f(),view,sign,camera,1).transformPosition(new Vector3f());
                worst=Math.max(worst,actual.distance(expected));
                require(actual.distance(expected)<.00002,"Sign pose subtracts camera coordinates before float conversion, even near world bounds");
                var before=new Matrix4f(view).translate((float)-eye.x(),(float)-eye.y(),(float)-eye.z())
                        .translate((float)sign.center().x(),(float)sign.center().y(),(float)sign.center().z()).transformPosition(new Vector3f());
                previousWorst=Math.max(previousWorst,before.distance(expected));
            }
        }
        require(previousWorst>.1,"The precision fixture must expose the old world-space cancellation");
        System.out.println("Text pose, normal and large world coordinates: maximum camera-relative error "+worst+" m; prior separate float translations "+previousWorst+" m");
    }
    private static void radiusBoundary(){
        var sign=new Gantries.Inscription(new Point3(0,0,0),0,1,1,"人工",0xffffff,256);
        for(var axis:List.of(new Vec3(1,0,0),new Vec3(-1,0,0),new Vec3(0,1,0),new Vec3(0,-1,0),new Vec3(0,0,1),new Vec3(0,0,-1))){
            require(SignTextLayout.inRange(sign,axis.scale(256)),"An exactly representable point at 256 m is included");
            require(!SignTextLayout.inRange(sign,axis.scale(256.001)),"An exactly representable point beyond the range is rejected");
        }
    }
    private static void layouts(){
        var cache=new SignTextLayout();var count=new AtomicInteger();var font=new Object();
        java.util.function.Function<String,SignTextLayout.Label> make=text->{count.incrementAndGet();return new SignTextLayout.Label(FormattedCharSequence.EMPTY,text.length(),9);};
        for(int frame=0;frame<600;frame++)for(String text:List.of("距离测试站","人工","人工","ETC","人工","ETC"))cache.get(text,font,make);
        require(count.get()==3,"Stable toll labels prepare glyph order and measure width only once per unique text");
        require(cache.size()==3,"Repeated ETC/manual labels share a layout");
        cache.clear();cache.get("人工",font,make);
        require(count.get()==4,"A resource reload must invalidate cached font measurements");
        cache.get("人工",new Object(),make);
        require(count.get()==5,"A replacement font must invalidate cached glyph sequences");
        for(int i=0;i<SignTextLayout.CAPACITY+30;i++)cache.get("站名"+i,font,make);
        require(cache.size()==SignTextLayout.CAPACITY,"Unique station names cannot grow the cache without bound");
        int before=count.get();cache.get("站名0",font,make);
        require(count.get()==before+1,"An evicted label is prepared again instead of retaining stale layout data");
        System.out.println("Toll text layout scenario: 6 labels x 600 frames, 3600 preparations -> 3; bounded to "+SignTextLayout.CAPACITY+" entries and invalidated on reload (operation counts, not FPS)");
    }
    public static int run(){checks=0;depth(geometryCases());transforms();radiusBoundary();layouts();return checks;}
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--export")){
            Files.writeString(Path.of(args[1]),new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(geometryCases()));
            System.out.println("Exported real toll plaque / text geometry to "+args[1]);return;
        }
        System.out.println("Toll text depth and layouts: "+run()+" checks passed");
    }
    private TollTextDepthVerification(){}
}
