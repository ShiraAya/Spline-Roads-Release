package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import java.awt.Rectangle;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Explicit species-filtered felling. World access stays on the level thread.
 * Scanning, canopy ownership, checking and writing all resume at tick boundaries.
 * Only the immutable journal is compressed off-thread. */
final class VegetationRemoval {
   private static final Map<ServerLevel, VegetationRemoval> active = new IdentityHashMap<>();
   private static final TicketType<UUID> TICKET = TicketType.create("splineroads_vegetation", UUID::compareTo);
   private final Set<ChunkPos> tickets = new HashSet<>();
   private static final Direction[] DIRECTIONS = Direction.values();

   private final ServerLevel level;
   private final UUID owner;
   private final long request;
   private final List<TerrainEdits.Delta> changes = new ArrayList<>();
   private final Boolean undo;
   private Survey survey;
   private EditHistory.Change change;
   private CompletableFuture<TerrainJournal.Prepared> prepared;
   private UUID transaction;
   private int checked, written;

   private VegetationRemoval(ServerPlayer p, long request, Boolean undo) {
      level = p.serverLevel();
      owner = p.getUUID();
      this.request = request;
      this.undo = undo;
   }

   private void enqueue() {
      if (active.putIfAbsent(level, this) != null)
         throw new IllegalArgumentException("当前维度正在处理植被，请稍候");
   }

   static void start(ServerPlayer p, GraphStorage store, CompoundTag input) {
      store.zones.checkIdle(p);
      store.parking.checkIdle(p);
      var vertices = input.getList("Vertices", 10);
      if (vertices.size() > AreaPlanting.MAX_VERTICES) throw new IllegalArgumentException("区域顶点过多");
      Path2D path = AreaPlanting.boundary(vertices.stream().map(t -> GraphStorage.point((CompoundTag)t)).toList());
      AreaPlanting.Species kind;
      try {
         kind = AreaPlanting.Species.valueOf(input.getString("Species"));
      } catch (IllegalArgumentException ex) {
         throw new IllegalArgumentException("请选择树种");
      }
      VegetationRemoval job = new VegetationRemoval(p, input.getLong("Request"), null);
      job.survey = new Survey(job.level, path, switch(kind) {
         case OAK -> Blocks.OAK_LOG;
         case ACACIA -> Blocks.ACACIA_LOG;
         case SPRUCE -> Blocks.SPRUCE_LOG;
         case BIRCH -> Blocks.BIRCH_LOG;
         case JUNGLE -> Blocks.JUNGLE_LOG;
         case CHERRY -> Blocks.CHERRY_LOG;
      });
      job.enqueue();
   }

   // A clearing always starts with a natural log and contains only log/leaf -> air.
   // Plantings and parking edits keep their original code paths and on-disk format.
   static boolean replay(ServerPlayer p, EditHistory.Change change, boolean undo, long request) {
      var edits = (undo ? change.previous() : change.next()).entries().get(change.id());
      if (edits == null || edits.isEmpty() || !ZoneVegetation.log(edits.get(0).before().block())
            || edits.stream().anyMatch(d -> !d.after().equals(TerrainEdits.AIR) ||
               !(ZoneVegetation.log(d.before().block()) || ZoneVegetation.leaf(d.before().block())))) return false;
      VegetationRemoval job = new VegetationRemoval(p, request, undo);
      job.change = change;
      if (undo) {
         for (TerrainEdits.Delta d : edits) job.changes.add(d.reversed());
      } else job.changes.addAll(edits);
      job.enqueue();
      return true;
   }

   static boolean installing(ServerLevel level) {
      VegetationRemoval job = active.get(level);
      return job != null && job.transaction != null;
   }

   static void forget(ServerLevel level) {
      active.remove(level); // interruptions during installation recover via TerrainJournal
   }

   private void release() {
      for (ChunkPos pos : tickets) level.getChunkSource().removeRegionTicket(TICKET, pos, 0, owner);
      tickets.clear();
   }

   private void progress(ServerPlayer player) {
      CompoundTag reply = EditorNetwork.message("status");
      reply.putLong("Request", request);
      reply.putBoolean("VegetationProgress", true);
      String mode = Boolean.TRUE.equals(undo) ? "恢复植被" : "清除植被";
      String text = survey != null ? "正在辨认树干及树冠"
         : transaction == null ? "正在校验植被 · " + checked + "/" + changes.size()
         : mode + " · " + written + "/" + changes.size();
      reply.putString("Text", text);
      EditorNetwork.tell(player, reply);
   }

   private void tell(ServerPlayer player, String message, boolean error) {
      if (player == null || player.serverLevel() != level) return;
      CompoundTag reply = EditorNetwork.message("status");
      reply.putLong("Request", request);
      reply.putString("Text", message);
      reply.putBoolean("Error", error);
      // Do not clear the polygon. Players may clear another species or replant.
      EditorNetwork.tell(player, reply);
   }

   static void tick(ServerLevel level, GraphStorage store) {
      VegetationRemoval job = active.get(level);
      if (job == null) return;
      ServerPlayer player = level.getServer().getPlayerList().getPlayer(job.owner);
      String result;
      try {
         if (player == null || player.serverLevel() != level || !player.isCreative() || !player.mayBuild())
            throw new IllegalArgumentException("玩家离开或建造权限已变化");
         result = job.advance(player, store);
         if (result == null) {
            if (level.getGameTime() % 10 == 0) job.progress(player);
            return;
         }
      } catch (RuntimeException ex) {
         active.remove(level);
         try {
            if (job.transaction != null) TerrainJournal.recover(level, store, job.written);
         } finally {
            job.release();
         }
         if (!(ex instanceof IllegalArgumentException))
            LogUtils.getLogger().error("Vegetation operation failed", ex);
         job.tell(player, ex instanceof IllegalArgumentException || ex instanceof IllegalStateException
            ? ex.getMessage() : "清除植被未完成，请检查服务器日志", true);
         return;
      }
      active.remove(level);
      job.release();
      job.tell(player, result, false);
   }

   private void verify(ServerPlayer p, TerrainEdits.Delta d) {
      BlockPos pos = d.pos();
      if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(p, pos))
         throw new IllegalArgumentException("树木超出已加载或允许建造的范围 · " + pos.toShortString());
      if (!TerrainEdits.State.raw(level, pos).equals(d.before()))
         throw new IllegalArgumentException("树木或原位置的方块已变化 · " + pos.toShortString());
   }

   private String advance(ServerPlayer p, GraphStorage store) {
      long until = System.nanoTime() + 3500000L;
      if (survey != null) {
         if (!survey.advance(changes, until)) return null;
         if (changes.isEmpty()) return "选区内没有可清除的该树种";
         UUID id = UUID.randomUUID();
         change = new EditHistory.Change(id, List.of(), List.of(), TerrainEdits.Ownership.EMPTY,
            new TerrainEdits.Ownership(Map.of(id, List.copyOf(changes))), TerrainEdits.Ownership.EMPTY);
         survey = null;
      }
      if (undo != null && !store.history.pending(owner, undo).id().equals(change.id()))
         throw new IllegalArgumentException("撤销记录已变化，请重试");
      while (checked < changes.size()) {
         TerrainEdits.Delta d = changes.get(checked++);
         verify(p, d);
         ChunkPos chunk = new ChunkPos(d.pos());
         if (tickets.add(chunk)) level.getChunkSource().addRegionTicket(TICKET, chunk, 0, owner);
         if ((checked & 127) == 0 && System.nanoTime() >= until) return null;
      }
      if (prepared == null) {
         prepared = CompletableFuture.supplyAsync(() -> {
            try { return ZoneArchive.prepare(changes); }
            catch (IOException ex) { throw new UncheckedIOException(ex); }
         });
         return null;
      }
      if (transaction == null) {
         if (!prepared.isDone()) return null;
         if (!TerrainJournal.advanceCheckpoint(level)) {
            if (TerrainJournal.checkpointFailed(level)) throw new IllegalStateException("上一事务尚未存盘");
            return null;
         }
         transaction = TerrainJournal.begin(level, changes, prepared.join());
         TerrainJournal.zoneInstalling(level, true);
      }
      int batch = 0;
      while (written < changes.size()) {
         TerrainEdits.Delta d = changes.get(written);
         verify(p, d);
         written++;
         d.after().install(level, d.pos());
         if (++batch >= 512 || (batch & 31) == 0 && System.nanoTime() >= until) return null;
      }
      if (undo == null) store.history.record(owner, change);
      else store.history.applied(owner, undo);
      store.lastTerrainTransaction = transaction;
      transaction = null;
      store.setDirty();
      TerrainJournal.zoneInstalling(level, false);
      TerrainJournal.queueCheckpoint(level);
      return undo == null ? "已清除所选树种共 " + written + " 个方块，可整批撤销"
            : (undo ? "已撤销" : "已重做") + "清除植被";
   }

   private static final class Survey {
      private final ServerLevel level;
      private final Path2D path;
      private final Rectangle box;
      private final Block wood;
      private final ZoneVegetation vegetation;
      private final Set<BlockPos> examined = new HashSet<>();
      private final Set<BlockPos> roots = new LinkedHashSet<>();
      private final Set<BlockPos> stems = new LinkedHashSet<>();
      private final Map<BlockPos,Integer> nearest = new LinkedHashMap<>(), other = new HashMap<>();
      private final Queue<BlockPos> frontier = new ArrayDeque<>(), rivals = new ArrayDeque<>();
      private int cx, cz, section;
      private Iterator<BlockPos> positions;
      private int phase;

      Survey(ServerLevel level, Path2D path, Block wood) {
         this.level = level;
         this.path = path;
         box = path.getBounds();
         this.wood = wood;
         // Explicit removal includes previously planted SR trees. Auto-grading
         // retains its existing planted-stem protection.
         vegetation = new ZoneVegetation(this::read);
         cx = box.x >> 4;
         cz = box.y >> 4;
      }

      private BlockState read(BlockPos pos) {
         if (level.isOutsideBuildHeight(pos)) return Blocks.AIR.defaultBlockState();
         if (!level.hasChunkAt(pos))
            throw new IllegalArgumentException("请先加载完整树冠所在区块 · " + pos.toShortString());
         return level.getBlockState(pos);
      }

      // Scan section palettes before visiting cells. Do not rely on heightmaps:
      // the top of a tree can be displaced far from the base (acacia, cherry).
      private void scanSection() {
         int x0 = cx << 4, z0 = cz << 4;
         if (!path.intersects(x0, z0, 16, 16)) { nextChunk(); return; }
         LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
         if (chunk == null)
            throw new IllegalArgumentException("选区有未加载区块 · " + cx + ", " + cz);
         var part = chunk.getSection(section);
         if (!part.hasOnlyAir() && part.maybeHas(s -> s.is(wood))) {
            int y0 = level.getSectionYFromSectionIndex(section) << 4;
            for (int i=0; i<4096; i++) {
               int x = i & 15, z = i >> 4 & 15, y = i >> 8;
               BlockState state = part.getBlockState(x,y,z);
               if (!state.is(wood) || state.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y
                     || !path.contains(x0+x+0.5, z0+z+0.5)) continue;
               BlockPos root = new BlockPos(x0+x,y0+y,z0+z);
               BlockState soil = read(root.below());
               if (soil.is(BlockTags.DIRT) || soil.is(Blocks.MOSS_BLOCK) || soil.is(Blocks.FARMLAND))
                  roots.add(root);
            }
         }
         if (++section == level.getSectionsCount()) nextChunk();
      }

      private void nextChunk() {
         section = 0;
         if (++cx > ((box.x + box.width - 1) >> 4)) {
            cx = box.x >> 4;
            if (++cz > ((box.y + box.height - 1) >> 4)) { phase++; positions = roots.iterator(); }
         }
      }

      // Competing crowns are assigned by supporting-log distance through leaves.
      // Search twice the vanilla support radius to find rivals on the outer edge;
      // ties belong to unselected trees, including those outside the polygon.
      private void expand(BlockPos p) {
         int distance = nearest.getOrDefault(p, 0);
         var from = read(p);
         for (Direction dir : DIRECTIONS) {
            BlockPos next = p.relative(dir);
            if (stems.contains(next) || nearest.containsKey(next)) continue;
            BlockState s = read(next);
            if (distance > 0 && ZoneVegetation.log(s) && ZoneVegetation.sameCanopy(s, from)) {
               if (other.putIfAbsent(p, 1) == null) rivals.add(p);
            } else if (distance < 12 && ZoneVegetation.leaf(s) && ZoneVegetation.sameCanopy(from, s)) {
               nearest.put(next, distance + 1);
               frontier.add(next);
            }
         }
      }

      private void preserve(BlockPos p) {
         int distance = other.get(p);
         if (distance >= 6) return;
         for (Direction dir : DIRECTIONS) {
            BlockPos next = p.relative(dir);
            if (nearest.containsKey(next) && other.putIfAbsent(next, distance + 1) == null) rivals.add(next);
         }
      }

      private void append(List<TerrainEdits.Delta> edits, BlockPos pos, boolean trunk) {
         BlockState s = read(pos);
         if (trunk ? !s.is(wood) : !ZoneVegetation.leaf(s) || !ZoneVegetation.sameCanopy(wood.defaultBlockState(),s))
            throw new IllegalArgumentException("树木已变化 · " + pos.toShortString());
         edits.add(new TerrainEdits.Delta(pos, new TerrainEdits.State(s,null), TerrainEdits.AIR));
      }

      boolean advance(List<TerrainEdits.Delta> edits, long until) {
         do {
            switch (phase) {
               case 0 -> scanSection();
               case 1 -> {
                  if (positions.hasNext()) vegetation.selectStems(positions.next(), roots, examined, stems);
                  else { phase++; positions = stems.iterator(); }
               }
               case 2 -> {
                  if (positions.hasNext()) {
                     BlockPos pos = positions.next();
                     frontier.add(pos);
                     append(edits, pos, true);
                  } else phase++;
               }
               case 3 -> {
                  if (!frontier.isEmpty()) expand(frontier.remove());
                  else phase++;
               }
               case 4 -> {
                  if (!rivals.isEmpty()) preserve(rivals.remove());
                  else { phase++; positions = nearest.keySet().iterator(); }
               }
               case 5 -> {
                  if (!positions.hasNext()) return true;
                  BlockPos leaf = positions.next();
                  int d = nearest.get(leaf);
                  if (d <= 6 && d < other.getOrDefault(leaf,7)) append(edits, leaf, false);
               }
            }
         } while (System.nanoTime() < until);
         return false;
      }
   }
}
