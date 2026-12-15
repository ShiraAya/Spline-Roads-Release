package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

final class LaneMergeEdit {
    static EditHistory.Change change(GraphStorage store,RoadGraph.Segment source,CompoundTag request){
        return change(null,store,source,request);
    }
    static EditHistory.Change change(net.minecraft.server.level.ServerLevel level,GraphStorage store,RoadGraph.Segment source,CompoundTag request){
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        if(request.hasUUID("RemoveTaper")){
            var id=request.getUUID("RemoveTaper");
            if(source.edge().tapers().stream().noneMatch(s->s.id().equals(id)))throw new IllegalArgumentException("合流记录已改变");
            for(var key:store.spatial.taperRoads(id)){
                var s=store.graph.segment(key);before.add(s);
                var keep=s.edge().tapers().stream().filter(span->!span.id().equals(id)).toList();
                after.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withTapers(keep)));
            }
        }else{
            if(!request.contains("Station",net.minecraft.nbt.Tag.TAG_DOUBLE)||!request.contains("Length",net.minecraft.nbt.Tag.TAG_DOUBLE))
                throw new IllegalArgumentException("缺少接入点或渐变长度");
            var plan=LaneTapers.plan(UUID.randomUUID(),source,request.getString("Lane"),request.getString("Receiver"),request.getDouble("Station"),
                request.getDouble("Length"),n->store.spatial.incident(n).stream().map(store.graph::segment).toList());
            double closed=1,reopen=1;
            if(request.getBoolean("Temporary")){
                double[] limits=closureLimits(level,store,plan);closed=limits[0];reopen=limits[1];
            }
            if(!request.getBoolean("Temporary"))plan=LaneTapers.extendClosed(plan,n->store.spatial.incident(n).stream().map(store.graph::segment).toList());
            for(var piece:plan.pieces()){
                var s=piece.road();var spans=new ArrayList<>(s.edge().tapers());var v=piece.span();spans.add(new LaneTapers.Span(v.id(),v.lane(),v.receiver(),v.from(),v.to(),v.begin(),v.end(),closed,reopen));before.add(s);
                after.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withTapers(spans)));
            }
        }
        return new EditHistory.Change(UUID.randomUUID(),before,after);
    }
    private static double[] closureLimits(net.minecraft.server.level.ServerLevel level,GraphStorage store,LaneTapers.Plan plan){
        double length=plan.length();if(length<9)throw new IllegalArgumentException("封闭并恢复至少需要 9 米");
        double first=length,last=-1,traveled=0;
        for(var piece:plan.pieces()){
            var span=piece.span();var road=piece.road();var ribbon=road.ribbon();
            double distance=Math.abs(span.to()-span.from());
            var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(span.lane())).findFirst().orElseThrow();
            for(int i=0,n=(int)Math.ceil(distance*2);i<=n;i++){
                double f=i/(double)n;var frame=ribbon.station(span.from()+(span.to()-span.from())*f);
                for(double scale:new double[]{-.4,0,.4}){
                    var at=frame.at(lane.center()+scale*lane.width()).add(new Point3(0,lane.height()+.1,0));
                    if(!occupied(level,store,road,at))continue;
                    double d=traveled+distance*f;first=Math.min(first,d);last=Math.max(last,d);break;
                }
            }
            traveled+=distance;
        }
        double start=Math.min(length/3,first-1),finish=Math.max(length*2/3,last+1);
        if(start<3||length-finish<3)throw new IllegalArgumentException("障碍物太靠近封闭区端点，请在两端留出渐变距离");
        return new double[]{start/length,finish/length};
    }
    private static boolean occupied(net.minecraft.server.level.ServerLevel level,GraphStorage store,RoadGraph.Segment road,Point3 at){
        if(level!=null)for(int i=0;i<4;i++){
            var pos=net.minecraft.core.BlockPos.containing(at.x(),at.y()+i,at.z());
            if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
            var state=com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos);
            var shape=state.getCollisionShape(level,pos);
            if(!shape.isEmpty()&&shape.bounds().maxY+pos.getY()>at.y())return true;
        }
        for(var other:store.spatial.query(at.x(),at.z(),at.x()+.01,at.z()+.01)){
            if(other.segment().edge().alignment().equals(road.edge().alignment()))continue;
            for(var face:other.decks()){
                double hit=face.ray(at,new Point3(0,1,0));if(hit>=0&&hit-face.thickness()<4)return true;
            }
        }
        return false;
    }
    static double addedLength(EditHistory.Change change){
        var existing=new HashSet<UUID>();for(var s:change.before())for(var p:s.edge().tapers())existing.add(p.id());
        return change.after().stream().flatMap(s->s.edge().tapers().stream()).filter(p->!existing.contains(p.id())&&p.begin()!=p.end()).mapToDouble(s->Math.abs(s.to()-s.from())).sum();
    }
    private LaneMergeEdit(){}
}
