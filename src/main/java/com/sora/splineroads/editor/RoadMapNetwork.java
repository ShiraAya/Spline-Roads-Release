package com.sora.splineroads.editor;

import java.util.*;
import java.io.*;
import java.security.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Synchronizes a lightweight road manifest without tickets or block/terrain reads. The client
 * requests geometry only on a local cache miss. The index and its dependent junctions stay authoritative. */
@Mod.EventBusSubscriber(modid="splineroads")
public final class RoadMapNetwork {
    private static final String HELLO="roadMapHello",WANT="roadMapWant";
    private static final int SLICE=96*1024;
    private static final Map<UUID,View> views=new HashMap<>();
    private static final Map<ServerLevel,Manifest> manifests=new WeakHashMap<>();
    private static final class View {
        final ServerLevel level;
        int radius;
        Map<UUID,Long> offered=Map.of();
        final Set<UUID> wanted=new LinkedHashSet<>();
        ChunkPos center;
        long revision=-1;
        byte[] outgoing;
        UUID owner;
        long stamp;
        int offset;
        View(ServerLevel level,int radius){this.level=level;this.radius=radius;}
    }
    private static final class Manifest {
        long revision=-1;
        final Map<UUID,Long> stamps=new HashMap<>();
        final LinkedHashMap<UUID,Payload> encoded=new LinkedHashMap<>(32,.75f,true);
        int bytes;
        void update(GraphStorage graph){
            if(revision==graph.graph.revision())return;
            stamps.clear();
            var roads=graph.spatial.mapRoadIds();
            graph.mapContent.keySet().retainAll(roads);
            for(var id:roads)stamps.put(id,geometryStamp(graph,id));
            revision=graph.graph.revision();
        }
        byte[] payload(GraphStorage store,UUID id,long stamp)throws java.io.IOException{
            var previous=encoded.get(id);
            if(previous!=null&&previous.stamp==stamp)return previous.bytes;
            var bytes=CartographicMesh.capture(store.spatial,id).encode();
            if(previous!=null)this.bytes-=previous.bytes.length;
            encoded.put(id,new Payload(stamp,bytes));this.bytes+=bytes.length;
            while(this.bytes>24*1024*1024&&!encoded.isEmpty()){
                var it=encoded.values().iterator();this.bytes-=it.next().bytes.length;it.remove();
            }
            return bytes;
        }
    }
    private record Payload(long stamp,byte[] bytes){}
    record Fingerprint(SpatialRoads.Geometry source,long value){}
    private static final Set<String> UNORDERED=Set.of("StartTurns","EndTurns","StartFurniture","EndFurniture",
            "Markings","DividerRanges","Mounts","LeftLanes");
    private static void canonical(DataOutput out,String key,Tag tag)throws IOException{
        out.writeByte(tag.getId());
        if(tag instanceof CompoundTag compound){
            var keys=new TreeSet<>(compound.getAllKeys());out.writeInt(keys.size());
            for(String name:keys){out.writeUTF(name);canonical(out,name,compound.get(name));}
        }else if(tag instanceof ListTag list){
            out.writeInt(list.size());
            if(UNORDERED.contains(key)){
                var values=new ArrayList<byte[]>(list.size());
                for(var item:list){
                    var bytes=new ByteArrayOutputStream();canonical(new DataOutputStream(bytes),"",item);values.add(bytes.toByteArray());
                }
                values.sort(Arrays::compareUnsigned);for(var bytes:values)out.write(bytes);
            }else for(var item:list)canonical(out,"",item);
        }else tag.write(out);
    }
    private static long fingerprint(GraphStorage store,UUID id){
        var g=store.spatial.get(id);var cached=store.mapContent.get(id);
        if(cached!=null&&cached.source()==g)return cached.value();
        try{
            var digest=MessageDigest.getInstance("SHA-256");
            try(var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),digest))){
                canonical(out,"",GraphStorage.writeSegment(g.segment()));
            }
            long value=java.nio.ByteBuffer.wrap(digest.digest()).getLong();
            store.mapContent.put(id,new Fingerprint(g,value));return value;
        }catch(IOException ex){throw new UncheckedIOException(ex);}
        catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    static long geometryStamp(GraphStorage graph,UUID id){
        var neighbors=new TreeSet<UUID>();
        for(long key:graph.spatial.get(id).chunks())neighbors.addAll(graph.spatial.in(key));
        long hash=0xcbf29ce484222325L;
        // Existing level crossings now render asphalt up to their planter curbs.
        var edge=graph.spatial.get(id).segment().edge();
        if(!edge.crossings().isEmpty()&&edge.rail().sources().isEmpty())hash=mix(hash,1);
        for(var peer:neighbors){
            hash=mix(hash,peer.getMostSignificantBits());hash=mix(hash,peer.getLeastSignificantBits());
            hash=mix(hash,graph.graph.versionOf(peer));hash=mix(hash,fingerprint(graph,peer));
        }
        return hash;
    }
    static long mix(long hash,long n){return (hash^n)*0x100000001b3L;}
    static boolean handle(ServerPlayer p,CompoundTag tag){
        String action=tag.getString("Action");
        if(HELLO.equals(action)){
            var v=views.get(p.getUUID());
            int radius=Math.max(16,Math.min(2048,tag.getInt("Radius")));
            if(v==null||v.level!=p.serverLevel()){
                views.put(p.getUUID(),new View(p.serverLevel(),radius));
            }else if(v.radius!=radius){v.radius=radius;v.revision=-1;}
            return true;
        }
        if(!WANT.equals(action))return false;
        var view=views.get(p.getUUID());
        if(view==null||view.level!=p.serverLevel())return true;
        var list=tag.getList("Roads",Tag.TAG_INT_ARRAY);
        for(int i=0;i<Math.min(list.size(),128);i++){
            var value=list.getIntArray(i);if(value.length!=4)continue;
            UUID id=net.minecraft.core.UUIDUtil.uuidFromIntArray(value);
            if(view.offered.containsKey(id))view.wanted.add(id);
        }
        return true;
    }
    private static void manifest(ServerPlayer p,View view,GraphStorage store,Manifest cache){
        var pos=p.chunkPosition();var old=view.center;
        if(view.revision==cache.revision&&old!=null&&Math.max(Math.abs(old.x-pos.x),Math.abs(old.z-pos.z))<4)return;
        var next=new HashMap<UUID,Long>();
        var delta=new ArrayList<CompoundTag>();
        for(var entry:cache.stamps.entrySet()){
            var g=store.spatial.get(entry.getKey());
            boolean inside=false;
            for(long key:g.chunks()){
                if(Math.abs((int)key-pos.x)<=view.radius&&Math.abs((int)(key>>32)-pos.z)<=view.radius){inside=true;break;}
            }
            if(!inside)continue;
            next.put(entry.getKey(),entry.getValue());
            if(!entry.getValue().equals(view.offered.get(entry.getKey()))){
                var t=new CompoundTag();t.putUUID("Id",entry.getKey());t.putLong("Stamp",entry.getValue());delta.add(t);
            }
        }
        for(var id:view.offered.keySet())if(!next.containsKey(id)){var t=new CompoundTag();t.putUUID("Id",id);delta.add(t);}
        if(old==null||!delta.isEmpty()){
            for(int start=0;start<Math.max(1,delta.size());start+=512){
                var msg=EditorNetwork.message("roadMapIndex");msg.putUUID("World",store.mapIdentity());
                var list=new ListTag();list.addAll(delta.subList(start,Math.min(start+512,delta.size())));msg.put("Roads",list);
                EditorNetwork.tell(p,msg);
            }
        }
        view.offered=next;view.wanted.retainAll(next.keySet());view.center=pos;view.revision=cache.revision;
    }
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        var view=views.get(p.getUUID());if(view==null||view.level!=p.serverLevel())return;
        var store=GraphStorage.in(view.level);var cache=manifests.computeIfAbsent(view.level,k->new Manifest());
        if(p.tickCount%20==0||view.center==null){cache.update(store);manifest(p,view,store,cache);}
        if(view.outgoing!=null&&!Objects.equals(view.stamp,view.offered.get(view.owner)))view.outgoing=null;
        if(view.outgoing==null&&!view.wanted.isEmpty()){
            var it=view.wanted.iterator();view.owner=it.next();it.remove();
            var stamp=view.offered.get(view.owner);if(stamp==null||store.spatial.get(view.owner)==null)return;
            try{view.outgoing=cache.payload(store,view.owner,stamp);view.offset=0;view.stamp=stamp;}
            catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
        }
        if(view.outgoing!=null){
            int end=Math.min(view.offset+SLICE,view.outgoing.length);
            var t=EditorNetwork.message("roadMapMesh");t.putUUID("Id",view.owner);t.putLong("Stamp",view.stamp);
            t.putInt("Offset",view.offset);t.putBoolean("End",end==view.outgoing.length);
            t.putByteArray("Bytes",Arrays.copyOfRange(view.outgoing,view.offset,end));EditorNetwork.tell(p,t);
            view.offset=end;if(end==view.outgoing.length)view.outgoing=null;
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){views.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void stop(net.minecraftforge.event.server.ServerStoppingEvent e){views.clear();manifests.clear();}
    private RoadMapNetwork(){}
}
