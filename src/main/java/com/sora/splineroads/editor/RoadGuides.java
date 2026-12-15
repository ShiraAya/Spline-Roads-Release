package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Follow the posted direction through ordinary continuations to the next reachable fork. */
final class RoadGuides {
    private static CrossSection.Flow flow(boolean starts){return starts?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;}
    private static boolean travels(RoadGraph.Segment road,boolean forward){
        return LaneTapers.lanes(road.edge().profile()).stream().anyMatch(l->l.flow()==flow(forward));
    }
    static Gantries.Gantry ahead(SpatialRoads index,RoadGraph.Segment host,Gantries.Gantry gantry,Set<UUID> dependencies){
        var road=host;boolean forward=!gantry.reverse();var seen=new HashSet<UUID>();
        double at=Gantries.project(road.ribbon(),gantry.anchor()),distance=0;
        while(seen.size()<256&&seen.add(road.edge().id())&&travels(road,forward)){
            dependencies.add(road.edge().id());
            var path=road.ribbon();distance+=forward?path.length()-at:at;
            if(distance>4096)break;
            var node=forward?road.end():road.start();var port=forward?road.edge().endPort():road.edge().startPort();
            dependencies.add(node.id());
            var direction=flow(forward);
            var station=path.station(forward?path.length():0);
            var branches=new ArrayList<GuideSigns.Branch>();
            var arms=index.incident(node.id());var hub=index.hub(node.id());
            if(hub!=null&&gantry.kind()==Gantries.Kind.INTERSECTION){
                var targets=new HashSet<UUID>();
                for(var turn:hub.turns())if(turn.enabled()&&turn.key().from().equals(port)&&!turn.key().to().equals(port))
                    targets.add(turn.key().to());
                if(!targets.isEmpty()){
                    for(var id:new TreeSet<>(arms)){
                        var other=index.get(id).segment();boolean first=other.start().id().equals(node.id());
                        if(!targets.contains(first?other.edge().startPort():other.edge().endPort()))continue;
                        var arm=RoadJunctions.Arm.at(other,node);
                        double lateral=(arm.x()*station.rightX()+arm.z()*station.rightZ())*(forward?1:-1);
                        int side=Math.abs(lateral)<.01||other.edge().alignment().equals(road.edge().alignment())?0:lateral<0?-1:1;
                        branches.add(side==0&&branches.stream().noneMatch(b->b.side()==0)?GuideSigns.THROUGH:new GuideSigns.Branch("arm:"+(first?other.edge().startPort():other.edge().endPort()),side,side==0?GuideSigns.Form.THROUGH:GuideSigns.Form.DIRECT,""));
                    }
                    return gantry.withRoutes(branches);
                }
            }
            var next=arms.stream().filter(id->!seen.contains(id)).toList();
            if(arms.size()!=2||next.size()!=1){
                // Continue past a street junction only on the same through alignment and a permitted movement.
                if(hub==null)break;
                var alignment=road.edge().alignment();
                next=next.stream().filter(id->{
                    var s=index.get(id).segment();var outgoing=s.start().id().equals(node.id())?s.edge().startPort():s.edge().endPort();
                    return s.edge().alignment().equals(alignment)&&hub.turns().stream().anyMatch(t->t.enabled()&&t.key().from().equals(port)&&t.key().to().equals(outgoing));
                }).toList();
                if(next.size()!=1)break;
            }
            road=index.get(next.get(0)).segment();forward=road.start().id().equals(node.id());at=forward?0:road.ribbon().length();
        }
        return gantry.withBranches(0);
    }
    private RoadGuides(){}
}
