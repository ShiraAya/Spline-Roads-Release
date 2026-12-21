package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.editor.models.FacilityModel;
import java.io.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

final class CustomFacilityRenderer {
    private static final Set<ResourceLocation> registered=new HashSet<>();
    private static ResourceLocation register(ResourceLocation key,NativeImage image){
        Minecraft.getInstance().getTextureManager().register(key,new DynamicTexture(image));
        registered.add(key);return key;
    }
    private record Material(RenderType normal,RenderType solid,RenderType emission){}
    private static Material texture(FacilityModel model,int slot){
        var key=ResourceLocation.fromNamespaceAndPath("splineroads","local_facility/"+model.id+"/"+slot);
        try(var in=new ByteArrayInputStream(model.textures.get(slot).png())){
            var source=NativeImage.read(in);
            int w=source.getWidth(),h=source.getHeight();
            boolean partial=false,opaque=false;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int alpha=source.getPixelRGBA(x,y)>>>24;
                partial|=alpha>0&&alpha<255;opaque|=alpha==255;
            }
            register(key,source);
            // Some shader packs route emissive entities to a colour-only pass. Seed depth
            // only for authored opaque pixels, then draw emission with the original alpha.
            // Even additive bloom now sees an opaque backing instead of the scene behind.
            ResourceLocation solid=key;
            if(partial&&opaque){
                var mask=new NativeImage(w,h,false);
                for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                    int rgba=source.getPixelRGBA(x,y);
                    mask.setPixelRGBA(x,y,(rgba>>>24)==255?rgba:0);
                }
                solid=register(key.withSuffix("_opaque"),mask);
            }
            return new Material(RenderType.entityTranslucent(key),opaque?RenderType.entityCutoutNoCull(solid):null,
                    RenderType.entityTranslucentEmissive(key));
        }catch(IOException e){
            var missing=RenderType.entityCutoutNoCull(MissingTextureAtlasSprite.getLocation());
            return new Material(missing,missing,missing);
        }
    }
    private static final Map<String,List<Material>> materials=new HashMap<>();
    private static List<Material> materials(FacilityModel model){
        return materials.computeIfAbsent(model.id,id->{
            var result=new ArrayList<Material>(model.textures.size());
            for(int i=0;i<model.textures.size();i++){
                result.add(texture(model,i));
            }
            return List.copyOf(result);
        });
    }
    static void clear(){
        var manager=Minecraft.getInstance().getTextureManager();
        registered.forEach(manager::release);registered.clear();materials.clear();
    }
    static void draw(ClientLevel level,PoseStack pose,MultiBufferSource buffers,StreetDecor item,boolean preview){
        var model=item.model;
        if(model==null){
            LevelRenderer.renderLineBox(pose,buffers.getBuffer(RenderType.lines()),item.bounds(),1,.24f,.7f,1);return;
        }
        pose.pushPose();
        try{
            pose.translate(item.foot.x(),item.foot.y(),item.foot.z());
            pose.mulPose(Axis.YP.rotationDegrees(-item.rotation*15));
            var transform=pose.last();
            var palette=materials(model);
            for(int pass=0;pass<(preview?1:2);pass++)for(var cube:model.cubes){
                var center=cube.center().yRot((float)Math.toRadians(-item.rotation*15));
                int light=cube.light()?LightTexture.FULL_BRIGHT:LevelRenderer.getLightColor(level,BlockPos.containing(item.foot.x()+center.x,item.foot.y()+center.y,item.foot.z()+center.z));
                for(var face:cube.faces()){
                    var material=palette.get(face.texture());
                    var layer=preview?material.normal():cube.light()?(pass==0?material.solid():material.emission()):
                            pass==0?null:material.normal();
                    if(layer==null)continue;
                    var out=buffers.getBuffer(layer);
                    var corners=cube.corners();int side=face.side();
                    var n=cube.normals().get(side);
                    for(int i=0;i<4;i++){
                        var v=corners.get(FacilityModel.corner(side,i));
                        int uv=(i+face.quarterTurns())%4;
                        out.addVertex(transform.pose(),(float)v.x,(float)v.y,(float)v.z)
                            .setColor(preview?160:255,preview?232:255,255,preview?184:255)
                            .setUv((float)(uv<2?face.u0():face.u1()),(float)(uv==0||uv==3?face.v0():face.v1()))
                            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                            .setNormal(transform,(float)n.x,(float)n.y,(float)n.z);
                    }
                }
            }
        }finally{pose.popPose();}
    }
    private CustomFacilityRenderer(){}
}
