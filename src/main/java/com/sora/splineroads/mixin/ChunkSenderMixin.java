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

@Mixin(net.minecraft.server.network.PlayerChunkSender.class)
abstract class ChunkSenderMixin {
    @Inject(method="sendChunk", at=@At("RETURN"))
    private static void sr$watch(net.minecraft.server.network.ServerGamePacketListenerImpl connection,ServerLevel level,LevelChunk chunk,CallbackInfo ci) {
        EditorServer.watch(connection.player,chunk.getPos());
    }
    @Inject(method="dropChunk", at=@At("RETURN"))
    private void sr$unwatch(ServerPlayer player,ChunkPos pos,CallbackInfo ci) {
        EditorServer.unwatch(player,pos);
    }
}
