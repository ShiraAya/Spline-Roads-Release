package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Walk only the ends of this authored road that can carry a railway approach marking. */
final class RailApproachIndex {
    private record Section(RoadGraph.Segment road,RoadRibbon path,double origin){}
    private static final double REACH=14; // 12 m of solid line plus 1.7 m to the crossing.
    private final Map<UUID,Integer> counts=new HashMap<>();
    private final Map<UUID,Long> versions=new HashMap<>();

    void copyFrom(RailApproachIndex source){
        counts.putAll(source.counts);
        versions.putAll(source.versions);
    }

    long version(UUID alignment){return versions.getOrDefault(alignment,0L);}
    void changed(RoadGraph.Edge edge,boolean added,boolean lastSection,java.util.concurrent.atomic.AtomicLong serial){
        var alignment=edge.alignment();int previous=counts.getOrDefault(alignment,0);
        boolean crossing=!edge.crossings().isEmpty()&&edge.rail().sources().isEmpty();
        if(previous==0&&!crossing){if(lastSection)versions.remove(alignment);return;}
        int count=previous+(crossing?(added?1:-1):0);
        if(count==0)counts.remove(alignment);else counts.put(alignment,count);
        if(lastSection)versions.remove(alignment);else versions.put(alignment,serial.incrementAndGet());
    }
    // Attaching a different road can make a work cut into a junction. Marks owned
    // several short pieces away keep their own ribbon but gain a new approach limit.
    void junctionChanged(SpatialRoads index,Set<UUID> incident,UUID changedAlignment,java.util.concurrent.atomic.AtomicLong serial){
        if(counts.isEmpty()||incident.size()<2)return;
        long stamp=0;
        for(var id:incident){
            var alignment=index.get(id).segment().edge().alignment();
            if(alignment.equals(changedAlignment)||!counts.containsKey(alignment))continue;
            if(stamp==0)stamp=serial.incrementAndGet();
            versions.put(alignment,stamp);
        }
    }
    RailCrossings.Approaches layout(SpatialRoads index,RoadGraph.Segment road,RoadRibbon local){
        if(!counts.containsKey(road.edge().alignment()))return RailCrossings.Approaches.local(road,local);
        var sections=new ArrayDeque<Section>();sections.add(new Section(road,local,0));
        var seen=new HashSet<UUID>();seen.add(road.edge().id());
        extend(index,sections,seen,true);extend(index,sections,seen,false);
        var windows=new ArrayList<RoadPaint.DividerSpan>();
        for(var section:sections)for(var w:section.road.edge().crossings()){
            double a=section.origin+w.from(),b=section.origin+w.to();
            if(a<=local.length()+REACH&&b>=local.stations().get(0).length()-REACH)
                windows.add(new RoadPaint.DividerSpan(a,b));
        }
        if(windows.isEmpty()||sections.size()==1)return RailCrossings.Approaches.local(road,local);
        windows.sort(Comparator.comparingDouble(RoadPaint.DividerSpan::from));
        var merged=new ArrayList<RoadPaint.DividerSpan>();
        for(var w:windows){
            int i=merged.size()-1;
            if(i>=0&&merged.get(i).to()>=w.from()-1e-6){
                var old=merged.get(i);merged.set(i,new RoadPaint.DividerSpan(old.from(),Math.max(old.to(),w.to())));
            }else merged.add(w);
        }
        var rows=new ArrayList<RoadRibbon.Station>();
        for(var section:sections)for(var s:section.path.stations()){
            double d=section.origin+s.length();
            if(!rows.isEmpty()&&d<=rows.get(rows.size()-1).length()+1e-8)continue;
            rows.add(new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),d,s.widthScale(),s.widening(),s.crossGrade()));
        }
        return new RailCrossings.Approaches(new RoadRibbon(rows),List.copyOf(merged));
    }
    private static void extend(SpatialRoads index,Deque<Section> sections,Set<UUID> seen,boolean before){
        double walked=0;
        while(walked<REACH){
            var tail=before?sections.getFirst():sections.getLast();var road=tail.road;
            var edge=road.edge();var node=before?road.start():road.end();
            var incident=index.incident(node.id());
            if(incident.size()!=2||node.socket()!=null||!SpatialRoads.workCut(road,node))return;
            var geom=index.get(edge.id());
            if(geom==null||(before?tail.path.stations().get(0).length()>1e-6:tail.path.length()<geom.ribbon().length()-1e-6))return;
            var nextId=incident.stream().filter(id->!id.equals(edge.id())).findFirst().orElseThrow();
            var mate=index.get(nextId);if(mate==null||!seen.add(nextId))return;
            var next=mate.segment();
            if(!(before?next.end():next.start()).id().equals(node.id())||!next.edge().alignment().equals(edge.alignment())||
                    !next.edge().profile().bands().equals(edge.profile().bands()))return;
            var path=index.ribbon(nextId);
            if(before?path.length()<mate.ribbon().length()-1e-6:path.stations().get(0).length()>1e-6)return;
            var section=new Section(next,path,tail.origin+(before?-mate.ribbon().length():geom.ribbon().length()));
            if(before)sections.addFirst(section);else sections.addLast(section);
            walked+=path.length()-path.stations().get(0).length();
        }
    }
}
