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

@Mixin(net.minecraft.world.level.pathfinder.WalkNodeEvaluator.class)
abstract class WalkMixin {
    @Inject(method="getFloorLevel(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)D", at=@At("RETURN"), cancellable=true)
    private static void sr$floor(BlockGetter view, BlockPos pos, CallbackInfoReturnable<Double> result) {
        result.setReturnValue(ContinuousCollision.floor(result.getReturnValueD(),view,pos));
    }
    @Inject(method="getBlockPathTypeRaw", at=@At("RETURN"), cancellable=true)
    private static void sr$type(BlockGetter view, BlockPos pos, CallbackInfoReturnable<net.minecraft.world.level.pathfinder.BlockPathTypes> result) {
        result.setReturnValue(ContinuousCollision.pathType(result.getReturnValue(),view,pos));
    }
}
