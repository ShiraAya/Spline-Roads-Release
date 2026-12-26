package com.sora.splineroads.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sora.splineroads.editor.FabricEvents;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.21.1 can immediately requeue the same unload while a camera chunk still
 * has generation references. The shutdown loop has an unlimited tick budget,
 * so draining that queue to empty can starve the very work it is waiting for.
 * Yield to the next vanilla shutdown iteration after a single pass. Never
 * remove a deferred callback, bypass isReadyForSaving, or skip a save.
 */
@Mixin(ChunkMap.class)
abstract class CameraUnloadMixin {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private Queue<Runnable> unloadQueue;
    @Unique private int sr$remaining;

    @Inject(method = "processUnloads", at = @At("HEAD"))
    private void sr$startPass(BooleanSupplier hasTime, CallbackInfo ci) {
        sr$remaining = FabricEvents.closingCameraWorld(level) ? unloadQueue.size() : -1;
    }

    @WrapOperation(method = "processUnloads", at = @At(value = "INVOKE",
            target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object sr$nextUnload(Queue<?> queue, Operation<Object> poll) {
        if (sr$remaining == 0) return null;
        if (sr$remaining > 0) sr$remaining--;
        return poll.call(queue);
    }
}
