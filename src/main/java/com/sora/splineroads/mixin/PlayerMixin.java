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

@Mixin(ServerPlayer.class)
abstract class PlayerMixin {
    @Inject(method="setServerLevel", at=@At("HEAD"))
    private void sr$level(ServerLevel next,CallbackInfo ci) {
        var player=(ServerPlayer)(Object)this;
        if(player.level()!=next) EditorServer.forget(player.getUUID());
    }
    @Inject(method="trackChunk", at=@At("RETURN"))
    private void sr$watch(ChunkPos pos,net.minecraft.network.protocol.Packet<?> packet,CallbackInfo ci) {
        EditorServer.watch((ServerPlayer)(Object)this,pos);
    }
    @Inject(method="untrackChunk", at=@At("RETURN"))
    private void sr$unwatch(ChunkPos pos,CallbackInfo ci) {
        EditorServer.unwatch((ServerPlayer)(Object)this,pos);
    }
}
