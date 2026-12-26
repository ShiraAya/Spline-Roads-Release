package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.ForceBuild;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Dimension-local objects, independently persisted and spatially indexed outside the road graph. */
public final class StreetDecorStore extends SavedData {
    private final Map<UUID,StreetDecor> objects=new HashMap<>();
    private final Collection<StreetDecor> objectView=Collections.unmodifiableCollection(objects.values());
    private long revision;
    private final Set<UUID> automatic=new HashSet<>();
    void tickGates(ServerLevel level){
        long now=level.getGameTime();
        if(now%4!=0||automatic.isEmpty())return;
        for(var id:List.copyOf(automatic)){
            var item=get(id);var g=item.gate;
            var pos=BlockPos.containing(item.foot.x(),item.foot.y()+.01,item.foot.z());
            if(!level.hasChunkAt(pos)||g.open&&g.moving(now))continue;
            boolean signal=g.mode==BoomGate.Mode.REDSTONE?level.hasNeighborSignal(pos):g.triggered(level);
            boolean want=g.held(now,signal||(g.open||g.moving(now))&&g.nearby(level,1.4));
            if(want!=g.open)replace(level,item,StreetDecor.gate(item.id,item.owner,item.foot,item.rotation,want,g.reverseAt(now),g.mode,g.travel));
        }
    }
    private final Map<Long,Set<UUID>> chunks=new HashMap<>();
    private static final Map<Level,StreetDecorStore> clients=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ServerLevel,StreetDecorStore> servers=Collections.synchronizedMap(new WeakHashMap<>());

    static StreetDecorStore server(ServerLevel level){
        return servers.computeIfAbsent(level,l->l.getDataStorage().computeIfAbsent(new SavedData.Factory<>(StreetDecorStore::new,(data, registries) -> StreetDecorStore.read(data)),"splineroads_decor"));
    }
    public static StreetDecorStore client(Level level){return clients.computeIfAbsent(level,l->new StreetDecorStore());}
    public Collection<StreetDecor> objects(){return objectView;}
    public long revision(){return revision;}
    public StreetDecor get(UUID id){return objects.get(id);}
    boolean contains(StreetDecor item){return objects.get(item.id)==item;}
    private static int chunk(double d){return ((int)Math.floor(d))>>4;}
    private static List<Long> keys(AABB box){
        var result=new ArrayList<Long>(4);
        for(int x=chunk(box.minX);x<=chunk(box.maxX);x++)for(int z=chunk(box.minZ);z<=chunk(box.maxZ);z++)result.add(ChunkPos.asLong(x,z));
        return result;
    }
    private void add(StreetDecor item){
        if(objects.putIfAbsent(item.id,item)!=null)return;
        if(item.gate!=null&&item.gate.mode!=BoomGate.Mode.MANUAL)automatic.add(item.id);
        revision++;
        for(long key:keys(item.bounds()))chunks.computeIfAbsent(key,k->new HashSet<>()).add(item.id);
    }
    private void remove(UUID id){
        automatic.remove(id);var item=objects.remove(id);if(item==null)return;
        revision++;
        for(long key:keys(item.bounds())){
            var members=chunks.get(key);members.remove(id);if(members.isEmpty())chunks.remove(key);
        }
    }
    public StreetDecor pick(Vec3 from,Vec3 to){
        return nearest(objects.values(),from,to,Long.MAX_VALUE);
    }
    StreetDecor pickNearby(Vec3 from,Vec3 to){return pickNearby(from,to,Long.MAX_VALUE);}
    StreetDecor pickNearby(Vec3 from,Vec3 to,long time){
        var ids=new HashSet<UUID>();
        for(long k:keys(new AABB(from,to)))ids.addAll(chunks.getOrDefault(k,Set.of()));
        return nearest(ids.stream().map(objects::get).toList(),from,to,time);
    }
    private static StreetDecor nearest(Collection<StreetDecor> candidates,Vec3 from,Vec3 to,long time){
        StreetDecor best=null;double nearest=Double.POSITIVE_INFINITY;
        for(var item:candidates){
            if(item.bounds().clip(from,to).isEmpty())continue;
            double d=item.hit(from,to,time);if(d<nearest){nearest=d;best=item;}
        }
        return best;
    }
    boolean overlaps(AABB bounds){
        for(long key:keys(bounds))for(var id:chunks.getOrDefault(key,Set.of()))if(get(id).bounds().intersects(bounds))return true;
        return false;
    }
    static Iterable<VoxelShape> contacts(Iterable<VoxelShape> original,Level level,AABB query){
        var store=level instanceof ServerLevel server?servers.get(server):clients.get(level);
        if(store==null||store.objects.isEmpty())return original;
        var extra=new ArrayList<VoxelShape>();var seen=new HashSet<UUID>();
        for(long key:keys(query))for(var id:store.chunks.getOrDefault(key,Set.of()))if(seen.add(id))store.objects.get(id).contacts(query,extra,level.getGameTime());
        return extra.isEmpty()?original:com.google.common.collect.Iterables.concat(original,extra);
    }
    static CompoundTag encode(StreetDecor item){return encode(item,true);}
    private static CompoundTag encode(StreetDecor item,boolean inventory){
        var row=GraphStorage.point(item.foot);
        row.putUUID("Id",item.id);row.putUUID("Owner",item.owner);row.putString("Kind",item.kind.name());row.putInt("Rotation",item.rotation);
        if(item.kind==StreetDecor.Kind.SURFACE_BLOCK){row.putString("Block",item.material);row.putBoolean("Paid",item.paid);row.putDouble("SupportY",item.supportY);row.putString("Support",item.support);row.putBoolean("Manual",item.manual);}
        if(item.kind==StreetDecor.Kind.CUSTOM)row.putString("Model",item.modelId);
        if(item.forced)row.putBoolean("Forced",true);
        if(item.gate!=null){
            row.putBoolean("Open",item.gate.open);row.putString("Mode",item.gate.mode.name());row.putString("Travel",item.gate.travel.name());
            if(!inventory)row.putLong("GateTick",item.gate.changedAt);
        }
        if(item.snapshot!=null)row.put("Snapshot",item.snapshot.save(inventory));
        return row;
    }
    static StreetDecor decode(CompoundTag row){
        if(row.getString("Kind").equals(StreetDecor.Kind.BOOM_GATE.name()))
            return StreetDecor.gate(row.getUUID("Id"),row.getUUID("Owner"),GraphStorage.point(row),row.getInt("Rotation"),
                    row.getBoolean("Open"),row.contains("GateTick")?row.getLong("GateTick"):-1,row.contains("Mode")?BoomGate.Mode.valueOf(row.getString("Mode")):BoomGate.Mode.MANUAL,
                    row.contains("Travel")?BoomGate.Travel.valueOf(row.getString("Travel")):BoomGate.Travel.BOTH);
        if(row.getString("Kind").equals(StreetDecor.Kind.CUSTOM.name()))
            return StreetDecor.custom(row.getUUID("Id"),row.getUUID("Owner"),GraphStorage.point(row),row.getInt("Rotation"),row.getString("Model"),row.getBoolean("Forced"));
        if(row.getString("Kind").equals(StreetDecor.Kind.SURFACE_BLOCK.name()))
            return StreetDecor.block(row.getUUID("Id"),row.getUUID("Owner"),GraphStorage.point(row),row.getInt("Rotation"),row.getString("Block"),row.getBoolean("Paid"),row.getDouble("SupportY"),row.getBoolean("Manual"),row.getString("Support"),row.contains("Snapshot")?DecorBlockSnapshot.read(row.getCompound("Snapshot")):null,row.getBoolean("Forced"));
        return new StreetDecor(row.getUUID("Id"),row.getUUID("Owner"),StreetDecor.Kind.valueOf(row.getString("Kind")),GraphStorage.point(row),row.getInt("Rotation"));
    }
    @Override public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries){
        var list=new ListTag();objects.values().forEach(item->list.add(encode(item)));tag.put("Facilities",list);return tag;
    }
    static StreetDecorStore read(CompoundTag tag){
        var store=new StreetDecorStore();for(var row:tag.getList("Facilities",Tag.TAG_COMPOUND))store.add(decode((CompoundTag)row));
        return store;
    }
    private static void tell(ServerPlayer player,StreetDecor item,boolean add){
        var msg=EditorNetwork.message("decorSync");if(add)msg.put("Object",encode(item,false));else msg.putUUID("Remove",item.id);
        EditorNetwork.tell(player,msg);
    }
    public void receive(CompoundTag packet){
        if(packet.hasUUID("Remove"))remove(packet.getUUID("Remove"));
        else{
            var row=packet.getCompound("Object");
            var id=row.getUUID("Id");remove(id);add(decode(row));
        }
    }
    static void tracking(ServerPlayer player,long changed,boolean entering){
        var store=server(player.serverLevel());
        for(var id:store.chunks.getOrDefault(changed,Set.of())){
            var item=store.objects.get(id);
            boolean elsewhere=keys(item.bounds()).stream().anyMatch(k->(k!=changed||!entering)&&EditorServer.watching(player,k));
            if(!elsewhere)tell(player,item,entering);
        }
    }
    static void command(ServerPlayer player,CompoundTag request,CompoundTag reply){
        var level=player.serverLevel();var store=server(level);
        boolean removing=request.hasUUID("Remove"),editing=request.hasUUID("Edit");
        StreetDecor before=null,after=null;
        if(removing||editing){
            before=store.get(request.getUUID(removing?"Remove":"Edit"));
            if(before==null)throw new IllegalArgumentException("设施已被移除");
            if(before.kind==StreetDecor.Kind.SURFACE_BLOCK)throw new IllegalArgumentException("请在贴面装饰面板中拆除");
            if(!before.owner.equals(player.getUUID())&&!EditorServer.administrator(player))throw new IllegalArgumentException("只有设施所有者或管理员可编辑");
            if(before.kind==StreetDecor.Kind.SURFACE_BLOCK)throw new IllegalArgumentException("请使用贴面装饰入口");
            checkArea(player,before);
            if(editing||request.contains("PreviousFoot")){
                if(!before.foot.equals(GraphStorage.point(request.getCompound("PreviousFoot")))||before.rotation!=request.getInt("PreviousRotation"))
                    throw new IllegalArgumentException("设施位置或朝向已改变，请重新选择");
            }
        }
        if(!removing){
            var kind=before==null?StreetDecor.Kind.valueOf(request.getString("Kind")):before.kind;
            if(kind==StreetDecor.Kind.SURFACE_BLOCK)throw new IllegalArgumentException("请使用贴面装饰入口");
            var id=before==null?UUID.randomUUID():before.id;
            var owner=before==null?player.getUUID():before.owner;
            var foot=GraphStorage.point(request.getCompound("Foot"));int rotation=request.getInt("Rotation");
            if(kind==StreetDecor.Kind.CUSTOM){
                String key=before==null?request.getString("Model"):before.modelId;
                after=StreetDecor.custom(id,owner,foot,rotation,key,ForceBuild.enabled());
                if(after.model==null)throw new IllegalArgumentException("服务器缺少此版本的自定义设施");
            }else if(kind==StreetDecor.Kind.BOOM_GATE){
                var mode=request.contains("GateMode")?BoomGate.Mode.valueOf(request.getString("GateMode")):
                        before==null?BoomGate.Mode.MANUAL:before.gate.mode;
                var travel=request.contains("GateTravel")?BoomGate.Travel.valueOf(request.getString("GateTravel")):
                        before==null?BoomGate.Travel.BOTH:before.gate.travel;
                after=StreetDecor.gate(id,owner,foot,rotation,before!=null&&before.gate.open,-1,mode,travel);
            }
            else after=new StreetDecor(id,owner,kind,foot,rotation);
            checkArea(player,after);
            store.checkDuplicate(before,after);
        }
        store.replace(player,before,after);
        if((after==null?before:after).kind==StreetDecor.Kind.CUSTOM){
            var graph=GraphStorage.in(level);var empty=TerrainEdits.Ownership.EMPTY;
            graph.history.record(player.getUUID(),new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(),empty,empty,empty,Set.of(),new SurfaceDecorations.Edit(before,after,false)));
            graph.setDirty();
        }
        reply.putString("Text",removing?"已移除"+before.label():editing?"已调整"+after.label():"已放置"+after.label());
    }
    private void checkDuplicate(StreetDecor before,StreetDecor after){
        if(ForceBuild.enabled())return;
        for(var id:chunks.getOrDefault(ChunkPos.asLong(chunk(after.foot.x()),chunk(after.foot.z())),Set.of())){
            var existing=get(id);
            if(existing!=before&&existing.kind==after.kind&&existing.modelId.equals(after.modelId)&&existing.foot.distance(after.foot)<.12)
                throw new IllegalArgumentException("此处已有同类设施");
        }
    }
    static void replayCustom(ServerPlayer player,SurfaceDecorations.Edit edit){
        var store=server(player.serverLevel());var item=edit.before()==null?edit.after():edit.before();
        if(!player.mayBuild()||player.isSpectator()||!item.owner.equals(player.getUUID())&&!EditorServer.administrator(player))
            throw new IllegalArgumentException("不允许编辑此设施");
        var current=store.get(item.id);
        if(edit.before()==null?current!=null:current==null||!encode(current).equals(encode(edit.before())))throw new IllegalArgumentException("设施状态已改变");
        if(current!=null)checkArea(player,current);
        if(edit.after()!=null){checkArea(player,edit.after());store.checkDuplicate(current,edit.after());}
        store.replace(player,current,edit.after());
    }
    void replace(ServerPlayer player,StreetDecor before,StreetDecor after){
        replace(player.serverLevel(),before,after);
    }
    private void replace(ServerLevel level,StreetDecor before,StreetDecor after){
        if(before!=null){
            if(after==null)StreetSeat.release(level,before);else StreetSeat.moveOccupied(level,before,after);
            remove(before.id);
        }
        if(after!=null)add(after);
        setDirty();
        var previous=before==null?List.<Long>of():keys(before.bounds());
        var next=after==null?List.<Long>of():keys(after.bounds());
        for(var watcher:level.players()){
            if(next.stream().anyMatch(k->EditorServer.watching(watcher,k)))tell(watcher,after,true);
            else if(previous.stream().anyMatch(k->EditorServer.watching(watcher,k)))tell(watcher,before,false);
        }
    }
    static void checkArea(ServerPlayer player,StreetDecor item){
        var b=item.bounds();var level=player.serverLevel();
        EditorServer.checkPoint(player,new Point3(b.minX,b.minY,b.minZ));EditorServer.checkPoint(player,new Point3(b.maxX,b.maxY,b.maxZ));
        for(int x=(int)Math.floor(b.minX);x<=Math.floor(b.maxX);x++)for(int z=(int)Math.floor(b.minZ);z<=Math.floor(b.maxZ);z++){
            var p=BlockPos.containing(x,b.minY,z);
            if(!level.hasChunkAt(p)||!level.mayInteract(player,p))throw new IllegalArgumentException("设施范围包含未载入或受保护的位置");
        }
    }
}
