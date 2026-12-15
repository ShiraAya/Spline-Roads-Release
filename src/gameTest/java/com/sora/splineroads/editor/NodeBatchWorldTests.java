package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class NodeBatchWorldTests {
    private record Scene(GraphStorage store,ServerPlayer player,List<RoadGraph.Segment> roads){}
    private static Scene scene(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"NodeBatchTest"));player.setGameMode(GameType.CREATIVE);
        var tag=new CompoundTag();tag.putInt("Schema",1);var store=GraphStorage.read(tag);
        var at=h.absolutePos(new BlockPos(2,0,4));var nodes=new ArrayList<RoadGraph.Node>();
        for(int i=0;i<4;i++)nodes.add(new RoadGraph.Node(UUID.randomUUID(),new Point3(at.getX()+i*18,h.getLevel().getMaxBuildHeight()-24,at.getZ())));
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int i=1;i<nodes.size();i++){
            var a=nodes.get(i-1);var b=nodes.get(i);var c=RoadCurve.line(a.position(),b.position());
            var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);roads.add(road);
            for(long key:store.spatial.get(road.edge().id()).chunks())h.getLevel().getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        }
        return new Scene(store,player,List.copyOf(roads));
    }
    private static NodeEditDraft.Source source(Scene scene,int i){var road=scene.roads().get(i);return new NodeEditDraft.Source(road,scene.store().graph.versionOf(road.edge().id()));}
    private static CompoundTag input(NodeEditDraft draft){var t=new CompoundTag();t.putString("Op","nodeBatch");t.put("NodeEdits",NodeEditDraft.write(draft.edits()));return t;}
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void accumulatedNodesAreOneAuthoritativeChange(GameTestHelper h){
        var scene=scene(h);var draft=new NodeEditDraft();var b=scene.roads().get(0).end();var c=scene.roads().get(1).end();
        var movedB=b.position().add(new Point3(0,1,2));var movedC=c.position().add(new Point3(0,2,-1));
        draft.beginNode(b.id(),List.of(source(scene,0),source(scene,1)));draft.drag(movedB);draft.finish();
        var first=EditorServer.changes(scene.player(),scene.store(),input(draft));
        h.assertTrue(first.after().size()==2,"首个节点未包含全部相邻道路");
        draft.beginNode(c.id(),List.of(source(scene,1),source(scene,2)));draft.drag(movedC);draft.finish();
        var complete=EditorServer.changes(scene.player(),scene.store(),input(draft));
        h.assertTrue(complete.before().size()==3&&complete.after().size()==3,"第二次拖动没有生成完整批次");
        var mid=complete.after().stream().filter(s->s.edge().id().equals(scene.roads().get(1).edge().id())).findFirst().orElseThrow();
        h.assertTrue(mid.start().position().equals(movedB)&&mid.end().position().equals(movedC),"服务端第二次预览丢失第一节点");
        h.assertTrue(scene.roads().stream().allMatch(s->scene.store().graph.segment(s.edge().id()).equals(s)),"预览写入了实际世界图");
        var graph=scene.store().graph;graph.replace(graph.revision(),complete.before(),complete.after(),scene.player().getUUID());scene.store().history.record(scene.player().getUUID(),complete);
        var undo=scene.store().history.pending(scene.player().getUUID(),true);graph.replace(graph.revision(),undo.before(),undo.after(),scene.player().getUUID());scene.store().history.applied(scene.player().getUUID(),true);
        h.assertTrue(scene.roads().stream().allMatch(s->graph.segment(s.edge().id()).equals(s)),"一次撤销没有恢复整批节点");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void staleAndPartialNodeBatchesCannotSplitSharedNodes(GameTestHelper h){
        var scene=scene(h);var draft=new NodeEditDraft();var node=scene.roads().get(0).end();
        draft.beginNode(node.id(),List.of(source(scene,0),source(scene,1)));draft.drag(node.position().add(new Point3(0,1,0)));draft.finish();
        var input=input(draft);var rows=input.getList("NodeEdits",Tag.TAG_COMPOUND);var correct=rows.copy();
        rows.remove(1);reject(h,scene,input,"服务端接受了遗漏共享邻路的节点批次");
        input.put("NodeEdits",correct.copy());input.getList("NodeEdits",Tag.TAG_COMPOUND).getCompound(0).putLong("Version",-1);
        reject(h,scene,input,"服务端接受了过期节点版本");
        input.put("NodeEdits",correct.copy());input.getList("NodeEdits",Tag.TAG_COMPOUND).getCompound(1).put("Start",GraphStorage.point(node.position().add(new Point3(0,3,0))));
        reject(h,scene,input,"服务端接受了同一共享节点的两套坐标");
        h.assertTrue(scene.roads().stream().allMatch(s->scene.store().graph.segment(s.edge().id()).equals(s)),"拒绝无效批次时修改了道路");h.succeed();
    }
    private static void reject(GameTestHelper h,Scene scene,CompoundTag input,String message){
        boolean rejected=false;try{EditorServer.changes(scene.player(),scene.store(),input);}catch(IllegalArgumentException expected){rejected=true;}h.assertTrue(rejected,message);
    }
    private NodeBatchWorldTests(){}
}
