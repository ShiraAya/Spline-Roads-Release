package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Terrain-aware player contacts, including first landing after a high-altitude broad phase. */
public final class TerrainCollisionVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static final CrossSection PROFILE=new CrossSection("terrain-contact",1,List.of(
            new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.25,"minecraft:stone"),
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.25,"minecraft:stone")));
    private static RoadGraph.Segment road(int id,double height,RoadGraph.Structure structure,BoundaryMesh.Policy policy){
        var a=new RoadGraph.Node(new UUID(1,id*10+1),new Point3(-48.25,height,-16.4));
        var b=new RoadGraph.Node(new UUID(1,id*10+2),new Point3(48.75,height+2,-8.4));
        var curve=new RoadCurve(a.position(),new Point3(-16,height+.5,-8),new Point3(16,height+1.5,-20),b.position());
        var edge=new RoadGraph.Edge(new UUID(1,id),new UUID(1,1000),a.id(),b.id(),curve.out(),curve.in(),
                PROFILE,5,structure,RoadGraph.RailPath.NONE,policy,policy);
        return new RoadGraph.Segment(a,b,edge);
    }
    @SuppressWarnings("unchecked")
    private static Map<UUID,WorldBoundary.Mesh> cache(SpatialRoads index){
        try{Field field=SpatialRoads.class.getDeclaredField("boundaries");field.setAccessible(true);return (Map<UUID,WorldBoundary.Mesh>)field.get(index);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    /** Use actual BoundaryMesh output from a deterministic terrain survey. Only the
     * world lookup is supplied here; the collision query and raster are production code. */
    private static WorldBoundary.Mesh terrain(SpatialRoads index,RoadGraph.Segment road,double ground){
        var edge=road.edge();var path=index.ribbon(edge.id());var bands=edge.profile().bands();
        var faces=BoundaryMesh.generate(path,edge.profile().width(),edge.structure(),edge.leftBoundary(),edge.rightBoundary(),
                (x,z,y,limit)->Math.abs(ground-y)<=limit+1e-8?new BoundaryMesh.Ground(ground,"minecraft:dirt"):null,
                index.solid(edge.id()),bands.get(0).height(),bands.get(bands.size()-1).height(),edge.excavation(),true,true);
        var decks=new ArrayList<RoadEnvelope.Deck>();var cells=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        var surveyed=new HashMap<Footprint.Cell,WorldBoundary.Heights>();var chunks=new HashSet<Long>();
        for(var face:faces){
            var deck=new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0,0);decks.add(deck);
            var cell=new Footprint.Cell(face.cellX(),face.cellZ());cells.computeIfAbsent(cell,k->new ArrayList<>()).add(deck);
            surveyed.put(cell,new WorldBoundary.Heights((int)Math.floor(ground)-1,(int)Math.ceil(ground)+1));
            chunks.add(ChunkPos.asLong(cell.x()>>4,cell.z()>>4));
        }
        var mesh=new WorldBoundary.Mesh(index.stamp(edge.id()),faces,List.copyOf(decks),Map.copyOf(cells),Map.copyOf(surveyed),Set.copyOf(chunks));
        cache(index).put(edge.id(),mesh);
        // A directly supplied world snapshot is already current, including any
        // explicit boundary invalidation raised while installing its topology.
        try{Field field=SpatialRoads.class.getDeclaredField("invalidBoundaries");field.setAccessible(true);((Set<?>)field.get(index)).remove(edge.id());}
        catch(NoSuchFieldException ignored){}catch(ReflectiveOperationException e){throw new AssertionError(e);}
        return mesh;
    }
    private static Map<AABB,Integer> boxes(Collection<VoxelShape> shapes,AABB query){
        var result=new HashMap<AABB,Integer>();
        for(var shape:shapes)if(shape.bounds().intersects(query))result.merge(shape.bounds(),1,Integer::sum);
        return result;
    }
    /** Unchanged eager gather/raster oracle: compare every contact box, including multiplicity. */
    private static Map<AABB,Integer> eager(SpatialRoads index,AABB query){
        var shapes=new ArrayList<VoxelShape>();
        for(int x=(int)Math.floor(query.minX);x<=(int)Math.floor(query.maxX);x++)
            for(int z=(int)Math.floor(query.minZ);z<=(int)Math.floor(query.maxZ);z++){
                var cell=new Footprint.Cell(x,z);var faces=new LinkedHashSet<RoadEnvelope.Deck>();var hubs=new HashSet<RoadJunctions.Hub>();
                for(var id:index.in(ChunkPos.asLong(x>>4,z>>4))){
                    var geometry=index.get(id);faces.addAll(index.solid(id));
                    faces.addAll(geometry.fixtureCells().getOrDefault(cell,List.of()));faces.addAll(index.roadsideCell(id,cell));
                    var boundary=cache(index).get(id);if(boundary!=null)faces.addAll(boundary.cells().getOrDefault(cell,List.of()));
                    index.gatherHubs(geometry,hubs);
                }
                for(var hub:hubs){faces.addAll(hub.deck());for(var board:hub.boards())faces.addAll(board.collision());}
                shapes.addAll(CollisionColumnRaster.shapes(faces,x,z));
            }
        return boxes(shapes,query);
    }
    private static void highFlight(){
        var policies=List.of(BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.EMBANKMENT,
                new BoundaryMesh.Policy(BoundaryMesh.Mode.MATERIAL,8,4,"minecraft:stone"),
                new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO,2,2,"",List.of(new BoundaryMesh.Range(20,60,
                        new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO,6,12,"")))));
        int id=100;
        for(var structure:List.of(RoadGraph.Structure.AUTO,RoadGraph.Structure.GROUND))for(var policy:policies){
            var road=road(id++,64,structure,policy);var path=road.ribbon();
            try(var index=new SpatialRoads()){
                index.install(road);
                for(double at=2;at<path.length()-2;at+=2){
                    var p=path.station(at).center();
                    for(double y:new double[]{150,16}){
                        var box=new AABB(p.x()-.3,y,p.z()-.3,p.x()+.3,y+1.8,p.z()+.3);
                        // Null Level deliberately fails if the old eager terrain survey runs.
                        check(index.collisionShapes(null,box).isEmpty(),"distant flight reported a contact");
                        check(index.columnShapes(null,(int)Math.floor(p.x()),(int)Math.floor(p.z()),y,y+1.8).isEmpty(),"distant ray reported a contact");
                    }
                }
                check(cache(index).isEmpty(),"flight surveyed terrain outside the authored boundary height");
                check(index.rasterizedCollisionColumns()==0,"flight rasterized distant contacts");
                var mesh=terrain(index,road,63);
                check(!mesh.collision().isEmpty(),"fixture needs actual terrain skirts");
                verifyContacts(index,road,mesh);
            }
        }
    }
    private static void verifyContacts(SpatialRoads index,RoadGraph.Segment road,WorldBoundary.Mesh mesh){
        var path=index.ribbon(road.edge().id());
        for(double at=3;at<path.length()-3;at+=9)for(double lateral:new double[]{-5.5,0,5.5}){
            var p=path.station(at).at(lateral);
            for(double delta:new double[]{-.4,-.1,.2}){
                var query=new AABB(p.x()-.3,p.y()+delta,p.z()-.3,p.x()+.3,p.y()+1.8,p.z()+.3);
                var expected=eager(index,query);var actual=boxes(index.collisionShapes(null,query),query);
                check(actual.equals(expected),"landing, underside or sidewalk contacts changed at "+query);
            }
        }
        int selected=0;
        for(var face:mesh.collision()){
            if(selected++%Math.max(1,mesh.collision().size()/24)!=0)continue;
            var p=face.a().add(face.b()).add(face.c()).mul(1./3);
            var query=new AABB(p.x()-.1,p.y()-.02,p.z()-.1,p.x()+.1,p.y()+.2,p.z()+.1);
            var expected=eager(index,query);
            check(!expected.isEmpty(),"terrain face must have a real contact");
            check(boxes(index.collisionShapes(null,query),query).equals(expected),"terrain-only first contact changed");
            int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
            var ray=new AABB(x,p.y()-.02,z,x+1,p.y()+.2,z+1);
            check(boxes(index.columnShapes(null,x,z,ray.minY,ray.maxY),ray).equals(eager(index,ray)),"terrain ray contact changed");
        }
    }
    private static void replacement(){
        var lower=road(900,64,RoadGraph.Structure.GROUND,BoundaryMesh.Policy.AUTO);
        var upper=road(901,84,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO);
        try(var index=new SpatialRoads()){
            index.installAll(List.of(lower,upper));terrain(index,lower,63);terrain(index,upper,83);
            verifyContacts(index,lower,cache(index).get(lower.edge().id()));
            verifyContacts(index,upper,cache(index).get(upper.edge().id()));
            var p=lower.ribbon().station(40).center();var old=new AABB(p.x()-.3,p.y()-.1,p.z()-.3,p.x()+.3,p.y()+1.8,p.z()+.3);
            check(!index.collisionShapes(null,old).isEmpty(),"lower stacked road is missing");
            var moved=road(900,104,RoadGraph.Structure.GROUND,BoundaryMesh.Policy.AUTO);index.install(moved);
            terrain(index,moved,103);terrain(index,upper,83);
            check(index.collisionShapes(null,old).isEmpty(),"edited road left stale lower contacts");
            check(!index.collisionShapes(null,old.move(0,40,0)).isEmpty(),"edited road missing on first landing");
            index.remove(moved.edge().id());terrain(index,upper,83);
            check(index.collisionShapes(null,old.move(0,40,0)).isEmpty(),"deleted road left a deferred contact");
        }
    }
    private static void decorationSupportPlane(){
        var a=new Point3(10,63.5,10);var b=new Point3(20,64.7,10);var c=new Point3(10,63.5,20);
        for(var deck:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,b,0,0))){
            check(deck.above(new Point3(12,64,12)),"front face of slope rejected");
            check(!deck.above(new Point3(12,63.7,12)),"back face of slope accepted");
            check(!deck.above(new Point3(12,63.74,12)),"edge-on slope accepted");
            check(deck.above(new Point3(0,63.4,12)),"valid view from downhill should use the slope plane");
        }
    }
    public static int run(){
        checks=0;highFlight();replacement();decorationSupportPlane();System.out.println("Terrain collision checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
}
