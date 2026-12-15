package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Exercise the ordinary drawing planner, exact validation, world write and
 * history. No DrawnAccess plan, synthetic refuge or manually injected pier. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class NativeDrawingPierWorldTests {
    @GameTest(template="flat_plot",batch="native_drawing_pier",timeoutTicks=4000)
    public static void ordinaryGradeDrawingKeepsPickedEdgesAndUnchangedColumns(GameTestHelper h){
        var player=player(h,"SRDrawingPier",20400,20800);var store=GraphStorage.in(h.getLevel());
        var site=NativeDrawingPierFixture.drawingOnly(player,new Point3(player.getX(),player.getY()-16,player.getZ()));
        try{
            var upper=store.graph.segment(site.upper());var lower=store.graph.segment(site.lower());
            var oldParts=parts(List.of(upper));var oldRevision=store.graph.revision();
            var drawing=NativeDrawingPierFixture.drawing(player,site);
            h.assertTrue(Math.abs(drawing.ribbon().length()-43.6)<1e-6,"reported ordinary drawing length was not reproduced");
            h.assertTrue(upper.start().position().distance(site.drawingA())>30&&upper.end().position().distance(site.drawingA())>30,
                    "fixture accidentally selected an elevated endpoint and entered DrawnAccess");
            // Removing the explicit picks reproduces the former centreline
            // relocation and its actual 1.50 m automatic-shaft intersection.
            var misplaced=RoadJunctions.connect(drawing,List.of(upper,lower)).after().stream()
                    .filter(s->s.edge().alignment().equals(drawing.edge().alignment())).toList();
            h.assertTrue(misplaced.get(0).start().position().distance(site.drawingA())>9,"old centreline snap was not reproduced");
            h.assertTrue(collides(upper.edge().supports().piers(),misplaced),"former server path did not really enter an existing pier");

            var candidate=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(drawing),
                    NativeDrawingPierFixture.choice(store,site.upper()),NativeDrawingPierFixture.choice(store,site.lower()),false);
            var proposed=candidate.change().after().stream().filter(s->s.edge().alignment().equals(drawing.edge().alignment())).toList();
            assertDrawing(h,proposed,site);
            var retained=candidate.change().after().stream().filter(s->s.edge().alignment().equals(upper.edge().alignment())).toList();
            h.assertTrue(parts(retained).equals(oldParts),"preview moved or removed an unrelated existing bridge bearing");
            h.assertTrue(store.graph.revision()==oldRevision,"preview published topology before confirmation");
            var response=new CompoundTag();EditorServer.finish(player,candidate,store,response);TerrainJournal.finishQueued(h.getLevel());
            h.assertTrue(store.graph.revision()==oldRevision+1&&response.hasUUID("EndId"),"ordinary drawing did not commit once through finish");
            var ids=proposed.stream().map(s->s.edge().id()).toList();
            var loaded=GraphStorage.read(store.save(new CompoundTag()));
            try{
                assertDrawing(h,ids.stream().map(loaded.graph::segment).toList(),site);
                h.assertTrue(parts(loaded.spatial.alignment(upper.edge().alignment()).stream().map(loaded.graph::segment).toList()).equals(oldParts),
                        "save/reload changed an untouched automatic column");
                for(var id:ids){
                    var geometry=loaded.spatial.get(id);
                    h.assertTrue(geometry.ribbon().station(0).center().distance(geometry.segment().start().position())<1e-6,
                            "restored renderer/collision frame moved the picked endpoint");
                }
            }finally{loaded.spatial.close();}
            history(player,store,true);
            h.assertTrue(store.graph.segment(site.upper()).equals(upper)&&store.graph.segment(site.lower()).equals(lower),"one undo did not restore both original hosts");
            h.assertTrue(ids.stream().allMatch(id->store.graph.segment(id)==null),"undo left the new ordinary connector behind");
            history(player,store,false);assertDrawing(h,ids.stream().map(store.graph::segment).toList(),site);

            // Beyond the lower road's real end, the original upper bridge has
            // a genuine column on terrain. A new road through it must fail.
            var far=upper.edge().supports().piers().stream().max(Comparator.comparingDouble(p->p.soffit().x())).orElseThrow();
            var center=new Point3(far.soffit().x(),site.center().y()+3,far.soffit().z());
            var obstruction=NativeDrawingPierFixture.road(player.getUUID(),center.add(new Point3(-4,0,-8)),center.add(new Point3(4,0,8)),
                    NativeDrawingPierFixture.section("o1_one"),RoadGraph.Structure.AUTO);
            boolean blocked=false;
            try{EditorServer.candidate(player,store,SpatialRoads.Geometry.of(obstruction));}
            catch(RoadEnvelope.Conflict expected){blocked=expected.getMessage().contains("自动桥墩");}
            h.assertTrue(blocked,"a genuinely new road through an existing automatic column was not rejected");
            System.out.println("NATIVE_DRAWING_PIER_WORLD upper=6 lower=6 oldSnapReproduced=true ordinaryCandidate=true endpointsExact=true oldColumnsUnchanged=true persistedRole=true undoRedo=true realPierBlocked=true");
            h.succeed();
        }finally{NativeDrawingPierFixture.release(player,site);}
    }

    @GameTest(template="flat_plot",batch="native_drawing_pier",timeoutTicks=4000)
    public static void diagonalOrdinaryConnectionStillProtectsTheUnselectedLane(GameTestHelper h){
        var player=player(h,"SRDrawingLane",22800,20800);var store=GraphStorage.in(h.getLevel());
        var site=NativeDrawingPierFixture.drawingOnly(player,new Point3(player.getX(),player.getY()-16,player.getZ()),true);
        try{
            var upper=store.graph.segment(site.upper());var lower=store.graph.segment(site.lower());
            var drawing=NativeDrawingPierFixture.drawing(player,site);long revision=store.graph.revision();
            var wrong=RoadJunctions.connect(drawing,List.of(upper,lower)).after().stream()
                    .filter(s->s.edge().alignment().equals(drawing.edge().alignment())).toList();
            h.assertTrue(collides(upper.edge().supports().piers(),wrong),"four-to-six negative fixture did not reproduce the former centreline-pier error");
            var connected=RoadJunctions.connect(drawing,List.of(upper,lower),true,true,
                    NativeDrawingPierFixture.choice(store,site.upper()),NativeDrawingPierFixture.choice(store,site.lower()),false);
            var branches=connected.after().stream().filter(s->s.edge().alignment().equals(drawing.edge().alignment())).toList();
            assertDrawing(h,branches,site);
            h.assertTrue(!collides(upper.edge().supports().piers(),branches),"exact four-to-six picks still entered the old centreline column");
            RoadEnvelope.Conflict rejected=null;
            try{EditorServer.candidate(player,store,SpatialRoads.Geometry.of(drawing),
                    NativeDrawingPierFixture.choice(store,site.upper()),NativeDrawingPierFixture.choice(store,site.lower()),false);}
            catch(RoadEnvelope.Conflict expected){rejected=expected;}
            h.assertTrue(rejected!=null,"four-to-six slope cut the next, unselected lower motor lane");
            h.assertTrue(!rejected.getMessage().contains("自动桥墩")&&rejected.getMessage().contains("4.67 m")&&rejected.getMessage().contains("5.00 m"),
                    "invalid diagonal was not rejected for its real 4.67/5.00 m adjacent-lane clearance: "+rejected.getMessage());
            h.assertTrue(Math.abs(rejected.at.z()-site.center().z()-9.5)<.02&&Math.abs(rejected.at.y()-site.center().y())<.02,
                    "remaining collision was not located at the next, unselected lower motor lane");
            h.assertTrue(store.graph.revision()==revision&&store.graph.segment(site.upper()).equals(upper)&&store.graph.segment(site.lower()).equals(lower),
                    "rejected diagonal changed the existing graph or supports");
            System.out.println("NATIVE_DRAWING_LANE_NEGATIVE upper=4 lower=6 endpointsExact=true oldPierClear=true unselectedLaneAt=9.50 available=4.67 required=5.00 rejectedBeforeWrite=true");
            h.succeed();
        }finally{NativeDrawingPierFixture.release(player,site);}
    }

    @GameTest(template="flat_plot",batch="native_drawing_pier",timeoutTicks=4000)
    public static void ordinaryGradeConnectsStoredVariableWidthInterchangeMainRoads(GameTestHelper h){
        try{storedVariableWidthInterchangeMainRoads(h);}
        catch(RuntimeException|Error failure){failure.printStackTrace();throw failure;}
    }
    private static void storedVariableWidthInterchangeMainRoads(GameTestHelper h){
        var player=player(h,"SRDrawingMain",24000,20800);var store=GraphStorage.in(h.getLevel());
        var site=NativeDrawingPierFixture.drawingMainOnly(player,new Point3(player.getX(),player.getY()-16,player.getZ()));
        try{
            var upper=store.graph.segment(site.upper());var lower=store.graph.segment(site.lower());var oldParts=parts(List.of(upper));
            h.assertTrue(upper.edge().interchange()!=null&&lower.edge().form()!=null&&Math.abs(upper.ribbon().station(100).widthScale()-1.25)<1e-7,
                    "fixture omitted actual stored MAIN width or native lower pavement");
            var drawing=NativeDrawingPierFixture.drawing(player,site);long revision=store.graph.revision();
            var candidate=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(drawing),
                    NativeDrawingPierFixture.choice(store,site.upper()),NativeDrawingPierFixture.choice(store,site.lower()),false);
            var roads=candidate.change().after().stream().filter(s->s.edge().alignment().equals(drawing.edge().alignment())).toList();assertDrawing(h,roads,site);
            var result=new CompoundTag();EditorServer.finish(player,candidate,store,result);TerrainJournal.finishQueued(h.getLevel());
            h.assertTrue(store.graph.revision()==revision+1&&result.hasUUID("EndId"),"stored MAIN drawing did not commit through the real finish path");
            var loaded=GraphStorage.read(store.save(new CompoundTag()));
            try{
                assertDrawing(h,roads.stream().map(s->loaded.graph.segment(s.edge().id())).toList(),site);
                h.assertTrue(parts(loaded.spatial.alignment(upper.edge().alignment()).stream().map(loaded.graph::segment).toList()).equals(oldParts),"MAIN split moved existing columns");
                var hole=site.center().add(new Point3(-61,.1,13.3));
                for(var id:loaded.spatial.alignment(lower.edge().alignment())){
                    var geometry=loaded.spatial.get(id);var cuts=loaded.spatial.laneMasks(id).values().stream().flatMap(Collection::stream).distinct().toList();
                    h.assertTrue(geometry.decks().stream().noneMatch(d->Double.isFinite(d.ray(hole,new Point3(0,-1,0)))),"derived native decks filled an existing lower-road hole");
                    var form=geometry.segment().edge().surfaceForm();
                    var rendered=new RoadForm(form.group(),form.kind(),form.rows(),LaneTransfers.formFaces(form,geometry.segment().start().position(),cuts));
                    h.assertTrue(rendered.decks(geometry.segment().start().position(),5).stream().noneMatch(d->Double.isFinite(d.ray(hole,new Point3(0,-1,0)))),"saved-face renderer filled the old native hole");
                }
            }finally{loaded.spatial.close();}
            var far=upper.edge().supports().piers().stream().max(Comparator.comparingDouble(p->p.soffit().x())).orElseThrow();
            var center=new Point3(far.soffit().x(),site.center().y()+3,far.soffit().z());
            var blocked=NativeDrawingPierFixture.road(player.getUUID(),center.add(new Point3(-4,0,-8)),center.add(new Point3(4,0,8)),NativeDrawingPierFixture.section("o1_one"),RoadGraph.Structure.AUTO);
            boolean pierRejected=false;
            try{EditorServer.candidate(player,store,SpatialRoads.Geometry.of(blocked));}catch(RoadEnvelope.Conflict expected){pierRejected=expected.getMessage().contains("自动桥墩");}
            h.assertTrue(pierRejected,"native MAIN host support was exempted from a genuine new column collision");
            var inside=site.center().add(new Point3(-60,3,7));
            var adjacent=NativeDrawingPierFixture.road(player.getUUID(),inside.add(new Point3(-4,0,0)),inside.add(new Point3(4,0,0)),NativeDrawingPierFixture.section("o1_one"),RoadGraph.Structure.AUTO);
            boolean laneRejected=false;
            try{EditorServer.candidate(player,store,SpatialRoads.Geometry.of(adjacent));}catch(RoadEnvelope.Conflict expected){laneRejected=!expected.getMessage().contains("自动桥墩");}
            h.assertTrue(laneRejected,"native MAIN selected-lane transfer erased clearance over other through lanes");
            System.out.println("NATIVE_DRAWING_MAIN_WORLD variableWidth=true nativeAccessHost=true candidateFinish=true endpointsExact=true oldColumnsUnchanged=true existingHolePreserved=true savedSurfaceMasks=true realColumnRejected=true unselectedLaneRejected=true");
            h.succeed();
        }finally{NativeDrawingPierFixture.release(player,site);}
    }

    @GameTest(template="flat_plot",batch="native_drawing_pier",timeoutTicks=4000)
    public static void supportsPreferCenteredStationsAndKeepOffsetCapsOnBridgeAxis(GameTestHelper h){
        var player=player(h,"SRBearingAxis",21600,20800);var store=GraphStorage.in(h.getLevel());
        var origin=new Point3(player.getX(),player.getY()-16,player.getZ());
        var site=NativeDrawingPierFixture.bearingOnly(player,origin);
        try{
            var centered=store.graph.segment(site.centeredUpper());var first=centered.edge().supports().piers().get(0);
            var row=centered.ribbon().station(first.station());
            h.assertTrue(Math.hypot(first.soffit().x()-row.center().x(),first.soffit().z()-row.center().z())<1e-6,
                    "planner chose an eccentric column before checking a nearby centered station");
            h.assertTrue(Math.abs(first.station()-12)>1,"fixture did not require a real along-road seat search");
            var offset=store.graph.segment(site.offsetUpper());var piers=offset.edge().supports().piers();
            h.assertTrue(piers.stream().anyMatch(p->Math.abs(p.capOffset())>1),"parallel lower lanes did not require a genuine refuge offset");
            for(var pier:piers){
                var station=offset.ribbon().station(pier.station());
                var cap=pier.parts().stream().filter(p->Math.abs(p.width()-2.1)<1e-9&&Math.abs(p.height()-.8)<1e-9).findFirst().orElseThrow();
                var midpoint=cap.a().mix(cap.b(),.5);
                h.assertTrue(Math.hypot(midpoint.x()-station.center().x(),midpoint.z()-station.center().z())<1e-6,
                        "refuge shaft dragged the entire cap away from the bridge axis");
                h.assertTrue(pier.reach()+1e-7>=Math.abs(pier.capOffset())+1.125,"offset cap failed to cover the full column head");
            }
            for(var upper:List.of(centered,offset)){
                var lower=store.spatial.query(upper.start().position().x()-40,upper.start().position().z()-40,
                        upper.end().position().x()+40,upper.end().position().z()+40).stream()
                        .filter(g->g.segment().edge().profile().id().equals("pier_slow_road")).toList();
                h.assertTrue(!lower.isEmpty()&&lower.stream().anyMatch(g->g.segment().edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE)),
                        "real pedestrian/cycle road was omitted from the bearing fixture");
                for(var pier:upper.edge().supports().piers())for(var part:pier.parts())for(var face:part.collision())
                    for(var road:lower)for(var deck:road.decks())h.assertTrue(RoadEnvelope.check(face.asPier(),deck)==null,"column or cap entered a real motor/cycle/walk clearance");
                var saved=GraphStorage.readSegment(GraphStorage.writeSegment(upper));
                h.assertTrue(saved.edge().supports().equals(upper.edge().supports()),"offset bearing/cap lost its geometry in NBT");
            }
            System.out.println("NATIVE_BEARING_AXIS_WORLD centeredStation=true offsetRefuge=true capCentered=true slowBandsProtected=true persistedCapOffset=true");
            h.succeed();
        }finally{NativeDrawingPierFixture.release(player,site.heldChunks());}
    }
    private static void assertDrawing(GameTestHelper h,List<RoadGraph.Segment> roads,NativeDrawingPierFixture.Site site){
        h.assertTrue(!roads.isEmpty()&&roads.stream().allMatch(s->s!=null&&s.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY
                &&s.edge().laneConnector()&&s.edge().form()==null),"ordinary drawing changed road class, lost its connection role, or became DrawnAccess");
        var nodes=roads.stream().flatMap(s->java.util.stream.Stream.of(s.start(),s.end())).filter(n->n.socket()!=null).distinct().toList();
        h.assertTrue(nodes.size()==2&&nodes.stream().anyMatch(n->n.position().distance(site.drawingA())<1e-6)
                &&nodes.stream().anyMatch(n->n.position().distance(site.drawingB())<1e-6),"authoritative lane sockets no longer match the two picked world coordinates");
    }
    private static boolean collides(List<BridgePiers.Pier> piers,List<RoadGraph.Segment> roads){
        for(var road:roads)for(var pier:piers)for(var part:pier.parts())if(Math.abs(part.width()-1.5)<1e-9)
            for(var face:part.collision())for(var deck:RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5))if(RoadEnvelope.check(face.asPier(),deck)!=null)return true;
        return false;
    }
    private static Map<RoadFixtures.Part,Integer> parts(List<RoadGraph.Segment> roads){
        var result=new HashMap<RoadFixtures.Part,Integer>();for(var road:roads)for(var pier:road.edge().supports().piers())
            for(var part:pier.parts())result.merge(part,1,Integer::sum);return result;
    }
    private static void history(ServerPlayer player,GraphStorage store,boolean undo){
        var change=store.history.pending(player.getUUID(),undo);
        EditorServer.applyChange(player,store,store.graph.revision(),change,EditorServer.validateChange(player,store,change));
        store.history.applied(player.getUUID(),undo);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(player.serverLevel());
    }
    private static ServerPlayer player(GameTestHelper h,String name,int dx,int dz){
        var level=h.getLevel();var at=h.absolutePos(BlockPos.ZERO).offset(dx,0,dz);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),name));player.setGameMode(GameType.CREATIVE);
        player.moveTo(at.getX(),level.getMinBuildHeight()+26,at.getZ());return player;
    }
    private NativeDrawingPierWorldTests(){}
}
