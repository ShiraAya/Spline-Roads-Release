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

@Mixin(ServerChunkCache.class)
abstract class ServerLightMixin {
    @Inject(method="onLightUpdate", at=@At("RETURN"))
    private void sr$light(LightLayer layer,SectionPos section,CallbackInfo ci) {
        ContinuousCollision.serverLight((ChunkSource)(Object)this,section);
    }
}
