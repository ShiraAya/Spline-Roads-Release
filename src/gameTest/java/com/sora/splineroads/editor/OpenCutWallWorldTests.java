package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class OpenCutWallWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void hillsideWallsKeepMountainClearanceAndNaturalUpperFace(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,0,0)).offset(17300,0,-22700);
        int x=origin.getX(),z=origin.getZ(),y=level.getMinBuildHeight()+70;
        var brush=new BlockPos.MutableBlockPos();
        for(int cx=(x-16)>>4;cx<=(x+40)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)level.getChunk(cx,cz);
        for(int dx=-5;dx<=31;dx++)for(int dz=-12;dz<=12;dz++){
            int height=dz<0?32:2;
            for(int dy=-2;dy<height;dy++)level.setBlock(brush.set(x+dx,y+dy,z+dz),Blocks.STONE.defaultBlockState(),2);
        }
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"OpenCutWallTest"));
        player.moveTo(x+.5,y,z+.5);var store=GraphStorage.in(level);
        var road=JunctionWorldTests.street(player.getUUID(),x+.5,y,z+.5,x+24.5,y,z+.5);
        var plan=EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road));
        var built=plan.change().after().get(0);var spans=built.edge().excavation().spans();
        h.assertTrue(!spans.isEmpty()&&spans.stream().noneMatch(RoadCut.Span::roof),"a one-sided mountain must remain an open cut");
        h.assertTrue(spans.stream().allMatch(s->s.left()<=8&&s.right()<=8),"a mountain must not create full-height concrete walls");
        h.assertTrue(spans.stream().allMatch(s->s.clearance()>=32),"the wall limit must not shorten open-cut clearance");
        var changes=plan.change().next().positions();
        var obstacle=new BlockPos(x+12,y+20,z-2);var upperBank=new BlockPos(x+12,y+20,z-9);
        h.assertTrue(changes.containsKey(obstacle)&&changes.get(obstacle).after().block().isAir(),"upper terrain inside the road must still be cleared");
        h.assertTrue(!changes.containsKey(upperBank)&&level.getBlockState(upperBank).is(Blocks.STONE),"upper natural mountain outside the wall must be preserved");
        var lowered=SpatialRoads.Geometry.of(built).fixtures().stream().filter(p->p.lining()!=null).toList();
        h.assertTrue(lowered.stream().flatMap(p->p.top().stream()).allMatch(p->p.y()<=y+8+1e-7),"generated wall and collision geometry must use the bounded height");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void insideMountainDoesNotRaiseAnUnburiedRoadEdge(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,0,0)).offset(17400,0,-22700);
        int x=origin.getX(),z=origin.getZ(),y=level.getMinBuildHeight()+70;
        for(int cx=(x-16)>>4;cx<=(x+40)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)level.getChunk(cx,cz);
        var brush=new BlockPos.MutableBlockPos();
        for(int dx=-2;dx<=26;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<28;dy++)
            level.setBlock(brush.set(x+dx,y+dy,z+dz),Blocks.STONE.defaultBlockState(),2);
        var road=JunctionWorldTests.street(UUID.randomUUID(),x+.5,y,z+.5,x+24.5,y,z+.5);
        var change=ExcavationSurvey.plan(level,GraphStorage.in(level),new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));
        var spans=change.after().get(0).edge().excavation().spans();
        h.assertTrue(!spans.isEmpty()&&spans.stream().allMatch(s->!s.roof()&&s.left()==0&&s.right()==0&&s.clearance()>=28),
                "soil inside the road controls clearance, but must not fabricate walls on unburied outer edges");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=300)
    public static void structureRefreshRemovesLegacyHighCollisionAndRestoresSoil(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(0,0,0)).offset(17500,0,-22700);
        int x=origin.getX(),z=origin.getZ(),y=level.getMinBuildHeight()+70;
        for(int cx=(x-16)>>4;cx<=(x+40)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)level.getChunk(cx,cz);
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"CutRefreshTest"));
        player.moveTo(x+.5,y,z+.5);var store=GraphStorage.in(level);
        var raw=JunctionWorldTests.street(player.getUUID(),x+.5,y,z+.5,x+24.5,y,z+.5);
        var old=new RoadGraph.Segment(raw.start(),raw.end(),raw.edge().withExcavation(
                new RoadCut.Layout(true,List.of(new RoadCut.Span(0,24,32.5,32.5,0,false)))));
        var refreshed=new RoadGraph.Segment(raw.start(),raw.end(),raw.edge().withExcavation(
                new RoadCut.Layout(true,List.of(new RoadCut.Span(0,24,32.5,8,0,false)))));
        var outside=old.ribbon().station(8).at(-old.edge().profile().width()/2-1.4);
        var upper=new net.minecraft.world.phys.AABB(outside.x()-.05,y+20,outside.z()-.05,
                outside.x()+.05,y+20.5,outside.z()+.05);
        var restored=BlockPos.containing(outside.x()+5,y+20,outside.z());
        level.setBlock(restored,Blocks.AIR.defaultBlockState(),2);
        store.graph.insert(store.graph.revision(),old);store.spatial.install(old);
        store.terrain.put(old.edge().id(),List.of(new TerrainEdits.Delta(restored,
                new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null),TerrainEdits.AIR)));
        // Retaining walls are dynamic fixture contacts. Only driving surfaces are baked into
        // native deck blocks, so exercise the actual collision index and its populated cache.
        h.assertTrue(level.getBlockState(BlockPos.containing(outside.x(),y+20,outside.z())).isAir(),
                "the upper wall fixture must be tested in actual air, without an artificial native deck block");
        h.assertTrue(!store.spatial.collisionShapes(level,upper).isEmpty(),
                "the saved tall wall must initially collide at its upper face");
        var before=SpatialRoads.Geometry.of(old);var after=SpatialRoads.Geometry.of(refreshed);
        var change=TerrainEdits.prepare(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(old),List.of(refreshed)),List.of(after));
        var updates=BakedRoadDecks.plan(player,store,change,List.of(before),List.of(after));
        h.assertTrue(updates.stream().anyMatch(d->d.pos().equals(restored)&&d.after().block().is(Blocks.STONE)),
                "rebuilding must restore old soil above the lower wall from the terrain receipt");
        EditorServer.applyChange(player,store,store.graph.revision(),change,List.of(after));EditorServer.checkpoint(player,change);
        h.assertTrue(store.spatial.collisionShapes(level,upper).isEmpty(),
                "the rebuilt wall must invalidate cached upper collision instead of leaving an invisible high wall");
        h.assertTrue(!store.spatial.collisionShapes(level,upper.move(0,-16,0)).isEmpty(),
                "the lower retaining wall must keep its collision after rebuilding");
        h.assertTrue(level.getBlockState(restored).is(Blocks.STONE),"the committed rebuild must restore the original upper soil");
        var undo=change.reverse();
        EditorServer.applyChange(player,store,store.graph.revision(),undo,List.of(before));EditorServer.checkpoint(player,undo);
        h.assertTrue(!store.spatial.collisionShapes(level,upper).isEmpty()&&level.getBlockState(restored).isAir(),
                "undo must restore both the original wall collision and its excavated terrain");
        var remove=TerrainEdits.prepare(player,store,new EditHistory.Change(UUID.randomUUID(),List.of(old),List.of()),List.of());
        EditorServer.applyChange(player,store,store.graph.revision(),remove,List.of());EditorServer.checkpoint(player,remove);
        h.succeed();
    }
    private OpenCutWallWorldTests(){}
}
