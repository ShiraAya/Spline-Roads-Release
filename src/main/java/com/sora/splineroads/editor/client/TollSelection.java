package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Exact picking of a station's canopy, booths and islands, including sliced construction cores. */
final class TollSelection {
    record Hit(CityEditor.Surface road,double distance) {}
    record Marker(RoadRibbon.Station frame,double halfWidth) {}
    private static final Map<CityEditor.Surface,List<RoadFixtures.Part>> PARTS=new WeakHashMap<>();
    private static List<RoadFixtures.Part> parts(CityEditor.Surface road){
        return PARTS.computeIfAbsent(road,r->TollFurniture.build(r.segment(),r.ribbon()).parts());
    }
    static Hit closest(Vec3 eye,Vec3 direction,double max,Predicate<UUID> allowed){
        Hit found=null;double distance=max;
        for(var road:CityEditor.surfaces()){
            var edge=road.segment().edge();
            if(edge.toll()==null||edge.toll().zone()!=TollStation.Zone.CORE||!allowed.test(edge.id())||road.bounds.distanceToSqr(eye)>distance*distance)continue;
            for(var part:parts(road)){
                double hit=GantryPicking.part(eye,direction,part);
                if(hit<distance){distance=hit;found=new Hit(road,hit);}
            }
        }
        return found;
    }
    static boolean ownCollision(Hit hit,Vec3 point){
        for(var part:parts(hit.road()))for(var face:part.collision())
            if(face.heights(point.x-.26,point.z-.26,point.x+.26,point.z+.26)!=null&&
                point.y>=Math.min(part.a().y(),part.b().y())-.03&&point.y<=Math.max(part.a().y(),part.b().y())+part.height()+.03)return true;
        return false;
    }
    static Marker marker(CityEditor.Surface selected){
        if(selected==null||selected.segment().edge().toll()==null)return null;
        var group=selected.segment().edge().alignment();
        for(var road:CityEditor.surfaces()){
            var edge=road.segment().edge();
            if(edge.toll()==null||edge.toll().zone()!=TollStation.Zone.CORE||!edge.alignment().equals(group))continue;
            return new Marker(TollStation.coreCenter(road.segment()),edge.profile().width()/2);
        }
        return null;
    }
    private TollSelection(){}
}
