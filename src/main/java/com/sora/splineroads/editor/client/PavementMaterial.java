package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.*;

/** Shader packs apply their terrain rain and reflection pass to the deck and its paint. */
final class PavementMaterial extends RenderStateShard {
    static final ResourceLocation ASPHALT=ResourceLocation.fromNamespaceAndPath("splineroads","textures/road/asphalt.png");
    private static final ResourceLocation WHITE=ResourceLocation.fromNamespaceAndPath("splineroads","textures/road/white.png");
    private static final ResourceLocation ASPHALT_SPRITE=ResourceLocation.fromNamespaceAndPath("splineroads","block/terrain_asphalt");
    private static net.minecraft.client.renderer.texture.TextureAtlasSprite sprite;
    static net.minecraft.client.renderer.texture.TextureAtlasSprite sprite(){
        if(sprite==null)sprite=Minecraft.getInstance().getTextureAtlas(net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS).apply(ASPHALT_SPRITE);
        return sprite;
    }
    private static ShaderInstance worldAsphalt;
    private static final ShaderStateShard asphaltShader=new ShaderStateShard(()->worldAsphalt!=null?worldAsphalt:GameRenderer.getRendertypeEntityCutoutNoCullShader());
    static void registerShader(net.neoforged.neoforge.client.event.RegisterShadersEvent event)throws java.io.IOException{
        event.registerShader(new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("splineroads","road_world_asphalt"),DefaultVertexFormat.NEW_ENTITY),shader->worldAsphalt=shader);
    }
    private static AbstractTexture filtered;
    private static int filteredId;
    static final RenderType terrain=surface(true,false);
    static final RenderType vanilla=surface(false,false);
    static final RenderType paint=surface(true,true);

    private PavementMaterial(){super("splineroads_pavement",()->{},()->{});}
    static RenderType band(ResourceLocation texture){
        return RoadMesh.terrain()?terrain:RoadMesh.cutout(texture);
    }
    private static RenderType surface(boolean terrainShader,boolean marking){
        var texture=marking ? new TextureStateShard(WHITE,false,false)
                : terrainShader?BLOCK_SHEET_MIPPED:new EmptyTextureStateShard(PavementMaterial::bindAsphalt,()->{});
        return create(marking?"splineroads_paint":terrainShader?"splineroads_terrain":"splineroads_asphalt",terrainShader,texture);
    }
    private static RenderType create(String name,boolean terrainShader,EmptyTextureStateShard texture){
        return RenderType.create(name,
            terrainShader?DefaultVertexFormat.BLOCK:DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,65536,false,false,
            RenderType.CompositeState.builder().setShaderState(terrainShader?RENDERTYPE_SOLID_SHADER:asphaltShader)
            .setTextureState(texture).setCullState(NO_CULL).setLightmapState(LIGHTMAP)
            .setOverlayState(terrainShader?NO_OVERLAY:OVERLAY).createCompositeState(false));
    }
    static void reset(){filtered=null;sprite=null;}
    private static void bindAsphalt(){
        var texture=Minecraft.getInstance().getTextureManager().getTexture(ASPHALT);
        int id=texture.getId();
        if(texture!=filtered || id!=filteredId){
            int active=GlStateManager._getActiveTexture();
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            texture.bind();
            int width=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_WIDTH);
            int height=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_HEIGHT);
            int levels=Minecraft.getInstance().options.mipmapLevels().get()==0?0:31-Integer.numberOfLeadingZeros(Math.max(1,Math.min(width,height)));
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL12.GL_TEXTURE_MAX_LEVEL,levels);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D,GL12.GL_TEXTURE_MAX_LOD,levels);
            if(levels>0)GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            // Sub-texel footprints are common under the player's feet. Nearest filtering
            // jumps between texels as the view rotates, even at a fixed camera origin.
            texture.setFilter(true,levels>0);
            GlStateManager._activeTexture(active);
            filtered=texture;filteredId=id;
        }
        RenderSystem.setShaderTexture(0,ASPHALT);
    }
}
