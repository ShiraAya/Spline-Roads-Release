package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

/** One uncommitted node/handle transaction. A drag always starts from the previous drag's result. */
public final class NodeEditDraft {
    public record Source(RoadGraph.Segment segment,long version){}
    public record Edit(UUID id,long version,Point3 start,Point3 end,Point3 out,Point3 in){}
    private final Map<UUID,Source> originals=new LinkedHashMap<>();
    private final Map<UUID,RoadGraph.Segment> changed=new LinkedHashMap<>();
    private final Map<UUID,RoadGraph.Segment> dragBase=new LinkedHashMap<>();
    private UUID node,handle;
    private boolean outgoing;

    public RoadGraph.Segment shown(RoadGraph.Segment road){return changed.getOrDefault(road.edge().id(),road);}
    public Collection<RoadGraph.Segment> roads(){return List.copyOf(changed.values());}
    public long version(UUID id){return originals.get(id).version();}
    public boolean empty(){return changed.isEmpty();}
    public void clear(){originals.clear();changed.clear();dragBase.clear();node=handle=null;}
    public void beginNode(UUID target,Collection<Source> roads){
        dragBase.clear();node=Objects.requireNonNull(target);handle=null;
        for(var source:roads){
            var s=source.segment();
            if(!s.start().id().equals(target)&&!s.end().id().equals(target))throw new IllegalArgumentException("节点不属于路段");
            include(source);
        }
        if(dragBase.isEmpty())throw new IllegalArgumentException("节点已不在当前道路中");
    }
    public void beginHandle(Source source,boolean from){
        dragBase.clear();node=null;handle=source.segment().edge().id();outgoing=from;include(source);
    }
    private void include(Source source){
        UUID id=source.segment().edge().id();var old=originals.putIfAbsent(id,source);
        if(old!=null&&old.version()!=source.version())throw new IllegalArgumentException("道路已被修改，请取消本批预览后重新选择");
        dragBase.put(id,shown(source.segment()));
    }
    public void drag(Point3 position){
        // Construct all results first: an invalid curve cannot leave half of a shared node moved.
        var next=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var entry:dragBase.entrySet()){
            var s=entry.getValue();var a=s.start();var b=s.end();var out=s.edge().out();var in=s.edge().in();
            if(handle!=null){if(outgoing)out=position;else in=position;}
            else{
                if(a.id().equals(node)){out=out.add(position.sub(a.position()));a=a.moved(position);}
                if(b.id().equals(node)){in=in.add(position.sub(b.position()));b=b.moved(position);}
            }
            next.put(entry.getKey(),reshape(originals.get(entry.getKey()).segment(),a,b,out,in));
        }
        changed.putAll(next);
        changed.entrySet().removeIf(e->sameGeometry(originals.get(e.getKey()).segment(),e.getValue()));
    }
    public void finish(){dragBase.clear();node=handle=null;}
    public List<Edit> edits(){
        var result=new ArrayList<Edit>();
        for(var s:changed.values())result.add(new Edit(s.edge().id(),version(s.edge().id()),s.start().position(),s.end().position(),s.edge().out(),s.edge().in()));
        return List.copyOf(result);
    }
    public static RoadGraph.Segment apply(RoadGraph.Segment original,Edit edit){
        if(!original.edge().id().equals(edit.id()))throw new IllegalArgumentException("节点修改引用了不同的道路");
        return reshape(original,original.start().moved(edit.start()),original.end().moved(edit.end()),edit.out(),edit.in());
    }
    public static boolean sameGeometry(RoadGraph.Segment a,RoadGraph.Segment b){
        return a.start().position().equals(b.start().position())&&a.end().position().equals(b.end().position())
                &&a.edge().out().equals(b.edge().out())&&a.edge().in().equals(b.edge().in());
    }
    private static RoadGraph.Segment reshape(RoadGraph.Segment s,RoadGraph.Node a,RoadGraph.Node b,Point3 out,Point3 in){
        var e=s.edge();
        var tapers=e.tapers().isEmpty()?e.tapers():LaneTapers.reproject(e.tapers(),s.ribbon(),RoadRibbon.of(new RoadCurve(a.position(),out,in,b.position())));
        var piece=e.interchange()==null?null:e.interchange().bend(s,out,in);
        var edge=new RoadGraph.Edge(e.id(),e.owner(),a.id(),b.id(),out,in,e.profile(),e.clearance(),e.structure(),e.rail(),
                e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),e.gantries(),
                BridgePiers.Layout.UNPLANNED,RoadCut.Layout.NONE,tapers,e.alignment(),e.toll(),e.streetLights(),e.crossings(),e.cycleSpans(),piece,e.form()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
        return new RoadGraph.Segment(a,b,edge);
    }
    public static ListTag write(List<Edit> edits){
        var rows=new ListTag();
        for(var edit:edits){
            var row=new CompoundTag();row.putUUID("Id",edit.id());row.putLong("Version",edit.version());
            row.put("Start",GraphStorage.point(edit.start()));row.put("End",GraphStorage.point(edit.end()));
            row.put("Out",GraphStorage.point(edit.out()));row.put("In",GraphStorage.point(edit.in()));rows.add(row);
        }
        return rows;
    }
    public static List<Edit> read(ListTag rows){
        if(rows.isEmpty()||rows.size()>1024)throw new IllegalArgumentException("节点修改应包含 1 至 1024 段道路");
        var result=new ArrayList<Edit>();var ids=new HashSet<UUID>();
        for(var item:rows){
            var row=(CompoundTag)item;var id=row.getUUID("Id");
            if(!ids.add(id))throw new IllegalArgumentException("节点修改重复引用道路");
            for(var key:List.of("Start","End","Out","In")){
                var p=row.getCompound(key);
                if(!row.contains(key,Tag.TAG_COMPOUND)||!p.contains("X",Tag.TAG_DOUBLE)||!p.contains("Y",Tag.TAG_DOUBLE)||!p.contains("Z",Tag.TAG_DOUBLE))
                    throw new IllegalArgumentException("节点修改缺少完整坐标");
            }
            result.add(new Edit(id,row.getLong("Version"),GraphStorage.point(row.getCompound("Start")),GraphStorage.point(row.getCompound("End")),
                    GraphStorage.point(row.getCompound("Out")),GraphStorage.point(row.getCompound("In"))));
        }
        return List.copyOf(result);
    }
}
