package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

/** Ordinary drawing over real, previously built roads and automatic bearings.
 * Both contacts are midway along their roads, never free elevated endpoints. */
public final class NativeDrawingPierFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_native_drawing_pier",UUID::compareTo);
    public record Site(Point3 center,UUID upper,UUID lower,Point3 drawingA,Point3 drawingB,
            Point3 pierNear,Point3 centeredSupport,Point3 offsetSupport,Set<Long> heldChunks){
        public Site{heldChunks=Set.copyOf(heldChunks);}
    }
    record BearingSite(UUID centeredUpper,UUID offsetUpper,Point3 centeredSupport,Point3 offsetSupport,Set<Long> heldChunks){}

    public static Site install(ServerPlayer player,Point3 origin){
        var drawing=drawingOnly(player,origin);
        try{
            var bearings=bearingOnly(player,origin.add(new Point3(240,0,0)));
            var held=new HashSet<>(drawing.heldChunks());held.addAll(bearings.heldChunks());
            return new Site(drawing.center(),drawing.upper(),drawing.lower(),drawing.drawingA(),drawing.drawingB(),
                    drawing.pierNear(),bearings.centeredSupport(),bearings.offsetSupport(),held);
        }catch(RuntimeException|Error failure){release(player,drawing);throw failure;}
    }
    static Site drawingOnly(ServerPlayer player,Point3 origin){
        return drawingOnly(player,origin,false);
    }
    /** Six over six is the valid exterior slope. The four-over-six variant is
     * an intentionally invalid reconstruction: its diagonal footprint enters
     * the lower road's next, unselected motor lane before attaining clearance. */
    static Site drawingOnly(ServerPlayer player,Point3 origin,boolean upperFour){
        var held=new HashSet<Long>();
        try{
            flat(player,origin,132,35,held);
            var lower=installRoad(player,road(player.getUUID(),origin.add(new Point3(-80,0,0)),origin.add(new Point3(80,0,0)),section("o6_green"),RoadGraph.Structure.GROUND));
            var upper=installRoad(player,road(player.getUUID(),origin.add(new Point3(-120,9.99,0)),origin.add(new Point3(120,9.99,0)),section(upperFour?"o4_green":"o6_green"),RoadGraph.Structure.ELEVATED));
            double lateral=upperFour?4:0,run=Math.sqrt(43.6*43.6-9.99*9.99-lateral*lateral);
            var a=origin.add(new Point3(-20,9.99,14-lateral));var b=origin.add(new Point3(-20+run,0,14));
            var pier=upper.edge().supports().piers().stream().min(Comparator.comparingDouble(p->p.soffit().distance(origin.add(new Point3(12,9.64,0))))).orElseThrow();
            return new Site(origin,upper.edge().id(),lower.edge().id(),a,b,pier.soffit(),null,null,held);
        }catch(RuntimeException|Error failure){release(player,held);throw failure;}
    }
    /** Stored automatic MAIN ribbons, including a surveyed lower access host.
     * The actual centre region is 35 m wide although the section remains 28 m. */
    static Site drawingMainOnly(ServerPlayer player,Point3 origin){
        var held=new HashSet<Long>();
        try{
            flat(player,origin,132,35,held);var group=UUID.randomUUID();
            var lower=installRoad(player,main(road(player.getUUID(),origin.add(new Point3(-80,0,0)),origin.add(new Point3(80,0,0)),section("o6_green"),RoadGraph.Structure.GROUND),origin,group,2,true));
            var upper=installRoad(player,main(road(player.getUUID(),origin.add(new Point3(-120,9.99,0)),origin.add(new Point3(120,9.99,0)),section("o6_green"),RoadGraph.Structure.ELEVATED),origin,group,1,false));
            double run=Math.sqrt(43.6*43.6-9.99*9.99);
            var a=origin.add(new Point3(-20,9.99,17.5));var b=origin.add(new Point3(-20+run,0,17.5));
            return new Site(origin,upper.edge().id(),lower.edge().id(),a,b,upper.edge().supports().piers().get(0).soffit(),null,null,held);
        }catch(RuntimeException|Error failure){release(player,held);throw failure;}
    }
    private static RoadGraph.Segment main(RoadGraph.Segment road,Point3 center,UUID group,int order,boolean surveyed){
        double y=road.start().position().y();var knots=List.of(new InterchangeLayout.Knot(road.start().position(),28),
                new InterchangeLayout.Knot(new Point3(center.x()-40,y,center.z()),35),new InterchangeLayout.Knot(new Point3(center.x()+40,y,center.z()),35),
                new InterchangeLayout.Knot(road.end().position(),28));
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withInterchange(new InterchangeLayout.Piece(group,InterchangeLayout.Style.STACK,order,"主路 "+order,knots)));
        if(!surveyed)return road;
        var path=road.ribbon();var at=road.start().position();
        var a=new Point3(center.x()-62,y,center.z()+13);var b=a.add(new Point3(2,0,0));var c=b.add(new Point3(0,0,.6));var d=a.add(new Point3(0,0,.6));
        var hole=List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0));
        var faces=new ArrayList<RoadForm.Face>();
        for(var deck:LaneTransfers.clip(RoadEnvelope.decks(path,road.edge().profile(),5),hole))
            faces.add(new RoadForm.Face(deck.a().sub(at),deck.b().sub(at),deck.c().sub(at),0x777777,RoadForm.Layer.DECK));
        var rows=path.stations().stream().map(r->new RoadForm.Row(r.center().sub(at),r.rightX(),r.rightZ(),r.widthScale()*28,r.widening(),0)).toList();
        return new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(new RoadForm(group,RoadForm.Kind.ACCESS_HOST,rows,faces)));
    }
    static BearingSite bearingOnly(ServerPlayer player,Point3 origin){
        var held=new HashSet<Long>();
        try{
            var profile=slowRoad();var owner=player.getUUID();
            flat(player,origin,90,90,held);
            double d=1/Math.sqrt(2);var axis=new Point3(d,0,d);var center=origin.add(new Point3(0,0,4));
            installRoad(player,road(owner,center.sub(axis.mul(64)),center.add(axis.mul(64)),profile,RoadGraph.Structure.GROUND));
            var centered=installRoad(player,road(owner,origin.add(new Point3(-12,10,0)),origin.add(new Point3(36,10,0)),section("o4_green"),RoadGraph.Structure.ELEVATED));
            var next=origin.add(new Point3(240,0,0));flat(player,next,90,45,held);
            installRoad(player,road(owner,next.add(new Point3(-64,0,5)),next.add(new Point3(64,0,5)),profile,RoadGraph.Structure.GROUND));
            var offset=installRoad(player,road(owner,next.add(new Point3(-24,10,0)),next.add(new Point3(24,10,0)),section("o4_green"),RoadGraph.Structure.ELEVATED));
            return new BearingSite(centered.edge().id(),offset.edge().id(),centered.edge().supports().piers().get(0).soffit(),
                    offset.edge().supports().piers().get(0).soffit(),Set.copyOf(held));
        }catch(RuntimeException|Error failure){release(player,held);throw failure;}
    }
    static RoadGraph.Segment drawing(ServerPlayer player,Site site){
        return road(player.getUUID(),site.drawingA(),site.drawingB(),section("o1_one"),RoadGraph.Structure.AUTO);
    }
    static LaneJunctions.Choice choice(GraphStorage store,UUID id){
        var road=store.graph.segment(id);
        return new LaneJunctions.Choice(id,"",1,store.graph.versionOf(id),road.edge().alignment());
    }
    static RoadGraph.Segment installRoad(ServerPlayer player,RoadGraph.Segment road){
        var store=GraphStorage.in(player.serverLevel());
        var change=EditorServer.planStructures(player.serverLevel(),store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));
        var geometry=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(player.serverLevel());
        return store.graph.segment(road.edge().id());
    }
    static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure structure){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),curve.out(),curve.in(),profile,5,structure));
    }
    static CrossSection section(String id){
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
    }
    static CrossSection slowRoad(){
        return new CrossSection("pier_slow_road",1,List.of(
            StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3),
            StandardSections.band("left_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3),
            StandardSections.band("left_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3),
            StandardSections.band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4),
            StandardSections.band("median",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,6),
            StandardSections.band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),
            StandardSections.band("right_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3),
            StandardSections.band("right_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3),
            StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3))).withLighting(StreetLights.Config.OFF);
    }
    private static void flat(ServerPlayer player,Point3 origin,int halfX,int halfZ,Set<Long> held){
        var level=player.serverLevel();int x0=(int)Math.floor(origin.x()),z0=(int)Math.floor(origin.z()),floor=(int)Math.floor(origin.y());
        for(int x=(x0-halfX-20)>>4;x<=(x0+halfX+20)>>4;x++)for(int z=(z0-halfZ-20)>>4;z<=(z0+halfZ+20)>>4;z++){
            var chunk=new ChunkPos(x,z);if(held.add(chunk.toLong()))level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(x,z);
        }
        var pos=new BlockPos.MutableBlockPos();
        for(int x=x0-halfX;x<=x0+halfX;x++)for(int z=z0-halfZ;z<=z0+halfZ;z++){
            level.setBlock(pos.set(x,floor-1,z),Blocks.STONE.defaultBlockState(),2);
            for(int y=floor;y<=floor+16;y++)if(!level.getBlockState(pos.set(x,y,z)).isAir())level.setBlock(pos,Blocks.AIR.defaultBlockState(),2);
        }
    }
    public static void release(ServerPlayer player,Site site){release(player,site.heldChunks());}
    static void release(ServerPlayer player,Collection<Long> chunks){
        for(long key:chunks)player.serverLevel().getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());
    }
    private NativeDrawingPierFixture(){}
}
