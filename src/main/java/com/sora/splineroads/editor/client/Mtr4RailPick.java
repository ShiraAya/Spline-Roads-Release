package com.sora.splineroads.editor.client;

import com.sora.splineroads.rail.RailSelection;
import com.sora.splineroads.rail.MtrRailGeometry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.mtr.core.data.Position;
import org.mtr.core.data.TransportMode;
import org.mtr.client.MinecraftClientData;

final class Mtr4RailPick {
    static java.util.List<BlockPos> openSidings(){
        var positions=new java.util.ArrayList<BlockPos>();
        var data=MinecraftClientData.getInstance();
        if(data!=null)for(var node:data.positionsToRail.entrySet()){
            var edges=node.getValue();
            if(edges.size()!=1)continue;
            var rail=edges.values().iterator().next();
            if(rail.isSiding()&&rail.isValid()&&rail.getTransportMode()==TransportMode.TRAIN)
                positions.add(block(node.getKey()));
        }
        return positions;
    }
    static RailSelection.Hit track(Vec3 eye,Vec3 direction){
        var data=MinecraftClientData.getInstance();
        if(data==null)return null;
        var end=eye.add(direction.scale(510));double nearest=Double.POSITIVE_INFINITY;
        RailSelection.Pair selected=null;
        for(var start:data.positionsToRail.entrySet())for(var link:start.getValue().entrySet()){
            var a=start.getKey();var b=link.getKey();var rail=link.getValue();
            if(a.compareTo(b)>=0||rail.getTransportMode()!=TransportMode.TRAIN||!rail.isValid()||rail.canConnectRemotely())continue;
            var m=rail.railMath;
            var bounds=MtrRailGeometry.bounds(m).inflate(1.25);
            if(!bounds.contains(eye)&&bounds.clip(eye,end).isEmpty())continue;
            double length=m.getLength();int intervals=(int)Math.ceil(length);
            if(intervals<1||intervals>1800)continue;
            var first=m.getPosition(0,false);var last=new Vec3(first.x(),first.y(),first.z());
            for(int i=1;i<=intervals;i++){
                var p=m.getPosition(length*i/intervals,false);var point=new Vec3(p.x(),p.y(),p.z());
                var offset=last.subtract(eye);var span=point.subtract(last);
                double axial=span.dot(direction);
                var normal=span.subtract(direction.scale(axial));
                double t=normal.lengthSqr()<1e-10?0:Math.max(0,Math.min(1,-offset.dot(normal)/normal.lengthSqr()));
                var candidate=offset.add(span.scale(t));double depth=candidate.dot(direction);
                if(depth>0&&depth<=510&&depth<nearest&&candidate.subtract(direction.scale(depth)).lengthSqr()<=.85*.85){
                    nearest=depth;selected=new RailSelection.Pair(block(a),block(b));
                }
                last=point;
            }
        }
        return selected==null?null:new RailSelection.Hit(selected,nearest);
    }
    private static BlockPos block(Position p){return new BlockPos((int)p.getX(),(int)p.getY(),(int)p.getZ());}
    private Mtr4RailPick(){}
}