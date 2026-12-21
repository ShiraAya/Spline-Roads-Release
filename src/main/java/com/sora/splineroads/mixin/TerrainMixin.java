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

@Mixin(LevelChunk.class)
abstract class TerrainMixin {
    @Inject(method="setBlockState", at=@At("RETURN"))
    private void sr$changed(BlockPos pos,BlockState state,boolean moving,CallbackInfoReturnable<BlockState> result) {
        ContinuousCollision.terrainChanged(result.getReturnValue(),(LevelChunk)(Object)this,pos);
    }
}
