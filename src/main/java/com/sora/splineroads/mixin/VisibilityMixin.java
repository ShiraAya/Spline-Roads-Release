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
import com.sora.splineroads.editor.client.*;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.renderer.*;

@Mixin(LevelRenderer.class)
abstract class VisibilityMixin {
    @ModifyArg(method="getRelativeFrom",at=@At(value="INVOKE",target="Lnet/minecraft/util/Mth;abs(I)I",ordinal=1),index=0)
    private int sr$down(int offset) { return EditorTerrainView.downwardCullOffset(offset,(LevelRenderer)(Object)this); }
}
