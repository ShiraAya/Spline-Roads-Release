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

@Mixin(net.minecraft.client.Minecraft.class)
abstract class GameMixin {
    @Inject(method="startUseItem", at=@At("HEAD"), cancellable=true)
    private void sr$use(CallbackInfo ci) {
        if (FabricClient.interceptUse()) ci.cancel();
    }
}
