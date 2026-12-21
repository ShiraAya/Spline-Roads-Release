package com.sora.splineroads.mixin;

import com.sora.splineroads.editor.client.EditorTerrainView;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(SectionOcclusionGraph.class)
abstract class VisibilityMixin {
    @ModifyArg(method="getRelativeFrom",at=@At(value="INVOKE",target="Lnet/minecraft/util/Mth;abs(I)I"),index=0)
    private int sr$down(int offset) { return EditorTerrainView.downwardCullOffset(offset); }
}
