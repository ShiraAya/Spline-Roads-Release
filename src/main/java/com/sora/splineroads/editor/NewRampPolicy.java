package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;

/** Temporary creation constraint. Saved geometry, repairs and history replay retain their original sections. */
public final class NewRampPolicy {
    public static final String REASON="道路含人行道或非机动车道，暂不能单独新建匝道";

    public static boolean restricted(CrossSection section){
        return TrafficSignals.slowPath(section);
    }

    static void requireInterchange(net.minecraft.nbt.CompoundTag request,Iterable<RoadGraph.Segment> roads){
        for(var road:roads){
            if(!restricted(road.edge().profile()))continue;
            if(road.edge().laneConnector())throw new IllegalArgumentException(REASON);
            var piece=road.edge().interchange();
            if(!request.contains("Style")||!InterchangeLayout.Style.valueOf(request.getString("Style")).supportsSlowRoads(request.getBoolean("Place"))
                    ||piece!=null&&!piece.style().name().equals(request.getString("Style")))
                throw new IllegalArgumentException(InterchangeLayout.SLOW_ROAD_HINT);
        }
    }

    static void require(CrossSection section){
        if(restricted(section))throw new IllegalArgumentException(REASON);
    }

    static void requireRoads(Iterable<RoadGraph.Segment> roads){
        for(var road:roads)require(road.edge().profile());
    }

    static void requirePicks(RoadGraph graph,LaneJunctions.Choice... picks){
        for(var pick:picks)if(pick!=null){
            var host=graph.segment(pick.road());
            if(host!=null)require(host.edge().profile());
        }
    }

    static void requireAccess(RoadGraph graph,CrossSection drawn,net.minecraft.nbt.CompoundTag request){
        if(drawn.roadClass()!=CrossSection.RoadClass.RAMP)return;
        require(drawn);
        for(var key:java.util.List.of("Host","Target")){
            var host=graph.segment(request.getUUID(key));
            if(host!=null)require(host.edge().profile());
        }
    }

    private static boolean host(TerminalSpec terminal,RoadGraph.Edge edge){
        // A continuation may carry only the node. Other terminals can be
        // re-resolved on another work section of the same authored road.
        if(terminal.kind()==TerminalKind.FREE_NODE)
            return edge.start().equals(terminal.snapNodeId())||edge.end().equals(terminal.snapNodeId());
        return edge.id().equals(terminal.hostRoadId())||edge.alignment().equals(terminal.hostAlignmentId());
    }

    public static void requireDraft(RoadGraph graph,FreeRampDraft draft){
        for(var edge:graph.edges())
            if(edge.freeRamp()!=null&&edge.alignment().equals(draft.alignmentId()))return;
        require(draft.profile());
        for(var edge:graph.edges())
            if(host(draft.startTerminal(),edge)||host(draft.endTerminal(),edge))require(edge.profile());
    }

    static void requireCopy(Iterable<RoadGraph.Segment> roads){
        for(var road:roads){
            var edge=road.edge();
            if(edge.interchange()!=null||edge.profile().roadClass()==CrossSection.RoadClass.RAMP)require(edge.profile());
        }
    }

    private NewRampPolicy(){}
}
