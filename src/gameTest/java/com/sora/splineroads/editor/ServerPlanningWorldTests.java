package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.io.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Live terrain, queue, token and undo regressions for the fix12 feedback. */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class ServerPlanningWorldTests {
    private static GraphStorage empty(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static ServerPlayer player(ServerLevel level,String name,Point3 at){
        var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),name));p.setGameMode(GameType.CREATIVE);p.moveTo(at.x(),at.y(),at.z());return p;
    }
    private static RoadGraph.Segment road(UUID owner,Point3 from,Point3 to,CrossSection profile,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(UUID.randomUUID(),from);var b=new RoadGraph.Node(UUID.randomUUID(),to);var curve=RoadCurve.line(from,to);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
    }
    private static EditHistory.Change install(ServerPlayer p,GraphStorage store,RoadGraph.Segment road){
        var level=p.serverLevel();load(level,List.of(road));
        EditHistory.Change change;
        for(;;)try{change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));break;}
        catch(BuildWorkload.NeedsChunks missing){level.getChunk(ChunkPos.getX(missing.chunk),ChunkPos.getZ(missing.chunk));}
        load(level,change.after());var geometry=EditorServer.validateChange(p,store,change);
        change=TerrainEdits.prepare(p,store,change,geometry);EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);return change;
    }
    private static double ms(long start){return (System.nanoTime()-start)/1_000_000.;}
    private static CompoundTag jobCommand(UUID id,String op){var tag=new CompoundTag();tag.putUUID("JobId",id);tag.putString("Op",op);return tag;}

    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void levelSixLane184mOverExistingRoadChecksAllPreparationStages(GameTestHelper h)throws Exception{
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(42000,0,30000);
        var at=new Point3(origin.getX(),level.getMinBuildHeight()+4,origin.getZ());
        var p=player(level,"SRLevel184",at);var store=empty();
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.DEFAULT);
        var ground=road(p.getUUID(),at,at.add(new Point3(200,0,0)),profile,RoadGraph.Structure.GROUND);install(p,store,ground);
        var upper=road(p.getUUID(),at.add(new Point3(0,10,0)),at.add(new Point3(184,10,0)),profile,RoadGraph.Structure.AUTO);load(level,List.of(upper));
        long mark=System.nanoTime();var initial=SpatialRoads.Geometry.of(upper);double mesh=ms(mark);
        mark=System.nanoTime();EditHistory.Change base;
        for(;;)try{base=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(upper)));break;}
        catch(BuildWorkload.NeedsChunks missing){level.getChunk(ChunkPos.getX(missing.chunk),ChunkPos.getZ(missing.chunk));}
        double structures=ms(mark);
        load(level,base.after());mark=System.nanoTime();var geometry=EditorServer.validateChange(p,store,base);double clearance=ms(mark);
        mark=System.nanoTime();var change=TerrainEdits.prepare(p,store,base,geometry);double terrain=ms(mark);
        var reply=new CompoundTag();mark=System.nanoTime();
        var supports=EditorServer.class.getDeclaredMethod("previewSupports",CompoundTag.class,List.class);supports.setAccessible(true);supports.invoke(null,reply,geometry);
        var preview=EditorServer.class.getDeclaredMethod("previewLaneMesh",CompoundTag.class,GraphStorage.class,EditHistory.Change.class);preview.setAccessible(true);preview.invoke(null,reply,store,change);
        var bytes=new ByteArrayOutputStream();try(var data=new DataOutputStream(bytes)){NbtIo.write(reply,data);}double payload=ms(mark);
        int piers=base.after().stream().mapToInt(s->s.edge().supports().piers().size()).sum();
        h.assertTrue(piers>0,"水平直线位于地面路上方 10 m 却没有生成可用立柱");
        h.assertTrue(store.graph.edges().size()==1&&store.graph.segment(ground.edge().id())!=null,"水平高架预览改变了已有地面道路");
        System.out.printf(Locale.ROOT,"FIX12_LEVEL184 mesh_ms=%.3f structures_ms=%.3f clearance_ms=%.3f terrain_ms=%.3f preview_nbt_ms=%.3f cells=%d piers=%d terrain_changes=%d payload_bytes=%d%n",
                mesh,structures,clearance,terrain,payload,initial.cells().size(),piers,change.deltas().size(),bytes.size());
        h.succeed();
    }

    @GameTest(template="flat_plot",timeoutTicks=1400)
    public static void previewSurvivesLongReviewAndRejectsRealChanges(GameTestHelper h)throws Exception{
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(44000,0,31000);
        var at=new Point3(origin.getX(),level.getMinBuildHeight()+4,origin.getZ());
        var p=player(level,"SRPreviewAge",at);var store=empty();
        var profile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF);
        var first=road(p.getUUID(),at,at.add(new Point3(12,0,0)),profile,RoadGraph.Structure.GROUND);load(level,List.of(first));
        var response=new CompoundTag();EditorServer.prepareRoad(p,store,first,new CompoundTag(),response);
        h.assertTrue(response.hasUUID("Token"),"小道路未进入普通即时预览路径");var token=response.getUUID("Token");
        var inspectionStore=empty();var inspected=road(p.getUUID(),at.add(new Point3(100,0,0)),at.add(new Point3(112,0,0)),profile,RoadGraph.Structure.GROUND);load(level,List.of(inspected));
        var request=new CompoundTag();request.putString("Op","interchange");request.putLong("Request",812);
        var inspectedReply=new CompoundTag();inspectionStore.jobs.inspect(p,inspectionStore,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(inspected)),request,inspectedReply);
        var scanField=ConstructionJobs.class.getDeclaredField("inspections");scanField.setAccessible(true);
        var scan=((Map<?,?>)scanField.get(inspectionStore.jobs)).get(p.getUUID());var jobField=scan.getClass().getDeclaredField("job");jobField.setAccessible(true);
        var job=(ConstructionJobs.Job)jobField.get(scan);int[] ticks={0};
        h.onEachTick(()->{
            if(job.phase==ConstructionJobs.Phase.PLAN){
                if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
                ConstructionJobs.advance(level,inspectionStore,p,job);h.assertTrue(!job.paused,"生命周期测试预检失败："+job.message);
            }
            if(++ticks[0]<1250)return;
            try{
                h.assertTrue(job.phase==ConstructionJobs.Phase.REVIEW,"生命周期测试的预检没有完成");
                // A fake player needs only the owner lookup for the real inspection tick.
                var list=level.getServer().getPlayerList();var playersField=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");playersField.setAccessible(true);
                @SuppressWarnings("unchecked") var players=(Map<UUID,ServerPlayer>)playersField.get(list);
                var previous=players.put(p.getUUID(),p);
                try{var tick=ConstructionJobs.class.getDeclaredMethod("inspectTick",ServerLevel.class,GraphStorage.class);tick.setAccessible(true);tick.invoke(inspectionStore.jobs,level,inspectionStore);}
                finally{if(previous==null)players.remove(p.getUUID());else players.put(p.getUUID(),previous);}
                var accepted=new CompoundTag();inspectionStore.jobs.acceptInspection(p,inspectionStore,inspectedReply.getUUID("Inspection"),accepted);
                h.assertTrue("BUILD".equals(accepted.getString("Phase")),"有效预检仅因查看时间超过 1200 tick 被丢弃");
                // A stale packet must not consume the current valid token.
                try{EditorServer.takeCandidate(p,UUID.randomUUID());h.fail("错误预览令牌被接受");}catch(IllegalArgumentException expected){}
                var candidate=EditorServer.takeCandidate(p,token);load(level,candidate.change().after());EditorServer.finish(p,candidate,store,new CompoundTag());
                h.assertTrue(store.graph.segment(first.edge().id())!=null,"超过 600 tick 的有效普通预览无法提交");
                var next=road(p.getUUID(),at.add(new Point3(30,0,0)),at.add(new Point3(42,0,0)),profile,RoadGraph.Structure.GROUND);load(level,List.of(next));
                var prepared=new CompoundTag();EditorServer.prepareRoad(p,store,next,new CompoundTag(),prepared);h.assertTrue(prepared.hasUUID("Token"),"地形变化测试没有生成令牌");
                var obstacle=BlockPos.containing(at.x()+36,at.y()+1,at.z());level.setBlockAndUpdate(obstacle,Blocks.GOLD_BLOCK.defaultBlockState());
                try{EditorServer.finish(p,EditorServer.takeCandidate(p,prepared.getUUID("Token")),store,new CompoundTag());h.fail("新障碍物没有让预览真正失效");}
                catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("地形"),"没有报告真实地形变化："+expected.getMessage());}
                h.assertTrue(level.getBlockState(obstacle).is(Blocks.GOLD_BLOCK)&&store.graph.segment(next.edge().id())==null,"失效提交覆盖了新地形");
                var third=road(p.getUUID(),at.add(new Point3(60,0,0)),at.add(new Point3(72,0,0)),profile,RoadGraph.Structure.GROUND);load(level,List.of(third));
                var thirdReply=new CompoundTag();EditorServer.prepareRoad(p,store,third,new CompoundTag(),thirdReply);h.assertTrue(thirdReply.hasUUID("Token"),"路网变化测试没有生成令牌");
                store.graph.insert(store.graph.revision(),road(p.getUUID(),at.add(new Point3(300,0,0)),at.add(new Point3(312,0,0)),profile,RoadGraph.Structure.GROUND));
                try{EditorServer.finish(p,EditorServer.takeCandidate(p,thirdReply.getUUID("Token")),store,new CompoundTag());h.fail("路网变化后仍提交了旧预览");}
                catch(IllegalStateException expected){h.assertTrue(expected.getMessage().contains("版本"),"没有报告真实路网版本变化");}
                System.out.println("FIX12_PREVIEW_LIFETIME ticks="+ticks[0]+" normal=true inspection=true terrain_change_rejected=true graph_change_rejected=true");h.succeed();
            }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
        });
    }

    @GameTest(template="flat_plot",timeoutTicks=1500)
    public static void underground153mAccessExceedsInstantBudgetAndUndoesAsOneEdit(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(46000,0,32000);
        int x=origin.getX(),z=origin.getZ(),y=level.getMinBuildHeight()+40;
        var at=new Point3(x,y,z);var p=player(level,"SRAccess153",at);var store=empty();
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        // A raised, solid terrain corridor gives the entry real cut work without touching bedrock.
        for(int cx=(x-100)>>4;cx<=(x+290)>>4;cx++)for(int cz=(z-24)>>4;cz<=(z+24)>>4;cz++)level.getChunk(cx,cz);
        for(int xx=-100;xx<=290;xx++)for(int zz=-24;zz<=24;zz++)level.setBlock(new BlockPos(x+xx,y-1,z+zz),Blocks.STONE.defaultBlockState(),2);
        for(int xx=0;xx<=195;xx++)for(int zz=-19;zz<=19;zz++)for(int yy=y-12;yy<y-1;yy++)
            level.setBlock(new BlockPos(x+xx,yy,z+zz),Blocks.STONE.defaultBlockState(),2);
        var hostSource=road(p.getUUID(),at.add(new Point3(-96,0,0)),at.add(new Point3(288,0,0)),profile,RoadGraph.Structure.GROUND);
        install(p,store,hostSource);var host=store.graph.segment(hostSource.edge().id());
        double run=Math.sqrt(153.5*153.5-10*10);
        var tunnelSource=road(p.getUUID(),at.add(new Point3(run,-10,0)),at.add(new Point3(run+32,-10,0)),profile,RoadGraph.Structure.TUNNEL);
        install(p,store,tunnelSource);var tunnel=store.graph.segment(tunnelSource.edge().id());
        var before=List.of(host,tunnel);var originalTerrain=new HashMap<>(store.terrain);long revision=store.graph.revision();
        var landing=DrawnAccess.landing(host,96,profile,false);var curve=RoadCurve.line(landing,tunnel.start().position());
        var request=new CompoundTag();request.putString("Op","drawnAccess");request.putUUID("DraftId",UUID.randomUUID());
        request.putUUID("Host",host.edge().id());request.putLong("HostVersion",store.graph.versionOf(host.edge().id()));request.putDouble("Station",96);
        request.putUUID("Target",tunnel.edge().id());request.putLong("TargetVersion",store.graph.versionOf(tunnel.edge().id()));request.putUUID("Endpoint",tunnel.start().id());request.putUUID("To",tunnel.start().id());
        request.put("Start",GraphStorage.point(curve.start()));request.put("Out",GraphStorage.point(curve.out()));request.put("In",GraphStorage.point(curve.in()));request.put("End",GraphStorage.point(curve.end()));
        request.putString("Structure","AUTO");request.putDouble("Clearance",5);GraphStorage.writeProfile(request,profile);
        var authored=EditorServer.changes(p,store,request);var reply=new CompoundTag();var job=store.jobs.enqueueEdit(p,store,authored,request,reply);
        int[] stage={0},partial={0};var originals=new HashMap<BlockPos,TerrainEdits.State>();
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            if(stage[0]==0&&job.terrainPlan!=null&&job.terrainPlan.planned()>0&&job.terrainPlan.planned()<job.terrainPlan.total())partial[0]++;
            ConstructionJobs.advance(level,store,p,job);TerrainJournal.finishQueued(level);
            h.assertTrue(!job.paused,"地道入口分批规划/施工失败："+job.message);
            if(stage[0]==0){
                h.assertTrue(store.graph.revision()==revision&&before.stream().allMatch(s->s.equals(store.graph.segment(s.edge().id()))),"未完成地道预览就发布了部分地面道路修改");
                if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                h.assertTrue(partial[0]>0&&job.steps.size()==1,"地道入口没有分单元规划，或被拆成多个逻辑编辑事务");
                var change=job.steps.get(0);var deltas=change.deltas();
                h.assertTrue(deltas.size()>16384,"测试未产生超过即时预算的真实挖填："+deltas.size());
                h.assertTrue(change.next().entries().values().stream().allMatch(ds->ds.size()<=16384),"通过放大单工作单元预算绕过了限制");
                for(var d:deltas)originals.put(d.pos(),TerrainEdits.State.at(level,d.pos()));
                System.out.printf(Locale.ROOT,"FIX12_ACCESS153 length=%.3f rise=10 units=%d terrain_changes=%d partial_ticks=%d plan_ms=%.3f%n",RoadRibbon.of(curve).length(),change.after().size(),deltas.size(),partial[0],job.nanos[ConstructionJobs.Phase.PLAN.ordinal()]/1_000_000.);
                store.jobs.command(p,store,jobCommand(job.id,"build"),new CompoundTag());stage[0]=1;
            }else if(stage[0]==1&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(job.applied==1&&store.history.pending(p.getUUID(),true).id().equals(job.id),"地道入口没有作为一次完整操作进入撤销");
                h.assertTrue(originals.entrySet().stream().anyMatch(e->!TerrainEdits.State.at(level,e.getKey()).equals(e.getValue())),"地道施工没有实际修改方块");
                store.jobs.replay(p,store,job.id,true,new CompoundTag());stage[0]=2;
            }else if(stage[0]==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(store.graph.edges().size()==2&&before.stream().allMatch(s->s.equals(store.graph.segment(s.edge().id()))),"一次撤销没有恢复完整地面路和既有地道");
                h.assertTrue(store.terrain.equals(originalTerrain),"一次撤销没有恢复原挖填所有权");
                for(var e:originals.entrySet())h.assertTrue(TerrainEdits.State.at(level,e.getKey()).equals(e.getValue()),"撤销漏恢复真实方块 "+e.getKey());
                System.out.println("FIX12_ACCESS153 review=true build=true done=true single_undo=true restored_blocks="+originals.size());h.succeed();
            }
        });
    }

    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void queuedRemovalRechecksNewSharedTerrainOwner(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(48000,0,33000);
        var at=new Point3(origin.getX()+.25,level.getMinBuildHeight()+5,origin.getZ()+.25);
        var p=player(level,"SRSharedTerrain",at);var store=empty();
        var profile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF);
        var source=road(p.getUUID(),at,at.add(new Point3(12,0,0)),profile,RoadGraph.Structure.GROUND);
        install(p,store,source);var first=store.graph.segment(source.edge().id());
        h.assertTrue(!store.terrain.getOrDefault(first.edge().id(),List.of()).isEmpty(),"共享所有权测试没有填土");
        var request=new CompoundTag();request.putString("Op","delete");request.putUUID("DraftId",UUID.randomUUID());
        var row=new CompoundTag();row.putUUID("Id",first.edge().id());row.putLong("Version",store.graph.versionOf(first.edge().id()));
        var selected=new ListTag();selected.add(row);request.put("Selected",selected);
        var change=EditorServer.changes(p,store,request);var job=store.jobs.enqueueEdit(p,store,change,request,new CompoundTag());
        int[] stage={0};var shared=new ArrayList<TerrainEdits.Delta>();UUID[] added={null};long[] terrainOnlyRevision={0};
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            ConstructionJobs.advance(level,store,p,job);TerrainJournal.finishQueued(level);
            if(stage[0]==0){
                h.assertTrue(!job.paused,"准备删除失败："+job.message);
                if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                h.assertTrue(job.steps.size()==1&&job.steps.get(0).after().isEmpty(),"测试没有经过空 geometry 的删除缓存路径");
                var end=new RoadGraph.Node(UUID.randomUUID(),at.add(new Point3(24,0,0)));var curve=RoadCurve.line(first.end().position(),end.position());
                var second=new RoadGraph.Segment(first.end(),end,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),first.end().id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
                install(p,store,second);added[0]=second.edge().id();
                var old=new HashSet<>(store.terrain.get(first.edge().id()));
                for(var delta:store.terrain.getOrDefault(added[0],List.of()))if(old.contains(delta))shared.add(delta);
                h.assertTrue(!shared.isEmpty(),"接缝道路没有共享任何真实填土方块");
                store.jobs.command(p,store,jobCommand(job.id,"build"),new CompoundTag());stage[0]=1;
            }else if(stage[0]==1){
                if(!job.paused&&job.phase==ConstructionJobs.Phase.BUILD)return;
                h.assertTrue(job.paused&&job.message.contains("所有权"),"增加共享所有权后仍复用了旧删除快照："+job.message);
                h.assertTrue(store.graph.segment(first.edge().id())!=null&&store.graph.segment(added[0])!=null,"拒绝之前已发布部分删除");
                for(var delta:shared)h.assertTrue(TerrainEdits.State.at(level,delta.pos()).equals(delta.after()),"删除还原了另一条道路仍拥有的方块："+delta.pos());
                System.out.println("FIX12_SHARED_TERRAIN new_owner_rejected=true preserved_blocks="+shared.size());
                store.jobs.command(p,store,jobCommand(job.id,"reviewAgain"),new CompoundTag());stage[0]=2;
            }else if(stage[0]==2){
                h.assertTrue(!job.paused,"重新规划共享所有权删除失败："+job.message);
                if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                h.assertTrue(!job.steps.get(0).shared().entries().isEmpty(),"重新预览未包含已有共同所有者");
                terrainOnlyRevision[0]=store.graph.revision();
                level.setBlockAndUpdate(shared.get(0).pos(),Blocks.GOLD_BLOCK.defaultBlockState());
                store.jobs.command(p,store,jobCommand(job.id,"build"),new CompoundTag());stage[0]=3;
            }else{
                if(!job.paused&&job.phase==ConstructionJobs.Phase.BUILD)return;
                h.assertTrue(store.graph.revision()==terrainOnlyRevision[0],"仅改变共享方块的测试修改了路网版本");
                h.assertTrue(job.paused&&job.message.contains("外部修改"),"after 为空的快照遗漏 before 共同方块的实际修改："+job.message);
                h.assertTrue(store.graph.segment(first.edge().id())!=null&&store.graph.segment(added[0])!=null,"共享地形失效后仍删除了道路");
                h.assertTrue(level.getBlockState(shared.get(0).pos()).is(Blocks.GOLD_BLOCK),"失效删除覆盖了玩家实际修改的共同方块");
                System.out.println("FIX12_SHARED_TERRAIN external_change_rejected=true preserved_external_block=true unchanged_graph_revision=true");h.succeed();
            }
        });
    }
    private ServerPlanningWorldTests(){}
}
