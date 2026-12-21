package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;

@net.neoforged.fml.common.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class StreetDecorUseInput {
    @SubscribeEvent public static void use(InputEvent.InteractionKeyMappingTriggered event){
        var mc=Minecraft.getInstance();
        if(!event.isUseItem()||event.getHand()!=InteractionHand.MAIN_HAND||mc.screen!=null||mc.player==null)return;
        var target=StreetDecorInteraction.target(mc.player);
        if(target==null){
            var gate=TollGates.pick(mc.player);if(gate==null)return;
            var packet=EditorNetwork.message("useTollGate");packet.putUUID("Target",gate);
            EditorNetwork.send(packet);event.setCanceled(true);event.setSwingHand(false);return;
        }
        var msg=EditorNetwork.message("useStreetDecor");msg.putUUID("Target",target.item().id);
        EditorNetwork.send(msg);event.setCanceled(true);event.setSwingHand(false);
    }
    @net.neoforged.fml.common.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT,bus=net.neoforged.fml.common.EventBusSubscriber.Bus.MOD)
    public static final class Renderers {
        @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event){
            event.registerEntityRenderer(StreetSeat.TYPE.get(),NoopRenderer::new);
        }
    }
}
