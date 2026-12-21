package com.sora.splineroads;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.*;

/** The public inventory contains authoring tools and hand-paved road materials. */
public final class SplineTools {
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(net.minecraft.core.registries.BuiltInRegistries.ITEM,SplineRoads.ID);
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,SplineRoads.ID);
    public static final java.util.function.Supplier<Item> TEXT_TOOL=ITEMS.register("text_tool",()->new Item(new Item.Properties().stacksTo(1)){
        @Override public void appendHoverText(ItemStack stack,Item.TooltipContext context,List<Component> lines,TooltipFlag flag){
            lines.add(Component.translatable("item.splineroads.text_tool.hint"));
        }
    });
    public static final java.util.function.Supplier<CreativeModeTab> TAB=TABS.register("spline_roads",()->CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.splineroads"))
            .icon(()->new ItemStack(TEXT_TOOL.get()))
            .displayItems((parameters,output)->{output.accept(TEXT_TOOL.get());HandPaving.contents(output);})
            .build());
    static void register(IEventBus bus){ITEMS.register(bus);TABS.register(bus);}
    private SplineTools(){}
}
