package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/** Read-only render view of the captured cell, including its own fluid and model data. */
record DecorBlockView(ClientLevel level,BlockPos pos,BlockState state,BlockEntity entity) implements BlockAndTintGetter {
    @Override public BlockState getBlockState(BlockPos at){return at.equals(pos)?state:level.getBlockState(at);}
    @Override public BlockEntity getBlockEntity(BlockPos at){return at.equals(pos)?entity:level.getBlockEntity(at);}
    @Override public FluidState getFluidState(BlockPos at){return getBlockState(at).getFluidState();}
    @Override public int getHeight(){return level.getHeight();}
    @Override public int getMinBuildHeight(){return level.getMinBuildHeight();}
    @Override public float getShade(Direction side,boolean shade){return level.getShade(side,shade);}
    @Override public LevelLightEngine getLightEngine(){return level.getLightEngine();}
    @Override public int getBlockTint(BlockPos at,ColorResolver colors){return level.getBlockTint(at,colors);}

    void renderFluid(PoseStack.Pose pose,MultiBufferSource buffers){
        var fluid=state.getFluidState();
        var target=buffers.getBuffer(ItemBlockRenderTypes.getRenderLayer(fluid));
        // LiquidBlockRenderer emits chunk-local positions. Move the same vertices into the facility pose.
        var vertices=new VertexConsumer(){
            private final VertexConsumer parent=target;
            @Override public VertexConsumer color(int r,int g,int b,int a){parent.color(r,g,b,a);return this;}
            @Override public VertexConsumer uv(float u,float v){parent.uv(u,v);return this;}
            @Override public VertexConsumer overlayCoords(int u,int v){parent.overlayCoords(u,v);return this;}
            @Override public VertexConsumer uv2(int u,int v){parent.uv2(u,v);return this;}
            @Override public void endVertex(){parent.endVertex();}
            @Override public void defaultColor(int r,int g,int b,int a){parent.defaultColor(r,g,b,a);}
            @Override public void unsetDefaultColor(){parent.unsetDefaultColor();}
            @Override public VertexConsumer vertex(double x,double y,double z){
                parent.vertex(pose.pose(),(float)(x-(pos.getX()&15)),(float)(y-(pos.getY()&15)),(float)(z-(pos.getZ()&15)));
                return this;
            }
            @Override public VertexConsumer normal(float x,float y,float z){
                parent.normal(pose.normal(),x,y,z);return this;
            }
        };
        Minecraft.getInstance().getBlockRenderer().renderLiquid(pos,this,vertices,state,fluid);
    }
}
