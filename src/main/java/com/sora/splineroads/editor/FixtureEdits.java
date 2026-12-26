package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;

final class FixtureEdits {
    /** Facility poses do not change authored pavement, junction connectivity or earthwork. */
    static boolean sameRoadShape(RoadGraph.Segment before,RoadGraph.Segment after){
        var edge=after.edge();
        if(!edge.rail().sources().isEmpty()&&!before.edge().rail().sources().isEmpty()
                &&!edge.rail().fittings().equals(before.edge().rail().fittings())){
            var prior=before.edge().rail().fittings();
            if(edge.rail().fittings().equals(prior.withCatenary(!prior.catenary())))edge=edge.withRailFittings(prior);
        }
        return sameNodeShape(before.start(),after.start())&&sameNodeShape(before.end(),after.end())
                &&before.edge().equals(edge.withGantries(before.edge().gantries()).withStreetLights(before.edge().streetLights()));
    }
    private static boolean sameNodeShape(RoadGraph.Node before,RoadGraph.Node after){
        return before.equals(new RoadGraph.Node(after.id(),after.position(),after.rules(),after.socket(),after.signals(),
                after.curveCut(),after.oneSide(),after.mainPort(),before.furniture()));
    }
    static boolean onlyFixtures(EditHistory.Change change){
        if(change.before().isEmpty()||change.before().size()!=change.after().size())return false;
        boolean lamp=false;
        boolean changed=false;
        for(int i=0;i<change.before().size();i++){
            var before=change.before().get(i);var after=change.after().get(i);
            if(!sameRoadShape(before,after))return false;
            if(!before.edge().streetLights().equals(after.edge().streetLights())){
                if(change.before().size()!=1||LampEdits.index(before,after)<0)return false;
                lamp=true;
            }
            changed|=!before.equals(after);
        }
        return changed&&(lamp||change.previous().equals(change.next()));
    }
    static EditHistory.Change preserveTerrain(GraphStorage store,EditHistory.Change change){
        var terrain=TerrainEdits.subset(store.terrain,change.before());
        return new EditHistory.Change(change.id(),change.before(),change.after(),terrain,terrain,TerrainEdits.Ownership.EMPTY);
    }
    static List<SpatialRoads.Geometry> geometry(GraphStorage store,EditHistory.Change change){
        if(!onlyFixtures(change))throw new IllegalArgumentException("设施编辑改变了道路形状");
        var result=new ArrayList<SpatialRoads.Geometry>();
        for(int i=0;i<change.after().size();i++){
            var road=change.after().get(i);var current=store.spatial.get(road.edge().id());
            if(current==null||!current.segment().equals(change.before().get(i)))throw new IllegalArgumentException("设施所在道路已变化");
            var edge=current.presented().edge().withGantries(store.spatial.guided(road).edge().gantries());
            if(!current.segment().edge().streetLights().equals(road.edge().streetLights())){
                var visibleLights=road.edge().streetLights().stream().filter(l->l.forced()||StreetLights.supportedMedian(road,current.ribbon(),l)).toList();
                edge=edge.withStreetLights(visibleLights);
            }
            if(!road.edge().rail().sources().isEmpty())edge=edge.withRailFittings(road.edge().rail().fittings());
            var visible=new RoadGraph.Segment(road.start(),road.end(),edge);
            result.add(SpatialRoads.Geometry.withFixtures(current,road,visible));
        }
        return List.copyOf(result);
    }
    static void validate(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        validate(player,store,change,geometry,false);
    }
    static void validateHistory(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        validate(player,store,change,geometry,true);
    }
    private static void validate(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry,boolean history){
        for(var road:change.before())EditorServer.requireOwner(player,road);
        for(var next:geometry){
            var before=store.spatial.get(next.segment().edge().id());
            if(before==null||!change.before().contains(before.segment()))throw new IllegalArgumentException("设施所在道路已变化");
            if(!before.segment().edge().streetLights().equals(next.segment().edge().streetLights())){
                // Undoing an ordinary move may restore a forced pose. The saved
                // target is authoritative only on the server's history path.
                int slot=LampEdits.index(before.segment(),next.segment());
                boolean restore=history&&slot>=0&&next.segment().edge().streetLights().get(slot).forced();
                try(var scope=ForceBuild.scope(restore||ForceBuild.enabled())){
                    LampEdits.validate(player,before,next,change);
                    store.spatial.validateFixtures(before,next);
                }
            }else store.spatial.validateFixtures(before,next);
            var oldParts=new HashSet<>(before.fixtures());
            for(var part:next.fixtures())if(!oldParts.contains(part)){
                for(var point:part.bottom())checkPlacement(player,point);
                for(var point:part.top())checkPlacement(player,point);
            }
        }
    }
    static EditHistory.Change change(ServerPlayer player,GraphStorage store,ListTag selected,CompoundTag message){
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var entry:selected){
            var row=(CompoundTag)entry;var id=row.getUUID("Id");var road=store.graph.segment(id);
            if(road==null||!row.contains("Version",Tag.TAG_LONG)||store.graph.versionOf(id)!=row.getLong("Version")||roads.put(id,road)!=null)
                throw new IllegalArgumentException("设施所在路段已变化，请重新选择");
            EditorServer.requireOwner(player,road);
        }
        var before=List.copyOf(roads.values());
        if(message.getString("Op").equals("streetLight"))return LampEdits.change(before,message);
        if(message.getString("Op").equals("rampSign")){
            if(before.size()!=1)throw new IllegalArgumentException("请选择一个标牌");
            var road=before.get(0);var signs=new ArrayList<>(road.edge().gantries());
            var id=message.getUUID("FixtureId");int index=-1;
            for(int i=0;i<signs.size();i++)if(signs.get(i).id().equals(id))index=i;
            if(index<0)throw new IllegalArgumentException("标牌已改变");
            var sign=signs.get(index);
            var delta=GraphStorage.point(message.getCompound("Shift"));
            if(delta.distance(new Point3(0,0,0))>64)throw new IllegalArgumentException("单次移动范围为 64 米");
            var path=road.ribbon();var station=path.station(Gantries.project(path,sign.anchor()));
            checkPlacement(player,Gantries.foot(sign,path).add(delta));
            if(!sign.kind().available()){
                if(sign.post()==null)sign=sign.withPost(station.center(),new Gantries.ForkPost(station.rightX(),station.rightZ(),false));
                // Legacy ramp signs store their actual support position in the anchor.
                // Keep that contract while using pose rotation for the whole rigid fixture.
                sign=sign.withPost(sign.anchor().add(delta),sign.post());
            }
            var offset=sign.kind().available()?sign.pose().offset().add(delta):sign.pose().offset();
            var pose=new FacilityTransform.Pose(offset,sign.pose().rotation()+message.getInt("Rotation"));
            var changed=Gantries.visibility(sign.withPose(pose),message.getBoolean("Hidden"));
            signs.set(index,message.contains("Legends")?changed.withLegends(GraphStorage.guideLegends(message)):changed);
            return preserveTerrain(store,new EditHistory.Change(UUID.randomUUID(),before,List.of(new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs)))));
        }
        var hub=store.spatial.hub(message.getUUID("Node"));
        if(hub==null||!roads.keySet().equals(store.spatial.incident(hub.node().id())))
            throw new IllegalArgumentException("路口已变化，请重新选择设施");
        var key=new JunctionFurniture.Key(message.getUUID("Port"),message.getInt("Slot"));
        var edit=GraphStorage.fixtureEdit(message.getCompound("Edit"));Point3 anchor;
        if(key.slot()<JunctionFurniture.VEHICLE){
            var sign=hub.furniture().stream().filter(s->s.key().equals(key)).findFirst().orElseThrow(()->new IllegalArgumentException("标牌已变化"));
            if(!sign.fields().containsAll(edit.words().keySet()))throw new IllegalArgumentException("标牌文字字段已变化");
            anchor=sign.foot();
        }else{
            if(edit.hidden()||!edit.words().isEmpty())throw new IllegalArgumentException("信号灯仅可调整位置");
            anchor=before.stream().flatMap(road->TrafficSignals.heads(road,road.ribbon()).stream()).filter(h->h.key().equals(key))
                .map(h->h.pole().a()).findFirst().orElseThrow(()->new IllegalArgumentException("信号灯已变化"));
        }
        var node=hub.node();var previous=node.furniture().getOrDefault(key,JunctionFurniture.Edit.DEFAULT);
        checkPlacement(player,anchor.sub(previous.offset()).add(edit.offset()));
        var changed=node.withFurniture(key,edit);
        var after=before.stream().map(s->new RoadGraph.Segment(s.start().id().equals(node.id())?changed:s.start(),
            s.end().id().equals(node.id())?changed:s.end(),s.edge())).toList();
        return preserveTerrain(store,new EditHistory.Change(UUID.randomUUID(),before,after));
    }
    private static void checkPlacement(ServerPlayer player,Point3 point){
        EditorServer.checkPoint(player,point);
        var position=net.minecraft.core.BlockPos.containing(point.x(),point.y(),point.z());
        if(!player.serverLevel().mayInteract(player,position))throw new IllegalArgumentException("设施位置受保护");
    }
    private FixtureEdits(){}
}
