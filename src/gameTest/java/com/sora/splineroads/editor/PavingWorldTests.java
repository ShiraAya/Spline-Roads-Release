package com.sora.splineroads.editor;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraftforge.gametest.*;
import net.minecraftforge.registries.ForgeRegistries;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class PavingWorldTests {
    @GameTest(template="flat_plot")
    public static void manualPavingRetainsBlockAndSlab(GameTestHelper h){
        var full=ResourceLocation.fromNamespaceAndPath("splineroads","road_block");
        var half=ResourceLocation.fromNamespaceAndPath("splineroads","road_slab");
        var block=ForgeRegistries.BLOCKS.getValue(full);var slab=ForgeRegistries.BLOCKS.getValue(half);
        h.assertTrue(block!=null&&slab instanceof SlabBlock&&block.asItem()==ForgeRegistries.ITEMS.getValue(full)&&slab.asItem()==ForgeRegistries.ITEMS.getValue(half),"手工铺装物品和方块注册错误");
        var a=new BlockPos(1,2,1);var b=a.east();
        h.setBlock(a,block);h.setBlock(b,slab.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM));
        h.assertTrue(h.getBlockState(a).is(block)&&h.getBlockState(b).getValue(SlabBlock.TYPE)==SlabType.BOTTOM,"半砖和整砖放置错误");
        h.setBlock(b,slab.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.DOUBLE));
        var recipe=h.getLevel().getRecipeManager().byKey(half).orElseThrow();
        var output=recipe.getResultItem(h.getLevel().registryAccess());
        h.assertTrue(h.getBlockState(b).getValue(SlabBlock.TYPE)==SlabType.DOUBLE&&output.is(slab.asItem())&&output.getCount()==6,"双半砖或六个半砖配方错误");
        h.succeed();
    }
    private PavingWorldTests(){}
}

