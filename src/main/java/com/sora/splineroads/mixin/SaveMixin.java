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

@Mixin(net.minecraft.world.level.chunk.storage.ChunkSerializer.class)
abstract class SaveMixin {
    @Inject(method="write", at=@At("RETURN"))
    private static void sr$snapshot(ServerLevel level, ChunkAccess chunk, CallbackInfoReturnable<net.minecraft.nbt.CompoundTag> result) {
        TerrainJournal.markSnapshot(level,chunk,result.getReturnValue());
    }
}
