package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.levelgen.Heightmap;

/** Read-only proof that focused terrain belongs to vanilla's current draw list. */
final class NativeTerrainReadiness {
    @FunctionalInterface interface Visible {boolean test(Point3 point)throws Exception;}
    private static final int REQUIRED_FRAMES=4;
    private int readyFrames;
    private long lastFrame=-1,lastReport;
    private String status="Terrain has not been observed";
    void reset(){readyFrames=0;lastFrame=-1;lastReport=0;status="Waiting for the new terrain view";}
    String status(){return status;}
    private static final class Access {
        static final Field VIEW,FRUSTUM,CHUNK,FULL_UPDATE,RECENT,NEEDS_FULL,NEXT_FULL,NEEDS_FRUSTUM,DISTANCE;
        static final Method AT;
        static{
            try{
                VIEW=field(LevelRenderer.class,"viewArea");
                FRUSTUM=field(LevelRenderer.class,"renderChunksInFrustum");
                CHUNK=field(Class.forName("net.minecraft.client.renderer.LevelRenderer$RenderChunkInfo"),"chunk");
                FULL_UPDATE=field(LevelRenderer.class,"lastFullRenderChunkUpdate");
                RECENT=field(LevelRenderer.class,"recentlyCompiledChunks");
                NEEDS_FULL=field(LevelRenderer.class,"needsFullRenderChunkUpdate");
                NEXT_FULL=field(LevelRenderer.class,"nextFullUpdateMillis");
                NEEDS_FRUSTUM=field(LevelRenderer.class,"needsFrustumUpdate");
                DISTANCE=field(LevelRenderer.class,"lastViewDistance");
                AT=ViewArea.class.getDeclaredMethod("getRenderChunkAt",BlockPos.class);AT.setAccessible(true);
            }catch(ReflectiveOperationException failure){throw new ExceptionInInitializerError(failure);}
        }
        private static Field field(Class<?> type,String name)throws ReflectiveOperationException{
            var result=type.getDeclaredField(name);result.setAccessible(true);return result;
        }
    }
    boolean ready(Minecraft mc,EditorScreen editor,Point3 focus,Visible visible)throws Exception{
        if(mc.level==null||focus==null)return waiting(mc,focus,"Client world or focus is unavailable");
        if(Math.floorMod(mc.level.getDayTime(),24000)!=6000)
            return waiting(mc,focus,"Waiting for server daylight: "+mc.level.getDayTime());
        var area=(ViewArea)Access.VIEW.get(mc.levelRenderer);
        if(area==null)return waiting(mc,focus,"Vanilla view area is unavailable");
        var drawn=Collections.newSetFromMap(new IdentityHashMap<ChunkRenderDispatcher.RenderChunk,Boolean>());
        for(var info:(List<?>)Access.FRUSTUM.get(mc.levelRenderer))drawn.add((ChunkRenderDispatcher.RenderChunk)Access.CHUNK.get(info));
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        int cameraX=(int)Math.floor(eye.x)>>4,cameraZ=(int)Math.floor(eye.z)>>4;
        // Leave a neighbour margin inside the current camera subscription.
        // Bridges and cycle excavations use their actual terrain height, not
        // the editing focus height. Empty or hidden columns are not targets.
        int range=Math.max(1,mc.options.getEffectiveRenderDistance()-2),points=0,empty=0;
        var sections=new HashSet<BlockPos>();
        for(int dx=-96;dx<=96;dx+=16)for(int dz=-96;dz<=96;dz+=16){
            int x=(int)Math.floor(focus.x())+dx,z=(int)Math.floor(focus.z())+dz;
            if(Math.abs((x>>4)-cameraX)>range||Math.abs((z>>4)-cameraZ)>range)continue;
            if(!visible.test(new Point3(x+.5,focus.y(),z+.5)))continue;
            var chunk=mc.level.getChunkSource().getChunkNow(x>>4,z>>4);
            if(chunk==null)return waiting(mc,focus,"Client terrain chunk is missing at "+(x>>4)+","+(z>>4));
            int y=mc.level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)-1;
            var ground=new BlockPos.MutableBlockPos(x,y,z);
            while(y>=mc.level.getMinBuildHeight()){
                var block=chunk.getBlockState(ground);
                if(!block.isAir()&&(block.getRenderShape()!=RenderShape.INVISIBLE||!block.getFluidState().isEmpty()))break;
                ground.setY(--y);
            }
            if(y<mc.level.getMinBuildHeight()){empty++;continue;}
            if(!visible.test(new Point3(x+.5,y+1.02,z+.5)))continue;
            var sky=ground.above(65);
            if(mc.level.getBrightness(LightLayer.SKY,sky)<14)
                return waiting(mc,focus,"Terrain skylight has not arrived at "+sky);
            points++;
            var expected=new BlockPos(x&~15,y&~15,z&~15);
            if(!sections.add(expected))continue;
            var section=(ChunkRenderDispatcher.RenderChunk)Access.AT.invoke(area,ground);
            if(section==null)return waiting(mc,focus,"No vanilla render section for ground "+ground);
            // ViewArea is a ring buffer: isChunkCompiled alone can inspect a
            // compiled section at the player's body instead of this location.
            if(!section.getOrigin().equals(expected))return waiting(mc,focus,
                    "Vanilla terrain section is centred elsewhere: expected="+expected+" actual="+section.getOrigin());
            var compiled=section.getCompiledChunk();
            if(compiled==ChunkRenderDispatcher.CompiledChunk.UNCOMPILED||compiled.hasNoRenderableLayers()||section.isDirty())
                return waiting(mc,focus,"Terrain section is not ready at "+expected+" compiled="+(compiled!=ChunkRenderDispatcher.CompiledChunk.UNCOMPILED)
                        +" layers="+!compiled.hasNoRenderableLayers()+" dirty="+section.isDirty()+" neighbours="+section.hasAllNeighbors()
                        +" actualOrigin="+section.getOrigin()+" drawn="+drawn.contains(section)
                        +" geometricFrustum="+mc.levelRenderer.getFrustum().isVisible(section.getBoundingBox())
                        +" lightOn="+mc.level.getLightEngine().lightOnInSection(SectionPos.of(expected))
                        +" skySection="+mc.level.getLightEngine().getDebugSectionType(LightLayer.SKY,SectionPos.of(expected))
                        +" blockSection="+mc.level.getLightEngine().getDebugSectionType(LightLayer.BLOCK,SectionPos.of(expected)));
            if(!drawn.contains(section))return waiting(mc,focus,"Compiled ground is absent from the current vanilla draw list at "+expected);
        }
        if(points==0)return waiting(mc,focus,"No visible rendered ground near the focus; empty columns="+empty);
        long rendered=editor.renderedScreenFrames();
        boolean newFrame=rendered!=lastFrame;
        if(newFrame){lastFrame=rendered;readyFrames++;}
        status="Actual terrain ready: points="+points+" sections="+sections.size()+" frustum="+drawn.size()+" frames="+readyFrames+"/"+REQUIRED_FRAMES;
        if(newFrame&&readyFrames==REQUIRED_FRAMES)System.out.println("[SR native terrain] "+status+" focus="+focus);
        return readyFrames>=REQUIRED_FRAMES;
    }
    static boolean centeredAt(Minecraft mc,BlockPos point)throws ReflectiveOperationException{
        var area=(ViewArea)Access.VIEW.get(mc.levelRenderer);
        if(area==null)return false;
        var section=(ChunkRenderDispatcher.RenderChunk)Access.AT.invoke(area,point);
        return section!=null&&section.getOrigin().equals(new BlockPos(point.getX()&~15,point.getY()&~15,point.getZ()&~15));
    }
    private boolean waiting(Minecraft mc,Point3 focus,String reason)throws ReflectiveOperationException{
        readyFrames=0;lastFrame=-1;status=reason;
        long now=System.nanoTime();
        if(lastReport==0||now-lastReport>=10_000_000_000L){
            lastReport=now;System.out.println("[SR native terrain] "+reason+" focus="+focus
                    +" camera="+mc.gameRenderer.getMainCamera().getPosition()+" body="+(mc.player==null?"none":mc.player.position())
                    +" renderer="+rendererState(mc));
        }
        return false;
    }
    private static String rendererState(Minecraft mc)throws ReflectiveOperationException{
        var renderer=mc.levelRenderer;
        var full=(java.util.concurrent.Future<?>)Access.FULL_UPDATE.get(renderer);
        var recent=(java.util.Collection<?>)Access.RECENT.get(renderer);
        return "{viewDistance="+Access.DISTANCE.getInt(renderer)+"/"+mc.options.getEffectiveRenderDistance()
                +",fullFuture="+(full==null?"none":"done="+full.isDone()+" cancelled="+full.isCancelled())
                +",needsFull="+Access.NEEDS_FULL.getBoolean(renderer)+",recent="+recent.size()
                +",nextFullInMs="+(((java.util.concurrent.atomic.AtomicLong)Access.NEXT_FULL.get(renderer)).get()-System.currentTimeMillis())
                +",needsFrustum="+((java.util.concurrent.atomic.AtomicBoolean)Access.NEEDS_FRUSTUM.get(renderer)).get()+"}";
    }
}
