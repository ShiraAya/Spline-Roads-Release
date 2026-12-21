package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.world.InteractionHand;

public final class StreetDecorUseInput {
    public static boolean use(){
        var mc=Minecraft.getInstance();
        if(mc.screen!=null||mc.player==null)return false;
        var target=StreetDecorInteraction.target(mc.player);
        if(target==null){
            var gate=TollGates.pick(mc.player);if(gate==null)return false;
            var packet=EditorNetwork.message("useTollGate");packet.putUUID("Target",gate);
            EditorNetwork.send(packet);return true;
        }
        var msg=EditorNetwork.message("useStreetDecor");msg.putUUID("Target",target.item().id);
        EditorNetwork.send(msg);return true;
    }
}
