package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadGraph;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/**
 * One confirmed template is a graph transaction. Its ordered inspection receipts
 * remain the saved history. The worker, live ticket window and validation state
 * are disposable, including across a pause, disconnect or process restart.
 */
final class InterchangeConstruction implements AutoCloseable {
    private static final int MAX_IN_FLIGHT=96;
    private final long revision;
    private final boolean forward;
    private final EditHistory.Change change;
    private final List<SpatialRoads.Geometry> reuse;
    private final long start=System.nanoTime();
    private long loaded,validated;
    private BakedRoadDecks.InterchangeBake bake;
    private final Long2ObjectOpenHashMap<TerrainEdits.State> reads=new Long2ObjectOpenHashMap<>();

    // A growing plant elsewhere in one of a thousand watched chunks must not
    // restart an entire installation. Retain the exact inputs of a fresh
    // survey, including air, not just the cells scheduled for replacement.
    private TerrainEdits.State observe(ServerLevel level,BlockPos pos){
        var actual=TerrainEdits.State.at(level,pos);
        var prior=reads.putIfAbsent(pos.asLong(),actual);
        if(prior!=null&&!actual.equals(prior))throw new BakedRoadDecks.Stale();
        return actual;
    }
    private void verifySurvey(ServerLevel level,TerrainEdits.Preparation survey){
        if(ContinuousCollision.current(level,survey.terrainSnapshot))return;
        var at=new BlockPos.MutableBlockPos();
        for(var it=reads.long2ObjectEntrySet().fastIterator();it.hasNext();){
            var input=it.next();at.set(input.getLongKey());
            if(!level.hasChunkAt(at)||!TerrainEdits.State.at(level,at).equals(input.getValue()))throw new BakedRoadDecks.Stale();
        }
    }

    static boolean applies(ConstructionJobs.Job job) {
        if(!job.stagedEdit() || job.editRequest==null || !"interchange".equals(job.editRequest.getString("Op"))
                || job.steps.size()<2 || job.steps.size()!=job.sections.size()) return false;
        // Resume old partially committed saves from their existing section cursor.
        return switch(job.phase) {
            case BUILD -> job.applied==0;
            case ROLLBACK -> !job.undoBySection&&job.applied==job.steps.size();
            default -> false;
        };
    }

    /** Omit owners internal to the cut-over. An unrelated road may share several
     * work pieces, or the same block via several pieces. Count that receipt once. */
    static EditHistory.Change merge(UUID id,List<EditHistory.Change> steps) {
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var old=new HashMap<UUID,List<TerrainEdits.Delta>>();
        var next=new HashMap<UUID,List<TerrainEdits.Delta>>();
        var internal=new HashSet<UUID>();
        for(var step:steps){
            // A transfer dependency can revise the same host in several
            // receipts. Commit its original and final values exactly once.
            for(var road:step.before()){
                var key=road.edge().id();
                if(internal.add(key)){
                    before.put(key,road);
                    var prior=step.previous().entries().get(key);
                    if(prior!=null)old.put(key,prior);
                }else if(!road.equals(after.get(key)))
                    throw new IllegalStateException("立交施工记录与相邻道路不一致，请重新预览");
                after.remove(key);next.remove(key);
            }
            for(var road:step.after()){
                var key=road.edge().id();internal.add(key);
                if(after.putIfAbsent(key,road)!=null)
                    throw new IllegalStateException("立交施工记录包含重复路段，请重新预览");
                var current=step.next().entries().get(key);
                if(current!=null)next.put(key,current);
            }
        }
        var other=new HashMap<UUID,Set<TerrainEdits.Delta>>();
        for(var step:steps)step.shared().entries().forEach((owner,deltas)->{
            if(!internal.contains(owner))other.computeIfAbsent(owner,k->new LinkedHashSet<>()).addAll(deltas);
        });
        var shared=new HashMap<UUID,List<TerrainEdits.Delta>>();
        other.forEach((owner,deltas)->shared.put(owner,List.copyOf(deltas)));
        return new EditHistory.Change(id,List.copyOf(before.values()),List.copyOf(after.values()),new TerrainEdits.Ownership(old),
                new TerrainEdits.Ownership(next),new TerrainEdits.Ownership(shared));
    }

    // Several segments can encounter the same external owner in a different
    // order. Compare its exact cells independently of the other owners.
    static boolean sameOwners(TerrainEdits.Ownership planned,TerrainEdits.Ownership actual){
        if(!planned.entries().keySet().equals(actual.entries().keySet()))return false;
        for(var owner:planned.entries().entrySet()){
            var received=actual.entries().get(owner.getKey());
            if(received.size()!=owner.getValue().size()||
                    !new HashSet<>(received).equals(new HashSet<>(owner.getValue())))return false;
        }
        return true;
    }

    InterchangeConstruction(ServerLevel level,GraphStorage store,ConstructionJobs.Job job) {
        revision=store.graph.revision();
        forward=job.phase==ConstructionJobs.Phase.BUILD;
        var planned=merge(job.id,job.steps);
        change=forward?planned:planned.reverse();
        var geometry=new LinkedHashMap<UUID,SpatialRoads.Geometry>();
        if(forward && revision==job.revision){
            int index=0;for(var step:job.steps){
                var inspected=job.terrainSnapshots.get(step.id());
                if(inspected==null||inspected.graphRevision()!=revision+index++){
                    geometry.clear();break;
                }
                for(var removed:step.before())geometry.remove(removed.edge().id());
                for(var g:inspected.geometry())geometry.put(g.segment().edge().id(),g);
            }
        }
        reuse=forward&&geometry.size()==change.after().size()
                &&geometry.values().stream().map(SpatialRoads.Geometry::segment).toList().equals(change.after())
                ?List.copyOf(geometry.values()):null;
        var border=level.getWorldBorder();
        job.needed=reuse==null ? ConstructionJobs.chunks(border,change.before(),change.after())
                : ConstructionJobs.preparedChunks(border,store,change,reuse);
        for(var ledger:List.of(change.previous(),change.next()))for(var entries:ledger.entries().values())
            for(var delta:entries)job.needed.add(new ChunkPos(delta.pos()).toLong());
        if(reuse!=null)bake=new BakedRoadDecks.InterchangeBake(store,change,reuse);
    }

    private boolean ready(ServerLevel level,ConstructionJobs.Job job){
        var chunks=level.getChunkSource();
        int waiting=0;
        job.readyChunks=0;
        for(long key:job.held){
            if(chunks.getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))==null)waiting++;
            else job.readyChunks++;
        }
        int budget=Math.min(MAX_IN_FLIGHT-waiting,job.speed.requests*16);
        for(long key:job.needed){
            if(job.held.contains(key))continue;
            if(budget<=0)break;
            if(!BuildWorkload.intersectsBorder(level.getWorldBorder(),key))throw new IllegalArgumentException("道路占用范围超出世界边界");
            var pos=new ChunkPos(key);
            chunks.addRegionTicket(ConstructionJobs.TICKET,pos,0,job.id);job.held.add(key);
            if(chunks.getChunkNow(pos.x,pos.z)==null)budget--;
            else job.readyChunks++;
        }
        return job.readyChunks==job.needed.size();
    }

    /** No world or graph mutations until every exact receipt has passed. */
    boolean advance(ServerLevel level,GraphStorage store,ServerPlayer player,ConstructionJobs.Job job){
        if(store.graph.revision()!=revision)throw new BakedRoadDecks.Stale();
        if(loaded==0){
            if(!ready(level,job))return false;
            job.dropSurvey(level);
            loaded=System.nanoTime();job.visited.addAll(job.needed);
            if(!forward&&!change.after().isEmpty()){
                // Undoing a replacement restores the original approaches. If a
                // player has edited the new terrain, release one road at a time
                // so removalReplay can preserve those edits, then check each
                // restored approach against the retained blocks as usual.
                var owned=change.previous().with(change.shared()).positions();
                for(var delta:owned.values())if(!TerrainEdits.State.at(level,delta.pos()).equals(delta.after())){
                    job.undoBySection=true;
                    job.release(level);
                    return false;
                }
            }
        }
        var geometry=reuse;
        if(geometry==null){
            if(job.validation==null)job.validation=new EditorServer.ChangeValidation(player,store,change,null);
            if(!job.validation.advance())return false;
            geometry=job.validation.result();
            if(bake==null)bake=new BakedRoadDecks.InterchangeBake(store,change,geometry);
        }
        boolean removal=!forward&&change.after().isEmpty();
        if(validated==0){
            // Unloading a chunk invalidates its inspection version. Recheck all
            // columns in one final topology, including unchanged shared terrain.
            boolean current=reuse!=null&&job.terrainSnapshots.values().stream()
                    .allMatch(snapshot->ContinuousCollision.current(level,snapshot.chunks()));
            if(!removal && (!current||job.terrainPlan!=null)){
                if(job.terrainPlan==null){
                    job.terrainPlan=new TerrainEdits.Preparation(player,store,change,geometry,
                            pos->observe(level,pos),change.after());
                }
                if(!job.terrainPlan.advance())return false;
                var live=job.terrainPlan.result();
                if(!change.previous().equals(live.previous())||!change.next().equals(live.next())||
                        !sameOwners(change.shared(),live.shared())){
                    if ((!forward || job.historyRecorded) && job.terrainPlan.retryHistoricalFootings()) return false;
                    throw new IllegalStateException("方块或所有权在预览后变化；请重新预览立交");
                }
            }
            validated=System.nanoTime();
        }
        if(!bake.ready())return false;
        if(job.terrainPlan!=null){
            verifySurvey(level,job.terrainPlan);
            if(forward)ExcavationSurvey.verify(level,store,change);
        }else if(reuse!=null&&!job.terrainSnapshots.values().stream()
                .allMatch(snapshot->ContinuousCollision.current(level,snapshot.chunks()))){
            validated=0;return false;
        }
        for(var g:geometry)EditorServer.checkArea(player,g);
        if(forward)job.requireCreationAllowed(store.graph);
        var live=removal?TerrainEdits.removalReplay(player,store,change):change;
        long bakeStart=System.nanoTime();
        var prepared=bake.resolve(player,store,live);
        long writeStart=System.nanoTime();
        EditorServer.applyChange(player,store,revision,live,geometry,prepared,true);
        job.retainedBlocks.addAll(live.retained());
        if(reuse!=null)job.validationReuses+=job.steps.size();
        job.bakedWorkNanos+=prepared.workNanos();job.writes+=prepared.edits().size();
        if(Boolean.getBoolean("sr.interchangeTiming"))
            com.mojang.logging.LogUtils.getLogger().info("SR interchange {} forward={} sections={} chunks={} writes={} loadedMs={} validationMs={} rasterMs={} resolveMs={} applyMs={}",
                    job.id,forward,job.steps.size(),job.needed.size(),prepared.edits().size(),(loaded-start)/1000000,
                    (validated-loaded)/1000000,prepared.workNanos()/1000000,(writeStart-bakeStart)/1000000,
                    (System.nanoTime()-writeStart)/1000000);
        return true;
    }
    void missing(){loaded=0;}
    @Override public void close(){if(bake!=null)bake.close();}
}
