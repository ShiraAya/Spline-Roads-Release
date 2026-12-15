package com.sora.splineroads.graph;

import java.util.*;

/** Repaint a saved turning group after editing lane connections. Keep the existing road and socket identities. */
public final class ClassicTurnPaint {
    /** Rebuild a selected group's saved surfaces and fittings using the live arms and existing sockets. */
    public static List<RoadGraph.Segment> rebuild(RoadGraph.Node node,List<RoadGraph.Segment> group,
            SlipTurns.Ground ground){
        return rebuild(node,group,ground,id->List.of());
    }
    public static List<RoadGraph.Segment> rebuild(RoadGraph.Node node,List<RoadGraph.Segment> group,SlipTurns.Ground ground,
            java.util.function.Function<UUID,List<RoadGraph.Segment>> neighbors){
        var connectors=group.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).toList();
        var incident=new LinkedHashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:group)if(road.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM){
            incident.computeIfAbsent(road.start().id(),k->new ArrayList<>()).add(road);
            incident.computeIfAbsent(road.end().id(),k->new ArrayList<>()).add(road);
        }
        var arms=incident.getOrDefault(node.id(),List.of());
        var hub=RoadJunctions.turningHub(node,arms);
        if(hub==null||connectors.isEmpty()||node.oneSide())throw new IllegalArgumentException("请选择已建成的独立转向路口");
        var chains=arms.stream().map(s->SlipTurns.chain(RoadJunctions.Arm.at(s,node),0,
                id->incident.getOrDefault(id,List.of()))).toList();
        var route=NativeTurn.connectorSections(chains,connectors).entrySet().iterator().next();
        var sections=route.getValue();var first=sections.get(0);
        int exit=NativeTurn.approachIndex(chains,sections.get(sections.size()-1).end().socket().hostNode());
        var choice=new SlipTurns.Choice(arms.get(route.getKey()).edge().id(),arms.get(exit).edge().id(),"");
        return NativeTurn.plan(hub,chains,choice,first.edge().profile().id().endsWith("_left"),first.edge().owner(),ground,connectors,neighbors);
    }
    public static List<RoadGraph.Segment> restore(RoadGraph.Node node,List<RoadGraph.Segment> group){
        var arms=new HashMap<UUID,List<RoadGraph.Segment>>();var turns=new ArrayList<RoadGraph.Segment>();
        for(var road:group){
            if(road.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN){turns.add(road);continue;}
            for(var end:List.of(road.start(),road.end()))arms.computeIfAbsent(end.id(),k->new ArrayList<>()).add(road);
        }
        var chains=arms.getOrDefault(node.id(),List.of()).stream().map(s->SlipTurns.chain(RoadJunctions.Arm.at(s,node),0,
                id->arms.getOrDefault(id,List.of()))).toList();
        if(chains.size()<3||turns.isEmpty())throw new IllegalArgumentException("请选择已建成的独立转向路口");
        var rules=new HashMap<>(node.rules());var prior=new HashMap<RoadGraph.TurnKey,Boolean>();
        for(var route:NativeTurn.connectorSections(chains,turns).entrySet()){
            var parts=route.getValue();var socket=parts.get(parts.size()-1).end().socket();
            var from=TrafficSignals.port(chains.get(route.getKey()).get(0));
            var to=TrafficSignals.port(chains.get(NativeTurn.approachIndex(chains,socket.hostNode())).get(0));
            rules.entrySet().removeIf(e->!e.getValue()&&NativeTurn.redirects(e.getKey(),from,to,socket.lane()));
            prior.putAll(parts.get(0).edge().form().priorRules());
        }
        prior.forEach(rules::putIfAbsent);
        var center=new RoadGraph.Node(node.id(),node.position(),rules,node.socket(),node.signals(),node.curveCut(),node.oneSide(),node.mainPort(),node.furniture());
        return group.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM).map(s->new RoadGraph.Segment(
                s.start().id().equals(node.id())?center:s.start(),s.end().id().equals(node.id())?center:s.end(),s.edge().withForm(null))).toList();
    }
    private ClassicTurnPaint(){}
}
