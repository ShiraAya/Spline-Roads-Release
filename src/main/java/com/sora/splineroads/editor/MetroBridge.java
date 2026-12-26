package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.server.ServerLifecycleHooks;

/** Optional MTR boundary. None of the signatures loaded without MTR refer to
 * its classes. The existing simulator tick hook is also the serialization
 * point for threaded servers. Only values and immutable plans cross threads. */
public final class MetroBridge {
    private MetroBridge(){}
    private record Task<T>(MinecraftServer server,String dimension,boolean forced,Function<Object,T> run,CompletableFuture<T> result){
        void execute(Object simulator){
            if(result.isDone())return;
            try(var policy=ForceBuild.scope(forced)){result.complete(run.apply(simulator));}
            catch(RuntimeException|LinkageError e){result.completeExceptionally(e);}
        }
    }
    private static final ConcurrentHashMap<UUID,Task<?>> pending=new ConcurrentHashMap<>();

    static final String REQUIRED="原生轨道需要 MTR 3.x 或 4.x（Forge 1.20.1）";
    // Forge's loaded mod set is immutable during play. Resolve the metadata once,
    // including when an older MTR is present. No MTR types enter the common API.
    private record Support(ModList owner,boolean enabled,boolean legacy){}
    private static volatile Support support;
    static boolean supportsVersion(String version){
        return supports3(version)||version!=null&&version.matches("4\\.[0-9]+(?:\\.[0-9]+)*(?:[-+][0-9A-Za-z]+(?:[.+_-][0-9A-Za-z]+)*)?");
    }
    static boolean supports3(String version){
        return version!=null&&version.matches("(?:1\\.20(?:\\.1)?-)?3\\.[0-9]+(?:\\.[0-9]+)*(?:[-+][0-9A-Za-z]+(?:[.+_-][0-9A-Za-z]+)*)?");
    }
    public static boolean mtr3(){
        var loaded=resolve();
        return loaded!=null&&loaded.legacy();
    }
    public static boolean available(){
        var loaded=resolve();
        return loaded!=null&&loaded.enabled();
    }
    private static Support resolve(){
        var mods=ModList.get();
        if(mods==null)return null;
        var current=support;
        if(current!=null&&current.owner()==mods)return current;
        var mtr=mods.getModContainerById("mtr").orElse(null);
        String version=mtr==null?null:mtr.getModInfo().getVersion().toString();
        boolean legacy=supports3(version);
        boolean enabled=supportsVersion(version);
        if(legacy)try{
            enabled=MetroMtr3.supported();
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            enabled=false;
            com.mojang.logging.LogUtils.getLogger().warn("MTR 3 API unavailable, using station markers",e);
        }
        return support=new Support(mods,enabled,legacy&&enabled);
    }
    // MTR 3 stores its graph on ServerLevel. Only the Minecraft server thread
    // may touch it. A failed mutation completes the same future as in MTR 4.
    private static <T> CompletableFuture<T> legacy(ServerLevel level,java.util.function.Supplier<T> action){
        boolean forced=ForceBuild.enabled();
        var future=new CompletableFuture<T>();
        try{
            level.getServer().execute(()->{
                try(var policy=ForceBuild.scope(forced)){future.complete(action.get());}
                catch(RuntimeException|LinkageError ex){future.completeExceptionally(ex);}
            });
        }catch(RuntimeException|LinkageError ex){future.completeExceptionally(ex);}
        return future;
    }
    private static <T> CompletableFuture<T> submit(ServerLevel level,Function<Object,T> operation){
        if(!available())return CompletableFuture.failedFuture(new IllegalArgumentException(REQUIRED));
        var key=level.dimension().location();
        var id=UUID.randomUUID();
        var result=new CompletableFuture<T>();
        pending.put(id,new Task<>(level.getServer(),key.getNamespace()+"/"+key.getPath(),ForceBuild.enabled(),operation,result));
        // A timeout may remove a waiting job, never a mutation already claimed
        // by MTR. Otherwise the world could be rolled back after installing rails.
        CompletableFuture.delayedExecutor(20,TimeUnit.SECONDS).execute(()->{
            var task=pending.remove(id);
            if(task!=null)task.result.completeExceptionally(new IllegalArgumentException("MTR 模拟器未响应，请核对维度和模组版本"));
        });
        return result;
    }
    public static void tick(Object simulator){
        if(pending.isEmpty())return;
        var server=ServerLifecycleHooks.getCurrentServer();
        var dimension=MetroMtr.dimension(simulator);
        for(var e:pending.entrySet()){
            var task=e.getValue();
            if(task.server==server&&task.dimension.equals(dimension)&&pending.remove(e.getKey(),task)){
                task.execute(simulator);return;
            }
        }
    }
    public static CompletableFuture<Integer> sidingAngle(ServerLevel level,BlockPos siding){
        if(mtr3())return legacy(level,()->MetroMtr3.sidingAngle(level,siding));
        return submit(level,sim->MetroMtr.sidingAngle(sim,siding));
    }
    public static CompletableFuture<MetroPlan.Origin> origin(ServerLevel level,MetroPlan.Request request){
        if(mtr3())return legacy(level,()->MetroMtr3.origin(level,request));
        return submit(level,sim->MetroMtr.origin(sim,request));
    }
    static CompletableFuture<java.util.function.Consumer<ServerLevel>> rename(ServerLevel level,
            java.util.List<MetroPlan.Site> groups,String before,String after){
        if(mtr3())return legacy(level,()->MetroMtr3.rename(level,groups,before,after));
        return submit(level,sim->MetroMtr.rename(sim,groups,before,after));
    }
    public static CompletableFuture<Boolean> installed(ServerLevel level,UUID project,MetroPlan plan){
        if(mtr3())return legacy(level,()->new MetroMtr3(level,project,plan).installed());
        return submit(level,sim->new MetroMtr(sim,project,plan).installed());
    }
    public static CompletableFuture<Void> apply(ServerLevel level,UUID project,MetroPlan plan,boolean undo,boolean dryRun,Set<BlockPos> footprint){
        if(mtr3())return legacy(level,()->{
            new MetroMtr3(level,project,plan).apply(undo,dryRun,footprint);
            return null;
        });
        var server=level.getServer();
        return submit(level,sim->{
            var packets=new MetroMtr(sim,project,plan).apply(undo,dryRun,footprint);
            if(packets!=null)try{
                server.execute(()->packets.accept(level));
            }catch(RuntimeException|LinkageError e){
                // A world stopping between commit and dispatch must not turn
                // a successful database mutation into a block-only rollback.
                com.mojang.logging.LogUtils.getLogger().warn("MTR refresh deferred to next login",e);
            }
            return null;
        });
    }
}
