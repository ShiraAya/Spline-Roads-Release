package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.mojang.logging.LogUtils;
import com.sora.splineroads.editor.BuildWorkload.NeedsChunks;
import com.sora.splineroads.editor.EditHistory.Change;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

final class ZoneJobs {
   private static final TicketType<UUID> TICKET = TicketType.create("splineroads_zone", UUID::compareTo);
   private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
      Thread thread = new Thread(task, "SplineRoads-zone-history");
      thread.setDaemon(true);
      return thread;
   });
   private static final String DIRECTORY = "splineroads_zones";
   private final Map<UUID, ZoneJobs.Entry> entries = new LinkedHashMap<>();
   private final Map<UUID, ZoneJobs.Job> running = new LinkedHashMap<>();

   static ZoneJobs.Page prepare(Path path, StreetZone.Lot lot, List<TerrainEdits.Delta> changes) {
      return prepare(path, lot, changes, null);
   }

   static ZoneJobs.Page prepare(Path path, StreetZone.Lot lot, List<TerrainEdits.Delta> changes, Change roads) {
      return prepare(path, lot, changes, roads, false);
   }

   private static ZoneJobs.Page prepare(Path path, StreetZone.Lot lot, List<TerrainEdits.Delta> changes, Change roads, boolean forced) {
      try {
         UUID id = UUID.randomUUID();
         CompoundTag tag = new CompoundTag();
         tag.putUUID("Id", id);
         tag.put("Lot", lot.save());
         tag.put("Changes", ZoneArchive.encode(changes));
         if (roads != null) {
            tag.put("Roads", EditHistory.saveSteps(List.of(roads)));
         }

         MetroPlan rails = HubBuildings.train(lot.variant()) ? HubBuildings.rails(lot) : null;
         if (rails != null) {
            tag.put("HubPlan", rails.save());
         }

         ByteArrayOutputStream data = new ByteArrayOutputStream();
         NbtIo.writeCompressed(tag, data);
         byte[] bytes = data.toByteArray();
         Files.createDirectories(path.getParent());
         Files.write(path, bytes);

         try (FileChannel file = FileChannel.open(path, StandardOpenOption.WRITE)) {
            file.force(true);
         }

         return rails != null
            ? HubRails.journal(lot, changes, roads, id, rails, false, forced)
            : new ZoneJobs.Page(lot, changes, new TerrainJournal.Prepared(id, bytes), roads, null);
      } catch (IOException var14) {
         throw new UncheckedIOException(var14);
      }
   }

   static ZoneJobs.Page read(Path path, boolean undo) {
      return read(path, undo, false);
   }

   private static ZoneJobs.Page read(Path path, boolean undo, boolean forced) {
      try {
         CompoundTag tag = NbtIo.readCompressed(path,net.minecraft.nbt.NbtAccounter.unlimitedHeap());
         StreetZone.Lot lot = StreetZone.Lot.read(tag.getCompound("Lot"));
         List<TerrainEdits.Delta> changes = TerrainEdits.decode(tag.getList("Changes", 10));
         if (changes.isEmpty()) {
            throw new IOException("缺少地块变更记录");
         } else {
            if (undo) {
               if (ZoneFarm.isFarm(lot) || HubBuildings.isHub(lot.variant())) {
                  changes = new ArrayList<>(changes);
                  Collections.reverse(changes);
               }

               changes = changes.stream().map(TerrainEdits.Delta::reversed).toList();
            }

            ArrayList<Change> steps = new ArrayList<>();
            EditHistory.readSteps(tag.getList("Roads", 10), steps);
            Change roads = steps.isEmpty() ? null : steps.get(0);
            if (undo && roads != null) {
               roads = roads.reverse();
            }

            return tag.contains("HubPlan")
               ? HubRails.journal(lot, changes, roads, tag.getUUID("Id"), MetroPlan.read(tag.getCompound("HubPlan")), undo, forced)
               : replay(lot, changes, roads);
         }
      } catch (IOException var7) {
         throw new UncheckedIOException(var7);
      }
   }

   static ZoneJobs.Page replay(StreetZone.Lot lot, List<TerrainEdits.Delta> changes) {
      return replay(lot, changes, null);
   }

   static ZoneJobs.Page replay(StreetZone.Lot lot, List<TerrainEdits.Delta> changes, Change roads) {
      try {
         return new ZoneJobs.Page(lot, changes, ZoneArchive.prepare(changes), roads, null);
      } catch (IOException var4) {
         throw new UncheckedIOException(var4);
      }
   }

   static TerrainEdits.Delta match(TerrainEdits.Delta change, TerrainEdits.State actual, boolean undo, boolean farm) {
      return undo && farm && actual.data() == null && change.before().data() == null && ZoneFarm.grew(change.before().block(), actual.block())
         ? new TerrainEdits.Delta(change.pos(), actual, change.after())
         : match(change, actual, undo);
   }

   static TerrainEdits.Delta match(TerrainEdits.Delta change, TerrainEdits.State actual, boolean undo) {
      if (actual.equals(change.before())) {
         return change;
      } else {
         BlockState expected = change.before().block();
         if (undo
            && expected.getBlock() instanceof DoorBlock
            && expected.cycle(DoorBlock.OPEN) == actual.block()
            && actual.data() == null
            && change.before().data() == null) {
            return new TerrainEdits.Delta(change.pos(), actual, change.after());
         } else {
            throw new IllegalArgumentException("方块已变化 · " + change.pos().toShortString());
         }
      }
   }

   private static void delete(Path path) {
      try {
         Files.deleteIfExists(path);
      } catch (IOException var2) {
         LogUtils.getLogger().warn("Zone history cleanup failed", var2);
      }
   }

   void checkIdle(ServerPlayer player) {
      if (this.running.containsKey(player.getUUID())) {
         throw new IllegalArgumentException("街区任务尚未完成");
      }
   }

   void start(ServerPlayer player, GraphStorage store, long request, List<StreetZone.Lot> lots, int reserved, Set<UUID> streets) {
      start(player,store,request,lots,reserved,streets,Map.of());
   }

   void start(ServerPlayer player, GraphStorage store, long request, List<StreetZone.Lot> lots, int reserved, Set<UUID> streets, Map<StreetZone.Lot,SiteApproval> approved) {
      this.checkIdle(player);
      store.parking.checkIdle(player);
      if (lots.isEmpty()) {
         throw new IllegalArgumentException("没有可建造的地块");
      } else {
         ZoneJobs.Job job = new ZoneJobs.Job(new ZoneJobs.Entry(UUID.randomUUID()), player.getUUID(), request, List.copyOf(lots), false);
         for(var lot:lots)job.approvals.add(approved.get(lot));
         job.skipped = reserved;
         job.streets = streets;
         this.running.put(job.owner, job);
         job.tell(player, "街区建造 · 0/" + lots.size() + " 块", true, false);
      }
   }

   boolean history(ServerPlayer player, UUID id, boolean undo, long request) {
      ZoneJobs.Entry entry = this.entries.get(id);
      if (entry == null) {
         return false;
      } else {
         this.checkIdle(player);
         ZoneJobs.Job job = new ZoneJobs.Job(entry, player.getUUID(), request, null, undo);
         this.running.put(job.owner, job);
         job.tell(player, "正在" + job.action() + "街区 · " + job.total() + " 块", true, false);
         return true;
      }
   }

   void cancel(ServerPlayer player) {
      ZoneJobs.Job job = this.running.get(player.getUUID());
      if (job != null && !job.history()) {
         job.cancelled = true;
      }
   }

   boolean installing() {
      if (!this.running.isEmpty()) {
         for (ZoneJobs.Job job : this.running.values()) {
            if (job.transaction != null) {
               return true;
            }
         }
      }

      return false;
   }

   void tick(ServerLevel level, GraphStorage store) {
      if (!this.running.isEmpty()) {
         ZoneJobs.Job job = this.running.values().stream().filter(j -> j.transaction != null).findFirst().orElse(this.running.values().iterator().next());
         try (var policy = ForceBuild.scope(job.forced)) {
            if (job.transaction == null && this.running.size() > 1) {
               this.running.remove(job.owner);
               this.running.put(job.owner, job);
            }

            ServerPlayer player = level.getServer().getPlayerList().getPlayer(job.owner);
            if (player == null || player.serverLevel() != level || !player.isCreative() || !player.mayBuild()) {
               if (job.transaction != null) {
                  job.install(level, store, null);
                  if (job.transaction != null) {
                     return;
                  }
               }

               job.release(level);
               if (job.history()) {
                  return;
               }

               job.cancelled = true;
               player = null;
            }

            if (!TerrainJournal.advanceCheckpoint(level)) {
               if (TerrainJournal.checkpointFailed(level) && !job.reported) {
                  job.release(level);
                  job.tell(player, "区块存盘失败，已保留恢复日志，请检查磁盘后重进", false, true);
                  job.reported = true;
               }
            } else {
               ZoneJobs.Entry entry = job.entry;
               String failure = null;
               if (entry.size > 0 && !store.history.contains(entry.id)) {
                  failure = "撤销记录已变化，街区任务已停止";
               }

               if (job.transaction != null || failure == null && !job.cancelled && job.done() < job.total()) {
                  if (level.getGameTime() % 10L == 0L) {
                     job.tell(player, "街区" + job.action() + " · " + job.done() + "/" + job.total() + " 块", true, false);
                  }

                  try {
                     if (job.transaction != null) {
                        job.install(level, store, player);
                     } else {
                        job.step(level, store, player);
                     }

                     return;
                  } catch (ZoneJobs.RailUnavailable var8) {
                     failure = var8.getMessage();
                  } catch (RuntimeException var9) {
                     LogUtils.getLogger().error("Zone operation stopped at lot {}", job.done(), var9);
                     failure = "街区任务中止，请检查存档和历史文件";
                  }
               }

               job.discard(level);
               this.running.remove(job.owner);
               if (job.history() && failure == null) {
                  if (entry.detached.cardinality() == entry.size) {
                     store.history.forget(job.owner, entry.id);
                  } else {
                     store.history.move(job.owner, entry.id, job.undo);
                  }

                  store.setDirty();
                  level.getDataStorage().save();
               }

               String result = (failure != null ? failure + " · " : (job.cancelled ? "已停止 · " : "")) + "已" + job.action() + " " + job.changed + " 栋";
               if (job.skipped > 0) {
                  result = result + " · 保留 " + job.skipped + " 块" + (job.reason.isEmpty() ? "" : " · " + job.reason);
               }

               job.tell(player, result, false, failure != null || !job.history() && job.changed == 0);
            }
         }
      }
   }

   void save(CompoundTag data) {
      if (!this.entries.isEmpty()) {
         ListTag records = new ListTag();

         for (ZoneJobs.Entry entry : this.entries.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", entry.id);
            tag.putInt("Size", entry.size);
            tag.putInt("Applied", entry.applied);
            tag.putLongArray("Detached", entry.detached.toLongArray());

            for (ZoneJobs.Job job : this.running.values()) {
               if (job.history() && job.entry == entry) {
                  if (job.forced) tag.putBoolean("Forced",true);
                  tag.putUUID("Replay", job.owner);
                  tag.putBoolean("Undo", job.undo);
               }
            }

            records.add(tag);
         }

         data.put("Zones", records);
      }
   }

   void read(ListTag records) {
      for (Tag value : records) {
         CompoundTag tag = (CompoundTag)value;
         ZoneJobs.Entry entry = new ZoneJobs.Entry(tag.getUUID("Id"));
         entry.size = tag.getInt("Size");
         entry.applied = tag.getInt("Applied");
         entry.detached = BitSet.valueOf(tag.getLongArray("Detached"));
         this.entries.put(entry.id, entry);
         if (tag.hasUUID("Replay")) {
            ZoneJobs.Job job = new ZoneJobs.Job(entry, tag.getUUID("Replay"), -1L, null, tag.getBoolean("Undo"));
            job.forced = tag.getBoolean("Forced");
            this.running.put(job.owner, job);
         }
      }
   }

   void afterSave(EditHistory history, Path data) {
      this.entries.values().removeIf(entry -> {
         if (!history.contains(entry.id) && !this.running.values().stream().anyMatch(j -> j.entry == entry)) {
            Path dir = data.resolve("splineroads_zones").resolve(entry.id.toString());
            int count = entry.size;
            IO.execute(() -> {
               for (int i = 0; i < count; i++) {
                  delete(dir.resolve(i + ".nbt"));
               }

               delete(dir);
            });
            return true;
         } else {
            return false;
         }
      });
   }

   private static final class Entry {
      final UUID id;
      int size;
      int applied;
      BitSet detached = new BitSet();

      Entry(UUID id) {
         this.id = id;
      }
   }

   private static final class Job {
      boolean forced = ForceBuild.enabled();
      final ZoneJobs.Entry entry;
      final UUID owner;
      final long request;
      final long order;
      final List<StreetZone.Lot> lots;
      final boolean undo;
      final Set<ChunkPos> tickets = new HashSet<>();
      CompletableFuture<ZoneJobs.Page> pending;
      CompletableFuture<Map<BlockPos, BlockState>> shell;
      UUID transaction;
      CompletableFuture<Void> railCheck;
      CompletableFuture<Void> railMutation;
      ZoneRoadwork roads;
      Set<UUID> streets = Set.of();
      int written;
      int cursor;
      int changed;
      int skipped;
      int waiting;
      String reason = "";
      boolean cancelled;
      boolean reported;

      Job(ZoneJobs.Entry entry, UUID owner, long request, List<StreetZone.Lot> lots, boolean undo) {
         this.entry = entry;
         this.owner = owner;
         this.request = request;
         this.lots = lots;
         this.undo = undo;
         this.order = HistoryRetention.nextTime();
      }

      boolean history() {
         return this.lots == null;
      }

      int total() {
         return this.history() ? this.entry.size : this.lots.size();
      }

      int index() {
         return this.undo ? this.entry.applied - 1 : this.entry.applied;
      }

      int done() {
         return this.history() ? (this.undo ? this.entry.size - this.entry.applied : this.entry.applied) : this.cursor;
      }

      String action() {
         return this.undo ? "撤销" : (this.history() ? "重做" : "建造");
      }

      Path path(ServerLevel level) {
         return TerrainJournal.file(level).resolveSibling("splineroads_zones").resolve(this.entry.id.toString()).resolve(this.index() + ".nbt");
      }

      void tell(ServerPlayer p, String text, boolean progress, boolean error) {
         if (p != null && this.request >= 0L) {
            CompoundTag msg = EditorNetwork.message("status");
            msg.putLong("Request", this.request);
            msg.putString("Text", text);
            msg.putBoolean("ZoneProgress", progress);
            msg.putBoolean("ZoneBuilt", !this.history() && !progress && this.changed > 0);
            msg.putBoolean("Error", error);
            EditorNetwork.tell(p, msg);
         }
      }

      private final ZoneSurface.Progress topo = new ZoneSurface.Progress();
      private final List<SiteApproval> approvals = new ArrayList<>();
      private int retries;
      private SiteApproval approval(){return history()?null:approvals.get(cursor);}
      private int checked;
      private List<TerrainEdits.Delta> adjusted;
      private long checkedRevision;

      boolean ready(ServerLevel level, StreetZone.Lot lot) {
         ServerChunkCache chunks = level.getChunkSource();
         if (this.tickets.isEmpty()) {
            for (BlockPos p : lot.coverage()) {
               if (!level.getWorldBorder().isWithinBounds(p)) {
                  throw new IllegalArgumentException("地块超出世界边界");
               }

               ChunkPos c = new ChunkPos(p);
               if (this.tickets.add(c)) {
                  chunks.addRegionTicket(ZoneJobs.TICKET, c, 0, this.entry.id);
               }
            }
         }

         for (ChunkPos c : this.tickets) {
            if (chunks.getChunkNow(c.x, c.z) == null) {
               if (++this.waiting <= 2400) {
                  return false;
               }

               if (this.history()) {
                  throw new IllegalStateException("区块未就绪，请稍后重试");
               }

               throw new IllegalArgumentException("区块未就绪");
            }
         }

         this.waiting = 0;
         return true;
      }

      void release(ServerLevel level) {
         this.topo.reset();
         this.checked=0;
         this.adjusted=null;
         if (this.roads != null) {
            this.roads.close();
            this.roads = null;
         }

         this.railCheck = null;
         this.railMutation = null;

         for (ChunkPos c : this.tickets) {
            level.getChunkSource().removeRegionTicket(ZoneJobs.TICKET, c, 0, this.entry.id);
         }

         this.tickets.clear();
         this.waiting = 0;
      }

      void discard(ServerLevel level) {
         this.release(level);
         if (!this.history() && this.pending != null) {
            Path file = this.path(level);
            boolean empty = this.entry.size == 0;
            ZoneJobs.IO.execute(() -> {
               ZoneJobs.delete(file);
               if (empty) {
                  ZoneJobs.delete(file.getParent());
               }
            });
         }

         this.shell = null;
         this.pending = null;
      }

      void next() {
         if (this.history()) {
            this.entry.applied = this.entry.applied + (this.undo ? -1 : 1);
         } else {
            approvals.set(cursor,null);
            retries=0;
            this.cursor++;
         }
      }

      boolean verify(ServerPlayer p, ServerLevel level, ZoneJobs.Page page) {
         if (!this.undo && this.history() && page.lot.variant() < -1) {
            CustomBuildings.ensureLoaded(p, page.lot.variant());
         }

         if (!this.undo) {
            if (!this.topo.advance(level, page.lot, approval())) return false;
            if (this.checked==0) StreetZone.check(level, page.lot);
         }
         long until=System.nanoTime()+4_000_000;
         if(this.checked==0)this.checkedRevision=GraphStorage.stored(level).graph.revision();
         if(this.checkedRevision!=GraphStorage.stored(level).graph.revision())
            throw new IllegalArgumentException("地块复核期间路网已变化，请重新预览");
         for (int i = this.checked; i < page.changes.size(); i++) {
            TerrainEdits.Delta change = page.changes.get(i);
            BlockPos at = change.pos();
            if(!level.hasChunkAt(at))throw new NeedsChunks(at);
            if (level.isOutsideBuildHeight(at) || !level.getWorldBorder().isWithinBounds(at) || !level.mayInteract(p, at)) {
               throw new IllegalArgumentException("地块越界或缺少建造权限");
            }

            var live=TerrainEdits.State.raw(level,at);
            if(!history() && !change.before().equals(live) && SiteApproval.natural(change.before(),live) && retries++<3) {
               // The bytes queued for recovery must describe the new before-state.
               discard(level);
               return false;
            }
            TerrainEdits.Delta current = ZoneJobs.match(change, live, this.undo, ZoneFarm.isFarm(page.lot));
            if (current != change) {
               if (adjusted == null) {
                  adjusted = new ArrayList<>(page.changes);
               }

               adjusted.set(i, current);
            }
            this.checked=i+1;
            if((this.checked&255)==0&&this.checked<page.changes.size()&&System.nanoTime()>=until)return false;
         }
         this.checked=0;
         this.topo.reset();

         if (adjusted == null) {
            return true;
         } else {
            List<TerrainEdits.Delta> updated = List.copyOf(adjusted);
            this.adjusted=null;
            this.pending = CompletableFuture.supplyAsync(
               () -> page.rails == null
                  ? ZoneJobs.replay(page.lot, updated, page.roads)
                  : HubRails.journal(page.lot, updated, page.roads, page.rails.id(), page.rails.plan(), this.undo, this.forced),
               ZoneJobs.IO
            );
            return false;
         }
      }

      void step(ServerLevel level, GraphStorage store, ServerPlayer p) {
         ZoneJobs.Page page;
         try {
            if (this.pending == null) {
               Path path = this.path(level);
               if (this.history()) {
                  if (this.entry.detached.get(this.index())) {
                     this.next();
                     return;
                  }

                  boolean reverse = this.undo;
                  this.pending = CompletableFuture.supplyAsync(() -> ZoneJobs.read(path, reverse, this.forced), ZoneJobs.IO);
               } else {
                  StreetZone.Lot lot = this.lots.get(this.cursor);
                  if (this.shell == null) {
                     this.shell = CompletableFuture.supplyAsync(() -> {
                        try (var policy = ForceBuild.scope(this.forced)) {
                           return ZoneBuildings.blocks(lot);
                        }
                     });
                  }

                  if (!this.ready(level, lot) || !this.shell.isDone()) {
                     return;
                  }

                  if (lot.estate() != null || lot.link() != null) {
                     if (this.roads == null) {
                        this.roads = new ZoneRoadwork(store, this.owner, lot, null, false, this.streets);
                     }

                     if (!this.roads.advance(p, store, null)) {
                        return;
                     }
                  }

                  StreetZone.Lot fitted = this.roads == null ? lot : this.roads.fitted(level);
                  if (this.roads!=null && approval()!=null) this.roads.check(approval());
                  if (!this.topo.advance(level, fitted, fitted==lot?approval():null)) return;
                  fitted=ZoneSurface.inspect(level,fitted,null,null);
                  List<TerrainEdits.Delta> plot = StreetZone.edits(level, fitted, this.shell.join());
                  this.topo.reset();
                  List<TerrainEdits.Delta> changes = List.copyOf(this.roads == null ? plot : this.roads.combine(plot));
                  Change infrastructure = this.roads == null ? null : this.roads.change();
                  this.shell = null;
                  if (changes.isEmpty()) {
                     throw new IllegalArgumentException("地块无有效变更");
                  }

                  StreetZone.Lot actual=fitted;
                  this.pending = CompletableFuture.supplyAsync(() -> ZoneJobs.prepare(path, actual, changes, infrastructure, this.forced), ZoneJobs.IO);
               }

               return;
            }

            if (!this.pending.isDone()) {
               return;
            }

            page = this.pending.join();
            if (!this.ready(level, page.lot)) {
               return;
            }

            if (page.roads != null) {
               if (this.history()) {
                  if (this.roads == null) {
                     this.roads = new ZoneRoadwork(store, this.owner, page.lot, page.roads, this.undo, Set.of());
                  }

                  if (!this.roads.advance(p, store, null)) {
                     return;
                  }

                  // Check chunk readiness directly at the resume cursor in verify().
                  // A 100k-cell airport must not rescan the whole page every tick.
               }
            }

            if (page.rails != null) {
               if (this.railCheck == null) {
                  if (page.rails.plan().markers() != HubBuildings.markers()) {
                     throw new ZoneJobs.RailUnavailable("MTR 安装状态与建站时不一致，请恢复后重试");
                  }

                  this.railCheck = HubRails.apply(level, page, this.undo, true);
               }

               try {
                  if (!HubRails.ready(this.railCheck)) {
                     return;
                  }
               } catch (IllegalArgumentException var11) {
                  if (this.history()) {
                     throw new ZoneJobs.RailUnavailable(var11.getMessage());
                  }

                  throw var11;
               }
            }

            if (!this.verify(p, level, page)) {
               return;
            }
            // Final live-road validation remains immediately before the journal.
            if(page.roads!=null)this.roads.verify(p,store);
         } catch (NeedsChunks var12) {
            ChunkPos c = new ChunkPos(var12.chunk);
            if (this.tickets.add(c)) {
               level.getChunkSource().addRegionTicket(ZoneJobs.TICKET, c, 0, this.entry.id);
            }

            return;
         } catch (IllegalArgumentException var13) {
            if(!history() && var13 instanceof SiteApproval.Refresh && retries++<3){
               discard(level);
               return;
            }
            if (this.history() && this.roads != null && this.roads.revision != store.graph.revision()) {
               this.discard(level);
               return;
            }

            this.discard(level);
            this.skipped++;
            if (this.reason.isEmpty()) {
               this.reason = Objects.toString(var13.getMessage(), "地块冲突");
            }

            if (this.history() && "路段已被修改".equals(var13.getMessage())) {
               this.reason = "共用接点仍在使用或道路已修改，保留关联园区";
            }

            if (this.history()) {
               this.entry.detached.set(this.index());
            }

            this.next();
            store.setDirty();
            return;
         }

         this.transaction = TerrainJournal.begin(level, page.changes, page.journal);
         TerrainJournal.zoneInstalling(level, true);
         this.written = 0;
         if (this.undo && page.rails != null) {
            this.railMutation = HubRails.apply(level, page, true, false);
         }

         this.install(level, store, p);
      }

      void install(ServerLevel level, GraphStorage store, ServerPlayer player) {
         ZoneJobs.Page page = this.pending.join();
         long until = System.nanoTime() + 5000000L;

         try {
            if (this.railMutation != null && !HubRails.ready(this.railMutation)) {
               return;
            }

            if (player == null) {
               throw new IllegalArgumentException("玩家已离开，回退本次施工");
            }

            while (true) {
               if (this.written >= page.changes.size()) {
                  if (!this.undo && page.rails != null && this.railMutation == null) {
                     this.railMutation = HubRails.apply(level, page, false, false);
                     if (!HubRails.ready(this.railMutation)) {
                        return;
                     }
                  }
                  break;
               }

               TerrainEdits.Delta delta = page.changes.get(this.written);
               BlockPos pos = delta.pos();
               if (!level.mayInteract(player,pos) || !level.getWorldBorder().isWithinBounds(pos))
                  throw new IllegalArgumentException("施工中边界或权限改变 · "+pos.toShortString());
               var live=TerrainEdits.State.raw(level,pos);
               if(!live.equals(delta.before())){
                  if(!history() && SiteApproval.natural(delta.before(),live))
                     throw new SiteApproval.Refresh("施工中植被或地表持续变化 · "+pos.toShortString());
                  throw new IllegalArgumentException("施工中方块改变 · "+pos.toShortString());
               }

               this.written++;
               delta.after().install(level, pos);
               if ((this.written & 127) == 0 && this.written < page.changes.size() && System.nanoTime() >= until) {
                  return;
               }
            }

            if (this.roads != null) {
               this.roads.finish(player, store);
            }
         } catch (RuntimeException var9) {
            TerrainJournal.recover(level, store, this.written);
            if (this.railMutation != null && this.railMutation.isDone() && !this.railMutation.isCompletedExceptionally()) {
               store.metro.reconcile(page.rails, this.undo, this.forced);
               store.setDirty();
            }

            this.transaction = null;
            if (!(var9 instanceof IllegalArgumentException)) {
               throw var9;
            }

            this.discard(level);
            if (!history() && var9 instanceof SiteApproval.Refresh && retries++<3)return;
            if (player == null) {
               return;
            }

            this.skipped++;
            this.reason = var9.getMessage();
            if (this.history()) {
               this.entry.detached.set(this.index());
            }

            this.next();
            store.setDirty();
            return;
         }

         TerrainJournal.zoneInstalling(level, false);
         this.pending = null;
         if (!this.history()) {
            if (this.entry.size == 0) {
               store.history.record(this.owner, new Change(this.entry.id, List.of(), List.of()), this.order);
               store.zones.entries.put(this.entry.id, this.entry);
            }

            this.entry.size++;
            this.entry.applied++;
         }

         this.next();
         this.changed = this.changed + 1 + page.lot.wings().size();
         store.lastTerrainTransaction = this.transaction;
         this.transaction = null;
         store.setDirty();
         TerrainJournal.queueCheckpoint(level);
         this.release(level);
      }
   }

   record Page(StreetZone.Lot lot, List<TerrainEdits.Delta> changes, TerrainJournal.Prepared journal, Change roads, MetroPage rails) {
   }

   private static final class RailUnavailable extends RuntimeException {
      RailUnavailable(String message) {
         super(message);
      }
   }
}
