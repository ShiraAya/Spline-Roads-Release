package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class TerrainTransactionTests {
    @GameTest(template="flat_plot",timeoutTicks=100)
    public static void queuedCheckpointWritesAffectedChunksAndGraph(GameTestHelper h) throws java.io.IOException {
        var level=h.getLevel();var store=GraphStorage.in(level);
        var first=h.absolutePos(new BlockPos(3,8,3));var second=first.offset(33,0,0);
        var edits=new ArrayList<TerrainEdits.Delta>();
        for(var pos:List.of(first,second)){
            level.getChunkAt(pos);
            var tag=new CompoundTag();tag.putString("id","minecraft:barrel");tag.putString("CustomName","\"SR checkpoint\"");
            tag.putInt("x",pos.getX());tag.putInt("y",pos.getY());tag.putInt("z",pos.getZ());
            edits.add(new TerrainEdits.Delta(pos,TerrainEdits.State.raw(level,pos),new TerrainEdits.State(Blocks.BARREL.defaultBlockState(),tag)));
        }
        var id=TerrainJournal.begin(level,edits);TerrainEdits.write(level,edits);store.lastTerrainTransaction=id;store.setDirty();
        TerrainJournal.queueCheckpoint(level);
        var file=TerrainJournal.file(level);
        h.assertTrue(java.nio.file.Files.exists(file),"恢复日志必须保留至区块落盘");
        var interrupted=java.nio.file.Files.readAllBytes(file);
        TerrainJournal.finishQueued(level);
        var data=net.minecraft.nbt.NbtIo.readCompressed(file.resolveSibling("splineroads_graph.dat").toFile());
        h.assertTrue(id.equals(data.getCompound("data").getUUID("TerrainTransaction"))&&!java.nio.file.Files.exists(file),"路网提交标记与事务日志不一致");
        for(var pos:List.of(first,second)){
            var saved=level.getChunkSource().chunkMap.read(new net.minecraft.world.level.ChunkPos(pos)).join().orElseThrow();
            h.assertTrue(saved.getList("block_entities",net.minecraft.nbt.Tag.TAG_COMPOUND).stream().map(t->(CompoundTag)t)
                .anyMatch(t->t.getInt("x")==pos.getX()&&t.getInt("y")==pos.getY()&&t.getInt("z")==pos.getZ()&&t.getString("CustomName").contains("SR checkpoint")),
                "已提交区块缺少持久方块实体 "+pos);
        }
        // A stale WAL must not undo subsequent edits to an already-durable chunk.
        level.setBlockAndUpdate(first,edits.get(0).before().block());
        level.setBlockAndUpdate(second,Blocks.GOLD_BLOCK.defaultBlockState());
        java.nio.file.Files.write(file,interrupted);
        TerrainJournal.recover(level,store);
        h.assertTrue(level.getBlockState(first)==edits.get(0).before().block()&&level.getBlockState(second).is(Blocks.GOLD_BLOCK),
                "事务恢复覆盖了新玩家操作");
        TerrainEdits.write(level,edits.stream().map(TerrainEdits.Delta::reversed).toList());
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void previewFillContainersAndHistory(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(5,17,7));
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRTerrainTest"));
        player.moveTo(base.getX(),base.getY(),base.getZ());var store=GraphStorage.in(level);
        for(int x=-1;x<=12;x++)for(int z=-5;z<=5;z++){
            level.setBlock(base.offset(x,-4,z),Blocks.STONE.defaultBlockState(),2);
            for(int y=-3;y<6;y++)level.setBlock(base.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
        }
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX()+10,base.getY(),base.getZ()));
        var c=RoadCurve.line(a.position(),b.position());var chest=base.offset(3,1,0);
        level.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity)level.getBlockEntity(chest)).setItem(7,new ItemStack(Items.EMERALD,13));
        var auto=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.AUTO));
        var g=SpatialRoads.Geometry.of(auto);
        var ch=TerrainEdits.prepare(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(auto)),List.of(g));
        var delta=ch.deltas();h.assertTrue(delta.size()==1&&delta.get(0).pos().equals(chest),"自动结构挖填范围错误");
        var preview=new CompoundTag();TerrainEdits.preview(preview,delta,0);
        h.assertTrue(preview.getInt("Count")==1&&!preview.toString().contains("emerald"),"预览包含容器私有数据或差量错误");
        h.assertTrue(level.getBlockEntity(chest) instanceof ChestBlockEntity,"仅预览就改动世界");
        // A container's NBT can change without setBlock; this must also expire a prepared change.
        ((ChestBlockEntity)level.getBlockEntity(chest)).getItem(7).grow(1);
        try{TerrainEdits.verify(player,delta);h.fail("未检测到容器内容变化");}catch(IllegalStateException expected){}
        ((ChestBlockEntity)level.getBlockEntity(chest)).getItem(7).shrink(1);
        var bedrock=base.offset(8,0,0);level.setBlockAndUpdate(bedrock,Blocks.BEDROCK.defaultBlockState());
        try{TerrainEdits.plan(player,g,pos->TerrainEdits.State.at(level,pos));h.fail("不应挖基岩");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("基岩"),"错误原因应该是基岩");}
        level.setBlockAndUpdate(bedrock,Blocks.AIR.defaultBlockState());
        EditorServer.applyChange(player,store,store.graph.revision(),ch,List.of(g));store.history.record(player.getUUID(),ch);EditorServer.checkpoint(player,ch);
        h.assertTrue(level.getBlockState(chest).isAir()&&com.sora.splineroads.RoadCollisionBlocks.terrain(level,base.below()).isAir(),"挖除或自动留空失败");
        var loaded=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(loaded.terrain.equals(store.terrain),"持久化后方块所有权不同");
        var undo=loaded.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,store,store.graph.revision(),undo,List.of());store.history.applied(player.getUUID(),true);EditorServer.checkpoint(player,undo);
        var inventory=(ChestBlockEntity)level.getBlockEntity(chest);
        h.assertTrue(inventory!=null&&inventory.getItem(7).is(Items.EMERALD)&&inventory.getItem(7).getCount()==13,"撤销未恢复箱子及原槽位物品");
        var redo=store.history.pending(player.getUUID(),false);EditorServer.applyChange(player,store,store.graph.revision(),redo,List.of(g));
        store.history.applied(player.getUUID(),false);EditorServer.checkpoint(player,redo);
        h.assertTrue(level.getBlockState(chest).isAir(),"重做未挖除箱子");
        var ground=new RoadGraph.Segment(a,b,new RoadGraph.Edge(auto.edge().id(),player.getUUID(),a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
        var groundGeom=SpatialRoads.Geometry.of(ground);
        var replace=TerrainEdits.prepare(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(auto),List.of(ground)),List.of(groundGeom));
        h.assertTrue(replace.deltas().stream().anyMatch(d->d.pos().equals(base.offset(2,-3,0))&&d.after().block().is(Blocks.DIRT)),"手动地面未规划填土至地基");
        EditorServer.applyChange(player,store,store.graph.revision(),replace,List.of(groundGeom));EditorServer.checkpoint(player,replace);
        h.assertTrue(level.getBlockState(base.offset(2,-3,0)).is(Blocks.DIRT),"手动地面没有填实");
        var remove=TerrainEdits.prepare(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(ground),List.of()),List.of());
        EditorServer.applyChange(player,store,store.graph.revision(),remove,List.of());EditorServer.checkpoint(player,remove);
        h.assertTrue(level.getBlockState(base.offset(2,-3,0)).isAir()&&level.getBlockEntity(chest) instanceof ChestBlockEntity,"拆除未还原地形和容器");
        h.succeed();
    }

    @GameTest(template="flat_plot")
    public static void replayPartialTerrainWrite(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);var p=h.absolutePos(new BlockPos(3,3,3));
        var stone=new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null);level.setBlockAndUpdate(p,stone.block());level.setBlockAndUpdate(p.east(),stone.block());
        var ds=List.of(new TerrainEdits.Delta(p,stone,TerrainEdits.AIR),new TerrainEdits.Delta(p.east(),stone,TerrainEdits.AIR));
        TerrainJournal.begin(level,ds);TerrainEdits.write(level,List.of(ds.get(0)));TerrainJournal.recover(level,store);
        h.assertTrue(level.getBlockState(p).is(Blocks.STONE)&&level.getBlockState(p.east()).is(Blocks.STONE),"中断事务未回滚");
        store.lastTerrainTransaction=TerrainJournal.begin(level,ds);store.setDirty();TerrainEdits.write(level,List.of(ds.get(0)));
        TerrainJournal.recover(level,store);
        h.assertTrue(level.getBlockState(p).isAir()&&level.getBlockState(p.east()).isAir(),"已提交事务未补齐");
        h.succeed();
    }
}
