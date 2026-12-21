package com.sora.splineroads.editor;

import com.google.common.collect.Iterables;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.client.CityEditor;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.JunctionFaces;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailCrossings;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.RoadSnapping;
import com.sora.splineroads.graph.SlowCrossings;
import com.sora.splineroads.graph.TunnelRoofContact;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.ChunkEvent.Load;
import net.minecraftforge.event.level.LevelEvent.Unload;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

@EventBusSubscriber(modid = "splineroads")
public final class ContinuousCollision {
   private static final double SKIN = 1.0E-5;
   private static final Map<Level, SpatialRoads> active = Collections.synchronizedMap(new WeakHashMap<>());
   private static final Map<Level, ConcurrentMap<Long, Long>> watched = Collections.synchronizedMap(new WeakHashMap<>());
   private static final AtomicLong sequence = new AtomicLong();
   private static final Map<Level, Set<Entity>> vehiclesInLevel = Collections.synchronizedMap(new WeakHashMap<>());

   static Map<Long, Long> snapshot(Level level, Collection<SpatialRoads.Geometry> geometries) {
      return snapshot(level, geometries, List.of());
   }

   static Map<Long, Long> snapshot(Level level, Collection<SpatialRoads.Geometry> geometries, Collection<BlockPos> ownedPositions) {
      ConcurrentMap<Long, Long> keys = watched.computeIfAbsent(level, k -> new ConcurrentHashMap<>());
      HashMap<Long, Long> result = new HashMap<>();

      for (SpatialRoads.Geometry g : geometries) {
         for (long chunk : g.chunks()) {
            result.put(chunk, keys.computeIfAbsent(chunk, k -> sequence.incrementAndGet()));
         }
      }

      for (BlockPos pos : ownedPositions) {
         long chunk = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
         if (!result.containsKey(chunk)) {
            result.put(chunk, keys.computeIfAbsent(chunk, k -> sequence.incrementAndGet()));
         }
      }

      return Map.copyOf(result);
   }

   static boolean current(Level level, Map<Long, Long> snapshot) {
      ConcurrentMap<Long, Long> keys = watched.get(level);
      return keys != null && snapshot.entrySet().stream().allMatch(e -> e.getValue().equals(keys.get(e.getKey())));
   }

   static void bind(Level level, SpatialRoads index) {
      SpatialRoads previous = active.put(level, index);
      if (previous != null && previous != index) {
         previous.close();
      }

      if (index.vehicles == null && ModList.get().isLoaded("vettura")) {
         index.initializeVehicles();
      }
   }

   static Collection<Entity> trackedVehicles(Level level) {
      Set<Entity> set = vehiclesInLevel.get(level);
      if (set == null) {
         return List.of();
      } else {
         synchronized (set) {
            return List.copyOf(set);
         }
      }
   }

   @SubscribeEvent
   public static void vehicleJoined(EntityJoinLevelEvent event) {
      Entity entity = event.getEntity();
      if ("vettura".equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace())) {
         vehiclesInLevel.computeIfAbsent(event.getLevel(), k -> Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()))).add(entity);
      }
   }

   @SubscribeEvent
   public static void vehicleLeft(EntityLeaveLevelEvent event) {
      Set<Entity> set = vehiclesInLevel.get(event.getLevel());
      if (set != null) {
         set.remove(event.getEntity());
      }
   }

   public static void prepareVehicles(Level level) {
      prepareVehicles(level, false);
   }

   static void prepareVehicles(Level level, boolean finishAll) {
      SpatialRoads index = active.get(level);
      if (index != null) {
         if (index.vehicles == null && ModList.get().isLoaded("vettura")) {
            index.initializeVehicles();
         }

         if (index.vehicles != null) {
            index.vehicles.flush(level, index, finishAll);
         }
      }
   }

   public static void clientSurface(Level level, RoadGraph.Segment s) {
      SpatialRoads index = active.computeIfAbsent(level, k -> new SpatialRoads(true));
      if (index.vehicles == null && ModList.get().isLoaded("vettura")) {
         index.initializeVehicles();
      }

      index.install(s);
   }

   public static void clientSnapshot(Level level, SpatialRoads prepared) {
      SpatialRoads previous = active.get(level);
      prepared.adoptClient(previous);
      active.put(level, prepared);
      if (previous != null) {
         previous.close();
      }

      if (prepared.vehicles == null && ModList.get().isLoaded("vettura")) {
         prepared.initializeVehicles();
      }
   }

   public static boolean derivedClient(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index != null && index.derivedClient(id);
   }

   public static JunctionFaces preparedSurface(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? null : index.preparedSurface(id);
   }

   @SubscribeEvent
   public static void levelUnloaded(Unload event) {
      if (event.getLevel() instanceof Level level) {
         SpatialRoads index = active.remove(level);
         if (index != null) {
            index.close();
         }

         watched.remove(level);
         vehiclesInLevel.remove(level);
         if (level instanceof ServerLevel server) {
            EditorChunkView.levelRemoved(server);
         }
      }
   }

   public static long renderEpoch(Level level) {
      SpatialRoads index = active.get(level);
      return index == null ? 0L : index.epoch();
   }

   public static long renderStamp(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? 0L : index.renderStamp(id);
   }

   public static long renderGeometryStamp(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? 0L : index.renderGeometryStamp(level, id);
   }

   public static void serverLight(ChunkSource source, SectionPos pos) {
      if (source.getLevel() instanceof ServerLevel level) {
         EditorChunkView.lightChanged(level, pos.chunk().toLong());
      }
   }

   public static void clientLight(ChunkSource source, SectionPos pos) {
      CityEditor.previewLightChanged(pos.x(), pos.z());
      if (source.getLevel() instanceof Level level) {
         SpatialRoads index = active.get(level);
         if (index != null) {
            index.lightChanged(pos.chunk().toLong());
         }
      }
   }

   public static void clientRemove(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      if (index != null) {
         index.remove(id);
      }
   }

   public static void terrainChanged(BlockState old, LevelChunk chunk, BlockPos at) {
      if (old != null && old != chunk.getBlockState(at)) {
         if (chunk.getLevel() instanceof ServerLevel server) {
            EditorChunkView.blocksChanged(server, chunk.getPos().toLong());
         }

         ConcurrentMap<Long, Long> keys = watched.get(chunk.getLevel());
         if (keys != null) {
            keys.computeIfPresent(chunk.getPos().toLong(), (k, v) -> sequence.incrementAndGet());
         }

         SpatialRoads index = active.get(chunk.getLevel());
         if (index != null) {
            long key = chunk.getPos().toLong();
            index.blockChanged(key);
            if (index.vehicles != null && old != chunk.getBlockState(at)) {
               index.vehicles.terrainChanged(at, key);
            }
         }
      }
   }

   @SubscribeEvent
   public static void loaded(Load event) {
      changedChunk(event);
   }

   @SubscribeEvent
   public static void unloaded(net.minecraftforge.event.level.ChunkEvent.Unload event) {
      changedChunk(event);
   }

   private static void changedChunk(ChunkEvent event) {
      if (event.getLevel() instanceof Level level) {
         ConcurrentMap<Long, Long> keys = watched.get(level);
         if (keys != null) {
            keys.remove(event.getChunk().getPos().toLong());
         }

         if (level.isClientSide) {
            ChunkPos pos = event.getChunk().getPos();
            CityEditor.chunkAvailabilityChanged(pos.x, pos.z);
         }

         SpatialRoads index = active.get(level);
         if (index != null) {
            long chunk = event.getChunk().getPos().toLong();
            if (level.isClientSide) {
               index.clientChunkChanged(chunk);
            } else {
               index.terrainChanged(chunk);
            }

            if (index.vehicles != null) {
               index.vehicles.chunkChanged(chunk);
            }
         }
      }
   }

   public static RoadRibbon ribbon(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index != null && index.get(id) != null ? index.ribbon(id) : null;
   }

   public static long railApproachVersion(Level level, UUID alignment) {
      SpatialRoads index = active.get(level);
      return index == null ? 0L : index.railApproachVersion(alignment);
   }

   public static RailCrossings.Approaches railApproaches(Level level, RoadGraph.Segment road, RoadRibbon path) {
      SpatialRoads index = active.get(level);
      return index != null && index.get(road.edge().id()) != null ? index.railApproaches(road, path) : RailCrossings.Approaches.local(road, path);
   }

   public static Set<UUID> incidentRoads(Level level, UUID node) {
      SpatialRoads index = active.get(level);
      return index == null ? Set.of() : Set.copyOf(index.incident(node));
   }

   public static Set<UUID> dividerRoad(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? Set.of() : index.dividerRoad(id);
   }

   public static Set<UUID> authoredRoad(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? Set.of() : index.authoredRoad(id);
   }

   public static Map<Integer, List<RoadEnvelope.Deck>> laneMasks(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? Map.of() : index.laneMasks(id);
   }

   public static List<SlowCrossings.Mark> slowCrossings(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? List.of() : index.slowCrossings(id);
   }

   public static List<RoadEnvelope.Deck> goreMasks(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? List.of() : index.goreMasks(id);
   }

   public static List<RoadEnvelope.Deck> mouthPaint(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? List.of() : index.mouthPaint(id);
   }

   public static List<RoadFixtures.Part> fixtures(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index != null && index.get(id) != null ? index.fixtures(id) : List.of();
   }

   public static RoadJunctions.Hub hub(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      return index == null ? null : index.hub(id);
   }

   public static Collection<RoadJunctions.Hub> hubs(Level level) {
      SpatialRoads index = active.get(level);
      return (Collection<RoadJunctions.Hub>)(index == null ? List.of() : index.hubs());
   }

   public static List<BoundaryMesh.Face> boundary(Level level, UUID id) {
      SpatialRoads index = active.get(level);
      SpatialRoads.Geometry g = index == null ? null : index.get(id);
      return g == null ? List.of() : index.boundary(level, g).faces();
   }

   public static List<BoundaryMesh.Face> preview(
      Level level, RoadRibbon ribbon, CrossSection profile, RoadGraph.Structure structure, BoundaryMesh.Policy left, BoundaryMesh.Policy right
   ) {
      return preview(level, ribbon, profile, structure, left, right, RoadCut.Layout.NONE);
   }

   public static List<BoundaryMesh.Face> preview(
      Level level,
      RoadRibbon ribbon,
      CrossSection profile,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      RoadCut.Layout lining
   ) {
      return preview(level, ribbon, profile, structure, left, right, lining, null);
   }

   public static List<BoundaryMesh.Face> preview(
      Level level,
      RoadRibbon ribbon,
      CrossSection profile,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      RoadCut.Layout lining,
      UUID sourceRoad
   ) {
      ArrayList<RoadEnvelope.Deck> decks = new ArrayList<>(RoadEnvelope.decks(ribbon, profile, 5.0));
      SpatialRoads index = active.get(level);
      ArrayList<TunnelRoofContact.Shell> roofNeighbors = new ArrayList<>();
      SpatialRoads.Geometry source = index != null && sourceRoad != null ? index.get(sourceRoad) : null;
      List<RoadFixtures.Part> fixtures = source == null ? List.of() : source.fixtures();
      List<Point3> centers = ribbon.stations().stream().map(RoadRibbon.Station::center).toList();
      double pad = profile.width() / 2.0 + Math.max(left.maximumReach(), right.maximumReach()) + 1.6;
      if (index != null) {
         AABB bounds = AABB.ofSize(new Vec3(centers.get(0).x(), centers.get(0).y(), centers.get(0).z()), 0.0, 0.0, 0.0);

         for (Point3 p : centers) {
            bounds = bounds.minmax(AABB.ofSize(new Vec3(p.x(), p.y(), p.z()), 0.0, 0.0, 0.0));
         }

         for (SpatialRoads.Geometry other : index.query(bounds.minX - pad, bounds.minZ - pad, bounds.maxX + pad, bounds.maxZ + pad)) {
            decks.addAll(other.decks());
            RoadGraph.Edge edge = other.segment().edge();
            if (source != null
               && !edge.id().equals(sourceRoad)
               && (edge.structure().tunnel() || edge.excavation().spans().stream().anyMatch(RoadCut.Span::roof))) {
               roofNeighbors.add(new TunnelRoofContact.Shell(other.fixtures(), edge.profile().width()));
            }
         }
      }

      return WorldBoundary.compute(
            level,
            ribbon,
            profile,
            structure,
            left,
            right,
            decks,
            0L,
            lining,
            fixtures,
            roofNeighbors,
            source == null ? null : source.segment().edge().interchange()
         )
         .faces();
   }

   public static RoadSnapping.Hit snap(Level level, Point3 p, Set<RoadSnapping.Mode> modes, double radius) {
      return snap(level, p, modes, radius, id -> true);
   }

   public static RoadSnapping.Hit snap(Level level, Point3 p, Set<RoadSnapping.Mode> modes, double radius, Predicate<UUID> allowed) {
      return snap(level, p, modes, radius, allowed, false);
   }

   public static RoadSnapping.Hit snap(Level level, Point3 p, Set<RoadSnapping.Mode> modes, double radius, Predicate<UUID> allowed, boolean motorOnly) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return null;
      } else {
         List<RoadGraph.Segment> roads = index.query(p.x() - radius, p.z() - radius, p.x() + radius, p.z() + radius)
            .stream()
            .map(SpatialRoads.Geometry::segment)
            .filter(s -> allowed.test(s.edge().id()))
            .toList();
         return RoadSnapping.find(p, roads, modes, radius, motorOnly);
      }
   }

   private static double navigationHeight(BlockGetter view, BlockPos feet) {
      Level level;
      if (view instanceof Level world) {
         level = world;
      } else {
         if (!(view instanceof PathNavigationRegion region)) {
            return Double.NaN;
         }

         BlockGetter chunk = region.getChunkForCollisions(feet.getX() >> 4, feet.getZ() >> 4);
         if (!(chunk instanceof LevelChunk lc) || chunk instanceof EmptyLevelChunk) {
            return Double.NaN;
         }

         level = lc.getLevel();
      }

      SpatialRoads index = active.get(level);
      if (index == null) {
         return Double.NaN;
      } else {
         Set<UUID> edges = index.in(ChunkPos.asLong(feet.getX() >> 4, feet.getZ() >> 4));
         if (edges.isEmpty()) {
            return Double.NaN;
         } else {
            double x = feet.getX() + 0.5;
            double z = feet.getZ() + 0.5;
            double top = feet.getY() + 0.5;
            AABB probe = new AABB(x - 1.0E-7, top - 1.0, z - 1.0E-7, x + 1.0E-7, top + 1.0E-7, z + 1.0E-7);
            double floor = Double.NEGATIVE_INFINITY;

            for (VoxelShape shape : index.collisionShapes(level, probe)) {
               double y = shape.bounds().maxY;
               if (y <= top + 1.0E-7) {
                  floor = Math.max(floor, y);
               }
            }

            return floor > top - 1.0 + 1.0E-7 ? floor : Double.NaN;
         }
      }
   }

   public static boolean targetAir(boolean vanilla, Level level, BlockPos at) {
      return !vanilla ? false : Double.isNaN(navigationHeight(level, at));
   }

   public static BlockPos navTarget(Level level, BlockPos at) {
      if (level.getBlockState(at).isAir() && Double.isNaN(navigationHeight(level, at))) {
         BlockPos above = at.above();
         return Double.isNaN(navigationHeight(level, above)) ? at : above;
      } else {
         return at;
      }
   }

   public static double floor(double vanilla, BlockGetter view, BlockPos at) {
      double deck = navigationHeight(view, at);
      return Double.isNaN(deck) ? vanilla : Math.max(vanilla, deck);
   }

   public static BlockPathTypes pathType(BlockPathTypes vanilla, BlockGetter view, BlockPos at) {
      if (vanilla != BlockPathTypes.OPEN) {
         return vanilla;
      } else {
         return Double.isNaN(navigationHeight(view, at.above())) ? vanilla : BlockPathTypes.BLOCKED;
      }
   }

   public static void copyRoadRainTops(Level level, int chunkX, int chunkZ, double[] target) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         Arrays.fill(target, Double.NEGATIVE_INFINITY);
      } else {
         index.copyRainTops(chunkX, chunkZ, target);
      }
   }

   public static boolean openRoadChunk(Level level, long chunk) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return false;
      } else {
         Set<UUID> roads = index.in(chunk);
         if (roads.isEmpty()) {
            return false;
         } else {
            for (UUID id : roads) {
               SpatialRoads.Geometry geometry = index.get(id);
               if (geometry == null) {
                  return false;
               }

               RoadGraph.Edge edge = geometry.segment().edge();
               if (edge.structure().tunnel()) {
                  return false;
               }

               for (RoadCut.Span span : edge.excavation().spans()) {
                  if (span.roof()) {
                     return false;
                  }
               }
            }

            return true;
         }
      }
   }

   public static long roadRainStamp(Level level, int chunkX, int chunkZ) {
      SpatialRoads index = active.get(level);
      return index == null ? 0L : index.rainStamp(chunkX, chunkZ);
   }

   public static int weatherHeight(int vanilla, Level level, Types type, int x, int z) {
      if (type != Types.MOTION_BLOCKING) {
         return vanilla;
      } else {
         SpatialRoads index = active.get(level);
         return index == null ? vanilla : Math.max(vanilla, (int)Math.ceil(index.precipitationSurface(x, z) - 1.0E-7));
      }
   }

   public static VoxelShape rainSplashShape(BlockState block, BlockGetter world, BlockPos pos) {
      VoxelShape vanilla = block.getCollisionShape(world, pos);
      if (world instanceof Level level) {
         SpatialRoads index = active.get(level);
         if (index == null) {
            return vanilla;
         } else {
            double top = index.precipitationSurface(pos.getX(), pos.getZ()) - pos.getY();
            return !(top <= 0.0) && !(top > 1.000001) ? Shapes.or(vanilla, Shapes.box(0.0, 0.0, 0.0, 1.0, Math.min(top, 1.0), 1.0)) : vanilla;
         }
      } else {
         return vanilla;
      }
   }

   public static MarkingVisibility markingVisibility(
      Level level, Point3 eye, Point3 forward, double minX, double minZ, double maxX, double maxZ, Predicate<UUID> drawn
   ) {
      return MarkingVisibility.collect(active.get(level), eye, forward, minX, minZ, maxX, maxZ, drawn);
   }

   public static Vec3 pick(Level level, Vec3 from, Vec3 direction, double max) {
      SpatialRoads idx = active.get(level);
      if (idx == null) {
         return null;
      } else {
         Vec3 to = from.add(direction.scale(max));
         Point3 origin = new Point3(from.x, from.y, from.z);
         Point3 ray = new Point3(direction.x, direction.y, direction.z);
         List<SpatialRoads.Geometry> found = idx.query(Math.min(from.x, to.x), Math.min(from.z, to.z), Math.max(from.x, to.x), Math.max(from.z, to.z));
         double d = Double.POSITIVE_INFINITY;
         HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

         for (SpatialRoads.Geometry g : found) {
            for (RoadEnvelope.Deck face : idx.solid(g.segment().edge().id())) {
               d = Math.min(d, face.ray(origin, ray));
            }

            idx.gatherHubs(g, hubs);
         }

         for (RoadJunctions.Hub hub : hubs) {
            for (RoadEnvelope.Deck face : hub.deck()) {
               d = Math.min(d, face.ray(origin, ray));
            }
         }

         return d <= max + 1.0E-5 ? from.add(direction.scale(d)) : null;
      }
   }

   static String decorationSupport(Level level, Point3 contact, Point3 eye) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return null;
      } else {
         Point3 origin = contact.add(new Point3(0.0, 0.01, 0.0));
         TreeMap<UUID, Boolean> owners = new TreeMap<>();
         HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

         for (SpatialRoads.Geometry g : index.query(contact.x(), contact.z(), contact.x(), contact.z())) {
            UUID id = g.segment().edge().id();
            supportFaces(owners, id, index.solid(id), origin, eye);
            index.gatherHubs(g, hubs);
         }

         for (RoadJunctions.Hub hub : hubs) {
            supportFaces(owners, hub.node().id(), hub.deck(), origin, eye);
         }

         if (owners.isEmpty()) {
            return null;
         } else {
            Entry<UUID, Boolean> owner = owners.firstEntry();
            return owner.getValue() ? owner.getKey().toString() : "";
         }
      }
   }

   private static void supportFaces(Map<UUID, Boolean> owners, UUID id, Iterable<RoadEnvelope.Deck> faces, Point3 origin, Point3 eye) {
      Point3 down = new Point3(0.0, -1.0, 0.0);

      for (RoadEnvelope.Deck face : faces) {
         if (Math.abs(face.ray(origin, down) - 0.01) < 0.005) {
            owners.merge(id, eye == null || face.above(eye), Boolean::logicalOr);
         }
      }
   }

   static double decorationTop(Level level, AABB box, double contact) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return contact;
      } else {
         CollisionColumnRaster.Clip clip = new CollisionColumnRaster.Clip();
         HashSet<RoadJunctions.Hub> hubs = new HashSet<>();
         double top = contact;

         for (SpatialRoads.Geometry g : index.query(box.minX, box.minZ, box.maxX, box.maxZ)) {
            for (RoadEnvelope.Deck face : index.solid(g.segment().edge().id())) {
               top = Math.max(top, decorationTop(face, clip, box));
            }

            index.gatherHubs(g, hubs);
         }

         for (RoadJunctions.Hub hub : hubs) {
            for (RoadEnvelope.Deck face : hub.deck()) {
               top = Math.max(top, decorationTop(face, clip, box));
            }
         }

         return top;
      }
   }

   private static double decorationTop(RoadEnvelope.Deck face, CollisionColumnRaster.Clip clip, AABB box) {
      clip.face(face);
      return clip.heights(box.minX, box.minZ, box.maxX, box.maxZ) && !(clip.low - face.thickness() >= box.maxY) ? clip.high : Double.NEGATIVE_INFINITY;
   }

   static double containingDeckTop(Level level, Point3 foot) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return Double.NEGATIVE_INFINITY;
      } else {
         double top = Double.NEGATIVE_INFINITY;
         Point3 up = new Point3(0.0, 1.0, 0.0);
         HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

         for (SpatialRoads.Geometry road : index.query(foot.x(), foot.z(), foot.x(), foot.z())) {
            for (RoadEnvelope.Deck face : index.solid(road.segment().edge().id())) {
               double rise = face.ray(foot, up);
               if (rise <= face.thickness() + 0.002) {
                  top = Math.max(top, foot.y() + rise);
               }
            }

            index.gatherHubs(road, hubs);
         }

         for (RoadJunctions.Hub hub : hubs) {
            for (RoadEnvelope.Deck facex : hub.deck()) {
               double rise = facex.ray(foot, up);
               if (rise <= facex.thickness() + 0.002) {
                  top = Math.max(top, foot.y() + rise);
               }
            }
         }

         return top;
      }
   }

   public static List<ContinuousCollision.RoadHit> roadHits(Level level, Vec3 from, Vec3 direction, double max, Predicate<UUID> allowed) {
      SpatialRoads index = active.get(level);
      if (index == null) {
         return List.of();
      } else {
         Vec3 to = from.add(direction.scale(max));
         Point3 origin = new Point3(from.x, from.y, from.z);
         Point3 ray = new Point3(direction.x, direction.y, direction.z);
         List<SpatialRoads.Geometry> roads = index.query(Math.min(from.x, to.x), Math.min(from.z, to.z), Math.max(from.x, to.x), Math.max(from.z, to.z));
         HashMap<UUID, Double> hits = new HashMap<>();
         HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

         for (SpatialRoads.Geometry road : roads) {
            UUID id = road.segment().edge().id();
            if (allowed.test(id)) {
               double distance = Double.POSITIVE_INFINITY;

               for (RoadEnvelope.Deck face : index.solid(id)) {
                  distance = Math.min(distance, face.ray(origin, ray));
               }

               for (RoadEnvelope.Deck face : road.fittings()) {
                  distance = Math.min(distance, face.ray(origin, ray));
               }

               for (RoadEnvelope.Deck face : index.roadsideContacts(id)) {
                  distance = Math.min(distance, face.ray(origin, ray));
               }

               if (distance <= max + 1.0E-6) {
                  hits.put(id, distance);
               }

               index.gatherHubs(road, hubs);
            }
         }

         for (RoadJunctions.Hub hub : hubs) {
            double distance = Double.POSITIVE_INFINITY;

            for (RoadEnvelope.Deck face : hub.deck()) {
               distance = Math.min(distance, face.ray(origin, ray));
            }

            if (distance <= max + 1.0E-6) {
               for (UUID id : hub.cuts().keySet()) {
                  if (allowed.test(id)) {
                     hits.merge(id, distance, Math::min);
                  }
               }
            }
         }

         return hits.entrySet()
            .stream()
            .map(e -> new ContinuousCollision.RoadHit(e.getKey(), e.getValue()))
            .sorted(Comparator.comparingDouble(ContinuousCollision.RoadHit::distance).thenComparing(ContinuousCollision.RoadHit::id))
            .toList();
      }
   }

   public static BlockState vehicleState(BlockState actual, Level level, BlockPos pos) {
      if (actual.isAir() || actual.canBeReplaced() && actual.getCollisionShape(level, pos).isEmpty()) {
         return vehicleProbeCell(level, pos).isEmpty() ? actual : ((Block)RoadCollisionBlocks.SHAPED.get()).defaultBlockState();
      } else {
         return actual;
      }
   }

   public static VoxelShape vehicleSample(BlockState actual, Level level, BlockPos pos) {
      if (!actual.isAir()) {
         if (actual.is((Block)RoadCollisionBlocks.SHAPED.get())) {
            return RoadCollisionBlocks.shapedCell(level, pos);
         }

         if (!actual.canBeReplaced() || !actual.getCollisionShape(level, pos).isEmpty()) {
            return null;
         }
      }

      VoxelShape shape = vehicleProbeCell(level, pos);
      return shape.isEmpty() ? null : shape;
   }

   public static BlockState vehicleState(BlockState actual, VoxelShape sample) {
      return sample != null && !RoadCollisionBlocks.isDeck(actual) ? ((Block)RoadCollisionBlocks.SHAPED.get()).defaultBlockState() : actual;
   }

   public static VoxelShape vehicleShape(BlockState state, BlockGetter level, BlockPos pos, VoxelShape sample) {
      return sample == null ? state.getCollisionShape(level, pos) : sample;
   }

   public static VoxelShape sidewalk(BlockGetter view, BlockPos pos, VoxelShape raw) {
      if (view instanceof Level level) {
         SpatialRoads roads = active.get(level);
         return roads == null ? raw : roads.sidewalk(level, pos.getX(), pos.getY(), pos.getZ(), raw);
      } else {
         return raw;
      }
   }

   public static VoxelShape vehicleProbeCell(Level level, BlockPos pos) {
      SpatialRoads index = active.get(level);
      return index != null && index.vehicles != null ? index.vehicles.probe(level, index, pos) : Shapes.empty();
   }

   public static VoxelShape vehicleCell(Level level, BlockPos pos) {
      SpatialRoads index = active.get(level);
      return index != null && index.vehicles != null ? index.vehicles.at(pos) : Shapes.empty();
   }

   public static Iterable<VoxelShape> blockShapes(Iterable<VoxelShape> vanilla, CollisionGetter view, AABB box, Entity entity) {
      if (entity != null && "vettura".equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getRootVehicle().getType()).getNamespace())) {
         return vanilla;
      } else if (view instanceof Level level) {
         if (entity instanceof Player) {
            vanilla = StreetDecorStore.contacts(vanilla, level, box);
            vanilla = TollGates.contacts(vanilla, level, box);
         }

         SpatialRoads index = active.get(level);
         if (index != null && !index.empty()) {
            List<VoxelShape> extra = index.collisionShapes(level, box);
            return extra.isEmpty() ? vanilla : Iterables.concat(vanilla, extra);
         } else {
            return vanilla;
         }
      } else {
         return vanilla;
      }
   }

   public static BlockHitResult clip(BlockHitResult vanilla, BlockGetter view, ClipContext context) {
      if (!(context instanceof ContinuousCollision.FixtureRay) && view instanceof Level level) {
         SpatialRoads index = active.get(level);
         if (index != null && !index.empty()) {
            Vec3 from = context.getFrom();
            Vec3 to = vanilla.getType() == Type.MISS ? context.getTo() : vanilla.getLocation();
            if (!(from.distanceToSqr(to) < 1.0E-12) && !context.getBlockShape(Blocks.STONE.defaultBlockState(), view, BlockPos.containing(from)).isEmpty()) {
               BiFunction<SpatialRoads, BlockPos, BlockHitResult> visit = (roads, pos) -> {
                  BlockHitResult nearest = null;
                  double best = Double.POSITIVE_INFINITY;

                  for (VoxelShape shape : roads.columnShapes(level, pos.getX(), pos.getZ(), Math.min(from.y, to.y), Math.max(from.y, to.y))) {
                     BlockHitResult contact = shape.clip(from, to, BlockPos.ZERO);
                     if (contact != null) {
                        Vec3 at = contact.getLocation();
                        Direction dir = contact.getDirection();
                        BlockPos cell = BlockPos.containing(at.x - dir.getStepX() * 1.0E-7, at.y - dir.getStepY() * 1.0E-7, at.z - dir.getStepZ() * 1.0E-7);
                        double d = from.distanceToSqr(at);
                        if (d < best) {
                           best = d;
                           nearest = new BlockHitResult(at, dir, cell, contact.isInside());
                        }
                     }
                  }

                  return nearest;
               };
               Vec3 a = new Vec3(from.x, 0.0, from.z);
               Vec3 b = new Vec3(to.x, 0.0, to.z);
               BlockHitResult hit = a.equals(b)
                  ? visit.apply(index, BlockPos.containing(a))
                  : (BlockHitResult)BlockGetter.traverseBlocks(a, b, index, visit, roads -> (BlockHitResult)null);
               return hit == null ? vanilla : hit;
            } else {
               return vanilla;
            }
         } else {
            return vanilla;
         }
      } else {
         return vanilla;
      }
   }

   private ContinuousCollision() {
   }

   public static final class FixtureRay extends ClipContext {
      public FixtureRay(Vec3 from, Vec3 to, Entity entity) {
         super(from, to, net.minecraft.world.level.ClipContext.Block.COLLIDER, Fluid.NONE, entity);
      }

      public VoxelShape getBlockShape(BlockState state, BlockGetter view, BlockPos pos) {
         return RoadCollisionBlocks.isDeck(state) ? Shapes.empty() : super.getBlockShape(state, view, pos);
      }
   }

   public record RoadHit(UUID id, double distance) {
   }
}
