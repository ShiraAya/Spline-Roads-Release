package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.RailCrossings;
import com.sora.splineroads.graph.SlowCrossings;
import com.sora.splineroads.RoadCollisionBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;

/** Provides rasterized road shapes to vanilla movement and maintains editor picking geometry. */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid="splineroads")
public final class ContinuousCollision {
    private static final double SKIN=1e-5;
    private static final Map<Level,SpatialRoads> active=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Level,java.util.concurrent.ConcurrentMap<Long,Long>> watched=Collections.synchronizedMap(new WeakHashMap<>());
    private static final java.util.concurrent.atomic.AtomicLong sequence=new java.util.concurrent.atomic.AtomicLong();
    static Map<Long,Long> snapshot(Level level,Collection<SpatialRoads.Geometry> geometries){
        return snapshot(level,geometries,List.of());
    }
    static Map<Long,Long> snapshot(Level level,Collection<SpatialRoads.Geometry> geometries,Collection<BlockPos> ownedPositions){
        var keys=watched.computeIfAbsent(level,k->new java.util.concurrent.ConcurrentHashMap<>());
        var result=new HashMap<Long,Long>();
        for(var g:geometries)for(long chunk:g.chunks())result.put(chunk,keys.computeIfAbsent(chunk,k->sequence.incrementAndGet()));
        // A removal can have no after geometry while still checking shared fill/cut receipts.
        // Reuse their actual positions; do not rebuild old meshes or scan unrelated city roads.
        for(var pos:ownedPositions){
            long chunk=net.minecraft.world.level.ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4);
            if(!result.containsKey(chunk))result.put(chunk,keys.computeIfAbsent(chunk,k->sequence.incrementAndGet()));
        }
        return Map.copyOf(result);
    }
    static boolean current(Level level,Map<Long,Long> snapshot){
        var keys=watched.get(level);return keys!=null&&snapshot.entrySet().stream().allMatch(e->e.getValue().equals(keys.get(e.getKey())));
    }
    static void bind(Level level,SpatialRoads index){
        var previous=active.put(level,index);if(previous!=null&&previous!=index)previous.close();
        if(index.vehicles==null&&net.minecraftforge.fml.ModList.get().isLoaded("vettura"))index.initializeVehicles();
    }
    private static final Map<Level,Set<Entity>> vehiclesInLevel=Collections.synchronizedMap(new WeakHashMap<>());
    static Collection<Entity> trackedVehicles(Level level){
        var set=vehiclesInLevel.get(level);if(set==null)return List.of();
        synchronized(set){return List.copyOf(set);}
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void vehicleJoined(net.minecraftforge.event.entity.EntityJoinLevelEvent event){
        var entity=event.getEntity();
        if("vettura".equals(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace()))
            vehiclesInLevel.computeIfAbsent(event.getLevel(),k->Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()))).add(entity);
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void vehicleLeft(net.minecraftforge.event.entity.EntityLeaveLevelEvent event){
        var set=vehiclesInLevel.get(event.getLevel());if(set!=null)set.remove(event.getEntity());
    }
    public static void prepareVehicles(Level level){prepareVehicles(level,false);}
    static void prepareVehicles(Level level,boolean finishAll){
        var index=active.get(level);
        if(index==null)return;
        if(index.vehicles==null&&net.minecraftforge.fml.ModList.get().isLoaded("vettura"))index.initializeVehicles();
        if(index.vehicles!=null)index.vehicles.flush(level,index,finishAll);
    }
    public static void clientSurface(Level level,com.sora.splineroads.graph.RoadGraph.Segment s){
        var index=active.computeIfAbsent(level,k->new SpatialRoads(true));
        if(index.vehicles==null&&net.minecraftforge.fml.ModList.get().isLoaded("vettura"))index.initializeVehicles();
        index.install(s);
    }
    /** The stream worker has already decoded and derived a complete owned index.
     * Only this hand-off touches the level; the worker never receives it. */
    public static void clientSnapshot(Level level,SpatialRoads prepared){
        var previous=active.get(level);prepared.adoptClient(previous);active.put(level,prepared);
        if(previous!=null)previous.close();
        if(prepared.vehicles==null&&net.minecraftforge.fml.ModList.get().isLoaded("vettura"))prepared.initializeVehicles();
    }
    public static boolean derivedClient(Level level,UUID id){var index=active.get(level);return index!=null&&index.derivedClient(id);}
    public static com.sora.splineroads.graph.JunctionFaces preparedSurface(Level level,UUID id){
        var index=active.get(level);return index==null?null:index.preparedSurface(id);
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void levelUnloaded(net.minecraftforge.event.level.LevelEvent.Unload event){
        if(event.getLevel() instanceof Level level){
            var index=active.remove(level);if(index!=null)index.close();
            watched.remove(level);vehiclesInLevel.remove(level);
            if(level instanceof ServerLevel server)EditorChunkView.levelRemoved(server);
        }
    }
    public static long renderEpoch(Level level){var index=active.get(level);return index==null?0:index.epoch();}
    public static long renderStamp(Level level,UUID id){var index=active.get(level);return index==null?0:index.renderStamp(id);}
    public static long renderGeometryStamp(Level level,UUID id){
        var index=active.get(level);return index==null?0:index.renderGeometryStamp(level,id);
    }
    /** Called by the vanilla server light engine, which can be off-thread. */
    public static void serverLight(net.minecraft.world.level.chunk.ChunkSource source,net.minecraft.core.SectionPos pos){
        if(source.getLevel() instanceof ServerLevel level)EditorChunkView.lightChanged(level,pos.chunk().toLong());
    }
    public static void clientLight(net.minecraft.world.level.chunk.ChunkSource source,net.minecraft.core.SectionPos pos){
        com.sora.splineroads.editor.client.CityEditor.previewLightChanged(pos.x(),pos.z());
        if(source.getLevel() instanceof Level level){var index=active.get(level);if(index!=null)index.lightChanged(pos.chunk().toLong());}
    }
    public static void clientRemove(Level level,UUID id){
        var index=active.get(level);if(index!=null)index.remove(id);
    }
    public static void terrainChanged(net.minecraft.world.level.block.state.BlockState old,net.minecraft.world.level.chunk.LevelChunk chunk,
                                      net.minecraft.core.BlockPos at){
        if(old==null||old==chunk.getBlockState(at))return;
        if(chunk.getLevel() instanceof ServerLevel server)EditorChunkView.blocksChanged(server,chunk.getPos().toLong());
        var keys=watched.get(chunk.getLevel());if(keys!=null)keys.computeIfPresent(chunk.getPos().toLong(),(k,v)->sequence.incrementAndGet());
        var index=active.get(chunk.getLevel());
        if(index!=null){
            long key=chunk.getPos().toLong();
            index.blockChanged(key);
            if(index.vehicles!=null&&old!=chunk.getBlockState(at))index.vehicles.terrainChanged(at,key);
        }
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void loaded(net.minecraftforge.event.level.ChunkEvent.Load event){changedChunk(event);}
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void unloaded(net.minecraftforge.event.level.ChunkEvent.Unload event){changedChunk(event);}
    private static void changedChunk(net.minecraftforge.event.level.ChunkEvent event){
        if(event.getLevel() instanceof Level level){
            var keys=watched.get(level);if(keys!=null)keys.remove(event.getChunk().getPos().toLong());
            if(level.isClientSide){
                var pos=event.getChunk().getPos();com.sora.splineroads.editor.client.CityEditor.chunkAvailabilityChanged(pos.x,pos.z);
            }
            var index=active.get(level);
            if(index!=null){
                long chunk=event.getChunk().getPos().toLong();
                if(level.isClientSide)index.clientChunkChanged(chunk);else index.terrainChanged(chunk);
                if(index.vehicles!=null)index.vehicles.chunkChanged(chunk);
            }
        }
    }
    public static com.sora.splineroads.graph.RoadRibbon ribbon(Level level,UUID id){
        var index=active.get(level);return index==null||index.get(id)==null?null:index.ribbon(id);
    }
    public static long railApproachVersion(Level level,UUID alignment){var index=active.get(level);return index==null?0:index.railApproachVersion(alignment);}
    public static RailCrossings.Approaches railApproaches(Level level,RoadGraph.Segment road,RoadRibbon path){
        var index=active.get(level);
        return index==null||index.get(road.edge().id())==null?RailCrossings.Approaches.local(road,path):index.railApproaches(road,path);
    }
    public static Set<UUID> incidentRoads(Level level,UUID node){
        var index=active.get(level);return index==null?Set.of():Set.copyOf(index.incident(node));
    }
    public static Set<UUID> authoredRoad(Level level,UUID id){
        var index=active.get(level);return index==null?Set.of():index.authoredRoad(id);
    }
    public static Map<Integer,List<RoadEnvelope.Deck>> laneMasks(Level level,UUID id){
        var index=active.get(level);return index==null?Map.of():index.laneMasks(id);
    }
    public static List<SlowCrossings.Mark> slowCrossings(Level level,UUID id){var index=active.get(level);return index==null?List.of():index.slowCrossings(id);}
    public static List<RoadEnvelope.Deck> goreMasks(Level level,UUID id){
        var index=active.get(level);return index==null?List.of():index.goreMasks(id);
    }
    public static List<RoadEnvelope.Deck> mouthPaint(Level level,UUID id){
        var index=active.get(level);return index==null?List.of():index.mouthPaint(id);
    }
    public static List<com.sora.splineroads.graph.RoadFixtures.Part> fixtures(Level level,UUID id){
        var index=active.get(level);return index==null||index.get(id)==null?List.of():index.fixtures(id);
    }
    public static com.sora.splineroads.graph.RoadJunctions.Hub hub(Level level,UUID id){
        var index=active.get(level);return index==null?null:index.hub(id);
    }
    public static Collection<com.sora.splineroads.graph.RoadJunctions.Hub> hubs(Level level){
        var index=active.get(level);return index==null?List.of():index.hubs();
    }
    public static List<com.sora.splineroads.graph.BoundaryMesh.Face> boundary(Level level,UUID id){
        var index=active.get(level);var g=index==null?null:index.get(id);
        return g==null?List.of():index.boundary(level,g).faces();
    }

    public static List<com.sora.splineroads.graph.BoundaryMesh.Face> preview(Level level,com.sora.splineroads.graph.RoadRibbon ribbon,
            com.sora.splineroads.graph.CrossSection profile,com.sora.splineroads.graph.RoadGraph.Structure structure,
            com.sora.splineroads.graph.BoundaryMesh.Policy left,com.sora.splineroads.graph.BoundaryMesh.Policy right){
        return preview(level,ribbon,profile,structure,left,right,com.sora.splineroads.graph.RoadCut.Layout.NONE);
    }
    public static List<com.sora.splineroads.graph.BoundaryMesh.Face> preview(Level level,com.sora.splineroads.graph.RoadRibbon ribbon,
            com.sora.splineroads.graph.CrossSection profile,com.sora.splineroads.graph.RoadGraph.Structure structure,
            com.sora.splineroads.graph.BoundaryMesh.Policy left,com.sora.splineroads.graph.BoundaryMesh.Policy right,com.sora.splineroads.graph.RoadCut.Layout lining){
        return preview(level,ribbon,profile,structure,left,right,lining,null);
    }
    public static List<com.sora.splineroads.graph.BoundaryMesh.Face> preview(Level level,com.sora.splineroads.graph.RoadRibbon ribbon,
            com.sora.splineroads.graph.CrossSection profile,com.sora.splineroads.graph.RoadGraph.Structure structure,
            com.sora.splineroads.graph.BoundaryMesh.Policy left,com.sora.splineroads.graph.BoundaryMesh.Policy right,
            com.sora.splineroads.graph.RoadCut.Layout lining,UUID sourceRoad){
        var decks=new ArrayList<>(RoadEnvelope.decks(ribbon,profile,5));var index=active.get(level);
        var roofNeighbors=new ArrayList<com.sora.splineroads.graph.TunnelRoofContact.Shell>();
        var source=index==null||sourceRoad==null?null:index.get(sourceRoad);
        var fixtures=source==null?List.<com.sora.splineroads.graph.RoadFixtures.Part>of():source.fixtures();
        var centers=ribbon.stations().stream().map(com.sora.splineroads.graph.RoadRibbon.Station::center).toList();
        double pad=profile.width()/2+Math.max(left.maximumReach(),right.maximumReach())+com.sora.splineroads.graph.RoadCut.WALL_WIDTH;
        if(index!=null){
            var bounds=net.minecraft.world.phys.AABB.ofSize(new Vec3(centers.get(0).x(),centers.get(0).y(),centers.get(0).z()),0,0,0);
            for(var p:centers)bounds=bounds.minmax(net.minecraft.world.phys.AABB.ofSize(new Vec3(p.x(),p.y(),p.z()),0,0,0));
            for(var other:index.query(bounds.minX-pad,bounds.minZ-pad,bounds.maxX+pad,bounds.maxZ+pad)){
                decks.addAll(other.decks());var edge=other.segment().edge();
                if(source!=null&&!edge.id().equals(sourceRoad)&&(edge.structure().tunnel()||edge.excavation().spans().stream().anyMatch(com.sora.splineroads.graph.RoadCut.Span::roof)))
                    roofNeighbors.add(new com.sora.splineroads.graph.TunnelRoofContact.Shell(other.fixtures(),edge.profile().width()));
            }
        }
        return WorldBoundary.compute(level,ribbon,profile,structure,left,right,decks,0,lining,fixtures,roofNeighbors,source==null?null:source.segment().edge().interchange()).faces();
    }
    public static com.sora.splineroads.graph.RoadSnapping.Hit snap(Level level,com.sora.splineroads.graph.Point3 p,Set<com.sora.splineroads.graph.RoadSnapping.Mode> modes,double radius){
        return snap(level,p,modes,radius,id->true);
    }
    public static com.sora.splineroads.graph.RoadSnapping.Hit snap(Level level,com.sora.splineroads.graph.Point3 p,Set<com.sora.splineroads.graph.RoadSnapping.Mode> modes,double radius,java.util.function.Predicate<UUID> allowed){
        return snap(level,p,modes,radius,allowed,false);
    }
    public static com.sora.splineroads.graph.RoadSnapping.Hit snap(Level level,com.sora.splineroads.graph.Point3 p,Set<com.sora.splineroads.graph.RoadSnapping.Mode> modes,double radius,java.util.function.Predicate<UUID> allowed,boolean motorOnly){
        var index=active.get(level);if(index==null)return null;
        var roads=index.query(p.x()-radius,p.z()-radius,p.x()+radius,p.z()+radius).stream().map(SpatialRoads.Geometry::segment).filter(s->allowed.test(s.edge().id())).toList();
        return com.sora.splineroads.graph.RoadSnapping.find(p,roads,modes,radius,motorOnly);
    }
    private static double navigationHeight(net.minecraft.world.level.BlockGetter view,net.minecraft.core.BlockPos feet){
        Level level;
        if(view instanceof Level world)level=world;
        else if(view instanceof net.minecraft.world.level.PathNavigationRegion region){
            var chunk=region.getChunkForCollisions(feet.getX()>>4,feet.getZ()>>4);
            if(!(chunk instanceof net.minecraft.world.level.chunk.LevelChunk lc)||chunk instanceof net.minecraft.world.level.chunk.EmptyLevelChunk)return Double.NaN;
            level=lc.getLevel();
        }else return Double.NaN;
        var index=active.get(level);if(index==null)return Double.NaN;
        var edges=index.in(net.minecraft.world.level.ChunkPos.asLong(feet.getX()>>4,feet.getZ()>>4));if(edges.isEmpty())return Double.NaN;
        double x=feet.getX()+.5,z=feet.getZ()+.5,top=feet.getY()+.5;
        var probe=new AABB(x-1e-7,top-1,z-1e-7,x+1e-7,top+1e-7,z+1e-7);
        double floor=Double.NEGATIVE_INFINITY;
        for(var shape:index.collisionShapes(level,probe)){double y=shape.bounds().maxY;if(y<=top+1e-7)floor=Math.max(floor,y);}
        return floor>top-1+1e-7?floor:Double.NaN;
    }
    public static boolean targetAir(boolean vanilla,Level level,net.minecraft.core.BlockPos at){
        if(!vanilla)return false;
        return Double.isNaN(navigationHeight(level,at));
    }
    public static net.minecraft.core.BlockPos navTarget(Level level,net.minecraft.core.BlockPos at){
        if(!level.getBlockState(at).isAir()||!Double.isNaN(navigationHeight(level,at)))return at;
        var above=at.above();return Double.isNaN(navigationHeight(level,above))?at:above;
    }
    public static double floor(double vanilla,net.minecraft.world.level.BlockGetter view,net.minecraft.core.BlockPos at){
        double deck=navigationHeight(view,at);return Double.isNaN(deck)?vanilla:Math.max(vanilla,deck);
    }
    public static net.minecraft.world.level.pathfinder.BlockPathTypes pathType(net.minecraft.world.level.pathfinder.BlockPathTypes vanilla,net.minecraft.world.level.BlockGetter view,net.minecraft.core.BlockPos at){
        if(vanilla!=net.minecraft.world.level.pathfinder.BlockPathTypes.OPEN)return vanilla;
        return Double.isNaN(navigationHeight(view,at.above()))?vanilla:net.minecraft.world.level.pathfinder.BlockPathTypes.BLOCKED;
    }
    /** The same indexed road and roof columns used by vanilla rain, at sub-block height. */
    public static void copyRoadRainTops(Level level,int chunkX,int chunkZ,double[] target){
        var index=active.get(level);
        if(index==null)Arrays.fill(target,Double.NEGATIVE_INFINITY);else index.copyRainTops(chunkX,chunkZ,target);
    }
    public static long roadRainStamp(Level level,int chunkX,int chunkZ){
        var index=active.get(level);return index==null?0:index.rainStamp(chunkX,chunkZ);
    }
    public static int weatherHeight(int vanilla,Level level,net.minecraft.world.level.levelgen.Heightmap.Types type,int x,int z){
        if(type!=net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING)return vanilla;
        var index=active.get(level);if(index==null)return vanilla;
        return Math.max(vanilla,(int)Math.ceil(index.precipitationSurface(x,z)-1e-7));
    }
    public static net.minecraft.world.phys.shapes.VoxelShape rainSplashShape(net.minecraft.world.level.block.state.BlockState block,
            net.minecraft.world.level.BlockGetter world,net.minecraft.core.BlockPos pos){
        var vanilla=block.getCollisionShape(world,pos);
        if(!(world instanceof Level level))return vanilla;
        var index=active.get(level);if(index==null)return vanilla;
        double top=index.precipitationSurface(pos.getX(),pos.getZ())-pos.getY();
        if(top<=0||top>1.000001)return vanilla;
        return net.minecraft.world.phys.shapes.Shapes.or(vanilla,net.minecraft.world.phys.shapes.Shapes.box(0,0,0,1,Math.min(top,1),1));
    }
    /** A release-time visibility snapshot; selection never traverses every road for each boundary sample. */
    public static MarkingVisibility markingVisibility(Level level,com.sora.splineroads.graph.Point3 eye,com.sora.splineroads.graph.Point3 forward,
            double minX,double minZ,double maxX,double maxZ,java.util.function.Predicate<UUID> drawn){
        return MarkingVisibility.collect(active.get(level),eye,forward,minX,minZ,maxX,maxZ,drawn);
    }
    public static Vec3 pick(Level level,Vec3 from,Vec3 direction,double max){
        var idx=active.get(level);if(idx==null)return null;
        var to=from.add(direction.scale(max));var origin=new com.sora.splineroads.graph.Point3(from.x,from.y,from.z);
        var ray=new com.sora.splineroads.graph.Point3(direction.x,direction.y,direction.z);
        var found=idx.query(Math.min(from.x,to.x),Math.min(from.z,to.z),Math.max(from.x,to.x),Math.max(from.z,to.z));
        double d=Double.POSITIVE_INFINITY;var hubs=new HashSet<com.sora.splineroads.graph.RoadJunctions.Hub>();
        for(var g:found){for(var face:idx.solid(g.segment().edge().id()))d=Math.min(d,face.ray(origin,ray));idx.gatherHubs(g,hubs);}
        for(var hub:hubs)for(var face:hub.deck())d=Math.min(d,face.ray(origin,ray));
        return d<=max+1e-5?from.add(direction.scale(d)):null;
    }
    /** Null means no SR triangle at this height. An empty key means the camera
     * sees the back of the support, so placement must not fall back to a block. */
    static String decorationSupport(Level level,com.sora.splineroads.graph.Point3 contact,com.sora.splineroads.graph.Point3 eye){
        var index=active.get(level);if(index==null)return null;
        var origin=contact.add(new com.sora.splineroads.graph.Point3(0,.01,0));
        var owners=new TreeMap<UUID,Boolean>();var hubs=new HashSet<com.sora.splineroads.graph.RoadJunctions.Hub>();
        for(var g:index.query(contact.x(),contact.z(),contact.x(),contact.z())){
            var id=g.segment().edge().id();supportFaces(owners,id,index.solid(id),origin,eye);index.gatherHubs(g,hubs);
        }
        for(var hub:hubs)supportFaces(owners,hub.node().id(),hub.deck(),origin,eye);
        if(owners.isEmpty())return null;
        var owner=owners.firstEntry();return owner.getValue()?owner.getKey().toString():"";
    }
    private static void supportFaces(Map<UUID,Boolean> owners,UUID id,Iterable<RoadEnvelope.Deck> faces,
                                     com.sora.splineroads.graph.Point3 origin,com.sora.splineroads.graph.Point3 eye){
        var down=new com.sora.splineroads.graph.Point3(0,-1,0);
        for(var face:faces)if(Math.abs(face.ray(origin,down)-.01)<.005){
            owners.merge(id,eye==null||face.above(eye),Boolean::logicalOr);
        }
    }
    static double decorationTop(Level level,AABB box,double contact){
        var index=active.get(level);if(index==null)return contact;
        var clip=new CollisionColumnRaster.Clip();var hubs=new HashSet<com.sora.splineroads.graph.RoadJunctions.Hub>();
        double top=contact;
        for(var g:index.query(box.minX,box.minZ,box.maxX,box.maxZ)){
            for(var face:index.solid(g.segment().edge().id()))top=Math.max(top,decorationTop(face,clip,box));
            index.gatherHubs(g,hubs);
        }
        for(var hub:hubs)for(var face:hub.deck())top=Math.max(top,decorationTop(face,clip,box));
        return top;
    }
    private static double decorationTop(RoadEnvelope.Deck face,CollisionColumnRaster.Clip clip,AABB box){
        clip.face(face);
        if(!clip.heights(box.minX,box.minZ,box.maxX,box.maxZ)||clip.low-face.thickness()>=box.maxY)return Double.NEGATIVE_INFINITY;
        return clip.high;
    }
    /** Top of a road slab containing the support point; overhead decks across an air gap are excluded. */
    static double containingDeckTop(Level level,com.sora.splineroads.graph.Point3 foot){
        var index=active.get(level);if(index==null)return Double.NEGATIVE_INFINITY;
        double top=Double.NEGATIVE_INFINITY;var up=new com.sora.splineroads.graph.Point3(0,1,0);
        var hubs=new HashSet<com.sora.splineroads.graph.RoadJunctions.Hub>();
        for(var road:index.query(foot.x(),foot.z(),foot.x(),foot.z())){
            for(var face:index.solid(road.segment().edge().id())){
                double rise=face.ray(foot,up);
                if(rise<=face.thickness()+.002)top=Math.max(top,foot.y()+rise);
            }
            index.gatherHubs(road,hubs);
        }
        for(var hub:hubs)for(var face:hub.deck()){
            double rise=face.ray(foot,up);
            if(rise<=face.thickness()+.002)top=Math.max(top,foot.y()+rise);
        }
        return top;
    }
    public record RoadHit(UUID id,double distance){}
    public static List<RoadHit> roadHits(Level level,Vec3 from,Vec3 direction,double max,java.util.function.Predicate<UUID> allowed){
        var index=active.get(level);if(index==null)return List.of();
        var to=from.add(direction.scale(max));
        var origin=new com.sora.splineroads.graph.Point3(from.x,from.y,from.z);
        var ray=new com.sora.splineroads.graph.Point3(direction.x,direction.y,direction.z);
        var roads=index.query(Math.min(from.x,to.x),Math.min(from.z,to.z),Math.max(from.x,to.x),Math.max(from.z,to.z));
        var hits=new HashMap<UUID,Double>();var hubs=new HashSet<com.sora.splineroads.graph.RoadJunctions.Hub>();
        for(var road:roads){
            UUID id=road.segment().edge().id();if(!allowed.test(id))continue;
            double distance=Double.POSITIVE_INFINITY;
            for(var face:index.solid(id))distance=Math.min(distance,face.ray(origin,ray));
            for(var face:road.fittings())distance=Math.min(distance,face.ray(origin,ray));
            for(var face:index.roadsideContacts(id))distance=Math.min(distance,face.ray(origin,ray));
            if(distance<=max+1e-6)hits.put(id,distance);
            index.gatherHubs(road,hubs);
        }
        for(var hub:hubs){
            double distance=Double.POSITIVE_INFINITY;
            for(var face:hub.deck())distance=Math.min(distance,face.ray(origin,ray));
            if(distance<=max+1e-6)for(var id:hub.cuts().keySet())if(allowed.test(id))hits.merge(id,distance,Math::min);
        }
        return hits.entrySet().stream().map(e->new RoadHit(e.getKey(),e.getValue()))
            .sorted(Comparator.comparingDouble(RoadHit::distance).thenComparing(RoadHit::id)).toList();
    }
    /** Vettura reads LevelChunk directly. Only its query sees this transient state. */
    public static BlockState vehicleState(BlockState actual,Level level,BlockPos pos){
        if(!actual.isAir()&&(!actual.canBeReplaced()||!actual.getCollisionShape(level,pos).isEmpty()))return actual;
        return vehicleProbeCell(level,pos).isEmpty()?actual:RoadCollisionBlocks.SHAPED.get().defaultBlockState();
    }
    /** The caller has already read the native state. Capture its exact shape for this probe. */
    public static VoxelShape vehicleSample(BlockState actual,Level level,BlockPos pos){
        if(!actual.isAir()){
            if(actual.is(RoadCollisionBlocks.SHAPED.get()))return RoadCollisionBlocks.shapedCell(level,pos);
            if(!actual.canBeReplaced()||!actual.getCollisionShape(level,pos).isEmpty())return null;
        }
        var shape=vehicleProbeCell(level,pos);
        return shape.isEmpty()?null:shape;
    }
    public static BlockState vehicleState(BlockState actual,VoxelShape sample){
        return sample==null||RoadCollisionBlocks.isDeck(actual)?actual:RoadCollisionBlocks.SHAPED.get().defaultBlockState();
    }
    public static VoxelShape vehicleShape(BlockState state,BlockGetter level,BlockPos pos,VoxelShape sample){
        return sample==null?state.getCollisionShape(level,pos):sample;
    }
    public static VoxelShape vehicleProbeCell(Level level,BlockPos pos){
        var index=active.get(level);
        return index==null||index.vehicles==null?net.minecraft.world.phys.shapes.Shapes.empty():index.vehicles.probe(level,index,pos);
    }
    public static net.minecraft.world.phys.shapes.VoxelShape vehicleCell(Level level,net.minecraft.core.BlockPos pos){
        var index=active.get(level);
        return index==null||index.vehicles==null?net.minecraft.world.phys.shapes.Shapes.empty():index.vehicles.at(pos);
    }
    public static Iterable<net.minecraft.world.phys.shapes.VoxelShape> blockShapes(
            Iterable<net.minecraft.world.phys.shapes.VoxelShape> vanilla,net.minecraft.world.level.CollisionGetter view,AABB box,Entity entity){
        if(entity!=null&&"vettura".equals(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getRootVehicle().getType()).getNamespace()))return vanilla;
        if(!(view instanceof Level level))return vanilla;
        if(entity instanceof net.minecraft.world.entity.player.Player){
            vanilla=StreetDecorStore.contacts(vanilla,level,box);
            vanilla=TollGates.contacts(vanilla,level,box);
        }
        var index=active.get(level);if(index==null||index.empty())return vanilla;
        var extra=index.collisionShapes(level,box);
        return extra.isEmpty()?vanilla:com.google.common.collect.Iterables.concat(vanilla,extra);
    }
    public static final class FixtureRay extends net.minecraft.world.level.ClipContext {
        public FixtureRay(Vec3 from,Vec3 to,Entity entity){super(from,to,Block.COLLIDER,Fluid.NONE,entity);}
        @Override public net.minecraft.world.phys.shapes.VoxelShape getBlockShape(net.minecraft.world.level.block.state.BlockState state,net.minecraft.world.level.BlockGetter view,net.minecraft.core.BlockPos pos){
            return com.sora.splineroads.RoadCollisionBlocks.isDeck(state)?net.minecraft.world.phys.shapes.Shapes.empty():super.getBlockShape(state,view,pos);
        }
    }
    public static BlockHitResult clip(BlockHitResult vanilla,net.minecraft.world.level.BlockGetter view,net.minecraft.world.level.ClipContext context){
        if(context instanceof FixtureRay||!(view instanceof Level level))return vanilla;
        var index=active.get(level);if(index==null||index.empty())return vanilla;
        var from=context.getFrom();var to=vanilla.getType()==HitResult.Type.MISS?context.getTo():vanilla.getLocation();
        if(from.distanceToSqr(to)<1e-12||context.getBlockShape(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),view,net.minecraft.core.BlockPos.containing(from)).isEmpty())return vanilla;
        java.util.function.BiFunction<SpatialRoads,net.minecraft.core.BlockPos,BlockHitResult> visit=(roads,pos)->{
            BlockHitResult nearest=null;double best=Double.POSITIVE_INFINITY;
            for(var shape:roads.columnShapes(level,pos.getX(),pos.getZ(),Math.min(from.y,to.y),Math.max(from.y,to.y))){
                var contact=shape.clip(from,to,net.minecraft.core.BlockPos.ZERO);if(contact==null)continue;
                var at=contact.getLocation();var dir=contact.getDirection();
                var cell=net.minecraft.core.BlockPos.containing(at.x-dir.getStepX()*1e-7,at.y-dir.getStepY()*1e-7,at.z-dir.getStepZ()*1e-7);
                double d=from.distanceToSqr(at);if(d<best){best=d;nearest=new BlockHitResult(at,dir,cell,contact.isInside());}
            }
            return nearest;
        };
        var a=new Vec3(from.x,0,from.z);var b=new Vec3(to.x,0,to.z);
        var hit=a.equals(b)?visit.apply(index,net.minecraft.core.BlockPos.containing(a)):
                net.minecraft.world.level.BlockGetter.traverseBlocks(a,b,index,visit,roads->(BlockHitResult)null);
        return hit==null?vanilla:hit;
    }
    private ContinuousCollision(){}
}

