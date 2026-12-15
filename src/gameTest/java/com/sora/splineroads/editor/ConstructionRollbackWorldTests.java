package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.gametest.framework.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Chunk invalidation restarts an unapplied undo, without changing its historical receipts. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class ConstructionRollbackWorldTests {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_rollback_world_test",UUID::compareTo);
    @GameTest(template="flat_plot",batch="rollback_unrelated_change",timeoutTicks=200000)
    public static void unrelatedChunkChangeRestartsUndoAndPreservesEveryStep(GameTestHelper helper){
        new Scenario(helper,false).begin();
    }
    @GameTest(template="flat_plot",batch="rollback_owned_change",timeoutTicks=200000)
    public static void changedOwnedDeltaStillRejectsRestartedUndoWithoutWriting(GameTestHelper helper){
        new Scenario(helper,true).begin();
    }

    @GameTest(template="flat_plot",batch="construction_partial_recovery",timeoutTicks=200000)
    public static void failedPartialBuildCanUndoAcrossReloadWithoutOverwritingExternalBlocks(GameTestHelper helper){
        new Recovery(helper,false).begin();
    }
    @GameTest(template="flat_plot",batch="construction_history_direction",timeoutTicks=200000)
    public static void pausedRedoCanRetryAndReverseOnlyItsCommittedPrefix(GameTestHelper helper){
        new Recovery(helper,true).begin();
    }

    /** Runs the actual queued planning, build, history controls and persisted cursor. */
    private static final class Recovery {
        final GameTestHelper h;final boolean history;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        final List<RoadGraph.Segment> roads=new ArrayList<>();final List<BlockPos> stones=new ArrayList<>();
        final Map<BlockPos,TerrainEdits.State> original=new HashMap<>();final Set<Long> held=new HashSet<>();
        final Map<UUID,List<TerrainEdits.Delta>> ownership;
        ConstructionJobs.Job job;List<EditHistory.Change> receipt;int stage,ticks;long deadline;boolean finished,harnessPause;
        Recovery(GameTestHelper h,boolean history){
            this.h=h;this.history=history;level=h.getLevel();store=GraphStorage.in(level);ownership=new HashMap<>(store.terrain);
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),history?"SRRedoRecovery":"SRBuildRecovery"));player.setGameMode(GameType.CREATIVE);
        }
        void begin(){h.onEachTick(this::tick);}
        void tick(){
            if(finished)return;
            // Only this driver advances the fake player's registered task. The live
            // queue correctly treats an unregistered FakePlayer as disconnected;
            // suppress that independent tick without hiding a real job error.
            if(harnessPause){job.paused=false;harnessPause=false;}
            try{
                if(ticks++==0)deadline=System.nanoTime()+150_000_000_000L;
                h.assertTrue(System.nanoTime()<deadline,"recovery exceeded 150s at stage "+stage+" / "+(job==null?"setup":job.message));
                switch(stage){
                    case 0 -> setup();
                    case 1 -> plan();
                    case 2 -> initialBuild();
                    case 3 -> interruptUndo();
                    case 4 -> finishReversedBuild();
                    case 5 -> finishFullUndo();
                    case 6 -> interruptRedo();
                    case 7 -> awaitConflict();
                    case 8 -> awaitRetryConflict();
                    case 9 -> recoverRollback();
                    case 10 -> finishRecovery();
                }
            }catch(Throwable error){error.printStackTrace();release();h.fail(error.toString());}
            finally{if(!finished&&job!=null&&job.active()&&!job.paused){job.paused=true;harnessPause=true;}}
        }
        void setup(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            var origin=h.absolutePos(BlockPos.ZERO).offset(history?66800:66200,0,-53200);
            double y=level.getMinBuildHeight()+8.25;player.moveTo(origin.getX()+10,y+8,origin.getZ());
            var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(origin.getX()+.25,y,origin.getZ()+.25));
            var end=new RoadGraph.Node(UUID.randomUUID(),start.position().add(new Point3(72,0,0)));var line=RoadCurve.line(start.position(),end.position());
            var full=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),line.out(),line.in(),profile(4),5,RoadGraph.Structure.GROUND));
            roads.addAll(RoadJunctions.workSections(full,24,false));
            h.assertTrue(roads.size()==3,"recovery fixture needs three connected work sections");
            for(var road:roads){
                var a=road.start();
                for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    var chunk=new ChunkPos(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
                    if(held.add(chunk.toLong())){level.getChunk(chunk.x,chunk.z);level.getChunkSource().addRegionTicket(TICKET,chunk,1,player.getUUID());}
                }
                for(int x=-2;x<=27;x++)for(int z=-4;z<=4;z++)patch(BlockPos.containing(a.position().x()+x,y-1,a.position().z()+z),Blocks.STONE.defaultBlockState());
                var stone=BlockPos.containing(a.position().x()+12,y+1,a.position().z());stones.add(stone);patch(stone,Blocks.STONE.defaultBlockState());
            }
            var request=new CompoundTag();request.putUUID("DraftId",UUID.randomUUID());
            job=store.jobs.enqueueDraft(player,store,roads,request,new CompoundTag());stage=1;
        }
        void advance(){ConstructionJobs.advance(level,store,player,job);}
        void plan(){
            advance();h.assertTrue(!job.paused,"queue planning paused: "+job.message);
            if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
            h.assertTrue(job.steps.size()==3,"recovery must retain three connected committed work sections");
            receipt=List.copyOf(job.steps);command("build");stage=2;
        }
        void initialBuild(){
            advance();h.assertTrue(!job.paused,"initial build paused: "+job.message);
            if(history){
                if(job.phase!=ConstructionJobs.Phase.DONE)return;
                h.assertTrue(job.historyRecorded,"completed queue has no undo transaction");
                store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=3;
            }else if(job.applied==2){
                patch(stones.get(2),Blocks.GOLD_BLOCK.defaultBlockState());
                patch(stones.get(0),Blocks.DIAMOND_BLOCK.defaultBlockState());stage=7;
            }
        }
        void interruptUndo(){
            advance();h.assertTrue(!job.paused,"undo paused before reversing direction: "+job.message);
            if(job.applied!=1)return;
            h.assertTrue(store.jobs.historyBusy(player,store,false,new CompoundTag()),"redo did not reach the active undo job");
            h.assertTrue(job.phase==ConstructionJobs.Phase.BUILD&&job.applied==1,"reversing undo lost its committed cursor");stage=4;
        }
        void finishReversedBuild(){
            advance();h.assertTrue(!job.paused,"redo of reversed undo failed: "+job.message);
            if(job.phase!=ConstructionJobs.Phase.DONE)return;
            h.assertTrue(job.applied==3&&job.steps.equals(receipt),"reverse direction replaced or skipped historical receipts");
            store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=5;
        }
        void finishFullUndo(){
            advance();h.assertTrue(!job.paused,"full undo failed: "+job.message);
            if(job.phase!=ConstructionJobs.Phase.CANCELLED)return;
            store.jobs.replay(player,store,job.id,false,new CompoundTag());stage=6;
        }
        void interruptRedo(){
            advance();h.assertTrue(!job.paused,"redo paused before external update: "+job.message);
            if(job.applied!=1)return;
            patch(stones.get(1),Blocks.GOLD_BLOCK.defaultBlockState());stage=7;
        }
        void awaitConflict(){
            advance();if(!job.paused)return;
            h.assertTrue(job.applied==(history?1:2),"failed work consumed an uncommitted section");
            h.assertTrue(level.getBlockState(stones.get(history?1:2)).is(Blocks.GOLD_BLOCK),"failed build overwrote the changed block");
            if(history){
                h.assertTrue(store.jobs.historyBusy(player,store,false,new CompoundTag())&&!job.paused,"same-direction redo was swallowed instead of retried");stage=8;
            }else{
                h.assertTrue(!store.jobs.historyBusy(player,store,true,new CompoundTag()),"new build was incorrectly treated as recorded redo");
                h.assertTrue(store.jobs.undoUnfinished(player,store,new CompoundTag()),"undo could not reach the partially committed build");stage=9;
            }
        }
        void awaitRetryConflict(){
            advance();if(!job.paused)return;
            h.assertTrue(job.applied==1&&level.getBlockState(stones.get(1)).is(Blocks.GOLD_BLOCK),"retry changed the cursor or external block");
            h.assertTrue(store.jobs.historyBusy(player,store,true,new CompoundTag()),"undo was swallowed by a paused redo");
            h.assertTrue(job.phase==ConstructionJobs.Phase.ROLLBACK&&!job.paused&&job.applied==1,"undo did not reverse exactly the committed redo prefix");stage=9;
        }
        void recoverRollback(){
            advance();h.assertTrue(!job.paused,"recovery rollback paused: "+job.message);
            if(!history&&job.applied==1){
                var saved=store.jobs.save();job.release(level);store.jobs.read(saved);
                var request=new CompoundTag();request.putString("Op","list");request.putUUID("JobId",job.id);
                job=store.jobs.command(player,store,request,new CompoundTag());
                h.assertTrue(job.phase==ConstructionJobs.Phase.ROLLBACK&&job.applied==1,"reload lost the in-progress rollback cursor");stage=10;
            }else if(history&&job.phase==ConstructionJobs.Phase.CANCELLED)stage=10;
        }
        void finishRecovery(){
            if(job.phase!=ConstructionJobs.Phase.CANCELLED){advance();h.assertTrue(!job.paused,"resumed rollback paused: "+job.message);return;}
            h.assertTrue(job.applied==0&&job.steps.equals(receipt),"recovery failed to retain the complete original transaction");
            h.assertTrue(roads.stream().allMatch(r->store.graph.segment(r.edge().id())==null)&&store.terrain.equals(ownership),"rollback left roads or owned terrain");
            h.assertTrue(level.getBlockState(stones.get(history?1:2)).is(Blocks.GOLD_BLOCK),"rollback changed the failed unbuilt section");
            if(!history){
                h.assertTrue(level.getBlockState(stones.get(0)).is(Blocks.DIAMOND_BLOCK)&&job.retainedBlocks.equals(Set.of(stones.get(0))),"rollback overwrote a post-build edit or lost its retained count");
                var saved=store.jobs.save();var matching=saved.stream().map(t->(CompoundTag)t).filter(t->t.getUUID("Id").equals(job.id)).findFirst().orElseThrow();
                h.assertTrue(matching.getLongArray("RetainedBlocks").length==1,"save dropped retained external modifications");
            }
            h.assertTrue(!store.jobs.historyBusy(player,store,true,new CompoundTag()),"completed recovery still blocks undo");
            System.out.println("CONSTRUCTION_RECOVERY_WORLD mode="+(history?"REDO_DIRECTION":"PARTIAL_BUILD")+" connected_work_sections=3 exact_cursor=true same_direction_retry="+history+" opposite_direction=true reload="+!history+" external_blocks_preserved=true");
            release();h.succeed();
        }
        void command(String op){var request=new CompoundTag();request.putString("Op",op);request.putUUID("JobId",job.id);store.jobs.command(player,store,request,new CompoundTag());}
        void patch(BlockPos at,net.minecraft.world.level.block.state.BlockState state){original.putIfAbsent(at,TerrainEdits.State.raw(level,at));new TerrainEdits.State(state,null).install(level,at);}
        void release(){
            if(finished)return;finished=true;if(job!=null)job.release(level);
            for(var entry:original.entrySet())entry.getValue().install(level,entry.getKey());
            for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),1,player.getUUID());held.clear();
        }
    }

    private static final class Scenario {
        final GameTestHelper helper;final boolean conflict;final ServerLevel level;final GraphStorage store;final ServerPlayer player;
        final Set<Long> held=new HashSet<>();
        final Map<BlockPos,TerrainEdits.State> patched=new HashMap<>(),initialRaw=new HashMap<>(),beforeUndo=new HashMap<>();
        final Map<UUID,List<TerrainEdits.Delta>> initialOwnership;
        final List<RoadGraph.Segment> narrow=new ArrayList<>(),wide=new ArrayList<>();
        final List<EditHistory.Change> installs=new ArrayList<>(),edits=new ArrayList<>();
        Map<UUID,List<TerrainEdits.Delta>> narrowOwnership,wideOwnership;
        Map<BlockPos,TerrainEdits.State> attemptRaw;
        ConstructionJobs.Job job;
        TerrainEdits.Preparation firstTerrain;
        EditorServer.ChangeValidation firstValidation;
        BlockPos unrelated,owned;
        List<EditHistory.Change> savedSteps;
        long deadline,revision,writes;int stage,ticks,cleanup;
        boolean finished,reprepared,ownedChanged;

        Scenario(GameTestHelper helper,boolean conflict){
            this.helper=helper;this.conflict=conflict;level=helper.getLevel();store=GraphStorage.in(level);
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),conflict?"SRUndoOwned":"SRUndoOther"));
            player.setGameMode(GameType.CREATIVE);initialOwnership=new HashMap<>(store.terrain);
        }
        void begin(){helper.onEachTick(this::tick);}
        void tick(){
            if(finished)return;
            try{
                if(ticks++==0)deadline=System.nanoTime()+120_000_000_000L;
                helper.assertTrue(System.nanoTime()<deadline,"queued rollback exceeded 120 s at stage "+stage+" / "+(job==null?"setup":job.message));
                switch(stage){
                    case 0 -> setup();
                    case 1,2 -> installNarrow(stage-1);
                    case 3,4 -> installWide(stage-3);
                    case 5 -> startUndo();
                    case 6 -> invalidateFirstSurvey();
                    case 7 -> awaitDiscard();
                    case 8 -> observeReplacementSurvey();
                    case 9 -> finishAttempt();
                    case 10 -> finishRecoveredUndo();
                    case 11 -> cleanupRoads();
                }
            }catch(Throwable failure){
                try{release();}catch(Throwable cleanupFailure){failure.addSuppressed(cleanupFailure);}
                failure.printStackTrace();helper.fail(failure.toString());
            }
        }
        void setup(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            var origin=helper.absolutePos(BlockPos.ZERO).offset(conflict?64800:64200,0,-52800);
            var base=new Point3(origin.getX()+.25,level.getMinBuildHeight()+7.25,origin.getZ()+.25);
            player.moveTo(base.x()+48,base.y()+8,base.z());
            for(int i=0;i<2;i++){
                var a=new RoadGraph.Node(UUID.randomUUID(),base.add(new Point3(0,0,i*48)));
                var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(96,0,0)));
                var curve=RoadCurve.line(a.position(),b.position());
                var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile(4),5,RoadGraph.Structure.GROUND));
                var wider=new RoadGraph.Segment(a,b,road.edge().withProfile(profile(6)));narrow.add(road);wide.add(wider);
                var g=SpatialRoads.Geometry.of(wider);
                for(long key:g.chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    var chunk=new ChunkPos(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
                    if(held.add(chunk.toLong())){level.getChunk(chunk.x,chunk.z);level.getChunkSource().addRegionTicket(TICKET,chunk,1,player.getUUID());}
                }
                var middle=road.ribbon().station(40).center();
                patch(BlockPos.containing(middle.x(),middle.y()+1,middle.z()),new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null));
                patch(BlockPos.containing(middle.x(),middle.y()+1,middle.z()+2.9),new TerrainEdits.State(Blocks.STONE.defaultBlockState(),null));
            }
            stage=1;
        }
        void installNarrow(int index){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            installs.add(commit(new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(narrow.get(index))),false));
            if(index==1)narrowOwnership=new HashMap<>(store.terrain);
            stage++;
        }
        void installWide(int index){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            edits.add(commit(new EditHistory.Change(UUID.randomUUID(),List.of(narrow.get(index)),List.of(wide.get(index))),true));stage++;
        }
        EditHistory.Change commit(EditHistory.Change change,boolean rememberUndo){
            var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            var removed=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();
            var raw=BakedRoadDecks.plan(player,store,change,removed,geometry);
            for(var delta:raw){initialRaw.putIfAbsent(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));if(rememberUndo)beforeUndo.putIfAbsent(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));}
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);return change;
        }
        void startUndo(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            var last=edits.get(1);
            owned=last.deltas().stream().filter(d->d.before().block().is(Blocks.STONE)&&d.after().block().isAir()).map(TerrainEdits.Delta::pos).findFirst().orElseThrow();
            unrelated=new BlockPos((owned.getX()>>4)*16+14,owned.getY()+20,(owned.getZ()>>4)*16+14);
            helper.assertTrue(edits.stream().flatMap(e->e.deltas().stream()).noneMatch(d->d.pos().equals(unrelated)),"unrelated fixture is part of a historical terrain delta");
            patched.putIfAbsent(unrelated,TerrainEdits.State.raw(level,unrelated));beforeUndo.put(unrelated,TerrainEdits.State.raw(level,unrelated));
            // Recreate the saved applied queue from real committed edits; drive the
            // same rollback engine used by completed-history undo and cancellation.
            job=new ConstructionJobs.Job(UUID.randomUUID(),player.getUUID(),wide,store.graph.revision());
            job.steps.addAll(edits);job.applied=edits.size();job.phase=ConstructionJobs.Phase.ROLLBACK;job.historyRecorded=true;
            job.writes=edits.stream().mapToLong(e->e.deltas().size()).sum();savedSteps=List.copyOf(job.steps);
            revision=store.graph.revision();writes=job.writes;wideOwnership=new HashMap<>(store.terrain);
            attemptRaw=new HashMap<>();for(var pos:beforeUndo.keySet())attemptRaw.put(pos,TerrainEdits.State.raw(level,pos));
            helper.assertTrue(SpatialRoads.Geometry.of(narrow.get(1)).cells().size()>128,"undo must yield inside one real terrain survey");stage=6;
        }
        void advance(){ConstructionJobs.advance(level,store,player,job);}
        void invalidateFirstSurvey(){
            advance();helper.assertTrue(!job.paused,"rollback paused before fixture invalidation: "+job.message);
            if(job.terrainPlan==null||job.terrainPlan.progress()==0||job.terrainPlan.planned()!=0)return;
            firstTerrain=job.terrainPlan;firstValidation=job.validation;
            long key=ChunkPos.asLong(unrelated.getX()>>4,unrelated.getZ()>>4);
            helper.assertTrue(firstTerrain.terrainSnapshot.containsKey(key),"unrelated block is outside the watched chunk set");
            patch(unrelated,new TerrainEdits.State(Blocks.GOLD_BLOCK.defaultBlockState(),null));
            helper.assertTrue(!ContinuousCollision.current(level,firstTerrain.terrainSnapshot),"actual unrelated block write did not invalidate the chunk snapshot");
            stage=7;
        }
        void awaitDiscard(){
            advance();helper.assertTrue(!job.paused,"an unrelated chunk change permanently paused undo: "+job.message);
            if(job.terrainPlan!=null)return;
            helper.assertTrue(job.validation==null&&job.bakedPlan==null&&job.needed==null&&job.held.isEmpty(),"stale rollback did not release every prepared survey and ticket");
            unchangedAttempt();stage=8;
        }
        void observeReplacementSurvey(){
            advance();helper.assertTrue(!job.paused,"fresh undo validation failed: "+job.message);
            if(job.validation!=null)helper.assertTrue(job.validation!=firstValidation,"rollback reused the stale geometry validation");
            if(job.terrainPlan==null||job.terrainPlan.progress()==0||job.terrainPlan.planned()!=0)return;
            helper.assertTrue(job.terrainPlan!=firstTerrain&&job.validation!=firstValidation,"rollback did not rebuild both complete preparations");
            helper.assertTrue(ContinuousCollision.current(level,job.terrainPlan.terrainSnapshot),"replacement preparation kept the old chunk version");
            reprepared=true;unchangedAttempt();
            if(conflict){
                helper.assertTrue(job.terrainPlan.change.previous().positions().containsKey(owned),"conflicting block is not owned by the exact reversed step");
                new TerrainEdits.State(Blocks.DIAMOND_BLOCK.defaultBlockState(),null).install(level,owned);ownedChanged=true;
                helper.assertTrue(!ContinuousCollision.current(level,job.terrainPlan.terrainSnapshot),"actual owned-block change did not invalidate the replacement snapshot");
            }
            stage=9;
        }
        void unchangedAttempt(){
            helper.assertTrue(job.phase==ConstructionJobs.Phase.ROLLBACK&&job.applied==2&&job.steps.equals(savedSteps)&&job.writes==writes,
                    "restarting a survey consumed, replaced or lost a historical step");
            helper.assertTrue(store.graph.revision()==revision&&store.terrain.equals(wideOwnership),"read-only rollback preparation changed topology or ownership");
            for(var entry:attemptRaw.entrySet()){
                var expected=entry.getKey().equals(unrelated)?new TerrainEdits.State(Blocks.GOLD_BLOCK.defaultBlockState(),null):ownedChanged&&entry.getKey().equals(owned)?new TerrainEdits.State(Blocks.DIAMOND_BLOCK.defaultBlockState(),null):entry.getValue();
                helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(expected),"rollback preparation wrote a raw world position: "+entry.getKey());
            }
        }
        void finishAttempt(){
            advance();
            if(conflict){
                if(!job.paused)return;
                helper.assertTrue(job.message.contains("外部修改"),"owned-delta rejection came from an unrelated error: "+job.message);
                helper.assertTrue(reprepared,"conflicting delta was never checked after a full preparation restart");unchangedAttempt();
                System.out.println("ROLLBACK_STALE_WORLD mode=OWNED_DELTA fullRevalidation=true stepsPreserved=2 exactOwnedChangeRejected=true noWorldWrites=true");
                // Restore only this test's deliberate conflict so normal rollback can clean up.
                attemptRaw.get(owned).install(level,owned);ownedChanged=false;job.paused=false;job.message="";stage=10;
            }else{
                helper.assertTrue(!job.paused,"fresh undo paused: "+job.message);
                if(job.phase!=ConstructionJobs.Phase.CANCELLED)return;
                verifyUndo();
                System.out.println("ROLLBACK_STALE_WORLD mode=UNRELATED_CHUNK fullRevalidation=true stepsRestored=2 unrelatedBlockPreserved=true exactRawUndo=true");stage=11;
            }
        }
        void finishRecoveredUndo(){
            advance();helper.assertTrue(!job.paused,"cleaning the deliberate owned-block conflict failed: "+job.message);
            if(job.phase==ConstructionJobs.Phase.CANCELLED){verifyUndo();stage=11;}
        }
        void verifyUndo(){
            helper.assertTrue(reprepared&&job.applied==0&&job.steps.equals(savedSteps),"restarted undo did not apply every original step exactly once");
            helper.assertTrue(narrow.stream().allMatch(r->r.equals(store.graph.segment(r.edge().id())))&&store.terrain.equals(narrowOwnership),"undo did not restore both original roads and their exact ownership");
            for(var entry:beforeUndo.entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getKey().equals(unrelated)?new TerrainEdits.State(Blocks.GOLD_BLOCK.defaultBlockState(),null):entry.getValue()),
                    "undo lost an unrelated edit or failed to restore its exact raw blocks at "+entry.getKey());
        }
        void cleanupRoads(){
            if(!TerrainJournal.advanceCheckpoint(level))return;
            if(cleanup<installs.size()){
                var reverse=installs.get(installs.size()-1-cleanup++).reverse();
                EditorServer.applyChange(player,store,store.graph.revision(),reverse,EditorServer.validateChange(player,store,reverse));EditorServer.checkpoint(player,reverse);return;
            }
            helper.assertTrue(store.terrain.equals(initialOwnership)&&narrow.stream().allMatch(r->store.graph.segment(r.edge().id())==null),"rollback test cleanup left terrain ownership or roads");
            for(var entry:initialRaw.entrySet())helper.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"rollback cleanup failed raw restoration at "+entry.getKey());
            release();helper.succeed();
        }
        void patch(BlockPos at,TerrainEdits.State state){patched.putIfAbsent(at,TerrainEdits.State.raw(level,at));state.install(level,at);}
        void release(){
            if(finished)return;finished=true;if(job!=null){job.release(level);job.paused=true;}
            for(var entry:patched.entrySet())entry.getValue().install(level,entry.getKey());
            for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),1,player.getUUID());held.clear();
        }
    }
    private static CrossSection profile(double width){
        return new CrossSection("rollback_world",1,List.of(new CrossSection.Band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,width,0,"splineroads:road/asphalt")),false,Map.of()).withLighting(StreetLights.Config.OFF);
    }
    private ConstructionRollbackWorldTests(){}
}
