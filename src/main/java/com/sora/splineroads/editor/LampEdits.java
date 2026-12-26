package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import static com.sora.splineroads.editor.TerrainEdits.*;

/** Single-site edits use the regular facility preview, terrain journal and road history. */
final class LampEdits {
    /** A pose change and its inverse both retain the same generated slot. */
    static int index(RoadGraph.Segment before,RoadGraph.Segment after){
        var a=before.edge().streetLights();var b=after.edge().streetLights();
        if(a.size()!=b.size()||a.equals(b))return -1;
        int index=-1;
        for(int i=0;i<a.size();i++){
            var prior=a.get(i);var next=b.get(i);
            if(prior.equals(next))continue;
            if(index!=-1||prior.style()!=next.style()||prior.bracket()!=next.bracket()||
                    !prior.anchor().equals(next.anchor())||prior.origin()==null&&next.origin()==null)return -1;
            index=i;
        }
        return index;
    }
    static EditHistory.Change change(List<RoadGraph.Segment> before,CompoundTag tag){
        if(before.size()!=1||!before.get(0).edge().id().equals(tag.getUUID("Road"))||
                !tag.contains("LampIndex")||!tag.contains("LampFoot")||!tag.contains("Shift"))
            throw new IllegalArgumentException("请选择一盏地面路灯");
        var road=before.get(0);var lights=new ArrayList<>(road.edge().streetLights());
        int index=tag.getInt("LampIndex");var foot=GraphStorage.point(tag.getCompound("LampFoot"));
        if(index<0||index>=lights.size()||!lights.get(index).foot().equals(foot)){
            // A median opening can hide an earlier site in the transmitted list.
            index=-1;
            for(int i=0;i<lights.size();i++)if(lights.get(i).foot().equals(foot)){
                if(index!=-1)throw new IllegalArgumentException("路灯位置重复，请重新选择");
                index=i;
            }
            if(index<0)throw new IllegalArgumentException("路灯已变化，请重新选择");
        }
        var prior=lights.get(index);
        if(!StreetLights.movable(road,prior))throw new IllegalArgumentException("有高架底座的路灯不可移动");
        var next=prior.moved(GraphStorage.point(tag.getCompound("Shift")),tag.getInt("Rotation"));
        if(prior.foot().equals(next.foot())&&prior.inward().equals(next.inward()))throw new IllegalArgumentException("请先移动或旋转路灯");
        lights.set(index,next);
        var changed=new RoadGraph.Segment(road.start(),road.end(),road.edge().withStreetLights(lights));
        return new EditHistory.Change(UUID.randomUUID(),before,List.of(changed));
    }
    static void validate(ServerPlayer player,SpatialRoads.Geometry before,SpatialRoads.Geometry next,EditHistory.Change change){
        int i=index(before.segment(),next.segment());
        if(i<0)throw new IllegalArgumentException("请选择一盏地面路灯");
        var old=before.segment().edge().streetLights().get(i);var lamp=next.segment().edge().streetLights().get(i);
        if(!StreetLights.movable(before.segment(),old)||!StreetLights.movable(next.segment(),lamp))
            throw new IllegalArgumentException("有高架底座的路灯不可移动");
        if(!before.presented().edge().streetLights().contains(old)||!next.presented().edge().streetLights().contains(lamp))
            throw new IllegalArgumentException("路灯不能放置在分隔带开口处");
        var level=player.serverLevel();var decor=StreetDecorStore.server(level);
        boolean force=ForceBuild.enabled();
        // A fixture edit does not rebake the deck. Verify the raw state as well
        // as the usual terrain view, which intentionally hides SR collision plates.
        for(var delta:change.deltas()){
            var p=delta.pos();
            if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
            if(!State.raw(level,p).equals(delta.before()))throw new IllegalStateException("路灯光源位置已变化："+p.toShortString());
        }
        for(var part:lamp.parts())for(var face:part.collision()){
            var triangle=new Footprint.Triangle(face.a(),face.b(),face.c());
            Footprint.forEachCell(triangle,32,cell->{
                int x=cell.x(),z=cell.z();var range=face.heights(x,z,x+1,z+1);
                if(range==null)return;
                double bottom=range[0]-face.thickness(),top=range[1];
                for(int y=(int)Math.floor(bottom+1e-7);y<top-1e-7;y++){
                    var pos=new BlockPos(x,y,z);
                    if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
                    if(force){
                        if(!level.isInWorldBounds(pos)||!level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(player,pos))
                            throw new IllegalArgumentException("路灯范围包含受保护位置或超出世界边界");
                        continue;
                    }
                    var state=State.at(level,pos).block();
                    if(state.isAir()||state.is(Blocks.LIGHT))continue;
                    for(var local:state.getCollisionShape(level,pos).toAabbs()){
                        var box=local.move(pos);var span=face.heights(box.minX,box.minZ,box.maxX,box.maxZ);
                        if(span!=null&&box.maxY>span[0]-face.thickness()+1e-7&&box.minY<span[1]-1e-7)
                            throw new RoadEnvelope.Conflict(lamp.foot(),"路灯与"+state.getBlock().getName().getString()+"相交："+pos.toShortString());
                    }
                }
            });
            var box=new AABB(face.a().x(),face.a().y(),face.a().z(),face.b().x(),face.b().y(),face.b().z())
                    .minmax(new AABB(face.b().x(),face.b().y(),face.b().z(),face.c().x(),face.c().y(),face.c().z()))
                    .expandTowards(0,-face.thickness(),0);
            if(!force&&decor.overlaps(box))throw new RoadEnvelope.Conflict(lamp.foot(),"路灯与街道设施相交");
        }
    }
    static Set<BlockPos> heads(StreetLights.Site lamp){
        var result=new LinkedHashSet<BlockPos>();
        for(var part:lamp.parts())if(part.surface()==RoadFixtures.Surface.LAMP){
            var p=part.a().mix(part.b(),.5);result.add(BlockPos.containing(p.x(),p.y()-.05,p.z()));
        }
        return result;
    }
    /** Release only this lamp's sources. Keep overlapping lamps, road cuts and other owners intact. */
    static EditHistory.Change lighting(ServerPlayer player,GraphStorage store,EditHistory.Change change){
        var level=player.serverLevel();
        return lighting(store.terrain,change,p->{
            if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
            return State.raw(level,p);
        });
    }
    static EditHistory.Change lighting(Map<UUID,List<Delta>> terrain,EditHistory.Change change,View raw){
        var before=change.before().get(0);var after=change.after().get(0);var edge=after.edge();
        int i=index(before,after);var old=heads(before.edge().streetLights().get(i));var next=heads(edge.streetLights().get(i));
        var changes=new LinkedHashMap<BlockPos,Delta>();
        for(var d:change.previous().entries().getOrDefault(edge.id(),List.of()))changes.put(d.pos(),d);
        var occupied=new HashSet<BlockPos>();
        for(int j=0;j<edge.streetLights().size();j++)if(i!=j)
            for(var head:heads(edge.streetLights().get(j))){occupied.add(head);occupied.add(head.below(4));}
        for(var head:old)for(var p:List.of(head,head.below(4))){
            var prior=changes.get(p);
            if(prior==null||!prior.after().block().is(Blocks.LIGHT)||occupied.contains(p))continue;
            if(prior.before().block().isAir())changes.remove(p);
            else changes.put(p,new Delta(p,prior.before(),AIR));
        }
        var touched=new HashSet<BlockPos>();
        for(var head:next)for(int drop=0;drop<=4;drop++)touched.add(head.below(drop));
        var owned=new HashMap<BlockPos,Delta>();
        for(var list:terrain.values())for(var d:list)if(touched.contains(d.pos()))owned.merge(d.pos(),d,Delta::recorded);
        for(var head:next)for(int drop=0;drop<=4;drop++){
            var p=head.below(drop);var live=raw.at(p);
            if(!live.block().isAir()&&!live.block().is(Blocks.LIGHT)){
                // A forced lamp head may intersect a solid block. Leave it
                // intact and still survey the independent lower light source.
                if(drop==0&&ForceBuild.enabled())continue;
                break;
            }
            if(drop!=0&&drop!=4)continue;
            var original=originalAt(owned,p,live);
            // Never take ownership of a player's pre-existing invisible light.
            if(live.block().is(Blocks.LIGHT)&&!owned.containsKey(p))continue;
            add(edge,changes,p,original,new State(Blocks.LIGHT.defaultBlockState(),null));
        }
        var replacement=changes.isEmpty()?Ownership.EMPTY:new Ownership(Map.of(edge.id(),List.copyOf(changes.values())));
        var others=shared(terrain,change.before(),change.previous().positions(),replacement);
        return new EditHistory.Change(change.id(),change.before(),change.after(),change.previous(),replacement,others);
    }
    private LampEdits(){}
}
