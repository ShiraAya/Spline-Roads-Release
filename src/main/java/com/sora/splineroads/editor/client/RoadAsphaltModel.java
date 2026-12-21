package com.sora.splineroads.editor.client;

import java.util.*;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.editor.RoadAccess;
import com.sora.splineroads.editor.SurfaceDecorations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import com.sora.splineroads.graph.RoadPaint;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.*;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

/** Road blocks and slabs use the road mesh's four-block world UVs and asphalt tint. */
final class RoadAsphaltModel extends RoadBlockDelegate {
  private static final ResourceLocation PAINT=ResourceLocation.fromNamespaceAndPath("splineroads","block/sr_white");
  private static final int PAINT_ABGR=Integer.reverseBytes((RoadPaint.WHITE_COLOR<<8)|255);
  // Publish only complete immutable snapshots to chunk meshing workers.
  // A pad may arrive after the vanilla chunk, including on world re-entry.
  private static volatile List<RoadAccess.SurfaceFinish> finishes=List.of();
  static void resetFinishes(){finishes=List.of();}
  static void syncFinishes(Minecraft mc){
    var next=RoadAccess.finishes(mc.level);var previous=finishes;
    if(next.equals(previous))return;
    finishes=next;
    var changed=new HashSet<>(previous);
    for(var pad:next)if(!changed.remove(pad))changed.add(pad);
    var eye=mc.gameRenderer.getMainCamera().getBlockPosition();
    int cx=eye.getX()>>4,cz=eye.getZ()>>4,r=mc.options.getEffectiveRenderDistance()+2;
    for(var pad:changed){
      var b=pad.area();
      for(int x=Math.max(cx-r,b.x()>>4);x<=Math.min(cx+r,(b.x()+b.width()-1)>>4);x++)
        for(int z=Math.max(cz-r,b.z()>>4);z<=Math.min(cz+r,(b.z()+b.depth()-1)>>4);z++)
          mc.levelRenderer.setSectionDirty(x,pad.y()>>4,z);
    }
  }
  static String customFinish(BlockPos pos){
    var snapshot=finishes;
    for(int i=snapshot.size()-1;i>=0;i--){
      var pad=snapshot.get(i);
      if(pad.contains(pos.getX(),pos.getY(),pos.getZ()))return pad.material();
    }
    return null;
  }
  static void register(){
    net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin.register(ctx ->
        ctx.modifyModelAfterBake().register((model,context) -> {
          var key=context.topLevelId()==null?null:context.topLevelId().id();
          if(key==null || model==null || !key.getNamespace().equals("splineroads"))return model;
          return switch(key.getPath()){
            case "road_block","road_slab","parking_stripe","parking_floor" -> new RoadAsphaltModel(model);
            default -> model;
          };
        }));
  }
  RoadAsphaltModel(BakedModel original){wrapped=original;}
  @Override public boolean isVanillaAdapter(){return false;}
  @Override public void emitBlockQuads(BlockAndTintGetter level,BlockState state,BlockPos pos,
      java.util.function.Supplier<RandomSource> random,net.fabricmc.fabric.api.renderer.v1.render.RenderContext context){
    // Keep each meshing task's position local, including asynchronous chunk rebuilds.
    context.bakedModelConsumer().accept(new RoadBlockDelegate(){
      {wrapped=RoadAsphaltModel.this.wrapped;}
      @Override public List<BakedQuad> getQuads(BlockState block,Direction side,RandomSource source){
        return positioned(super.getQuads(block,side,source),state,pos);
      }
    });
  }
  private static List<BakedQuad> positioned(List<BakedQuad> quads,BlockState state,BlockPos pos){
    if(pos==null||quads.isEmpty())return quads;
    TextureAtlasSprite finish=null;
    if(state!=null&&state.getBlock() instanceof ParkingFloor){
      var material=state.getValue(ParkingFloor.FINISH);
      if(material!=ParkingFloor.Finish.ASPHALT){
        var id=material==ParkingFloor.Finish.CUSTOM?customFinish(pos):material.id();
        var mc=Minecraft.getInstance();
        finish=id==null||!SurfaceDecorations.registered(id)?mc.getModelManager().getMissingModel().getParticleIcon():
            mc.getBlockRenderer().getBlockModel(SurfaceDecorations.block(id).defaultBlockState()).getParticleIcon();
      }
    }
    return align(quads,pos,finish);
  }
  static List<BakedQuad> align(List<BakedQuad> quads,BlockPos pos,TextureAtlasSprite finish){
    if(quads.isEmpty())return quads;
    var result=new ArrayList<BakedQuad>(quads.size());
    for(var q:quads){int[] vertices=q.getVertices().clone();var sprite=q.getSprite();
      boolean paint=PAINT.equals(sprite.contents().name());
      if(!paint&&finish!=null)sprite=finish;
      int tint=paint?PAINT_ABGR:finish!=null?0xffffffff:0xffdcdcdc;
      for(int i=0;i<4;i++){int at=i*8;double x=Float.intBitsToFloat(vertices[at]),y=Float.intBitsToFloat(vertices[at+1]),z=Float.intBitsToFloat(vertices[at+2]);
        double u,v;switch(q.getDirection().getAxis()){
          case Y -> {u=(Math.floorMod(pos.getX(),4)+x)/4;v=(Math.floorMod(pos.getZ(),4)+z)/4;}
          case X -> {u=(Math.floorMod(pos.getZ(),4)+z)/4;v=(Math.floorMod(pos.getY(),4)+y)/4;}
          default -> {u=(Math.floorMod(pos.getX(),4)+x)/4;v=(Math.floorMod(pos.getY(),4)+y)/4;}
        }
        if(finish!=null&&!paint){
          u=q.getDirection().getAxis()==Direction.Axis.X?z:x;
          v=q.getDirection().getAxis()==Direction.Axis.Y?z:1-y;
        }
        vertices[at+3]=tint;
        vertices[at+4]=Float.floatToRawIntBits(sprite.getU((float)u));vertices[at+5]=Float.floatToRawIntBits(sprite.getV((float)v));
      }
      result.add(new BakedQuad(vertices,q.getTintIndex(),q.getDirection(),sprite,q.isShade()));
    }return List.copyOf(result);
  }
}

/** Keep the inventory model and vanilla consumers delegated to the original bake. */
abstract class RoadBlockDelegate extends net.fabricmc.fabric.api.renderer.v1.model.ForwardingBakedModel {
  @Override public List<BakedQuad> getQuads(BlockState state,Direction face,RandomSource random){
    return wrapped.getQuads(state,face,random);
  }
  @Override public boolean useAmbientOcclusion(){return wrapped.useAmbientOcclusion();}
  @Override public boolean isGui3d(){return wrapped.isGui3d();}
  @Override public boolean usesBlockLight(){return wrapped.usesBlockLight();}
  @Override public boolean isCustomRenderer(){return wrapped.isCustomRenderer();}
  @Override public TextureAtlasSprite getParticleIcon(){return wrapped.getParticleIcon();}
  @Override public net.minecraft.client.renderer.block.model.ItemTransforms getTransforms(){return wrapped.getTransforms();}
  @Override public net.minecraft.client.renderer.block.model.ItemOverrides getOverrides(){return wrapped.getOverrides();}
}
