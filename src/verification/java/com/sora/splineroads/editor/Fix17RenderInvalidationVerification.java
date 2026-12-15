package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.world.level.ChunkPos;

/** Availability packets and authored/block changes have different rendering consequences. */
public final class Fix17RenderInvalidationVerification {
    private static int checks;
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static RoadGraph.Segment road(int id,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(new UUID(17,id*10+1),new Point3(-64.25,80,-32.5));
        var b=new RoadGraph.Node(new UUID(17,id*10+2),new Point3(63.75,80,-32.5));var curve=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var policy=structure==RoadGraph.Structure.ELEVATED?BoundaryMesh.Policy.AUTO:new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(17,id),new UUID(17,900),a.id(),b.id(),curve.out(),curve.in(),profile,5,
                structure,RoadGraph.RailPath.NONE,policy,policy));
    }
    private static void availability(RoadGraph.Structure structure){
        var road=road(structure.ordinal()+1,structure);var id=road.edge().id();
        try(var index=new SpatialRoads()){
            index.install(road);var geometry=index.get(id);var initialBoundary=index.boundary(null,geometry);
            long geometryStamp=index.renderGeometryStamp(null,id),authored=index.stamp(id);int packets=0,rebuilds=0;
            for(int pass=0;pass<4;pass++)for(long chunk:geometry.chunks()){
                long previous=index.renderStamp(id);index.clientChunkChanged(chunk);packets++;
                require(index.renderStamp(id)>previous,"Availability must still reach lighting/boundary observation");
                if(index.renderGeometryStamp(null,id)!=geometryStamp)rebuilds++;
                require(index.stamp(id)==authored,"Chunk arrival must not pretend an authored road or block edit occurred");
                require(index.boundary(null,geometry)==initialBoundary,"An unobserved neighbour must not resurvey or replace boundary geometry");
                require(index.get(id)==geometry,"Chunk arrival must retain the derived road geometry");
            }
            require(rebuilds==0,"Load/unload packets rebuilt unchanged "+structure+" geometry "+rebuilds+" times");
            long far=ChunkPos.asLong(500000,-500000),epoch=index.epoch();index.clientChunkChanged(far);
            require(index.epoch()==epoch,"An unrelated city chunk must not invalidate this road index");
            long relevant=geometry.chunks().iterator().next();index.lightChanged(relevant);
            require(index.renderGeometryStamp(null,id)==geometryStamp,"A pure light packet must retain mesh geometry");
            index.terrainChanged(relevant);
            require(index.renderGeometryStamp(null,id)==geometryStamp,"Broad topology invalidation must retain identical rendered inputs");
            index.blockChanged(relevant);
            require(index.renderGeometryStamp(null,id)>geometryStamp,"A real block edit must still invalidate geometry");
            require(index.boundary(null,geometry).stamp()>initialBoundary.stamp(),"A real block edit must advance the terrain snapshot");
            long edited=index.renderGeometryStamp(null,id);index.remove(id);index.install(road);
            require(index.renderGeometryStamp(null,id)>edited,"Road remove/reinstall must invalidate the old mesh");
            System.out.println("Fix17 render invalidation "+structure+": "+packets+" observed chunk lifecycle events -> "+rebuilds+" geometry invalidations; block edit and road replacement both invalidate");
        }
    }
    private static RoadGraph.Segment continuation(int row,int piece){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var a=new RoadGraph.Node(new UUID(1710+row,piece),new Point3(piece*32,-59.75,row*36));
        var b=new RoadGraph.Node(new UUID(1710+row,piece+1),new Point3((piece+1)*32,-59.75,row*36));var line=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(new UUID(1720+row,piece),new UUID(17,900),a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND)
                .withAlignment(new UUID(1700,row+2));var road=new RoadGraph.Segment(a,b,edge);
        return new RoadGraph.Segment(a,b,edge.withStreetLights(StreetLights.candidates(road,1,1)));
    }
    @SuppressWarnings("unchecked") private static <T> T field(SpatialRoads index,String name){
        try{Field f=SpatialRoads.class.getDeclaredField(name);f.setAccessible(true);return (T)f.get(index);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    /** The actual boundary generator surveys a deterministic flat terrain. Only
     * world lookup is supplied here; every render input and revision is real. */
    private static void flatTerrain(SpatialRoads index){
        Map<UUID,WorldBoundary.Mesh> cache=field(index,"boundaries");Set<UUID> invalid=field(index,"invalidBoundaries");
        var neighbors=index.mapRoadIds().stream().flatMap(id->index.solid(id).stream()).toList();
        for(var id:index.mapRoadIds()){
            var g=index.get(id);var edge=g.segment().edge();var bands=edge.profile().bands();
            var surveyed=new HashMap<Footprint.Cell,WorldBoundary.Heights>();var chunks=new HashSet<Long>();
            var faces=BoundaryMesh.generate(index.ribbon(id),edge.profile().width(),edge.structure(),edge.leftBoundary(),edge.rightBoundary(),
                    (x,z,y,height)->{var cell=new Footprint.Cell(x,z);surveyed.merge(cell,new WorldBoundary.Heights((int)Math.ceil(y-height)-1,(int)Math.floor(y+height)),WorldBoundary.Heights::union);
                        chunks.add(ChunkPos.asLong(x>>4,z>>4));return Math.abs(y+60)<=height?new BoundaryMesh.Ground(-60,"minecraft:grass_block"):null;},
                    neighbors,bands.get(0).height(),bands.get(bands.size()-1).height(),edge.excavation(),bands.get(0).kind()==CrossSection.Kind.WALK,bands.get(bands.size()-1).kind()==CrossSection.Kind.WALK);
            var collision=new ArrayList<RoadEnvelope.Deck>();var cells=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
            for(var face:faces){var deck=new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0,0);collision.add(deck);cells.computeIfAbsent(new Footprint.Cell(face.cellX(),face.cellZ()),key->new ArrayList<>()).add(deck);}
            cache.put(id,new WorldBoundary.Mesh(index.stamp(id),faces,List.copyOf(collision),cells,surveyed,chunks));invalid.remove(id);
        }
    }
    private static void neighboringTopology(){
        var far=continuation(0,3);var near=continuation(0,4);var arrived=continuation(0,5);int suppressed=0,required=0;
        try(var index=new SpatialRoads()){
            for(int piece=0;piece<5;piece++)for(int row=-1;row<=1;row++)index.install(continuation(row,piece));
            flatTerrain(index);
            for(int repeat=0;repeat<4;repeat++){
                long farStamp=index.renderGeometryStamp(null,far.edge().id()),nearStamp=index.renderGeometryStamp(null,near.edge().id());
                long broad=index.stamp(far.edge().id());var path=index.ribbon(far.edge().id());var fixtures=index.fixtures(far.edge().id());
                var nearFixtures=index.fixtures(near.edge().id());var boundary=index.boundary(null,index.get(far.edge().id())).faces();
                index.install(arrived);flatTerrain(index);
                require(index.stamp(far.edge().id())>broad,"Continuation fixture must exercise the existing overlapping-chunk invalidation");
                require(index.ribbon(far.edge().id()).equals(path)&&index.fixtures(far.edge().id()).equals(fixtures)&&
                        index.boundary(null,index.get(far.edge().id())).faces().equals(boundary),"The preceding 64m region must have unchanged actual geometry");
                require(index.renderGeometryStamp(null,far.edge().id())==farStamp,"Streaming a continuation must retain the unchanged x96 region");suppressed++;
                require(!index.fixtures(near.edge().id()).equals(nearFixtures),"Adjacent x128 endcaps must genuinely change in this fixture");
                require(index.renderGeometryStamp(null,near.edge().id())>nearStamp,"The changed x128 endcap must still rebuild");required++;
                nearStamp=index.renderGeometryStamp(null,near.edge().id());nearFixtures=index.fixtures(near.edge().id());
                index.remove(arrived.edge().id());flatTerrain(index);
                require(index.renderGeometryStamp(null,far.edge().id())==farStamp,"Unloading the continuation must retain the unchanged x96 region");suppressed++;
                require(!index.fixtures(near.edge().id()).equals(nearFixtures)&&index.renderGeometryStamp(null,near.edge().id())>nearStamp,
                        "Unloading a continuation must restore its adjacent endcap");required++;
            }
            long before=index.renderGeometryStamp(null,far.edge().id());var boundary=index.boundary(null,index.get(far.edge().id())).faces();
            index.blockChanged(ChunkPos.asLong(6,0));flatTerrain(index);
            require(index.boundary(null,index.get(far.edge().id())).faces().equals(boundary),"Block-edit fixture must keep the road's exact boundary faces");
            require(index.renderGeometryStamp(null,far.edge().id())>before,"A real block/roof edit must rebuild even with identical cached road geometry");
            long edited=index.renderGeometryStamp(null,far.edge().id());Map<UUID,?> snapshots=field(index,"renderSnapshots");
            require(snapshots.containsKey(far.edge().id()),"Ordinary rendered road must have an input snapshot");
            index.remove(far.edge().id());require(!snapshots.containsKey(far.edge().id()),"Road removal must release its entire render snapshot");
            index.install(far);flatTerrain(index);require(index.renderGeometryStamp(null,far.edge().id())>edited,"Reinstalling the same ID must not reuse a deleted mesh revision");
            System.out.println("Fix17 continuation streaming: "+suppressed+" unchanged x96 invalidations suppressed; "+required+" real x128 endcap changes retained; identical-input block edit and deletion/reinstall invalidate");
        }
    }
    private static void conservativeSpecialRoads(){
        var basic=road(999,RoadGraph.Structure.ELEVATED);var ramp=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var special=new RoadGraph.Segment(basic.start(),basic.end(),basic.edge().withProfile(ramp));
        try(var index=new SpatialRoads()){
            index.install(special);long old=index.renderGeometryStamp(null,special.edge().id());index.terrainChanged(index.get(special.edge().id()).chunks().iterator().next());
            require(index.renderGeometryStamp(null,special.edge().id())>old,"Nonordinary roads must retain their existing broad invalidation behavior");
            require(Fix17RenderInvalidationVerification.<Map<UUID,?>>field(index,"renderSnapshots").isEmpty(),"Special roads must not enter ordinary render snapshot reuse");
        }
    }
    public static int run(){checks=0;availability(RoadGraph.Structure.ELEVATED);availability(RoadGraph.Structure.GROUND);neighboringTopology();conservativeSpecialRoads();
        System.out.println("Fix17 render invalidation: "+checks+" checks passed");return checks;}
    public static void main(String[] args){run();}
    private Fix17RenderInvalidationVerification(){}
}
