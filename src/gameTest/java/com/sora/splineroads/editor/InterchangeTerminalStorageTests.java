package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraftforge.gametest.*;

/** Exercises the complete saved-world boundary, including unapplied jobs and both history stacks. */
@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeTerminalStorageTests {
    private static GraphStorage empty(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static InterchangeLayout.Plan template(UUID owner){
        return InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,owner,new Point3(0,64,0),.17,false);
    }
    private static void legacy(Tag value){
        if(value instanceof CompoundTag tag){
            if(tag.contains("InterchangePiece",Tag.TAG_COMPOUND))tag.getCompound("InterchangePiece").remove("TerminalFlags");
            for(var key:tag.getAllKeys())legacy(tag.get(key));
        }else if(value instanceof ListTag list)for(var item:list)legacy(item);
    }
    private static Map<UUID,Integer> expected(Collection<RoadGraph.Segment> roads){
        var out=new HashMap<UUID,Integer>();for(var road:roads)out.put(road.edge().id(),road.edge().interchange().terminalFlags());return out;
    }
    private static void flags(GameTestHelper h,Collection<RoadGraph.Segment> roads,Map<UUID,Integer> expected){
        h.assertTrue(roads.size()==expected.size(),"端点迁移丢失立交分段");
        for(var road:roads)h.assertTrue(Objects.equals(expected.get(road.edge().id()),road.edge().interchange().terminalFlags()),
                "端点迁移错把施工或分块接缝当成出入口："+road.edge().interchange().name()+" / "+road.edge().paintPhase());
    }
    private static List<RoadGraph.Segment> graphRoads(GraphStorage store){return store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();}
    private static List<RoadGraph.Segment> records(CompoundTag tag,String key){return tag.getList(key,Tag.TAG_COMPOUND).stream().map(v->GraphStorage.readSegment((CompoundTag)v)).toList();}


    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void fullLegacyTemplateMigratesBeforeStreamingAndRedo(GameTestHelper h){
        var owner=UUID.randomUUID();var plan=template(owner);var expected=expected(plan.roads());
        var world=new CompoundTag();world.putInt("Schema",1);world.putLong("Revision",137);var edges=new ListTag();
        for(var road:plan.roads()){
            var tag=GraphStorage.writeSegment(road);tag.putLong("EdgeVersion",91);edges.add(tag);
        }
        world.put("Edges",edges);legacy(world);var restored=GraphStorage.read(world);
        flags(h,graphRoads(restored),expected);
        h.assertTrue(restored.isDirty()&&restored.graph.revision()==137,"端点迁移必须标记元数据待保存而不改变道路版本");
        for(var road:plan.roads()){
            var loaded=restored.graph.segment(road.edge().id());
            h.assertTrue(restored.graph.versionOf(road.edge().id())==91,"迁移改变了原有边版本");
            h.assertTrue(GraphStorage.writeSegment(loaded).equals(GraphStorage.writeSegment(road)),"迁移改动了端点元数据以外的道路值");
        }
        var internal=plan.roads().stream().filter(s->s.edge().interchange().terminalFlags()==0).findFirst().orElseThrow();
        for(int value=-1;value<=3;value++){
            var edge=internal.edge().withInterchange(internal.edge().interchange().withTerminalFlags(value));
            var isolated=GraphStorage.readSegment(GraphStorage.writeSegment(new RoadGraph.Segment(internal.start(),internal.end(),edge)));
            h.assertTrue(isolated.edge().interchange().terminalFlags()==value,"单个网络分段编解码擅自猜测端点");
        }
        var chunk=GraphStorage.writeSegment(internal);legacy(chunk);var unknown=GraphStorage.readSegment(chunk);
        h.assertTrue(unknown.edge().interchange().terminalFlags()==-1,"旧单个区块必须保留未知端点，不能把内部 80 m 分段标成出口");
        h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(unknown)).edge().interchange().terminalFlags()==-1,"未知端点在往返后被猜测为真端点");
        for(int invalid:new int[]{-2,4}){
            var broken=GraphStorage.writeSegment(internal);broken.getCompound("InterchangePiece").putInt("TerminalFlags",invalid);
            try{GraphStorage.readSegment(broken);throw new AssertionError("无效端点标志被接收");}catch(IllegalArgumentException expectedError){}
        }
        flags(h,graphRoads(GraphStorage.read(restored.save(new CompoundTag()))),expected);

        // The whole template has been removed from the live graph, but it can still be redone.
        var deleted=empty();var change=new EditHistory.Change(UUID.randomUUID(),List.of(),plan.roads());
        deleted.history.record(owner,change);deleted.history.applied(owner,true);
        var historyOnly=deleted.save(new CompoundTag());legacy(historyOnly);var reloaded=GraphStorage.read(historyOnly);
        h.assertTrue(reloaded.graph.edges().isEmpty(),"历史迁移不应自行重建已删除的道路");
        var redo=reloaded.history.pending(owner,false);flags(h,redo.after(),expected);
        reloaded.graph.replace(reloaded.graph.revision(),redo.before(),redo.after(),owner);reloaded.history.applied(owner,false);
        flags(h,graphRoads(GraphStorage.read(reloaded.save(new CompoundTag()))),expected);
        h.succeed();
    }

    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void queuedLegacyTemplateDoesNotExposeItsBuildFrontier(GameTestHelper h){
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(h.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRTerminalQueue"));
        var plan=template(player.getUUID());var expected=expected(plan.roads());var store=empty();
        var input=new CompoundTag();input.putString("Op","interchange");input.putString("Style","CLOVERLEAF");input.putBoolean("ManualQueue",true);
        var job=store.jobs.enqueueEdit(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(),plan.roads()),input,new CompoundTag());
        var first=job.sections.get(0);
        h.assertTrue(first.edge().interchange().terminalFlags()==1,"测试必须从真实主路起点开始而非已经完整的小路段");
        store.graph.insert(store.graph.revision(),first);store.spatial.install(first);
        job.steps.add(new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(first)));job.applied=1;job.paused=true;
        job.phase=ConstructionJobs.Phase.BUILD;
        var saved=store.save(new CompoundTag());legacy(saved);
        for(var phase:List.of(ConstructionJobs.Phase.BUILD,ConstructionJobs.Phase.ROLLBACK)){
            var snapshot=saved.copy();snapshot.getList("Jobs",Tag.TAG_COMPOUND).getCompound(0).putString("Phase",phase.name());
            var restored=GraphStorage.read(snapshot);
            h.assertTrue(restored.graph.segment(first.edge().id()).edge().interchange().terminalFlags()==1,
                    "未完工模板的第一段尾部被误认为真正的终点："+phase);
            var queue=restored.jobs.save().getCompound(0);
            flags(h,records(queue,"Sections"),expected);
            h.assertTrue(queue.getInt("Applied")==1&&queue.getBoolean("Paused")&&queue.getString("Phase").equals(phase.name()),"端点迁移改动施工游标或暂停状态");
            var steps=queue.getList("Steps",Tag.TAG_COMPOUND);
            h.assertTrue(records(steps.getCompound(0),"After").get(0).edge().interchange().terminalFlags()==1,"施工已应用步骤漏迁移，回滚重做会恢复假出口");
            var twice=GraphStorage.read(restored.save(new CompoundTag()));
            flags(h,records(twice.jobs.save().getCompound(0),"Sections"),expected);
            h.assertTrue(twice.graph.segment(first.edge().id()).edge().interchange().terminalFlags()==1,"施工断点重载后再次变成出口");
        }
        h.succeed();
    }

    @GameTest(template="flat_plot",timeoutTicks=100)
    public static void legacyUndoKeepsWholeAndSplitVersionsSeparate(GameTestHelper h){
        var owner=UUID.randomUUID();var seed=template(owner).roads().get(0);
        var whole=new RoadGraph.Segment(seed.start(),seed.end(),seed.edge().withInterchange(seed.edge().interchange().withTerminalFlags(3)));
        var split=RoadJunctions.splitAtMeters(whole,whole.ribbon().length()/2);
        var store=empty();for(var road:split){store.graph.insert(store.graph.revision(),road);store.spatial.install(road);}
        store.history.record(owner,new EditHistory.Change(UUID.randomUUID(),List.of(whole),split));
        var saved=store.save(new CompoundTag());legacy(saved);var restored=GraphStorage.read(saved);
        var undo=restored.history.pending(owner,true);
        h.assertTrue(undo.after().size()==1&&undo.after().get(0).edge().interchange().terminalFlags()==3,"旧整段 a→z 丢失任一真端点");
        h.assertTrue(undo.before().size()==2&&undo.before().get(0).edge().interchange().terminalFlags()==1
                &&undo.before().get(1).edge().interchange().terminalFlags()==2,"同一历史中的新 a→b→z 被错误合并或把 b 当成出口");
        restored.graph.replace(restored.graph.revision(),undo.before(),undo.after(),owner);restored.history.applied(owner,true);
        var redo=restored.history.pending(owner,false);
        h.assertTrue(redo.before().get(0).edge().interchange().terminalFlags()==3
                &&redo.after().get(0).edge().interchange().terminalFlags()==1&&redo.after().get(1).edge().interchange().terminalFlags()==2,
                "撤销后重做复原了旧的未知端点");
        restored.graph.replace(restored.graph.revision(),redo.before(),redo.after(),owner);restored.history.applied(owner,false);
        flags(h,graphRoads(GraphStorage.read(restored.save(new CompoundTag()))),expected(split));
        h.succeed();
    }
}
