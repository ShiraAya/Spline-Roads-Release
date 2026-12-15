package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** The reported skew existing-road site, installed before the native editor drives its real preview. */
public final class EndpointFeedbackFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_endpoint_feedback",UUID::compareTo);
    public record Site(Point3 center,List<UUID> first,List<UUID> second){}
    static List<List<RoadGraph.Segment>> sources(UUID owner,Point3 center,double angle,double halfLength,double grade){
        var groups=new ArrayList<List<RoadGraph.Segment>>();
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
        for(int axis=0;axis<2;axis++){
            double yaw=axis==0?0:Math.toRadians(angle),y=axis==0?10:0;
            var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-halfLength*Math.cos(yaw),y-halfLength*grade,-halfLength*Math.sin(yaw))));
            var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(halfLength*Math.cos(yaw),y+halfLength*grade,halfLength*Math.sin(yaw))));
            var curve=RoadCurve.line(a.position(),b.position());
            var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
            groups.add(RoadJunctions.workSections(road,80));
        }
        return List.copyOf(groups);
    }
    static Site site(Point3 center,List<List<RoadGraph.Segment>> groups){
        return new Site(center,groups.get(0).stream().map(s->s.edge().id()).toList(),groups.get(1).stream().map(s->s.edge().id()).toList());
    }
    public static Site install(ServerPlayer player,Point3 center){
        var level=player.serverLevel();var store=GraphStorage.in(level);var groups=sources(player.getUUID(),center,75,240,0);
        var roads=groups.stream().flatMap(Collection::stream).toList();var chunks=new HashSet<Long>();
        try{
            for(var road:roads)for(var cell:Footprint.cells(road.ribbon(),road.edge().profile().width()+32,65536)){
                var chunk=new ChunkPos(cell.x()>>4,cell.z()>>4);
                if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
            var change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
            var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return site(center,groups);
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    public static CompoundTag request(ServerPlayer player,Site site,boolean adjustEndpoints){
        return request(GraphStorage.in(player.serverLevel()),site,adjustEndpoints);
    }
    static CompoundTag request(GraphStorage store,Site site,boolean adjustEndpoints){
        var selected=new ListTag();
        for(var ids:List.of(site.first(),site.second())){
            var road=ids.stream().map(store.graph::segment).filter(Objects::nonNull)
                .min(Comparator.comparingDouble(s->{var path=s.ribbon();return path.station(Gantries.project(path,site.center())).center().distance(site.center());})).orElseThrow();
            var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
        }
        var input=new CompoundTag();input.putString("Op","interchange");input.putString("Style","CLOVERLEAF");input.put("Selected",selected);
        input.putBoolean("AdjustEndpoints",adjustEndpoints);input.putBoolean("AllowLowering",false);return input;
    }
    public static List<RoadGraph.Segment> preview(ServerPlayer player,Site site,boolean adjustEndpoints){
        return InterchangeEditor.plan(player,GraphStorage.in(player.serverLevel()),request(player,site,adjustEndpoints)).after();
    }
    public static List<RoadGraph.Segment> approaches(Collection<RoadGraph.Segment> roads){
        var ports=new HashSet<UUID>();
        for(var road:roads)if(road.edge().interchange()!=null&&!road.edge().profile().roadClass().connector()){
            ports.add(road.start().id());ports.add(road.end().id());
        }
        return roads.stream().filter(s->s.edge().interchange()==null&&(ports.contains(s.start().id())||ports.contains(s.end().id()))).toList();
    }
    public static void verifyApproaches(Collection<RoadGraph.Segment> roads,boolean movableEnds){
        var approaches=approaches(roads);
        var alignments=RampMouths.layout(roads).alignments();
        if(approaches.size()!=4)throw new AssertionError("Existing cloverleaf must retain four exterior approaches: "+approaches.size());
        for(var road:approaches){
            var curve=road.curve();var delta=curve.end().sub(curve.start());double length=Math.hypot(delta.x(),delta.z());
            if(length<39.99||!InterchangeEditor.approachFits(curve,road.edge().profile().width()))
                throw new AssertionError("Skew exterior approach still has a short folded/tight turn: "+curve);
            if(movableEnds)for(int i=0;i<=100;i++){
                var relative=curve.at(i/100.).sub(curve.start());
                if(Math.abs(relative.x()*delta.z()-relative.z()*delta.x())/length>1e-6)
                    throw new AssertionError("Automatically moved free endpoint returned sideways to the superseded source line");
            }
            for(var node:List.of(road.start(),road.end()))for(var main:roads){
                if(main.edge().interchange()==null||main.edge().profile().roadClass().connector())continue;
                if(!main.start().id().equals(node.id())&&!main.end().id().equals(node.id()))continue;
                var a=road.ribbon();var b=main.ribbon();var at=a.station(road.start().id().equals(node.id())?0:a.length());
                var bt=b.station(main.start().id().equals(node.id())?0:b.length());
                if(Math.abs(at.rightX()*bt.rightX()+at.rightZ()*bt.rightZ())<.999999)
                    throw new AssertionError("Fitted port and approach have different physical end frames");
                double expectedWidth=bt.widthScale()*main.edge().profile().width();
                if(Math.abs(expectedWidth-at.widthScale()*road.edge().profile().width())>.01)
                    throw new AssertionError("Existing profile and fitted port no longer meet at the same width");
                if(movableEnds){
                    // A straight exterior cubic can still conceal a short S
                    // immediately inside the fitted template. Review the full
                    // approach corridor, across template work-section seams.
                    var run=alignments.stream().filter(alignment->alignment.pieces().get(0).edge().alignment().equals(main.edge().alignment())).findFirst().orElseThrow();
                    boolean start=run.pieces().get(0).start().id().equals(node.id());
                    var end=run.fromEnd(start,0).center();var inside=run.fromEnd(start,Math.min(100,run.path().length())).center();
                    var direction=end.sub(inside);double magnitude=Math.hypot(direction.x(),direction.z());
                    for(double d=0;d<=Math.min(100,run.path().length());d+=1){
                        var insideDelta=run.fromEnd(start,d).center().sub(end);
                        if(Math.abs(insideDelta.x()*direction.z()-insideDelta.z()*direction.x())/magnitude>1e-6)
                            throw new AssertionError("Fitted main road still bends inside its last 100 m before the automatic exterior approach");
                    }
                }
            }
        }
    }
    private EndpointFeedbackFixture(){}
}
