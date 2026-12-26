package com.sora.splineroads.rail;

import com.sora.splineroads.editor.MetroBridge;
import com.sora.splineroads.graph.RoadGraph;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.ModList;

/** Snapshot requests contain only values. MTR 3 uses the server thread and MTR 4 the simulator thread. */
public final class RailSelection {
    static final Map<UUID,Request> pending=new ConcurrentHashMap<>();
    public record Pair(BlockPos from,BlockPos to,int createAxis){
        public Pair(BlockPos from,BlockPos to){this(from,to,0);}
    }
    public record Hit(Pair pair,double depth){}
    public static Hit createHit(net.minecraft.world.level.Level level,net.minecraft.world.phys.Vec3 eye,net.minecraft.world.phys.Vec3 ray,double reach,Collection<BlockPos> turns){
        return CreateTracks.pick(level,eye,ray,reach,turns);
    }
    public static com.sora.splineroads.graph.Point3 curveHandle(ServerLevel level,List<Pair> pairs,RoadGraph.RailPath bed,boolean start){
        if(createAvailable()&&pairs.stream().anyMatch(p->p.createAxis()==-1))return CreateTracks.curveHandle(level,pairs,bed,start);
        return bed.points().get(start?0:bed.points().size()-1);
    }
    record Request(String dimension,List<Pair> pairs,CompletableFuture<List<RoadGraph.RailPath>> result) {}
    public static boolean mtrAvailable(){return MetroBridge.available();}
    public static boolean createAvailable(){return ModList.get().isLoaded("create") && CreateTracks.available();}
    public static boolean available(){return mtrAvailable() || createAvailable();}
    public static boolean createNode(Block block){return createAvailable()&&CreateTracks.node(block);}
    public static boolean node(Block block){
        return mtrAvailable()&&(MetroBridge.mtr3()?Mtr3Tracks.node(block):MtrTracks.node(block))
                ||createAvailable()&&CreateTracks.node(block);
    }
    public static boolean preserve(Block block){
        if(node(block))return true;
        if(!createAvailable())return false;
        var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block);
        return id.getNamespace().equals("create") && id.getPath().equals("fake_track");
    }
    public static CompletableFuture<RoadGraph.RailPath> read(UUID owner,ServerLevel level,BlockPos from,BlockPos to){
        return readAll(owner,level,List.of(new Pair(from,to))).thenApply(result->result.get(0));
    }
    public static CompletableFuture<List<RoadGraph.RailPath>> readAll(UUID owner,ServerLevel level,List<Pair> pairs){
        if(!available())throw new IllegalArgumentException("铁路选轨需要 MTR 3.x / 4.x 或机械动力");
        if(pairs.isEmpty()||pairs.size()>8)throw new IllegalArgumentException("请选择 1–8 股铁轨");
        if(MetroBridge.mtr3()&&!level.getServer().isSameThread()){
            var copy=List.copyOf(pairs);
            return CompletableFuture.supplyAsync(()->readAll(owner,level,copy),level.getServer()).thenCompose(future->future);
        }
        Boolean create=null;
        for(var pair:pairs){
            var from=pair.from();var to=pair.to();
            if(!level.hasChunkAt(from)||!level.hasChunkAt(to)||!node(level.getBlockState(from).getBlock())||!node(level.getBlockState(to).getBlock()))
                throw new IllegalArgumentException("请选择两个已加载的轨道端点");
            boolean fromCreate=createAvailable() && CreateTracks.node(level.getBlockState(from).getBlock());
            boolean toCreate=createAvailable() && CreateTracks.node(level.getBlockState(to).getBlock());
            if(fromCreate!=toCreate || create!=null && create!=fromCreate)
                throw new IllegalArgumentException("同一组路基请选择同一模组的轨道");
            create=fromCreate;
            if(!fromCreate&&pair.createAxis()!=0||pair.createAxis() < -1)throw new IllegalArgumentException("无效的轨道选择");
            if(from.equals(to)&&pair.createAxis()<=0)throw new IllegalArgumentException("铁路起点和终点相同");
        }
        if(Boolean.TRUE.equals(create)){
            cancel(owner);
            return CompletableFuture.completedFuture(CreateTracks.read(level,pairs));
        }
        if(MetroBridge.mtr3()){
            cancel(owner);
            try{return CompletableFuture.completedFuture(Mtr3Tracks.read(level,pairs));}
            catch(RuntimeException|LinkageError ex){return CompletableFuture.failedFuture(ex);}
        }
        var d=level.dimension().location();var done=new CompletableFuture<List<RoadGraph.RailPath>>();
        var request=new Request(d.getNamespace()+"/"+d.getPath(),List.copyOf(pairs),done);
        var old=pending.put(owner,request);
        if(old!=null)old.result.cancel(false);
        done.orTimeout(15,TimeUnit.SECONDS).whenComplete((v,e)->pending.remove(owner,request));
        return done;
    }
    public static void tick(Object simulator){
        com.sora.splineroads.editor.MetroBridge.tick(simulator);
        if(!pending.isEmpty())MtrTracks.tick(simulator);
    }
    public static void cancel(UUID id){var request=pending.remove(id);if(request!=null)request.result.cancel(false);}
    private RailSelection(){}
}
