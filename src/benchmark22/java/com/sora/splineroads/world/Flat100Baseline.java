package com.sora.splineroads.world;

import com.sora.splineroads.SplineRoads;
import com.sora.splineroads.core.RoadGeometry;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.nio.file.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

/** Compile only against the 2.2 tag in an isolated checkout. Never bundled in 3.0. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class Flat100Baseline {
    @GameTest(template="flat_plot",timeoutTicks=16000)
    public static void hundredMeters(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(4,4,6));var base=new BlockPos(origin.getX(),level.getMaxBuildHeight()-32,origin.getZ());
        level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_RANDOMTICKING).set(0,level.getServer());
        for(int i=-9;i<=108;i++)for(int z=-9;z<=9;z++){
            for(int y=-4;y<-1;y++)level.setBlock(base.offset(i,y,z),Blocks.DIRT.defaultBlockState(),2);
            level.setBlock(base.offset(i,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for(int y=0;y<8;y++)level.setBlock(base.offset(i,y,z),Blocks.AIR.defaultBlockState(),2);
        }
        var end=base.offset(100,0,0);
        class Run implements Runnable{
            int round;long start;CompletableFuture<RoadRecord> current;
            final List<String> rows=new ArrayList<>(List.of("round,submit_to_world_commit_ms"));
            public void run(){
                if(current!=null&&!current.isDone())return;
                if(current!=null){
                    var road=current.join();double ms=(System.nanoTime()-start)/1e6;
                    rows.add(String.format(Locale.ROOT,"%d,%.3f",round,ms));
                    try{Files.write(Path.of("baseline-100m.csv"),rows);}catch(java.io.IOException ex){throw new RuntimeException(ex);}
                    RoadData.get(level).remove(level,null,road.id());round++;
                }
                if(round==25){h.succeed();return;}
                for(var pos:List.of(base,end)){
                    level.setBlock(pos,SplineRoads.NODE.get().defaultBlockState(),18);
                    var marker=(NodeEntity)level.getBlockEntity(pos);marker.owner=new UUID(0,0);marker.heightExplicit=true;marker.offsetY=0;marker.yaw=90;marker.setChanged();
                }
                var settings=new RoadGeometry.Settings(RoadGeometry.Mode.STRAIGHT,RoadGeometry.Style.O2_YELLOW,9,1,.35,90);
                start=System.nanoTime();current=RoadBuildJobs.connect(level,null,base,end,settings,null,false,false,false,List.of());

            }
        }
        h.onEachTick(new Run());
    }
}
