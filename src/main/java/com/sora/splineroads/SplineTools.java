package com.sora.splineroads;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;

/** The public inventory contains authoring tools and hand-paved road materials. */
public final class SplineTools {
    public static final java.util.function.Supplier<Item> TEXT_TOOL=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.ITEM,"text_tool",()->new Item(new Item.Properties().stacksTo(1)){
        @Override public void appendHoverText(ItemStack stack,Item.TooltipContext context,List<Component> lines,TooltipFlag flag){
            lines.add(Component.translatable("item.splineroads.text_tool.hint"));
        }
    });
    public static final java.util.function.Supplier<CreativeModeTab> TAB=SplineRoads.add(net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB,"spline_roads",()->net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup.builder()
            .title(Component.translatable("itemGroup.splineroads"))
            .icon(()->new ItemStack(TEXT_TOOL.get()))
            .displayItems((parameters,output)->{output.accept(TEXT_TOOL.get());HandPaving.contents(output);})
            .build());
    static void register(){}
    private SplineTools(){}
}
