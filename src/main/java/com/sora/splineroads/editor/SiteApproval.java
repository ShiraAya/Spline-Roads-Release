package com.sora.splineroads.editor;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Retained only by the server-side, single-use survey and its consuming job.
 *  Same traversal as the column planner. No client-provided hashes, no world
 *  reference, no chunk-wide invalidation. Keep actual, not canonical, states
 *  in the edit journal. A default-state or block-id comparison is insufficient
 *  for signs, storage, orientation, waterlogging and player-placed leaves. */
final class SiteApproval {
    private final LongArrayList cells = new LongArrayList();
    private final ArrayList<BlockState> states = new ArrayList<>();
    private final Map<Long,CompoundTag> entities = new HashMap<>();
    private Map<BlockPos,TerrainEdits.State> pavement;

    private static BlockState stable(BlockState s) {
        if(s.isAir() || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN)
           || s.is(Blocks.LARGE_FERN) || s.is(Blocks.SNOW)) return null;
        if(s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT)) return Blocks.DIRT.defaultBlockState();
        if((s.getBlock() instanceof LeavesBlock || s.is(BlockTags.LEAVES)) && s.hasProperty(LeavesBlock.PERSISTENT)
           && s.hasProperty(LeavesBlock.DISTANCE))
            return s.setValue(LeavesBlock.DISTANCE,1);
        if((s.is(Blocks.WATER)||s.is(Blocks.LAVA))&&!s.getFluidState().isSource())
            return s.setValue(LiquidBlock.LEVEL,1);
        if(s.hasProperty(CropBlock.AGE) && s.getBlock() instanceof CropBlock) return s.setValue(CropBlock.AGE,0);
        return s;
    }
    static boolean natural(TerrainEdits.State a, TerrainEdits.State b) {
        return a.data()==null && b.data()==null && !a.block().hasBlockEntity() && !b.block().hasBlockEntity()
            && (stable(a.block())==stable(b.block()) || (decays(a.block()) && b.block().isAir()));
    }
    static final class Refresh extends IllegalArgumentException {
        Refresh(String message){super(message);}
    }
    private static boolean decays(BlockState state){
        return state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT);
    }
    private int skipDecay(net.minecraft.server.level.ServerLevel level,int i,long until){
        while(i<cells.size() && cells.getLong(i)!=until && decays(states.get(i)) &&
              level.getBlockState(BlockPos.of(cells.getLong(i))).isAir())i++;
        return i;
    }
    static StreetZone.Facility conflict(BlockPos p) {
        return new StreetZone.Facility("预览后该位置已改变，请复查",p.immutable());
    }
    void record(BlockPos p,BlockState state,CompoundTag data) {
        var sample=stable(state);
        if(sample==null)return;
        cells.add(p.asLong()); states.add(sample);
        if(data!=null)entities.put(p.asLong(),data);
    }
    int compare(net.minecraft.server.level.ServerLevel level,int i, BlockPos p, BlockState state, CompoundTag data) {
        var sample=stable(state);
        if(sample==null)return i;
        i=skipDecay(level,i,p.asLong());
        if(i>=cells.size())throw conflict(p);
        long prior=cells.getLong(i);
        if(prior!=p.asLong()){
            var old=BlockPos.of(prior);
            // Within a column a new block can precede the old one. Report
            // that site, not the first block of the following column.
            throw conflict(stable(level.getBlockState(old))==states.get(i)?p:old);
        }
        if(states.get(i)!=sample || !Objects.equals(data,entities.get(prior)))throw conflict(p);
        return i+1;
    }
    void finish(net.minecraft.server.level.ServerLevel level,int i) {
        i=skipDecay(level,i,Long.MIN_VALUE);
        if(i<cells.size())throw conflict(BlockPos.of(cells.getLong(i)));
    }
    void inheritRoad(SiteApproval previous){if(previous!=null)pavement=previous.pavement;}
    void road(List<TerrainEdits.Delta> edits){
        pavement=new HashMap<>();
        for(var d:edits)pavement.put(d.pos(),d.before());
    }
    void checkRoad(List<TerrainEdits.Delta> edits){
        if(pavement==null)return;
        for(var d:edits){
            var old=pavement.getOrDefault(d.pos(),TerrainEdits.AIR);
            if(!old.equals(d.before())&&!natural(old,d.before()))throw conflict(d.pos());
        }
    }
}
