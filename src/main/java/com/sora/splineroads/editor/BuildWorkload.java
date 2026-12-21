package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/** Per-level estimates are calibrated by completed server work. Resource bounds remain hard limits on an individual section. */
final class BuildWorkload {
    static final class NeedsChunks extends IllegalArgumentException {
        final long chunk;
        NeedsChunks(net.minecraft.core.BlockPos at){super("正在等待地形区块");chunk=new ChunkPos(at).toLong();}
    }
    private double nanoPerProbe=180;
    private double nanoPerWrite=12_000;
    private boolean probeMeasured,writeMeasured;
    private long available(ServerLevel level){
        double occupied=level.getServer().getAverageTickTimeNanos() / 1_000_000.0;
        return (long)(Math.max(5,Math.min(38,50-occupied))*1_000_000);
    }
    boolean queueBeforeMesh(ServerLevel level,RoadGraph.Segment road){
        var c=road.curve();
        double length=c.start().distance(c.out())+c.out().distance(c.in())+c.in().distance(c.end());
        double columns=length*(road.edge().profile().width()+1);
        return columns>16_384||columns*Math.ceil(road.edge().clearance())*nanoPerProbe>available(level);
    }
    static boolean intersectsBorder(net.minecraft.world.level.border.WorldBorder border,long key){
        int x=ChunkPos.getX(key)<<4,z=ChunkPos.getZ(key)<<4;
        return x+16>border.getMinX() && x<border.getMaxX() && z+16>border.getMinZ() && z<border.getMaxZ();
    }
    boolean missing(ServerLevel level,SpatialRoads.Geometry g){
        for(long chunk:g.chunks())if(intersectsBorder(level.getWorldBorder(),chunk)&&level.getChunkSource().getChunkNow(ChunkPos.getX(chunk),ChunkPos.getZ(chunk))==null)return true;
        return false;
    }
    boolean queueWrites(ServerLevel level,int count){return count*nanoPerWrite>available(level);}
    void planned(SpatialRoads.Geometry g,long nanos){
        double probes=Math.max(1,g.cells().size()*Math.ceil(g.segment().edge().clearance()));
        double sample=nanos/probes;
        nanoPerProbe=probeMeasured?.85*nanoPerProbe+.15*sample:sample;probeMeasured=true;
    }
    void wrote(int blocks,long nanos){
        if(blocks==0)return;double sample=(double)nanos/blocks;
        nanoPerWrite=writeMeasured?.85*nanoPerWrite+.15*sample:sample;writeMeasured=true;
    }
}
