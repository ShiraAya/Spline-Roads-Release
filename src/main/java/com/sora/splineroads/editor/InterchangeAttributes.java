package com.sora.splineroads.editor;

import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.RoadGraph;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** Metadata edits follow one generated alignment, including work sections outside the client view. */
final class InterchangeAttributes {
    static boolean includeSections(GraphStorage store,ListTag selected){
        var seen=new HashSet<UUID>();
        for(var row:selected)seen.add(((CompoundTag)row).getUUID("Id"));
        record GroupAlignment(UUID group,UUID alignment){}
        var visited=new HashSet<GroupAlignment>();
        for(var id:List.copyOf(seen)){
            var road=store.graph.segment(id);
            if(road==null||road.edge().interchange()==null||!visited.add(new GroupAlignment(road.edge().interchange().group(),road.edge().alignment())))continue;
            for(var other:store.spatial.alignment(road.edge().alignment())){
                if(!InterchangeLayout.same(road.edge(),store.graph.segment(other).edge())||!seen.add(other))continue;
                var row=new CompoundTag();row.putUUID("Id",other);row.putLong("Version",store.graph.versionOf(other));
                selected.add(row);
                if(selected.size()>1024)throw new IllegalArgumentException("选中路段超出一次操作预算");
            }
        }
        return !visited.isEmpty();
    }
    private static CrossSection attributes(CrossSection base,CrossSection source){
        return base.withSpeedLimit(source.speedLimit()).withRoadName(source.roadName());
    }
    static boolean only(EditHistory.Change change){
        if(change.before().isEmpty()||change.before().size()!=change.after().size()||!change.previous().equals(change.next()))return false;
        boolean different=false,assembly=false;
        for(int i=0;i<change.before().size();i++){
            var a=change.before().get(i);var b=change.after().get(i);
            assembly|=a.edge().interchange()!=null;
            if(!a.edge().rail().sources().isEmpty()||!a.start().equals(b.start())||!a.end().equals(b.end()))return false;
            if(!a.edge().withProfile(attributes(a.edge().profile(),b.edge().profile())).equals(b.edge()))return false;
            different|=!a.equals(b);
        }
        return different&&assembly;
    }
    static List<SpatialRoads.Geometry> geometry(GraphStorage store,EditHistory.Change change){
        var out=new ArrayList<SpatialRoads.Geometry>();
        for(int i=0;i<change.after().size();i++){
            var road=change.after().get(i);var g=store.spatial.get(road.edge().id());
            if(g==null||!g.segment().equals(change.before().get(i)))throw new IllegalArgumentException("所选立交道路已变化");
            var s=g.presented();var e=s.edge().withProfile(attributes(s.edge().profile(),road.edge().profile()));
            out.add(new SpatialRoads.Geometry(road,new RoadGraph.Segment(s.start(),s.end(),e),g.ribbon(),g.decks(),g.cells(),g.chunks(),g.fixtures(),g.fittings(),g.fixtureCells()));
        }
        return List.copyOf(out);
    }
    private InterchangeAttributes(){}
}
