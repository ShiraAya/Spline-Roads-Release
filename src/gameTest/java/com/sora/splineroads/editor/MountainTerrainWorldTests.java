package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Physical mountain, short canyon and oblique terrain fixtures; no flat-world classification substitute. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class MountainTerrainWorldTests {
    private static final CrossSection PROFILE=new CrossSection("mountain_terrain",1,List.of(
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of()).withLighting(StreetLights.Config.OFF);

    @GameTest(template="flat_plot",batch="mountain_ridge",timeoutTicks=1200)
    public static void shortCoveredMountainKeepsOverburdenAndUndoesExactly(GameTestHelper h){
        var f=new Fixture(h,0);
        f.terrain(68,12,34,(x,z)->x>=24&&x<36?32:4);
        var marker=f.pos(30,20,0);f.level.setBlock(marker,Blocks.GOLD_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        var raw=f.road(60,RoadGraph.Structure.AUTO);
        var change=EditorServer.planStructures(f.level,f.store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(raw)));
        var road=change.after().get(0);
        for(double at:new double[]{27,30,33})h.assertTrue(road.edge().excavation().spans().stream().anyMatch(s->s.from()<=at&&s.to()>at&&s.roof()&&s.clearance()==6),
                "a short fully covered mountain was normalized to an open shaft");
        var geometry=EditorServer.validateChange(f.player,f.store,change);change=TerrainEdits.prepare(f.player,f.store,change,geometry);
        h.assertTrue(change.deltas().stream().noneMatch(d->d.pos().equals(marker)),"tunnel preview excavates the mountain above its roof");
        h.assertTrue(f.level.getBlockState(marker).is(Blocks.GOLD_BLOCK),"preview wrote to the mountain");
        final var prepared=change;
        f.roundTrip(prepared,geometry,()->{
            h.assertTrue(f.level.getBlockState(marker).is(Blocks.GOLD_BLOCK),"building a bore removed intact mountain overburden");
            h.assertTrue(com.sora.splineroads.RoadCollisionBlocks.terrain(f.level,f.pos(30,2,0)).getCollisionShape(f.level,f.pos(30,2,0)).isEmpty(),"the bore cavity was not cleared");
            h.assertTrue(!f.store.spatial.collisionShapes(f.level,new AABB(f.x+30.1,f.y+6.4,f.z+.1,f.x+30.8,f.y+6.8,f.z+.8)).isEmpty(),"the preserved tunnel lacks real roof collision");
        });
        h.assertTrue(f.level.getBlockState(marker).is(Blocks.GOLD_BLOCK),"undo changed the untouched mountain marker");
        System.out.println("MOUNTAIN_RIDGE_WORLD covered_length=12 overburden=32 bore_only=true roof_collision=true exact_undo=true");h.succeed();
    }

    @GameTest(template="flat_plot",batch="mountain_side_bore",timeoutTicks=1800)
    public static void partlyExposedMountainStaysCoveredAcrossConstructionSeam(GameTestHelper h){
        var f=new Fixture(h,5);
        // One side is open to the valley. The other carries a real 32 m mountain;
        // neither the outer lining nor the full road section is covered.
        f.terrain(80,14,34,(x,z)->z<=1?32:0);
        var markers=List.of(f.pos(30,20,-2),f.pos(63,20,-2),f.pos(65,20,-2));
        for(var p:markers)f.level.setBlock(p,Blocks.GOLD_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        var pieces=RoadJunctions.workSections(f.road(72,RoadGraph.Structure.AUTO),64,false);
        h.assertTrue(pieces.size()==2,"mountainside fixture must use the editor's 64 m work sections");
        var change=EditorServer.planStructures(f.level,f.store,new EditHistory.Change(UUID.randomUUID(),List.of(),pieces));
        for(double at:new double[]{30.5,63.5,64.5,70.5}){
            double x=f.x+.25+at;
            var road=change.after().stream().filter(r->x>=r.start().position().x()-1e-7&&x<r.end().position().x()+1e-7).findFirst().orElseThrow();
            double meter=x-road.start().position().x();
            h.assertTrue(road.edge().excavation().spans().stream().anyMatch(span->span.from()<=meter&&span.to()>meter&&span.roof()&&span.clearance()==6),
                    "an exposed shoulder turned the mountain into a deep open shaft");
        }
        var geometry=EditorServer.validateChange(f.player,f.store,change);change=TerrainEdits.prepare(f.player,f.store,change,geometry);
        h.assertTrue(change.deltas().stream().noneMatch(d->d.pos().getY()>=f.y+10),"mountainside excavation escaped the real crown into overburden");
        f.roundTrip(change,geometry,()->{
            for(var p:markers)h.assertTrue(f.level.getBlockState(p).is(Blocks.GOLD_BLOCK),"the bore removed a mountain marker across the work seam");
            for(int x:new int[]{30,63,65})h.assertTrue(com.sora.splineroads.RoadCollisionBlocks.terrain(f.level,f.pos(x,2,-2)).getCollisionShape(f.level,f.pos(x,2,-2)).isEmpty(),"the mountain bore remains blocked");
        });
        System.out.println("MOUNTAIN_SIDE_WORLD exposed_shoulder=true work_seam=64 bore_ceiling=6 overburden_preserved=true exact_undo=true");h.succeed();
    }

    @GameTest(template="flat_plot",batch="mountain_section",timeoutTicks=600)
    public static void offCentreRockRibIsSurveyedAcrossTheWholeRoad(GameTestHelper h){
        var f=new Fixture(h,1);
        f.terrain(30,12,26,(x,z)->z==1?24:0);
        var raw=f.road(24,RoadGraph.Structure.AUTO);
        var change=ExcavationSurvey.plan(f.level,f.store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(raw)));
        var spans=change.after().get(0).edge().excavation().spans();
        h.assertTrue(!spans.isEmpty()&&spans.stream().allMatch(s->!s.roof()&&s.left()==0&&s.right()==0&&s.clearance()>23),
                "three sparse road probes missed the narrow off-centre rock rib or invented an outer retaining wall");
        var geometry=EditorServer.validateChange(f.player,f.store,change);change=TerrainEdits.prepare(f.player,f.store,change,geometry);
        var obstruction=f.pos(12,18,1);
        h.assertTrue(change.deltas().stream().anyMatch(d->d.pos().equals(obstruction)&&d.after().block().isAir()),"full-width excavation omitted the real rock rib");
        h.assertTrue(f.level.getBlockState(obstruction).is(Blocks.STONE),"rock-rib survey wrote to the world");
        System.out.println("MOUNTAIN_SECTION_WORLD off_centre_rib=true full_cross_section=true preview_read_only=true");h.succeed();
    }

    @GameTest(template="flat_plot",batch="mountain_canyon",timeoutTicks=1200)
    public static void twoMetreCanyonAtWorkSeamKeepsPhysicalEdgeProtection(GameTestHelper h){
        var f=new Fixture(h,2);
        f.terrain(80,12,19,(x,z)->x>=63&&x<65?-12:16);
        var raw=f.road(72,RoadGraph.Structure.AUTO);var pieces=RoadJunctions.workSections(raw,64,false);
        h.assertTrue(pieces.size()==2,"canyon fixture must straddle the 64 m work seam");
        var change=EditorServer.planStructures(f.level,f.store,new EditHistory.Change(UUID.randomUUID(),List.of(),pieces));
        for(double at:new double[]{63.5,64.5})for(int side:new int[]{-1,1}){
            double x=f.x+.25+at;
            var road=change.after().stream().filter(s->x>=s.start().position().x()-1e-7&&x<s.end().position().x()+1e-7).findFirst().orElseThrow();
            double local=x-road.start().position().x();
            boolean wall=road.edge().excavation().spans().stream().anyMatch(s->s.from()<=local&&s.to()>local&&(s.roof()||(side<0?s.left():s.right())>=1.2));
            h.assertTrue(wall||road.edge().supports().raised(local,side),"short canyon was discarded as an unprotected ground pocket at the work seam");
        }
        var geometry=EditorServer.validateChange(f.player,f.store,change);change=TerrainEdits.prepare(f.player,f.store,change,geometry);
        f.roundTrip(change,geometry,()->{
            for(double at:new double[]{63.5,64.5})for(int side:new int[]{-1,1}){
                double x=f.x+.25+at,z=f.z+.25+side*PROFILE.width()/2;
                h.assertTrue(!f.store.spatial.collisionShapes(f.level,new AABB(x-.12,f.y+.55,z-.55,x+.12,f.y+1.45,z+.55)).isEmpty(),
                        "short canyon edge protection has no physical wall/guardrail collision");
            }
        });
        System.out.println("MOUNTAIN_CANYON_WORLD gap=2 work_seam=64 both_edges_protected=true actual_collision=true exact_undo=true");h.succeed();
    }

    @GameTest(template="flat_plot",batch="mountain_boundary",timeoutTicks=1200)
    public static void obliqueBoundaryClosesVoxelCornersAndUsesTheNearestBank(GameTestHelper h){
        var f=new Fixture(h,3);
        f.terrain(36,26,5,(x,z)->0);
        var curve=RoadCurve.line(new Point3(f.x+.17,f.y+1.25,f.z+.29),new Point3(f.x+24.37,f.y+1.25,f.z+11.93));
        var profile=new CrossSection("corner_boundary",1,List.of(new CrossSection.Band("f",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of()).withLighting(StreetLights.Config.OFF);
        var a=new RoadGraph.Node(UUID.randomUUID(),curve.start());var b=new RoadGraph.Node(UUID.randomUUID(),curve.end());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),f.player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
        var geometry=SpatialRoads.Geometry.of(road);f.store.graph.insert(f.store.graph.revision(),road);f.store.spatial.add(geometry);
        var pig=EntityType.PIG.create(f.level);int probes=0;
        try{
            var mesh=WorldBoundary.compute(f.level,geometry,List.of(),1);Point3 landing=null;
            for(double at=.5;at<road.ribbon().length()-.5;at+=.137){
                var station=road.ribbon().station(at);
                for(int side:new int[]{-1,1}){
                    var edge=station.at(side*2);double nx=side*station.rightX(),nz=side*station.rightZ();double reach=exit(edge,nx,nz);
                    if(reach<.03)continue;
                    for(double fraction:new double[]{.1,.5,.9}){
                        var point=new Point3(edge.x()+nx*reach*fraction,f.y,edge.z()+nz*reach*fraction);
                        var cell=new Footprint.Cell((int)Math.floor(point.x()),(int)Math.floor(point.z()));
                        h.assertTrue(mesh.cells().getOrDefault(cell,List.of()).stream().anyMatch(d->coversAbove(d,point,f.y-1e-6)),"real grass boundary leaves an uncovered voxel-corner triangle");probes++;
                    }
                    if(landing==null&&reach>.95)landing=new Point3(edge.x()+nx*.75,f.y+3,edge.z()+nz*.75);
                }
            }
            h.assertTrue(landing!=null,"boundary collision fixture has no off-road landing point");
            pig.setPos(landing.x(),landing.y(),landing.z());var bounds=pig.getBoundingBox();
            h.assertTrue(geometry.decks().stream().noneMatch(d->d.heights(bounds.minX,bounds.minZ,bounds.maxX,bounds.maxZ)!=null),"boundary collision probe overlaps the road instead of only its terrain skirt");
            pig.move(MoverType.SELF,new Vec3(0,-5,0));
            h.assertTrue(pig.onGround()&&pig.getY()>f.y+.05,"entity fell through the terrain skirt to the lower native ground");
        }finally{pig.discard();f.store.graph.remove(f.store.graph.revision(),road.edge().id(),f.player.getUUID());f.store.spatial.remove(road.edge().id());}
        var bank=new Fixture(h,4);bank.terrain(20,12,4,(x,z)->z<3?-2:z==3?-1:1);
        var path=RoadRibbon.of(RoadCurve.line(new Point3(bank.x+.25,bank.y,bank.z+.25),new Point3(bank.x+12.25,bank.y,bank.z+.25)));
        var off=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        var nearest=WorldBoundary.compute(bank.level,path,profile,RoadGraph.Structure.AUTO,off,BoundaryMesh.Policy.AUTO,List.of(),1,RoadCut.Layout.NONE);
        h.assertTrue(!nearest.faces().isEmpty(),"nearest real terrace lost its connection");
        for(var face:nearest.faces())for(var point:List.of(face.a(),face.b(),face.c()))h.assertTrue(point.z()<=bank.z+3+1e-6,"terrain boundary crossed the nearby bank to reach a distant high block");
        System.out.println("MOUNTAIN_BOUNDARY_WORLD voxel_corner_probes="+probes+" live_entity_collision=true nearest_terrace=true");h.succeed();
    }

    private interface Height {int at(int x,int z);}
    private static final class Fixture {
        final GameTestHelper helper;final ServerLevel level;final GraphStorage store;final ServerPlayer player;final int x,y,z;
        Fixture(GameTestHelper helper,int index){
            this.helper=helper;level=helper.getLevel();store=GraphStorage.in(level);
            var origin=helper.absolutePos(BlockPos.ZERO).offset(48000+index*180,0,-46000);x=origin.getX();z=origin.getZ();y=level.getMinBuildHeight()+24;
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRMountain"+index));player.setGameMode(GameType.CREATIVE);player.moveTo(x+32,y+4,z);
            for(int cx=(x-16)>>4;cx<=(x+96)>>4;cx++)for(int cz=(z-32)>>4;cz<=(z+32)>>4;cz++)level.getChunk(cx,cz);
        }
        BlockPos pos(int dx,int dy,int dz){return new BlockPos(x+dx,y+dy,z+dz);}
        void terrain(int length,int halfWidth,int ceiling,Height height){
            for(int dx=-6;dx<=length;dx++)for(int dz=-halfWidth;dz<=halfWidth;dz++){
                int top=height.at(dx,dz);
                for(int dy=-14;dy<=ceiling;dy++)level.setBlock(pos(dx,dy,dz),dy<top?(dy==top-1?Blocks.GRASS_BLOCK:Blocks.STONE).defaultBlockState():Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
            }
        }
        RoadGraph.Segment road(double length,RoadGraph.Structure structure){
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+.25,y+.25,z+.25));var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(length,0,0)));
            var curve=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),PROFILE,5,structure));
        }
        void roundTrip(EditHistory.Change change,List<SpatialRoads.Geometry> geometry,Runnable inspect){
            var raw=new HashMap<BlockPos,TerrainEdits.State>();var ownership=new HashMap<>(store.terrain);
            for(var delta:change.deltas())raw.put(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));
            for(var g:geometry)for(var cell:g.cells())for(int dy=-2;dy<=2;dy++){
                var p=new BlockPos(cell.x(),y+dy,cell.z());raw.putIfAbsent(p,TerrainEdits.State.raw(level,p));
            }
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);
            try{inspect.run();}finally{EditorServer.applyRoadHistory(player,store,store.history.pending(player.getUUID(),true),true);}
            for(var entry:raw.entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"mountain/canyon undo did not restore exact raw blocks at "+entry.getKey());
            helper.assertTrue(change.after().stream().noneMatch(s->store.graph.segment(s.edge().id())!=null)&&store.terrain.equals(ownership),"mountain/canyon undo left road geometry or terrain ownership");
        }
    }
    /** An exact vertical point ray keeps the corner probe narrower than a finite footprint box. */
    private static boolean coversAbove(RoadEnvelope.Deck deck,Point3 point,double minimum){
        double top=Math.max(deck.a().y(),Math.max(deck.b().y(),deck.c().y()))+1;
        double distance=deck.ray(new Point3(point.x(),top,point.z()),new Point3(0,-1,0));
        return Double.isFinite(distance)&&top-distance>minimum;
    }
    private static double exit(Point3 edge,double nx,double nz){
        int x=(int)Math.floor(edge.x()+nx*1e-7),z=(int)Math.floor(edge.z()+nz*1e-7);
        return Math.min(nx>0?(x+1-edge.x())/nx:nx<0?(x-edge.x())/nx:Double.POSITIVE_INFINITY,
                nz>0?(z+1-edge.z())/nz:nz<0?(z-edge.z())/nz:Double.POSITIVE_INFINITY);
    }
    private MountainTerrainWorldTests(){}
}
