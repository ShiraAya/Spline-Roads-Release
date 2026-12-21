package com.sora.splineroads.editor;

import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;

/** Forget old voxelized road silhouettes in previously visited DH terrain. Existing
 * chunks are offered once, as they become available. No world generation or block writes. */
@net.neoforged.fml.common.EventBusSubscriber(modid="splineroads")
public final class LegacyDhTiles extends SavedData {
    private static final Map<ServerLevel,LegacyDhTiles> active=new WeakHashMap<>();
    private final Set<Long> remaining=new HashSet<>(),available=new LinkedHashSet<>();
    private static boolean dh(){return DhVersion.selected() == DhVersion.LEGACY;}
    private static LegacyDhTiles read(CompoundTag tag){var result=new LegacyDhTiles();for(long k:tag.getLongArray("Chunks"))result.remaining.add(k);return result;}
    @Override public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries){tag.putLongArray("Chunks",remaining.stream().mapToLong(Long::longValue).toArray());return tag;}
    private static LegacyDhTiles start(ServerLevel level){
        var data=new LegacyDhTiles();
        var folder=DimensionType.getStorageFolder(level.dimension(),level.getServer().getWorldPath(LevelResource.ROOT)).resolve("data");
        // Fresh worlds have no pre-existing road graph/DH terrain repository to migrate.
        if(Files.exists(folder.resolve("splineroads_graph.dat"))&&Files.exists(folder.resolve("DistantHorizons.sqlite"))){
            var index=GraphStorage.in(level).spatial;
            for(var id:index.mapRoadIds())data.remaining.addAll(index.get(id).chunks());
        }
        data.setDirty();return data;
    }
    @SubscribeEvent public static void tick(net.neoforged.neoforge.event.tick.LevelTickEvent.Post e){
        if(!(e.getLevel() instanceof ServerLevel level)||!dh())return;
        var state=active.get(level);
        if(state==null){
            state=level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(()->start(level),(data, registries) -> LegacyDhTiles.read(data)),"splineroads_dh_vector_v1");
            active.put(level,state);
            for(long k:state.remaining)if(level.getChunkSource().getChunkNow((int)k,(int)(k>>32))!=null)state.available.add(k);
        }
        if(state.available.isEmpty()||(level.getGameTime()&3)!=0)return;
        var before=new LinkedHashSet<Long>();
        for(long k:state.available){before.add(k);if(before.size()==2)break;}
        var processing=new LinkedHashSet<>(before);
        DhMapRefresh.submit(level,processing);
        before.removeAll(processing);
        for(long k:before){
            state.available.remove(k);
            if(level.getChunkSource().getChunkNow((int)k,(int)(k>>32))!=null){state.remaining.remove(k);state.setDirty();}
        }
    }
    @SubscribeEvent public static void load(ChunkEvent.Load e){
        if(e.getLevel() instanceof ServerLevel level&&dh()){
            var state=active.get(level);long key=e.getChunk().getPos().toLong();
            if(state!=null&&state.remaining.contains(key))state.available.add(key);
        }
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e){if(e.getLevel() instanceof ServerLevel s)active.remove(s);}
}
