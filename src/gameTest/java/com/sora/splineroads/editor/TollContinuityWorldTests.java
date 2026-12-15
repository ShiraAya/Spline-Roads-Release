package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class TollContinuityWorldTests {
    @GameTest(template="flat_plot",batch="toll_continuity",timeoutTicks=2000)
    public static void inlineStationUsesConnectedWorkPiecesAndPersistsItsWholeZone(GameTestHelper h)throws Exception{
        var level=h.getLevel();var store=GraphStorage.in(level);var at=h.absolutePos(BlockPos.ZERO).offset(13300,0,13700);
        var base=new Point3(at.getX(),level.getMinBuildHeight()+4.25,at.getZ());
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRTollContinuity"));player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y()+10,base.z());
        var site=TollParallelFixture.install(player,base);var selected=store.graph.segment(site.road());
        var config=InlineStation.defaults(selected).withName("跨段收费站");
        var request=EditorNetwork.message("batchPrepare");request.putString("Op","inlineToll");request.putUUID("DraftId",UUID.randomUUID());request.putDouble("Station",25.8);request.put("Toll",GraphStorage.toll(config));
        var selection=new ListTag();var row=new CompoundTag();row.putUUID("Id",site.road());row.putLong("Version",store.graph.versionOf(site.road()));selection.add(row);request.put("Selected",selection);
        long originalRevision=store.graph.revision();
        var plan=EditorServer.changes(player,store,request);
        h.assertTrue(plan.before().size()>=3,"authoritative inline station used only the 50 m selected construction piece");
        h.assertTrue(plan.after().stream().anyMatch(s->s.edge().toll()!=null&&!s.edge().toll().axis().isEmpty()),"cross-seam station omitted persistent composite coordinates");
        h.assertTrue(store.graph.revision()==originalRevision,"preview published station before confirmation");
        var corridor=InlineStation.corridor(store.spatial.alignment(selected.edge().alignment()).stream().map(store.graph::segment).toList(),site.road(),node->store.spatial.incident(node).size());
        var invalid=request.copy();invalid.putDouble("Station",25.8-corridor.selectedOffset());boolean rejected=false;
        try{EditorServer.changes(player,store,invalid);}catch(IllegalArgumentException expected){rejected=expected.getMessage().contains("站中心");}
        h.assertTrue(rejected,"real end-of-road overrun was silently accepted by server");
        plan=EditorServer.planStructures(level,store,plan);var geometry=EditorServer.validateChange(player,store,plan);plan=TerrainEdits.prepare(player,store,plan,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),plan,geometry);store.history.record(player.getUUID(),plan);EditorServer.checkpoint(player,plan);TerrainJournal.finishQueued(level);
        var restored=GraphStorage.read(store.save(new CompoundTag()));var core=plan.after().stream().filter(s->s.edge().toll()!=null&&s.edge().toll().zone()==TollStation.Zone.CORE).toList();
        h.assertTrue(!core.isEmpty(),"committed station has no core");
        for(var road:core){var saved=restored.graph.segment(road.edge().id());h.assertTrue(saved!=null&&saved.edge().toll().axis().equals(road.edge().toll().axis()),"NBT round trip lost the complete zone axis");
            h.assertTrue(TollStation.coreCenter(saved).center().distance(site.focus())<.1,"NBT round trip displaced station center");}
        var labels=core.stream().map(s->restored.graph.segment(s.edge().id())).flatMap(s->TollFurniture.build(s,s.ribbon()).signs().stream()).filter(s->s.text().equals(config.name())).count();
        h.assertTrue(labels==2,"split and restored station duplicated/lost approaching name boards");
        var undo=store.history.pending(player.getUUID(),true);EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));store.history.applied(player.getUUID(),true);EditorServer.checkpoint(player,undo);
        h.assertTrue(store.graph.segment(site.road()).edge().toll()==null,"one undo did not restore selected original road");
        h.assertTrue(store.spatial.alignment(site.alignment()).size()==corridor.roads().size(),"undo did not restore the entire original continuous road");
        System.out.println("TOLL_CONTINUITY_WORLD before="+plan.before().size()+" after="+plan.after().size()+" persistedAxis=true rejectedTrueOverrun=true oneUndoRestores=true");h.succeed();
    }
    @GameTest(template="flat_plot",batch="toll_continuity",timeoutTicks=2000)
    public static void terrainBudgetQueuesWithoutDroppingStationModelsOrDuplicatingItsJob(GameTestHelper h)throws Exception{
        var level=h.getLevel();var store=GraphStorage.in(level);var at=h.absolutePos(BlockPos.ZERO).offset(14100,0,14500);
        var base=new Point3(at.getX(),level.getMinBuildHeight()+4.25,at.getZ());var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRTollBudget"));player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+90,base.y()+10,base.z());
        var config=TollStation.Config.DEFAULT.withName("预算收费站");var a=new RoadGraph.Node(UUID.randomUUID(),base);var b=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(180,0,0)));var c=RoadCurve.line(a.position(),b.position());
        var axis=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),c.out(),c.in(),config.section(TollStation.Zone.A),5,RoadGraph.Structure.GROUND));var roads=TollStation.plan(axis,config);
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        double priorProbe=TollParallelFixture.probeCost(player,1e9);var input=new CompoundTag();input.putUUID("DraftId",UUID.randomUUID());input.put("Toll",GraphStorage.toll(config));
        try{
            long revision=store.graph.revision();var preview=new CompoundTag();EditorServer.prepareRoute(player,store,roads,input,preview);
            h.assertTrue(preview.getBoolean("Queued")&&preview.getBoolean("DrawingPreview"),"actual terrain budget path did not return its drawable station draft");
            var displayed=preview.getList("LanePreviewRoads",Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).map(GraphStorage::readSegment).toList();
            h.assertTrue(displayed.stream().filter(s->s.edge().toll()!=null).flatMap(s->TollFurniture.build(s,s.ribbon()).parts().stream()).findAny().isPresent(),"queued preview contains pavement but no booth/canopy models");
            // The prepare packet checks reuseDraft before it reaches prepareRoute.
            // That early return must carry the model as well as the existing job ID.
            var again=new CompoundTag();h.assertTrue(store.jobs.reuseDraft(player,store,input,again),"identical station request did not reuse its draft");
            h.assertTrue(again.getUUID("JobId").equals(preview.getUUID("JobId")),"identical preview created a second station job");
            h.assertTrue(again.getBoolean("DrawingPreview")&&!again.getList("LanePreviewRoads",Tag.TAG_COMPOUND).isEmpty(),"reused station draft lost its preview geometry");
            h.assertTrue(store.graph.revision()==revision,"queued preview committed station early");
            var command=EditorNetwork.message("job");command.putString("Op","cancel");command.putUUID("JobId",preview.getUUID("JobId"));store.jobs.command(player,store,command,new CompoundTag());
            System.out.println("TOLL_BUDGET_WORLD previewModels=true sameJob=true previewAtomic=true");h.succeed();
        }finally{TollParallelFixture.probeCost(player,priorProbe);}
    }
    private TollContinuityWorldTests(){}
}
