package com.sora.splineroads.editor;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.BuildWorkload.NeedsChunks;
import com.sora.splineroads.editor.EditHistory.Change;
import com.sora.splineroads.editor.SpatialRoads.Geometry;
import com.sora.splineroads.graph.CycleUnderpass;
import com.sora.splineroads.graph.DeckColumnIndex;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailEmbankment;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.Footprint.Triangle;
import com.sora.splineroads.graph.RoadCut.Cavity;
import com.sora.splineroads.graph.RoadCut.Span;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadEnvelope.Conflict;
import com.sora.splineroads.graph.RoadEnvelope.Deck;
import com.sora.splineroads.graph.RoadFixtures.Lining;
import com.sora.splineroads.graph.RoadFixtures.Part;
import com.sora.splineroads.graph.RoadFixtures.Surface;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadGraph.Structure;
import com.sora.splineroads.graph.RoadRibbon.Station;
import com.sora.splineroads.graph.StreetLights.Site;
import com.sora.splineroads.rail.RailSelection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Clearable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

final class TerrainEdits {
   static final TerrainEdits.State AIR = new TerrainEdits.State(Blocks.AIR.defaultBlockState(), null);
   static final TerrainEdits.State FILL = new TerrainEdits.State(Blocks.DIRT.defaultBlockState(), null);

   static ListTag encode(List<TerrainEdits.Delta> changes) {
      ListTag out = new ListTag();

      for (TerrainEdits.Delta d : changes) {
         out.add(d.save());
      }

      return out;
   }

   static List<TerrainEdits.Delta> decode(ListTag list) {
      if (ZoneArchive.packed(list)) return ZoneArchive.decode(list);
      return list.stream().map(t -> TerrainEdits.Delta.read((CompoundTag)t)).toList();
   }

   static List<TerrainEdits.Delta> difference(TerrainEdits.Ownership before, TerrainEdits.Ownership after) {
      // A fresh isolated drive already has a sorted, unique edit sequence.
      // Avoid rebuilding two position maps and sorting it on each bake check.
      if (before.entries().isEmpty() && after.entries().size()==1) {
         var source=after.entries().values().iterator().next();
         if (source.size()>INSTANT_LIMIT && orderedChanges(source)) return List.copyOf(source);
      }
      Map<BlockPos, TerrainEdits.Delta> left = before.positions();
      Map<BlockPos, TerrainEdits.Delta> right = after.positions();
      TreeSet<BlockPos> positions = new TreeSet<>();
      positions.addAll(left.keySet());
      positions.addAll(right.keySet());
      ArrayList<TerrainEdits.Delta> result = new ArrayList<>();

      for (BlockPos p : positions) {
         TerrainEdits.Delta a = left.get(p);
         TerrainEdits.Delta b = right.get(p);
         TerrainEdits.State old = a == null ? b.before() : a.after();
         TerrainEdits.State next = b == null ? a.before() : b.after();
         if (!old.equals(next)) {
            result.add(new TerrainEdits.Delta(p, old, next));
         }
      }

      return List.copyOf(result);
   }

   private static boolean orderedChanges(List<Delta> source) {
      BlockPos previous=null;
      for (var d:source) {
         if (d.before().equals(d.after()) || previous!=null && previous.compareTo(d.pos())>=0) return false;
         previous=d.pos();
      }
      return true;
   }

   static TerrainEdits.Ownership subset(Map<UUID, List<TerrainEdits.Delta>> ledger, List<Segment> roads) {
      HashMap<UUID, List<TerrainEdits.Delta>> result = new HashMap<>();

      for (Segment s : roads) {
         List<TerrainEdits.Delta> edits = ledger.get(s.edge().id());
         if (edits != null && !edits.isEmpty()) {
            result.put(s.edge().id(), edits);
         }
      }

      return new TerrainEdits.Ownership(result);
   }

   static Change removalReplay(ServerPlayer player, GraphStorage store, Change saved) {
      if (saved.after().isEmpty() && saved.next().entries().isEmpty()) {
         if (!subset(store.terrain, saved.before()).equals(saved.previous())) {
            throw new IllegalStateException("地形所有权已变化，请检查施工任务");
         } else {
            Set<UUID> removed = saved.before().stream().map(s -> s.edge().id()).collect(Collectors.toSet());
            Set<BlockPos> positions = saved.previous().positions().keySet();
            HashMap<UUID, List<TerrainEdits.Delta>> shared = new HashMap<>();

            for (Entry<UUID, List<TerrainEdits.Delta>> entry : store.terrain.entrySet()) {
               if (!removed.contains(entry.getKey())) {
                  List<TerrainEdits.Delta> common = entry.getValue().stream().filter(d -> positions.contains(d.pos())).toList();
                  if (!common.isEmpty()) {
                     shared.put(entry.getKey(), common);
                  }
               }
            }

            Change current = new Change(saved.id(), saved.before(), saved.after(), saved.previous(), saved.next(), new TerrainEdits.Ownership(shared));
            HashSet<BlockPos> retained = new HashSet<>();
            ServerLevel level = player.serverLevel();

            for (TerrainEdits.Delta delta : current.deltas()) {
               BlockPos at = delta.pos();
               if (!level.hasChunkAt(at)) {
                  throw new NeedsChunks(at);
               }

               if (!level.mayInteract(player, at) || !level.getWorldBorder().isWithinBounds(at)) {
                  throw new IllegalStateException("撤销位置的建造权限已变化：" + at.toShortString());
               }

               if (!TerrainEdits.State.at(level, at).equals(delta.before())) {
                  retained.add(at);
               }
            }

            return retained.isEmpty()
               ? current
               : new Change(current.id(), current.before(), current.after(), current.previous(), current.next(), current.shared(), retained);
         }
      } else {
         throw new IllegalArgumentException("只有移除新增道路才能保留外部修改");
      }
   }

   static Change prepare(ServerPlayer player, GraphStorage store, Change change, List<Geometry> geometry) {
      return prepare(player, store, change, geometry, p -> TerrainEdits.State.at(player.serverLevel(), p));
   }

   static Change prepare(ServerPlayer player, GraphStorage store, Change change, List<Geometry> geometry, TerrainEdits.View observed) {
      TerrainEdits.Preparation planning = new TerrainEdits.Preparation(player, store, change, geometry, observed);

      while (!planning.advance()) {
      }

      return planning.result();
   }

   static TerrainEdits.State originalAt(Map<BlockPos, TerrainEdits.Delta> owned, BlockPos p, TerrainEdits.State live) {
      TerrainEdits.Delta prior = owned.get(p);
      if (prior == null) {
         return live;
      } else if (!live.equals(prior.after())) {
         throw new IllegalStateException("已有道路的地形被外部修改：" + p.toShortString());
      } else {
         return prior.before();
      }
   }

   static TerrainEdits.Ownership shared(
      Map<UUID, List<TerrainEdits.Delta>> owners, List<Segment> roads, Map<BlockPos, TerrainEdits.Delta> original, TerrainEdits.Ownership after
   ) {
      boolean force = ForceBuild.enabled();
      if (owners.isEmpty()) {
         if (!force && after.entries.size() > 1) after.positions(false);
         return Ownership.EMPTY;
      }
      Map<BlockPos, TerrainEdits.Delta> used = after.positions(force);
      Set<UUID> replacing = roads.stream().map(s -> s.edge().id()).collect(Collectors.toSet());
      HashMap<UUID, List<TerrainEdits.Delta>> shared = new HashMap<>();

      for (Entry<UUID, List<TerrainEdits.Delta>> entry : owners.entrySet()) {
         if (!replacing.contains(entry.getKey())) {
            ArrayList<TerrainEdits.Delta> common = new ArrayList<>();

            for (TerrainEdits.Delta d : entry.getValue()) {
               if (used.containsKey(d.pos()) || original.containsKey(d.pos())) {
                  if (used.containsKey(d.pos())) {
                     TerrainEdits.Delta.merge(used.get(d.pos()), d, force);
                  }

                  common.add(d);
               }
            }

            if (!common.isEmpty()) {
               shared.put(entry.getKey(), List.copyOf(common));
            }
         }
      }

      return new TerrainEdits.Ownership(shared);
   }

   static List<TerrainEdits.Delta> plan(ServerPlayer player, Geometry g, TerrainEdits.View view) {
      return plan(player, g, view, GroundFillSupport.EMPTY);
   }

   private static List<TerrainEdits.Delta> plan(ServerPlayer player, Geometry g, TerrainEdits.View view, GroundFillSupport fillSupport) {
      TerrainEdits.ColumnPlan planning = new TerrainEdits.ColumnPlan(player, g, view, fillSupport, false);

      while (!planning.advance()) {
      }

      return planning.result();
   }

   private static void lightCarriageway(Geometry g, TerrainEdits.View view, Map<BlockPos, TerrainEdits.Delta> changes) {
      Edge edge = g.segment().edge();
      List<Span> spans = edge.excavation().spans();
      double half = edge.profile().width() / 2.0;

      for (int i = 0; i < spans.size(); i++) {
         Span first = spans.get(i);
         if (first.roof()) {
            double end = first.to();

            while (i + 1 < spans.size() && spans.get(i + 1).roof() && Math.abs(spans.get(i + 1).from() - end) < 1.0E-6) {
               end = spans.get(++i).to();
            }

            int rows = (int)Math.ceil((end - first.from()) / 4.0);

            for (int row = 0; row < rows; row++) {
               Station station = g.ribbon().station(first.from() + (end - first.from()) * (row + 0.5) / rows);
               Point3 left = station.at(-half);
               Point3 right = station.at(half);
               int count = Math.max(1, (int)Math.ceil(left.distance(right) / 5.0));

               for (int col = 0; col < count; col++) {
                  Point3 p = left.mix(right, (col + 0.5) / count);
                  BlockPos pos = BlockPos.containing(p.x(), p.y() + 2.25, p.z());
                  TerrainEdits.State source = view.at(pos);
                  TerrainEdits.Delta planned = changes.get(pos);
                  if ((planned == null ? source : planned.after()).block().isAir()) {
                     add(edge, changes, pos, source, new TerrainEdits.State(Blocks.LIGHT.defaultBlockState(), null));
                  }
               }
            }
         }
      }
   }

   private static void sealWaterBoundary(Map<BlockPos, TerrainEdits.Delta> changes, TerrainEdits.View view, Set<BlockPos> slabCells) {
      TerrainEdits.State seal = new TerrainEdits.State(((Block)RoadCollisionBlocks.DRY_LINING.get()).defaultBlockState(), null);

      for (Entry<BlockPos, TerrainEdits.Delta> entry : changes.entrySet()) {
         TerrainEdits.Delta delta = entry.getValue();
         if (delta.after().equals(AIR) && !slabCells.contains(delta.pos())) {
            BlockPos pos = delta.pos();

            for (Direction direction : Direction.values()) {
               BlockPos neighbor = pos.relative(direction);
               TerrainEdits.Delta planned = changes.get(neighbor);
               TerrainEdits.State outside = planned == null ? view.at(neighbor) : planned.after();
               if (outside.block().getFluidState().is(FluidTags.WATER)) {
                  entry.setValue(new TerrainEdits.Delta(pos, delta.before(), seal));
                  break;
               }
            }
         }
      }
   }

   private static void obstructions(
      ServerLevel level,
      Edge edge,
      boolean rail,
      TerrainEdits.View view,
      Map<BlockPos, TerrainEdits.Delta> changes,
      Deck face,
      int x,
      int z,
      double[] h,
      double below,
      double above
   ) {
      obstructions(level, edge, rail, view, changes, face, x, z, h, below, above, null, true, null);
   }

   private static void obstructions(
      ServerLevel level,
      Edge edge,
      boolean rail,
      TerrainEdits.View view,
      Map<BlockPos, TerrainEdits.Delta> changes,
      Deck face,
      int x,
      int z,
      double[] h,
      double below,
      double above,
      Deck ceiling,
      boolean drainWater,
      Map<BlockPos, State> historicalFootings
   ) {
      if (!(h[0] - below < level.getMinBuildHeight()) && !(h[1] + above > level.getMaxBuildHeight())) {
         for (int y = (int)Math.floor(h[0] - below); y < (int)Math.ceil(h[1] + above); y++) {
            BlockPos pos = new BlockPos(x, y, z);
            TerrainEdits.State state = view.at(pos);
            BlockState occupied = state.block();
            if (occupied.isAir()) {
               if (!view.coveredByFill(pos)) continue;
               occupied = FILL.block();
            }
            if ((drainWater || !occupied.is(Blocks.WATER))
               && (!rail && edge.crossings().isEmpty() || !RailSelection.preserve(occupied.getBlock()))) {
               VoxelShape shape = occupied.getCollisionShape(level, pos);

               for (AABB local : shape.isEmpty() ? List.of(new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)) : shape.toAabbs()) {
                  AABB box = local.move(pos);
                  double[] range = face.heights(box.minX, box.minZ, box.maxX, box.maxZ);
                  if (range != null && ceiling != null) {
                     range[1] = ceiling.heights(box.minX, box.minZ, box.maxX, box.maxZ)[1];
                  }

                  if (range != null && box.maxY > range[0] - below + 1.0E-7 && box.minY < range[1] + above - 1.0E-7) {
                     checkRegisteredPad(level,pos,state.block());
                     // The wall extends through the road slab to close its side. As for the
                     // slab itself, a full supporting voxel under this buried footing need
                     // not be excavated. Keep collision and road-to-road clearance intact.
                     if (face.contact() == RoadEnvelope.Contact.RETAINING_WALL
                           && box.maxY <= range[0] - below + RoadEnvelope.THICKNESS + 1.0E-7
                           && !occupied.is(Blocks.BEDROCK) && !occupied.hasBlockEntity()
                           && occupied.getFluidState().isEmpty() && Block.isShapeFullBlock(shape)
                           && (historicalFootings == null || !state.equals(historicalFootings.get(pos)))) {
                        break;
                     }
                     add(edge, changes, pos, state, AIR);
                     break;
                  }
               }
            }
         }
      } else {
         throw new IllegalArgumentException("道路或设施超出世界高度");
      }
   }

   private static final int INSTANT_LIMIT=16_384;
   // Only ZoneJobs has sliced validation AND sliced installation. Other
   // builders still rely on BudgetExceeded to dispatch their own batch jobs.
   static final class ZonedColumns extends TreeMap<BlockPos, Delta> {}

   static void add(Edge road, Map<BlockPos, TerrainEdits.Delta> changes, BlockPos p, TerrainEdits.State before, TerrainEdits.State after) {
      // Overlap is permission to place the road, not to turn excavation on,
      // destroy containers, or overwrite another system's paving ledger.
      if (ForceBuild.enabled() && (!road.terrainWork() || before.block().is(Blocks.BEDROCK)
            || before.block().hasBlockEntity() || before.data() != null
            || before.block().getBlock() instanceof ParkingFloor || HandPaving.isStop(before.block()))) return;
      if (before.block().is(Blocks.BEDROCK)) throw blockConflict(p, "路体或净空与基岩相交");
      if (!road.terrainWork()) throw blockConflict(p, "挖填已关闭，需要修改方块");
      changes.put(p, new TerrainEdits.Delta(p, before, after));
      if (changes.size() > INSTANT_LIMIT && !(changes instanceof ZonedColumns)) throw new TerrainEdits.BudgetExceeded();
   }

   // Physical fixtures and their invisible light cells do not necessarily
   // overlap. Protect only lights belonging to a live road at this position.
   static boolean roadLight(GraphStorage store, BlockPos pos) {
      if (LegacyZoneSupport.streetLamp(store, pos, true)) return true;
      for (UUID id : store.spatial.in(net.minecraft.world.level.ChunkPos.asLong(pos))) {
         var owned=store.terrain.get(id);
         if(owned!=null)for (var d:owned)
            if(d.pos().equals(pos)&&d.after().block().is(Blocks.LIGHT))return true;
      }
      return false;
   }

   private static void checkRegisteredPad(ServerLevel level, BlockPos at, BlockState block) {
      if (!(block.getBlock() instanceof ParkingFloor) && !HandPaving.isStop(block)) return;
      if (ForceBuild.enabled()) return;
      for (ParkingJobs.Site pad : GraphStorage.stored(level).parking.sites()) {
         if ((pad.y()==at.getY() || pad.y()+1==at.getY()) && ParkingArea.onPage(pad.bounds(), at))
            throw blockConflict(at,"道路进入既有停车场，请吸附至铺面边缘");
      }
   }

   private static Conflict blockConflict(BlockPos pos, String reason) {
      return new Conflict(new Point3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5), reason + "：" + pos.toShortString());
   }

   static void verify(ServerPlayer p, List<TerrainEdits.Delta> edits) {
      ServerLevel level = p.serverLevel();

      for (TerrainEdits.Delta d : edits) {
         BlockPos at = d.pos();
         if (!level.hasChunkAt(at) || !level.mayInteract(p, at) || !level.getWorldBorder().isWithinBounds(at)) {
            throw new IllegalStateException("挖填区块或建造权限已变化：" + at.toShortString());
         }

         if (!TerrainEdits.State.at(level, at).equals(d.before())) {
            throw new IllegalStateException("方块在预览后已改变：" + at.toShortString());
         }
      }
   }

   static void write(ServerLevel level, List<TerrainEdits.Delta> edits) {
      int begun = 0;

      try {
         for (TerrainEdits.Delta d : edits) {
            begun++;
            d.after().install(level, d.pos());
         }
      } catch (RuntimeException var6) {
         for (int i = begun - 1; i >= 0; i--) {
            TerrainEdits.Delta d = edits.get(i);
            d.before().install(level, d.pos());
         }

         throw var6;
      }
   }

   static boolean needsReview(TerrainEdits.Delta d) {
      return !d.before().block().isAir();
   }

   static void preview(CompoundTag reply, List<TerrainEdits.Delta> changes, int page) {
      changes = changes.stream().filter(TerrainEdits::needsReview).toList();
      int pages = Math.max(1, (changes.size() + 7) / 8);
      page = Math.max(0, Math.min(page, pages - 1));
      reply.putInt("Count", changes.size());
      reply.putInt("Pages", pages);
      reply.putInt("Page", page);
      ListTag list = new ListTag();

      for (int i = page * 8; i < Math.min(changes.size(), (page + 1) * 8); i++) {
         TerrainEdits.Delta d = changes.get(i);
         CompoundTag t = new CompoundTag();
         t.putLong("At", d.pos.asLong());
         t.putString("From", BuiltInRegistries.BLOCK.getKey(d.before.block.getBlock()).toString());
         t.putString("To", BuiltInRegistries.BLOCK.getKey(d.after.block.getBlock()).toString());
         list.add(t);
      }

      reply.put("Deltas", list);
   }

   private TerrainEdits() {
   }

   static final class BudgetExceeded extends IllegalArgumentException {
      BudgetExceeded() {
         super("单次挖填超出即时施工预算");
      }
   }

   private static final class ColumnPlan {
      private static final int COLUMNS_PER_SLICE = 64;
      private static final long SLICE_NANOS = 3000000L;
      final Geometry g;
      final Edge edge;
      final ServerLevel level;
      final TerrainEdits.View view;
      final GroundFillSupport fillSupport;
      final boolean excavated;
      final boolean rail;
      final Map<BlockPos, TerrainEdits.Delta> changes;
      final Set<BlockPos> slabCells = new HashSet<>();
      final Map<Cell, Double> fillLimits;
      final Map<Cell, List<Cavity>> cutCells = new HashMap<>();
      Map<BlockPos, State> historicalFootings;
      final Iterator<Cell> cells;
      final DeckColumnIndex deckIndex;
      final IslandSweep roundabout;
      final List<Deck> candidates = new ArrayList<>();
      Cell current;
      int progress;
      List<TerrainEdits.Delta> ready;

      ColumnPlan(ServerPlayer player, Geometry g, TerrainEdits.View view, GroundFillSupport fillSupport, boolean zoned) {
         EditorServer.checkArea(player, g);
         this.changes=zoned?new ZonedColumns():new TreeMap<>();
         this.g = g;
         this.edge = g.segment().edge();
         this.level = player.serverLevel();
         this.view = view;
         this.fillSupport = fillSupport;
         this.excavated = !this.edge.excavation().spans().isEmpty();
         this.rail = !this.edge.rail().sources().isEmpty();
         this.fillLimits = RailEmbankment.fillLimits(this.edge, g.ribbon());
         this.cells = g.cells().iterator();
         this.roundabout = IslandSweep.forRoad(g.segment(), this.level, view);
         this.deckIndex = g.decks().size() >= 16 && g.decks().size() <= 32768 ? new DeckColumnIndex(g.decks()) : null;
         ArrayList<Cavity> cavities = new ArrayList<>(RoadCut.interiors(g.ribbon(), this.edge));
         cavities.addAll(CycleUnderpass.openCuts(g.ribbon(), this.edge.profile()));

         for (Cavity cavity : cavities) {
            Deck face = cavity.floor();
            HashSet<Cell> covered = new HashSet<>();
            Footprint.visit(new Triangle(face.a(), face.b(), face.c()), covered, 16384);

            for (Cell cell : covered) {
               this.cutCells.computeIfAbsent(cell, k -> new ArrayList<>()).add(cavity);
            }
         }
      }

      boolean advance() {
         if (this.ready != null) {
            return true;
         } else {
            long deadline = System.nanoTime() + 3000000L;
            int count = 0;

            while (this.current != null || this.cells.hasNext()) {
               LatestPreviewWork.check();
               if (this.current == null) {
                  this.current = this.cells.next();
               }

               this.column(this.current);
               this.current = null;
               this.progress++;
               if (++count >= 64 || System.nanoTime() >= deadline) {
                  return false;
               }
            }

            LatestPreviewWork.check();
            this.finish();
            this.ready = List.copyOf(this.changes.values());
            this.progress++;
            return true;
         }
      }

      List<TerrainEdits.Delta> result() {
         if (this.ready == null) {
            throw new IllegalStateException("地形列校验尚未完成");
         } else {
            return this.ready;
         }
      }

      private void column(Cell cell) {
         if (this.roundabout != null) this.roundabout.sweep(cell, this.changes);
         int x = cell.x();
         int z = cell.z();
         double support = Double.POSITIVE_INFINITY;
         this.candidates.clear();
         if (this.deckIndex == null) {
            this.candidates.addAll(this.g.decks());
         } else {
            this.deckIndex.collect(x, z, this.candidates);
         }

         for (Deck face : this.candidates) {
            double[] h = face.heights(x, z, x + 1, z + 1);
            if (h != null) {
               support = Math.min(support, h[0]);
               if (!this.rail && h[0] <= h[1]) {
                  BlockPos seat = new BlockPos(x, (int)Math.floor(h[0] - 1.0E-6), z);
                  if (this.view.at(seat).block().getBlock() instanceof ParkingFloor
                     && face.heights(x + 1.0E-5, z + 1.0E-5, x + 1 - 1.0E-5, z + 1 - 1.0E-5) != null) {
                     checkRegisteredPad(this.level, seat, this.view.at(seat).block());
                  }
               }

               if (this.excavated) {
                  for (int y = (int)Math.floor(h[0] - face.thickness() + 1.0E-7); y < (int)Math.ceil(h[1] - 1.0E-7); y++) {
                     this.slabCells.add(new BlockPos(x, y, z));
                  }
               }

               TerrainEdits.obstructions(this.level, this.edge, this.rail, this.view, this.changes, face, x, z, h, 0.0, face.clearance());
            }
         }

         for (Cavity cavity : this.cutCells.getOrDefault(cell, List.of())) {
            double[] h = cavity.floor().heights(x, z, x + 1, z + 1);
            if (h != null) {
               h[1] = cavity.ceiling().heights(x, z, x + 1, z + 1)[1];
               TerrainEdits.obstructions(
                  this.level, this.edge, this.rail, this.view, this.changes, cavity.floor(), x, z, h, 0.0, 0.0, cavity.ceiling(), Double.isFinite(support), null
               );
            }
         }

         for (Deck facex : this.g.fixtureCells().getOrDefault(cell, List.of())) {
            double[] h = facex.heights(x, z, x + 1, z + 1);
            if (h != null) {
               TerrainEdits.obstructions(this.level, this.edge, this.rail, this.view, this.changes, facex, x, z, h, facex.thickness(), 0.0, null, false, historicalFootings);
            }
         }

         support = Math.min(support, this.fillLimits.getOrDefault(cell, Double.POSITIVE_INFINITY));
         if (Double.isFinite(support) && this.edge.structure() == Structure.GROUND) {
            support = this.fillSupport.limit(cell, support);
            ArrayList<BlockPos> pending = new ArrayList<>();
            boolean grounded = false;

            for (int y = (int)Math.floor(support) - 1; y >= this.level.getMinBuildHeight(); y--) {
               BlockPos pos = new BlockPos(x, y, z);
               TerrainEdits.State state = this.view.at(pos);
               if (Block.isShapeFullBlock(state.block().getCollisionShape(this.level, pos))) {
                  grounded = true;
                  break;
               }

               if (!this.rail || !RailSelection.preserve(state.block().getBlock())) {
                  if (!state.block().isAir()) checkRegisteredPad(this.level, pos, state.block());
                  pending.add(pos);
               }
            }

            if (!grounded && ForceBuild.enabled()) return;
            if (!grounded) {
               throw new IllegalArgumentException("地面结构下方直至世界底部都没有地基");
            } else {
               for (BlockPos posx : pending) {
                  TerrainEdits.add(this.edge, this.changes, posx, this.view.at(posx), TerrainEdits.FILL);
               }
            }
         }
      }

      private void finish() {
         if (this.excavated) {
            TunnelSurface.clearUnsupportedGrowth(this.level, this.g, this.view, this.changes);
         }

         LinkedHashSet<BlockPos> cuts = new LinkedHashSet<>();

         for (TerrainEdits.Delta d : this.changes.values()) {
            if (ZoneVegetation.log(d.before().block())) {
               cuts.add(d.pos());
            }
         }

         if (!cuts.isEmpty()) {
            ZoneVegetation plants = ZoneVegetation.forSurvey(
               this.level,
               p -> {
                  TerrainEdits.Delta plannedx = this.changes.get(p);
                  return plannedx != null && plannedx.after().equals(TerrainEdits.AIR) && plannedx.before().block().is(Blocks.BEE_NEST)
                     ? TerrainEdits.AIR.block()
                     : this.view.at(p).block();
               }
            );

            for (BlockPos p : (this.roundabout != null ? this.roundabout.vegetation : plants).clearTrees(cuts)) {
               if (this.changes instanceof ZonedColumns && !this.g.cells().contains(new Cell(p.getX(), p.getZ()))) continue;
               if (!this.changes.containsKey(p)) {
                  TerrainEdits.add(this.edge, this.changes, p, this.view.at(p), TerrainEdits.AIR);
               }
            }
         }

         if (this.excavated) {
            TerrainEdits.sealWaterBoundary(this.changes, this.view, this.slabCells);
         }

         HashSet<BlockPos> streetHeads = new HashSet<>();

         for (Site lamp : this.edge.streetLights()) {
            for (Part part : lamp.parts()) {
               if (part.surface() == Surface.LAMP) {
                  Point3 px = part.a().mix(part.b(), 0.5);
                  streetHeads.add(BlockPos.containing(px.x(), px.y() - 0.05, px.z()));
               }
            }
         }

         for (Part fixture : this.g.fixtures()) {
            if (fixture.surface() == Surface.LAMP || fixture.surface() == Surface.TOLL_BEACON) {
               Point3 px = fixture.a().mix(fixture.b(), 0.5);
               BlockPos pos = BlockPos.containing(px.x(), px.y() - 0.05, px.z());
               if (fixture.lining() != null) {
                  Lining run = fixture.lining();
                  Station station = this.g.ribbon().station((run.from() + run.to()) * 0.5);
                  double inward = -Math.signum(run.left() + run.right()) * Math.min(1.5, this.edge.profile().width() / 4.0);
                  pos = BlockPos.containing(px.x() + inward * station.rightX(), px.y() - 1.5, px.z() + inward * station.rightZ());
               }

               TerrainEdits.State source = this.view.at(pos);
               TerrainEdits.Delta atHead = this.changes.get(pos);
               if ((atHead == null ? source : atHead.after()).block().isAir()) {
                  TerrainEdits.add(this.edge, this.changes, pos, source, new TerrainEdits.State(Blocks.LIGHT.defaultBlockState(), null));
               }

               if (streetHeads.contains(pos)) {
                  for (int drop = 1; drop <= 4; drop++) {
                     BlockPos below = pos.below(drop);
                     TerrainEdits.State original = this.view.at(below);
                     TerrainEdits.Delta planned = this.changes.get(below);
                     BlockState block = planned == null ? original.block() : planned.after().block();
                     if (!block.isAir() && !block.is(Blocks.LIGHT)) {
                        break;
                     }

                     if (drop == 4) {
                        TerrainEdits.add(this.edge, this.changes, below, original, new TerrainEdits.State(Blocks.LIGHT.defaultBlockState(), null));
                     }
                  }
               }
            }
         }

         if (!this.rail) {
            TerrainEdits.lightCarriageway(this.g, this.view, this.changes);
         }
      }
   }

   record Delta(BlockPos pos, TerrainEdits.State before, TerrainEdits.State after) {
      static TerrainEdits.Delta shared(TerrainEdits.Delta a, TerrainEdits.Delta b) {
         return merge(a, b, ForceBuild.enabled());
      }

      // A committed overlap must remain readable after the server turns the
      // switch off. Fresh plans always go through shared(...) with current policy.
      static TerrainEdits.Delta recorded(TerrainEdits.Delta a, TerrainEdits.Delta b) {
         return merge(a, b, true);
      }

      private static TerrainEdits.Delta merge(TerrainEdits.Delta a, TerrainEdits.Delta b, boolean allowFillOverlap) {
         if (a.equals(b)) {
            return a;
         } else {
            if (a.before.equals(b.before)) {
               Block seal = (Block)RoadCollisionBlocks.DRY_LINING.get();
               if (allowFillOverlap) {
                  if (a.after.equals(FILL) && b.clearance(seal)) return b;
                  if (b.after.equals(FILL) && a.clearance(seal)) return a;
               }
               if (a.after.block().is(seal) && (b.after.equals(TerrainEdits.AIR) || b.after.block().is(Blocks.LIGHT))) {
                  return a;
               }

               if (b.after.block().is(seal) && (a.after.equals(TerrainEdits.AIR) || a.after.block().is(Blocks.LIGHT))) {
                  return b;
               }

               if (a.after.equals(TerrainEdits.AIR) && b.after.block().is(Blocks.LIGHT)) {
                  return b;
               }

               if (b.after.equals(TerrainEdits.AIR) && a.after.block().is(Blocks.LIGHT)) {
                  return a;
               }
            }

            throw new IllegalArgumentException("多个路段对同一方块的挖填要求冲突：" + a.pos.toShortString());
         }
      }

      private boolean clearance(Block seal) {
         return after.equals(AIR) || after.block().is(Blocks.LIGHT) || after.block().is(seal);
      }

      TerrainEdits.Delta reversed() {
         return new TerrainEdits.Delta(this.pos, this.after, this.before);
      }

      CompoundTag save() {
         CompoundTag t = new CompoundTag();
         t.putLong("At", this.pos.asLong());
         t.put("From", this.before.save());
         t.put("To", this.after.save());
         return t;
      }

      static TerrainEdits.Delta read(CompoundTag t) {
         return new TerrainEdits.Delta(
            BlockPos.of(t.getLong("At")), TerrainEdits.State.read(t.getCompound("From")), TerrainEdits.State.read(t.getCompound("To"))
         );
      }
   }

   record Ownership(Map<UUID, List<TerrainEdits.Delta>> entries) {
      static final TerrainEdits.Ownership EMPTY = new TerrainEdits.Ownership(Map.of());

      Ownership(Map<UUID, List<TerrainEdits.Delta>> entries) {
         entries = Map.copyOf(entries);
         this.entries = entries;
      }

      TerrainEdits.Ownership with(TerrainEdits.Ownership other) {
         if (other.entries.isEmpty()) {
            return this;
         } else {
            HashMap<UUID, List<TerrainEdits.Delta>> all = new HashMap<>(this.entries);
            all.putAll(other.entries);
            return new TerrainEdits.Ownership(all);
         }
      }

      ListTag save() {
         ListTag out = new ListTag();
         this.entries.forEach((id, items) -> {
            if (!items.isEmpty()) {
               CompoundTag record = new CompoundTag();
               record.putUUID("Road", id);
               // Legacy ledgers keep their exact wire format. Large batched
               // drives did not exist in that format and use the zone palette.
               record.put("Changes", items.size()>INSTANT_LIMIT ? ZoneArchive.encode(items) : TerrainEdits.encode(items));
               out.add(record);
            }
         });
         return out;
      }

      static TerrainEdits.Ownership read(ListTag list) {
         HashMap<UUID, List<TerrainEdits.Delta>> result = new HashMap<>();

         for (Tag e : list) {
            CompoundTag t = (CompoundTag)e;
            result.put(t.getUUID("Road"), TerrainEdits.decode(t.getList("Changes", 10)));
         }

         return new TerrainEdits.Ownership(result);
      }

      Map<BlockPos, TerrainEdits.Delta> positions() {
         return positions(true);
      }

      private Map<BlockPos, TerrainEdits.Delta> positions(boolean allowFillOverlap) {
         HashMap<BlockPos, TerrainEdits.Delta> result = new HashMap<>();

         for (List<TerrainEdits.Delta> list : this.entries.values()) {
            for (TerrainEdits.Delta d : list) {
               result.merge(d.pos(), d, allowFillOverlap ? Delta::recorded : Delta::shared);
            }
         }

         return result;
      }
   }

   static final class Preparation {
      final ServerPlayer player;
      final GraphStorage store;
      final Change change;
      final List<Geometry> geometry;
      final Map<Long, Long> terrainSnapshot;
      final long graphRevision;
      private final TerrainEdits.Ownership before;
      private final Map<BlockPos, TerrainEdits.Delta> original;
      private final Map<BlockPos, TerrainEdits.Delta> allOwned;
      private final TerrainEdits.View observed;
      private final TerrainEdits.View originalView;
      private final GroundFillSupport fillSupport;
      private final Map<UUID, List<TerrainEdits.Delta>> next = new HashMap<>();
      private int planned;
      private int progress;
      private TerrainEdits.ColumnPlan columnPlan;
      private boolean zoned;
      // Only multi-tick jobs retain a read set. The chunk counters are a fast
      // path, not proof that a player changed this particular construction.
      private it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<State> samples;
      Preparation watch(){
         if(samples==null)samples=new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
         return this;
      }
      private State sample(BlockPos p){
         State value=observed.at(p);
         if(samples!=null)samples.putIfAbsent(p.asLong(),value);
         return value;
      }
      private Map<Long,Long> lastChecked;
      boolean current(){
         var level=player.serverLevel();
         if(graphRevision!=store.graph.revision())return false;
         if(ContinuousCollision.current(level,lastChecked==null?terrainSnapshot:lastChecked))return true;
         if(samples==null)return false;
         for(var item:samples.long2ObjectEntrySet()){
            BlockPos at=BlockPos.of(item.getLongKey());
            if(!level.hasChunkAt(at) || !item.getValue().equals(observed.at(at)))return false;
         }
         for(var pos:original.keySet()){
            if(!level.hasChunkAt(pos)||!observed.at(pos).equals(allOwned.get(pos).after()))return false;
         }
         lastChecked=ContinuousCollision.snapshot(level,geometry,original.keySet());
         return true;
      }

      Preparation forZone() {
         this.zoned=true;
         return watch();
      }
      private Change ready;

      Preparation(ServerPlayer player, GraphStorage store, Change change, List<Geometry> geometry, TerrainEdits.View observed) {
         this(player, store, change, geometry, observed, List.of());
      }

      Preparation(ServerPlayer player, GraphStorage store, Change change, List<Geometry> geometry, TerrainEdits.View observed, List<Segment> fillContext) {
         this.player = player;
         this.store = store;
         this.change = change;
         this.geometry = List.copyOf(geometry);
         this.observed = observed;
         this.fillSupport = GroundFillSupport.finished(store, change, geometry, fillContext);
         this.graphRevision = store.graph.revision();
         this.before = TerrainEdits.subset(store.terrain, change.before());
         this.original = this.before.positions();
         this.allOwned = new TerrainEdits.Ownership(store.terrain).positions();
         this.originalView = originalView(store.terrain, change.before(), this.allOwned, this::sample);

         for (TerrainEdits.Delta d : this.original.values()) {
            if (!observed.at(d.pos()).equals(this.allOwned.get(d.pos()).after())) {
               throw new IllegalStateException("SR 拥有的方块已被外部修改：" + d.pos().toShortString());
            }
         }

         this.terrainSnapshot = ContinuousCollision.snapshot(player.serverLevel(), geometry, this.original.keySet());
      }

      private boolean replayFootings;

      // Only a replay with different receipts may opt into a second survey.
      // A pre-fix road can own full voxels under its wall. Recompute their
      // excavation using the original rule, never copy a saved delta into
      // the result. The caller must still compare all three ledgers.
      boolean retryHistoricalFootings() {
         if (replayFootings || ready == null || !ready.previous().equals(change.previous())
               || ready.next().equals(change.next())) return false;
         for (var g : geometry) {
            var edge = g.segment().edge();
            if (edge.excavation().spans().isEmpty() || !edge.rail().sources().isEmpty()) continue;
            var saved = change.next().entries().get(edge.id());
            if (saved == null || saved.equals(ready.next().entries().get(edge.id()))) continue;
            replayFootings = true;
            planned = 0;
            next.clear();
            ready = null;
            return true;
         }
         return false;
      }

      int planned() {
         return this.planned;
      }

      int progress() {
         return this.progress;
      }

      int total() {
         return this.geometry.size();
      }

      boolean advance() {
         if (this.ready != null) {
            return true;
         } else {
            if (this.planned < this.geometry.size()) {
               Geometry g = this.geometry.get(this.planned);
               UUID id = g.segment().edge().id();
               if (PierPriority.onlySupports(this.store.graph.segment(id), g.segment())) {
                  List<TerrainEdits.Delta> owned = this.before.entries().get(id);
                  if (owned != null) {
                     this.next.put(id, owned);
                  }

                  this.planned++;
                  this.progress++;
                  return false;
               }

               if (this.columnPlan == null) {
                  this.columnPlan = new TerrainEdits.ColumnPlan(
                     this.player, g, this.originalView, this.fillSupport, this.zoned
                  );
                  if (replayFootings && !g.segment().edge().excavation().spans().isEmpty()) {
                     var expected = new HashMap<BlockPos, State>();
                     for (var d : change.next().entries().getOrDefault(id, List.of())) {
                        if (d.after().equals(AIR) || d.after().block().is(RoadCollisionBlocks.DRY_LINING.get())) {
                           expected.put(d.pos(), d.before());
                        }
                     }
                     this.columnPlan.historicalFootings = expected;
                  }
               }

               int beforeProgress = this.columnPlan.progress;
               boolean finished = this.columnPlan.advance();
               this.progress = this.progress + (this.columnPlan.progress - beforeProgress);
               if (!finished) {
                  return false;
               }

               List<TerrainEdits.Delta> deltas = this.columnPlan.result();
               if (!deltas.isEmpty()) {
                  this.next.put(g.segment().edge().id(), deltas);
               }

               this.columnPlan = null;
               this.planned++;
               this.progress++;
            }

            if (this.planned < this.geometry.size()) {
               return false;
            } else {
               TerrainEdits.Ownership after = new TerrainEdits.Ownership(this.next);
               this.ready = new Change(
                  this.change.id(),
                  this.change.before(),
                  this.change.after(),
                  this.before,
                  after,
                  TerrainEdits.shared(this.store.terrain, this.change.before(), this.original, after)
               );
               return true;
            }
         }
      }

      Change result() {
         if (this.ready == null) {
            throw new IllegalStateException("地形规划尚未完成");
         } else {
            return this.ready;
         }
      }
   }

   record State(BlockState block, CompoundTag data) {
      static TerrainEdits.State at(ServerLevel level, BlockPos p) {
         return RoadCollisionBlocks.isDeck(level.getBlockState(p)) ? TerrainEdits.AIR : raw(level, p);
      }

      static TerrainEdits.State raw(ServerLevel level, BlockPos p) {
         BlockState block = level.getBlockState(p);
         if (block.isAir()) {
            return TerrainEdits.AIR;
         } else {
            BlockEntity entity = block.hasBlockEntity() ? level.getBlockEntity(p) : null;
            return new TerrainEdits.State(block, entity == null ? null : entity.saveWithFullMetadata(level.registryAccess()));
         }
      }

      CompoundTag save() {
         CompoundTag t = new CompoundTag();
         t.put("Block", NbtUtils.writeBlockState(this.block));
         if (this.data != null) {
            t.put("Data", this.data.copy());
         }

         return t;
      }

      static TerrainEdits.State read(CompoundTag t) {
         return new TerrainEdits.State(
            NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), t.getCompound("Block")), t.contains("Data") ? t.getCompound("Data").copy() : null
         );
      }

      void install(ServerLevel level, BlockPos p) {
         BlockEntity current = level.getBlockState(p).hasBlockEntity() ? level.getBlockEntity(p) : null;
         if (current != null) {
            if (current instanceof Clearable inventory) {
               inventory.clearContent();
            }

            level.removeBlockEntity(p);
         }

         if (level.getBlockState(p) != this.block && !level.setBlock(p, this.block, 50)) {
            throw new IllegalStateException("方块写入失败：" + p.toShortString());
         } else {
            if (this.data != null) {
               BlockEntity restored = BlockEntity.loadStatic(p, this.block, this.data.copy(), level.registryAccess());
               if (restored == null) {
                  throw new IllegalStateException("方块实体恢复失败：" + p.toShortString());
               }

               level.setBlockEntity(restored);
               restored.setChanged();
               level.sendBlockUpdated(p, this.block, this.block, 2);
            }
         }
      }
   }

   // Read the actual original block for all surveys. An older fill can occupy
   // an originally empty cell. Keep its owner's receipt and let the crossing
   // road claim AIR there, so removing the crossing reinstalls exactly the fill.
   static View originalView(Map<UUID, List<Delta>> owners, List<Segment> replacing, Map<BlockPos, Delta> owned, View observed) {
      View natural = p -> originalAt(owned, p, observed.at(p));
      if (!ForceBuild.enabled() || owned.isEmpty()) return natural;
      Set<UUID> removed = replacing.stream().map(s -> s.edge().id()).collect(Collectors.toSet());
      Set<BlockPos> filled = new HashSet<>();
      owners.forEach((id, entries) -> {
         if (!removed.contains(id)) for (Delta d : entries) {
            if (d.after().equals(FILL) && d.before().block().isAir()) filled.add(d.pos());
         }
      });
      if (filled.isEmpty()) return natural;
      return new View() {
         public State at(BlockPos p) { return natural.at(p); }
         public boolean coveredByFill(BlockPos p) { return filled.contains(p); }
      };
   }

   interface View {
      TerrainEdits.State at(BlockPos var1);
      default boolean coveredByFill(BlockPos p) { return false; }
   }
}
