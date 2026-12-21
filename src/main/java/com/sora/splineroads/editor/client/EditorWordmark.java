package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** Use the supplied lettering's alpha on the dark header, without a backing rectangle. */
final class EditorWordmark {
    private static final ResourceLocation SOURCE=ResourceLocation.fromNamespaceAndPath("splineroads","textures/gui/wordmark.png");
    private static ResourceLocation white;
    private static boolean failed;
    static void draw(GuiGraphics graphics,int x,int y,int width,int height){
        var minecraft=Minecraft.getInstance();
        if(white==null&&!failed){
            try(var stream=minecraft.getResourceManager().open(SOURCE)){
                var image=NativeImage.read(stream);
                // Keep the exact authored silhouette and its antialiased coverage.
                for(int row=0;row<image.getHeight();row++)for(int column=0;column<image.getWidth();column++)
                    image.setPixelRGBA(column,row,(image.getPixelRGBA(column,row)&0xff000000)|0x00ffffff);
                white=minecraft.getTextureManager().register("splineroads_wordmark_white",new DynamicTexture(image));
            }catch(java.io.IOException error){failed=true;}
        }
        if(white!=null)graphics.blit(white,x,y,width,height,170f,136f,1710,240,2048,512);
        else EditorStyle.fitLabel(graphics,"SPLINE ROADS",x,y,width,2f,EditorStyle.TEXT);
    }
    private EditorWordmark(){}
}
