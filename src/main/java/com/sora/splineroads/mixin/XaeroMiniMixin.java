package com.sora.splineroads.mixin;

import com.sora.splineroads.editor.RoadMapSampling;
import java.lang.reflect.Field;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the optional map writer sees SR's projected deck and height. */
@Pseudo
@Mixin(targets = "xaero.common.minimap.write.MinimapWriter", remap = false)
abstract class XaeroMiniMixin {
    @Redirect(method = "findBlock", require = 0, at = @At(value = "INVOKE", remap = true,
        target = "Lnet/minecraft/world/level/chunk/LevelChunk;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState sr$mapSample(LevelChunk chunk, BlockPos pos) {
        return RoadMapSampling.readMini(chunk, pos);
    }

    @Redirect(method = "loadBlockColor", require = 0, at = @At(value = "INVOKE", remap = true,
        target = "Lnet/minecraft/world/level/chunk/LevelChunk;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
    private int sr$mapHeight(LevelChunk chunk, Heightmap.Types type, int x, int z) {
        return RoadMapSampling.xaeroHeight(chunk, type, x, z);
    }

    @Inject(method = "getSectionBasedHeight", at = @At("RETURN"), cancellable = true, require = 0)
    private void sr$mapSections(LevelChunk chunk, int y, CallbackInfoReturnable<Integer> ci) {
        ci.setReturnValue(RoadMapSampling.xaeroSection(ci.getReturnValueI(), chunk));
    }

    @Redirect(method = "writeTile", require = 0, at = @At(value = "INVOKE",
        target = "Ljava/lang/reflect/Field;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object sr$mapDirty(Field field, Object owner) throws IllegalAccessException {
        return RoadMapSampling.miniChunkClean(field, owner);
    }
}
