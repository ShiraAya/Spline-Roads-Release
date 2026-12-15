package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid="splineroads", value=Dist.CLIENT, bus=Mod.EventBusSubscriber.Bus.MOD)
public final class DhClientSetup {
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (DhVersion.selected() != DhVersion.CURRENT || !Boolean.parseBoolean(System.getProperty("splineroads.dhRoads", "true"))) return;
        event.enqueueWork(() -> {
            try {
                Dh34Events.install();
            } catch (LinkageError | RuntimeException failure) {
                LogUtils.getLogger().warn("Could not bind SR's DH 3.4 road pass. Using ordinary road rendering.", failure);
            }
        });
    }
}
