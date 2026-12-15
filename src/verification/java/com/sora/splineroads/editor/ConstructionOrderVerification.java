package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Replay the native two-junction retrofit without publishing future ramp pieces. */
final class ConstructionOrderVerification {
    private static final UUID OWNER=new UUID(0,61209);
    private record Fixture(List<RoadGraph.Segment> sources,List<RoadGraph.Segment> context,ExistingDiamondLayout.Result plan){}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,RoadGraph.Structure structure,UUID alignment){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure).withAlignment(alignment));
    }
    private static RoadGraph.Segment pick(List<RoadGraph.Segment> roads,double x){
        return roads.stream().filter(s->s.start().position().x()<=x&&s.end().position().x()>=x).findFirst().orElseThrow();
    }
    private static Fixture fixture(boolean positive){
        var center=new Point3(1794.5,-60,500.5);
        var profile=StandardSections.divided(8,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,0,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,0,0)));
        var lower=road(a,b,profile,RoadGraph.Structure.GROUND,UUID.randomUUID());
        var split=RoadJunctions.splitAtMeters(lower,380,620);var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
        for(int i=0;i<2;i++){var old=split.get(i).end();nodes.put(old.id(),new RoadGraph.Node(old.id(),old.position(),old.rules(),old.socket(),old.signals(),false));}
        var ground=new ArrayList<RoadGraph.Segment>();
        for(var s:split)ground.addAll(RoadJunctions.workSections(new RoadGraph.Segment(nodes.getOrDefault(s.start().id(),s.start()),nodes.getOrDefault(s.end().id(),s.end()),s.edge()),64));
        var cross=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var transverse=new ArrayList<RoadGraph.Segment>();
        for(var node:nodes.values()){
            var alignment=UUID.randomUUID();
            for(int side:new int[]{-1,1}){
                var far=new RoadGraph.Node(UUID.randomUUID(),node.position().add(new Point3(0,0,side*100)));
                transverse.add(road(side<0?far:node,side<0?node:far,cross,RoadGraph.Structure.GROUND,alignment));
            }
        }
        var upperProfile=StandardSections.divided(4,CrossSection.RoadClass.HIGHWAY,"rail").withLighting(StreetLights.Config.OFF);
        var high=RoadJunctions.workSections(road(new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,10,0))),
                new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,10,0))),upperProfile,RoadGraph.Structure.ELEVATED,UUID.randomUUID()),64);
        var first=pick(high,center.x()+(positive?20:-20));var second=pick(ground,center.x()+(positive?20:-20));
        var sources=new ArrayList<RoadGraph.Segment>();sources.add(first);high.stream().filter(s->s!=first).forEach(sources::add);
        sources.add(second);ground.stream().filter(s->s!=second).forEach(sources::add);
        var context=new ArrayList<>(sources);context.addAll(transverse);
        return new Fixture(sources,context,ExistingDiamondLayout.place(sources,context,first,second,OWNER,600));
    }
    private static SpatialRoads.Geometry pavement(RoadGraph.Segment road){
        var path=road.ribbon();var edge=road.edge();
        var decks=edge.form()==null||!edge.form().classic()&&edge.surfaceForm().faces().isEmpty()
                ?RoadEnvelope.decks(path,edge.profile(),edge.clearance()):edge.surfaceForm().decks(road.start().position(),edge.clearance(),path,edge.profile());
        return new SpatialRoads.Geometry(road,road,path,decks,Set.of(),Set.of(),List.of(),List.of(),Map.of());
    }
    /** Use the production socket/continuous-mouth classifier. Fixtures and
     * terrain are covered by the native job; this isolates its pavement failure. */
    @SuppressWarnings("unchecked")
    private static Set<Integer> shared(SpatialRoads.Geometry branch,SpatialRoads.Geometry host,SpatialRoads.Neighbors near){
        try{
            var method=SpatialRoads.class.getDeclaredMethod("shared",SpatialRoads.Geometry.class,SpatialRoads.Geometry.class,List.class,List.class,SpatialRoads.Neighbors.class);
            method.setAccessible(true);return (Set<Integer>)method.invoke(null,branch,host,branch.decks(),host.decks(),near);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static int conflicts(List<RoadGraph.Segment> ordered,List<RoadGraph.Segment> preserved,UUID upper){
        var installed=new ArrayList<SpatialRoads.Geometry>();preserved.forEach(s->installed.add(pavement(s)));int failures=0;var bits=new BitSet();
        for(var road:ordered){
            var branch=pavement(road);installed.add(branch);
            if(!road.edge().laneConnector())continue;
            SpatialRoads.Neighbors near=node->installed.stream().filter(g->g.segment().start().id().equals(node)||g.segment().end().id().equals(node)).toList();
            for(var host:installed){
                if(!host.segment().edge().alignment().equals(upper))continue;
                var allowed=shared(branch,host,near);var mouth=RoadJunctions.localOverlap(road,host.segment());var index=new ClearanceCandidates(host.decks());
                for(var face:branch.decks()){
                    index.collect(face,bits);
                    for(int j=bits.nextSetBit(0);j>=0;j=bits.nextSetBit(j+1)){
                        var other=host.decks().get(j);if(RoadEnvelope.check(face,other)==null)continue;
                        if(allowed.contains(face.strip())&&RoadEnvelope.coplanarOverlap(face,other))continue;
                        if(!mouth.allows(face,other,RoadEnvelope.overlap(face,other)))failures++;
                    }
                }
            }
        }
        return failures;
    }
    private static RoadGraph.Node socket(RoadGraph.Node node,RoadGraph.Node host,UUID first,UUID second){
        return new RoadGraph.Node(node.id(),node.position(),node.rules(),new RoadGraph.LaneSocket(host.id(),"lane_0",first,second,1),node.signals(),node.curveCut());
    }
    /** A valid host dependency DAG can require an interior section before the
     * opposite mouth: H -> A0; A[mid] -> B0; B0 -> A[last]. No geometry approval
     * is implied by this topology-only scheduler regression. */
    private static int nestedHosts(int count){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var a=UUID.randomUUID();var b=UUID.randomUUID();var nodes=new ArrayList<RoadGraph.Node>();
        for(int i=0;i<=count;i++)nodes.add(new RoadGraph.Node(UUID.randomUUID(),new Point3(i*10,0,0),Map.of(),null,TrafficSignals.NONE,i>0&&i<count));
        var arms=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<count;i++)arms.add(road(nodes.get(i),nodes.get(i+1),profile,RoadGraph.Structure.GROUND,a));
        var h=road(new RoadGraph.Node(UUID.randomUUID(),new Point3(-10,0,0)),new RoadGraph.Node(UUID.randomUUID(),new Point3(0,0,-2)),CrossSection.TWO_LANE,RoadGraph.Structure.GROUND,UUID.randomUUID());
        var b0=road(new RoadGraph.Node(UUID.randomUUID(),new Point3(20,0,2)),
                new RoadGraph.Node(UUID.randomUUID(),new Point3(30,0,2),Map.of(),null,TrafficSignals.NONE,true),profile,RoadGraph.Structure.GROUND,b);
        var b1=road(b0.end(),new RoadGraph.Node(UUID.randomUUID(),new Point3(40,0,2)),profile,RoadGraph.Structure.GROUND,b);
        var first=arms.get(0);var last=arms.get(count-1);var middle=arms.get(count/2);
        first=new RoadGraph.Segment(socket(first.start(),h.end(),h.edge().endPort(),h.edge().endPort()),first.end(),first.edge());
        last=new RoadGraph.Segment(last.start(),socket(last.end(),b1.start(),b0.edge().endPort(),b1.edge().startPort()),last.edge());
        b0=new RoadGraph.Segment(socket(b0.start(),middle.end(),middle.edge().endPort(),arms.get(count/2+1).edge().startPort()),b0.end(),b0.edge());
        arms.set(0,first);arms.set(count-1,last);arms.add(b0);arms.add(b1);arms.add(h);
        int checks=0;
        for(boolean reverse:List.of(false,true)){
            var input=new ArrayList<>(arms);if(reverse)Collections.reverse(input);var ordered=ConstructionOrder.hostOrder(input);
            if(ordered.size()!=count+3)throw new AssertionError("nested host ordering lost a work section");checks++;
            if(ordered.indexOf(h)>ordered.indexOf(first)||ordered.indexOf(middle)>ordered.indexOf(b0)||ordered.indexOf(b0)>ordered.indexOf(last))
                throw new AssertionError("nested host order bypassed an actual port dependency");checks++;
        }
        return checks;
    }
    static int run(){
        int checks=nestedHosts(3)+nestedHosts(5);
        for(boolean positive:List.of(false,true)){
            var fixture=fixture(positive);var source=new HashMap<UUID,RoadGraph.Segment>();fixture.sources().forEach(s->source.put(s.edge().id(),s));
            var changed=new HashSet<>(source.keySet());var after=new ArrayList<RoadGraph.Segment>();
            for(var road:fixture.plan().roads())if(road.equals(source.get(road.edge().id())))changed.remove(road.edge().id());else after.add(road);
            var preserved=fixture.context().stream().filter(s->!changed.contains(s.edge().id())).toList();
            if(changed.size()!=13||after.size()!=33)throw new AssertionError("native two-junction retrofit no longer has its 13/33 staged fixture");checks++;
            if(conflicts(after,preserved,fixture.plan().upper())==0)throw new AssertionError("ordinary ramp regression no longer reproduces the missing upper socket");checks++;
            if(conflicts(ConstructionOrder.hostOrder(after),preserved,fixture.plan().upper())!=0)throw new AssertionError("ordinary ramp reached its upper mouth before the real terminal section");checks++;
            var anchor=after.stream().filter(s->s.edge().laneConnector()&&(s.start().socket()!=null||s.end().socket()!=null)).findFirst().orElseThrow();
            var far=after.stream().filter(s->s.edge().alignment().equals(anchor.edge().alignment()))
                    .filter(s->!s.start().id().equals(anchor.start().id())&&!s.start().id().equals(anchor.end().id())&&!s.end().id().equals(anchor.start().id())&&!s.end().id().equals(anchor.end().id())).findFirst().orElseThrow();
            if(ConstructionOrder.hostOrder(List.of(anchor,far)).size()!=2)throw new AssertionError("ordinary ramp subset requires an unchanged intermediate section");checks++;
        }
        return checks;
    }
    private ConstructionOrderVerification(){}
}
