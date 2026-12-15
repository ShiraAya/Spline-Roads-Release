package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Real structure planning and voxel installation, with the normal world and spatial caches. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class RoadsideDetailsWorldTests {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_roadside_fixture",UUID::compareTo);
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    @GameTest(template="flat_plot",batch="roadside_bridge_lights",timeoutTicks=2400)
    public static void ordinaryCableBridgeKeepsSupportedLightsAndHighwayStaysUnlit(GameTestHelper helper)throws Exception{
        try(var fixture=new World(helper,30200,"SRBridgeLights")){
            var design=new BridgeDesign.Settings(BridgeDesign.Type.CABLE,192,0,0);
            var ordinary=fixture.road(fixture.base,fixture.base.add(new Point3(120,0,0)),profile("o4_rail").withBridge(design));
            var highway=fixture.road(fixture.base.add(new Point3(0,0,80)),fixture.base.add(new Point3(120,0,80)),profile("h4_rail").withBridge(design));
            var after=fixture.install(List.of(),List.of(ordinary,highway));
            var built=after.stream().filter(r->r.edge().id().equals(ordinary.edge().id())).findFirst().orElseThrow();
            var unlit=after.stream().filter(r->r.edge().id().equals(highway.edge().id())).findFirst().orElseThrow();
            helper.assertTrue(built.edge().streetLights().size()>=6,"real bridge planning lost the ordinary lamp rows");
            helper.assertTrue(built.edge().streetLights().stream().noneMatch(StreetLights.Site::bracket),"bridge ledge lamps regained the colliding underside brackets");
            helper.assertTrue(unlit.edge().streetLights().isEmpty(),"highway bridge was illuminated without a player lighting choice");
            helper.assertTrue(fixture.store.spatial.fixtures(built.edge().id()).stream().anyMatch(p->p.surface()==RoadFixtures.Surface.LAMP),"installed bridge has no rendered lamp faces");
            var restored=GraphStorage.readSegment(GraphStorage.writeSegment(built));
            helper.assertTrue(restored.edge().streetLights().equals(built.edge().streetLights()),"save/reload changed bridge lamp seats or bracket state");
            helper.assertTrue(fixture.store.graph.segment(built.edge().id()).equals(built),"world commit disagrees with its planned fixture geometry");
        }
        helper.succeed();
    }
    @GameTest(template="flat_plot",batch="roadside_bridge_lights",timeoutTicks=2400)
    public static void slopedSuspensionAndContinuousBridgesKeepLampsAcrossWorkSections(GameTestHelper helper)throws Exception{
        // The translated 600 m exit fixture already occupies the 31–33 km
        // range after GameTest adds its own template offset. Keep this new
        // installed bridge family in a separate area of the shared world.
        try(var fixture=new World(helper,50000,"SRSlopedBridge")){
            var input=new ArrayList<RoadGraph.Segment>();var source=new ArrayList<RoadGraph.Segment>();
            int row=0;
            for(var type:List.of(BridgeDesign.Type.SUSPENSION,BridgeDesign.Type.CABLE,BridgeDesign.Type.VIADUCT)){
                var design=new BridgeDesign.Settings(type,type.span,12,0);
                var start=fixture.base.add(new Point3(0,0,row++*100));
                var bridge=fixture.road(start,start.add(new Point3(120,0,42)),profile("o4_rail").withBridge(design));
                source.add(bridge);input.addAll(BridgeDesign.prepare(List.of(bridge)));
            }
            var work=ConstructionJobs.editWorkSections(new EditHistory.Change(UUID.randomUUID(),List.of(),input),32);
            helper.assertTrue(work.after().size()>input.size(),"sloping bridge test missed construction splitting");
            var installed=fixture.install(List.of(),work.after());
            for(var bridge:source){
                var built=installed.stream().filter(s->s.edge().alignment().equals(bridge.edge().alignment())).toList();
                int lights=0,slopedSeats=0;
                for(var part:built)for(var lamp:part.edge().streetLights()){
                    lights++;var seat=BridgeDesign.lampFooting(part,part.ribbon(),lamp.foot());
                    helper.assertTrue(seat!=null&&!lamp.bracket()&&Math.abs(seat.high()-lamp.foot().y())<1e-6,"bridge lamp has no complete supported footing");
                    if(seat.high()-seat.low()>.001)slopedSeats++;
                    helper.assertTrue(fixture.store.spatial.fixtures(part.edge().id()).containsAll(lamp.parts()),"installed bridge omitted a planned lamp model");
                }
                helper.assertTrue(lights>=8&&slopedSeats>=4,"real sloping bridge planning discarded approach lamps: "+bridge.edge().profile().bridge().type()+" lights="+lights+" sloped="+slopedSeats);
                System.out.println("BRIDGE_LIGHTS_WORLD base="+bridge.start().position()+" type="+bridge.edge().profile().bridge().type()+" rise=12 work_sections="+built.size()+" lamps="+lights+" full_sloped_bases="+slopedSeats+" validation=true installed=true");
            }
        }
        helper.succeed();
    }
    @GameTest(template="flat_plot",batch="roadside_free_ramp_exit",timeoutTicks=2400)
    public static void narrowParallelOrdinaryExitKeepsTheExistingLargeSupportedFork(GameTestHelper helper)throws Exception{
        try(var fixture=new World(helper,30900,"SRLargeExit")){
            verifyNarrowExit(helper,fixture,"integer-horizontal");
        }
        helper.succeed();
    }
    @GameTest(template="flat_plot",batch="roadside_free_ramp_exit",timeoutTicks=2400)
    public static void translatedNarrowExitKeepsItsSupportAfterFinalWorkSections(GameTestHelper helper)throws Exception{
        // The actual client exposed the same split-surface failure at half-block
        // horizontal coordinates and an integer deck height. Keep that placement
        // represented without sharing terrain with the other GameTest fixtures.
        try(var fixture=new World(helper,31600,"SRLargeExitShifted",new Point3(.5,-.25,.5))){
            verifyNarrowExit(helper,fixture,"half-horizontal-integer-height");
        }
        helper.succeed();
    }
    private static void verifyNarrowExit(GameTestHelper helper,World fixture,String placement){
        var host=fixture.road(fixture.base,fixture.base.add(new Point3(600,0,0)),profile("o4_rail"));
        host=fixture.install(List.of(),List.of(host)).get(0);
        var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
        var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),100,lane.id(),1,
                TaperMode.AUXILIARY,32,14,host.ribbon().station(100).at(lane.center()),null);
        var draft=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(fixture.base.add(new Point3(500,0,12))),
                List.of(new RampWaypoint(fixture.base.add(new Point3(260,0,12)),ElevationMode.LOCKED_Y,1)),profile("r1"),RoadGraph.Structure.ELEVATED,5,false,false);
        var plan=FreeRampPlanner.plan(fixture.store.graph,fixture.player.getUUID(),draft);
        var id=InterchangeSigns.freeRampSignId(draft.alignmentId());
        helper.assertTrue(plan.after().stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.id().equals(id)).count()==1,
                "narrow ordinary exit planning omitted the existing large FORK");
        // Native free-ramp previews always use these production work sections
        // before planStructures and ChangeValidation. Unsplit installation
        // misses a support-slab overlap introduced by resampling the ramp.
        var work=ConstructionJobs.editWorkSections(new EditHistory.Change(UUID.randomUUID(),plan.before(),plan.after()),64);
        helper.assertTrue(work.after().size()>plan.after().size(),"narrow-exit regression did not exercise final construction splits");
        var preview=work.after().stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.id().equals(id)).toList();
        helper.assertTrue(preview.size()==1,"narrow ordinary exit planning omitted the existing large FORK");
        var changed=fixture.install(work.before(),work.after());
        var holders=changed.stream().filter(r->r.edge().gantries().stream().anyMatch(g->g.id().equals(id))).toList();
        helper.assertTrue(holders.size()==1,"installed narrow departure omitted or duplicated its large sign");
        var owner=holders.get(0);var sign=owner.edge().gantries().stream().filter(g->g.id().equals(id)).findFirst().orElseThrow();
        helper.assertTrue(sign.equals(preview.get(0)),"actual world sign differs from the authored preview placement or content");
        helper.assertTrue(sign.kind()==Gantries.Kind.FORK&&sign.routes().size()==1,"the existing single-exit FORK style was replaced");
        var frame=Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false);
        helper.assertTrue(frame.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36&&p.height()>3),"installed departure has no full-size existing green board");
        helper.assertTrue(fixture.store.spatial.fixtures(owner.edge().id()).containsAll(frame),"installed world renderer omitted part of the large sign or its foundation");
        for(int x:new int[]{-1,1})for(int z:new int[]{-1,1}){
            double rx=sign.post().rightX(),rz=sign.post().rightZ();
            var corner=sign.anchor().add(new Point3((rx*x+rz*z)*.195,0,(rz*x-rx*z)*.195));
            double top=SignPavement.height(sign,corner);
            helper.assertTrue(!fixture.store.spatial.collisionShapes(fixture.level,new AABB(corner.x()-.003,top-.12,corner.z()-.003,corner.x()+.003,top-.01,corner.z()+.003)).isEmpty(),
                    "actual installed collision has no support under a mast-base corner");
        }
        var gore=new RampGore.Layout(changed);
        helper.assertTrue(changed.stream().flatMap(r->gore.parts(r.edge().id()).stream()).noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD),
                "world construction still adds the unrequested compact nose plate");
        var saved=GraphStorage.readSegment(GraphStorage.writeSegment(owner));
        helper.assertTrue(saved.edge().gantries().equals(owner.edge().gantries()),"current-format save/read changed the large sign");
        System.out.println("LARGE_EXIT_WORLD main=o4_rail ramp=r1 lateral=12 placement="+placement+" base="+fixture.base
                +" planned_pieces="+plan.after().size()+" work_pieces="+work.after().size()+" final_validation=true preview_signs=1 installed_signs=1 original_fork=true frame_complete=true support_corners=4 compact_markers=0");
    }
    private static final class World implements AutoCloseable {
        final GameTestHelper helper;final ServerLevel level;final GraphStorage store;final ServerPlayer player;final Point3 base;
        final FreeRampWorldTests.Client client=new FreeRampWorldTests.Client();final ServerGamePacketListenerImpl previous;
        final Set<Long> chunks=new HashSet<>();
        World(GameTestHelper helper,int x,String name){
            this(helper,x,name,new Point3(0,0,0));
        }
        World(GameTestHelper helper,int x,String name,Point3 offset){
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var p=helper.absolutePos(BlockPos.ZERO).offset(x,0,28000);base=new Point3(p.getX(),level.getMinBuildHeight()+16.25,p.getZ()).add(offset);
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),name));player.setGameMode(GameType.CREATIVE);player.moveTo(base.x()+60,base.y()+12,base.z()+30);
            previous=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
            var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
            return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.ELEVATED));
        }
        void hold(RoadGraph.Segment road){
            for(long key:Footprint.cells(road.ribbon(),road.edge().profile().width()+24,65536).stream().map(cell->ChunkPos.asLong(cell.x()>>4,cell.z()>>4)).distinct().toList())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                long position=ChunkPos.asLong(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
                if(chunks.add(position)){var chunk=new ChunkPos(position);level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
        }
        List<RoadGraph.Segment> install(List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
            after.forEach(this::hold);
            var change=new EditHistory.Change(UUID.randomUUID(),before,after);
            change=EditorServer.planStructures(level,store,change,Map.of(),level::getBlockState,after);
            var geometry=EditorServer.validateChange(player,store,change);
            change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);
            EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return change.after().stream().map(r->store.graph.segment(r.edge().id())).toList();
        }
        @Override public void close(){
            try{client.discardUncommitted(player,store);}finally{
                for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());player.connection=previous;
            }
        }
    }
    private RoadsideDetailsWorldTests(){}
}
