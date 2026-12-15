package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

/** A long, ordinary server-built highway used only by the opt-in native client smoke. */
public final class FreeRampClientFixture {
    public record Site(UUID host,Point3 start,Point3 waypoint,Point3 end,Point3 focus) {}
    public static Site install(ServerPlayer player,Point3 origin){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("h3_one")).findFirst().orElseThrow();
        var a=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(-100,0,80)));
        var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(140,0,80)));
        var curve=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
        var level=player.serverLevel();
        for(int x=((int)Math.floor(origin.x())-120)>>4;x<=((int)Math.floor(origin.x())+160)>>4;x++)
            for(int z=((int)Math.floor(origin.z())+56)>>4;z<=((int)Math.floor(origin.z())+176)>>4;z++)level.getChunk(x,z);
        for(long key:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        var store=GraphStorage.in(level);var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
        var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
        var lanes=LaneTapers.lanes(profile);var lane=lanes.get(lanes.size()-1);
        var start=road.ribbon().station(65).at(lane.center());
        var waypoint=origin.add(new Point3(38,0,116));var end=origin.add(new Point3(85,0,145));
        return new Site(road.edge().id(),start,waypoint,end,start.mix(waypoint,.4));
    }
    private FreeRampClientFixture(){}
}
