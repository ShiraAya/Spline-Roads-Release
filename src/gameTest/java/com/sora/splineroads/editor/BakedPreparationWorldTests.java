package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** The prepared native deck is exact, read-only, bounded and invalidated by raw block-entity changes. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class BakedPreparationWorldTests {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_baked_preparation_test",UUID::compareTo);
    private enum Mode { SLICES, TERRAIN, DECK_NBT }
    @GameTest(template="flat_plot",batch="baked_preparation_slices",timeoutTicks=200000)
    public static void preparedSlicesMatchExactRasterAndUndoRawWorld(GameTestHelper helper){new Scenario(helper,Mode.SLICES).begin();}
    @GameTest(template="flat_plot",batch="baked_preparation_terrain",timeoutTicks=200000)
    public static void changedTerrainRejectsPreparedCommitWithoutWriting(GameTestHelper helper){new Scenario(helper,Mode.TERRAIN).begin();}
    @GameTest(template="flat_plot",batch="baked_preparation_nbt",timeoutTicks=200000)
    public static void changedNoOpDeckEntityRejectsPreparedCommit(GameTestHelper helper){new Scenario(helper,Mode.DECK_NBT).begin();}

    private static final class Scenario {
        final GameTestHelper helper;final Mode mode;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        // Headless GameTest ticks are accelerated; worker and disk futures advance in real time.
        long deadline;
        final Set<Long> held=new HashSet<>();final Map<BlockPos,TerrainEdits.State> patched=new HashMap<>();
        final Map<UUID,List<TerrainEdits.Delta>> originalOwnership;
        BakedRoadDecks.Preparation preparation;BakedRoadDecks.Prepared prepared;
        RoadGraph.Segment road;EditHistory.Change change;List<SpatialRoads.Geometry> geometry;List<TerrainEdits.Delta> reference;
        BlockPos changedAt;long revision;int stage,ticks,advances,largestSlice;boolean intermediate,finished;
        Scenario(GameTestHelper helper,Mode mode){
            this.helper=helper;this.mode=mode;level=helper.getLevel();store=GraphStorage.in(level);
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRBaked"+mode));player.setGameMode(GameType.CREATIVE);
            originalOwnership=new HashMap<>(store.terrain);
        }
        void begin(){helper.onEachTick(this::tick);}
        void tick(){
            if(finished)return;
            try{
                if(ticks++==0)deadline=System.nanoTime()+120_000_000_000L;
                if(System.nanoTime()>=deadline)throw new AssertionError("native deck preparation exceeded 120 s at "+stage+" for "+mode+", ticks="+ticks);
                switch(stage){
                    case 0 -> setup();
                    case 1 -> advancePreparation();
                    case 2 -> consume();
                    case 3 -> undo();
                    case 4 -> checkUndo();
                }
            }catch(Throwable failure){
                try{release();}catch(Throwable cleanup){failure.addSuppressed(cleanup);}
                failure.printStackTrace();helper.fail(failure.toString());
            }
        }
        void setup(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            var origin=helper.absolutePos(BlockPos.ZERO).offset(41000+mode.ordinal()*600,0,43000);
            var base=new Point3(origin.getX()+.2,level.getMinBuildHeight()+4.25,origin.getZ()+.3);
            player.moveTo(base.x()+36,base.y()+8,base.z()+12);
            var profile=new CrossSection("baked_preparation",1,List.of(new CrossSection.Band("lane",CrossSection.Kind.MOTOR,
                    CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of()).withLighting(StreetLights.Config.OFF);
            var a=new RoadGraph.Node(UUID.randomUUID(),base);var b=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(74.6,0,26.8)));
            var curve=new RoadCurve(a.position(),base.add(new Point3(20,0,-15.1)),base.add(new Point3(53,0,45)),b.position());
            road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
            for(long chunk:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var pos=new ChunkPos(ChunkPos.getX(chunk)+dx,ChunkPos.getZ(chunk)+dz);
                if(held.add(pos.toLong())){level.getChunk(pos.x,pos.z);level.getChunkSource().addRegionTicket(TICKET,pos,1,player.getUUID());}
            }
            change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
            geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            revision=store.graph.revision();
            reference=BakedRoadDecks.plan(player,store,change,List.of(),geometry);
            helper.assertTrue(reference.size()>128,"raster fixture must require several raw-world slices");
            if(mode==Mode.DECK_NBT){
                var nativeCell=reference.stream().filter(d->d.after().block().is(RoadCollisionBlocks.SHAPED.get())&&d.after().data()!=null)
                        .filter(d->change.deltas().stream().noneMatch(t->t.pos().equals(d.pos()))).findFirst().orElseThrow();
                changedAt=nativeCell.pos();patched.put(changedAt,TerrainEdits.State.raw(level,changedAt));
                nativeCell.after().install(level,changedAt);
                reference=BakedRoadDecks.plan(player,store,change,List.of(),geometry);
                helper.assertTrue(reference.stream().noneMatch(d->d.pos().equals(changedAt)),"native no-op fixture still schedules a write to its shaped deck");
            }
            preparation=new BakedRoadDecks.Preparation(player,store,change,List.of(),geometry);stage=1;
        }
        void advancePreparation(){
            helper.assertTrue(store.graph.revision()==revision&&store.graph.segment(road.edge().id())==null,"background preparation published part of its road");
            int previous=preparation.progress();boolean ready=preparation.advance();advances++;
            int processed=preparation.progress()-previous;largestSlice=Math.max(largestSlice,processed);
            helper.assertTrue(processed>=0&&processed<=64,"one preparation advance exceeded its raw-world column budget");
            if(!ready){intermediate|=preparation.progress()>0;return;}
            prepared=preparation.result();
            helper.assertTrue(intermediate&&prepared.observed().size()>128&&advances>2,"native deck preparation did not yield between raw-world slices");
            helper.assertTrue(byPosition(prepared.edits()).equals(byPosition(reference)),"sliced native deck differs from the exact synchronous raster");
            for(var entry:prepared.observed().entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"read-only preparation changed a raw block or block entity");
            helper.assertTrue(prepared.graphRevision()==revision,"prepared native deck lost its source graph revision");
            stage=2;
        }
        void consume(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            if(mode==Mode.SLICES){
                EditorServer.applyChange(player,store,revision,change,geometry,prepared);
                store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);
                helper.assertTrue(store.graph.revision()==revision+1&&store.graph.segment(road.edge().id())!=null,"prepared deck did not commit exactly one complete road");
                for(var edit:prepared.edits())helper.assertTrue(TerrainEdits.State.raw(level,edit.pos()).equals(edit.after()),"prepared commit wrote a different native collision block or entity");
                stage=3;return;
            }
            if(mode==Mode.TERRAIN){
                changedAt=prepared.edits().stream().filter(d->d.before().block().isAir()&&RoadCollisionBlocks.isDeck(d.after().block()))
                        .filter(d->change.deltas().stream().noneMatch(t->t.pos().equals(d.pos()))).map(TerrainEdits.Delta::pos).findFirst().orElseThrow();
                patched.put(changedAt,TerrainEdits.State.raw(level,changedAt));
                new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null).install(level,changedAt);
            }else{
                helper.assertTrue(prepared.observed().containsKey(changedAt)&&prepared.edits().stream().noneMatch(d->d.pos().equals(changedAt)),"prepared no-op column was omitted from its stale-data guard");
                var before=TerrainEdits.State.raw(level,changedAt);var tag=Objects.requireNonNull(before.data()).copy();var boxes=tag.getIntArray("Boxes");
                helper.assertTrue(boxes.length>=6&&boxes[4]>boxes[1],"missing native collision boxes in block entity");
                boxes[4]--;tag.putIntArray("Boxes",boxes);
                var entity=Objects.requireNonNull(level.getBlockEntity(changedAt));entity.load(tag);entity.setChanged();
                var now=TerrainEdits.State.raw(level,changedAt);
                helper.assertTrue(now.block().equals(before.block())&&!now.equals(before),"deck invalidation fixture changed the block state instead of only its Boxes NBT");
                helper.assertTrue(ContinuousCollision.current(level,prepared.terrainSnapshot()),"deck entity fixture unexpectedly changed a chunk version instead of exercising the raw NBT guard");
            }
            var changed=TerrainEdits.State.raw(level,changedAt);boolean refused=false;
            try{EditorServer.applyChange(player,store,revision,change,geometry,prepared);}
            catch(BakedRoadDecks.Stale expected){refused=true;}
            helper.assertTrue(refused,"stale native deck preparation was accepted after "+mode);
            helper.assertTrue(store.graph.revision()==revision&&store.graph.segment(road.edge().id())==null&&store.terrain.equals(originalOwnership),"stale native-deck commit partially modified the graph or terrain ownership");
            for(var entry:prepared.observed().entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getKey().equals(changedAt)?changed:entry.getValue()),"rejected native-deck commit overwrote a raw world column");
            System.out.println("BAKED_PREPARATION_STALE kind="+mode+" observations="+prepared.observed().size()+" rawEntityGuard="+(mode==Mode.DECK_NBT)+" noWorldWrite=true");
            succeed();
        }
        void undo(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            var pending=store.history.pending(player.getUUID(),true);
            helper.assertTrue(pending.id().equals(change.id()),"prepared road did not create one undo entry");
            EditorServer.applyRoadHistory(player,store,pending,true);stage=4;
        }
        void checkUndo(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            helper.assertTrue(store.graph.segment(road.edge().id())==null&&store.terrain.equals(originalOwnership),"undo retained the prepared road or terrain ownership");
            for(var entry:prepared.observed().entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"undo did not restore exact raw block/entity state at "+entry.getKey());
            System.out.println("BAKED_PREPARATION_SLICES observations="+prepared.observed().size()+" writes="+prepared.edits().size()+" advances="+advances+" largestSlice="+largestSlice+" exactRaster=true rawUndo=true");
            succeed();
        }
        void succeed(){release();helper.succeed();}
        void release(){
            if(finished)return;finished=true;if(preparation!=null)preparation.close();
            for(var entry:patched.entrySet())entry.getValue().install(level,entry.getKey());
            for(long chunk:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(chunk),1,player.getUUID());held.clear();
        }
    }
    private static Map<BlockPos,TerrainEdits.Delta> byPosition(List<TerrainEdits.Delta> values){
        var result=new HashMap<BlockPos,TerrainEdits.Delta>();for(var value:values)if(result.put(value.pos(),value)!=null)throw new AssertionError("duplicate raster position");return result;
    }
    private BakedPreparationWorldTests(){}
}
