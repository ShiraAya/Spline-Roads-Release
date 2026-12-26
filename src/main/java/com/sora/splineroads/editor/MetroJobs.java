package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.mojang.logging.LogUtils;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.BridgePiers;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;

final class MetroJobs {
   private static final TicketType<UUID> TICKET = TicketType.create("splineroads_metro", UUID::compareTo);
   private static final ExecutorService WORK = Executors.newSingleThreadExecutor(task -> {
      Thread t = new Thread(task, "SplineRoads-metro");
      t.setDaemon(true);
      return t;
   });
   private static final Logger LOG = LogUtils.getLogger();
   private final Map<UUID, MetroJobs.Review> reviews = new LinkedHashMap<>();
   private final Set<UUID> pages = new LinkedHashSet<>();
   private final Map<UUID, MetroPlan.Site> stations = new LinkedHashMap<>();
   private final MetroRename names = new MetroRename(this.stations);
   private MetroRename.Job naming;
   private MetroJobs.Build build;
   private MetroJobs.Repair repair;

   void rename(ServerPlayer player, GraphStorage store, CompoundTag input) {
      requireMtr();
      this.available(player, store);
      this.cancel(player);
      this.naming = this.names.start(player, input, WORK);
   }

   void sites(ServerPlayer player, CompoundTag input) {
      requireMtr();
      this.cancel(player);
      CompoundTag t = status(input.getLong("Request"), "本维度可选独立车站 " + this.stations.size() + " 座 · 请选择两站");
      ListTag rows = new ListTag();

      for (MetroPlan.Site site : this.stations.values()) {
         rows.add(site.save());
      }

      t.put("MetroSites", rows);
      EditorNetwork.tell(player, t);
   }

   private MetroPlan.Request resolve(MetroPlan.Request raw) {
      if (raw.mode() == MetroPlan.Mode.EXTEND) {
         if (!raw.sites().isEmpty() && raw.stops().size() == 1) {
            MetroPlan.Site site = this.stations.get(raw.sites().get(0).id());
            if (site != null && site.stop().length() != 0) {
               MetroPlan.Stop draft = raw.stops().get(0);
               Direction dir = raw.direction();
               if (dir != Direction.EAST && dir != Direction.SOUTH) {
                  throw new IllegalArgumentException("扩建方向须为东西或南北");
               } else {
                  Direction across = site.forward().getClockWise();
                  int side = draft.surface().equals(site.stop().surface())
                     ? 0
                     : Integer.compare(draft.surface().get(across.getAxis()), site.stop().surface().get(across.getAxis()))
                        * across.getAxisDirection().getStep();
                  MetroPlan.Stop placed = site.extension(
                     draft.island(), draft.length(), draft.width(), draft.one(), draft.two(), side, draft.level(), draft.offset(), dir
                  );
                  if (!placed.surface().equals(draft.surface())) {
                     throw new IllegalArgumentException("扩建站位已变化，请重新选择站台组");
                  } else {
                     ArrayList<MetroPlan.Site> groups = new ArrayList<>();
                     groups.add(site);

                     for (MetroPlan.Site peer : this.stations.values()) {
                        if (peer.root().equals(site.root()) && !peer.id().equals(site.id())) {
                           groups.add(peer);
                        }
                     }

                     MetroPlan.Stop stop = new MetroPlan.Stop(
                        placed.surface(),
                        placed.name(),
                        placed.level(),
                        placed.offset(),
                        placed.island(),
                        placed.one(),
                        placed.two(),
                        placed.length(),
                        placed.width(),
                        List.of(),
                        false,
                        draft.entryStyle(),
                        draft.platformStyle(),
                        draft.hallStyle()
                     );
                     return new MetroPlan.Request(List.of(stop), stop.length(), null, MetroPlan.Mode.EXTEND, dir, groups, false, false);
                  }
               }
            } else {
               throw new IllegalArgumentException("原站未预留换乘通道，请选择新版独立站");
            }
         } else {
            throw new IllegalArgumentException("请选择要增加站台的车站");
         }
      } else if (raw.mode() != MetroPlan.Mode.LINK) {
         return raw;
      } else {
         List<MetroPlan.Site> refs = raw.sites();
         if (refs.size() == 2 && !refs.get(0).id().equals(refs.get(1).id())) {
            MetroPlan.Site a = this.stations.get(refs.get(0).id());
            MetroPlan.Site b = this.stations.get(refs.get(1).id());
            if (a == null || b == null) {
               throw new IllegalArgumentException("所选车站已变化，请刷新站表");
            } else if (a.root().equals(b.root())) {
               throw new IllegalArgumentException("请选择两个不同车站的站台组");
            } else {
               Axis axis = a.forward().getAxis();
               if (a.forward() == b.forward() && a.stop().center().get(axis) > b.stop().center().get(axis)) {
                  MetroPlan.Site old = a;
                  a = b;
                  b = old;
               }

               return new MetroPlan.Request(
                  List.of(a.stop(), b.stop()),
                  Math.max(a.length(), b.length()),
                  raw.siding(),
                  MetroPlan.Mode.LINK,
                  a.forward(),
                  List.of(a, b),
                  raw.access(),
                  raw.turnback()
               );
            }
         } else {
            throw new IllegalArgumentException("请选择两座不同的已建车站");
         }
      }
   }

   private void remember(MetroPage page, boolean undo) {
      MetroPlan.Request req = page.plan().request();
      if (!page.plan().markers() && (req.mode() == MetroPlan.Mode.SINGLE || req.mode() == MetroPlan.Mode.EXTEND)) {
         UUID root = req.mode() == MetroPlan.Mode.EXTEND ? req.sites().get(0).root() : page.id();
         if (undo) {
            this.stations.remove(page.id());
         } else {
            this.stations.put(page.id(), new MetroPlan.Site(page.id(), req.stops().get(0), req.length(), page.plan().forward(), root, page.plan().passage()));
         }

         this.names.remember(page, undo);
      }
   }

   private static MetroJobs.Shape shape(MetroPlan.Request input, int angle, UUID owner, UUID id, MetroPlan.Origin origin, boolean markers) {
      if (origin != null) {
         MetroPlan.Stop station = input.stops().get(0);
         MetroPlan.Stop live = station.surveyed(origin.name(), station.length(), station.overRoad());
         input = new MetroPlan.Request(List.of(live), input.length(), null, MetroPlan.Mode.EXTEND, input.direction(), input.sites(), false, false);
      }

      MetroPlan planned = markers ? MetroMarkers.plan(input) : MetroRails.plan(input, angle);
      MetroPlan plan = origin == null ? planned : new MetroPlan(input, planned.forward(), planned.spans(), origin);
      MetroWorks.Layout works = MetroWorks.layout(plan, null, true);
      if (input.mode() == MetroPlan.Mode.EXTEND) {
         plan = new MetroPlan(plan.request(), plan.forward(), plan.spans(), origin, false, MetroWorks.connections(plan).get(0));
      }

      if (works.blocks().size() > Runtime.getRuntime().maxMemory() / 750L) {
         throw new IllegalArgumentException("内存不足以安全保存地铁施工前快照");
      } else {
         return new MetroJobs.Shape(plan, works, chunks(plan, works.blocks().keySet()), markers ? List.of() : MetroBed.roads(owner, id, plan));
      }
   }

   private static Set<ChunkPos> chunks(MetroPlan plan, Collection<BlockPos> cells) {
      LinkedHashSet<ChunkPos> set = new LinkedHashSet<>();

      for (BlockPos cell : cells) {
         set.add(new ChunkPos(cell));
      }

      if (plan.request().mode() == MetroPlan.Mode.EXTEND && !plan.passage().isEmpty()) {
         BlockPos gate = plan.passage().get(0);

         for (int u : new int[]{-2, 2}) {
            for (int v : new int[]{-2, 2}) {
               set.add(new ChunkPos(gate.offset(u, 0, v)));
            }
         }
      }

      if (plan.request().siding() != null) {
         set.add(new ChunkPos(plan.request().siding()));
      }

      for (BlockPos p : contacts(plan)) {
         set.add(new ChunkPos(p));
      }

      return set;
   }

   private static Set<BlockPos> contacts(MetroPlan plan) {
      MetroPlan.Request req = plan.request();
      if (req.mode() != MetroPlan.Mode.LINK) {
         return Set.of();
      } else {
         HashSet<BlockPos> points = new HashSet<>();

         for (int i = 0; i < 2; i++) {
            MetroPlan.Site site = req.sites().get(i);

            for (int track = 1; track <= 2; track++) {
               for (int side : new int[]{-1, 1}) {
                  points.add(site.platform(side, track));
                  if (side == req.linkSide(i) || (i == 0 ? req.access() : req.turnback())) {
                     points.add(site.node(side, track));
                  }
               }
            }
         }

         return points;
      }
   }

   private static void checkSiding(ServerLevel world, MetroPlan plan) {
      for (BlockPos node : contacts(plan)) {
         if (!BuiltInRegistries.BLOCK.getKey(world.getBlockState(node).getBlock()).equals(ResourceLocation.fromNamespaceAndPath("mtr", "rail"))) {
            throw new MetroSurvey.Conflict(node, "既有站台或接轨节点已变化，请检查后再试");
         }
      }

      BlockPos p = plan.request().siding();
      if (p != null && !BuiltInRegistries.BLOCK.getKey(world.getBlockState(p).getBlock()).equals(ResourceLocation.fromNamespaceAndPath("mtr", "rail"))) {
         throw new MetroSurvey.Conflict(p, "车厂侧线的列车节点已缺失");
      }
   }

   private static void requireMtr() {
      if (!MetroBridge.available()) {
         throw new IllegalArgumentException(MetroBridge.REQUIRED);
      }
   }

   private static void failure(ServerPlayer p, long request, Throwable error) {
      failure(p, request, error, null, null);
   }

   private static void failure(ServerPlayer p, long request, Throwable error, MetroPlan.Request physical, MetroPlan trace) {
      while (error instanceof CompletionException && error.getCause() != null) {
         error = error.getCause();
      }

      if (!(error instanceof IllegalArgumentException)) {
         LOG.error("Metro job failed", error);
      }

      if (p != null) {
         CompoundTag t = status(request, Objects.toString(error.getMessage(), "地铁施工失败，请重新预览"));
         t.putBoolean("Error", true);
         if (error instanceof MetroSurvey.Conflict conflict) {
            conflict.write(t);
            if (physical != null && physical.mode() != MetroPlan.Mode.LINK) {
               t.put("MetroRejected", physical.save());
            }

            if (trace != null && trace.request().mode() == MetroPlan.Mode.LINK) {
               t.put("MetroRejectedLink", trace.save());
            }
         }

         EditorNetwork.tell(p, t);
      }
   }

   static CompoundTag status(long request, String text) {
      CompoundTag t = EditorNetwork.message("status");
      t.putLong("Request", request);
      t.putString("Text", text);
      return t;
   }

   private static void progress(ServerPlayer player, long request, String text) {
      if (player != null) {
         CompoundTag t = status(request, text);
         t.putBoolean("MetroProgress", true);
         EditorNetwork.tell(player, t);
      }
   }

   void cancel(ServerPlayer player) {
      MetroJobs.Review r = this.reviews.remove(player.getUUID());
      if (r != null) {
         r.release(player.serverLevel());
         if (r.geometry != null) {
            r.geometry.cancel(false);
         }
      }
   }

   void preview(ServerPlayer player, CompoundTag input) {
      this.cancel(player);
      MetroPlan.Request request = this.resolve(MetroPlan.Request.read(input.getCompound("Metro")));
      if (request.mode() != MetroPlan.Mode.SINGLE || request.siding() != null) {
         requireMtr();
      }

      MetroSurvey.validate(player.serverLevel(), request);
      MetroStreet.Survey snapshot = new MetroStreet(GraphStorage.in(player.serverLevel()).spatial).survey(request);
      if (!request.equals(snapshot.request())) {
         MetroSurvey.validate(player.serverLevel(), snapshot.request());
      }

      this.reviews.put(player.getUUID(), new MetroJobs.Review(player, input.getLong("Request"), snapshot));
   }

   private void available(ServerPlayer player, GraphStorage store) {
      if (this.build == null && this.repair == null && this.naming == null) {
         store.zones.checkIdle(player);
         store.parking.checkIdle(player);
      } else {
         throw new IllegalArgumentException("请等待当前地铁工程完成");
      }
   }

   void commit(ServerPlayer p, GraphStorage store, CompoundTag t) {
      this.available(p, store);
      MetroJobs.Review r = this.reviews.get(p.getUUID());
      if (r != null && r.approved && r.forced == ForceBuild.enabled() && t.hasUUID("MetroToken") && r.id.equals(t.getUUID("MetroToken"))) {
         Path path = MetroPage.path(p.serverLevel(), r.id);
         this.reviews.remove(p.getUUID());
         this.build = new MetroJobs.Build(p, r.id, t.getLong("Request"), false, false, CompletableFuture.supplyAsync(() -> r.page.prepare(path, false, r.forced), WORK));
      } else {
         throw new IllegalArgumentException("地铁方案已变化，请重新预览");
      }
   }

   boolean history(ServerPlayer p, GraphStorage store, UUID id, boolean undo, long request) {
      if (this.names.owns(id)) {
         requireMtr();
         this.available(p, store);
         this.cancel(p);
         this.naming = this.names.replay(p, request, id, undo, WORK);
         return true;
      } else if (!this.pages.contains(id)) {
         return false;
      } else {
         this.available(p, store);
         Path path = MetroPage.path(p.serverLevel(), id);
         // Capture the approved historical policy before leaving the server thread.
         boolean forced = ForceBuild.enabled();
         this.build = new MetroJobs.Build(p, id, request, true, undo, CompletableFuture.supplyAsync(() -> MetroPage.read(path, undo, forced), WORK));
         return true;
      }
   }

   boolean installing() {
      return this.build != null && this.build.transaction != null || this.naming != null && this.naming.update != null;
   }

   void tick(ServerLevel world, GraphStorage store) {
      if (this.naming != null) {
         MetroRename.Job job = this.naming;

         try {
            if (!job.advance(world, store)) {
               return;
            }
         } catch (LinkageError | RuntimeException var9) {
            if (job.transaction != null) {
               try {
                  TerrainJournal.recover(world, store, job.written);
               } catch (RuntimeException var7) {
                  var9.addSuppressed(var7);
               }
            }

            failure(job.player(world), job.request, var9);
         }

         job.release(world);
         this.naming = null;
      } else if (this.repair != null) {
         if (MetroBridge.available()) {
            this.recover(world, store);
         }
      } else {
         if (this.build != null) {
            MetroJobs.Build job = this.build;

            try (var policy = ForceBuild.scope(job.forced)) {
               job.tick(world, store, job.player(world));
            } catch (LinkageError | RuntimeException var10) {
               if (this.build == job) {
                  job.abort(world, store, var10);
               } else {
                  LOG.error("Metro checkpoint pending", var10);
               }
            }
         }

         if (!this.installing() && !this.reviews.isEmpty()) {
            Iterator<MetroJobs.Review> it = this.reviews.values().iterator();

            while (it.hasNext()) {
               MetroJobs.Review review = it.next();
               ServerPlayer p = review.player(world);
               if (p != null && (!review.approved || world.getGameTime() - review.touched <= 12000L)) {
                  if (!review.approved) {
                     try {
                        if (review.forced != ForceBuild.enabled()) throw new IllegalArgumentException("强制建造设置已变化，请重新预览");
                        review.advance(world, store, p);
                     } catch (LinkageError | RuntimeException var8) {
                        review.release(world);
                        it.remove();
                        failure(p, review.request, var8, review.physical, review.geometryPlan);
                     }
                  }
               } else {
                  review.release(world);
                  it.remove();
               }
            }
         }
      }
   }

   private static void remove(Path path) {
      try {
         Files.deleteIfExists(path);
      } catch (IOException var2) {
         LOG.warn("Metro history cleanup failed", var2);
      }
   }

   void afterSave(EditHistory history, Path data) {
      this.names.trim(history);
      this.pages.removeIf(id -> {
         if (!history.contains(id) && (this.build == null || !this.build.id.equals(id))) {
            WORK.execute(() -> remove(MetroPage.path(data, id)));
            return true;
         } else {
            return false;
         }
      });
   }

   void reconcile(MetroPage page, boolean wanted) {
      this.reconcile(page, wanted, false);
   }

   void reconcile(MetroPage page, boolean wanted, boolean forced) {
      if (!page.plan().markers()) {
         this.repair = new MetroJobs.Repair(page, wanted, forced);
      }
   }

   private void recover(ServerLevel world, GraphStorage store) {
      MetroJobs.Repair rec = this.repair;
      MetroPage page = rec.page;
      if (world.getGameTime() >= rec.retry) {
         try (var policy = ForceBuild.scope(rec.forced)) {
            if (rec.installed == null) {
               rec.installed = MetroBridge.installed(world, page.id(), page.plan());
            }

            if (!rec.installed.isDone()) {
               return;
            }

            if (rec.installed.join() != rec.wanted) {
               if (rec.transfer == null) {
                  rec.transfer = MetroBridge.apply(world, page.id(), page.plan(), !rec.wanted, false, page.footprint());
               }

               if (!rec.transfer.isDone()) {
                  return;
               }

               rec.transfer.join();
            }

            this.repair = null;
            store.setDirty();
         } catch (LinkageError | RuntimeException var6) {
            LOG.error("Metro recovery requires an unchanged MTR project {}", page.id(), var6);
            rec.installed = null;
            rec.transfer = null;
            rec.retry = world.getGameTime() + 1200L;
         }
      }
   }

   void save(CompoundTag root) {
      this.names.save(root);
      ListTag refs = new ListTag();

      for (MetroPlan.Site site : this.stations.values()) {
         refs.add(site.save());
      }

      root.put("MetroSites", refs);
      ListTag list = new ListTag();

      for (UUID id : this.pages) {
         list.add(NbtUtils.createUUID(id));
      }

      root.put("MetroPages", list);
      if (this.repair != null) {
         CompoundTag t = this.repair.page.plan().save();
         t.putUUID("Id", this.repair.page.id());
         t.putBoolean("Wanted", this.repair.wanted);
         if (this.repair.forced) t.putBoolean("MetroForced", true);
         t.putLongArray("Footprint", this.repair.page.footprint().stream().mapToLong(BlockPos::asLong).toArray());
         root.put("MetroRecovery", t);
      }
   }

   void read(CompoundTag root) {
      this.names.read(root);

      for (Tag row : root.getList("MetroSites", 10)) {
         MetroPlan.Site site = MetroPlan.Site.read((CompoundTag)row);
         this.stations.put(site.id(), site);
      }

      for (Tag id : root.getList("MetroPages", 11)) {
         this.pages.add(NbtUtils.loadUUID(id));
      }

      if (root.contains("MetroRecovery")) {
         CompoundTag t = root.getCompound("MetroRecovery");
         HashSet<BlockPos> footprint = new HashSet<>();

         for (long pos : t.getLongArray("Footprint")) {
            footprint.add(BlockPos.of(pos));
         }

         this.reconcile(new MetroPage(t.getUUID("Id"), MetroPlan.read(t), List.of(), footprint, List.of()), t.getBoolean("Wanted"), t.getBoolean("MetroForced"));
      }
   }

   private final class Build extends MetroJobs.Operation {
      final boolean history;
      final boolean undo;
      final long order = HistoryRetention.nextTime();
      final CompletableFuture<MetroPage.Ready> pending;
      MetroPage.Ready ready;
      Set<ChunkPos> chunks;
      int checked;
      int written;
      MetroStreet street;
      MetroSeats seats;
      long graph;
      long grounds;
      long parking;
      UUID transaction;
      CompletableFuture<Void> preflight;
      CompletableFuture<Void> mutation;
      final Map<BlockPos, TerrainEdits.State> attached = new HashMap<>();
      CompletableFuture<MetroPage.Ready> receipt;
      int completed;

      Build(ServerPlayer p, UUID id, long request, boolean history, boolean undo, CompletableFuture<MetroPage.Ready> pending) {
         super(p, id, request);
         this.history = history;
         this.undo = undo;
         this.pending = pending;
         MetroJobs.progress(p, request, "正在核对地铁工程与 MTR 路网");
      }

      private MetroSurvey.Conflict changed(BlockPos pos, TerrainEdits.State actual, TerrainEdits.State expected) {
         DefaultedRegistry<Block> registry = BuiltInRegistries.BLOCK;
         ResourceLocation from = registry.getKey(expected.block().getBlock());
         ResourceLocation to = registry.getKey(actual.block().getBlock());
         String object = from.equals(to) ? to + " 状态变化" : from + " → " + to;
         return new MetroSurvey.Conflict(pos, object + "，" + (this.history ? "现状与历史不符，保留现状" : "地铁勘测后有改动，请重新预览"));
      }

      void checkPlayerSpace(ServerLevel level) {
         // Occupied space is part of the authorized placement policy.
         // Player permissions and live before-images are still checked.
         if (this.forced) return;
         Set<BlockPos> cells = this.ready.page().footprint();

         for (ServerPlayer player : level.players()) {
            if (!player.isSpectator()) {
               AABB box = player.getBoundingBox().expandTowards(0.0, -0.1, 0.0);

               for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                  if (cells.contains(pos)) {
                     throw new MetroSurvey.Conflict(pos.immutable(), "请先离开地铁施工区域");
                  }
               }
            }
         }
      }

      boolean verify(ServerLevel world, GraphStorage store, ServerPlayer player) {
         MetroPage page = this.ready.page();
         if (this.preflight == null) {
            if (!page.plan().markers()) {
               MetroJobs.requireMtr();
            }

            MetroPlan.Request req = page.plan().request();
            if (req.mode() == MetroPlan.Mode.LINK && !MetroJobs.this.resolve(req).equals(req)) {
               throw new IllegalArgumentException("车站记录已变化，请刷新站表");
            }

            if (req.mode() == MetroPlan.Mode.EXTEND) {
               UUID root = req.sites().get(0).root();
               HashSet<MetroPlan.Site> expected = new HashSet<>(req.sites());
               HashSet<MetroPlan.Site> actual = new HashSet<>();

               for (MetroPlan.Site site : MetroJobs.this.stations.values()) {
                  if (site.root().equals(root) && !site.id().equals(this.id)) {
                     actual.add(site);
                  }
               }

               if (!actual.equals(expected)) {
                  throw new IllegalArgumentException("站台组已变化，请刷新站表");
               }
            }

            if (this.undo
               && req.mode() == MetroPlan.Mode.SINGLE
               && MetroJobs.this.stations.values().stream().anyMatch(s -> s.root().equals(this.id) && !s.id().equals(this.id))) {
               throw new IllegalArgumentException("请先撤销该站的扩建站台组");
            }

            this.bed = new MetroBed.Validation(player, store, this.id, page.beds(), page.volume(), this.undo, true);
            this.preflight = page.plan().markers()
               ? CompletableFuture.completedFuture(null)
               : MetroBridge.apply(world, this.id, page.plan(), this.undo, true, page.footprint());
            this.graph = store.graph.revision();
            this.parking = store.parking.revision;
            this.grounds = StreetDecorStore.server(world).revision();
         }

         if (this.graph == store.graph.revision() && this.parking == store.parking.revision && this.grounds == StreetDecorStore.server(world).revision()) {
            if (this.bed.advance() && this.preflight.isDone()) {
               this.preflight.join();
               if (this.street == null) {
                  this.street = new MetroStreet(this.bed.spatial());
                  this.seats = new MetroSeats(page.beds());
               }

               long deadline = System.nanoTime() + 5000000L;
               List<ParkingJobs.Site> sites = store.parking.sites();
               StreetDecorStore decor = StreetDecorStore.server(world);

               while (this.checked < page.volume().size()) {
                  TerrainEdits.Delta entry = page.volume().get(this.checked++);
                  BlockPos p = entry.pos();
                  MetroSurvey.permission(player, p);
                  TerrainEdits.State actual = TerrainEdits.State.raw(world, p);
                  if (!actual.equals(this.undo ? entry.after() : entry.before())) {
                     throw this.changed(p, actual, this.undo ? entry.after() : entry.before());
                  }

                  if (!this.undo && !entry.after().block().isAir() && !RoadCollisionBlocks.isDeck(entry.after().block())) {
                     this.street.guard(p, page.plan().request().mode() == MetroPlan.Mode.LINK);
                  }

                  MetroSurvey.clear(world, this.bed.spatial(), p, sites, decor, this.seats);
                  if ((this.checked & 0xFF) == 0 && System.nanoTime() > deadline) {
                     return false;
                  }
               }

               MetroJobs.checkSiding(world, page.plan());
               if (this.history && !store.history.pending(this.owner, this.undo).id().equals(this.id)) {
                  throw new IllegalArgumentException("撤销记录已变化，请重试");
               } else {
                  this.checkPlayerSpace(world);
                  if (TerrainJournal.advanceCheckpoint(world)) {
                     this.transaction = TerrainJournal.begin(world, this.ready.changes(), this.ready.journal());
                     TerrainJournal.zoneInstalling(world, true);
                     if (this.undo && !page.plan().markers()) {
                        this.mutation = MetroBridge.apply(world, this.id, page.plan(), true, false, page.footprint());
                     }

                     return true;
                  } else if (TerrainJournal.checkpointFailed(world)) {
                     throw new IllegalStateException("存档检查点未完成");
                  } else {
                     return false;
                  }
               }
            } else {
               return false;
            }
         } else {
            throw new IllegalArgumentException("施工区路网或设施变化，请重新核对");
         }
      }

      void tick(ServerLevel level, GraphStorage store, ServerPlayer player) {
         if (level.getGameTime() % 10L == 0L) {
            MetroJobs.progress(
               player,
               this.request,
               this.transaction == null ? "正在复核地铁占地与轨道" : (this.undo ? "正在撤销地铁 " : "正在建造地铁 ") + this.written + " / " + this.ready.changes().size()
            );
         }

         if (this.transaction == null) {
            if (player == null) {
               throw new IllegalArgumentException("地铁操作已取消");
            }

            if (!this.pending.isDone()) {
               return;
            }

            if (this.ready == null) {
               this.ready = this.pending.join();
               this.chunks = MetroJobs.chunks(this.ready.page().plan(), this.ready.page().footprint());
               if (!this.ready.page().id().equals(this.id)) {
                  throw new IllegalStateException("地铁记录标识不一致");
               }
            }

            if (!this.loaded(level, this.chunks) || !this.verify(level, store, player)) {
               return;
            }
         }

         MetroPage page = this.ready.page();
         if (this.mutation != null) {
            if (!this.mutation.isDone()) {
               return;
            }

            this.mutation.join();
         }

         if (this.receipt != null) {
            if (!this.receipt.isDone()) {
               return;
            }

            this.ready = this.receipt.join();
            page = this.ready.page();
            this.completed = 0;
            this.receipt = null;
         }

         if (this.written < this.ready.changes().size()) {
            if (player == null) {
               throw new IllegalArgumentException("玩家已离开，回退本次施工");
            }

            this.checkPlayerSpace(level);
            long deadline = System.nanoTime() + 5000000L;

            while (this.written < this.ready.changes().size()) {
               TerrainEdits.Delta d = this.ready.changes().get(this.written);
               MetroSurvey.permission(player, d.pos());
               TerrainEdits.State actual = TerrainEdits.State.raw(level, d.pos());
               if (!actual.equals(d.before())) {
                  throw this.changed(d.pos(), actual, d.before());
               }

               this.written++;
               d.after().install(level, d.pos());
               if ((this.written & 127) == 0 && System.nanoTime() >= deadline) {
                  return;
               }
            }
         }

         if (this.completed < page.volume().size()) {
            this.checkPlayerSpace(level);
            long deadline = System.nanoTime() + 5000000L;

            while (this.completed < page.volume().size()) {
               TerrainEdits.Delta dx = page.volume().get(this.completed++);
               TerrainEdits.State actualx = TerrainEdits.State.raw(level, dx.pos());
               TerrainEdits.State wanted = this.undo ? dx.before() : dx.after();
               if (!actualx.equals(wanted)) {
                  if (this.history || dx.before().equals(wanted) || !MetroBed.sameRaster(wanted, actualx)) {
                     if (!this.undo
                        && wanted.block().is((Block)RoadCollisionBlocks.SHAPED.get())
                        && actualx.block().is((Block)RoadCollisionBlocks.SHAPED.get())) {
                        throw new MetroSurvey.Conflict(dx.pos(), "splineroads:deck_shape 写入后碰撞形状或实体数据变化，已停止施工");
                     }

                     throw this.changed(dx.pos(), actualx, wanted);
                  }

                  this.attached.put(dx.pos(), actualx);
               }

               if ((this.completed & 0xFF) == 0 && System.nanoTime() >= deadline) {
                  return;
               }
            }
         }

         if (!this.attached.isEmpty()) {
            MetroPage original = page;
            Path path = MetroPage.path(level, this.id);
            Map<BlockPos, TerrainEdits.State> captured = Map.copyOf(this.attached);
            this.attached.clear();
            this.receipt = CompletableFuture.supplyAsync(() -> original.recordPlates(path, captured, this.forced), MetroJobs.WORK);
         } else if (!this.undo && this.mutation == null && !page.plan().markers()) {
            MetroJobs.checkSiding(level, page.plan());
            this.mutation = MetroBridge.apply(level, this.id, page.plan(), false, false, page.footprint());
         } else {
            if (!page.beds().isEmpty()) {
               if (player == null) {
                  throw new IllegalArgumentException("玩家已离开，回退本次施工");
               }

               EditorServer.installMetroBeds(player, store, this.graph, this.bed.change(), this.bed.geometry());
            }

            MetroJobs.this.remember(page, this.undo);
            if (this.history) {
               store.history.move(this.owner, this.id, this.undo);
            } else {
               MetroJobs.this.pages.add(this.id);
               store.history.record(this.owner, new EditHistory.Change(this.id, List.of(), List.of()), this.order);
            }

            store.lastTerrainTransaction = this.transaction;
            store.setDirty();
            TerrainJournal.zoneInstalling(level, false);
            this.transaction = null;
            MetroJobs.this.build = null;
            this.release(level);
            TerrainJournal.queueCheckpoint(level);
            if (player != null) {
               int count = page.plan().request().stops().size();
               String var10000;
               if (page.plan().markers()) {
                  var10000 = "独立车站 · 8 个原木标记";
               } else {
                  switch (page.plan().request().mode()) {
                     case LINK:
                        var10000 = "站间轨道";
                        break;
                     case EXTEND:
                        var10000 = "换乘站台组 · 原站增建 2 站台";
                        break;
                     default:
                        var10000 = "车站 · " + count + " 站 · " + count * 2 + " 站台";
                  }
               }

               String result = var10000;
               CompoundTag msg = MetroJobs.status(this.request, "已" + (this.undo ? "撤销" : (this.history ? "重做" : "建造")) + result);
               msg.putBoolean("MetroBuilt", !this.history);
               MetroPlan.Mode mode = page.plan().request().mode();
               if (mode == MetroPlan.Mode.LINK || mode == MetroPlan.Mode.EXTEND) {
                  ListTag list = new ListTag();

                  for (MetroPlan.Site site : MetroJobs.this.stations.values()) {
                     list.add(site.save());
                  }

                  msg.put("MetroSites", list);
                  msg.putBoolean("MetroRefresh", true);
               }

               EditorNetwork.tell(player, msg);
            }
         }
      }

      void abort(ServerLevel level, GraphStorage store, Throwable error) {
         if (this.transaction != null) {
            try {
               TerrainJournal.recover(level, store, this.written);
               if (this.mutation != null && this.mutation.isDone() && !this.mutation.isCompletedExceptionally()) {
                  MetroJobs.this.reconcile(this.ready.page(), this.undo, this.forced);
                  store.setDirty();
               }
            } catch (LinkageError | RuntimeException var5) {
               var5.addSuppressed(error);
               error = new IllegalStateException("地铁回退尚未完成，请保留事务文件并重新载入世界", var5);
            }
         }

         this.release(level);
         MetroJobs.this.build = null;
         if (!this.history) {
            Path path = MetroPage.path(level, this.id);
            this.pending.thenRunAsync(() -> MetroJobs.remove(path), MetroJobs.WORK);
         }

         MetroPlan trace = !this.history && this.ready != null ? this.ready.page().plan() : null;
         MetroJobs.failure(this.player(level), this.request, error, trace == null ? null : trace.request(), trace);
      }
   }

   static final class Feet {
      // Recheck individual foundations in the loaded world, including interval
      // supports where the station-building mask does not apply.
      final Set<BlockPos> reservedRoad = new HashSet<>();
      final Set<BlockPos> rejected = new HashSet<>();
      private ZoneVegetation plants;
      private List<ParkingJobs.Site> parking;
      private StreetDecorStore decor;
      int edge;
      int index;
      final List<RoadGraph.Segment> result = new ArrayList<>();
      final List<BridgePiers.Pier> keep = new ArrayList<>();

      private boolean reserved(BlockGetter level, BlockPos at) {
         BlockState state = level.getBlockState(at);
         return state.hasBlockEntity() && !(level.getBlockEntity(at) instanceof RoadCollisionBlocks.Cell);
      }

      // A pivot picked on a raised verge need not have the same elevation
      // as the roadside ground. Probe both portal legs, never the traffic
      // surface. Only a complete, level footprint can carry an extended leg.
      private double blocked(BlockPos pos, Point3 foot) {
         // Mask at the nominal base so a drop below the draft grade is also
         // visible to the geometry solver during its next search.
         this.rejected.add(pos.atY((int)Math.floor(foot.y())));
         return Double.NaN;
      }

      private double landing(ServerLevel world, MetroStreet street, BridgePiers.Pier p, Point3 foot) {
         Set<Footprint.Cell> cells = BridgeFoundations.foundationCells(foot, MetroBed.footWidth(p), p.rightX(), p.rightZ());
         for (int y = (int)Math.floor(foot.y()) - 1; y >= world.getMinBuildHeight(); y--) {
            int solid = 0;
            for (Footprint.Cell c : cells) {
               BlockPos pos = new BlockPos(c.x(), y, c.z());
               if (!world.hasChunkAt(pos) || !world.getWorldBorder().isWithinBounds(pos) || reservedRoad.contains(pos)
                     || street.intrudes(pos)) return blocked(pos, foot);
               BlockState state = world.getBlockState(pos);
               if (state.hasBlockEntity() || RoadCollisionBlocks.isDeck(state) || !state.getFluidState().isEmpty()
                     || state.getBlock() instanceof com.sora.splineroads.ParkingFloor) return blocked(pos, foot);
               if (state.isFaceSturdy(world, pos, Direction.UP)) solid++;
               else if (!state.isAir() && !this.plants.removable(pos, state)) return blocked(pos, foot);
            }
            if (solid != 0) return solid == cells.size() ? y + 1.0 : Double.NaN;
         }
         return Double.NaN;
      }

      private BridgePiers.Pier settle(ServerLevel world, MetroStreet street, BridgePiers.Pier p) {
         if (p.rightFloor() == null || p.shared() != null) return p;
         List<Point3> feet = p.foundations();
         double left = landing(world, street, p, feet.get(0));
         double right = landing(world, street, p, feet.get(1));
         if (!Double.isFinite(left) || !Double.isFinite(right)) return null;
         if (left == p.floor() && right == p.rightFloor()) return p;
         return new BridgePiers.Pier(p.station(), p.soffit(), left, p.rightX(), p.rightZ(), p.reach(), false, right);
      }

      private MetroStreet street;
      private MetroSeats seats;

      private boolean usable(ServerLevel level, GraphStorage store, BridgePiers.Pier p) {
         boolean planted = !p.single() && p.rightFloor() == null;

         for (Point3 foot : p.foundations()) {
            for (Footprint.Cell c : BridgeFoundations.foundationCells(foot, MetroBed.footWidth(p), p.rightX(), p.rightZ())) {
               BlockPos at = new BlockPos(c.x(), (int)Math.floor(foot.y()) - 1, c.z());
               if (this.reserved(level, at) || !planted && !RoadCollisionBlocks.terrain(level, at).isFaceSturdy(level, at, Direction.UP)) {
                  return false;
               }
            }
         }

         for (BlockPos at : MetroBed.shaft(p)) {
            if (!level.hasChunkAt(at) || this.reservedRoad.contains(at)) return false;
            try {
               MetroSurvey.clear(level, store.spatial, at, parking, decor, seats);
            } catch (MetroSurvey.Conflict occupied) {
               this.rejected.add(at);
               return false;
            }
            BlockState state = level.getBlockState(at);
            if (!state.isAir() && (state.hasBlockEntity() || !state.getFluidState().isEmpty() || !this.plants.removable(at, state))) {
               this.rejected.add(at);
               return false;
            }
         }

         return true;
      }

      boolean advance(ServerLevel level, GraphStorage store, List<RoadGraph.Segment> roads) {
         if (street == null) {
            street = new MetroStreet(store.spatial);
            seats = new MetroSeats(roads);
            parking = store.parking.sites();
            decor = StreetDecorStore.server(level);
            plants = new ZoneVegetation(level);
         }
         long end = System.nanoTime() + 2000000L;

         while (this.edge < roads.size()) {
            RoadGraph.Segment road = roads.get(this.edge);
            BridgePiers.Layout layout = road.edge().supports();

            while (this.index < layout.piers().size()) {
               BridgePiers.Pier p = settle(level, street, layout.piers().get(this.index++));
               if (p != null && this.usable(level, store, p)) {
                  this.keep.add(p);
               }

               if (System.nanoTime() >= end) {
                  return false;
               }
            }

            if (!this.keep.equals(layout.piers())) {
               BridgePiers.Layout kept = new BridgePiers.Layout(true, List.copyOf(this.keep), layout.spans(), layout.offset(), layout.runLength());
               road = new RoadGraph.Segment(road.start(), road.end(), road.edge().withSupports(kept));
            }

            this.result.add(road);
            this.keep.clear();
            this.index = 0;
            this.edge++;
         }

         return true;
      }
   }

   abstract static class Operation {
      final boolean forced = ForceBuild.enabled();
      final UUID owner;
      final UUID id;
      final long request;
      final Set<ChunkPos> tickets = new HashSet<>();
      MetroBed.Validation bed;
      int waits;

      Operation(ServerPlayer player, UUID id, long request) {
         this.owner = player.getUUID();
         this.id = id;
         this.request = request;
      }

      ServerPlayer player(ServerLevel world) {
         ServerPlayer p = world.getServer().getPlayerList().getPlayer(this.owner);
         return p != null && p.serverLevel() == world && p.isCreative() && p.mayBuild() ? p : null;
      }

      boolean loaded(ServerLevel world, Set<ChunkPos> chunks) {
         ServerChunkCache source = world.getChunkSource();
         int count = 0;
         if (!this.tickets.containsAll(chunks)) {
            for (ChunkPos c : chunks) {
               if (this.tickets.add(c)) {
                  source.addRegionTicket(MetroJobs.TICKET, c, 0, this.id);
                  if (++count >= 24) {
                     return false;
                  }
               }
            }
         }

         for (ChunkPos cx : this.tickets) {
            if (source.getChunkNow(cx.x, cx.z) == null) {
               if (++this.waits > 1200) {
                  throw new IllegalArgumentException("地铁施工区块尚未就绪，请重试");
               }

               return false;
            }
         }

         return true;
      }

      void release(ServerLevel world) {
         for (ChunkPos c : this.tickets) {
            world.getChunkSource().removeRegionTicket(MetroJobs.TICKET, c, 0, this.id);
         }

         this.tickets.clear();
         if (this.bed != null) {
            this.bed.close();
            this.bed = null;
         }
      }
   }

   private static final class Repair {
      final MetroPage page;
      final boolean wanted;
      final boolean forced;
      CompletableFuture<Boolean> installed;
      CompletableFuture<Void> transfer;
      long retry;

      Repair(MetroPage page, boolean wanted) {
         this(page, wanted, false);
      }

      Repair(MetroPage page, boolean wanted, boolean forced) {
         this.forced = forced;
         this.page = page;
         this.wanted = wanted;
      }
   }

   private static final class Review extends MetroJobs.Operation {
      final MetroPlan.Request physical;
      MetroPlan geometryPlan;
      CompletableFuture<MetroJobs.Shape> geometry;
      MetroSurvey survey;
      MetroPage page;
      CompletableFuture<Void> validated;
      long touched;
      boolean approved;
      boolean checkedStreet;
      MetroJobs.Feet feet = new MetroJobs.Feet();
      java.util.function.Function<Set<BlockPos>, MetroJobs.Shape> fitSupports;
      int attempts;

      void searchSupports() {
         // No world reads on the worker thread. Keep the original station and
         // road geometry so a retry cannot accumulate old pier/clearance cells.
         var solver = this.fitSupports;
         Set<BlockPos> forbidden = new HashSet<>(this.feet.reservedRoad);
         forbidden.addAll(this.feet.rejected);
         this.geometry = CompletableFuture.supplyAsync(() -> {
            try (var policy = ForceBuild.scope(this.forced)) { return solver.apply(forbidden); }
         }, MetroJobs.WORK);
      }

      boolean fitStreet(MetroJobs.Shape g, GraphStorage store) {
         SpatialRoads spatial = store.spatial;
         this.checkedStreet = true;
         if (!g.plan.markers() && !g.plan.request().stops().stream().noneMatch(s -> s.level() == MetroPlan.Level.ELEVATED)) {
            TreeSet<UUID> ids = new TreeSet<>();
            HashSet<Long> vicinity = new HashSet<>();

            for (ChunkPos chunk : g.chunks) {
               for (int dx = -2; dx <= 2; dx++) {
                  for (int dz = -2; dz <= 2; dz++) {
                     if (vicinity.add(ChunkPos.asLong(chunk.x + dx, chunk.z + dz))) {
                        ids.addAll(spatial.in(ChunkPos.asLong(chunk.x + dx, chunk.z + dz)));
                     }
                  }
               }
            }

            ArrayList<RoadEnvelope.Deck> pavement = new ArrayList<>();
            ArrayList<RoadEnvelope.Deck> fixtures = new ArrayList<>();
            HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

            for (UUID id : ids) {
               // The visible deck can be clear while a shaft intersects an air
               // cell still owned by road earthworks. Snapshot nearby ownership
               // before searching so the solver can try lateral and offset piers.
               for (TerrainEdits.Delta d : store.terrain.getOrDefault(id, List.of())) {
                  if (vicinity.contains(ChunkPos.asLong(d.pos()))) this.feet.reservedRoad.add(d.pos());
               }
               SpatialRoads.Geometry other = spatial.get(id);
               if (!other.segment().edge().rail().sources().isEmpty()) {
                  fixtures.addAll(spatial.solid(id));
                  fixtures.addAll(other.fittings());
               } else {
                  spatial.gatherHubs(other, hubs);
                  pavement.addAll(BridgeFoundations.seatingDecks(spatial.solid(id), other.segment()));
                  fixtures.addAll(other.fittings());
                  Set<RoadEnvelope.Deck> trim = MetroSeats.trim(spatial, id);

                  for (RoadEnvelope.Deck f : spatial.roadsideContacts(id)) {
                     if (!trim.contains(f)) {
                        fixtures.add(f);
                     }
                  }
               }
            }

            for (RoadJunctions.Hub hub : hubs) {
               pavement.addAll(hub.deck());

               for (RoadFixtures.Part board : hub.boards()) {
                  fixtures.addAll(board.collision());
               }
            }

            this.fitSupports = unavailable -> {
               unavailable.addAll(g.layout.blocks().keySet());
               List<RoadGraph.Segment> adjusted = MetroBed.crossing(g.plan, g.roads, pavement, fixtures, unavailable);
               if (adjusted == g.roads) {
                  return g;
               } else {
                  MetroWorks.Layout layout = MetroWorks.layout(g.plan, adjusted);
                  return new MetroJobs.Shape(g.plan, layout, MetroJobs.chunks(g.plan, layout.blocks().keySet()), adjusted);
               }
            };
            this.searchSupports();
            return true;
         } else {
            return false;
         }
      }

      Review(ServerPlayer player, long request, MetroStreet.Survey snapshot) {
         super(player, UUID.randomUUID(), request);
         this.physical = snapshot.request();
         MetroPlan.Request input = this.physical;
         ServerLevel level = player.serverLevel();
         this.touched = level.getGameTime();
         CompletableFuture<Integer> angle = input.siding() == null ? CompletableFuture.completedFuture(-1) : MetroBridge.sidingAngle(level, input.siding());
         CompletableFuture<MetroPlan.Origin> origin = input.mode() == MetroPlan.Mode.EXTEND
            ? MetroBridge.origin(level, input)
            : CompletableFuture.completedFuture(null);
         boolean markers = !MetroBridge.available();
         this.geometry = angle.thenCombineAsync(
            origin, (value, base) -> {
               try (var policy = ForceBuild.scope(this.forced)) {
                  return MetroJobs.shape(snapshot.fit(), value, this.owner, this.id, base, markers);
               }
            }, MetroJobs.WORK
         );
      }

      void advance(ServerLevel world, GraphStorage store, ServerPlayer player) {
         if (world.getGameTime() % 20L == 0L) {
            MetroJobs.progress(player, this.request, "正在核对地铁站体、开挖与接轨净空");
         }

         if (this.page == null) {
            if (!this.geometry.isDone()) {
               return;
            }

            MetroJobs.Shape g = this.geometry.join();
            this.geometryPlan = g.plan;
            if (!this.checkedStreet && this.fitStreet(g, store)) {
               return;
            }

            if (!this.loaded(world, g.chunks)) {
               return;
            }

            if (this.feet != null) {
               if (!this.feet.advance(world, store, g.roads)) {
                  return;
               }

               // Sub-block road geometry can be clear while a full foundation
               // cell still shares the sidewalk or a fixed object. Retry from
               // clean station geometry; then omit only the unresolved piers.
               if (this.fitSupports != null && this.attempts < 2 && !this.feet.rejected.isEmpty()
                     && this.feet.reservedRoad.addAll(this.feet.rejected)) {
                  this.attempts++;
                  this.feet.edge = 0;
                  this.feet.result.clear();
                  this.feet.street = null;
                  this.feet.rejected.clear();
                  this.searchSupports();
                  return;
               }
               this.fitSupports = null;
               List<RoadGraph.Segment> roads = List.copyOf(this.feet.result);
               this.feet = null;
               if (!roads.equals(g.roads)) {
                  this.geometry = CompletableFuture.supplyAsync(() -> {
                     try (var policy = ForceBuild.scope(this.forced)) {
                        MetroWorks.Layout layout = MetroWorks.layout(g.plan, roads);
                        return new MetroJobs.Shape(g.plan, layout, MetroJobs.chunks(g.plan, layout.blocks().keySet()), roads);
                     }
                  }, MetroJobs.WORK);
                  return;
               }
            }

            if (this.survey == null) {
               MetroJobs.checkSiding(world, g.plan);
               this.survey = new MetroSurvey(world, store, g.plan, g.layout);
               this.survey.seats = new MetroSeats(g.roads);
            }

            if (this.bed == null) {
               if (!this.survey.advance(player)) {
                  return;
               }

               this.bed = new MetroBed.Validation(player, store, this.id, g.roads, this.survey.finish(this.id).volume(), false, false);
            }

            if (!this.bed.advance()) {
               return;
            }

            this.survey.placed = this.survey.placed + this.bed.plates();
            this.page = MetroPage.create(this.id, g.plan, this.bed.volume(), g.roads);
            this.validated = this.page.plan().markers()
               ? CompletableFuture.completedFuture(null)
               : MetroBridge.apply(world, this.id, this.page.plan(), false, true, this.page.footprint());
            this.geometry = null;
         }

         if (this.validated.isDone()) {
            this.validated.join();
            MetroPlan plan = this.page.plan();
            String var10000;
            if (plan.markers()) {
               var10000 = "独立车站 · 原木标点";
            } else {
               switch (plan.request().mode()) {
                  case LINK:
                     var10000 = "连接已有站台";
                     break;
                  case EXTEND:
                     var10000 = "原站增建 2 站台";
                     break;
                  default:
                     var10000 = plan.request().stops().size() + " 站";
               }
            }

            String label = var10000;
            CompoundTag t = MetroJobs.status(this.request, label + " · 开挖 " + this.survey.cuts + " 格 · 铺设 " + this.survey.placed + " 格 · 确认建造");
            t.put("MetroPlan", plan.save());
            t.putUUID("MetroToken", this.id);
            t.putInt("Excavate", this.survey.cuts);
            t.putInt("Place", this.survey.placed);
            t.putLongArray("MetroEntrances", MetroWorks.entrances(plan).stream().mapToLong(BlockPos::asLong).toArray());
            EditorNetwork.tell(player, t);
            this.approved = true;
            this.touched = world.getGameTime();
            this.survey = null;
            this.release(world);
         }
      }
   }

   private record Shape(MetroPlan plan, MetroWorks.Layout layout, Set<ChunkPos> chunks, List<RoadGraph.Segment> roads) {
   }
}
