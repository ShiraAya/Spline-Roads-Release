package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.editor.StreetDecorStore;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

final class StreetDecorRender {
    private static final DecorRenderRegions regions=new DecorRenderRegions();
    private static final Map<DecorRenderRegions.Region,RegionMesh> cached=new HashMap<>();
    private static StreetDecorStore previousStore;
    private static long revision=Long.MIN_VALUE;
    private static RegionMesh isolated;
    private static final class Mesh {
        RoadMesh model;long nextCheck;
        PavementLighting.Samples lighting;
        void close(){if(model!=null){model.close();model=null;}if(lighting!=null)lighting.close();lighting=null;}
    }
    private static final class RegionMesh {
        final Mesh combined=new Mesh();
        final Map<UUID,Mesh> individuals=new HashMap<>();
        void closeIndividuals(){individuals.values().forEach(Mesh::close);individuals.clear();}
        void close(){combined.close();closeIndividuals();}
    }
    /** Spread the same 20-tick light refresh interval over stable per-object phases. */
    static long nextCheck(long now,int phase){
        return now+20-Math.floorMod(Math.floorMod(now,20)-Math.floorMod(phase,20),20);
    }
    static void queue(ClientLevel level,Frustum frustum,Matrix4f view,Vec3 camera,RoadMesh.Batches draws){
        var store=StreetDecorStore.client(level);
        if(store!=previousStore){clear();previousStore=store;}
        if(revision!=store.revision()){
            for(var changed:regions.reconcile(store.objects()))invalidate(changed);
            revision=store.revision();
        }
        UUID hidden=Minecraft.getInstance().screen instanceof EditorScreen editor?editor.selectedDecor.hiddenSourceId():null;
        var excluded=regions.containing(hidden);
        var separate=excluded==null?null:cached.computeIfAbsent(excluded,key->new RegionMesh());
        if(isolated!=separate){
            if(isolated!=null)isolated.closeIndividuals();
            isolated=separate;
        }
        long now=level.getGameTime();
        for(var region:regions.regions()){
            // True member bounds include furniture overhanging a cell edge. The cells
            // are three-dimensional, so distant stacked structures never share a VBO.
            if(region.blocks.size()==region.members().size()||!frustum.isVisible(region.bounds()))continue;
            var entry=cached.computeIfAbsent(region,key->new RegionMesh());
            if(region==excluded){
                // Only the edited object's cell is split. Other regions retain their
                // batches, and the original must not appear behind its moving ghost.
                for(var item:region.members()){
                    if(item.id.equals(hidden)||!frustum.isVisible(item.bounds()))continue;
                    var individual=entry.individuals.computeIfAbsent(item.id,key->new Mesh());
                    prepare(individual,List.of(item),item.foot,item.id.hashCode(),level,now);
                    individual.model.queue(draws,view,camera);
                }
            }else{
                prepare(entry.combined,region.members(),region.origin,region.key.hashCode(),level,now);
                entry.combined.model.queue(draws,view,camera);
            }
        }
    }
    static boolean drawBlocks(ClientLevel level,Frustum frustum,com.mojang.blaze3d.vertex.PoseStack pose,
                              net.minecraft.client.renderer.MultiBufferSource.BufferSource buffers,SurfaceBlockTool tool){
        boolean rendered=false;
        var editor=Minecraft.getInstance().screen instanceof EditorScreen ui?ui:null;
        UUID hidden=editor==null?null:editor.selectedDecor.hiddenSourceId();
        // The cabinet is baked with neighbouring fixtures. Only the hinged arm moves.
        double time=level.getGameTime()+(double)Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        for(var gate:com.sora.splineroads.editor.TollGates.arms(level))if(frustum.isVisible(gate.sweep())){
            CityEditor.renderFixtures(pose.last().pose(),buffers,gate.parts(time));
            rendered=true;
        }
        for(var region:regions.regions())for(var item:region.gates){
            if(item.id.equals(hidden)||!frustum.isVisible(item.bounds()))continue;
            CityEditor.renderFixtures(pose.last().pose(),buffers,item.gate.parts(time));
            rendered=true;
        }
        for(var region:regions.blockRegions()){
            if(!frustum.isVisible(region.bounds()))continue;
            for(var block:region.blocks)if(frustum.isVisible(block.bounds())){
                if(block.id.equals(hidden))continue;
                if(block.kind==StreetDecor.Kind.CUSTOM)CustomFacilityRenderer.draw(level,pose,buffers,block,false);
                else renderBlock(level,pose,buffers,block);
                rendered=true;
            }
        }
        if(editor!=null&&editor.customGhost()!=null){
            CustomFacilityRenderer.draw(level,pose,buffers,editor.customGhost(),true);rendered=true;
        }
        if(tool!=null){
            if(tool.preview!=null){renderBlock(level,pose,buffers,tool.preview);rendered=true;}
            var highlight=tool.removing?tool.target:tool.preview;
            if(highlight!=null){
                net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose,buffers.getBuffer(net.minecraft.client.renderer.RenderType.lines()),
                    highlight.bounds().inflate(.002),.12f,.85f,.95f,1);rendered=true;
            }
        }
        return rendered;
    }
    private static final Map<StreetDecor,Optional<BlockEntity>> decorativeEntities=new WeakHashMap<>();
    private static BlockEntity displayEntity(ClientLevel level,StreetDecor item,BlockPos pos){
        if(item.snapshot==null)return null;
        return decorativeEntities.computeIfAbsent(item,k->{
            var state=k.snapshot.state();
            if(state.getBlock() instanceof EntityBlock host)try{
                var entity=host.newBlockEntity(pos,state);
                if(entity!=null){entity.loadWithComponents(k.snapshot.entityTag(),level.registryAccess());entity.setLevel(level);return Optional.of(entity);}
            }catch(RuntimeException ignored){/* A custom renderer may require a real installed entity. */}
            return Optional.empty();
        }).orElse(null);
    }
    private static void renderBlock(ClientLevel level,com.mojang.blaze3d.vertex.PoseStack pose,
                                    net.minecraft.client.renderer.MultiBufferSource buffers,StreetDecor item){
        var block=com.sora.splineroads.editor.SurfaceDecorations.block(item.material);
        pose.pushPose();
        try{
            pose.translate(item.foot.x(),item.foot.y(),item.foot.z());
            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(item.rotation*15));
            pose.translate(-.5,item.snapshot==null?0:-item.snapshot.bottom(),-.5);
            int light=net.minecraft.client.renderer.LevelRenderer.getLightColor(level,net.minecraft.core.BlockPos.containing(item.foot.x(),item.foot.y()+.5,item.foot.z()));
            var mc=Minecraft.getInstance();var renderer=mc.getBlockRenderer();
            if(!com.sora.splineroads.editor.SurfaceDecorations.registered(item.material)){
                renderer.getModelRenderer().renderModel(pose.last(),buffers.getBuffer(net.minecraft.client.renderer.Sheets.solidBlockSheet()),
                    null,mc.getModelManager().getMissingModel(),1,1,1,light,net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
                return;
            }
            var state=item.snapshot==null?block.defaultBlockState():item.snapshot.state();
            int overlay=net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY;
            var pos=BlockPos.containing(item.foot.x(),item.foot.y(),item.foot.z());
            var entity=displayEntity(level,item,pos);var view=new DecorBlockView(level,pos,state,entity);boolean baked=false;
            try{
                if(!state.getFluidState().isEmpty()){view.renderFluid(pose.last(),buffers);baked=true;}
                if(state.getRenderShape()==RenderShape.MODEL){
                    var data=renderer.getBlockModel(state).getModelData(view,pos,state,entity==null?ModelData.EMPTY:entity.getModelData());
                    renderer.renderSingleBlock(state,pose,buffers,light,overlay,data,null);baked=true;
                }
                if(entity!=null){
                    var custom=mc.getBlockEntityRenderDispatcher().getRenderer(entity);
                    if(custom!=null){custom.render(entity,mc.getTimer().getGameTimeDeltaPartialTick(false),pose,buffers,light,overlay);return;}
                }
                if(baked)return;
            }catch(RuntimeException ignored){if(baked)return;}
            if(item.snapshot!=null){
                pose.translate(.5,.5,.5);
                mc.getItemRenderer().renderStatic(item.snapshot.displayItem(),net.minecraft.world.item.ItemDisplayContext.NONE,
                        light,overlay,pose,buffers,level,0);
            }
        }finally{pose.popPose();}
    }
    private static void prepare(Mesh entry,Collection<StreetDecor> items,com.sora.splineroads.graph.Point3 origin,
                                int phase,ClientLevel level,long now){
        if(entry.model!=null&&now<entry.nextCheck&&now>=entry.nextCheck-20)return;
        // Preserve the existing maximum light-refresh delay. A regional capture also
        // deduplicates sample positions shared by neighbouring furniture.
        if(entry.model==null||!entry.lighting.unchanged(level)){
            entry.close();entry.model=new RoadMesh(origin);
            entry.lighting=new PavementLighting.Samples();
            PavementLighting.capture(entry.lighting);
            try{
                for(var item:items)CityEditor.renderFixtures(entry.model.local,entry.model,item.parts());
                entry.model.upload();
            }catch(RuntimeException ex){entry.close();throw ex;}
            finally{PavementLighting.capture(null);}
        }
        entry.nextCheck=nextCheck(now,phase);
    }
    private static void invalidate(DecorRenderRegions.Region region){
        var entry=cached.remove(region);
        if(entry!=null){entry.close();if(entry==isolated)isolated=null;}
    }
    static void removed(UUID id){
        invalidate(regions.containing(id));
    }
    static void clear(){
        cached.values().forEach(RegionMesh::close);cached.clear();regions.clear();
        CustomFacilityRenderer.clear();decorativeEntities.clear();previousStore=null;revision=Long.MIN_VALUE;isolated=null;
    }
}
