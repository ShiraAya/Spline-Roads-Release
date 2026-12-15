package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Refit only cycle-carrying alignments touched by this edit, across all their construction pieces. */
final class CyclePassagePlanner {
    private static boolean host(RoadGraph.Segment road){
        var e=road.edge();
        return !e.laneConnector()&&e.profile().roadClass()==CrossSection.RoadClass.ORDINARY&&e.toll()==null&&e.rail().sources().isEmpty()
            &&(e.structure()==RoadGraph.Structure.GROUND||e.structure()==RoadGraph.Structure.AUTO||e.structure()==RoadGraph.Structure.ELEVATED)
            &&e.profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE);
    }
    private static boolean ramp(RoadGraph.Segment road){return CycleUnderpass.requiresSeparation(road);}
    private record BandRange(CrossSection.Band band,double left,double right){}
    private static BandRange band(CrossSection profile,String id){
        double left=-profile.width()/2;
        for(var band:profile.bands()){
            double right=left+band.width();if(band.id().equals(id))return new BandRange(band,left,right);left=right;
        }
        throw new IllegalArgumentException("相连道路缺少非机动车道 "+id);
    }
    private static List<CrossSection.Band> throughBands(CrossSection profile){
        return profile.bands().stream().filter(b->!b.id().startsWith(RampSections.SIDE_BUFFER_PREFIX))
                .filter(b->b.kind()!=CrossSection.Kind.MOTOR||!b.id().startsWith(RampSections.ADDED_PREFIX)).toList();
    }
    private static boolean continuous(RoadGraph.Segment before,RoadGraph.Segment after,CycleUnderpass.PlanningGeometry geometry){
        if(!before.end().id().equals(after.start().id())||!before.edge().alignment().equals(after.edge().alignment())||
                !throughBands(before.edge().profile()).equals(throughBands(after.edge().profile())))return false;
        var a=geometry.plain(before);var b=geometry.plain(after);
        for(var lane:before.edge().profile().bands())if(lane.kind()==CrossSection.Kind.CYCLE){
            var first=band(before.edge().profile(),lane.id());var second=band(after.edge().profile(),lane.id());
            var end=a.band(a.station(a.length()),(first.left()+first.right())/2);
            var start=b.band(b.station(0),(second.left()+second.right())/2);
            var liftA=new Point3(0,first.band().height(),0);var liftB=new Point3(0,second.band().height(),0);
            if(end.at(first.left()).add(liftA).distance(start.at(second.left()).add(liftB))>1e-5||
                    end.at(first.right()).add(liftA).distance(start.at(second.right()).add(liftB))>1e-5)return false;
        }
        return true;
    }
    /** A changed motor-band list is not an endpoint of an otherwise continuous cycle track. */
    private static List<List<RoadGraph.Segment>> chains(Collection<RoadGraph.Segment> members,GraphStorage store,
            Set<UUID> removed,Map<UUID,RoadGraph.Segment> candidate,CycleUnderpass.PlanningGeometry geometry){
        var starts=new HashMap<UUID,List<RoadGraph.Segment>>();var ends=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:members){
            starts.computeIfAbsent(road.start().id(),id->new ArrayList<>()).add(road);
            ends.computeIfAbsent(road.end().id(),id->new ArrayList<>()).add(road);
        }
        var next=new HashMap<UUID,RoadGraph.Segment>();var previous=new HashSet<UUID>();
        for(var road:members){
            if(!host(road))continue;var node=road.end().id();
            var following=starts.getOrDefault(node,List.of());
            if(following.size()!=1||ends.getOrDefault(node,List.of()).size()!=1)continue;
            var other=following.get(0);if(!host(other))continue;
            var arms=new HashSet<UUID>();for(var id:store.spatial.incident(node))if(!removed.contains(id))arms.add(id);
            for(var changed:candidate.values())if(changed.start().id().equals(node)||changed.end().id().equals(node))arms.add(changed.edge().id());
            if(arms.size()!=2||!continuous(road,other,geometry))continue;
            next.put(road.edge().id(),other);previous.add(other.edge().id());
        }
        var ordered=new ArrayList<>(members);
        ordered.sort(Comparator.comparing((RoadGraph.Segment s)->previous.contains(s.edge().id())).thenComparing(s->s.edge().id()));
        var result=new ArrayList<List<RoadGraph.Segment>>();var done=new HashSet<UUID>();
        for(var road:ordered){
            if(done.contains(road.edge().id()))continue;var chain=new ArrayList<RoadGraph.Segment>();
            for(var current=road;current!=null&&done.add(current.edge().id());current=next.get(current.edge().id()))chain.add(current);
            result.add(List.copyOf(chain));
        }
        return result;
    }
    private static Collection<RoadGraph.Segment> nearby(GraphStorage store,RoadGraph.Segment road,CycleUnderpass.PlanningGeometry geometry){
        // Adjacent stations repeatedly hit the same fitted road. Its immutable face list
        // can contain thousands of triangles, so deduplicate by the index key.
        var result=new LinkedHashMap<UUID,RoadGraph.Segment>();var path=geometry.actual(road).stations();double pad=road.edge().profile().width()/2+2;
        for(int i=1;i<path.size();i++){
            var a=path.get(i-1).center();var b=path.get(i).center();
            for(var g:store.spatial.query(Math.min(a.x(),b.x())-pad,Math.min(a.z(),b.z())-pad,Math.max(a.x(),b.x())+pad,Math.max(a.z(),b.z())+pad))result.putIfAbsent(g.segment().edge().id(),g.segment());
        }
        return result.values();
    }
    static EditHistory.Change plan(GraphStorage store,EditHistory.Change change){
        return plan(store,change,List.of(),List.of());
    }
    /** A staged edit still plans a continuous bicycle route. Unbuilt candidate
     * sections supply its geometry and obstacles, but remain read-only: this
     * step can publish only its own sections and already installed neighbours. */
    static EditHistory.Change plan(GraphStorage store,EditHistory.Change change,Collection<RoadGraph.Segment> route,
            Collection<RoadGraph.Segment> pendingRemoval){
        var geometry=store.inspectionGeometry!=null?store.inspectionGeometry:new CycleUnderpass.PlanningGeometry();
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();var affected=new TreeSet<UUID>();
        for(var s:change.before())before.put(s.edge().id(),s);
        for(var s:change.after())after.put(s.edge().id(),s);
        var removed=new HashSet<UUID>(before.keySet());for(var s:pendingRemoval)removed.add(s.edge().id());
        var candidate=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var s:route)candidate.put(s.edge().id(),s);
        // Newly installed construction sections may have resolved structures or
        // a previous step's cycle floor. Prefer that authoritative current copy.
        for(var id:List.copyOf(candidate.keySet()))if(!removed.contains(id)){
            var installed=store.graph.segment(id);if(installed!=null)candidate.put(id,installed);
        }
        candidate.putAll(after);
        for(var group:List.of(change.before(),change.after()))for(var s:group){
            if(host(s)||!s.edge().cycleSpans().isEmpty())affected.add(s.edge().alignment());
            if(ramp(s)||RailCrossings.railway(s))for(var near:nearby(store,s,geometry))if(host(near))affected.add(near.edge().alignment());
        }
        if(affected.isEmpty())return change;
        var obstacles=candidate.values().stream().filter(s->ramp(s)||RailCrossings.railway(s)).toList();
        for(var alignment:affected){
            var members=new TreeMap<UUID,RoadGraph.Segment>();
            for(var id:store.spatial.alignment(alignment))if(!removed.contains(id))members.put(id,store.graph.segment(id));
            for(var s:candidate.values())if(s.edge().alignment().equals(alignment))members.put(s.edge().id(),s);
            for(var chain:chains(members.values(),store,removed,candidate,geometry)){
                var s=chain.get(0);
                var local=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var obstacle:obstacles)local.put(obstacle.edge().id(),obstacle);
                if(host(s))for(var part:chain)for(var peer:nearby(store,part,geometry))
                    if(!removed.contains(peer.edge().id())&&(ramp(peer)||RailCrossings.railway(peer)))local.putIfAbsent(peer.edge().id(),peer);
                var planned=host(s)?fit(chain,local.values(),geometry):Map.<UUID,List<CycleUnderpass.Span>>of();
                for(var part:chain){
                    if(!after.containsKey(part.edge().id())&&(removed.contains(part.edge().id())||store.graph.segment(part.edge().id())==null))continue;
                    var e=part.edge().withCycleSpans(planned.getOrDefault(part.edge().id(),List.of()));
                    if(e==part.edge())continue;
                    if(!after.containsKey(e.id()))before.put(e.id(),part);
                    after.put(e.id(),new RoadGraph.Segment(part.start(),part.end(),e));
                }
            }
        }
        return new EditHistory.Change(change.id(),List.copyOf(before.values()),List.copyOf(after.values()),change.previous(),change.next(),change.shared());
    }
    private static Map<UUID,List<CycleUnderpass.Span>> fit(List<RoadGraph.Segment> chain,Collection<RoadGraph.Segment> near,CycleUnderpass.PlanningGeometry geometry){
        return CycleUnderpass.plan(chain,near.stream().filter(CyclePassagePlanner::ramp).toList(),near.stream().filter(RailCrossings::railway).toList(),geometry);
    }
    private CyclePassagePlanner(){}
}
