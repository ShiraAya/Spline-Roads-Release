package com.sora.splineroads.rail;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import org.mtr.core.data.*;
import org.mtr.core.simulation.Simulator;

final class MtrTracks {
    private record Span(Position start,Position end,Rail rail){}
    static boolean node(Object block){return block instanceof org.mtr.block.BlockNode n && n.transportMode==TransportMode.TRAIN;}
    private static Position position(BlockPos p){return new Position(p.getX(),p.getY(),p.getZ());}
    private static boolean usable(Rail r){return r!=null && r.getTransportMode()==TransportMode.TRAIN && r.isValid() && !r.canConnectRemotely();}
    private static Map<Position,Rail> neighbors(Simulator sim,Position p){
        var map=sim.positionsToRail.get(p);return map==null?Map.of():map;
    }
    static void tick(Object value){
        if(!(value instanceof Simulator sim))return;
        for(var e:RailSelection.pending.entrySet()){
            var request=e.getValue();
            if(!sim.dimension.equals(request.dimension()) || !RailSelection.pending.remove(e.getKey(),request))continue;
            try{
                var paths=new ArrayList<RoadGraph.RailPath>();var ids=new HashSet<String>();
                for(var pair:request.pairs()){
                    var path=sample(sim,position(pair.from()),position(pair.to()));
                    for(var id:path.sources())if(!ids.add(id))throw new IllegalArgumentException("选中的轨道重复");
                    paths.add(path);
                }
                request.result().complete(List.copyOf(paths));
            }
            catch(RuntimeException ex){request.result().completeExceptionally(ex);}
            return;
        }
    }
    private static RoadGraph.RailPath sample(Simulator sim,Position from,Position to){
        var direct=neighbors(sim,from).get(to);
        List<Span> route=null;
        if(usable(direct))route=List.of(new Span(from,to,direct));
        else {
            for(var neighbor:neighbors(sim,from).entrySet()){
                if(!usable(neighbor.getValue()))continue;
                var path=new ArrayList<Span>();
                var seen=new HashSet<Position>();seen.add(from);
                var next=new Span(from,neighbor.getKey(),neighbor.getValue());
                while(next!=null && seen.add(next.end()) && path.size()<128){
                    path.add(next);
                    if(next.end().equals(to)){
                        if(route!=null)throw new IllegalArgumentException("存在多条铁路走向，请分段选轨");
                        route=List.copyOf(path);break;
                    }
                    var current=next;next=null;
                    for(var option:neighbors(sim,current.end()).entrySet()){
                        if(option.getKey().equals(current.start())||!usable(option.getValue()))continue;
                        if(next!=null){next=null;break;}
                        next=new Span(current.end(),option.getKey(),option.getValue());
                    }
                }
            }
        }
        if(route==null)throw new IllegalArgumentException("所选节点之间没有唯一连续轨道；请在道岔处分段");
        var ids=new ArrayList<String>();var points=new ArrayList<Point3>();
        for(var span:route){
            ids.add(span.rail().getHexId());
            var math=span.rail().railMath;double length=math.getLength();
            if(!Double.isFinite(length)||length<=0)throw new IllegalArgumentException("MTR 轨道几何无效");
            int steps=(int)Math.ceil(length);
            if(steps>1800-points.size())throw new IllegalArgumentException("轨道采样超出单次同步预算，请分段选择");
            boolean reverse=span.start().compareTo(span.end())>0;
            for(int i=points.isEmpty()?0:1;i<=steps;i++){
                var v=math.getPosition(length*i/steps,reverse);
                points.add(new Point3(v.x(),v.y(),v.z()));
            }
        }
        return new RoadGraph.RailPath(ids,points);
    }
    private MtrTracks(){}
}
