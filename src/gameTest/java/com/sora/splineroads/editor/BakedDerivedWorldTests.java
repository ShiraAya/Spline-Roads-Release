package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** A short work tail carries a real lane-count transition into an unchanged preceding segment. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class BakedDerivedWorldTests {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_baked_derived_test",UUID::compareTo);
    private static CrossSection profile(int lanes){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=0;i<lanes;i++)bands.add(new CrossSection.Band("lane_"+i,CrossSection.Kind.MOTOR,
                i<lanes/2?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        return new CrossSection("native_tail_"+lanes,1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
    }
    private static RoadGraph.Segment road(UUID owner,RoadGraph.Node start,RoadGraph.Node end,int lanes){
        var curve=RoadCurve.line(start.position(),end.position());
        // Zero boundary reach is a valid setting and isolates the 1.5 m topological bridge
        // from incidental chunk overlap caused by the default 2 m boundary sampling halo.
        var boundary=new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO,0,0,"");
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),curve.out(),curve.in(),profile(lanes),5,RoadGraph.Structure.GROUND,RoadGraph.RailPath.NONE,boundary,boundary));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long chunk:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
            level.getChunk(ChunkPos.getX(chunk)+dx,ChunkPos.getZ(chunk)+dz);
    }
    private static EditHistory.Change commit(ServerPlayer player,GraphStorage store,List<RoadGraph.Segment> roads){
        load(player.serverLevel(),roads);
        var change=EditorServer.planStructures(player.serverLevel(),store,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
        var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);return change;
    }
    private static boolean nativeAt(ServerLevel level,Point3 point){
        var pos=BlockPos.containing(point.x(),point.y()-.05,point.z());
        for(var box:level.getBlockState(pos).getCollisionShape(level,pos).toAabbs())if(
                point.x()>pos.getX()+box.minX&&point.x()<pos.getX()+box.maxX&&point.z()>pos.getZ()+box.minZ&&point.z()<pos.getZ()+box.maxZ
                &&Math.abs(pos.getY()+box.maxY-point.y())<1d/4096+1e-6)return true;
        return false;
    }
    @GameTest(template="flat_plot",batch="baked_derived_world",timeoutTicks=200000)
    public static void narrowExtensionRebakesUnchangedWideWorkSectionAndUndo(GameTestHelper h){
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","deep_ramp_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));var store=GraphStorage.in(level);
        var absolute=h.absolutePos(BlockPos.ZERO);
        double x=Math.floorDiv(absolute.getX(),16)*16+88000-.5,z=absolute.getZ()+62000.5,y=level.getMinBuildHeight()+12.25;
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));var join=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(65.5,0,0)));
        var end=new RoadGraph.Node(UUID.randomUUID(),join.position().add(new Point3(64,0,0)));
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRNativeTail"));player.setGameMode(GameType.CREATIVE);player.moveTo(x,y,z);
        var wide=RoadJunctions.workSections(road(player.getUUID(),a,join,4),64,false);var narrow=road(player.getUUID(),join,end,2);
        h.assertTrue(wide.size()==2&&Math.abs(wide.get(0).ribbon().length()-64)<1e-6&&Math.abs(wide.get(1).ribbon().length()-1.5)<1e-6,"原生短尾用例没有64m+1.5m工作链");
        h.assertTrue(Collections.disjoint(SpatialRoads.Geometry.of(wide.get(0)).chunks(),SpatialRoads.Geometry.of(narrow).chunks()),"原生短尾用例未隔开主体与新增窄路区块");
        var hostInstall=commit(player,store,wide);var baseline=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var part:wide)baseline.put(part.edge().id(),store.graph.segment(part.edge().id()));var terrainBefore=new HashMap<>(store.terrain);
        var all=new ArrayList<>(wide);all.add(narrow);load(level,all);
        var rawBefore=new HashMap<BlockPos,TerrainEdits.State>();
        for(var part:all)for(var cell:SpatialRoads.Geometry.of(part).cells())for(int yy=(int)Math.floor(y)-1;yy<=(int)Math.ceil(y);yy++){
            var pos=new BlockPos(cell.x(),yy,cell.z());rawBefore.put(pos,TerrainEdits.State.raw(level,pos));
        }
        var outer=new Point3(x+55.25,y,z+7.25);
        h.assertTrue(nativeAt(level,outer),"四车道主体原有外侧原生碰撞不存在");
        var extensionBase=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(narrow)));
        var geometry=EditorServer.validateChange(player,store,extensionBase);
        var extension=TerrainEdits.prepare(player,store,extensionBase,geometry);
        var exact=BakedRoadDecks.plan(player,store,extension,List.of(),geometry);
        var held=new HashSet<Long>();
        for(var part:all)for(long chunk:SpatialRoads.Geometry.of(part).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var pos=new ChunkPos(ChunkPos.getX(chunk)+dx,ChunkPos.getZ(chunk)+dz);
            if(held.add(pos.toLong()))level.getChunkSource().addRegionTicket(TICKET,pos,1,player.getUUID());
        }
        var preparation=new BakedRoadDecks.Preparation(player,store,extension,List.of(),geometry);
        long revision=store.graph.revision();
        h.onEachTick(new Runnable(){
            int stage,ticks;boolean finished;long deadline;
            @Override public void run(){
                if(finished)return;
                try{
                    // Headless ticks can outrun the worker and checkpoint IO; start the real deadline when this fixture runs.
                    if(ticks++==0)deadline=System.nanoTime()+120_000_000_000L;
                    h.assertTrue(System.nanoTime()<deadline,"跨区块短尾的原生碰撞准备超过120秒，stage="+stage+" ticks="+ticks);
                    if(stage==0){
                        if(!preparation.advance()||!TerrainJournal.advanceCheckpoint(level))return;
                        var prepared=preparation.result();
                        h.assertTrue(byPosition(prepared.edits()).equals(byPosition(exact)),"后台最终拓扑捕获与原同步短尾碰撞结果不同");
                        h.assertTrue(store.graph.revision()==revision&&nativeAt(level,outer),"只读准备提前改动了原宽路碰撞");
                        EditorServer.applyChange(player,store,revision,extension,geometry,prepared);
                        store.history.record(player.getUUID(),extension);EditorServer.checkpoint(player,extension);
                        h.assertTrue(store.graph.segment(wide.get(0).edge().id()).equals(baseline.get(wide.get(0).edge().id())),"短尾测试错误地显式修改了64m主体");
                        h.assertTrue(store.spatial.solid(wide.get(0).edge().id()).stream().noneMatch(face->Math.abs(face.ray(outer.add(new Point3(0,10,0)),new Point3(0,-1,0))-10)<1e-6),"新派生面没有把宽路外侧收窄");
                        h.assertTrue(!nativeAt(level,outer),"新派生面已收窄，但未改64m主体的旧外车道原生碰撞未清除");
                        h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(extension.id()),"短尾接窄路未形成一次撤销");
                        stage=1;
                    }else if(stage==1){
                        if(!TerrainJournal.advanceCheckpoint(level))return;
                        EditorServer.applyRoadHistory(player,store,store.history.pending(player.getUUID(),true),true);
                        h.assertTrue(nativeAt(level,outer),"一次撤销没有恢复原外车道原生碰撞");
                        for(var entry:baseline.entrySet())h.assertTrue(store.graph.segment(entry.getKey()).equals(entry.getValue()),"一次撤销没有恢复宽路原始分段");
                        h.assertTrue(store.graph.segment(narrow.edge().id())==null&&store.terrain.equals(terrainBefore),"一次撤销遗留窄路或地形所有权");
                        for(var entry:rawBefore.entrySet())h.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"短尾撤销未精确恢复原生方块/方块实体 "+entry.getKey());
                        stage=2;
                    }else if(stage==2){
                        if(!TerrainJournal.advanceCheckpoint(level))return;
                        var cleanup=hostInstall.reverse();EditorServer.applyChange(player,store,store.graph.revision(),cleanup,EditorServer.validateChange(player,store,cleanup));EditorServer.checkpoint(player,cleanup);
                        stage=3;
                    }else if(TerrainJournal.advanceCheckpoint(level)){
                        release();
                        System.out.println("FIX14_BAKED_DERIVED_WORLD work_sections=64+1.5 lanes=4_to_2 prepared_final_context=true exact_raster=true unchanged_host=true old_outer_native_cleared=true undo_exact_blocks="+rawBefore.size());h.succeed();
                    }
                }catch(Throwable failure){release();failure.printStackTrace();h.fail(failure.toString());}
            }
            private void release(){
                if(finished)return;finished=true;preparation.close();
                for(long chunk:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(chunk),1,player.getUUID());held.clear();
            }
        });
    }
    private static Map<BlockPos,TerrainEdits.Delta> byPosition(List<TerrainEdits.Delta> values){
        var result=new HashMap<BlockPos,TerrainEdits.Delta>();for(var value:values)if(result.put(value.pos(),value)!=null)throw new AssertionError("duplicate native-deck position");return result;
    }
    private BakedDerivedWorldTests(){}
}
