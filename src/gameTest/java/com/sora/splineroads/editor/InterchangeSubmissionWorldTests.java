package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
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

/** Exercises the real inspection -> confirmation -> terrain transaction path. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeSubmissionWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void confirmedTerrainInspectionBuildsWithoutAnotherReview(GameTestHelper h){
        checkedBuild(h,false);
    }

    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void terrainChangedAfterConfirmationStillPausesBeforeAnyWrite(GameTestHelper h){
        checkedBuild(h,true);
    }

    private static void checkedBuild(GameTestHelper h,boolean changeAfterConfirm){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(3,12,6));
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRConfirmBuild"));
        player.setGameMode(GameType.CREATIVE);
        var data=new CompoundTag();data.putInt("Schema",1);var store=GraphStorage.read(data);
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(base.getX(),base.getY(),base.getZ()));
        var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(10,0,0)));
        var curve=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),
                curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.AUTO));
        var terrain=base.offset(4,1,0);level.setBlockAndUpdate(terrain,Blocks.STONE.defaultBlockState());
        var request=new CompoundTag();request.putString("Op","interchange");request.putLong("Request",71);
        var preview=new CompoundTag();
        store.jobs.inspect(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)),request,preview);
        var id=preview.getUUID("Inspection");var job=inspectedJob(store.jobs,player);
        refused(h,()->store.jobs.acceptInspection(player,store,id,new CompoundTag()),"未完成预检就允许施工");
        boolean[] accepted={false};
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            if(!accepted[0]){
                ConstructionJobs.advance(level,store,player,job);
                h.assertTrue(!job.paused,"正常预检失败："+job.message);
                if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                h.assertTrue(job.deltas().stream().anyMatch(d->d.pos().equals(terrain)&&TerrainEdits.needsReview(d)),
                        "测试未覆盖需要替换已有方块的施工");
                h.assertTrue(level.getBlockState(terrain).is(Blocks.STONE)&&store.graph.edges().isEmpty(),"预检提前改动现场");
                refused(h,()->store.jobs.acceptInspection(player,store,UUID.randomUUID(),new CompoundTag()),"错误预检编号被接受");
                var reply=new CompoundTag();store.jobs.acceptInspection(player,store,id,reply);accepted[0]=true;
                h.assertTrue(reply.getBoolean("StartRequested")&&reply.getBoolean("Queued")&&"BUILD".equals(reply.getString("Phase")),
                        "玩家确认后因地形替换再次停在待确认状态");
                h.assertTrue(job.phase==ConstructionJobs.Phase.BUILD&&store.jobs.save().size()==1,
                        "一次确认没有进入施工队列，或重复生成任务");
                var saved=GraphStorage.read(store.save(new CompoundTag())).jobs.save();
                h.assertTrue(saved.size()==1&&"BUILD".equals(saved.getCompound(0).getString("Phase")),"保存后丢失已经确认的施工状态");
                refused(h,()->store.jobs.acceptInspection(player,store,id,new CompoundTag()),"同一次确认被重复提交");
                if(changeAfterConfirm)level.setBlockAndUpdate(terrain,Blocks.GOLD_BLOCK.defaultBlockState());
                return;
            }
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            h.assertTrue(job.phase!=ConstructionJobs.Phase.REVIEW,"已经确认的施工又要求后台确认");
            if(changeAfterConfirm){
                if(!job.paused)return;
                h.assertTrue(store.graph.edges().isEmpty()&&level.getBlockState(terrain).is(Blocks.GOLD_BLOCK),
                        "确认后的方块变化被覆盖，或失败操作留下道路");
                h.assertTrue(job.message.contains("预览后"),"施工暂停没有说明现场变化："+job.message);
                h.succeed();
            }else{
                h.assertTrue(!job.paused,"已确认任务施工失败："+job.message);
                if(job.phase!=ConstructionJobs.Phase.DONE)return;
                h.assertTrue(store.graph.edges().size()==1&&job.applied==1&&level.getBlockState(terrain).isAir(),
                        "无需第二次确认的施工未实际完成地形替换");
                h.succeed();
            }
        });
    }

    private static void refused(GameTestHelper h,Runnable operation,String failure){
        try{operation.run();h.fail(failure);}catch(IllegalArgumentException expected){}
    }

    // Only the test driver inspects the pending job so a FakePlayer can advance
    // it without joining a network session. All planning and writes use live code.
    static ConstructionJobs.Job inspectedJob(ConstructionJobs jobs,ServerPlayer player){
        try{
            var scans=ConstructionJobs.class.getDeclaredField("inspections");scans.setAccessible(true);
            var scan=((Map<?,?>)scans.get(jobs)).get(player.getUUID());
            var field=scan.getClass().getDeclaredField("job");field.setAccessible(true);
            return (ConstructionJobs.Job)field.get(scan);
        }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
}
