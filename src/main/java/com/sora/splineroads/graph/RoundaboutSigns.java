package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Trace actual lane-to-lane movements around one authored ring, starting at the posted approach. */
public final class RoundaboutSigns {
    public record Exit(RoadJunctions.Arm arm,Point3 radial){}
    public record Diagram(Point3 entry,boolean clockwise,List<Exit> exits){}
    private record Travel(RoadJunctions.Arm departure,String lane){}
    private final UUID alignment;
    private final Point3 center;
    private final Map<UUID,List<RoadJunctions.Arm>> arms;
    private final Function<UUID,RoadJunctions.Hub> hubs;

    public RoundaboutSigns(List<RoadGraph.Segment> ring,Map<UUID,List<RoadJunctions.Arm>> arms,Function<UUID,RoadJunctions.Hub> hubs){
        alignment=ring.get(0).edge().alignment();
        center=Roundabouts.center(ring);
        this.arms=arms;this.hubs=hubs;
    }
    private boolean ring(RoadJunctions.Arm arm){
        return alignment.equals(arm.segment().edge().alignment())&&Roundabouts.ring(arm.segment().edge().profile());
    }
    private static RoadGraph.Node at(RoadJunctions.Arm arm){return arm.starts()?arm.segment().start():arm.segment().end();}
    private Point3 radial(RoadJunctions.Arm arm){
        var p=at(arm).position().sub(center);double d=Math.hypot(p.x(),p.z());
        return new Point3(p.x()/d,0,p.z()/d);
    }
    // At a shared mouth use the distinct outgoing tangents; a single spoke is located by its ring port.
    private Point3 bearing(RoadJunctions.Arm arm,List<RoadJunctions.Arm> local){
        if(local.stream().filter(a->!ring(a)).limit(2).count()>1)return new Point3(arm.x(),0,arm.z());
        return radial(arm);
    }
    private static double progress(Point3 entry,Point3 exit,boolean clockwise){
        double angle=Math.atan2(entry.x()*exit.z()-entry.z()*exit.x(),entry.x()*exit.x()+entry.z()*exit.z());
        double travel=clockwise?angle:-angle;
        return travel<=1e-8?travel+2*Math.PI:travel;
    }
    private static boolean accepts(RoadJunctions.Arm arm,String lane){
        var flow=arm.starts()?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
        return arm.segment().edge().profile().bands().stream().anyMatch(b->b.id().equals(lane)&&b.direction().permits(flow));
    }
    private static boolean canCross(RoadPaint.Pattern pattern,boolean towardRight){
        var lines=pattern.strokes;
        return lines.get(lines.size()==1||towardRight?0:1)!=RoadPaint.Stroke.SOLID;
    }
    private boolean crossable(RoadJunctions.Arm arm,CrossSection.Band from,CrossSection.Band to,boolean towardRight){
        var road=arm.segment();var e=road.edge();
        if(from.direction()!=to.direction()||!e.tapers().isEmpty())return false;
        String key=from.id().compareTo(to.id())<0?from.id()+"/"+to.id():to.id()+"/"+from.id();
        var marked=e.profile().markings().get(key);
        // Only the straight travel interval between the two junction mouths allows a lane change.
        var a=hubs.apply(road.start().id());var b=hubs.apply(road.end().id());
        double lo=e.paintPhase()+(a==null?0:a.cuts().getOrDefault(e.id(),0d));
        double hi=e.paintPhase()+arm.ribbon().length()-(b==null?0:b.cuts().getOrDefault(e.id(),0d));
        if(hi<=lo+1e-6)return false;
        if(marked==null)return true; // The native ring marks same-direction lanes with a dashed divider.
        double cursor=lo;
        for(var range:marked.ranges()){
            if(range.to()<=cursor||range.from()>=hi)continue;
            if(range.from()>cursor&&canCross(marked.pattern(),towardRight))return true;
            if(canCross(range.pattern(),towardRight))return true;
            cursor=Math.min(hi,range.to());
        }
        return cursor<hi&&canCross(marked.pattern(),towardRight);
    }
    private Set<String> arrivalLanes(Travel state){
        var arm=state.departure();var bands=arm.segment().edge().profile().bands();
        var lanes=new HashSet<String>();lanes.add(state.lane());
        for(int i=0;i<bands.size();i++)if(bands.get(i).id().equals(state.lane())){
            for(int step:new int[]{-1,1})for(int j=i;j+step>=0&&j+step<bands.size();j+=step){
                var next=bands.get(j+step);
                if(!crossable(arm,bands.get(j),next,step>0))break;
                lanes.add(next.id());
            }
            break;
        }
        return lanes;
    }
    private static RoadJunctions.Arm port(List<RoadJunctions.Arm> arms,UUID port){
        for(var arm:arms)if(TrafficSignals.port(arm).equals(port))return arm;
        return null;
    }
    public Diagram from(RoadJunctions.Arm entry){
        var entryPort=TrafficSignals.port(entry);
        var node=at(entry);var start=hubs.apply(node.id());if(start==null||ring(entry))return null;
        var queue=new ArrayDeque<Travel>();
        for(var turn:start.turns())if(turn.key().from().equals(entryPort)){
            var arm=port(arms.get(node.id()),turn.key().to());
            if(arm!=null&&ring(arm))queue.add(new Travel(arm,turn.key().target()));
        }
        if(queue.isEmpty())return null;
        var first=queue.element().departure();
        boolean clockwise=Roundabouts.left(first.segment().edge().profile())==first.starts();
        // Stable port and lane identities also terminate a second lap when another lane becomes reachable.
        var visited=new HashMap<UUID,Set<String>>();var exits=new LinkedHashMap<UUID,Exit>();
        while(!queue.isEmpty()){
            var state=queue.remove();var from=state.departure();var segment=from.segment();
            if(!visited.computeIfAbsent(TrafficSignals.port(from),k->new HashSet<>()).add(state.lane()))continue;
            var next=from.starts()?segment.end():segment.start();var local=arms.get(next.id());
            var arrival=from.starts()?segment.edge().endPort():segment.edge().startPort();
            var reachable=arrivalLanes(state);var hub=hubs.apply(next.id());
            if(hub==null){
                if(local.size()==2)for(var arm:local)if(!arm.segment().edge().id().equals(segment.edge().id())&&ring(arm))
                    for(var lane:reachable)if(accepts(arm,lane))queue.add(new Travel(arm,lane));
                continue;
            }
            for(var turn:hub.turns()){
                var key=turn.key();if(!key.from().equals(arrival)||!reachable.contains(key.lane()))continue;
                var arm=port(local,key.to());if(arm==null||arm.segment().edge().id().equals(segment.edge().id()))continue;
                if(ring(arm))queue.add(new Travel(arm,key.target()));
                // A full lap can legally return to the inbound arm. Its port already has the entry stem.
                else if(!key.to().equals(entryPort)&&!Roundabouts.ring(arm.segment().edge().profile()))exits.putIfAbsent(key.to(),new Exit(arm,bearing(arm,local)));
            }
        }
        var origin=radial(entry);
        // Reaching another lane on a later lap must not reorder the physical exits on the sign.
        var ordered=exits.values().stream().sorted(Comparator
                .comparingDouble((Exit exit)->progress(origin,radial(exit.arm()),clockwise))
                .thenComparingDouble(exit->progress(origin,exit.radial(),clockwise))).toList();
        return new Diagram(bearing(entry,arms.get(node.id())),clockwise,ordered);
    }
}
