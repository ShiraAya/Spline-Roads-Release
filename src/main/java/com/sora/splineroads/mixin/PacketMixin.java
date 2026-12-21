package com.sora.splineroads.mixin;

import com.sora.splineroads.editor.*;
import net.minecraft.core.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.server.level.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import com.sora.splineroads.editor.client.*;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.renderer.*;

@Mixin(ClientPacketListener.class)
abstract class PacketMixin {
    @Inject(method="applyLightData", at=@At("RETURN"))
    private void sr$packet(int x,int z,net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData data,CallbackInfo ci) {
        CityEditor.lightPacket(x,z);
    }
}
