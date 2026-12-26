package com.sora.splineroads.editor;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

/** One write-ahead record per dimension. Only operations that actually change blocks pay the flush cost. */
final class TerrainJournal {
    private static final TicketType<UUID> SAVE_TICKET=TicketType.create("splineroads_terrain_save",UUID::compareTo);
    private static final Map<ServerLevel,Pending> pending=new java.util.concurrent.ConcurrentHashMap<>();
    private static final String CHUNK_TRANSACTION="SplineRoadsTerrainTransaction";
    static void markSnapshot(ChunkDataEvent.Save event){
        if(!(event.getLevel() instanceof ServerLevel level))return;
        var save=pending.get(level);
        if(save!=null&&save.queued&&save.affected.contains(event.getChunk().getPos()))
            event.getData().putUUID(CHUNK_TRANSACTION,save.id);
    }
    private static final class Pending {
        final UUID id;
        final Set<ChunkPos> affected;
        final ArrayDeque<ChunkPos> chunks;
        final List<CompletableFuture<Void>> writes=new ArrayList<>();
        volatile boolean queued;
        boolean installing;
        boolean holdTicketsUntilFlush;
        RuntimeException failure;
        CompletableFuture<Void> flush;
        Pending(UUID id,List<TerrainEdits.Delta> edits){
            this.id=id;
            var affected=new LinkedHashSet<ChunkPos>();
            for(var edit:edits)affected.add(new ChunkPos(edit.pos()));
            this.affected=Set.copyOf(affected);chunks=new ArrayDeque<>(affected);
        }
    }
    static Path file(ServerLevel level){
        var root=level.getServer().getWorldPath(LevelResource.ROOT);
        return DimensionType.getStorageFolder(level.dimension(),root).resolve("data").resolve("splineroads_terrain_transaction.nbt");
    }
    static UUID begin(ServerLevel level,List<TerrainEdits.Delta> changes){
        return begin(level,changes,false);
    }
    static UUID begin(ServerLevel level,List<TerrainEdits.Delta> changes,boolean interchange){
        if(changes.isEmpty())return null;
        var id=UUID.randomUUID();var tag=new CompoundTag();tag.putUUID("Id",id);tag.put("Changes",TerrainEdits.encode(changes));
        return publish(level,changes,id,tag,interchange,null);
    }
    record Prepared(UUID id,byte[] bytes){}
    // Detached parking deltas only. Publishing remains synchronous and precedes any world edit.
    static Prepared prepare(List<TerrainEdits.Delta> changes)throws IOException{
        return prepare(changes,false);
    }
    static Prepared prepare(List<TerrainEdits.Delta> changes,boolean zone)throws IOException{
        var id=UUID.randomUUID();var tag=new CompoundTag();
        tag.putUUID("Id",id);tag.put("Changes",TerrainEdits.encode(changes));
        if(zone)tag.putBoolean("Zone",true);
        var data=new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag,data);
        return new Prepared(id,data.toByteArray());
    }
    static UUID begin(ServerLevel level,List<TerrainEdits.Delta> changes,Prepared ready){
        if(ready==null)return begin(level,changes);
        return publish(level,changes,ready.id,null,false,ready.bytes);
    }
    private static UUID publish(ServerLevel level,List<TerrainEdits.Delta> changes,UUID id,CompoundTag tag,boolean interchange,byte[] compressed){
        var target=file(level);
        finishQueued(level);
        if(Files.exists(target))throw new IllegalStateException("该维度还有待恢复的挖填事务");
        try{
            Files.createDirectories(target.getParent());
            Path tmp=Files.createTempFile(target.getParent(),"sr-transaction-",".tmp");
            try{
                if(compressed!=null)Files.write(tmp,compressed);
                else if(interchange)CheckpointCompression.write(tag,tmp);
                else NbtIo.writeCompressed(tag,tmp);
                try(var channel=FileChannel.open(tmp,StandardOpenOption.WRITE)){channel.force(true);}
                Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE);
            }finally{Files.deleteIfExists(tmp);}
        }catch(IOException ex){throw new IllegalStateException("无法保存挖填事务："+ex.getMessage(),ex);}
        pending.put(level,new Pending(id,changes));
        return id;
    }
    /** Keep the write-ahead record until the graph cursor and all affected chunk snapshots are durable. */
    // Zone pages can take several ticks to install. Never mark a partially
    // installed page durable if another editor operation requests a checkpoint.
    static void zoneInstalling(ServerLevel level,boolean active){
        pending.get(level).installing=active;
    }
    static void queueCheckpoint(ServerLevel level){queueCheckpoint(level,null);}
    static void queueCheckpoint(ServerLevel level,GraphStorage interchange){
        var save=pending.get(level);
        if(save==null||save.queued||save.installing)return;
        for(var pos:save.chunks)level.getChunkSource().addRegionTicket(SAVE_TICKET,pos,0,save.id);
        save.holdTicketsUntilFlush=interchange!=null;
        save.queued=true;
        try{
            if(interchange==null)level.getDataStorage().save();
            else {
                interchange.saveInterchangeCheckpoint(level);
                // The graph cursor is durable. Submit the first bounded chunk batch
                // while this section is still loaded, before waiting for another tick.
                writeNextChunks(level,save);
            }
        }
        catch(RuntimeException error){failed(save,error);}
    }
    private static void failed(Pending save,RuntimeException error){
        save.failure=error;
        com.mojang.logging.LogUtils.getLogger().error("Road construction checkpoint failed, retaining the terrain journal",error);
    }
    static boolean advanceCheckpoint(ServerLevel level){
        var save=pending.get(level);
        if(save==null||!save.queued)return true;
        if(save.failure!=null)return false;
        try{return writeNextChunks(level,save);}
        catch(RuntimeException error){
            failed(save,error);
            return false;
        }
    }
    private static boolean writeNextChunks(ServerLevel level,Pending save){
        var chunks=level.getChunkSource();
        var scanner=chunks.chunkMap.chunkScanner();
        // An entire interchange can span hundreds of dirty chunks. Feed
        // vanilla's I/O worker continuously in bounded server-thread slices.
        // The transaction marker, individual write futures and fsync barrier
        // are identical to those used by a single section.
        long until=System.nanoTime()+(save.holdTicketsUntilFlush?15_000_000:3_000_000);
        while(!save.chunks.isEmpty()){
            var pos=save.chunks.getFirst();
            var chunk=chunks.getChunkNow(pos.x,pos.z);
            if(chunk==null)chunk=level.getChunk(pos.x,pos.z);
            level.getPoiManager().flush(pos);
            var data=ChunkSerializer.write(level,chunk);
            NeoForge.EVENT_BUS.post(new ChunkDataEvent.Save(chunk,level,data));
            if(scanner instanceof IOWorker worker)save.writes.add(worker.store(pos,data));
            else save.writes.add(chunks.chunkMap.write(pos,data));
            save.chunks.removeFirst();
            if(!save.holdTicketsUntilFlush)chunks.removeRegionTicket(SAVE_TICKET,pos,0,save.id);
            if(!save.chunks.isEmpty()&&System.nanoTime()>=until)return false;
        }
        if(save.flush==null){
            if(scanner instanceof IOWorker worker)save.writes.add(worker.synchronize(true));
            else{
                chunks.chunkMap.flushWorker();
                for(var pos:save.affected)if(!savedWith(level,pos,save.id))throw new IllegalStateException("区块提交标记未落盘 "+pos);
            }
            save.flush=CompletableFuture.allOf(save.writes.toArray(CompletableFuture[]::new));
        }
        if(!save.flush.isDone())return false;
        save.flush.join();
        // Keep freshly submitted interchange chunks from unloading and entering vanilla's
        // save queue again while its I/O worker is still draining this checkpoint.
        if(save.holdTicketsUntilFlush)for(var pos:save.affected)chunks.removeRegionTicket(SAVE_TICKET,pos,0,save.id);
        clear(level);return true;
    }
    static void finishQueued(ServerLevel level){
        var save=pending.get(level);
        if(save==null||!save.queued)return;
        while(!advanceCheckpoint(level)){
            if(save.failure!=null)throw new IllegalStateException("区块存盘失败，已保留恢复日志；请检查磁盘后重新载入存档",save.failure);
            if(save.flush!=null)save.flush.handle((ignored,error)->null).join();
        }
    }
    static boolean checkpointFailed(ServerLevel level){
        var save=pending.get(level);return save!=null&&save.failure!=null;
    }
    private static void clear(ServerLevel level){
        try{Files.delete(file(level));pending.remove(level);}
        catch(IOException ex){throw new IllegalStateException("无法清理已保存的挖填事务",ex);}
    }
    static void checkpoint(ServerLevel level){
        queueCheckpoint(level);finishQueued(level);
    }
    private static boolean savedWith(ServerLevel level,ChunkPos pos,UUID id){
        return level.getChunkSource().chunkMap.read(pos).join()
                .filter(t->t.hasUUID(CHUNK_TRANSACTION)&&id.equals(t.getUUID(CHUNK_TRANSACTION))).isPresent();
    }
    static void forget(ServerLevel level){pending.remove(level);}
    static void recover(ServerLevel level,GraphStorage store){recover(level,store,Integer.MAX_VALUE);}
    static void recover(ServerLevel level,GraphStorage store,int written){
        var target=file(level);if(!Files.exists(target))return;
        try{
            var t=NbtIo.readCompressed(target,net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            var page=t.contains("Metro")?MetroPage.decode(t):null;
            var changes=page==null?TerrainEdits.decode(t.getList("Changes",Tag.TAG_COMPOUND)):page.changes(t.getBoolean("Undo"));
            var id=t.getUUID("Id");boolean committed=id.equals(store.lastTerrainTransaction);
            if(page!=null&&written==Integer.MAX_VALUE){
                store.metro.reconcile(page,committed!=t.getBoolean("Undo"),t.getBoolean("MetroForced"));store.setDirty();
            }
            if(!committed&&written<changes.size())changes=changes.subList(0,written);
            var save=new Pending(id,changes);
            var complete=new HashSet<ChunkPos>();
            if(committed)for(var pos:save.affected)if(savedWith(level,pos,id))complete.add(pos);
            var needed=new ArrayList<TerrainEdits.Delta>();int laterEdits=0;
            for(var delta:changes){
                if(complete.contains(new ChunkPos(delta.pos())))continue;
                var d=committed?delta:delta.reversed();
                level.getChunkAt(d.pos());var actual=TerrainEdits.State.raw(level,d.pos());
                if(actual.equals(d.after()))continue;
                // A failed live metro build may have acquired Forge metadata
                // on a plate it just installed. Revert only its exact raster.
                // Existing plates, restarts and all other journals stay strict.
                if(!actual.equals(d.before())&&!(page!=null&&!committed&&written!=Integer.MAX_VALUE
                        &&!t.getBoolean("Undo")&&MetroBed.sameRaster(d.before(),actual))){
                    if(committed||t.getBoolean("Zone")||t.contains("Lot")){laterEdits++;continue;}
                    throw new IllegalStateException("恢复遇到外部修改："+d.pos().toShortString());
                }
                needed.add(d);
            }
            if(laterEdits>0)com.mojang.logging.LogUtils.getLogger().warn("Preserved {} subsequent block edits during road recovery",laterEdits);
            TerrainEdits.write(level,needed);pending.put(level,save);checkpoint(level);
        }catch(IOException ex){throw new IllegalStateException("无法读取挖填事务",ex);}
    }
    private TerrainJournal(){}
}
