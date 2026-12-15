package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Clear the original vegetation when the roof excavation removes its last supporting soil voxel. */
final class TunnelSurface {
    static void clearUnsupportedGrowth(ServerLevel level,SpatialRoads.Geometry geometry,TerrainEdits.View view,
                                       Map<BlockPos,TerrainEdits.Delta> changes){
        var edge=geometry.segment().edge();
        if(edge.excavation().spans().stream().noneMatch(RoadCut.Span::roof))return;
        var shell=new HashMap<Footprint.Cell,double[]>();
        double outer=edge.profile().width()/2+RoadCut.LINING;
        for(var part:geometry.fixtures()){
            var run=part.lining();
            // The retaining walls extend past the narrower roof. The top of each actual concrete
            // panel follows the curvature, taper, grade and recess above its illuminated strip.
            if(run==null||part.surface()!=RoadFixtures.Surface.CONCRETE||run.left() < -outer-1e-6||run.right()>outer+1e-6)continue;
            for(var top:part.collision()){
                var cells=new HashSet<Footprint.Cell>();
                Footprint.visit(new Footprint.Triangle(top.a(),top.b(),top.c()),cells,16384);
                for(var cell:cells){
                    var h=top.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);
                    if(h!=null)shell.merge(cell,h,(a,b)->{a[0]=Math.min(a[0],b[0]);a[1]=Math.max(a[1],b[1]);return a;});
                }
            }
        }
        var logs=new HashSet<BlockPos>();
        for(var entry:shell.entrySet()){
            var cell=entry.getKey();var h=entry.getValue();
            int low=Math.max(level.getMinBuildHeight(),(int)Math.floor(h[0])-1);
            int high=Math.min(level.getMaxBuildHeight()-1,(int)Math.ceil(h[1]-1e-7));
            for(int y=low;y<=high;y++){
                var at=new BlockPos(cell.x(),y,cell.z());
                var vegetation=view.at(at).block();
                if(!growth(vegetation)&&!vegetation.is(BlockTags.LOGS))continue;
                var support=remaining(at.below(),view,changes);
                if(!support.isAir()&&!support.is(Blocks.LIGHT))continue;
                // Double plants and trunks can extend several untouched cells above the roof.
                for(var p=at;p.getY()<level.getMaxBuildHeight();p=p.above()){
                    var original=view.at(p);var state=original.block();
                    if(state.is(BlockTags.LOGS))logs.add(p);
                    else if(!growth(state))break;
                    TerrainEdits.add(edge,changes,p,original,TerrainEdits.AIR);
                }
            }
        }
        if(!logs.isEmpty())clearOrphanLeaves(level,edge,view,changes,logs);
    }
    private static boolean growth(BlockState state){
        return state.getBlock() instanceof BushBlock||state.is(BlockTags.FLOWERS);
    }
    private static BlockState remaining(BlockPos p,TerrainEdits.View view,Map<BlockPos,TerrainEdits.Delta> changes){
        var planned=changes.get(p);return (planned==null?view.at(p):planned.after()).block();
    }
    private static boolean naturalLeaf(BlockState state){
        return state.is(BlockTags.LEAVES)&&state.hasProperty(LeavesBlock.PERSISTENT)&&!state.getValue(LeavesBlock.PERSISTENT);
    }
    private static void clearOrphanLeaves(ServerLevel level,RoadGraph.Edge edge,TerrainEdits.View view,
                                          Map<BlockPos,TerrainEdits.Delta> changes,Set<BlockPos> removedLogs){
        // Vanilla leaves are sustained through at most six adjacent leaf blocks. Keep a canopy
        // shared with a surviving trunk and leave player-placed persistent leaves untouched.
        var affected=new HashSet<BlockPos>();
        Set<BlockPos> front=removedLogs;
        for(int distance=1;distance<=6&&!front.isEmpty();distance++){
            var next=new HashSet<BlockPos>();
            for(var p:front)for(var d:Direction.values()){
                var q=p.relative(d);
                if(level.hasChunkAt(q)&&naturalLeaf(remaining(q,view,changes))&&affected.add(q))next.add(q);
            }
            front=next;
        }
        var supported=new HashMap<BlockPos,Integer>();var queue=new ArrayDeque<BlockPos>();
        for(var p:affected)for(var d:Direction.values()){
            var q=p.relative(d);int distance=7;
            if(!level.hasChunkAt(q))distance=1;
            else{
                var state=remaining(q,view,changes);
                if(state.is(BlockTags.LOGS))distance=1;
                else if(!affected.contains(q)&&state.hasProperty(LeavesBlock.DISTANCE))distance=state.getValue(LeavesBlock.DISTANCE)+1;
            }
            if(distance<=6&&distance<supported.getOrDefault(p,7)){supported.put(p,distance);queue.add(p);}
        }
        while(!queue.isEmpty()){
            var p=queue.remove();int distance=supported.get(p)+1;
            if(distance>6)continue;
            for(var d:Direction.values()){
                var q=p.relative(d);
                if(affected.contains(q)&&distance<supported.getOrDefault(q,7)){supported.put(q,distance);queue.add(q);}
            }
        }
        for(var p:affected)if(!supported.containsKey(p))TerrainEdits.add(edge,changes,p,view.at(p),TerrainEdits.AIR);
    }
    private TunnelSurface(){}
}
