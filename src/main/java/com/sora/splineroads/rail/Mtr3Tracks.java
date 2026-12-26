package com.sora.splineroads.rail;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.rail.Mtr3RailGeometry.Track;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import mtr.block.BlockNode;
import mtr.data.Rail;
import mtr.data.RailwayData;
import mtr.data.TransportMode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** MTR 3 keeps the two directed halves of each rail in the level's own
 * RailwayData. Snapshot it on the server thread for both preview and commit. */
final class Mtr3Tracks {
    private Mtr3Tracks(){}
    static boolean node(Object value){
        return value instanceof BlockNode node&&node.transportMode==TransportMode.TRAIN;
    }

    static List<RoadGraph.RailPath> read(ServerLevel level,List<RailSelection.Pair> pairs){
        if(!level.getServer().isSameThread())throw new IllegalStateException("请在服务端主线程读取 MTR 3.x 轨道");
        return read(Mtr3RailGeometry.rails(RailwayData.getInstance(level)),pairs);
    }
    static List<RoadGraph.RailPath> read(Map<BlockPos,Map<BlockPos,Rail>> rails,List<RailSelection.Pair> pairs){
        var paths=new ArrayList<RoadGraph.RailPath>();
        var seen=new HashSet<String>();
        for(var pair:pairs){
            var path=sample(route(rails,pair.from(),pair.to()));
            for(String id:path.sources())if(!seen.add(id))throw new IllegalArgumentException("选中的轨道重复");
            paths.add(path);
        }
        return List.copyOf(paths);
    }
    private static List<Track> route(Map<BlockPos,Map<BlockPos,Rail>> rails,BlockPos from,BlockPos to){
        var direct=Mtr3RailGeometry.track(rails,from,to);
        if(direct!=null)return List.of(direct);
        List<Track> route=null;
        for(var first:rails.getOrDefault(from,Map.of()).keySet()){
            var next=Mtr3RailGeometry.track(rails,from,first);
            if(next==null)continue;
            var path=new ArrayList<Track>();
            var seen=new HashSet<BlockPos>();
            seen.add(from);
            while(next!=null&&seen.add(next.end())&&path.size()<128){
                path.add(next);
                if(next.end().equals(to)){
                    if(route!=null)throw new IllegalArgumentException("存在多条铁路走向，请分段选轨");
                    route=List.copyOf(path);
                    break;
                }
                var at=next;
                next=null;
                for(var end:rails.getOrDefault(at.end(),Map.of()).keySet()){
                    if(end.equals(at.start()))continue;
                    var candidate=Mtr3RailGeometry.track(rails,at.end(),end);
                    if(candidate==null)continue;
                    if(next!=null){next=null;break;}
                    next=candidate;
                }
            }
        }
        if(route==null)throw new IllegalArgumentException("所选节点之间没有唯一连续轨道，请在道岔处分段");
        return route;
    }
    private static RoadGraph.RailPath sample(List<Track> route){
        var ids=new ArrayList<String>();
        var points=new ArrayList<Point3>();
        for(var span:route){
            double length=span.rail().getLength();
            if(!Double.isFinite(length)||length<=0)throw new IllegalArgumentException("MTR 3.x 轨道几何无效");
            int steps=(int)Math.ceil(length);
            if(steps>1800-points.size())throw new IllegalArgumentException("轨道采样超出单次同步预算，请分段选择");
            ids.add(Mtr3RailGeometry.id(span.start(),span.end()));
            for(int i=0;i<=steps;i++){
                var p=span.at(length*i/steps);
                if(!Double.isFinite(p.x+p.y+p.z)
                    ||i==0&&p.distanceTo(Vec3.atBottomCenterOf(span.start()))>.03
                    ||i==steps&&p.distanceTo(Vec3.atBottomCenterOf(span.end()))>.03)
                    throw new IllegalArgumentException("MTR 3.x 轨道与端点不符，请重新选轨");
                if(i!=0||points.isEmpty())points.add(new Point3(p.x,p.y,p.z));
            }
        }
        return new RoadGraph.RailPath(ids,points);
    }
}
