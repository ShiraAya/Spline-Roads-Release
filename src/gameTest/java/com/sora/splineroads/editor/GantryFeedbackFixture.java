package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** A normal six-lane host, created before exercising real client gantry input. */
public final class GantryFeedbackFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_gantry_feedback",UUID::compareTo);
    public record Site(UUID road,Point3 center,Point3 pick){}
    public static Site install(ServerPlayer player,Point3 origin){
        var level=player.serverLevel();var store=GraphStorage.in(level);var chunks=new HashSet<Long>();
        var a=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(0,0,80)));
        var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(0,0,-80)));var curve=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
        persistenceMatrix(road);
        try{
            for(var cell:Footprint.cells(road.ribbon(),profile.width()+24,65536)){
                var chunk=new ChunkPos(cell.x()>>4,cell.z()>>4);
                if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
            change=EditorServer.planStructures(level,store,change);var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return new Site(road.edge().id(),origin,origin.add(new Point3(4,0,0)));
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    public static List<Gantries.Gantry> signs(ServerPlayer player,UUID road){
        var store=GraphStorage.in(player.serverLevel());var segment=store.graph.segment(road);
        if(segment==null)throw new IllegalStateException("Native gantry host disappeared");
        var signs=segment.edge().gantries();
        var saved=GraphStorage.readSegment(GraphStorage.writeSegment(segment));
        if(!saved.edge().gantries().equals(signs))throw new IllegalStateException("Committed gantry options failed road NBT round trip");
        return List.copyOf(signs);
    }
    private static void persistenceMatrix(RoadGraph.Segment road){
        var at=road.ribbon().station(80).center();
        for(var payment:AdvanceSigns.Payment.values())roundTrip(new Gantries.Gantry(UUID.randomUUID(),at,5.6,Gantries.Kind.TOLL_ADVANCE,false,"","",128)
                .withAdvance(new AdvanceSigns.Options(payment,"750 m",0,false)));
        for(int mask=0;mask<16;mask++)for(boolean left:List.of(false,true))
            roundTrip(new Gantries.Gantry(UUID.randomUUID(),at,5.6,Gantries.Kind.SERVICE_AREA,false,"富士川","Fujikawa",128)
                .withAdvance(new AdvanceSigns.Options(AdvanceSigns.Payment.BOTH,"1 km",mask,left)));
        var old=new Gantries.Gantry(UUID.randomUUID(),at,5.6,Gantries.Kind.SIGN,false,"旧牌","Old sign",128);
        var tag=GraphStorage.gantry(old);tag.remove("Advance");
        if(!GraphStorage.gantry(tag).equals(old))throw new IllegalStateException("Legacy gantry options migration changed old signs");
    }
    private static void roundTrip(Gantries.Gantry sign){
        if(!GraphStorage.gantry(GraphStorage.gantry(sign)).equals(sign))throw new IllegalStateException("Advance-sign NBT matrix failed: "+sign.kind()+" / "+sign.advance());
    }
    private GantryFeedbackFixture(){}
}
