package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;

/** Recreate the four-lane dead end and its already-built outer branch in a copy of the seed world. */
public final class UltraEndpointFixture {
    public static final Point3 CAP=new Point3(-96,-60,112);
    public static final Point3 INNER=CAP.add(new Point3(0,0,2)), OUTER=CAP.add(new Point3(0,0,6));
    public static final Point3 END=CAP.add(new Point3(50,0,-24));
    public record Site(UUID host,UUID node,UUID outer,UUID crossroad){}
    public static Site install(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        if(level.getSeed()!=22||store.graph.edges().size()!=8)throw new IllegalStateException("Use a fresh copy of the SR-Ultra seed");
        var a=new RoadGraph.Node(UUID.randomUUID(),CAP.add(new Point3(-60,0,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),CAP);
        var line=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),
                line.out(),line.in(),StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow"),5,RoadGraph.Structure.GROUND));
        var c=new RoadGraph.Node(UUID.randomUUID(),END.add(new Point3(0,0,-28)));
        var d=new RoadGraph.Node(UUID.randomUUID(),END.add(new Point3(0,0,28)));
        var cross=RoadCurve.line(c.position(),d.position());
        var target=new RoadGraph.Segment(c,d,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),c.id(),d.id(),
                cross.out(),cross.in(),StandardSections.divided(2,CrossSection.RoadClass.ORDINARY,"yellow"),5,RoadGraph.Structure.GROUND));
        DiamondFeedbackFixture.build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road,target)));
        var outer=new TerminalSpec(TerminalKind.FREE_NODE,road.edge().id(),road.edge().alignment(),60,"lane_3",1,
                TaperMode.AUXILIARY,32,14,OUTER,b.id());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow();
        var draft=new FreeRampDraft(UUID.randomUUID(),outer,TerminalSpec.free(CAP.add(new Point3(50,0,40))),
                List.of(),profile,RoadGraph.Structure.GROUND,5,true,false);
        var plan=FreeRampPlanner.plan(store.graph,player.getUUID(),draft);
        DiamondFeedbackFixture.build(player,plan.change());
        return new Site(road.edge().id(),b.id(),draft.alignmentId(),target.edge().id());
    }
    public static String verify(ServerPlayer player,Site site,UUID alignment){
        var store=GraphStorage.in(player.serverLevel());var graph=store.graph;
        var host=graph.segment(site.host());var ids=new HashSet<UUID>();var lanes=new HashSet<String>();
        FreeRampDraft saved=null;int pieces=0;RoadGraph.Node junction=null;
        for(var edge:graph.edges()){
            if(!edge.alignment().equals(alignment)&&!edge.alignment().equals(site.outer()))continue;
            if(store.spatial.get(edge.id())==null)throw new IllegalStateException("Missing spatial entry "+edge.id());
            if(edge.alignment().equals(alignment)){saved=edge.freeRamp();pieces++;}
            var road=graph.segment(edge.id());
            if(edge.alignment().equals(alignment)&&road.end().oneSide())junction=road.end();
            for(var end:List.of(road.start(),road.end())){
                if(!LaneJunctions.attached(end,host))continue;
                boolean inner=edge.alignment().equals(alignment);
                if(!LaneJunctions.sitsOnLane(end,host)||end.position().distance(inner?INNER:OUTER)>1e-5
                        ||!end.socket().lane().equals(inner?"lane_2":"lane_3"))
                    throw new IllegalStateException("Incorrect endpoint "+end);
                ids.add(edge.alignment());lanes.add(end.socket().lane());
            }
        }
        if(saved==null||!ids.equals(Set.of(alignment,site.outer()))||lanes.size()!=2)throw new IllegalStateException("Missing paired sockets");
        if(saved.endTerminal().kind()!=TerminalKind.SURFACE_JUNCTION||junction==null||junction.socket()!=null
                ||junction.position().distance(END)>.5)throw new IllegalStateException("Missing surface junction");
        var hub=junction.id();
        if(graph.edges().stream().filter(e->e.start().equals(hub)||e.end().equals(hub)).count()!=3)
            throw new IllegalStateException("Expected three arms at B");
        long revision=graph.revision();
        var duplicate=new FreeRampDraft(UUID.randomUUID(),saved.startTerminal(),saved.endTerminal(),saved.waypoints(),
                saved.profile(),saved.structure(),saved.clearance(),saved.autoElevation(),saved.reverseFlow());
        try{
            FreeRampPlanner.plan(graph,player.getUUID(),duplicate);
            throw new IllegalStateException("Server accepted duplicate lane");
        }catch(IllegalArgumentException expected){
            if(!expected.getMessage().contains("续接")||revision!=graph.revision())throw expected;
            return "serverLanes="+lanes+" newPieces="+pieces+" spatial=ok B=SURFACE_JUNCTION arms=3 revision="+revision+" duplicateRejected="+expected.getMessage();
        }
    }
    private UltraEndpointFixture(){}
}
