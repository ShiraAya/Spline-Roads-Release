package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Exercise construction, recovery and history against live block and road data. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class UltraConstructionTests {
    private static CompoundTag command(UUID id,String op){
        var t=new CompoundTag();t.putUUID("JobId",id);t.putString("Op",op);return t;
    }

    @GameTest(template="flat_plot",batch="ultra_restart",timeoutTicks=400)
    public static void restartAndRevalidate(GameTestHelper h){
        var level=h.getLevel();
        var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"UltraRestore"));
        p.setGameMode(GameType.CREATIVE);
        var store=GraphStorage.in(level);
        var origin=h.absolutePos(new BlockPos(3,15,3)).atY(level.getMaxBuildHeight()-60);
        var roads=new ArrayList<RoadGraph.Segment>();
        var group=UUID.randomUUID();
        for(int i=0;i<2;i++){
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(origin.getX(),origin.getY(),origin.getZ()+20*i));
            var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(12,0,0)));
            var path=RoadCurve.line(a.position(),b.position());var profile=CrossSection.TWO_LANE;
            var piece=new InterchangeLayout.Piece(group,InterchangeLayout.Style.STACK,i,"主路 "+(i+1),
                List.of(new InterchangeLayout.Knot(a.position(),profile.width()),new InterchangeLayout.Knot(b.position(),profile.width())));
            roads.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),
                path.out(),path.in(),profile,5,RoadGraph.Structure.AUTO).withInterchange(piece)));
        }
        verifyReceipts(h,roads.get(0),roads.get(1),origin);
        for(long key:ConstructionJobs.chunks(level.getWorldBorder(),List.of(),roads))
            level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var changed=origin.offset(5,1,20);level.setBlockAndUpdate(changed,Blocks.STONE.defaultBlockState());
        var request=new CompoundTag();request.putString("Op","interchange");
        var job=new ConstructionJobs.Job(UUID.randomUUID(),p.getUUID(),roads,store.graph.revision());
        job.editRequest=request;job.removalCount=0;job.buildWhenReady(false);
        for(int i=0;job.phase==ConstructionJobs.Phase.PLAN&&!job.paused&&i<400;i++)
            ConstructionJobs.advance(level,store,p,job);
        h.assertTrue(!job.paused&&job.phase==ConstructionJobs.Phase.REVIEW,"预检失败 "+job.message);
        h.assertTrue(job.deltas().stream().anyMatch(d->d.pos().equals(changed)),"测试未覆盖真实地形变化");
        job.phase=ConstructionJobs.Phase.BUILD;job.buildWhenReady(true);
        ConstructionJobs.advance(level,store,p,job);
        h.assertTrue(job.interchange!=null&&job.applied==0,"写入前未等待完整施工区域");
        job.release(level);
        // Round trip through the real saved job codec, outside the live player queue.
        var local=new ConstructionJobs();
        register(local,job);
        var restored=new ConstructionJobs();restored.read(local.save());
        var resume=restored.command(p,store,command(job.id,"resume"),new CompoundTag());
        h.assertTrue(resume.terrainSnapshots.isEmpty()&&resume.steps.equals(job.steps),"读档丢失预检回执");
        level.setBlockAndUpdate(changed,Blocks.GOLD_BLOCK.defaultBlockState());
        boolean[] retried={false};
        h.onEachTick(()->{
            ConstructionJobs.advance(level,store,p,resume);
            if(!retried[0]){
                if(!resume.paused)return;
                h.assertTrue(resume.applied==0&&roads.stream().noneMatch(r->store.graph.segment(r.edge().id())!=null)
                    &&level.getBlockState(changed).is(Blocks.GOLD_BLOCK),"地形变化后出现部分提交");
                h.assertTrue(resume.message.contains("预览后"),"未报告地形变化 "+resume.message);
                level.setBlockAndUpdate(changed,Blocks.STONE.defaultBlockState());
                restored.command(p,store,command(job.id,"resume"),new CompoundTag());retried[0]=true;return;
            }
            h.assertTrue(!resume.paused,"重新施工失败 "+resume.message);
            if(resume.phase!=ConstructionJobs.Phase.DONE)return;
            TerrainJournal.finishQueued(level);
            h.assertTrue(resume.applied==2&&roads.stream().allMatch(r->store.graph.segment(r.edge().id())!=null)
                    &&level.getBlockState(changed).isAir(),"读档后未完整提交");
            h.succeed();
        });
    }

    private static void verifyReceipts(GameTestHelper h,RoadGraph.Segment host,RoadGraph.Segment road,BlockPos pos){
        var oldId=host.edge().id();
        var a=new TerrainEdits.Delta(pos,TerrainEdits.AIR,TerrainEdits.FILL);
        var b=new TerrainEdits.Delta(pos.above(),TerrainEdits.AIR,TerrainEdits.FILL);
        var empty=TerrainEdits.Ownership.EMPTY;
        var initial=new TerrainEdits.Ownership(Map.of(oldId,List.of(a)));
        var middle=new TerrainEdits.Ownership(Map.of(oldId,List.of(a,b)));
        var first=new EditHistory.Change(UUID.randomUUID(),List.of(host),List.of(host,road),initial,middle,empty);
        var second=new EditHistory.Change(UUID.randomUUID(),List.of(host),List.of(host),middle,empty,empty);
        var batch=InterchangeConstruction.merge(UUID.randomUUID(),List.of(first,second));
        h.assertTrue(batch.before().equals(List.of(host))&&batch.after().size()==2&&batch.after().containsAll(List.of(host,road))
                &&batch.previous().equals(initial)&&batch.next().equals(empty)&&batch.deltas().equals(List.of(a.reversed())),
                "多段施工重复修改同一宿主时保留了中间值");
        h.assertTrue(InterchangeConstruction.sameOwners(middle,new TerrainEdits.Ownership(Map.of(oldId,List.of(b,a))))
                &&!InterchangeConstruction.sameOwners(middle,new TerrainEdits.Ownership(Map.of(road.edge().id(),List.of(b,a)))),
                "共享地形所有者核验错误");
    }

    @GameTest(template="flat_plot",batch="ultra_replacement_undo",timeoutTicks=600)
    public static void undoRestoresApproachAndKeepsRemoteEdit(GameTestHelper h){
        var level=h.getLevel();
        TerrainJournal.finishQueued(level);
        var p=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"UltraMixedUndo"));
        p.setGameMode(GameType.CREATIVE);
        var store=GraphStorage.in(level);
        var origin=h.absolutePos(new BlockPos(3,0,3)).atY(level.getMaxBuildHeight()-100);
        var old=straight(p,origin,null);
        var remote=straight(p,origin.offset(0,0,32),UUID.randomUUID());
        var replacement=new EditHistory.Change(UUID.randomUUID(),List.of(old),List.of(remote));
        for(long key:ConstructionJobs.chunks(level.getWorldBorder(),replacement.before(),replacement.after()))
            level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var originalCut=origin.offset(5,1,1);
        var remoteCut=originalCut.offset(0,0,32);
        var pavement=origin.offset(5,-1,1);
        for(var pos:List.of(originalCut,remoteCut,pavement))
            h.assertTrue(level.getBlockState(pos).isAir(),"撤销测试需要空白场地 "+pos);
        for(var pos:List.of(originalCut,remoteCut))level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
        var add=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(old));
        var geometry=EditorServer.validateChange(p,store,add);
        var receipt=TerrainEdits.prepare(p,store,add,geometry);
        EditorServer.applyChange(p,store,store.graph.revision(),receipt,geometry);
        TerrainJournal.checkpoint(level);
        var deck=TerrainEdits.State.raw(level,pavement);
        h.assertTrue(RoadCollisionBlocks.isDeck(deck.block())&&receipt.next().positions().containsKey(originalCut)
                &&level.getBlockState(originalCut).isAir(),"原引道未实际铺设或挖填");

        // Advance the real queue explicitly so a FakePlayer cannot be paused as disconnected.
        var queue=new ConstructionJobs();
        var request=new CompoundTag();request.putString("Op","interchange");
        var job=queue.enqueueEdit(p,store,replacement,request,new CompoundTag());
        h.onEachTick(()->{
            ConstructionJobs.advance(level,store,p,job);
            h.assertTrue(!job.paused,"引道替换或撤销意外暂停 "+job.message);
            if(job.phase==ConstructionJobs.Phase.REVIEW){
                queue.command(p,store,command(job.id,"build"),new CompoundTag());
                h.assertTrue(InterchangeConstruction.applies(job)&&job.removalCount==1,"未进入整座立交替换路径");
            }else if(job.phase==ConstructionJobs.Phase.DONE){
                TerrainJournal.finishQueued(level);
                h.assertTrue(job.historyRecorded&&store.graph.segment(old.edge().id())==null
                        &&store.graph.segment(remote.edge().id())!=null&&level.getBlockState(originalCut).is(Blocks.STONE)
                        &&level.getBlockState(pavement).isAir(),"立交施工未完整替换引道");
                h.assertTrue(TerrainEdits.subset(store.terrain,List.of(remote)).positions().containsKey(remoteCut)
                        &&level.getBlockState(remoteCut).isAir(),"远处方块未进入新增道路的挖填回执");
                level.setBlockAndUpdate(remoteCut,Blocks.GOLD_BLOCK.defaultBlockState());
                queue.replay(p,store,job.id,true,new CompoundTag());
                h.assertTrue(InterchangeConstruction.applies(job),"撤销未从整座立交路径开始");
            }else if(job.phase==ConstructionJobs.Phase.ROLLBACK||job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(level.getBlockState(remoteCut).is(Blocks.GOLD_BLOCK),"撤销覆盖了远处的外部修改");
                if(job.phase!=ConstructionJobs.Phase.CANCELLED)return;
                TerrainJournal.finishQueued(level);
                h.assertTrue(job.applied==0&&job.retainedBlocks.equals(Set.of(remoteCut))
                        &&store.graph.segment(remote.edge().id())==null&&!store.terrain.containsKey(remote.edge().id()),
                        "撤销未完整释放新增道路及其地形所有权");
                h.assertTrue(old.equals(store.graph.segment(old.edge().id()))&&deck.equals(TerrainEdits.State.raw(level,pavement))
                        &&TerrainEdits.subset(store.terrain,List.of(old)).equals(receipt.next())&&level.getBlockState(originalCut).isAir(),
                        "原引道、碰撞或地形所有权未复原");
                store.history.forget(p.getUUID(),job.id);
                EditorServer.applyChange(p,store,store.graph.revision(),receipt.reverse(),List.of());
                TerrainJournal.checkpoint(level);
                for(var pos:List.of(originalCut,remoteCut))level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
                h.succeed();
            }
        });
    }

    private static RoadGraph.Segment straight(ServerPlayer p,BlockPos origin,UUID group){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(origin.getX(),origin.getY(),origin.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(12,0,0)));
        var line=RoadCurve.line(a.position(),b.position());
        var profile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.AUTO);
        if(group!=null)edge=edge.withInterchange(new InterchangeLayout.Piece(group,InterchangeLayout.Style.STACK,0,"主路 1",
                List.of(new InterchangeLayout.Knot(a.position(),profile.width()),new InterchangeLayout.Knot(b.position(),profile.width()))));
        return new RoadGraph.Segment(a,b,edge);
    }

    @SuppressWarnings("unchecked")
    private static void register(ConstructionJobs jobs,ConstructionJobs.Job job){
        try{
            var f=ConstructionJobs.class.getDeclaredField("jobs");f.setAccessible(true);
            ((Map<UUID,ConstructionJobs.Job>)f.get(jobs)).put(job.id,job);
        }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    private UltraConstructionTests(){}
}
