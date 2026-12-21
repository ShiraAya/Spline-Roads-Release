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

@Pseudo
@Mixin(targets="org.mtr.core.simulation.Simulator",remap=false)
abstract class MetroMixin {
    @Inject(method="tick()V", at=@At("RETURN"), remap=false)
    private void sr$snapshot(CallbackInfo ci) {
        com.sora.splineroads.rail.RailSelection.tick(this);
    }
}
