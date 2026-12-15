package com.sora.splineroads.editor;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** A second, bounded terrain subscription for the creative editor. The player stays in place. */
final class EditorChunkView {
    private static final int REQUESTS_PER_TICK=8, PACKETS_PER_TICK=6, MAX_IN_FLIGHT=48;
    private final ArrayDeque<Long> wanted=new ArrayDeque<>();
    private final Set<Long> loading=new LinkedHashSet<>();
    private final Set<Long> lightDirty=new LinkedHashSet<>();
    private final Set<Long> terrainDirty=new LinkedHashSet<>();
    private int radius;
    private UUID viewRequest,acknowledgedView;
    private boolean sentRemoteChunk;
    private static final TicketType<UUID> TICKET=TicketType.create("splineroads_camera",UUID::compareTo);
    private static final Map<UUID,EditorChunkView> active=new HashMap<>();
    /** The light executor only touches this bounded, watched-chunk queue. All
     * view membership, normal-player tracking and packets stay on the server. */
    private static final Map<ServerLevel,LightChanges> lightChanges=new ConcurrentHashMap<>();
    private static final class LightChanges {
        final Map<Long,Integer> watched=new ConcurrentHashMap<>();
        final Set<Long> dirty=ConcurrentHashMap.newKeySet();
        final ConcurrentLinkedQueue<Long> queue=new ConcurrentLinkedQueue<>();
        final Set<Long> terrain=ConcurrentHashMap.newKeySet();
        final ConcurrentLinkedQueue<Long> terrainQueue=new ConcurrentLinkedQueue<>();
        long drainedTick=Long.MIN_VALUE;
        void watch(long key){watched.merge(key,1,Integer::sum);}
        void unwatch(long key){
            watched.computeIfPresent(key,(k,count)->count==1?null:count-1);
            if(!watched.containsKey(key)){dirty.remove(key);terrain.remove(key);}
        }
        void changed(long key){if(watched.containsKey(key)&&dirty.add(key))queue.add(key);}
        void blocksChanged(long key){if(watched.containsKey(key)&&terrain.add(key))terrainQueue.add(key);}
    }
    static void lightChanged(ServerLevel level,long key){
        var changes=lightChanges.get(level);if(changes!=null)changes.changed(key);
    }
    /** Vanilla only broadcasts block changes to the player's body subscription.
     * Camera-only chunks need their own coalesced update after excavation, undo
     * or block changes made by another player. */
    static void blocksChanged(ServerLevel level,long key){
        var changes=lightChanges.get(level);if(changes!=null)changes.blocksChanged(key);
    }
    private void watchLight(long key){lightChanges.computeIfAbsent(level,k->new LightChanges()).watch(key);}
    private void unwatchLight(long key){
        var changes=lightChanges.get(level);if(changes==null)return;
        changes.unwatch(key);if(changes.watched.isEmpty())lightChanges.remove(level,changes);
    }
    private static void drainLightChanges(ServerLevel level){
        var changes=lightChanges.get(level);if(changes==null||changes.drainedTick==level.getGameTime())return;
        changes.drainedTick=level.getGameTime();
        for(int i=0;i<256;i++){
            var key=changes.queue.poll();if(key==null)break;
            if(!changes.dirty.remove(key)||!changes.watched.containsKey(key))continue;
            for(var view:active.values())if(view.level==level&&view.center!=null&&view.held.contains(key))view.lightDirty.add(key);
        }
        for(int i=0;i<256;i++){
            var key=changes.terrainQueue.poll();if(key==null)break;
            if(!changes.terrain.remove(key)||!changes.watched.containsKey(key))continue;
            for(var view:active.values())if(view.level==level&&view.center!=null&&view.held.contains(key))view.terrainDirty.add(key);
        }
    }
    final ServerLevel level;
    final Set<Long> held=new HashSet<>();
    final ArrayDeque<Long> restore=new ArrayDeque<>();
    ChunkPos center;
    long touched;
    private EditorChunkView(ServerLevel level){this.level=level;}
    static boolean watches(UUID player,long key){var view=active.get(player);return view!=null&&view.held.contains(key);}
    static boolean watches(UUID player,Collection<Long> chunks){var view=active.get(player);return view!=null&&!Collections.disjoint(view.held,chunks);}
    static void update(ServerPlayer player,ChunkPos pos,int requestedRadius,Set<Long> normal){
        update(player,pos,requestedRadius,normal,null);
    }
    static void update(ServerPlayer player,ChunkPos pos,int requestedRadius,Set<Long> normal,UUID viewRequest){
        var level=player.serverLevel();var id=player.getUUID();
        if(!level.getWorldBorder().isWithinBounds(new BlockPos(pos.getMiddleBlockX(),player.getBlockY(),pos.getMiddleBlockZ())))return;
        var body=player.chunkPosition();
        int serverRadius=level.getServer().getPlayerList().getViewDistance();
        int radius=Math.max(2,Math.min(requestedRadius,Math.min(32,serverRadius)));
        if(Math.max(Math.abs((long)body.x-pos.x),Math.abs((long)body.z-pos.z))+radius<=serverRadius){
            close(player,normal);return;
        }
        var view=active.computeIfAbsent(id,k->new EditorChunkView(level));
        if(view.level!=level){forget(id);update(player,pos,radius,normal,viewRequest);return;}
        view.touched=level.getGameTime();
        view.viewRequest=viewRequest;
        if(pos.equals(view.center)&&radius==view.radius)return;
        view.acknowledgedView=null;view.sentRemoteChunk=false;
        view.center=pos;view.radius=radius;view.restore.clear();view.wanted.clear();
        player.connection.send(new ClientboundSetChunkCacheCenterPacket(pos.x,pos.z));
        var keys=new LinkedHashSet<Long>();
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
            var chunk=new ChunkPos(pos.x+x,pos.z+z);if(!level.getWorldBorder().isWithinBounds(chunk))continue;
            keys.add(chunk.toLong());
        }
        for(long key:List.copyOf(view.held))if(!keys.contains(key))view.release(player,key,normal);
        keys.removeAll(view.held);
        view.wanted.addAll(keys.stream().sorted(Comparator.comparingLong(k->distance(pos,k))).toList());
    }
    private void release(ServerPlayer p,long key,Set<Long> normal){
        held.remove(key);loading.remove(key);lightDirty.remove(key);terrainDirty.remove(key);unwatchLight(key);
        level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,p.getUUID());
        if(!normal.contains(key)){var pos=new ChunkPos(key);p.connection.send(new ClientboundForgetLevelChunkPacket(pos.x,pos.z));}
        EditorServer.cameraRemoved(p,key,normal,held);
    }
    static void close(ServerPlayer p,Set<Long> normal){
        var view=active.get(p.getUUID());if(view==null||view.center==null)return;
        for(long key:List.copyOf(view.held))view.release(p,key,normal);
        view.viewRequest=null;view.acknowledgedView=null;view.sentRemoteChunk=false;
        view.wanted.clear();view.center=null;var body=p.chunkPosition();p.connection.send(new ClientboundSetChunkCacheCenterPacket(body.x,body.z));
        view.restore.addAll(normal.stream().sorted(Comparator.comparingLong(k->distance(body,k))).toList());
    }
    private static long distance(ChunkPos pos,long key){var c=new ChunkPos(key);long x=(long)c.x-pos.x,z=(long)c.z-pos.z;return x*x+z*z;}
    static void tick(ServerPlayer p,Set<Long> normal){
        var view=active.get(p.getUUID());if(view==null)return;
        drainLightChanges(view.level);
        if(view.center!=null&&(!p.isCreative()||p.serverLevel().getGameTime()-view.touched>100))close(p,normal);
        if(view.center==null){
            int attempts=Math.min(4,view.restore.size());
            for(int i=0;i<attempts;i++){
                long key=view.restore.removeFirst();
                if(normal.contains(key)&&!view.send(p,key))view.restore.addLast(key);
            }
            if(view.restore.isEmpty())active.remove(p.getUUID());
        }else{
            for(int i=0;i<REQUESTS_PER_TICK&&!view.wanted.isEmpty()&&view.loading.size()<MAX_IN_FLIGHT;i++){
                long key=view.wanted.removeFirst();
                if(view.held.add(key))view.watchLight(key);view.loading.add(key);
                view.level.getChunkSource().addRegionTicket(TICKET,new ChunkPos(key),0,p.getUUID());
                EditorServer.cameraAdded(p,key,normal,view.held);
            }
            // Full chunk packets also carry the new heightmap, block entities and
            // light. Thousands of writes in one chunk share one bounded update;
            // keep room for newly visible chunks while construction is active.
            int delivered=view.sendTerrain(p,normal,view.loading.isEmpty()?3:2);
            delivered+=view.sendLight(p,normal,view.loading.isEmpty()?PACKETS_PER_TICK-delivered:Math.min(2,PACKETS_PER_TICK-delivered));
            for(var it=view.loading.iterator();it.hasNext()&&delivered<PACKETS_PER_TICK;){
                long key=it.next();
                if(view.send(p,key)){
                    if(view.viewRequest!=null&&!normal.contains(key))view.sentRemoteChunk=true;
                    it.remove();view.lightDirty.remove(key);view.terrainDirty.remove(key);delivered++;
                }
            }
            // Only newly subscribed camera-only columns qualify. Terrain edits,
            // light resends, body restoration and keepalives do not arm this.
            if(view.sentRemoteChunk&&view.viewRequest!=null&&!view.viewRequest.equals(view.acknowledgedView)
                    &&view.wanted.isEmpty()&&view.loading.isEmpty()){
                var reply=EditorNetwork.message("cameraChunksSent");
                reply.putUUID("ViewRequest",view.viewRequest);reply.putLong("Center",view.center.toLong());reply.putInt("Radius",view.radius);
                EditorNetwork.tell(p,reply);
                view.acknowledgedView=view.viewRequest;
            }
        }
    }
    private boolean send(ServerPlayer p,long key){
        var pos=new ChunkPos(key);var chunks=level.getChunkSource();var chunk=chunks.getChunkNow(pos.x,pos.z);
        if(chunk==null||!chunk.isLightCorrect())return false;
        p.connection.send(new ClientboundLevelChunkWithLightPacket(chunk,chunks.getLightEngine(),null,null));return true;
    }
    private int sendTerrain(ServerPlayer player,Set<Long> normal,int budget){
        int sent=0,attempts=Math.min(64,terrainDirty.size());
        for(int i=0;i<attempts&&sent<budget;i++){
            var it=terrainDirty.iterator();long key=it.next();it.remove();
            if(!held.contains(key)||normal.contains(key)||loading.contains(key))continue;
            if(send(player,key)){lightDirty.remove(key);sent++;}
            else terrainDirty.add(key);
        }
        return sent;
    }
    private int sendLight(ServerPlayer player,Set<Long> normal,int budget){
        int sent=0,attempts=Math.min(64,lightDirty.size());
        for(int i=0;i<attempts&&sent<budget;i++){
            var it=lightDirty.iterator();long key=it.next();it.remove();
            if(!held.contains(key)||normal.contains(key))continue;
            var pos=new ChunkPos(key);var chunks=level.getChunkSource();var chunk=chunks.getChunkNow(pos.x,pos.z);
            if(loading.contains(key)||chunk==null||!chunk.isLightCorrect()){lightDirty.add(key);continue;}
            player.connection.send(new ClientboundLightUpdatePacket(pos,chunks.getLightEngine(),null,null));sent++;
        }
        return sent;
    }
    static void forget(UUID id){
        var view=active.remove(id);if(view!=null)for(long key:view.held){
            view.unwatchLight(key);view.level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,id);
        }
    }
    static void levelRemoved(ServerLevel level){
        lightChanges.remove(level);active.values().removeIf(view->view.level==level);
    }
    static void clear(){for(var id:List.copyOf(active.keySet()))forget(id);lightChanges.clear();}
}
