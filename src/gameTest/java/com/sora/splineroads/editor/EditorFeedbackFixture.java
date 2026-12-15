package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** Small ordinary ground road and one-lane elevated end for native editor input. */
public final class EditorFeedbackFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_editor_feedback",UUID::compareTo);
    public record Site(UUID host,UUID target,Point3 port,Point3 ground,Point3 focus){}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static RoadGraph.Segment road(ServerPlayer player,Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure structure){
        var first=new RoadGraph.Node(UUID.randomUUID(),a);var last=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(first,last,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),first.id(),last.id(),curve.out(),curve.in(),profile,5,structure));
    }
    public static Site install(ServerPlayer player,Point3 origin){
        var level=player.serverLevel();var store=GraphStorage.in(level);var chunks=new HashSet<Long>();
        var host=road(player,origin.add(new Point3(-150,0,0)),origin.add(new Point3(150,0,0)),profile("o4_rail"),RoadGraph.Structure.GROUND);
        var target=road(player,origin.add(new Point3(40,12,0)),origin.add(new Point3(110,12,0)),profile("o1_one"),RoadGraph.Structure.ELEVATED);
        var roads=List.of(host,target);
        try{
            for(var road:roads)for(var cell:Footprint.cells(road.ribbon(),road.edge().profile().width()+24,65536)){
                var chunk=new ChunkPos(cell.x()>>4,cell.z()>>4);
                if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
            change=EditorServer.planStructures(level,store,change,Map.of(),level::getBlockState,roads);
            var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return new Site(host.edge().id(),target.edge().id(),target.start().position(),origin.add(new Point3(-60,0,0)),origin.add(new Point3(0,6,0)));
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    private EditorFeedbackFixture(){}
}
