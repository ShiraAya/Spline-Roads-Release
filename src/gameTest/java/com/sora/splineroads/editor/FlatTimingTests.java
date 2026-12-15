package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class FlatTimingTests {
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void diagonalSixLaneBuildAndUndo(GameTestHelper h){
        var level=h.getLevel();
        var store=GraphStorage.in(level);
        var owner=UUID.randomUUID();
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(owner,"SR3Diagonal"));
        var origin=h.absolutePos(BlockPos.ZERO);
        double x=origin.getX()-1200.5,z=origin.getZ()-800.375,y=level.getMinBuildHeight()+4;
        double shift=365.7/Math.sqrt(2);
        player.moveTo(x,y,z);
        var base=JunctionWorldTests.street(owner,x,y,z,x+shift,y,z+shift);
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var road=new RoadGraph.Segment(base.start(),base.end(),base.edge().withProfile(section));
        var geometry=SpatialRoads.Geometry.of(road);
        for(long key:geometry.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));

        // Exercise the direct commit that used to reject the diagonal after accepting its preview.
        var candidate=EditorServer.candidate(player,store,geometry);
        var reply=new CompoundTag();
        EditorServer.finish(player,candidate,store,reply);
        h.assertTrue(reply.hasUUID("EndId")&&store.graph.segment(road.edge().id())!=null,"diagonal six-lane road did not commit");
        var undo=candidate.change().reverse();
        EditorServer.applyChange(player,store,store.graph.revision(),undo,List.of());
        EditorServer.checkpoint(player,undo);
        h.assertTrue(store.graph.segment(road.edge().id())==null,"diagonal road did not undo");
        h.succeed();
    }

    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void hundredMeters(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(4,4,6));var base=new BlockPos(origin.getX(),level.getMaxBuildHeight()-32,origin.getZ());
        // Isolated 100 m grass plateau, identical to the tag-2.2 fixture.
        for(int i=-9;i<=108;i++)for(int z=-9;z<=9;z++){
            for(int y=-4;y<-1;y++)level.setBlock(base.offset(i,y,z),Blocks.DIRT.defaultBlockState(),2);
            level.setBlock(base.offset(i,-1,z),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for(int y=0;y<8;y++)level.setBlock(base.offset(i,y,z),Blocks.AIR.defaultBlockState(),2);
        }
        var owner=UUID.randomUUID();var store=GraphStorage.in(level);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(owner,"SR3Timing"));
        player.moveTo(base.getX(),base.getY(),base.getZ());double x=base.getX()+.5,z=base.getZ()+.5,y=base.getY();
        var rows=new ArrayList<>(List.of("round,prepare_and_commit_ms,prepare_ms,commit_ms,block_deltas"));
        class Run implements Runnable{
            int round;
            public void run(){
                long start=System.nanoTime();var road=JunctionWorldTests.street(owner,x,y,z,x+100,y,z);var g=SpatialRoads.Geometry.of(road);
                var c=EditorServer.candidate(player,store,g);long planned=System.nanoTime();
                EditorServer.finish(player,c,store,new CompoundTag());long done=System.nanoTime();
                var count=c.change().deltas().size();
                h.assertTrue(count==0&&Math.abs(road.ribbon().length()-100)<1e-8,"100 米平路负载不一致");
                rows.add(String.format(Locale.ROOT,"%d,%.4f,%.4f,%.4f,%d",round,(done-start)/1e6,(planned-start)/1e6,(done-planned)/1e6,count));
                var undo=c.change().reverse();EditorServer.applyChange(player,store,store.graph.revision(),undo,List.of());EditorServer.checkpoint(player,undo);
                if(++round==25){
                    try{Files.write(Path.of("flat100-server.csv"),rows);}catch(java.io.IOException ex){throw new RuntimeException(ex);}
                    h.succeed();
                }
            }
        }
        h.onEachTick(new Run());
    }
}
