package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Inject interruptions at the two sides of the graph checkpoint in a disposable GameTest world. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class UltraRecoveryTests {
    private static final int[] BOXES={0,0,0,2048,1280,4096,2048,0,0,4096,1536,4096};

    private static TerrainEdits.State deck(BlockPos pos){
        var tag=new CompoundTag();
        tag.putString("id","splineroads:deck_shape");
        tag.putInt("x",pos.getX());tag.putInt("y",pos.getY());tag.putInt("z",pos.getZ());
        tag.putIntArray("Boxes",BOXES.clone());
        return new TerrainEdits.State(RoadCollisionBlocks.SHAPED.get().defaultBlockState(),tag);
    }

    private static GraphStorage savedGraph(ServerLevel level) throws IOException {
        var graph=TerrainJournal.file(level).resolveSibling("splineroads_graph.dat");
        return GraphStorage.read(NbtIo.readCompressed(graph.toFile()).getCompound("data"));
    }

    private static void recoverFromDisk(ServerLevel level) throws IOException {
        TerrainJournal.forget(level);
        var saved=savedGraph(level);
        try{TerrainJournal.recover(level,saved);}
        finally{saved.spatial.close();}
    }

    private static void checkDisk(GameTestHelper h,List<TerrainEdits.Delta> edits,UUID id) throws IOException {
        var level=h.getLevel();
        h.assertTrue(!Files.exists(TerrainJournal.file(level)),"区块刷盘后仍有未清理的恢复日志");
        var saved=savedGraph(level);
        try{h.assertTrue(id.equals(saved.lastTerrainTransaction),"磁盘路网提交标记不匹配");}
        finally{saved.spatial.close();}
        for(var edit:edits){
            var pos=edit.pos();
            var chunk=level.getChunkSource().chunkMap.read(new ChunkPos(pos)).join().orElseThrow();
            h.assertTrue(chunk.hasUUID("SplineRoadsTerrainTransaction")&&id.equals(chunk.getUUID("SplineRoadsTerrainTransaction")),
                    "磁盘区块提交标记不匹配 "+pos);
            var entity=chunk.getList("block_entities",Tag.TAG_COMPOUND).stream().map(t->(CompoundTag)t)
                    .filter(t->t.getInt("x")==pos.getX()&&t.getInt("y")==pos.getY()&&t.getInt("z")==pos.getZ()).findFirst();
            if(edit.after().data()!=null)
                h.assertTrue(entity.filter(t->t.getString("id").equals("splineroads:deck_shape")
                        &&Arrays.equals(t.getIntArray("Boxes"),BOXES)).isPresent(),"异形路面碰撞数据未落盘 "+pos);
            else h.assertTrue(entity.isEmpty(),"不该保留路面方块实体 "+pos);
        }
    }

    // A separate batch keeps this dimension's sole journal private throughout fault injection.
    @GameTest(template="flat_plot",batch="ultra_interchange_recovery",timeoutTicks=200)
    public static void recoverInterchangeAcrossThreeChunks(GameTestHelper h) throws IOException {
        var level=h.getLevel();var store=GraphStorage.in(level);
        TerrainJournal.finishQueued(level);
        var journal=TerrainJournal.file(level);
        var a=h.absolutePos(new BlockPos(3,8,3)).atY(level.getMaxBuildHeight()-42);
        var b=a.offset(16,0,0);var c=a.offset(32,0,0);
        for(var pos:List.of(a,b,c)){
            level.getChunkAt(pos);
            h.assertTrue(level.getBlockState(pos).isAir(),"恢复测试需要空白场地 "+pos);
        }
        var edits=List.of(new TerrainEdits.Delta(a,TerrainEdits.AIR,deck(a)),
                new TerrainEdits.Delta(b,TerrainEdits.AIR,deck(b)),
                new TerrainEdits.Delta(c,TerrainEdits.AIR,new TerrainEdits.State(Blocks.LIGHT.defaultBlockState(),null)));

        // Only one chunk was written. The old on-disk graph still owns the world.
        store.setDirty();store.saveInterchangeCheckpoint(level);
        TerrainJournal.begin(level,edits,true);
        TerrainEdits.write(level,edits.subList(0,1));
        h.assertTrue(RoadCollisionBlocks.isDeck(level.getBlockState(a))&&Files.exists(journal),"写前日志或首区块缺失");
        level.setBlockAndUpdate(c,Blocks.GOLD_BLOCK.defaultBlockState());
        try{recoverFromDisk(level);h.fail("未提交事务遇到外部修改应停止并保留日志");}
        catch(IllegalStateException expected){
            h.assertTrue(expected.getMessage().contains(c.toShortString())&&Files.exists(journal)
                    &&level.getBlockState(c).is(Blocks.GOLD_BLOCK),"回滚冲突丢失位置、日志或外部修改");
        }
        level.setBlockAndUpdate(c,Blocks.AIR.defaultBlockState());
        recoverFromDisk(level);
        h.assertTrue(!Files.exists(journal)&&edits.stream().allMatch(d->TerrainEdits.State.raw(level,d.pos()).equals(d.before())),
                "路网未提交时未完整回滚异形路面");

        // The graph was saved, but one deck never reached the world and a player changed the third chunk.
        var partial=TerrainJournal.begin(level,edits,true);
        TerrainEdits.write(level,edits.subList(0,1));
        store.lastTerrainTransaction=partial;store.setDirty();store.saveInterchangeCheckpoint(level);
        level.setBlockAndUpdate(c,Blocks.GOLD_BLOCK.defaultBlockState());
        recoverFromDisk(level);
        checkDisk(h,edits,partial);
        for(var pos:List.of(a,b))h.assertTrue(level.getBlockEntity(pos) instanceof RoadCollisionBlocks.Cell
                &&!RoadCollisionBlocks.shapedCell(level,pos).isEmpty(),"恢复后路面无碰撞 "+pos);
        h.assertTrue(level.getBlockState(c).is(Blocks.GOLD_BLOCK),"补齐缺失区块时覆盖了外部修改");

        // Exercise the regular interchange checkpoint too. Recreate a crash after flush but before WAL unlink.
        var remove=List.of(a,b,c).stream().map(p->new TerrainEdits.Delta(p,TerrainEdits.State.raw(level,p),TerrainEdits.AIR)).toList();
        var complete=TerrainJournal.begin(level,remove,true);
        var stale=Files.readAllBytes(journal);
        TerrainEdits.write(level,remove);
        store.lastTerrainTransaction=complete;store.setDirty();
        TerrainJournal.queueCheckpoint(level,store);TerrainJournal.finishQueued(level);
        checkDisk(h,remove,complete);
        // Returning exactly to the previous block state is distinguishable only via the persisted chunk marker.
        level.setBlockAndUpdate(c,Blocks.GOLD_BLOCK.defaultBlockState());
        for(int attempt=0;attempt<2;attempt++){
            Files.write(journal,stale);
            recoverFromDisk(level);
            h.assertTrue(!Files.exists(journal)&&level.getBlockState(a).isAir()&&level.getBlockState(b).isAir()
                    &&level.getBlockState(c).is(Blocks.GOLD_BLOCK),"重复恢复覆盖了已落盘区块的后续修改");
        }
        level.setBlockAndUpdate(c,Blocks.AIR.defaultBlockState());
        h.succeed();
    }
    private UltraRecoveryTests(){}
}
