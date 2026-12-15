package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;

/** A direction change is one normal preview/commit/history transaction. */
final class TrafficDirectionEdit {
    static EditHistory.Change plan(ServerPlayer player,GraphStorage store,ListTag selected){
        if(selected.isEmpty())throw new IllegalArgumentException("请先选择单向道路");
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var after=new ArrayList<RoadGraph.Segment>();
        for(var value:selected){
            var row=(CompoundTag)value;var road=store.graph.segment(row.getUUID("Id"));
            if(road==null||store.graph.versionOf(road.edge().id())!=row.getLong("Version"))throw new IllegalArgumentException("选中路段已变化，请重新选择");
            EditorServer.requireOwner(player,road);
            if(road.edge().freeRamp()!=null)throw new IllegalArgumentException("请分别选择普通单向道路与自由匝道");
            if(road.edge().interchange()!=null||road.edge().toll()!=null)throw new IllegalArgumentException("立交模板和收费站的行驶方向由工程设计确定");
            if(before.putIfAbsent(road.edge().id(),road)==null)after.add(TrafficDirections.reverse(road));
        }
        return FreeRampPlanner.follow(store.graph,new EditHistory.Change(UUID.randomUUID(),List.copyOf(before.values()),after));
    }
    private TrafficDirectionEdit(){}
}
