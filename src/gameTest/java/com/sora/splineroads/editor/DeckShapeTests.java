package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class DeckShapeTests {
    @GameTest(template="flat_plot")
    public static void bakedShapeMatchesNativeUnionAfterUpdates(GameTestHelper h){
        var level=h.getLevel();var at=h.absolutePos(new BlockPos(2,2,2));
        var block=RoadCollisionBlocks.SHAPED.get().defaultBlockState();level.setBlock(at,block,3);
        var cell=(RoadCollisionBlocks.Cell)level.getBlockEntity(at);
        for(var boxes:new int[][]{
            {0,167,0,2048,671,4096, 1024,250,1024,4096,905,3072, 0,1900,0,4096,2050,4096},
            {32,17,5,200,890,1500, 120,870,1090,4020,1280,3070},
            {0,777,0,4096,1202,4096},{}
        }){
            var expected=Shapes.empty();
            for(int i=0;i<boxes.length;i+=6)expected=Shapes.joinUnoptimized(expected,Shapes.box(
                    boxes[i]/4096.,boxes[i+1]/4096.,boxes[i+2]/4096.,boxes[i+3]/4096.,boxes[i+4]/4096.,boxes[i+5]/4096.),BooleanOp.OR);
            var data=new CompoundTag();data.putIntArray("Boxes",boxes);cell.load(data);
            var actual=block.getCollisionShape(level,at);
            h.assertTrue(!Shapes.joinIsNotEmpty(expected,actual,BooleanOp.NOT_SAME),"碰撞面与原版体素并集不符");
            for(int x=-1;x<=17;x++)for(int z=-1;z<=17;z++){
                var axis=net.minecraft.core.Direction.Axis.Y;
                h.assertTrue(expected.max(axis,z/16.,x/16.)==actual.max(axis,z/16.,x/16.),"轮胎高度表与原版高度不符");
            }
            cell.load(data.copy());
            h.assertTrue(block.getCollisionShape(level,at)==actual,"相同数据包使已计算的碰撞面失效");
            h.assertTrue(Arrays.equals(boxes,cell.getUpdateTag().getIntArray("Boxes")),"碰撞盒存档往返不符");
        }
        var supplied=new CompoundTag();supplied.putIntArray("Boxes",new int[]{0,0,0,4096,1024,4096});
        cell.load(supplied);var first=block.getCollisionShape(level,at);
        supplied.getIntArray("Boxes")[4]=2048;cell.load(supplied);
        h.assertTrue(first.bounds().maxY==.25&&block.getCollisionShape(level,at).bounds().maxY==.5,"输入数据变化后碰撞缓存未更新");
        var exported=cell.getUpdateTag();exported.getIntArray("Boxes")[4]=3072;
        h.assertTrue(cell.getUpdateTag().getIntArray("Boxes")[4]==2048,"对已导出数据的改动污染了块实体");
        cell.load(exported);
        h.assertTrue(block.getCollisionShape(level,at).bounds().maxY==.75,"重新载入已修改的输出数据后碰撞面未更新");
        h.succeed();
    }
}
