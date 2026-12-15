package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.GameType;

/** Scenes use the same terrain, road transaction and background queue as player construction. */
public final class VisualFeedbackScene {
    public RoadGraph.Segment curve;
    public Point3 tower, junction, interchange;
    private UUID sideJob, interchangeJob;
    private final List<BlockPos> lightBlocks = new ArrayList<>();
    private CrossSection section(String key) {
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(key)).findFirst().orElseThrow();
    }
    private RoadGraph.Segment segment(ServerPlayer player,Point3 a,Point3 b,Point3 out,Point3 in,CrossSection profile,RoadGraph.Structure structure) {
        var start=new RoadGraph.Node(UUID.randomUUID(),a);
        var end=new RoadGraph.Node(UUID.randomUUID(),b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),out,in,profile,5,structure));
    }
    private RoadGraph.Segment line(ServerPlayer p,Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure type){
        var c=RoadCurve.line(a,b);return segment(p,a,b,c.out(),c.in(),profile,type);
    }
    static <T> T loaded(ServerPlayer p,Supplier<T> action) {
        var seen=new HashSet<Long>();
        while(true)try{return action.get();}catch(BuildWorkload.NeedsChunks wait){
            if(!seen.add(wait.chunk))throw wait;
            p.serverLevel().getChunk(ChunkPos.getX(wait.chunk),ChunkPos.getZ(wait.chunk));
        }
    }
    static void build(ServerPlayer p,GraphStorage store,List<RoadGraph.Segment> roads){
        for(var s:roads)for(long chunk:SpatialRoads.Geometry.of(s).chunks()){
            int cx=ChunkPos.getX(chunk),cz=ChunkPos.getZ(chunk);
            for(int x=cx-1;x<=cx+1;x++)for(int z=cz-1;z<=cz+1;z++)p.serverLevel().getChunk(x,z);
        }
        loaded(p,()->{
            var change=EditorServer.planStructures(p.serverLevel(),store,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
            var geometry=EditorServer.validateChange(p,store,change);
            change=TerrainEdits.prepare(p,store,change,geometry);
            EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);
            return true;
        });
    }
    public void start(ServerPlayer player,Point3 center) {
        player.setGameMode(GameType.CREATIVE);
        player.serverLevel().getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(false,player.serverLevel().getServer());
        player.serverLevel().setWeatherParameters(60000,0,false,false);
        var store=GraphStorage.in(player.serverLevel());
        var a=center.add(new Point3(-80,0,-24));var b=center.add(new Point3(78,0,37));
        curve=segment(player,a,b,a.add(new Point3(48,0,0)),b.add(new Point3(-36,0,-45)),section("o4_yellow"),RoadGraph.Structure.GROUND);
        var bridgeStart=center.add(new Point3(-72,11,-161));
        var bridge=line(player,bridgeStart,bridgeStart.add(new Point3(144,0,0)),section("o2_yellow").withBridge(new BridgeDesign.Settings(BridgeDesign.Type.SUSPENSION,192,0,0)),RoadGraph.Structure.ELEVATED);
        junction=center.add(new Point3(0,0,200));
        var main=line(player,junction.add(new Point3(-65,0,0)),junction.add(new Point3(65,0,0)),section("o6_green_walk"),RoadGraph.Structure.GROUND);
        build(player,store,List.of(curve,bridge,main));
        curve=store.graph.segment(curve.edge().id());
        var bridgeRoad=store.graph.segment(bridge.edge().id());
        var parts=store.spatial.fixtures(bridgeRoad.edge().id());
        var towers=parts.stream().filter(v->v.surface()==RoadFixtures.Surface.CONCRETE&&v.height()>15&&v.a().distance(v.b())<.01).toList();
        if(towers.size()!=4)throw new IllegalStateException("预期四主塔，实际 "+towers.size());
        var t=towers.stream().min(Comparator.comparingDouble(v->v.a().x()-.1*v.a().z())).orElseThrow();
        tower=t.a().add(new Point3(0,t.height(),0));
        for(var lamp:store.spatial.fixtures(curve.edge().id()))if(lamp.surface()==RoadFixtures.Surface.LAMP){
            var v=lamp.a().mix(lamp.b(),.5);
            var pos=BlockPos.containing(v.x(),v.y()-.05,v.z());
            for(var candidate:List.of(pos,pos.below(4)))
                if(player.serverLevel().getBlockState(candidate).is(Blocks.LIGHT)&&!lightBlocks.contains(candidate))lightBlocks.add(candidate);
        }
        if(lightBlocks.size()<4)throw new IllegalStateException("弯道有效光源不足 "+lightBlocks.size());
        var branch=line(player,junction.add(new Point3(0,0,65)),junction,section("o4_yellow_walk"),RoadGraph.Structure.GROUND);
        var input=new CompoundTag();input.putBoolean("ManualQueue",true);input.putBoolean("OneSideContact",true);input.putUUID("DraftId",UUID.randomUUID());
        var reply=new CompoundTag();EditorServer.prepareRoute(player,store,List.of(branch),input,reply);
        if(!reply.getBoolean("StartRequested"))throw new IllegalStateException("单边队列未请求自动开工");
        sideJob=reply.getUUID("JobId");interchange=center.add(new Point3(1000,0,0));
    }
    private CompoundTag job(ServerPlayer p,UUID id){
        var cmd=new CompoundTag();cmd.putUUID("JobId",id);cmd.putString("Op","list");var reply=new CompoundTag();
        GraphStorage.in(p.serverLevel()).jobs.command(p,GraphStorage.in(p.serverLevel()),cmd,reply);
        if(reply.getBoolean("Paused"))throw new IllegalStateException("施工意外暂停 "+reply);
        return reply;
    }
    public String pollSide(ServerPlayer p){
        var status=job(p,sideJob);
        if("REVIEW".equals(status.getString("Phase")))throw new IllegalStateException("无冲突单边任务未自动开工 "+status);
        if(!"DONE".equals(status.getString("Phase")))return null;
        if(status.getInt("Total")<1||status.getInt("Built")!=status.getInt("Total"))throw new IllegalStateException(status.toString());
        var saved=GraphStorage.read(GraphStorage.in(p.serverLevel()).save(new CompoundTag()));
        var node=saved.graph.nodes().stream().filter(n->n.position().distance(junction)<.01&&n.oneSide()).findFirst().orElseThrow();
        var hub=saved.spatial.hub(node.id());
        if(hub==null||hub.cuts().size()!=3||hub.turns().stream().anyMatch(t->!Set.of("直行","右转").contains(t.movement())))throw new IllegalStateException("读回的单边路口车道不符");
        return "job="+sideJob+" phase=DONE built="+status.getInt("Built")+"/"+status.getInt("Total")+" saved arms=3 movements="+hub.turns().size();
    }
    public void lights(ServerPlayer p,boolean enabled) {
        for(var pos:lightBlocks)p.serverLevel().setBlock(pos,enabled?Blocks.LIGHT.defaultBlockState():Blocks.AIR.defaultBlockState(),3);
    }
    public int lightCount(){return lightBlocks.size();}
    public void startInterchange(ServerPlayer p){
        p.setGameMode(GameType.CREATIVE);
        p.teleportTo(p.serverLevel(),interchange.x(),interchange.y()+1,interchange.z(),0,0);
        var store=GraphStorage.in(p.serverLevel());var t=new CompoundTag();t.putBoolean("Place",true);t.putString("Op","interchange");
        t.putString("Style","CLOVER_INDIRECT");t.put("Center",GraphStorage.point(interchange));t.putBoolean("ManualQueue",true);
        var change=loaded(p,()->EditorServer.changes(p,store,t));var reply=new CompoundTag();
        var job=store.jobs.enqueueEdit(p,store,change,t,reply);job.speed=ConstructionJobs.Speed.FAST;interchangeJob=reply.getUUID("JobId");
    }
    public String pollInterchange(ServerPlayer p){
        var status=job(p,interchangeJob);
        var store=GraphStorage.in(p.serverLevel());
        if("REVIEW".equals(status.getString("Phase"))){
            var cmd=new CompoundTag();cmd.putString("Op","build");cmd.putUUID("JobId",interchangeJob);store.jobs.command(p,store,cmd,new CompoundTag());
        }
        if(!"DONE".equals(status.getString("Phase")))return null;
        var pieces=store.graph.edges().stream().map(RoadGraph.Edge::interchange).filter(Objects::nonNull).toList();
        if(pieces.size()!=status.getInt("Built")||pieces.stream().map(InterchangeLayout.Piece::name).distinct().count()!=13)throw new IllegalStateException("立交实建不完整 "+status);
        return "interchange="+interchangeJob+" pieces="+pieces.size()+" distinct alignments=13";
    }
}
