package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class GraphStorageSaveTests {
    @GameTest(template="flat_plot")
    public static void editingPlanningCopyPreservesLiveJunction(GameTestHelper h){
        var data=new CompoundTag();
        data.putInt("Schema",1);
        var live=GraphStorage.read(data);
        var node=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var owner=UUID.randomUUID();
        var east=FourthRoundTests.arm(node,60,0,owner,CrossSection.TWO_LANE);
        var west=FourthRoundTests.arm(node,-60,0,owner,CrossSection.TWO_LANE);
        var south=FourthRoundTests.arm(node,0,60,owner,CrossSection.TWO_LANE);
        for(var arm:List.of(east,west,south)){
            live.graph.insert(live.graph.revision(),arm);
            live.spatial.install(arm);
        }
        var id=east.edge().id();
        var version=live.graph.versionOf(id);
        var before=live.spatial.hub(node.id());
        var fork=live.planningCopy();
        h.assertTrue(before!=null && fork.spatial.hub(node.id())==before && fork.graph.versionOf(id)==version,
                "预检复制遗漏既有路口或路段版本");
        fork.graph.replace(fork.graph.revision(),List.of(east),List.of(),owner,false);
        fork.spatial.remove(id);
        h.assertTrue(!fork.spatial.incident(node.id()).contains(id) && live.spatial.incident(node.id()).contains(id)
                && live.spatial.hub(node.id())==before && live.graph.versionOf(id)==version,"预检修改泄露到路网");
        for(long chunk:live.spatial.get(id).chunks())
            h.assertTrue(live.spatial.in(chunk).contains(id) && !fork.spatial.in(chunk).contains(id),"区块成员索引未隔离");
        h.succeed();
    }

    @GameTest(template="flat_plot")
    public static void failedGraphWritePreservesPreviousFileAndRetries(GameTestHelper h)throws IOException{
        var directory=Files.createTempDirectory("sr-graph-save-");
        var file=directory.resolve("splineroads_graph.dat").toFile();
        var blocked=directory.resolve("blocked.dat");
        try{
            var data=new CompoundTag();data.putInt("Schema",1);
            var graph=GraphStorage.read(data);graph.lastTerrainTransaction=UUID.randomUUID();graph.setDirty();
            graph.save(file);
            byte[] prior=Files.readAllBytes(file.toPath());
            var root=NbtIo.readCompressed(file);
            h.assertTrue(root.getInt("DataVersion")==SharedConstants.getCurrentVersion().getDataVersion().getVersion(),"缺少原版 DataVersion");
            h.assertTrue(!graph.isDirty()&&graph.lastTerrainTransaction.equals(GraphStorage.read(root.getCompound("data")).lastTerrainTransaction),"首次保存未写入提交标记");

            graph.lastTerrainTransaction=UUID.randomUUID();graph.setDirty();
            var owner=UUID.randomUUID();
            // An NBT compound key cannot exceed the 65535-byte limit of DataOutput.writeUTF.
            var malformed=new CompoundTag();malformed.putInt("x".repeat(65536),1);
            var state=new TerrainEdits.State(Blocks.BARREL.defaultBlockState(),malformed);
            graph.terrain.put(owner,List.of(new TerrainEdits.Delta(BlockPos.ZERO,TerrainEdits.AIR,state)));
            try{graph.save(file);throw new AssertionError("应报告压缩 NBT 写入失败");}
            catch(UncheckedIOException expected){h.assertTrue(graph.isDirty(),"写入失败后丢失 dirty 标记");}
            h.assertTrue(Arrays.equals(prior,Files.readAllBytes(file.toPath())),"写入失败破坏了原文件");
            graph.terrain.remove(owner);

            Files.createDirectory(blocked);
            try{graph.save(blocked.toFile());throw new AssertionError("应报告原子替换失败");}
            catch(UncheckedIOException expected){h.assertTrue(graph.isDirty()&&Files.isDirectory(blocked),"替换失败后目标或 dirty 标记错误");}
            Files.delete(blocked);
            graph.save(file);
            var saved=GraphStorage.read(NbtIo.readCompressed(file).getCompound("data"));
            h.assertTrue(!graph.isDirty()&&graph.lastTerrainTransaction.equals(saved.lastTerrainTransaction),"失败重试后未提交新标记");
            try(var files=Files.list(directory)){h.assertTrue(files.count()==1,"遗留临时图文件");}
            h.succeed();
        }finally{
            Files.deleteIfExists(blocked);Files.deleteIfExists(file.toPath());Files.deleteIfExists(directory);
        }
    }
}