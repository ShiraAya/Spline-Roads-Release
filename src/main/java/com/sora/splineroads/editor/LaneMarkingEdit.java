package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;

/** A drag may cross automatic work cuts, but must select one continuous lane boundary. */
final class LaneMarkingEdit {
    static EditHistory.Change plan(ServerPlayer player,GraphStorage store,CompoundTag input){
        var rows=input.getList("Selected",Tag.TAG_COMPOUND);
        if(rows.isEmpty()||rows.size()>256)throw new IllegalArgumentException("请框选同一条车道分界线的一段");
        String key=input.getString("Divider");RoadPaint.Pattern pattern;
        try{pattern=RoadPaint.Pattern.valueOf(input.getString("Pattern"));}catch(IllegalArgumentException ex){throw new IllegalArgumentException("请选择白或黄的车道分界线线型");}
        if(!RoadPaint.dividerPattern(pattern))throw new IllegalArgumentException("不支持此局部分界线线型");
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        var seen=new HashSet<UUID>();Set<UUID> authored=null;RoadGraph.Segment previous=null;double previousEnd=0;
        for(var item:rows){
            var row=(CompoundTag)item;var id=row.getUUID("Id");var road=store.graph.segment(id);
            if(road==null||!seen.add(id)||!row.contains("Version",Tag.TAG_LONG)||row.getLong("Version")!=store.graph.versionOf(id))
                throw new IllegalArgumentException("道路已变化，请重新框选分界线");
            EditorServer.requireOwner(player,road);EditorServer.checkArea(player,store.spatial.get(id));
            if(authored==null)authored=store.spatial.authoredRoad(id);
            var edge=road.edge();var profile=edge.profile();
            if(!authored.contains(id)||!RoadPaint.hasAuthoredLines(edge)||RoadPaint.dividerFlow(profile,key)==CrossSection.Flow.NONE)
                throw new IllegalArgumentException("只能选择同一路段上一条同向机动车道分界线");
            double from=row.getDouble("From"),to=row.getDouble("To");var path=store.spatial.ribbon(id);
            var line=RoadPaint.lines(profile).stream().filter(l->l.key().equals(key)).findFirst().orElseThrow();
            var spans=RoadPaint.dividerSpans(road,store.spatial.get(id).ribbon(),path,line);
            if(!row.contains("From",Tag.TAG_DOUBLE)||!row.contains("To",Tag.TAG_DOUBLE)||!Double.isFinite(from)||!Double.isFinite(to)
                    ||to-from<1e-5||spans.stream().noneMatch(span->from>=span.from()-1e-5&&to<=span.to()+1e-5))
                throw new IllegalArgumentException("分界线起止里程无效，请重新框选路面");
            if(previous!=null&&(!previous.end().id().equals(road.start().id())||Math.abs(previousEnd-previous.ribbon().length())>.01||from>.01))
                throw new IllegalArgumentException("框选区域须沿同一根分界线连续");
            var styles=new HashMap<>(profile.markings());var style=styles.getOrDefault(key,line.standard());
            styles.put(key,style.paint(new RoadPaint.Range(edge.paintPhase()+from,edge.paintPhase()+to,pattern)));
            before.add(road);after.add(new RoadGraph.Segment(road.start(),road.end(),edge.withProfile(profile.withMarkings(styles))));
            previous=road;previousEnd=to;
        }
        if(before.equals(after))throw new IllegalArgumentException("框选范围已使用此线型");
        var terrain=TerrainEdits.subset(store.terrain,before);
        return new EditHistory.Change(UUID.randomUUID(),before,after,terrain,terrain,TerrainEdits.Ownership.EMPTY);
    }
    static boolean onlyMarkings(EditHistory.Change change){
        if(change.before().isEmpty()||change.before().size()!=change.after().size()||!change.previous().equals(change.next()))return false;
        boolean changed=false;
        for(int i=0;i<change.before().size();i++){
            var old=change.before().get(i);var next=change.after().get(i);
            if(!old.start().equals(next.start())||!old.end().equals(next.end()))return false;
            var profile=next.edge().profile();var previous=old.edge().profile();
            if(!old.edge().equals(next.edge().withProfile(previous))||!previous.sameBaseAs(profile))return false;
            changed|=!previous.markings().equals(profile.markings());
        }
        return changed;
    }
    static List<SpatialRoads.Geometry> geometry(GraphStorage store, EditHistory.Change change){
        var result=new ArrayList<SpatialRoads.Geometry>();
        for(int i=0;i<change.after().size();i++){
            var road=change.after().get(i);var g=store.spatial.get(road.edge().id());
            if(g==null||!g.segment().equals(change.before().get(i)))throw new IllegalStateException("道路已变化，请重新框选分界线");
            var s=g.presented();
            var visible=s.edge().withProfile(s.edge().profile().withMarkings(road.edge().profile().markings()));
            result.add(new SpatialRoads.Geometry(road,new RoadGraph.Segment(s.start(),s.end(),visible),g.ribbon(),g.decks(),g.cells(),g.chunks(),g.fixtures(),g.fittings(),g.fixtureCells()));
        }
        return List.copyOf(result);
    }
    private LaneMarkingEdit(){}
}
