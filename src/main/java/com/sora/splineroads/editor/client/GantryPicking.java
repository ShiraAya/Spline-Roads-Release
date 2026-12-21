package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.Minecraft;
import com.sora.splineroads.editor.ContinuousCollision;
import java.util.*;
import java.util.function.Predicate;

final class GantryPicking {
    record Hit(CityEditor.Surface road,int index,RoadJunctions.Hub hub,JunctionFurniture.Sign sign,TrafficSignals.Head head,double distance,StreetLights.Site lamp){
        Hit(CityEditor.Surface road,int index,RoadJunctions.Hub hub,JunctionFurniture.Sign sign,TrafficSignals.Head head,double distance){
            this(road,index,hub,sign,head,distance,null);
        }
        boolean gantry(){return index>=0&&lamp==null;}
        boolean sameTarget(Hit other){
            if(road!=other.road||index!=other.index)return false;
            if(lamp!=null||other.lamp!=null)return lamp!=null&&other.lamp!=null;
            return gantry()||key().equals(other.key());
        }
        Gantries.Gantry gantryValue(){return road.segment().edge().gantries().get(index);}
        JunctionFurniture.Key key(){return sign==null?head.key():sign.key();}
        Point3 foot(){return lamp!=null?lamp.foot():gantry()?Gantries.foot(gantryValue(),road.ribbon()):sign!=null?sign.foot():head.pole().a();}
        String title(){return lamp!=null?"地面路灯":gantry()?gantryValue().kind().label:head!=null?(head.kind()==TrafficSignals.HeadKind.PEDESTRIAN?"行人信号灯":"机动车信号灯"):
                sign.key().slot()==JunctionFurniture.ADVANCE?"路口预告牌":"道路名称牌";}
    }
    // Include both arms and the underside bracket in the renderer and picking envelopes.
    static AABB lampBounds(StreetLights.Site lamp){
        var f=lamp.foot();
        return new AABB(f.x()-3.5,f.y()-.5,f.z()-3.5,f.x()+3.5,f.y()+8.5,f.z()+3.5);
    }
    static boolean editableLamp(CityEditor.Surface road,StreetLights.Site lamp){
        // The installed edge also stores lamps masked by junction openings.
        var stream=road.streamedRoad();
        return StreetLights.movable(road.segment(),lamp)
            &&(stream==null||StreetLights.supportedMedian(road.segment(),stream.path(),lamp));
    }
    private static double lampHit(StreetLights.Site lamp,Vec3 eye,Vec3 dir,boolean assist){
        double nearest=Double.POSITIVE_INFINITY;
        for(var item:lamp.parts())nearest=Math.min(nearest,part(eye,dir,item));
        // At normal editor zoom the shaft is only one or two pixels wide.
        if(!Double.isFinite(nearest)){
            var f=lamp.foot();
            // Enlarge only in the dedicated lamp picker. Ordinary road selection
            // keeps the old base width, and the model and collision never change.
            double width=assist?Math.min(1.6,Math.max(.48,eye.distanceTo(v(f))*.025)):.38;
            nearest=part(eye,dir,new RoadFixtures.Part(f,f,width,lamp.style()==4?6:7.5,0,false,false));
        }
        return nearest;
    }
    static Hit closest(Vec3 eye,Vec3 dir,double max,Predicate<UUID> allowed,boolean lampAssist){
        Hit found=null;double best=max+1e-5;
        for(var road:CityEditor.surfaces()){
            var e=road.segment().edge();if(!allowed.test(e.id())||road.bounds.inflate(64).distanceToSqr(eye)>best*best)continue;
            for(int i=0;i<e.gantries().size();i++){
                var g=Gantries.visibility(e.gantries().get(i),false);
                for(var part:Gantries.frameParts(g,road.ribbon(),e.profile(),e.structure()==RoadGraph.Structure.ELEVATED)){
                    double at=part(eye,dir,part);if(at<best){best=at;found=new Hit(road,i,null,null,null,at);}
                }
            }
            for(int i=0;i<e.streetLights().size();i++){
                var lamp=e.streetLights().get(i);var bounds=lampBounds(lamp);
                if(!bounds.contains(eye)&&bounds.clip(eye,eye.add(dir.scale(best))).isEmpty())continue;
                double at=lampHit(lamp,eye,dir,lampAssist);
                if(at<best&&editableLamp(road,lamp)){
                    best=at;found=new Hit(road,i,null,null,null,at,lamp);
                }
            }
            for(var head:road.signals){
                double at=SignalMesh.hit(eye,dir,head);
                if(at<best){
                    var node=e.startPort().equals(head.port())?road.segment().start():road.segment().end();
                    var hub=ContinuousCollision.hub(Minecraft.getInstance().level,node.id());
                    if(hub!=null){best=at;found=new Hit(road,-1,hub,null,head,at);}
                }
            }
        }
        for(var hub:ContinuousCollision.hubs(Minecraft.getInstance().level))for(var sign:hub.furniture()){
            if(!allowed.test(sign.road())||v(sign.foot()).distanceTo(eye)>best+10)continue;
            var foot=sign.foot();var bounds=new net.minecraft.world.phys.AABB(foot.x()-4,foot.y()-.6,foot.z()-4,foot.x()+4,foot.y()+8,foot.z()+4);
            if(!bounds.contains(eye)&&bounds.clip(eye,eye.add(dir.scale(best))).isEmpty())continue;
            var road=CityEditor.surface(sign.road());if(road==null)continue;
            for(var part:sign.parts()){
                double at=part(eye,dir,part);if(at<best){best=at;found=new Hit(road,-1,hub,sign,null,at);}
            }
            for(var face:sign.faces()){
                double at=triangle(eye,dir,v(face.a()),v(face.b()),v(face.c()));
                if(at<best){best=at;found=new Hit(road,-1,hub,sign,null,at);}
            }
        }
        return found;
    }
    static boolean ownCollision(Hit hit,Vec3 point){
        List<RoadFixtures.Part> parts;
        if(hit.lamp()!=null)parts=hit.lamp().parts();
        else if(hit.head()!=null)parts=List.of(hit.head().pole());
        else if(hit.sign()!=null)parts=hit.sign().parts();
        else parts=Gantries.frameParts(Gantries.visibility(hit.gantryValue(),false),hit.road().ribbon(),hit.road().segment().edge().profile(),
                    hit.road().segment().edge().structure()==RoadGraph.Structure.ELEVATED);
        // The shared block collision mesh samples each occupied column on a quarter-block grid.
        for(var part:parts)for(var face:part.collision())
            if(face.heights(point.x-.26,point.z-.26,point.x+.26,point.z+.26)!=null&&
                point.y>=Math.min(part.a().y(),part.b().y())-.03&&point.y<=Math.max(part.a().y(),part.b().y())+part.height()+.03)return true;
        return false;
    }
    static double onTarget(Hit hit,Vec3 eye,Vec3 dir){
        if(hit.lamp()!=null)return lampHit(hit.lamp(),eye,dir,true);
        if(hit.head()!=null)return SignalMesh.hit(eye,dir,hit.head());
        var parts=hit.sign()!=null?hit.sign().parts():Gantries.frameParts(Gantries.visibility(hit.gantryValue(),false),
            hit.road().ribbon(),hit.road().segment().edge().profile(),hit.road().segment().edge().structure()==RoadGraph.Structure.ELEVATED);
        double distance=Double.POSITIVE_INFINITY;
        for(var item:parts)distance=Math.min(distance,part(eye,dir,item));
        if(hit.sign()!=null)for(var face:hit.sign().faces())
            distance=Math.min(distance,triangle(eye,dir,v(face.a()),v(face.b()),v(face.c())));
        return distance;
    }
    static double part(Vec3 eye,Vec3 dir,RoadFixtures.Part part){
        var a=part.bottom();var b=part.top();
        double at=Math.min(quad(eye,dir,a.get(0),a.get(1),a.get(2),a.get(3)),quad(eye,dir,b.get(0),b.get(1),b.get(2),b.get(3)));
        for(int j=0;j<4;j++){int k=(j+1)%4;at=Math.min(at,quad(eye,dir,a.get(j),a.get(k),b.get(k),b.get(j)));}
        return at;
    }
    private static Vec3 v(Point3 p){return new Vec3(p.x(),p.y(),p.z());}
    private static double quad(Vec3 o,Vec3 d,Point3 a,Point3 b,Point3 c,Point3 e){
        var va=v(a);var vc=v(c);return Math.min(triangle(o,d,va,v(b),vc),triangle(o,d,va,vc,v(e)));
    }
    static double triangle(Vec3 o,Vec3 d,Vec3 a,Vec3 b,Vec3 c){
        var e1=b.subtract(a);var e2=c.subtract(a);var h=d.cross(e2);double det=e1.dot(h);
        if(Math.abs(det)<1e-9)return Double.POSITIVE_INFINITY;
        var s=o.subtract(a);double u=s.dot(h)/det;if(u<0||u>1)return Double.POSITIVE_INFINITY;
        var q=s.cross(e1);double v=d.dot(q)/det;if(v<0||u+v>1)return Double.POSITIVE_INFINITY;
        double at=e2.dot(q)/det;return at>=0?at:Double.POSITIVE_INFINITY;
    }
    private GantryPicking(){}
}

