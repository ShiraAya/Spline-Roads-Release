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

@Mixin(Level.class)
abstract class WeatherMixin {
    @Inject(method="getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at=@At("RETURN"), cancellable=true)
    private void sr$rain(Heightmap.Types type,int x,int z,CallbackInfoReturnable<Integer> result) {
        int height = result.getReturnValueI();
        int adjusted = ContinuousCollision.weatherHeight(height,(Level)(Object)this,type,x,z);
        if (adjusted != height) result.setReturnValue(adjusted);
    }
}
