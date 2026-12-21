package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/** Only native planting-soil and low hedge finishes may surround an SR
 * bearing. Keep the divider geometry unchanged. Neither a tree nor a user
 * block, lamp, barrier, sidewalk or planter wall is part of this exception. */
final class MetroSeats {
    private final Map<BlockPos,BridgePiers.Pier> candidates=new HashMap<>();
    private final Map<UUID,Set<RoadEnvelope.Deck>> trim=new HashMap<>();
    private final Set<BridgePiers.Pier> verified=new HashSet<>();
    MetroSeats(List<RoadGraph.Segment> rails){
        for(var rail:rails)for(var p:rail.edge().supports().piers()){
            if(p.single()||p.rightFloor()!=null)continue;
            var foot=p.foundations().get(0);
            for(var cell:BridgeFoundations.foundationCells(foot,1.9,p.rightX(),p.rightZ())){
                for(int y=(int)Math.floor(foot.y());y<foot.y()+1.07;y++)
                    candidates.put(new BlockPos(cell.x(),y,cell.z()),p);
            }
        }
    }
    static Set<RoadEnvelope.Deck> trim(SpatialRoads roads,UUID id){
        var result=new HashSet<RoadEnvelope.Deck>();
        for(var part:roads.fixtures(id))if(Streetscape.plantingFill(part))result.addAll(part.collision());
        return result;
    }
    boolean allowed(ServerLevel world,SpatialRoads roads,BlockPos pos){
        var p=candidates.get(pos);if(p==null)return false;
        if(!verified.contains(p)){
            var nearby=new ArrayList<RoadEnvelope.Deck>();
            var foot=p.foundations().get(0);
            for(var g:roads.query(foot.x()-2,foot.z()-2,foot.x()+2,foot.z()+2)){
                var road=g.segment();
                for(var f:BridgeFoundations.seatingDecks(roads.solid(road.edge().id()),road))
                    if(f.plantingSeat()&&f.mayCover(foot.x()-2,foot.z()-2,foot.x()+2,foot.z()+2))nearby.add(f);
            }
            double seated=BridgePiers.seatHeight(p.soffit(),1.9,nearby,p.rightX(),p.rightZ());
            if(!Double.isFinite(seated)||Math.abs(seated-p.floor())>1e-7)return false;
            verified.add(p);
        }
        var ignored=new HashSet<RoadEnvelope.Deck>();
        for(var id:roads.in(ChunkPos.asLong(pos))){
            var mask=trim.computeIfAbsent(id,k->trim(roads,k));
            if(mask.isEmpty())continue;
            for(var f:roads.roadsideCell(id,new Footprint.Cell(pos.getX(),pos.getZ())))if(mask.contains(f))ignored.add(f);
        }
        return !ignored.isEmpty()&&roads.clearAtSeat(world,pos,ignored,p);
    }
}
