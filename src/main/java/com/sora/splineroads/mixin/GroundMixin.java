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

@Mixin(net.minecraft.world.entity.ai.navigation.GroundPathNavigation.class)
abstract class GroundMixin extends net.minecraft.world.entity.ai.navigation.PathNavigation {
    private GroundMixin(net.minecraft.world.entity.Mob mob, Level level) { super(mob, level); }

    @ModifyVariable(method="createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;", at=@At("HEAD"), argsOnly=true)
    private BlockPos sr$nav(BlockPos pos) { return ContinuousCollision.navTarget(level,pos); }

    @Redirect(method="createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/state/BlockState;isAir()Z",ordinal=0))
    private boolean sr$check(BlockState state,BlockPos target,int range) {
        return ContinuousCollision.targetAir(state.isAir(),level,target);
    }
}
