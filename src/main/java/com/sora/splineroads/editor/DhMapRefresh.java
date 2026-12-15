package com.sora.splineroads.editor;

import java.lang.reflect.*;
import java.util.Set;
import net.minecraft.world.level.*;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

/** Replace the former voxelized SR layer in old DH terrain while its real chunk is available. */
final class DhMapRefresh {
    private static final Logger LOG=LogUtils.getLogger();
    private static final String API="com.seibel.distanthorizons.api.";
    private record Hooks(Field repo,Field world,Method loaded,Method readOnly,Method levels,Method unwrap,Method overwrite,Field success){}
    private static Hooks hooks;
    private static boolean unavailable;
    private static synchronized Hooks hooks(){
        if(hooks!=null||unavailable)return hooks;
        try{
            var delayed=Class.forName(API+"DhApi$Delayed");
            var level=Class.forName(API+"interfaces.world.IDhApiLevelWrapper");
            var world=delayed.getField("worldProxy");var repo=delayed.getField("terrainRepo");
            hooks=new Hooks(repo,world,world.getType().getMethod("worldLoaded"),world.getType().getMethod("getReadOnly"),
                world.getType().getMethod("getAllLoadedLevelWrappers"),level.getMethod("getWrappedMcObject"),
                repo.getType().getMethod("overwriteChunkDataAsync",level,Object[].class),Class.forName(API+"objects.DhApiResult").getField("success"));
        }catch(ReflectiveOperationException ex){
            unavailable=true;LOG.warn("DH terrain refresh API is unavailable",ex);
        }
        return hooks;
    }
    static void submit(Level level,Set<Long> pending){
        if((level.getGameTime()&3)!=0)return;
        var h=hooks();
        if(h==null){pending.clear();return;}
        try{
            var world=h.world.get(null);var repo=h.repo.get(null);
            if(world==null||repo==null||!(boolean)h.loaded.invoke(world)||(boolean)h.readOnly.invoke(world))return;
            Object wrapped=null;
            for(var candidate:(Iterable<?>)h.levels.invoke(world)){
                if(h.unwrap.invoke(candidate)==level){wrapped=candidate;break;}
            }
            if(wrapped==null)return;
            int submitted=0;
            for(var it=pending.iterator();it.hasNext()&&submitted<2;){
                long key=it.next();
                var chunk=level.getChunkSource().getChunkNow((int)key,(int)(key>>32));
                if(chunk==null){it.remove();continue;}
                var result=h.overwrite.invoke(repo,wrapped,new Object[]{chunk,level});
                if(!h.success.getBoolean(result))break;
                it.remove();submitted++;
            }
        }catch(ReflectiveOperationException ex){
            // During dimension transitions DH can lose its world between the two API calls.
            if(ex instanceof InvocationTargetException invocation&&invocation.getCause() instanceof IllegalStateException)return;
            synchronized(DhMapRefresh.class){if(!unavailable)LOG.warn("DH terrain refresh failed",ex);unavailable=true;hooks=null;}
        }
    }
    private DhMapRefresh(){}
}
