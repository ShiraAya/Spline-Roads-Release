package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@net.neoforged.fml.common.EventBusSubscriber(modid="splineroads", value=Dist.CLIENT, bus=net.neoforged.fml.common.EventBusSubscriber.Bus.MOD)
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
