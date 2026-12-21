package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.Roundabouts;
import com.sora.splineroads.graph.SectionTransitions;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;

final class BakedRoadDecks {
   private static final int N = 8;
   private static final int Q = 4096;
   private static final ExecutorService PREPARATION = Executors.newSingleThreadExecutor(task -> {
      Thread thread = new Thread(task, "SplineRoads-baked-preview");
      thread.setDaemon(true);
      return thread;
   });

   private static Set<RoadEnvelope.Deck> faces(SpatialRoads index, Collection<SpatialRoads.Geometry> roads, boolean editBounds) {
      LinkedHashSet<RoadEnvelope.Deck> out = new LinkedHashSet<>();
      HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

      for (SpatialRoads.Geometry road : roads) {
         out.addAll(index.solid(road.segment().edge().id()));
         index.gatherHubs(road, hubs);
      }

      for (RoadJunctions.Hub hub : hubs) {
         out.addAll(hub.deck());
         if (editBounds) {
            index.addLandingBounds(hub, out);
         }
      }

      return out;
   }

   static BakedRoadDecks.Surfaces surfaces(GraphStorage store, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added) {
      HashSet<UUID> replaced = new HashSet<>();

      for (SpatialRoads.Geometry g : removed) {
         replaced.add(g.segment().edge().id());
      }

      LinkedHashMap<UUID, SpatialRoads.Geometry> additions = new LinkedHashMap<>();
      HashMap<UUID, List<RoadGraph.Segment>> additionsAt = new HashMap<>();

      for (SpatialRoads.Geometry g : added) {
         RoadGraph.Segment road = g.segment();
         additions.put(road.edge().id(), g);

         for (RoadGraph.Node node : List.of(road.start(), road.end())) {
            additionsAt.computeIfAbsent(node.id(), key -> new ArrayList<>()).add(road);
         }
      }

      Function<UUID, List<RoadGraph.Segment>> before = node -> store.spatial
         .incident(node)
         .stream()
         .map(store.graph::segment)
         .filter(Objects::nonNull)
         .toList();
      Function<UUID, List<RoadGraph.Segment>> after = node -> {
         LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();

         for (RoadGraph.Segment road : before.apply(node)) {
            if (!replaced.contains(road.edge().id())) {
               roads.put(road.edge().id(), road);
            }
         }

         for (RoadGraph.Segment roadx : additionsAt.getOrDefault(node, List.of())) {
            roads.put(roadx.edge().id(), roadx);
         }

         return List.copyOf(roads.values());
      };
      Function<UUID, RoadGraph.Segment> afterRoad = id -> {
         SpatialRoads.Geometry gx = additions.get(id);
         return gx != null ? gx.segment() : (replaced.contains(id) ? null : store.graph.segment(id));
      };
      ArrayList<SpatialRoads.Geometry> changed = new ArrayList<>(removed);
      changed.addAll(added);
      LinkedHashSet<UUID> candidates = new LinkedHashSet<>();
      LinkedHashSet<UUID> topological = new LinkedHashSet<>();

      for (SpatialRoads.Geometry g : changed) {
         candidates.add(g.segment().edge().id());
         topological.add(g.segment().edge().id());

         for (long chunk : g.chunks()) {
            candidates.addAll(store.spatial.in(chunk));
         }

         for (RoadGraph.Node node : List.of(g.segment().start(), g.segment().end())) {
            for (RoadGraph.Segment road : before.apply(node.id())) {
               topological.add(road.edge().id());
            }

            for (RoadGraph.Segment road : after.apply(node.id())) {
               topological.add(road.edge().id());
            }
         }
      }

      HashSet<UUID> rings = new HashSet<>();

      for (UUID id : topological) {
         RoadGraph.Segment road = store.graph.segment(id);
         if (road != null && Roundabouts.ring(road.edge().profile())) {
            rings.add(road.edge().alignment());
         }
      }

      for (UUID idx : rings) {
         candidates.addAll(store.spatial.alignment(idx));
      }

      candidates.addAll(topological);

      for (UUID idx : topological) {
         RoadGraph.Segment old = store.graph.segment(idx);
         if (old != null) {
            candidates.addAll(SectionTransitions.dependents(old, before));
         }

         RoadGraph.Segment road = afterRoad.apply(idx);
         if (road != null) {
            candidates.addAll(SectionTransitions.dependents(road, after));
         }
      }

      LinkedHashSet<UUID> context = new LinkedHashSet<>(candidates);

      for (UUID idx : candidates) {
         RoadGraph.Segment oldx = store.graph.segment(idx);
         RoadGraph.Segment road = afterRoad.apply(idx);
         if (oldx != null) {
            context.addAll(SectionTransitions.dependents(oldx, before));

            for (RoadGraph.Node node : List.of(oldx.start(), oldx.end())) {
               for (RoadGraph.Segment peer : before.apply(node.id())) {
                  context.add(peer.edge().id());
               }
            }
         }

         if (road != null) {
            context.addAll(SectionTransitions.dependents(road, after));

            for (RoadGraph.Node node : List.of(road.start(), road.end())) {
               for (RoadGraph.Segment peer : after.apply(node.id())) {
                  context.add(peer.edge().id());
               }
            }
         }
      }

      ArrayList<SpatialRoads.Geometry> area = new ArrayList<>(changed);

      for (UUID idx : context) {
         SpatialRoads.Geometry g = store.spatial.get(idx);
         if (g != null) {
            area.add(g);
         }
      }

      SpatialRoads next = store.planningArea(area).spatial;
      next.replaceGeometry(removed.stream().map(gx -> gx.segment().edge().id()).toList(), added);
      next.refreshGuides();
      Set<RoadEnvelope.Deck> dirty = faces(store.spatial, removed, true);
      dirty.addAll(faces(next, added, true));

      for (UUID idxx : candidates) {
         if (!replaced.contains(idxx) && !additions.containsKey(idxx)) {
            SpatialRoads.Geometry oldxx = store.spatial.get(idxx);
            SpatialRoads.Geometry roadx = next.get(idxx);
            if (oldxx != null && roadx != null) {
               Set<RoadEnvelope.Deck> previous = faces(store.spatial, List.of(oldxx), true);
               Set<RoadEnvelope.Deck> current = faces(next, List.of(roadx), true);
               if (!previous.equals(current)) {
                  for (RoadEnvelope.Deck face : previous) {
                     if (!current.contains(face)) {
                        dirty.add(face);
                     }
                  }

                  for (RoadEnvelope.Deck facex : current) {
                     if (!previous.contains(facex)) {
                        dirty.add(facex);
                     }
                  }
               }
            }
         }
      }

      return new BakedRoadDecks.Surfaces(next, dirty);
   }

   static SpatialRoads finalSurfaces(GraphStorage store, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added) {
      BakedRoadDecks.SurfaceSnapshot input = capture(store, removed, added, false);
      SpatialRoads next = new SpatialRoads();

      try {
         next.replaceGeometry(List.of(), input.finalGeometry());
         next.refreshGuides();
         return next;
      } catch (Error | RuntimeException var6) {
         next.close();
         throw var6;
      }
   }

   private static BakedRoadDecks.SurfaceSnapshot capture(GraphStorage store, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added) {
      return capture(store, removed, added, true);
   }

   private static BakedRoadDecks.SurfaceSnapshot capture(
      GraphStorage store, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added, boolean dirty
   ) {
      HashSet<UUID> replaced = new HashSet<>();

      for (SpatialRoads.Geometry g : removed) {
         replaced.add(g.segment().edge().id());
      }

      LinkedHashMap<UUID, SpatialRoads.Geometry> additions = new LinkedHashMap<>();
      HashMap<UUID, List<RoadGraph.Segment>> additionsAt = new HashMap<>();

      for (SpatialRoads.Geometry g : added) {
         RoadGraph.Segment road = g.segment();
         additions.put(road.edge().id(), g);

         for (RoadGraph.Node node : List.of(road.start(), road.end())) {
            additionsAt.computeIfAbsent(node.id(), key -> new ArrayList<>()).add(road);
         }
      }

      Function<UUID, List<RoadGraph.Segment>> before = node -> store.spatial
         .incident(node)
         .stream()
         .map(store.graph::segment)
         .filter(Objects::nonNull)
         .toList();
      Function<UUID, List<RoadGraph.Segment>> after = node -> {
         LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();

         for (RoadGraph.Segment road : before.apply(node)) {
            if (!replaced.contains(road.edge().id())) {
               roads.put(road.edge().id(), road);
            }
         }

         for (RoadGraph.Segment roadx : additionsAt.getOrDefault(node, List.of())) {
            roads.put(roadx.edge().id(), roadx);
         }

         return List.copyOf(roads.values());
      };
      Function<UUID, RoadGraph.Segment> afterRoad = idx -> {
         SpatialRoads.Geometry g = additions.get(idx);
         return g != null ? g.segment() : (replaced.contains(idx) ? null : store.graph.segment(idx));
      };
      ArrayList<SpatialRoads.Geometry> changed = new ArrayList<>(removed);
      changed.addAll(added);
      LinkedHashSet<UUID> candidates = new LinkedHashSet<>();
      LinkedHashSet<UUID> topological = new LinkedHashSet<>();

      for (SpatialRoads.Geometry g : changed) {
         candidates.add(g.segment().edge().id());
         topological.add(g.segment().edge().id());

         for (long chunk : g.chunks()) {
            candidates.addAll(store.spatial.in(chunk));
         }

         for (RoadGraph.Node node : List.of(g.segment().start(), g.segment().end())) {
            for (RoadGraph.Segment road : before.apply(node.id())) {
               topological.add(road.edge().id());
            }

            for (RoadGraph.Segment road : after.apply(node.id())) {
               topological.add(road.edge().id());
            }
         }
      }

      HashSet<UUID> rings = new HashSet<>();

      for (UUID id : topological) {
         RoadGraph.Segment road = store.graph.segment(id);
         if (road != null && Roundabouts.ring(road.edge().profile())) {
            rings.add(road.edge().alignment());
         }
      }

      for (UUID idx : rings) {
         candidates.addAll(store.spatial.alignment(idx));
      }

      candidates.addAll(topological);

      for (UUID idx : topological) {
         RoadGraph.Segment old = store.graph.segment(idx);
         if (old != null) {
            candidates.addAll(SectionTransitions.dependents(old, before));
         }

         RoadGraph.Segment road = afterRoad.apply(idx);
         if (road != null) {
            candidates.addAll(SectionTransitions.dependents(road, after));
         }
      }

      LinkedHashSet<UUID> context = new LinkedHashSet<>(candidates);

      for (UUID idx : candidates) {
         RoadGraph.Segment oldx = store.graph.segment(idx);
         RoadGraph.Segment road = afterRoad.apply(idx);
         if (oldx != null) {
            context.addAll(SectionTransitions.dependents(oldx, before));

            for (RoadGraph.Node node : List.of(oldx.start(), oldx.end())) {
               for (RoadGraph.Segment peer : before.apply(node.id())) {
                  context.add(peer.edge().id());
               }
            }
         }

         if (road != null) {
            context.addAll(SectionTransitions.dependents(road, after));

            for (RoadGraph.Node node : List.of(road.start(), road.end())) {
               for (RoadGraph.Segment peer : after.apply(node.id())) {
                  context.add(peer.edge().id());
               }
            }
         }
      }

      ArrayList<SpatialRoads.Geometry> area = new ArrayList<>(changed);

      for (UUID idx : context) {
         SpatialRoads.Geometry g = store.spatial.get(idx);
         if (g != null) {
            area.add(g);
         }
      }

      HashSet<UUID> ids = new HashSet<>();

      for (SpatialRoads.Geometry g : area) {
         for (long chunk : g.chunks()) {
            ids.addAll(store.spatial.in(chunk));
         }
      }

      LinkedHashMap<UUID, SpatialRoads.Geometry> finalGeometry = new LinkedHashMap<>();

      for (UUID idxx : ids) {
         if (!replaced.contains(idxx)) {
            SpatialRoads.Geometry g = store.spatial.get(idxx);
            if (g != null) {
               finalGeometry.put(idxx, g);
            }
         }
      }

      for (SpatialRoads.Geometry g : added) {
         finalGeometry.put(g.segment().edge().id(), g);
      }

      LinkedHashMap<UUID, Set<RoadEnvelope.Deck>> unchanged = new LinkedHashMap<>();
      if (dirty) {
         for (UUID idxxx : candidates) {
            if (!replaced.contains(idxxx) && !additions.containsKey(idxxx)) {
               SpatialRoads.Geometry oldxx = store.spatial.get(idxxx);
               if (oldxx != null) {
                  unchanged.put(idxxx, faces(store.spatial, List.of(oldxx), true));
               }
            }
         }
      }

      return new BakedRoadDecks.SurfaceSnapshot(List.copyOf(finalGeometry.values()), added, dirty ? faces(store.spatial, removed, true) : Set.of(), unchanged);
   }

   private static void check(AtomicBoolean cancelled) {
      if (cancelled.get()) {
         throw new CancellationException();
      }
   }

   private static BakedRoadDecks.Raster raster(BakedRoadDecks.SurfaceSnapshot input, AtomicBoolean cancelled) {
      return raster(input, cancelled, BakedRoadDecks.Raster::new);
   }

   private static <T> T raster(BakedRoadDecks.SurfaceSnapshot input, AtomicBoolean cancelled, BakedRoadDecks.Finish<T> output) {
      long start = System.nanoTime();
      check(cancelled);
      SpatialRoads next = new SpatialRoads();

      Set<RoadEnvelope.Deck> current;
      try {
         next.replaceGeometry(List.of(), input.finalGeometry());
         check(cancelled);
         next.refreshGuides();
         check(cancelled);
         LinkedHashSet<RoadEnvelope.Deck> dirtyFaces = new LinkedHashSet<>(input.oldDirty());
         dirtyFaces.addAll(faces(next, input.added(), true));

         for (Entry<UUID, Set<RoadEnvelope.Deck>> entry : input.unchanged().entrySet()) {
            check(cancelled);
            SpatialRoads.Geometry road = next.get(entry.getKey());
            if (road != null) {
               Set<RoadEnvelope.Deck> previous = entry.getValue();
               current = faces(next, List.of(road), true);
               if (!previous.equals(current)) {
                  for (RoadEnvelope.Deck face : previous) {
                     if (!current.contains(face)) {
                        dirtyFaces.add(face);
                     }
                  }

                  for (RoadEnvelope.Deck facex : current) {
                     if (!previous.contains(facex)) {
                        dirtyFaces.add(facex);
                     }
                  }
               }
            }
         }

         HashSet<BlockPos> dirty = new HashSet<>();

         for (RoadEnvelope.Deck facexx : dirtyFaces) {
            check(cancelled);
            HashSet<Footprint.Cell> cells = new HashSet<>();
            Footprint.visit(new Footprint.Triangle(facexx.a(), facexx.b(), facexx.c()), cells, 16384);

            for (Footprint.Cell cell : cells) {
               check(cancelled);
               double[] h = facexx.heights(cell.x(), cell.z(), cell.x() + 1, cell.z() + 1);
               if (h != null) {
                  for (int y = (int)Math.floor(h[0] - facexx.thickness()); y < (int)Math.ceil(h[1]); y++) {
                     dirty.add(new BlockPos(cell.x(), y, cell.z()));
                  }
               }
            }
         }

         LinkedHashSet<UUID> neighbors = new LinkedHashSet<>();
         HashSet<Long> chunks = new HashSet<>();

         for (BlockPos pos : dirty) {
            chunks.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
         }

         for (long chunk : chunks) {
            neighbors.addAll(next.in(chunk));
         }

         HashMap<BlockPos, Set<BakedRoadDecks.Box>> raster = new HashMap<>();

         for (RoadEnvelope.Deck facexx : faces(next, neighbors.stream().map(next::get).toList(), false)) {
            check(cancelled);
            sample(facexx, dirty, raster, cancelled);
         }

         check(cancelled);
         return output.finish(dirty, raster, System.nanoTime() - start);
      } finally {
         next.close();
      }


   }

   static List<TerrainEdits.Delta> plan(
      ServerPlayer player, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added
   ) {
      BakedRoadDecks.Surfaces surfaces = surfaces(store, removed, added);
      SpatialRoads next = surfaces.next();
      HashSet<BlockPos> dirty = new HashSet<>();

      for (RoadEnvelope.Deck face : surfaces.dirty()) {
         HashSet<Footprint.Cell> cells = new HashSet<>();
         Footprint.visit(new Footprint.Triangle(face.a(), face.b(), face.c()), cells, 16384);

         for (Footprint.Cell c : cells) {
            double[] h = face.heights(c.x(), c.z(), c.x() + 1, c.z() + 1);
            if (h != null) {
               for (int y = (int)Math.floor(h[0] - face.thickness()); y < (int)Math.ceil(h[1]); y++) {
                  dirty.add(new BlockPos(c.x(), y, c.z()));
               }
            }
         }
      }

      LinkedHashSet<UUID> neighbors = new LinkedHashSet<>();
      HashSet<Long> chunks = new HashSet<>();

      for (BlockPos p : dirty) {
         chunks.add(ChunkPos.asLong(p.getX() >> 4, p.getZ() >> 4));
      }

      for (long cx : chunks) {
         neighbors.addAll(next.in(cx));
      }

      HashMap<BlockPos, Set<BakedRoadDecks.Box>> raster = new HashMap<>();

      for (RoadEnvelope.Deck face : faces(next, neighbors.stream().map(next::get).toList(), false)) {
         sample(face, dirty, raster);
      }

      LinkedHashMap<BlockPos, TerrainEdits.Delta> edits = new LinkedHashMap<>();

      for (TerrainEdits.Delta d : change.deltas()) {
         edits.put(d.pos(), d);
      }

      dirty.addAll(edits.keySet());
      ServerLevel level = player.serverLevel();

      for (BlockPos p : dirty) {
         if (level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)) {
            if (!level.hasChunkAt(p)) {
               throw new BuildWorkload.NeedsChunks(p);
            }

            TerrainEdits.State old = TerrainEdits.State.raw(level, p);
            TerrainEdits.Delta terrain = edits.get(p);
            TerrainEdits.State desired = terrain == null ? (RoadCollisionBlocks.isDeck(old.block()) ? TerrainEdits.AIR : old) : terrain.after();
            if (desired.block().isAir() && raster.containsKey(p)) {
               desired = state(p, raster.get(p));
            }

            if (desired.equals(old)) {
               edits.remove(p);
            } else {
               if (!level.mayInteract(player, p)) {
                  throw new IllegalArgumentException("没有该位置的建造权限");
               }

               edits.put(p, new TerrainEdits.Delta(p, old, desired));
            }
         }
      }

      return List.copyOf(edits.values());
   }

   private static void sample(RoadEnvelope.Deck face, Set<BlockPos> dirty, Map<BlockPos, Set<BakedRoadDecks.Box>> raster) {
      sample(face, dirty, raster, null);
   }

   private static void sample(RoadEnvelope.Deck face, Set<BlockPos> dirty, Map<BlockPos, Set<BakedRoadDecks.Box>> raster, AtomicBoolean cancelled) {
      HashSet<Footprint.Cell> cells = new HashSet<>();
      Footprint.visit(new Footprint.Triangle(face.a(), face.b(), face.c()), cells, 16384);
      CollisionColumnRaster.Clip clip = new CollisionColumnRaster.Clip();
      clip.face(face);
      int step = Math.max(face.a().y(), Math.max(face.b().y(), face.c().y())) - Math.min(face.a().y(), Math.min(face.b().y(), face.c().y())) > 1.0E-5 ? 1 : 2;

      for (Footprint.Cell c : cells) {
         if (cancelled != null) {
            check(cancelled);
         }

         if (clip.heights(c.x(), c.z(), c.x() + 1, c.z() + 1)) {
            int fromY = (int)Math.floor(clip.low - face.thickness());
            int toY = (int)Math.ceil(clip.high);

            for (int y = fromY; y < toY; y++) {
               BlockPos p = new BlockPos(c.x(), y, c.z());
               if (dirty.contains(p)) {
                  for (int z = 0; z < 8; z += step) {
                     for (int x = 0; x < 8; x += step) {
                        if (clip.heights(c.x() + x / 8.0, c.z() + z / 8.0, c.x() + (x + step) / 8.0, c.z() + (z + step) / 8.0)) {
                           int low = (int)Math.max(0L, Math.round((clip.low - face.thickness() - y) * 4096.0));
                           int high = (int)Math.min(4096L, Math.round((clip.high - y) * 4096.0));
                           if (high > low) {
                              raster.computeIfAbsent(p, k -> new HashSet<>()).add(new BakedRoadDecks.Box(x, low, z, x + step, high, z + step));
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static TerrainEdits.State state(BlockPos p, Set<BakedRoadDecks.Box> boxes) {
      TreeMap<Long, long[]> layers = new TreeMap<>();

      for (BakedRoadDecks.Box b : boxes) {
         long key = (long)b.y() << 32 | b.yy();
         long[] rows = layers.computeIfAbsent(key, k -> new long[8]);
         long mask = (1L << b.xx() - b.x()) - 1L << b.x();

         for (int z = b.z(); z < b.zz(); z++) {
            rows[z] |= mask;
         }
      }

      IntArrayList encoded = new IntArrayList();

      for (Entry<Long, long[]> layer : layers.entrySet()) {
         int lo = (int)(layer.getKey() >>> 32);
         int hi = layer.getKey().intValue();
         long[] rows = layer.getValue();
         if (layers.size() == 1 && Arrays.stream(rows).allMatch(r -> r == 255L)) {
            BlockState flat = RoadCollisionBlocks.flatSection(lo, hi);
            if (flat != null) {
               return new TerrainEdits.State(flat, null);
            }
         }

         for (int z = 0; z < 8; z++) {
            while (rows[z] != 0L) {
               int x = Long.numberOfTrailingZeros(rows[z]);
               int xx = x + 1;

               while (xx < 8 && (rows[z] & 1L << xx) != 0L) {
                  xx++;
               }

               long bits = (1L << xx - x) - 1L << x;

               int zz;
               for (zz = z; zz < 8 && (rows[zz] & bits) == bits; zz++) {
                  rows[zz] &= ~bits;
               }

               for (int n : new int[]{x * 4096 / 8, lo, z * 4096 / 8, xx * 4096 / 8, hi, zz * 4096 / 8}) {
                  encoded.add(n);
               }
            }
         }
      }

      CompoundTag tag = new CompoundTag();
      tag.putString("id", "splineroads:deck_shape");
      tag.putInt("x", p.getX());
      tag.putInt("y", p.getY());
      tag.putInt("z", p.getZ());
      tag.putIntArray("Boxes", encoded.toIntArray());
      return new TerrainEdits.State(((Block)RoadCollisionBlocks.SHAPED.get()).defaultBlockState(), tag);
   }

   private BakedRoadDecks() {
   }

   private record Bounds(double minX, double minZ, double maxX, double maxZ, int minY, int maxY) {
      static BakedRoadDecks.Bounds at(ServerPlayer player) {
         ServerLevel level = player.serverLevel();
         WorldBorder border = level.getWorldBorder();
         return new BakedRoadDecks.Bounds(
            border.getMinX(), border.getMinZ(), border.getMaxX(), border.getMaxZ(), level.getMinBuildHeight(), level.getMaxBuildHeight()
         );
      }
   }

   private record Box(int x, int y, int z, int xx, int yy, int zz) {
   }

   private interface Finish<T> {
      T finish(Set<BlockPos> var1, Map<BlockPos, Set<BakedRoadDecks.Box>> var2, long var3);
   }

   static final class InterchangeBake implements AutoCloseable {
      private final AtomicBoolean cancelled = new AtomicBoolean();
      private final FutureTask<BakedRoadDecks.InterchangeBake.Deck> worker;

      InterchangeBake(GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> geometry) {
         BakedRoadDecks.SurfaceSnapshot input = BakedRoadDecks.capture(
            store, change.before().stream().map(s -> store.spatial.get(s.edge().id())).toList(), geometry
         );
         AtomicBoolean stop = this.cancelled;
         this.worker = new FutureTask<>(
            () -> BakedRoadDecks.raster(
               input,
               stop,
               (dirty, boxes, nanos) -> {
                  long start = System.nanoTime();
                  HashMap<BlockPos, TerrainEdits.State> cells = new HashMap<>();

                  for (Entry<BlockPos, Set<BakedRoadDecks.Box>> entry : boxes.entrySet()) {
                     BakedRoadDecks.check(stop);
                     cells.put(entry.getKey(), BakedRoadDecks.state(entry.getKey(), entry.getValue()));
                  }

                  return new BakedRoadDecks.InterchangeBake.Deck(
                     Collections.unmodifiableSet(dirty), Collections.unmodifiableMap(cells), nanos + System.nanoTime() - start
                  );
               }
            )
         );
         BakedRoadDecks.PREPARATION.execute(this.worker);
      }

      boolean ready() {
         return this.worker.isDone();
      }

      BakedRoadDecks.Prepared resolve(ServerPlayer player, GraphStorage store, EditHistory.Change change) {
         BakedRoadDecks.InterchangeBake.Deck result;
         try {
            result = this.worker.get();
         } catch (InterruptedException var14) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("碰撞烘焙已中断", var14);
         } catch (ExecutionException var15) {
            throw new IllegalStateException("碰撞烘焙失败：" + var15.getCause().getMessage(), var15.getCause());
         }

         ServerLevel level = player.serverLevel();
         LinkedHashMap<BlockPos, TerrainEdits.Delta> edits = new LinkedHashMap<>();

         for (TerrainEdits.Delta edit : change.deltas()) {
            edits.put(edit.pos(), edit);
         }

         HashSet<BlockPos> dirty = new HashSet<>(result.dirty());
         dirty.addAll(edits.keySet());
         HashMap<BlockPos, TerrainEdits.State> observed = new HashMap<>();

         for (BlockPos pos : dirty) {
            if (level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)) {
               if (!level.hasChunkAt(pos)) {
                  throw new BuildWorkload.NeedsChunks(pos);
               }

               TerrainEdits.State old = TerrainEdits.State.raw(level, pos);
               observed.put(pos, old);
               TerrainEdits.Delta terrain = edits.get(pos);
               TerrainEdits.State desired = terrain == null ? (RoadCollisionBlocks.isDeck(old.block()) ? TerrainEdits.AIR : old) : terrain.after();
               if (desired.block().isAir()) {
                  desired = result.cells().getOrDefault(pos, desired);
               }

               if (desired.equals(old)) {
                  edits.remove(pos);
               } else {
                  edits.put(pos, new TerrainEdits.Delta(pos, old, desired));
               }
            }
         }

         return new BakedRoadDecks.Prepared(
            change,
            store.graph.revision(),
            ContinuousCollision.snapshot(level, List.of(), dirty),
            observed,
            List.copyOf(edits.values()),
            BakedRoadDecks.Bounds.at(player),
            result.nanos()
         );
      }

      @Override
      public void close() {
         this.cancelled.set(true);
         this.worker.cancel(false);
      }

      private record Deck(Set<BlockPos> dirty, Map<BlockPos, TerrainEdits.State> cells, long nanos) {
      }
   }

   static final class Preparation implements AutoCloseable {
      private final ServerPlayer player;
      private final GraphStorage store;
      private final EditHistory.Change change;
      private final long revision;
      private final BakedRoadDecks.Bounds bounds;
      private final AtomicBoolean cancelled = new AtomicBoolean();
      private final FutureTask<BakedRoadDecks.Raster> calculation;
      private final Map<Long, Long> terrainSnapshot;
      private final Map<BlockPos, TerrainEdits.State> observed = new HashMap<>();
      private final Map<BlockPos, TerrainEdits.Delta> edits = new LinkedHashMap<>();
      private BakedRoadDecks.Raster raster;
      private Iterator<BlockPos> positions;
      private BlockPos current;
      private int progress;
      private BakedRoadDecks.Prepared ready;
      private final Map<BlockPos, TerrainEdits.State> projected;
      private TerrainEdits.Preparation terrain;
      Preparation tracking(TerrainEdits.Preparation plan){terrain=plan;return this;}
      private boolean current(ServerLevel level){
         if(ContinuousCollision.current(level,terrainSnapshot))return true;
         if(terrain==null || !terrain.current())return false;
         for(var item:observed.entrySet()){
            if(!level.hasChunkAt(item.getKey()) || !item.getValue().equals(TerrainEdits.State.raw(level,item.getKey())))return false;
         }
         return true;
      }

      Preparation(ServerPlayer player, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> removed, List<SpatialRoads.Geometry> added) {
         this(player, store, change, removed, added, Map.of());
      }

      Preparation(
         ServerPlayer player,
         GraphStorage store,
         EditHistory.Change change,
         List<SpatialRoads.Geometry> removed,
         List<SpatialRoads.Geometry> added,
         Map<BlockPos, TerrainEdits.State> projected
      ) {
         this.projected = projected;
         this.player = player;
         this.store = store;
         this.change = change;
         this.revision = store.graph.revision();
         this.bounds = BakedRoadDecks.Bounds.at(player);
         ArrayList<SpatialRoads.Geometry> geometry = new ArrayList<>(removed);
         geometry.addAll(added);
         this.terrainSnapshot = new HashMap<>(
            ContinuousCollision.snapshot(player.serverLevel(), geometry, change.deltas().stream().map(TerrainEdits.Delta::pos).toList())
         );

         for (TerrainEdits.Delta delta : change.deltas()) {
            this.edits.put(delta.pos(), delta);
         }

         BakedRoadDecks.SurfaceSnapshot input = BakedRoadDecks.capture(store, removed, added);
         AtomicBoolean cancellation = this.cancelled;
         this.calculation = new FutureTask<>(() -> BakedRoadDecks.raster(input, cancellation));
         BakedRoadDecks.PREPARATION.execute(this.calculation);
      }

      int progress() {
         return this.progress;
      }

      long workNanos() {
         return this.raster == null ? 0L : this.raster.nanos();
      }

      boolean advance() {
         LatestPreviewWork.check();
         if (this.cancelled.get()) {
            throw new CancellationException();
         } else {
            ServerLevel level = this.player.serverLevel();
            if (this.store.graph.revision() != this.revision
               || !this.bounds.equals(BakedRoadDecks.Bounds.at(this.player))
               || !current(level)) {
               throw new BakedRoadDecks.Stale();
            } else if (this.ready != null) {
               return true;
            } else {
               if (this.raster == null) {
                  if (!this.calculation.isDone()) {
                     return false;
                  }

                  try {
                     this.raster = this.calculation.get();
                  } catch (InterruptedException var10) {
                     Thread.currentThread().interrupt();
                     throw new IllegalStateException("路面碰撞准备被中断", var10);
                  } catch (ExecutionException var11) {
                     Throwable cause = var11.getCause();
                     if (cause instanceof RuntimeException failure) {
                        throw failure;
                     }

                     throw new IllegalStateException("路面碰撞准备失败", cause);
                  }

                  HashSet<BlockPos> dirty = new HashSet<>(this.raster.dirty());
                  dirty.addAll(this.edits.keySet());
                  ContinuousCollision.snapshot(level, List.of(), dirty).forEach(this.terrainSnapshot::putIfAbsent);
                  this.positions = dirty.iterator();
               }

               long deadline = System.nanoTime() + 3000000L;
               int count = 0;

               while (this.current != null || this.positions.hasNext()) {
                  LatestPreviewWork.check();
                  if (this.current == null) {
                     this.current = this.positions.next();
                  }

                  BlockPos pos = this.current;
                  if (level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)) {
                     if (!level.hasChunkAt(pos)) {
                        throw new BuildWorkload.NeedsChunks(pos);
                     }

                     TerrainEdits.State actual = TerrainEdits.State.raw(level, pos);
                     this.observed.put(pos, actual);
                     TerrainEdits.State old = this.projected.getOrDefault(pos, actual);
                     TerrainEdits.Delta terrain = this.edits.get(pos);
                     TerrainEdits.State desired = terrain == null ? (RoadCollisionBlocks.isDeck(old.block()) ? TerrainEdits.AIR : old) : terrain.after();
                     if (desired.block().isAir() && this.raster.boxes().containsKey(pos)) {
                        desired = BakedRoadDecks.state(pos, this.raster.boxes().get(pos));
                     }

                     if (desired.equals(old)) {
                        this.edits.remove(pos);
                     } else {
                        if (!level.mayInteract(this.player, pos)) {
                           throw new IllegalArgumentException("没有该位置的建造权限");
                        }

                        this.edits.put(pos, new TerrainEdits.Delta(pos, old, desired));
                     }
                  }

                  this.current = null;
                  this.progress++;
                  if (++count >= 64 || System.nanoTime() >= deadline) {
                     return false;
                  }
               }

               if (!current(level)) {
                  throw new BakedRoadDecks.Stale();
               } else {
                  this.ready = new BakedRoadDecks.Prepared(
                     this.change, this.revision, this.terrainSnapshot, this.observed, List.copyOf(this.edits.values()), this.bounds, this.raster.nanos()
                  );
                  return true;
               }
            }
         }
      }

      BakedRoadDecks.Prepared result() {
         if (this.ready == null) {
            throw new IllegalStateException("路面碰撞尚未准备完成");
         } else {
            return this.ready;
         }
      }

      @Override
      public void close() {
         this.cancelled.set(true);
         this.calculation.cancel(false);
      }
   }

   record Prepared(
      EditHistory.Change source,
      long graphRevision,
      Map<Long, Long> terrainSnapshot,
      Map<BlockPos, TerrainEdits.State> observed,
      List<TerrainEdits.Delta> edits,
      BakedRoadDecks.Bounds bounds,
      long workNanos
   ) {
      Prepared(
         EditHistory.Change source,
         long graphRevision,
         Map<Long, Long> terrainSnapshot,
         Map<BlockPos, TerrainEdits.State> observed,
         List<TerrainEdits.Delta> edits,
         BakedRoadDecks.Bounds bounds,
         long workNanos
      ) {
         terrainSnapshot = Map.copyOf(terrainSnapshot);
         observed = Collections.unmodifiableMap(new HashMap<>(observed));
         edits = List.copyOf(edits);
         this.source = source;
         this.graphRevision = graphRevision;
         this.terrainSnapshot = terrainSnapshot;
         this.observed = observed;
         this.edits = edits;
         this.bounds = bounds;
         this.workNanos = workNanos;
      }

      Prepared refreshed(ServerPlayer player,TerrainEdits.Preparation plan) {
         if(plan==null)return this;
         if(!plan.current())throw new Stale();
         if(ContinuousCollision.current(player.serverLevel(),terrainSnapshot))return this;
         // verify() still requires equality at every observed native cell.
         return new Prepared(source,graphRevision,ContinuousCollision.snapshot(player.serverLevel(),
                 plan.geometry,observed.keySet()),observed,edits,bounds,workNanos);
      }

      List<TerrainEdits.Delta> verify(ServerPlayer player, GraphStorage store, EditHistory.Change change) {
         ServerLevel level = player.serverLevel();
         if (this.source.equals(change)
            && this.graphRevision == store.graph.revision()
            && this.bounds.equals(BakedRoadDecks.Bounds.at(player))
            && ContinuousCollision.current(level, this.terrainSnapshot)) {
            for (Entry<BlockPos, TerrainEdits.State> entry : this.observed.entrySet()) {
               BlockPos pos = entry.getKey();
               if (!level.hasChunkAt(pos) || !TerrainEdits.State.raw(level, pos).equals(entry.getValue())) {
                  throw new BakedRoadDecks.Stale();
               }
            }

            for (TerrainEdits.Delta edit : this.edits) {
               if (!level.mayInteract(player, edit.pos())) {
                  throw new IllegalStateException("路面碰撞位置的建造权限已变化：" + edit.pos().toShortString());
               }
            }

            return this.edits;
         } else {
            throw new BakedRoadDecks.Stale();
         }
      }
   }

   private record Raster(Set<BlockPos> dirty, Map<BlockPos, Set<BakedRoadDecks.Box>> boxes, long nanos) {
      Raster(Set<BlockPos> dirty, Map<BlockPos, Set<BakedRoadDecks.Box>> boxes, long nanos) {
         long start = System.nanoTime();
         dirty = Collections.unmodifiableSet(new HashSet<>(dirty));
         HashMap<BlockPos, Set<BakedRoadDecks.Box>> copy = new HashMap<>();
         boxes.forEach((pos, values) -> copy.put(pos, Set.copyOf(values)));
         boxes = Map.copyOf(copy);
         nanos += System.nanoTime() - start;
         this.dirty = dirty;
         this.boxes = boxes;
         this.nanos = nanos;
      }
   }

   static final class Stale extends IllegalStateException {
      Stale() {
         super("路面碰撞准备期间道路、地形或原生路面已改变，正在重新校验");
      }
   }

   private record SurfaceSnapshot(
      List<SpatialRoads.Geometry> finalGeometry,
      List<SpatialRoads.Geometry> added,
      Set<RoadEnvelope.Deck> oldDirty,
      Map<UUID, Set<RoadEnvelope.Deck>> unchanged
   ) {
      SurfaceSnapshot(
         List<SpatialRoads.Geometry> finalGeometry,
         List<SpatialRoads.Geometry> added,
         Set<RoadEnvelope.Deck> oldDirty,
         Map<UUID, Set<RoadEnvelope.Deck>> unchanged
      ) {
         finalGeometry = List.copyOf(finalGeometry);
         added = List.copyOf(added);
         oldDirty = Collections.unmodifiableSet(new LinkedHashSet<>(oldDirty));
         LinkedHashMap<UUID, Set<RoadEnvelope.Deck>> copy = new LinkedHashMap<>();
         unchanged.forEach((id, faces) -> copy.put(id, Collections.unmodifiableSet(new LinkedHashSet<>(faces))));
         unchanged = Collections.unmodifiableMap(copy);
         this.finalGeometry = finalGeometry;
         this.added = added;
         this.oldDirty = oldDirty;
         this.unchanged = unchanged;
      }
   }

   record Surfaces(SpatialRoads next, Set<RoadEnvelope.Deck> dirty) {
   }
}
