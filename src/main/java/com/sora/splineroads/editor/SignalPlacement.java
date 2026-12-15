package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Fit the signal equipment to the same road surfaces used for construction. */
final class SignalPlacement {
    static RoadGraph.Node fit(SpatialRoads spatial,RoadJunctions.Hub hub,TrafficSignals request,boolean strict){
        var old=hub.node();
        var mounts=new HashMap<UUID,TrafficSignals.Mount>();
        var connected=hub.cuts().keySet().stream().map(id->spatial.get(id).segment()).map(segment->spatial.extendApproach(RoadJunctions.Arm.at(segment,old))).toList();
        // Cover the full curb search, including the outer edge of a wide approach.
        double halfWidth=connected.stream().mapToDouble(a->a.segment().edge().profile().width()/2).max().orElse(0);
        double reach=hub.cuts().values().stream().mapToDouble(v->v).max().orElse(0)+Math.max(48,halfWidth+38);
        var center=old.position();
        var pavement=new ArrayList<>(hub.deck());
        pavement.addAll(spatial.query(center.x()-reach,center.z()-reach,center.x()+reach,center.z()+reach)
                .stream().flatMap(g->java.util.stream.Stream.concat(spatial.solid(g.segment().edge().id()).stream(),
                        g.fixtures().stream().filter(part->part.visible()&&part.solid()).flatMap(part->part.collision().stream()))).toList());
        var placedPoles=new ArrayList<RoadEnvelope.Deck>();
        var fixedVehicles=new HashSet<UUID>();var fixedWalks=new HashSet<UUID>();
        for(var fixture:old.furniture().entrySet()){
            var key=fixture.getKey();
            if(fixture.getValue().offset().equals(JunctionFurniture.Edit.DEFAULT.offset())&&fixture.getValue().rotation()==0||!old.signals().mounts().containsKey(key.port()))continue;
            if(key.slot()==JunctionFurniture.VEHICLE)fixedVehicles.add(key.port());
            if(key.slot()>=JunctionFurniture.WALK_FIRST)fixedWalks.add(key.port());
        }
        for(var arm:connected){
            var port=TrafficSignals.port(arm);
            if(fixedVehicles.contains(port)||fixedWalks.contains(port))
                TrafficSignals.heads(arm.segment(),arm.ribbon()).stream().filter(h->h.port().equals(port)&&
                        (fixedVehicles.contains(port)||h.kind()==TrafficSignals.HeadKind.PEDESTRIAN))
                        .map(TrafficSignals.Head::pole).distinct().forEach(post->placedPoles.addAll(post.collision()));
        }
        for(var incoming:TrafficSignals.approaches(hub,id->spatial.get(id).segment())){
            var arm=spatial.extendApproach(incoming);
            var port=TrafficSignals.port(arm);var value=request.mounts().get(port);
            if(value==null&&!strict)continue;
            if(value==null)throw new IllegalArgumentException("接入车道已变化，请重新选择路口");
            double meter=hub.cuts().get(arm.segment().edge().id())+.3;
            if(meter>=arm.ribbon().length())throw new IllegalArgumentException("路口入口外侧没有足够的灯杆安装空间");
            var leftLanes=hub.turns().stream().filter(v->v.key().from().equals(port)&&(v.movement().equals("左转")||v.movement().equals("掉头"))).map(v->v.key().lane()).collect(java.util.stream.Collectors.toSet());
            if(strict&&!leftLanes.containsAll(value.leftLanes()))throw new IllegalArgumentException("所选车道没有可用的左转或掉头转向");
            if(fixedVehicles.contains(port)){
                var prior=old.signals().mounts().get(port);
                mounts.put(port,new TrafficSignals.Mount(value.phase(),prior.meters(),value.crossing(),value.leftLanes(),prior.installation()));
                continue;
            }
            mounts.put(port,TrafficSignals.fitMount(arm,meter,value,hub,connected,pavement,placedPoles,
                    fixedWalks.contains(port)?old.signals().mounts().get(port):null));
        }
        if(strict&&!mounts.keySet().equals(request.mounts().keySet()))throw new IllegalArgumentException("信号相位含未知入口");
        var fixedInstallations=new HashSet<>(fixedWalks);
        fixedInstallations.addAll(fixedVehicles);
        for(var arm:connected){
            var port=TrafficSignals.port(arm);
            var mount=mounts.get(port);
            if(mount!=null&&!fixedInstallations.contains(port))
                mounts.put(port,TrafficSignals.fitPedestrians(arm,mount,pavement,placedPoles));
        }
        TrafficSignals.sharePoles(mounts,connected,old,fixedInstallations);
        var signal=new TrafficSignals(request.enabled(),request.green(),request.yellow(),request.allRed(),request.offset(),mounts);
        return new RoadGraph.Node(old.id(),old.position(),old.rules(),old.socket(),signal,old.curveCut(),old.oneSide(),old.mainPort(),old.furniture());
    }
    static EditHistory.Change refit(SpatialRoads spatial,RoadGraph.Node node,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
        if(!node.signals().mounts().isEmpty()){
            var next=spatial.planningCopy();
            for(var s:before)next.remove(s.edge().id());
            for(var s:after)next.install(s);
            var hub=next.hub(node.id());
            if(hub==null)throw new IllegalArgumentException("无法定位恢复后的路口");
            var fitted=fit(next,hub,node.signals(),false);
            after=after.stream().map(s->new RoadGraph.Segment(s.start().id().equals(node.id())?fitted:s.start(),
                    s.end().id().equals(node.id())?fitted:s.end(),s.edge())).toList();
        }
        return new EditHistory.Change(UUID.randomUUID(),before,after);
    }
    private SignalPlacement(){}
}
