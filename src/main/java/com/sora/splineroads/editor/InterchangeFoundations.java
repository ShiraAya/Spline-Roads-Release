package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.state.BlockState;

/** Reconcile only the footings undercut by this template's own later earthwork.
 * The ordinary commit checks still reject stale previews and outside edits. */
final class InterchangeFoundations {
    private InterchangeFoundations(){}

    private static double width(BridgePiers.Pier pier){
        return pier.shared()!=null||pier.rightFloor()!=null?2.15:pier.single()?1.5:1.9;
    }
    private static boolean undercut(ServerLevel level,Map<BlockPos,BlockState> end,BridgePiers.Pier pier,Point3 foot){
        if(Math.abs(foot.y()-Math.rint(foot.y()))>1e-7)return false;
        int y=(int)Math.round(foot.y())-1;
        for(var cell:BridgeFoundations.foundationCells(foot,width(pier),pier.rightX(),pier.rightZ())){
            var pos=new BlockPos(cell.x(),y,cell.z());
            var state=end.get(pos);
            if(state!=null&&!state.isFaceSturdy(level,pos,Direction.UP))return true;
        }
        return false;
    }

    static EditHistory.Change settle(ServerLevel level,GraphStorage store,EditHistory.Change change,
                                     List<SpatialRoads.Geometry> geometry){
        var end=new HashMap<BlockPos,BlockState>();
        for(var delta:change.deltas())end.put(delta.pos(),delta.after().block());
        if(end.isEmpty())return change;
        var affected=new LinkedHashMap<UUID,Set<BridgePiers.Pier>>();
        for(var road:change.after())for(var pier:road.edge().supports().piers())
            if(pier.foundations().stream().anyMatch(p->undercut(level,end,pier,p)))
                affected.computeIfAbsent(road.edge().id(),k->new HashSet<>()).add(pier);
        if(affected.isEmpty())return change;
        Function<BlockPos,BlockState> blocks=pos->{
            var planned=end.get(pos);
            if(planned!=null)return planned;
            if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
            return RoadCollisionBlocks.terrain(level,pos);
        };
        var removed=change.before().stream().map(s->store.spatial.get(s.edge().id())).filter(Objects::nonNull).toList();
        var roads=new ArrayList<RoadGraph.Segment>(change.after());
        var added=new ArrayList<RoadEnvelope.Deck>();
        // Use the final mouths, nearby unchanged roads, and actual lower pavement.
        // A solid block under a driving lane is not a legal place for a column.
        try(var world=BakedRoadDecks.finalSurfaces(store,removed,geometry)){
            for(int i=0;i<roads.size();i++){
                var road=roads.get(i);var edge=road.edge();var hit=affected.get(edge.id());
                if(hit==null)continue;
                var g=world.get(edge.id());var layout=edge.supports();
                var seats=new ArrayList<RoadEnvelope.Deck>();var obstacles=new ArrayList<RoadEnvelope.Deck>();
                var ids=new HashSet<UUID>();var hubs=new HashSet<RoadJunctions.Hub>();
                for(long key:g.chunks())ids.addAll(world.in(key));
                for(var id:ids){
                    var other=world.get(id);
                    var decks=BridgeFoundations.seatingDecks(world.solid(id),other.segment());
                    seats.addAll(decks);
                    if(!id.equals(edge.id()))obstacles.addAll(decks);
                    obstacles.addAll(other.fittings());world.gatherHubs(other,hubs);
                }
                for(var hub:hubs)obstacles.addAll(hub.deck());
                var index=new DeckClipIndex(seats);
                var kept=new ArrayList<BridgePiers.Pier>();
                for(var pier:layout.piers()){
                    if(!hit.contains(pier)){kept.add(pier);continue;}
                    var result=lower(level,end,blocks,pier,index);
                    String reason="no-bearing";
                    if(result==pier){kept.add(pier);continue;}
                    if(result!=null){
                        var own=BridgePiers.parts(pier,edge,g.decks()).stream().flatMap(p->p.collision().stream())
                                .map(RoadEnvelope.Deck::asPier).collect(java.util.stream.Collectors.toSet());
                        var others=new ArrayList<>(obstacles);others.removeAll(own);others.addAll(added);
                        var parts=BridgePiers.parts(result,edge,g.decks());
                        if(BridgeFoundations.fitsParts(level,blocks,parts,new DeckClipIndex(others),edge.terrainWork(),
                                s->!s.hasBlockEntity()&&!(s.getBlock() instanceof com.sora.splineroads.ParkingFloor)
                                        &&!com.sora.splineroads.HandPaving.isStop(s))){
                            kept.add(result);reason="extended";
                            for(var part:parts)for(var face:part.collision())added.add(face.asPier());
                        }else{result=null;reason="obstructed";}
                    }
                    if(Boolean.getBoolean("sr.interchangeTiming"))
                        com.mojang.logging.LogUtils.getLogger().info("SR footing station={} top={} previous={} final={} cause={}",
                                pier.station(),pier.soffit(),pier.foundations(),result==null?"omitted":result.foundations(),reason);
                }
                if(!kept.equals(layout.piers())){
                    var next=new BridgePiers.Layout(layout.resolved(),kept,layout.spans(),layout.offset(),layout.runLength());
                    roads.set(i,new RoadGraph.Segment(road.start(),road.end(),edge.withSupports(next)));
                }
            }
        }
        return roads.equals(change.after())?change:new EditHistory.Change(change.id(),change.before(),roads,
                change.previous(),change.next(),change.shared());
    }

    /** Each leg keeps its own lateral station. A frame is one pier, so a missing
     * bearing cannot leave an isolated cap, plate or partial collision shape. */
    private static BridgePiers.Pier lower(ServerLevel level,Map<BlockPos,BlockState> end,Function<BlockPos,BlockState> blocks,
                                          BridgePiers.Pier pier,DeckClipIndex seats){
        var feet=pier.foundations();var floors=new double[feet.size()];boolean changed=false;
        for(int i=0;i<feet.size();i++){
            var foot=feet.get(i);floors[i]=foot.y();
            if(!undercut(level,end,pier,foot))continue;
            var head=foot.add(new Point3(0,1,0));
            double seat=BridgePiers.seatHeight(head,width(pier),seats,pier.rightX(),pier.rightZ());
            if(Double.isFinite(seat)&&Math.abs(seat-foot.y())<1e-7)continue;
            double floor=BridgeFoundations.foundation(level,blocks,foot,width(pier),seats,pier.rightX(),pier.rightZ());
            // A shelf in one column may hide a cavity above a deeper common bed.
            // Only this in-place repair searches below the first uneven surface.
            if(!Double.isFinite(floor)){
                var cells=BridgeFoundations.foundationCells(foot,width(pier),pier.rightX(),pier.rightZ());
                scan: for(int y=(int)Math.round(foot.y())-2;y>=level.getMinBuildHeight();y--){
                    for(var cell:cells){
                        var pos=new BlockPos(cell.x(),y,cell.z());
                        if(!level.getWorldBorder().isWithinBounds(pos))return null;
                        if(!blocks.apply(pos).isFaceSturdy(level,pos,Direction.UP))continue scan;
                    }
                    floor=y+1;break;
                }
            }
            if(!Double.isFinite(floor)||floor>=foot.y())return null;
            floors[i]=floor;changed=true;
        }
        if(!changed)return pier;
        var frame=pier.shared();
        if(frame!=null)frame=new BridgePiers.SharedFrame(frame.leftRamp(),frame.rightRamp(),frame.left(),frame.right(),
                floors[1],floors[2],frame.beamTop());
        return new BridgePiers.Pier(pier.station(),pier.soffit(),floors[0],pier.rightX(),pier.rightZ(),pier.reach(),
                pier.single(),pier.rightFloor()==null?null:floors[1],pier.capOffset(),frame);
    }

    /** Run while the last section is still current. A missing chunk simply
     * yields to the ordinary ticket queue, with no partial receipt changes. */
    static EditHistory.Change finish(ServerPlayer player,GraphStorage store,ConstructionJobs.Job job,EditHistory.Change last){
        var steps=new ArrayList<>(job.steps);steps.add(last);
        if(steps.stream().anyMatch(s->s.before().isEmpty()&&s.after().isEmpty()))return last;
        var change=InterchangeConstruction.merge(job.id,steps);
        var geometry=new LinkedHashMap<UUID,SpatialRoads.Geometry>();
        var writer=new HashMap<UUID,UUID>();
        for(var step:steps){
            var snapshot=job.terrainSnapshots.get(step.id());
            for(var road:step.before())geometry.remove(road.edge().id());
            for(var road:step.after()){
                var id=road.edge().id();writer.put(id,step.id());
                var g=snapshot==null?job.shadow.spatial.get(id):snapshot.geometry().stream()
                        .filter(piece->piece.segment().edge().id().equals(id)).findFirst().orElse(null);
                geometry.put(id,g==null?SpatialRoads.Geometry.of(road):g);
            }
        }
        var level=player.serverLevel();
        var settled=settle(level,store,change,List.copyOf(geometry.values()));
        if(settled==change)return last;

        // Lowering one shaft can add a second owner for a cell a later ramp
        // cuts. Conversely an omitted foot must not retain its obsolete cuts.
        // Survey only the changed pieces, then replay ownership in receipt order.
        var revised=new HashMap<UUID,SpatialRoads.Geometry>();
        var cuts=new HashMap<UUID,List<TerrainEdits.Delta>>();
        var original=new TerrainEdits.Ownership(store.terrain).positions();
        var natural=TerrainEdits.originalView(store.terrain,settled.before(),original,pos->{
            if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
            return TerrainEdits.State.at(level,pos);
        });
        for(int i=0;i<settled.after().size();i++){
            var road=settled.after().get(i);if(road==change.after().get(i))continue;
            var id=road.edge().id();var g=geometry.get(id).withSupports(road);
            var deltas=TerrainEdits.plan(player,g,natural);
            revised.put(id,g);cuts.put(id,deltas);
        }
        var owners=new HashMap<>(store.terrain);
        var snapshots=new HashMap<UUID,ConstructionJobs.PlannedTerrain>();
        for(int i=0;i<steps.size();i++){
            var step=steps.get(i);
            var after=new ArrayList<>(step.after());
            var ledger=new HashMap<>(step.next().entries());
            var snapshot=job.terrainSnapshots.get(step.id());
            for(int k=0;k<after.size();k++){
                var id=after.get(k).edge().id();
                if(!revised.containsKey(id)||!step.id().equals(writer.get(id)))continue;
                after.set(k,revised.get(id).segment());
                if(cuts.get(id).isEmpty())ledger.remove(id);else ledger.put(id,cuts.get(id));
                if(snapshot!=null){
                    var mesh=snapshot.geometry().stream().map(g->revised.getOrDefault(g.segment().edge().id(),g)).toList();
                    snapshots.put(step.id(),new ConstructionJobs.PlannedTerrain(snapshot.graphRevision(),snapshot.chunks(),mesh,null));
                }
            }
            var next=new TerrainEdits.Ownership(ledger);
            var shared=TerrainEdits.shared(owners,step.before(),step.previous().positions(),next);
            steps.set(i,new EditHistory.Change(step.id(),step.before(),after,step.previous(),next,shared));
            for(var road:step.before())owners.remove(road.edge().id());
            owners.putAll(ledger);
        }
        job.terrainSnapshots.putAll(snapshots);
        for(int i=0;i<job.steps.size();i++)job.steps.set(i,steps.get(i));
        return steps.get(steps.size()-1);
    }
}
