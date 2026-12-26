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
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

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

    static final String REQUIRED="原生轨道需要 MTR 4.1.0-beta.1 或 beta.2（NeoForge 1.21.1）";
    // These NeoForge builds expose the same Rail factory and simulator APIs.
    // An unknown ABI must keep independent stations on marker blocks.
    public static boolean available(){
        var mods=ModList.get();
        return mods!=null&&mods.getModContainerById("mtr").map(mod->switch(mod.getModInfo().getVersion().toString()){
            case "4.1.0-beta.1","4.1.0-beta.2" -> true;
            default -> false;
        }).orElse(false);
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
        return submit(level,sim->MetroMtr.sidingAngle(sim,siding));
    }
    public static CompletableFuture<MetroPlan.Origin> origin(ServerLevel level,MetroPlan.Request request){
        return submit(level,sim->MetroMtr.origin(sim,request));
    }
    static CompletableFuture<java.util.function.Consumer<ServerLevel>> rename(ServerLevel level,
            java.util.List<MetroPlan.Site> groups,String before,String after){
        return submit(level,sim->MetroMtr.rename(sim,groups,before,after));
    }
    public static CompletableFuture<Boolean> installed(ServerLevel level,UUID project,MetroPlan plan){
        return submit(level,sim->new MetroMtr(sim,project,plan).installed());
    }
    public static CompletableFuture<Void> apply(ServerLevel level,UUID project,MetroPlan plan,boolean undo,boolean dryRun,Set<BlockPos> footprint){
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
