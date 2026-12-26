package com.sora.splineroads.editor.client;

import com.sora.splineroads.rail.Mtr3RailGeometry;
import com.sora.splineroads.rail.RailSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mtr.client.ClientData;
import mtr.data.Rail;
import mtr.data.RailType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Only ClientData's local rail view is inspected here. A pick sends the
 * two node positions; the server resolves the live geometry independently. */
final class Mtr3RailPick {
    private Mtr3RailPick(){}
    static List<BlockPos> openSidings(){return openSidings(ClientData.RAILS);}
    static List<BlockPos> openSidings(Map<BlockPos,Map<BlockPos,Rail>> rails){
        var ends=new ArrayList<BlockPos>();
        for(var row:rails.entrySet()){
            if(row.getValue().size()!=1)continue;
            var p=row.getKey();
            var track=Mtr3RailGeometry.track(rails,p,row.getValue().keySet().iterator().next());
            if(track!=null&&track.rail().railType==RailType.SIDING)ends.add(p.immutable());
        }
        return ends;
    }
    static RailSelection.Hit track(Vec3 eye,Vec3 direction){
        return track(ClientData.RAILS,eye,direction);
    }
    static RailSelection.Hit track(Map<BlockPos,Map<BlockPos,Rail>> rails,Vec3 eye,Vec3 direction){
        var end=eye.add(direction.scale(510));
        double nearest=Double.POSITIVE_INFINITY;
        RailSelection.Pair selected=null;
        for(var row:rails.entrySet())for(var endpoint:row.getValue().keySet()){
            var start=row.getKey();
            // Only one direction may have arrived at the client's view limit.
            if(start.compareTo(endpoint)>0&&rails.getOrDefault(endpoint,Map.of()).containsKey(start))continue;
            var track=Mtr3RailGeometry.track(rails,start,endpoint);
            if(track==null)continue;
            double length=track.rail().getLength();
            if(!Double.isFinite(length)||length<=0||length>1800)continue;
            // Along-track distance bounds horizontal displacement even on an
            // S bend. No vertical rejection for cable or sloping profiles.
            var middle=track.at(length*.5);
            double r=length*.5+1.25;
            var bounds=new AABB(middle.x-r,eye.y-512,middle.z-r,middle.x+r,eye.y+512,middle.z+r);
            if(!bounds.contains(eye)&&bounds.clip(eye,end).isEmpty())continue;
            int intervals=(int)Math.ceil(length);
            Vec3 last=track.at(0);
            double distance=Double.POSITIVE_INFINITY,hitDepth=Double.POSITIVE_INFINITY;
            for(int i=1;i<=intervals;i++){
                var point=track.at(length*i/intervals);
                var offset=last.subtract(eye);
                var span=point.subtract(last);
                var normal=span.subtract(direction.scale(span.dot(direction)));
                double norm=normal.lengthSqr();
                double t=norm<1e-10?0:Math.max(0,Math.min(1,-offset.dot(normal)/norm));
                var candidate=offset.add(span.scale(t));
                double depth=candidate.dot(direction);
                // Adjacent spans on a slope can fall within the same click.
                // Use the closest projection in each such run, then the
                // frontmost run across all visible tracks.
                double separation=candidate.subtract(direction.scale(depth)).lengthSqr();
                boolean inside=depth>0&&depth<=510&&separation<=.85*.85;
                if(inside&&(separation<distance||separation==distance&&depth<hitDepth)){
                    distance=separation;
                    hitDepth=depth;
                }
                if(!inside||i==intervals){
                    if(hitDepth<nearest){
                        nearest=hitDepth;
                        selected=new RailSelection.Pair(start.immutable(),endpoint.immutable());
                    }
                    distance=hitDepth=Double.POSITIVE_INFINITY;
                }
                last=point;
            }
        }
        return selected==null?null:new RailSelection.Hit(selected,nearest);
    }
}
