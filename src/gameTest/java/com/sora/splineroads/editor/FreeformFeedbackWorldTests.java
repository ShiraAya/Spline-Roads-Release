package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Real world coverage for the reported missing queued junction and buried ramp skirts. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class FreeformFeedbackWorldTests {
    @GameTest(template="flat_plot",batch="freeform_feedback",timeoutTicks=600)
    public static void queuedOrdinaryRoadIncludesTheCompleteIntersection(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var origin=h.absolutePos(BlockPos.ZERO).offset(8700,0,8900);
        var base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRQueuedJunction"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+48,base.y()+2,base.z());
        var client=new FreeRampWorldTests.Client();var prior=player.connection;
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        try{
            var profile=new CrossSection("queued_crossing",1,List.of(
                    new CrossSection.Band("r",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
                    new CrossSection.Band("f",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of());
            var host=road(player.getUUID(),base,base.add(new Point3(96,0,0)),profile);
            var proposal=road(player.getUUID(),base.add(new Point3(48,0,-48)),base.add(new Point3(48,0,48)),profile);
            load(level,List.of(host,proposal));
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(host));
            var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
            long revision=store.graph.revision();
            var request=new CompoundTag();request.putUUID("DraftId",UUID.randomUUID());
            var first=new CompoundTag();var job=store.jobs.enqueueDraft(player,store,List.of(proposal),request,first);
            h.assertTrue(first.getBoolean("DrawingPreview")&&!first.getList("LanePreviewRoads",Tag.TAG_COMPOUND).isEmpty(),
                    "queued drawing lost its visible route while terrain planning starts");
            for(int pass=0;pass<256&&job.phase==ConstructionJobs.Phase.PLAN&&!job.paused;pass++){
                if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
                ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            }
            h.assertTrue(!job.paused&&job.phase==ConstructionJobs.Phase.REVIEW,"queued crossing did not finish: "+job.message);
            var query=EditorNetwork.message("draftJob");query.putString("Op","list");query.putUUID("JobId",job.id);
            var preview=client.ask(player,query);
            h.assertTrue(preview.getBoolean("DrawingPreview"),"actual draft-job reply omitted drawing-preview metadata");
            h.assertTrue(!preview.getList("Crossings",Tag.TAG_COMPOUND).isEmpty(),"queued review omitted its intersection turn overlay");
            h.assertTrue(preview.getList("LanePreviewRoads",Tag.TAG_COMPOUND).size()>=4,"queued review returned only the raw unsplit road");
            h.assertTrue(preview.getList("Removal",Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                    .anyMatch(row->row.getUUID("Id").equals(host.edge().id())),"old host is not hidden while its replacement is previewed");
            h.assertTrue(store.graph.revision()==revision&&store.graph.segment(host.edge().id())!=null,
                    "viewing a complete queued preview must not publish the planned intersection");
            job.release(level);job.phase=ConstructionJobs.Phase.CANCELLED;h.succeed();
        }finally{player.connection=prior;}
    }
    @GameTest(template="flat_plot",batch="freeform_feedback",timeoutTicks=300)
    public static void slopingRampSkirtStaysOutsideIntactSandstone(GameTestHelper h){
        skirtHeap("before");
        System.out.println("FREEFORM_SKIRT_JVM heapArgs="+java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(arg->arg.startsWith("-Xm")||arg.contains("Heap")||arg.contains("RAM")||arg.contains("UseContainerSupport")).toList());
        try{slopingRampSkirt(h);}
        catch(RuntimeException|Error failure){failure.printStackTrace();skirtHeap("failed");throw failure;}
    }
    private static void slopingRampSkirt(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(9200,0,9400);
        int floor=level.getMinBuildHeight()+5;
        var curve=new RoadCurve(new Point3(origin.getX()+.2,floor+.02,origin.getZ()+.3),
                new Point3(origin.getX()+9.1,floor+.07,origin.getZ()+1.2),
                new Point3(origin.getX()+12.7,floor+.3,origin.getZ()+13.6),
                new Point3(origin.getX()+20.4,floor+.6,origin.getZ()+16.8));
        var ribbon=RoadRibbon.of(curve);var cut=Footprint.cells(ribbon,4,100000);
        System.out.println("FREEFORM_SKIRT_FIXTURE rows="+ribbon.stations().size()+" cutCells="+cut.size()
                +" terrainColumns=868 blockWrites=6076 terrainChunks="+(((origin.getX()+25)>>4)-((origin.getX()-5)>>4)+1)
                *(((origin.getZ()+22)>>4)-((origin.getZ()-5)>>4)+1));
        for(int x=origin.getX()-5;x<=origin.getX()+25;x++)for(int z=origin.getZ()-5;z<=origin.getZ()+22;z++){
            level.getChunk(x>>4,z>>4);boolean excavated=cut.contains(new Footprint.Cell(x,z));
            int top=excavated?floor-1:floor+1+Math.floorMod(x,3);
            for(int y=floor-2;y<=floor+4;y++)level.setBlock(new BlockPos(x,y,z),
                    y<top?Blocks.SANDSTONE.defaultBlockState():Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        }
        skirtHeap("terrain-loaded");
        var profile=new CrossSection("ramp_bank",1,List.of(new CrossSection.Band("f",CrossSection.Kind.MOTOR,
                CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
        var mesh=WorldBoundary.compute(level,ribbon,profile,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,
                BoundaryMesh.Policy.AUTO,List.of(),1,RoadCut.Layout.NONE);
        skirtHeap("mesh-complete");
        System.out.println("FREEFORM_SKIRT_MESH faces="+mesh.faces().size()+" cells="+mesh.cells().size());
        h.assertTrue(!mesh.faces().isEmpty(),"road-to-excavated-cell boundary disappeared entirely");
        h.assertTrue(mesh.faces().size()<10000,"the short sloping skirt expanded into microscopic terrain terraces");
        for(var face:mesh.faces())if(!face.endCap()&&!cut.contains(new Footprint.Cell(face.cellX(),face.cellZ()))){
            double top=floor+1+Math.floorMod(face.cellX(),3);
            h.assertTrue(Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>=top-1e-6,
                    "boundary has a triangular patch inside intact sandstone at "+face.cellX()+","+face.cellZ());
        }
        h.succeed();
    }
    private static void skirtHeap(String stage){
        var runtime=Runtime.getRuntime();
        System.out.println("FREEFORM_SKIRT_HEAP stage="+stage+" usedBytes="+(runtime.totalMemory()-runtime.freeMemory())
                +" committedBytes="+runtime.totalMemory()+" maxBytes="+runtime.maxMemory());
    }
    @GameTest(template="flat_plot",batch="freeform_feedback",timeoutTicks=600)
    public static void terrainSlicesYieldAndStillRejectALateProtectedColumn(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var origin=h.absolutePos(BlockPos.ZERO).offset(9700,0,9900);
        var base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRTerrainSlices"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+80,base.y()+2,base.z());
        var profile=new CrossSection("terrain_slices",1,List.of(new CrossSection.Band("f",CrossSection.Kind.MOTOR,
                CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of());
        var a=new RoadGraph.Node(UUID.randomUUID(),base);var b=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(160,0,70)));
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),
                base.add(new Point3(40,0,-40)),base.add(new Point3(120,0,110)),profile,5,RoadGraph.Structure.GROUND));
        load(level,List.of(road));var geometry=SpatialRoads.Geometry.of(road);
        h.assertTrue(geometry.cells().size()>128&&geometry.decks().size()>16,"terrain fixture must exercise multiple slices and indexed deck candidates");
        var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));long revision=store.graph.revision();
        var preparation=new TerrainEdits.Preparation(player,store,change,List.of(geometry),pos->TerrainEdits.State.at(level,pos));
        h.assertTrue(!preparation.advance()&&preparation.planned()==0&&preparation.progress()>0&&preparation.progress()<geometry.cells().size(),
                "a long work piece consumed its complete terrain on its first queue slice");
        int advances=1;while(!preparation.advance())h.assertTrue(++advances<2048,"bounded terrain work stopped making progress");
        h.assertTrue(preparation.result().deltas().isEmpty(),"an unobstructed road over the flat ground should not fabricate terrain changes");
        h.assertTrue(store.graph.revision()==revision&&store.graph.segment(road.edge().id())==null,"terrain preview published a partial road");
        // Use this geometry's actual column order, so the protected obstacle lies
        // beyond the first slice rather than accidentally testing an early error.
        var columns=new ArrayList<>(geometry.cells());Footprint.Cell late=null;
        for(int i=columns.size()-1;i>=128;i--){
            var cell=columns.get(i);
            if(geometry.decks().stream().anyMatch(face->face.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1)!=null)){late=cell;break;}
        }
        h.assertTrue(late!=null,"missing late occupied column");
        var protectedAt=new BlockPos(late.x(),(int)Math.floor(base.y())+1,late.z());
        var original=level.getBlockState(protectedAt);level.setBlock(protectedAt,Blocks.BEDROCK.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        try{
            var blocked=new TerrainEdits.Preparation(player,store,change,List.of(geometry),pos->TerrainEdits.State.at(level,pos));
            h.assertTrue(!blocked.advance(),"late obstacle unexpectedly ran before yielding");
            boolean refused=false;
            try{for(int i=0;i<2048&&!blocked.advance();i++){} }
            catch(RoadEnvelope.Conflict expected){refused=true;}
            h.assertTrue(refused&&level.getBlockState(protectedAt).is(Blocks.BEDROCK),"resumed terrain check skipped or modified a late protected block");
            h.assertTrue(store.graph.revision()==revision&&store.graph.segment(road.edge().id())==null,"failed terrain preview mutated live topology");
            System.out.println("FREE_RAMP_TERRAIN_SLICES columns="+geometry.cells().size()+" advances="+advances+" exactLateObstacleRejected=true previewAtomic=true");
        }finally{level.setBlock(protectedAt,original,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);}
        h.succeed();
    }
    @GameTest(template="flat_plot",batch="freeform_access_lamp",timeoutTicks=1200)
    public static void nativeAccessReplansTheTargetsConflictingLampAndKeepsItsUndoCopy(GameTestHelper h){
        var level=h.getLevel();var store=GraphStorage.in(level);
        var origin=h.absolutePos(BlockPos.ZERO).offset(10400,0,10800);
        var base=new Point3(origin.getX(),level.getMinBuildHeight()+4.25,origin.getZ());
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRNativeAccessLamp"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y()+20,base.z());
        var client=new FreeRampWorldTests.Client();var prior=player.connection;
        player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        try{
            var ground=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o4_rail")).findFirst().orElseThrow();
            var single=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o1_one")).findFirst().orElseThrow();
            var host=road(player.getUUID(),base.add(new Point3(-150,0,0)),base.add(new Point3(150,0,0)),ground);
            var raw=road(player.getUUID(),base.add(new Point3(40,12,0)),base.add(new Point3(110,12,0)),single);
            var target=new RoadGraph.Segment(raw.start(),raw.end(),raw.edge().withStructure(RoadGraph.Structure.ELEVATED));
            load(level,List.of(host,target));
            // The reported use case already has its ground road. Commit that
            // road first: its excavation and lamp footings are part of the real
            // foundation survey for the upper road, not future mutable terrain.
            var groundChange=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(host)));
            var groundGeometry=EditorServer.validateChange(player,store,groundChange);groundChange=TerrainEdits.prepare(player,store,groundChange,groundGeometry);
            EditorServer.applyChange(player,store,store.graph.revision(),groundChange,groundGeometry);EditorServer.checkpoint(player,groundChange);TerrainJournal.finishQueued(level);
            host=store.graph.segment(host.edge().id());
            var initial=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(target)));
            target=initial.after().stream().filter(r->r.edge().id().equals(raw.edge().id())).findFirst().orElseThrow();
            // A saved terminal lamp's .38 x .12 riser lies just before the old
            // end cap, where the next real access pavement will arrive.
            var lamp=new StreetLights.Site(target.start().position().add(new Point3(-.4,0,2.55)),new Point3(0,0,-1),4,true);
            var lamps=new ArrayList<>(target.edge().streetLights());lamps.add(lamp);
            target=new RoadGraph.Segment(target.start(),target.end(),target.edge().withStreetLights(lamps));
            var installed=new ArrayList<RoadGraph.Segment>();for(var part:initial.after())installed.add(part.edge().id().equals(target.edge().id())?target:part);
            initial=new EditHistory.Change(initial.id(),initial.before(),installed);
            var geometry=EditorServer.validateChange(player,store,initial);initial=TerrainEdits.prepare(player,store,initial,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),initial,geometry);EditorServer.checkpoint(player,initial);TerrainJournal.finishQueued(level);
            host=store.graph.segment(host.edge().id());target=store.graph.segment(target.edge().id());
            double station=90;var landing=DrawnAccess.landing(host,station,single,false);
            var start=new RoadGraph.Node(UUID.randomUUID(),landing);var curve=RoadCurve.line(landing,target.start().position());
            var drawn=new RoadGraph.Segment(start,target.start(),new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),target.start().id(),curve.out(),curve.in(),single,5,RoadGraph.Structure.AUTO));
            var planned=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),player.getUUID(),CrossSection.Flow.FORWARD);
            load(level,planned);var links=planned.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).toList();
            var decks=links.stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()).stream()).toList();
            h.assertTrue(new StreetLighting.ObstacleChecks().blocked(lamp.parts().stream().flatMap(p->p.collision().stream()).toList(),decks),"native-access fixture missed the saved concrete lamp-base obstruction");
            var proposed=new EditHistory.Change(UUID.randomUUID(),List.of(host),planned);
            long revision=store.graph.revision();
            var changed=EditorServer.planStructures(level,store,proposed,Map.of(),pos->com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos),planned);
            var id=target.edge().id();
            h.assertTrue(changed.before().stream().anyMatch(r->r.edge().id().equals(id)&&r.edge().streetLights().contains(lamp)),"native access did not retain the old target lamp for undo");
            var replacement=changed.after().stream().filter(r->r.edge().id().equals(id)).findFirst().orElseThrow();
            h.assertTrue(!replacement.edge().streetLights().contains(lamp)&&!replacement.edge().streetLights().isEmpty(),"native access retained the intersecting terminal base or removed all target lighting");
            var previewGeometry=EditorServer.validateChange(player,store,changed);
            var prepared=TerrainEdits.prepare(player,store,changed,previewGeometry);
            BridgeFoundations.verify(level,previewGeometry,prepared.deltas());TerrainEdits.verify(player,prepared.deltas());
            h.assertTrue(store.graph.revision()==revision&&store.graph.segment(id).edge().streetLights().contains(lamp),"review preview changed the existing road or lamp before commit");
            System.out.println("NATIVE_ACCESS_LAMP baseConflict=true targetReplanned=true undoCopy=true realClearance=true previewAtomic=true");
            h.succeed();
        }finally{player.connection=prior;}
    }
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            level.getChunk(ChunkPos.getX(key)+x,ChunkPos.getZ(key)+z);
    }
    private FreeformFeedbackWorldTests(){}
}
