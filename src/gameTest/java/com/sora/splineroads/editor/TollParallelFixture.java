package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** A genuine long road persisted as short construction pieces. */
public final class TollParallelFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_toll_parallel_feedback",UUID::compareTo);
    public record Site(UUID road,UUID alignment,Point3 reference,Point3 focus,Point3 parallelA,Point3 parallelB,Point3 stationA,Point3 stationB,Map<UUID,Long> referenceVersions){
        public Site{referenceVersions=Map.copyOf(referenceVersions);}
    }
    public static Site install(ServerPlayer player,Point3 origin){
        var level=player.serverLevel();var store=GraphStorage.in(level);var chunks=new HashSet<Long>();
        var a=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(-200,0,0)));var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(200,0,0)));var curve=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
        var source=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
        var roads=RoadJunctions.workSections(source,50);
        try{
            for(var road:roads)for(var cell:Footprint.cells(road.ribbon(),profile.width()+30,65536)){
                var chunk=new ChunkPos(cell.x()>>4,cell.z()>>4);if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
            change=EditorServer.planStructures(level,store,change);var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            var selected=roads.get(3);var focus=selected.ribbon().station(25.8).center();
            var versions=new LinkedHashMap<UUID,Long>();for(var id:store.spatial.alignment(source.edge().alignment()))versions.put(id,store.graph.versionOf(id));
            return new Site(selected.edge().id(),source.edge().alignment(),focus.add(new Point3(0,0,3)),focus,
                focus.add(new Point3(-25,0,45)),focus.add(new Point3(15,0,45)),origin.add(new Point3(-90,0,-100)),origin.add(new Point3(90,0,-100)),versions);
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    public static double probeCost(ServerPlayer player,double value){
        try{
            var workload=GraphStorage.in(player.serverLevel()).workload;var field=BuildWorkload.class.getDeclaredField("nanoPerProbe");field.setAccessible(true);
            double before=field.getDouble(workload);field.setDouble(workload,value);return before;
        }catch(ReflectiveOperationException failure){throw new IllegalStateException("Cannot configure the real terrain-budget fixture",failure);}
    }
    public static int stationPieces(ServerPlayer player,Point3 center){
        return (int)GraphStorage.in(player.serverLevel()).graph.edges().stream().filter(e->e.toll()!=null)
                .map(e->GraphStorage.in(player.serverLevel()).graph.segment(e.id())).filter(s->s.edge().toll().zone()==TollStation.Zone.CORE&&TollStation.coreCenter(s).center().distance(center)<2).count();
    }
    private TollParallelFixture(){}
}
