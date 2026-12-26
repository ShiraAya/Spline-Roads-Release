package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.editor.BuildWorkload.NeedsChunks;
import com.sora.splineroads.editor.SpatialRoads.Geometry;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadGraph.Structure;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public final class StreetZone {
   private static final TicketType<UUID> REVIEW = TicketType.create("splineroads_survey", UUID::compareTo);
   private final Map<UUID, StreetZone.Survey> surveys = new LinkedHashMap<>();

   static void preview(ServerPlayer player, GraphStorage store, CompoundTag t) {
      StreetZone.Request input = StreetZone.Request.read(t);
      input.presets().authorize(player, input);
      ServerLevel level = player.serverLevel();
      UUID key = player.getUUID();
      Map<UUID, StreetZone.Survey> active = store.surveys.surveys;
      StreetZone.Survey priorReview = active.get(key);
      if (priorReview != null && priorReview.policy != BuildPolicy.revision()) {
         priorReview.release(level);
         active.remove(key);
      }
      StreetZone.Survey old = active.get(key);
      if (old != null && !old.future.isDone()) {
         throw new IllegalArgumentException("正在切分地块，请稍候");
      } else if (t.contains("HubDoor") || t.contains("HubFacing")) {
         Direction face = Direction.byName(t.getString("HubFacing"));
         if (input.civic >= 6 && !t.contains("ZoneMove") && t.contains("HubDoor", 4) && face != null && face.getAxis().isHorizontal()) {
            BlockPos door = BlockPos.of(t.getLong("HubDoor"));
            EditorServer.checkPoint(player, new Point3(door.getX() + 0.5, door.getY(), door.getZ() + 0.5));
            if (old != null) {
               old.release(level);
            }

            int radius = 464;
            List<Geometry> local = store.spatial.query(door.getX() - radius, door.getZ() - radius, door.getX() + radius, door.getZ() + radius);
            active.put(key, new StreetZone.Survey(t.getLong("Request"), store.graph.revision(), input, null, null, CompletableFuture.supplyAsync(() -> {
               HubPlacement.Placement site = HubPlacement.positioned(input, door, face, local.stream().<Segment>map(Geometry::segment).toList());
               HubPlacement.checkGroundRoads(site.lot(), local);
               ArrayList<ZoneLayout.Group> groups = new ArrayList<>();
               groups.add(new ZoneLayout.Group(site.lot(), List.of()));
               return new StreetZone.Plan(groups, site.streets());
            })));
         } else {
            throw new IllegalArgumentException("站场位置或朝向无效");
         }
      } else if (input.road == null) {
         throw new IllegalArgumentException("请重新选择道路");
      } else {
         Geometry geometry = store.spatial.get(input.road);
         if (geometry == null) {
            throw new IllegalArgumentException("道路已改变，请重新选择");
         } else {
            Edge edge = geometry.segment().edge();
            if (edge.rail().sources().isEmpty() && !edge.structure().tunnel() && edge.structure() != Structure.ELEVATED) {
               List<Segment> snapshot = store.graph.edges().stream().map(e -> store.graph.segment(e.id())).toList();
               UUID first = t.hasUUID("First") ? t.getUUID("First") : input.road;
               UUID last = t.hasUUID("Last") ? t.getUUID("Last") : input.road;
               if (t.contains("ZoneMove")) {
                  if (input.civic >= 6) {
                     throw new IllegalArgumentException("请点选新站址或调整里程后重新预览");
                  } else if (old != null
                     && old.input.civic < 6
                     && old.ready
                     && t.hasUUID("ZoneToken")
                     && old.token.equals(t.getUUID("ZoneToken"))
                     && old.revision == store.graph.revision()
                     && old.first.equals(first)
                     && old.last.equals(last)) {
                     CompoundTag a = input.message();
                     CompoundTag b = old.input.message();
                     a.remove("Holds");
                     b.remove("Holds");
                     if (!a.equals(b)) {
                        throw new IllegalArgumentException("划区选项已改变，请重新预览");
                     } else {
                        int[] move = (int[])t.getIntArray("ZoneMove").clone();
                        if (move.length != 4) {
                           throw new IllegalArgumentException("无效的拖动参数");
                        } else {
                           Set<UUID> streets = old.future.join().streets;
                           ListTag origin = old.origin == null ? old.result : old.origin;
                           StreetZone.Survey next = new StreetZone.Survey(
                              t.getLong("Request"),
                              old.revision,
                              input,
                              first,
                              last,
                              CompletableFuture.supplyAsync(
                                 () -> new StreetZone.Plan(ZoneMove.replan(input, snapshot, first, last, old.result, move, origin), streets)
                              )
                           );
                           next.origin = origin;
                           next.previous = old;
                           next.moving = move[2] == 0 && move[3] == 0 ? -1 : move[0];
                           active.put(key, next);
                        }
                     }
                  } else {
                     throw new IllegalArgumentException("拖动预览已过期，请重新预览");
                  }
               } else {
                  if (old != null) {
                     old.release(level);
                  }

                  active.put(key, new StreetZone.Survey(t.getLong("Request"), store.graph.revision(), input, first, last, CompletableFuture.supplyAsync(() -> {
                     ArrayList<ZoneLayout.Group> groups = new ArrayList<>(ZoneLayout.planGroups(input, snapshot, first, last));
                     HashSet<UUID> allowed = new HashSet<>();
                     if (input.estate() || input.civic >= 6 && input.style > 0) {
                        Segment root = snapshot.stream().filter(sx -> sx.edge().id().equals(input.road())).findFirst().orElseThrow();
                        HashSet<UUID> ids = new HashSet<>(ZoneLayout.chain(root, snapshot, first, last).ids());

                        for (Segment s : snapshot) {
                           if (ids.contains(s.edge().id())) {
                              allowed.add(s.edge().alignment());
                           }
                        }
                     }

                     return new StreetZone.Plan(groups, Set.copyOf(allowed));
                  })));
               }
            } else {
               throw new IllegalArgumentException("请选择地面街道");
            }
         }
      }
   }

   static void commit(ServerPlayer player, GraphStorage store, CompoundTag t) {
      StreetZone.Survey review = store.surveys.surveys.get(player.getUUID());
      if (review == null || review.policy != BuildPolicy.revision() || !review.ready || !t.hasUUID("ZoneToken") || !review.token.equals(t.getUUID("ZoneToken"))) {
         throw new IllegalArgumentException("请先预览地块");
      } else if (store.graph.revision() != review.revision) {
         throw new IllegalArgumentException("路网已更改，请重新预览");
      } else {
         BitSet skip = new BitSet();

         for (int row : t.getIntArray("ZoneSkip")) {
            if (row < 0 || row >= review.cursor) {
               throw new IllegalArgumentException("留空地块已变化，请重新预览");
            }

            skip.set(row);
         }

         ArrayList<StreetZone.Lot> build = new ArrayList<>();
         review.accepted.forEach((index, lot) -> {
            if (!skip.get(index)) {
               build.add(lot);
            }
         });
         if (build.isEmpty()) {
            throw new IllegalArgumentException("没有可建地块");
         } else {
            store.zones.start(player, store, t.getLong("Request"), build, review.cursor - build.size(), review.future.join().streets,review.approvals);
            store.surveys.surveys.remove(player.getUUID());
         }
      }
   }

   static void tick(ServerLevel level, GraphStorage store) {
      Map<UUID, StreetZone.Survey> reviews = store.surveys.surveys;
      if (!reviews.isEmpty()) {
         Iterator<Entry<UUID, StreetZone.Survey>> it = reviews.entrySet().iterator();

         while (it.hasNext()) {
            Entry<UUID, StreetZone.Survey> entry = it.next();
            StreetZone.Survey s = entry.getValue();
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || player.serverLevel() != level) {
               s.release(level);
               it.remove();
            } else if (s.policy != BuildPolicy.revision()) {
               s.release(level);
               it.remove();
               if (!s.ready) EditorNetwork.tell(player, s.reply("强制建造设置已变化，请重新预览"));
            } else if (!s.ready && s.future.isDone()) {
               try {
                  if (store.graph.revision() != s.revision) {
                     throw new IllegalArgumentException("路网已变化，请重新预览");
                  }

                  s.advance(player, store);
               } catch (RuntimeException var12) {
                  s.release(level);
                  Throwable cause = (Throwable)(var12 instanceof CompletionException ? var12.getCause() : var12);
                  if (s.previous != null && cause instanceof IllegalArgumentException && s.revision == store.graph.revision()) {
                     StreetZone.Survey old = s.previous;
                     entry.setValue(old);
                     String reason = Objects.toString(cause.getMessage(), "位置无效");
                     CompoundTag back = s.reply(reason);
                     back.putString("MoveError", reason);
                     back.put("ZoneLots", old.result);
                     back.putUUID("ZoneToken", old.token);
                     EditorNetwork.tell(player, back);
                  } else {
                     it.remove();
                     CompoundTag reply = s.reply(Objects.toString(cause.getMessage(), "地块预览失败"));
                     reply.putBoolean("Error", true);
                     EditorNetwork.tell(player, reply);
                  }
               }
            }
         }
      }
   }

   static void check(ServerLevel level, StreetZone.Lot lot) {
      ZoneSurface.inspect(level, lot, null, null);
   }

   static List<TerrainEdits.Delta> edits(ServerLevel level, StreetZone.Lot lot, Map<BlockPos, BlockState> shell) {
      LinkedHashMap<BlockPos, BlockState> blocks = new LinkedHashMap<>();
      HashSet<BlockPos> keep = new HashSet<>();
      lot = ZoneSurface.inspect(level, lot, blocks, keep, shell);
      if (ZoneFarm.isFarm(lot)) {
         shell.keySet().forEach(blocks::remove);
      }

      blocks.putAll(shell);

      Block apron = switch (lot.use) {
         case HOME -> Blocks.BRICKS;
         case FARM -> Blocks.MUD_BRICKS;
         case APARTMENT, OFFICE -> Blocks.SMOOTH_STONE;
         case SHOP, MALL -> Blocks.POLISHED_DIORITE;
         case FACTORY -> Blocks.POLISHED_ANDESITE;
      };

      Block slab = switch (lot.use) {
         case HOME -> Blocks.BRICK_SLAB;
         case FARM -> Blocks.MUD_BRICK_SLAB;
         case APARTMENT, OFFICE -> Blocks.SMOOTH_STONE_SLAB;
         case SHOP, MALL -> Blocks.POLISHED_DIORITE_SLAB;
         case FACTORY -> Blocks.POLISHED_ANDESITE_SLAB;
      };

      for (BlockPos tile : lot.path) {
         blocks.put(tile, apron.defaultBlockState());
      }

      if (HubForecourt.present(lot)) {
         HubForecourt.pave(lot, blocks);
      } else if (lot.estate != null) {
         ZoneEstate.decorate(lot, blocks);
      } else if (!lot.wings.isEmpty()) {
         ZoneCampus.decorate(lot, blocks);
      }

      for (int i = 0; i < lot.path.size(); i++) {
         if (lot.halfSteps.get(i)) {
            blocks.replace(lot.path.get(i), slab.defaultBlockState());
         }
      }

      ArrayList<TerrainEdits.Delta> edits = new ArrayList<>(blocks.size());
      blocks.forEach((pos, state) -> {
         if (!keep.contains(pos)) {
            TerrainEdits.State before = TerrainEdits.State.raw(level, pos);
            var data = HubBuildings.data(shell, pos);
            // A pre-existing sign can match the block and orientation but have
            // different text. Treat that change as part of the same undo page.
            if (before.block() != state || data != null && !data.equals(before.data())) {
               if (ForceBuild.enabled() && (before.block().is(Blocks.BEDROCK)
                     || com.sora.splineroads.RoadCollisionBlocks.isDeck(before.block())
                     || before.block().is(Blocks.LIGHT) && TerrainEdits.roadLight(GraphStorage.stored(level),pos))) return;
               if (before.block().is(Blocks.BEDROCK)) throw new IllegalArgumentException("基岩 · " + pos.toShortString());
               edits.add(new TerrainEdits.Delta(pos, before, new TerrainEdits.State(state, data)));
            }
         }
      });
      return edits;
   }

   public record Estate(BlockPos gate, int width, int depth) {
   }

   static final class Facility extends IllegalArgumentException {
      final BlockPos pos;

      Facility(String detail, BlockPos at) {
         super(detail + " · " + at.toShortString());
         this.pos = at.immutable();
      }

      Set<Cell> footprint(ServerLevel level, GraphStorage store) {
         HashSet<Cell> blocked = new HashSet<>();
         StreetDecorStore decor = StreetDecorStore.server(level);

         for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
               BlockPos p = this.pos.offset(dx, 0, dz);
               if (level.hasChunkAt(p)) {
                  AABB box = new AABB(p).expandTowards(0.0, 3.0, 0.0).deflate(0.001);
                  if (p.equals(this.pos) || !store.spatial.collisionShapes(level, box).isEmpty() || !decor.objects().isEmpty() && decor.overlaps(box)) {
                     blocked.add(new Cell(p.getX(), p.getZ()));
                  }
               }
            }
         }

         return Set.copyOf(blocked);
      }
   }

   public record Hold(int z, int x, int end) {
      public Hold(int z, int x, int end) {
         if (x > end) {
            throw new IllegalArgumentException("无效的预留范围");
         } else {
            this.z = z;
            this.x = x;
            this.end = end;
         }
      }
   }

   public record Lot(
      StreetZone.Use use,
      int variant,
      int seed,
      int width,
      int depth,
      int floors,
      BlockPos door,
      Direction facing,
      List<BlockPos> path,
      double station,
      int side,
      int angle,
      List<StreetZone.Lot> wings,
      int apronSize,
      int lift,
      long ground,
      List<Boolean> halfSteps,
      StreetZone.Estate estate,
      BlockPos farmDoor,
      boolean adjusted,
      HubPlacement.Link link
   ) {
      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side,
         int angle,
         List<StreetZone.Lot> wings,
         int apronSize,
         int lift,
         long ground,
         List<Boolean> halfSteps,
         StreetZone.Estate estate,
         BlockPos farmDoor,
         boolean adjusted
      ) {
         this(
            use,
            variant,
            seed,
            width,
            depth,
            floors,
            door,
            facing,
            path,
            station,
            side,
            angle,
            wings,
            apronSize,
            lift,
            ground,
            halfSteps,
            estate,
            farmDoor,
            adjusted,
            null
         );
      }

      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side,
         int angle,
         List<StreetZone.Lot> wings,
         int apronSize,
         int lift,
         long ground,
         List<Boolean> halfSteps,
         StreetZone.Estate estate
      ) {
         this(
            use, variant, seed, width, depth, floors, door, facing, path, station, side, angle, wings, apronSize, lift, ground, halfSteps, estate, null, false
         );
      }

      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side,
         int angle,
         List<StreetZone.Lot> wings,
         int apronSize
      ) {
         this(use, variant, seed, width, depth, floors, door, facing, path, station, side, angle, wings, apronSize, 0, 0L, List.of(), null);
      }

      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side,
         int angle,
         List<StreetZone.Lot> wings,
         int apronSize,
         int lift,
         long ground,
         List<Boolean> halfSteps,
         StreetZone.Estate estate,
         BlockPos farmDoor,
         boolean adjusted,
         HubPlacement.Link link
      ) {
         path = List.copyOf(path);
         wings = List.copyOf(wings);
         halfSteps = List.copyOf(halfSteps);
         int minimum = variant < -1 ? 1 : 9;
         if (!facing.getAxis().isVertical()
            && width >= minimum
            && depth >= minimum
            && (long)width * depth <= 2147483647L
            && floors >= 1
            && floors <= 12
            && (variant >= -1 || width <= 96 && depth <= 96 && angle == 0 && use != StreetZone.Use.FARM && estate == null && wings.isEmpty())
            && angle >= -4500
            && angle <= 4500
            && (angle == 0 || use == StreetZone.Use.FARM || width >= 11 && depth >= 11)
            && lift >= -1
            && lift <= 2
            && (halfSteps.isEmpty() || halfSteps.size() == path.size())
            && apronSize >= 0
            && apronSize <= path.size()) {
            for (StreetZone.Lot wing : wings) {
               if (wing.use != use || !wing.wings.isEmpty() || !wing.path.isEmpty() || wing.door.getY() != door.getY()) {
                  throw new IllegalArgumentException("附楼布局无效");
               }
            }

            this.use = use;
            this.variant = variant;
            this.seed = seed;
            this.width = width;
            this.depth = depth;
            this.floors = floors;
            this.door = door;
            this.facing = facing;
            this.path = path;
            this.station = station;
            this.side = side;
            this.angle = angle;
            this.wings = wings;
            this.apronSize = apronSize;
            this.lift = lift;
            this.ground = ground;
            this.halfSteps = halfSteps;
            this.estate = estate;
            this.farmDoor = farmDoor;
            this.adjusted = adjusted;
            this.link = link;
         } else {
            throw new IllegalArgumentException("地块尺寸或朝向无效");
         }
      }

      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side
      ) {
         this(use, variant, seed, width, depth, floors, door, facing, path, station, side, 0, List.of());
      }

      public Lot(
         StreetZone.Use use,
         int variant,
         int seed,
         int width,
         int depth,
         int floors,
         BlockPos door,
         Direction facing,
         List<BlockPos> path,
         double station,
         int side,
         int angle,
         List<StreetZone.Lot> wings
      ) {
         this(use, variant, seed, width, depth, floors, door, facing, path, station, side, angle, wings, path.size());
      }

      StreetZone.Lot adjustment(BlockPos house, boolean moved) {
         return new StreetZone.Lot(
            this.use,
            this.variant,
            this.seed,
            this.width,
            this.depth,
            this.floors,
            this.door,
            this.facing,
            this.path,
            this.station,
            this.side,
            this.angle,
            this.wings,
            this.apronSize,
            this.lift,
            this.ground,
            this.halfSteps,
            this.estate,
            house,
            moved
         );
      }

      public StreetZone.Lot withEstate(BlockPos gate, int width, int depth) {
         return new StreetZone.Lot(
            this.use,
            this.variant,
            this.seed,
            this.width,
            this.depth,
            this.floors,
            this.door,
            this.facing,
            this.path,
            this.station,
            this.side,
            this.angle,
            this.wings,
            this.apronSize,
            this.lift,
            this.ground,
            this.halfSteps,
            new StreetZone.Estate(gate, width, depth),
            this.farmDoor,
            this.adjusted
         );
      }

      StreetZone.Lot placed(int steps, long profile, List<BlockPos> walk, List<Boolean> halves) {
         return new StreetZone.Lot(
            this.use,
            this.variant,
            this.seed,
            this.width,
            this.depth,
            this.floors,
            this.door.above(steps),
            this.facing,
            walk,
            this.station,
            this.side,
            this.angle,
            this.wings.stream().map(l -> l.placed(steps, 0L, List.of(), List.of())).toList(),
            this.apronSize,
            steps,
            profile,
            halves,
            this.estate == null ? null : new StreetZone.Estate(this.estate.gate.above(steps), this.estate.width, this.estate.depth),
            this.farmDoor == null ? null : this.farmDoor.above(steps),
            this.adjusted,
            this.link
         );
      }

      public BlockPos pos(int u, int h, int v) {
         int x = this.facing.getStepX();
         int z = this.facing.getStepZ();
         int w = u - this.width / 2;
         return this.door.offset(-z * w - x * v, h, x * w - z * v);
      }

      public List<StreetZone.Lot> members() {
         if (this.wings.isEmpty()) {
            return List.of(this);
         } else {
            ArrayList<StreetZone.Lot> parts = new ArrayList<>(1 + this.wings.size());
            parts.add(this);
            parts.addAll(this.wings);
            return parts;
         }
      }

      public List<BlockPos> footprint() {
         if (this.angle != 0) {
            return ZoneAngle.floor(this);
         } else {
            ArrayList<BlockPos> floor = new ArrayList<>(this.width * this.depth);

            for (int u = 0; u < this.width; u++) {
               for (int v = 0; v < this.depth; v++) {
                  floor.add(this.pos(u, -1, v));
               }
            }

            return floor;
         }
      }

      public List<BlockPos> coverage() {
         ArrayList<BlockPos> all = new ArrayList<>(this.footprint());

         for (StreetZone.Lot wing : this.wings) {
            all.addAll(wing.footprint());
         }

         all.addAll(this.path);
         return all;
      }

      StreetZone.Lot withApproach(int count) {
         return new StreetZone.Lot(
            this.use,
            this.variant,
            this.seed,
            this.width,
            this.depth,
            this.floors,
            this.door,
            this.facing,
            this.path,
            this.station,
            this.side,
            this.angle,
            this.wings,
            count
         );
      }

      StreetZone.Lot single() {
         if (this.wings.isEmpty()) {
            return this;
         } else {
            ArrayList<BlockPos> old = new ArrayList<>(this.path.subList(0, this.apronSize - 1));
            old.add(this.path.get(this.path.size() - 1));
            return new StreetZone.Lot(
               this.use,
               this.variant,
               this.seed,
               this.width,
               this.depth,
               this.floors,
               this.door,
               this.facing,
               old,
               this.station,
               this.side,
               this.angle,
               List.of()
            );
         }
      }

      public CompoundTag save() {
         CompoundTag t = new CompoundTag();
         t.putString("Use", this.use.name());
         t.putInt("Variant", this.variant);
         t.putInt("Seed", this.seed);
         t.putInt("Width", this.width);
         t.putInt("Depth", this.depth);
         t.putInt("Floors", this.floors);
         t.putLong("Door", this.door.asLong());
         t.putInt("Facing", this.facing.get2DDataValue());
         t.putLongArray("Path", this.path.stream().mapToLong(BlockPos::asLong).toArray());
         t.putDouble("Station", this.station);
         t.putInt("Side", this.side);
         if (this.estate != null) {
            t.putLong("Gate", this.estate.gate.asLong());
            t.putInt("SiteW", this.estate.width);
            t.putInt("SiteD", this.estate.depth);
         }

         if (this.link != null) {
            t.putLong("HubGate", this.link.gate().asLong());
            t.putInt("HubLanes", this.link.lanes());
            if (this.link.frontage()) {
               t.putBoolean("HubForecourt", true);
            }

            if (!this.link.connected()) {
               t.putBoolean("HubIsolated", true);
            }

            if (!this.link.rows().isEmpty()) {
               t.putIntArray("HubRoad", this.link.rows());
            }
         }

         if (this.farmDoor != null) {
            t.putLong("FarmDoor", this.farmDoor.asLong());
         }

         if (this.adjusted) {
            t.putBoolean("Adjusted", true);
         }

         if (this.lift != 0) {
            t.putByte("Lift", (byte)this.lift);
         }

         if (this.ground != 0L) {
            t.putLong("Ground", this.ground);
         }

         if (!this.halfSteps.isEmpty()) {
            BitSet bits = new BitSet();

            for (int i = 0; i < this.halfSteps.size(); i++) {
               if (this.halfSteps.get(i)) {
                  bits.set(i);
               }
            }

            t.putLongArray("HalfSteps", bits.toLongArray());
         }

         if (this.angle != 0) {
            t.putShort("Angle", (short)this.angle);
         }

         if (!this.wings.isEmpty()) {
            ListTag list = new ListTag();

            for (StreetZone.Lot wing : this.wings) {
               list.add(wing.save());
            }

            t.put("Wings", list);
            t.putInt("Approach", this.apronSize);
         }

         return t;
      }

      public static StreetZone.Lot read(CompoundTag t) {
         ArrayList<StreetZone.Lot> parts = new ArrayList<>();

         for (Tag value : t.getList("Wings", 10)) {
            parts.add(read((CompoundTag)value));
         }

         List<BlockPos> path = Arrays.stream(t.getLongArray("Path")).<BlockPos>mapToObj(BlockPos::of).toList();
         ArrayList<Boolean> halves = new ArrayList<>();
         if (t.contains("HalfSteps")) {
            BitSet bits = BitSet.valueOf(t.getLongArray("HalfSteps"));

            for (int i = 0; i < path.size(); i++) {
               halves.add(bits.get(i));
            }
         }

         HubPlacement.Link link = null;
         if (t.contains("HubGate")) {
            int[] rows = t.getIntArray("HubRoad");
            if (rows.length > 464) {
               throw new IllegalArgumentException("站场接路预览超长");
            }

            link = new HubPlacement.Link(
               BlockPos.of(t.getLong("HubGate")),
               t.getInt("HubLanes"),
               Arrays.stream(rows).boxed().toList(),
               t.getBoolean("HubForecourt"),
               !t.getBoolean("HubIsolated")
            );
         }

         return new StreetZone.Lot(
            StreetZone.Use.valueOf(t.getString("Use")),
            t.getInt("Variant"),
            t.getInt("Seed"),
            t.getInt("Width"),
            t.getInt("Depth"),
            t.getInt("Floors"),
            BlockPos.of(t.getLong("Door")),
            Direction.from2DDataValue(t.getInt("Facing")),
            path,
            t.getDouble("Station"),
            t.getInt("Side"),
            t.getShort("Angle"),
            parts,
            parts.isEmpty() ? path.size() : t.getInt("Approach"),
            t.getByte("Lift"),
            t.getLong("Ground"),
            halves,
            t.contains("Gate") ? new StreetZone.Estate(BlockPos.of(t.getLong("Gate")), t.getInt("SiteW"), t.getInt("SiteD")) : null,
            t.contains("FarmDoor") ? BlockPos.of(t.getLong("FarmDoor")) : null,
            t.getBoolean("Adjusted"),
            link
         );
      }
   }

   private record Plan(List<ZoneLayout.Group> groups, Set<UUID> streets) {
   }

   public record Request(
      UUID road,
      double from,
      double to,
      int side,
      StreetZone.Use use,
      int seed,
      int style,
      int size,
      int frontage,
      int depth,
      int civic,
      int model,
      boolean estate,
      boolean merge,
      List<StreetZone.Hold> held,
      ZonePresets presets
   ) {
      public Request(
         UUID road,
         double from,
         double to,
         int side,
         StreetZone.Use use,
         int seed,
         int style,
         int size,
         int frontage,
         int depth,
         int civic,
         int model,
         boolean estate,
         boolean merge,
         List<StreetZone.Hold> held
      ) {
         this(road, from, to, side, use, seed, style, size, frontage, depth, civic, model, estate, merge, held, ZonePresets.ALL);
      }

      public Request(
         UUID road,
         double from,
         double to,
         int side,
         StreetZone.Use use,
         int seed,
         int style,
         int size,
         int frontage,
         int depth,
         int civic,
         int model,
         boolean estate
      ) {
         this(road, from, to, side, use, seed, style, size, frontage, depth, civic, model, estate, false, List.of());
      }

      public Request(UUID road, double from, double to, int side, StreetZone.Use use, int seed) {
         this(road, from, to, side, use, seed, 0, 0, 0, 0, 0, -1, false);
      }

      public Request(
         UUID road,
         double from,
         double to,
         int side,
         StreetZone.Use use,
         int seed,
         int style,
         int size,
         int frontage,
         int depth,
         int civic,
         int model,
         boolean estate,
         boolean merge,
         List<StreetZone.Hold> held,
         ZonePresets presets
      ) {
         if (Double.isFinite(from) && Double.isFinite(to) && !(from < 0.0) && !(to <= from) && side >= -1 && side <= 1) {
            held = List.copyOf(held);
            Objects.requireNonNull(presets);
            if (civic >= 6) {
               HubPlacement.check(side, style, depth, frontage, size, model, estate);
            }

            if (style >= 0
               && (style == 6 || style <= (use == StreetZone.Use.HOME ? 5 : 3))
               && size >= 0
               && size <= 4
               && (size != 4 || civic != 0 || use != StreetZone.Use.HOME && use != StreetZone.Use.SHOP)
               && frontage >= 0
               && depth >= 0
               && civic >= 0
               && civic <= 7
               && model >= -1
               && model <= 6) {
               this.road = road;
               this.from = from;
               this.to = to;
               this.side = side;
               this.use = use;
               this.seed = seed;
               this.style = style;
               this.size = size;
               this.frontage = frontage;
               this.depth = depth;
               this.civic = civic;
               this.model = model;
               this.estate = estate;
               this.merge = merge;
               this.held = held;
               this.presets = presets;
            } else {
               throw new IllegalArgumentException("请检查用地选项与地块尺寸");
            }
         } else {
            throw new IllegalArgumentException("无效的沿路范围或侧边");
         }
      }

      public CompoundTag message() {
         CompoundTag t = EditorNetwork.message("zonePreview");
         if (this.road != null) {
            t.putUUID("Road", this.road);
         }

         t.putDouble("From", this.from);
         t.putDouble("To", this.to);
         t.putInt("Side", this.side);
         t.putString("Use", this.use.name());
         t.putInt("Seed", this.seed);
         t.putInt("Style", this.style);
         t.putInt("Size", this.size);
         t.putInt("Frontage", this.frontage);
         t.putInt("Depth", this.depth);
         t.putInt("Civic", this.civic);
         t.putInt("Model", this.model);
         t.putBoolean("Estate", this.estate);
         if (this.merge && this.estate) {
            t.putBoolean("Merge", true);
         }

         this.presets.write(t);
         if (!this.held.isEmpty()) {
            if (this.held.size() * 12L > 261120L) {
               throw new IllegalArgumentException("预留范围过多，请分段选择");
            }

            int[] spans = new int[this.held.size() * 3];
            int i = 0;

            for (StreetZone.Hold row : this.held) {
               spans[i++] = row.z;
               spans[i++] = row.x;
               spans[i++] = row.end;
            }

            t.putIntArray("Holds", spans);
         }

         return t;
      }

      public CompoundTag at(BlockPos door, Direction face) {
         if (this.civic >= 6 && face != null && face.getAxis().isHorizontal()) {
            CompoundTag t = this.message();
            t.putLong("HubDoor", door.asLong());
            t.putString("HubFacing", face.getName());
            return t;
         } else {
            throw new IllegalArgumentException("请选择站场正门朝向");
         }
      }

      static StreetZone.Request read(CompoundTag t) {
         int[] spans = t.getIntArray("Holds");
         if (spans.length % 3 != 0) {
            throw new IllegalArgumentException("无效的预留范围");
         } else {
            ArrayList<StreetZone.Hold> rows = new ArrayList<>(spans.length / 3);

            for (int i = 0; i < spans.length; i += 3) {
               rows.add(new StreetZone.Hold(spans[i], spans[i + 1], spans[i + 2]));
            }

            try {
               return new StreetZone.Request(
                  t.hasUUID("Road") ? t.getUUID("Road") : null,
                  t.getDouble("From"),
                  t.getDouble("To"),
                  t.getInt("Side"),
                  StreetZone.Use.valueOf(t.getString("Use")),
                  t.getInt("Seed"),
                  t.getInt("Style"),
                  t.getInt("Size"),
                  t.getInt("Frontage"),
                  t.getInt("Depth"),
                  t.getInt("Civic"),
                  t.contains("Model") ? t.getInt("Model") : -1,
                  t.getBoolean("Estate"),
                  t.getBoolean("Merge"),
                  rows,
                  ZonePresets.read(t)
               );
            } catch (RuntimeException var4) {
               throw new IllegalArgumentException("请重新选择道路、范围与用途");
            }
         }
      }
   }

   private static final class Survey {
      private final ZoneSurface.Progress topo = new ZoneSurface.Progress();
      final long request;
      final long revision;
      final long policy = BuildPolicy.revision();
      final UUID token = UUID.randomUUID();
      final CompletableFuture<StreetZone.Plan> future;
      final StreetZone.Request input;
      final UUID first;
      final UUID last;
      StreetZone.Survey previous;
      ListTag origin;
      int moving = -1;
      CompletableFuture<List<StreetZone.Lot>> alternatives;
      String obstruction;
      BlockPos obstructionAt;
      int alternative;
      final Set<Cell> blocked = new HashSet<>();
      int searched;
      ZoneRoadwork roads;
      CompletableFuture<Void> railCheck;
      StreetZone.Lot railSite;
      ZoneRoadwork.Batch batch;
      CompletableFuture<Map<BlockPos, BlockState>> shell;
      int finishRow;
      final Set<ChunkPos> tickets = new HashSet<>();
      final Map<Lot,SiteApproval> approvals = new java.util.IdentityHashMap<>();
      final Map<Integer, StreetZone.Lot> accepted = new LinkedHashMap<>();
      final ListTag result = new ListTag();
      int cursor;
      int wait;
      boolean ready;
      boolean retrySingle;

      private void clearOptions() {
         this.blocked.clear();
         this.alternatives = null;
         this.alternative = 0;
         this.obstruction = null;
         this.obstructionAt = null;
      }

      private void reroute(GraphStorage store, List<ZoneLayout.Group> groups) {
         List<Segment> roads = store.graph.edges().stream().map(e -> store.graph.segment(e.id())).toList();
         List<ZoneLayout.Group> snapshot = List.copyOf(groups);
         int row = this.cursor;
         Set<Cell> avoid = Set.copyOf(this.blocked);
         this.searched = avoid.size();
         this.alternative = 0;
         this.alternatives = CompletableFuture.supplyAsync(
            () -> row == this.moving
               ? ZoneMove.detour(snapshot.get(row).lot(), avoid)
               : ZoneLayout.retries(this.input, roads, this.first, this.last, snapshot, row, avoid)
         );
      }

      Survey(long request, long revision, StreetZone.Request input, UUID first, UUID last, CompletableFuture<StreetZone.Plan> future) {
         this.input = input;
         this.first = first;
         this.last = last;
         this.request = request;
         this.revision = revision;
         this.future = future;
      }

      CompoundTag reply(String text) {
         CompoundTag t = EditorNetwork.message("status");
         t.putLong("Request", this.request);
         t.putString("Text", text);
         return t;
      }

      void release(ServerLevel level) {
         this.topo.reset();
         if (this.roads != null) {
            this.roads.close();
            this.roads = null;
         }

         if (this.shell != null) {
            this.shell.cancel(false);
            this.shell = null;
         }

         this.railCheck = null;
         this.railSite = null;

         for (ChunkPos chunk : this.tickets) {
            level.getChunkSource().removeRegionTicket(StreetZone.REVIEW, chunk, 0, this.token);
         }

         this.tickets.clear();
         this.wait = 0;
      }

      boolean loaded(ServerLevel level, StreetZone.Lot lot) {
         if (this.tickets.isEmpty()) {
            for (BlockPos floor : lot.coverage()) {
               if (!level.getWorldBorder().isWithinBounds(floor)) {
                  throw new IllegalArgumentException("超出世界边界");
               }

               ChunkPos pos = new ChunkPos(floor);
               if (this.tickets.add(pos)) {
                  level.getChunkSource().addRegionTicket(StreetZone.REVIEW, pos, 0, this.token);
               }
            }
         }

         for (ChunkPos chunk : this.tickets) {
            if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
               if (++this.wait > 2400) {
                  throw new IllegalArgumentException("区块未就绪");
               }

               return false;
            }
         }

         this.wait = 0;
         return true;
      }

      private StreetZone.Lot approve(ServerPlayer player, StreetZone.Lot lot) {
         ServerLevel level = player.serverLevel();
         lot = ZoneSurface.inspect(level, lot, null, null);

         for (BlockPos floor : lot.coverage()) {
            if (!level.mayInteract(player, floor)) {
               throw new IllegalArgumentException("无建造权限");
            }
         }

         approvals.put(lot,topo.receipt(level,lot));
         return lot;
      }

      void advance(ServerPlayer player, GraphStorage store) {
         ServerLevel level = player.serverLevel();
         StreetZone.Plan plan = this.future.join();
         List<ZoneLayout.Group> lots = plan.groups;
         if (lots.isEmpty()) {
            throw new IllegalArgumentException("所选尺寸放不下，请检查范围、进深和道路边界");
         } else {
            long until = System.nanoTime() + 3000000L;

            while (this.cursor < lots.size()) {
               ZoneLayout.Group group = lots.get(this.cursor);
               StreetZone.Lot lot = group.lot();
               String problem = null;
               BlockPos obstacle = null;
               int[] hubRoad = null;
               if (this.retrySingle) {
                  lot = lot.single();
               }

               try {
                  if (this.alternatives != null) {
                     if (!this.alternatives.isDone()) {
                        break;
                     }

                     List<StreetZone.Lot> options = this.alternatives.join();
                     if (this.alternative >= options.size()) {
                        throw new IllegalArgumentException(this.obstruction);
                     }

                     lot = options.get(this.alternative);
                  }

                  if (!this.loaded(level, lot) || !this.topo.advance(level, lot)) {
                     break;
                  }

                  StreetZone.Lot raw = lot;
                  lot = this.roads != null ? this.roads.lot : (this.railSite != null ? this.railSite : this.approve(player, lot));
                  if (HubBuildings.train(lot.variant())) {
                     if (this.railCheck == null) {
                        this.railSite = lot;
                        this.railCheck = HubRails.survey(level, lot, this.token);
                     }

                     if (!HubRails.ready(this.railCheck)) {
                        break;
                     }
                  }

                  if (lot.estate() != null || lot.link() != null) {
                     if (this.batch == null) {
                        this.batch = new ZoneRoadwork.Batch(store);
                     }

                     if (this.roads == null) {
                        this.roads = new ZoneRoadwork(this.batch.shadow, player.getUUID(), lot, null, false, plan.streets);
                        StreetZone.Lot approved = lot;
                        this.shell = CompletableFuture.supplyAsync(() -> ZoneBuildings.blocks(approved));
                     }

                     try {
                        if (!this.roads.advance(player, store, this.batch) || !this.shell.isDone()) {
                           break;
                        }

                        if (lot.link() != null) {
                           hubRoad = lot.link().preview(lot, this.roads.change());
                        }
                     } catch (IllegalArgumentException var18) {
                        if (!(var18 instanceof NeedsChunks) && lot.link() != null && lot.link().connected() && this.input.style != 0) {
                           this.release(level);
                           StreetZone.Lot alone = HubPlacement.ghost(this.input, raw.door(), raw.facing());
                           lots.set(this.cursor, new ZoneLayout.Group(alone, List.of()));
                           break;
                        }

                        throw var18;
                     }

                     Set<BlockPos> added = this.roads.additions();
                     StreetZone.Lot fit = lot.link() == null ? ZoneEstate.inset(raw, lot, this.batch.added) : raw;
                     if (fit != raw) {
                        lot = this.approve(player, fit);
                     }

                     StreetZone.Lot fitted = lot.link() == null ? ZoneEstate.inset(fit, lot, added) : fit;
                     if (fitted != fit) {
                        lot = this.approve(player, fitted);
                     }

                     this.roads.combine(StreetZone.edits(level, lot, this.shell.join()));
                     this.roads.project(player, this.batch, added);
                     if (lot.link() == null) {
                        this.batch.sources.put(this.cursor, fitted);
                     }
                  }

                  if(this.roads!=null) this.roads.remember(approvals.get(lot));
                  this.accepted.put(this.cursor, lot);
                  if (this.alternatives != null) {
                     lots.set(this.cursor, new ZoneLayout.Group(lot, List.of()));
                  }

                  this.clearOptions();
               } catch (NeedsChunks var19) {
                  ChunkPos c = new ChunkPos(var19.chunk);
                  if (this.tickets.add(c)) {
                     level.getChunkSource().addRegionTicket(StreetZone.REVIEW, c, 0, this.token);
                  }
                  break;
               } catch (IllegalArgumentException var20) {
                  if (var20 instanceof StreetZone.Facility f) {
                     obstacle = f.pos;
                  }

                  if (this.input.civic < 6
                     && !this.retrySingle
                     && var20 instanceof StreetZone.Facility f
                     && (this.previous == null || this.cursor == this.moving && ZoneMove.onApproach(lot, f.pos))) {
                     if (this.cursor == this.moving) {
                        this.blocked.add(new Cell(f.pos.getX(), f.pos.getZ()));
                     } else {
                        this.blocked.addAll(f.footprint(level, store));
                     }

                     if (this.alternatives == null) {
                        this.obstruction = f.getMessage();
                        this.obstructionAt = f.pos;
                        this.reroute(store, lots);
                        this.release(level);
                        break;
                     }
                  }

                  if (this.alternatives != null) {
                     this.release(level);
                     if (++this.alternative < this.alternatives.join().size()) {
                        if (System.nanoTime() > until) {
                           break;
                        }
                        continue;
                     }

                     if (this.blocked.size() > this.searched) {
                        this.reroute(store, lots);
                        break;
                     }

                     problem = (this.cursor == this.moving ? "入户路受阻" : "第 " + (this.cursor + 1) + " 块无法避让") + " · " + this.obstruction;
                     obstacle = this.obstructionAt;
                     lot = group.lot();
                     this.clearOptions();
                  }

                  if (!group.fallback().isEmpty()) {
                     this.release(level);
                     lots.remove(this.cursor);
                     lots.addAll(this.cursor, group.fallback().stream().map(l -> new ZoneLayout.Group(l, List.of())).toList());
                     if (System.nanoTime() > until) {
                        break;
                     }
                     continue;
                  }

                  if (this.previous == null && lot.estate == null && !lot.wings.isEmpty() && !this.retrySingle) {
                     this.release(level);
                     this.retrySingle = true;
                     if (System.nanoTime() > until) {
                        break;
                     }
                     continue;
                  }

                  if (problem == null) {
                     problem = Objects.toString(var20.getMessage(), "地块有冲突");
                  }
               }

               this.release(level);
               this.retrySingle = false;
               CompoundTag row = lot.save();
               if (problem != null) {
                  row.putString("Conflict", problem);
               }

               if (obstacle != null) {
                  row.putLong("Obstacle", obstacle.asLong());
               }

               if (hubRoad != null) {
                  row.putIntArray("HubRoad", hubRoad);
               }

               this.result.add(row);
               this.cursor++;
               if (System.nanoTime() > until) {
                  break;
               }
            }

            if (this.cursor < lots.size()) {
               if (level.getGameTime() % 10L == 0L) {
                  CompoundTag progress = this.reply("正在检查地块 " + this.cursor + " / " + lots.size());
                  progress.putBoolean("ZoneProgress", true);
                  EditorNetwork.tell(player, progress);
               }
            } else {
               while (this.batch != null && this.finishRow < this.cursor) {
                  StreetZone.Lot rawx = this.batch.sources.get(this.finishRow);
                  if (rawx != null) {
                     StreetZone.Lot fitx = ZoneEstate.inset(rawx, this.accepted.get(this.finishRow), this.batch.added);
                     if (fitx != rawx) {
                        try {
                           if (!this.loaded(level, fitx)) {
                              return;
                           }

                           StreetZone.Lot adjusted = this.approve(player, fitx);
                           this.approvals.get(adjusted).inheritRoad(this.approvals.get(this.accepted.get(this.finishRow)));
                           this.accepted.put(this.finishRow, adjusted);
                           this.result.set(this.finishRow, adjusted.save());
                        } catch (IllegalArgumentException var17) {
                           CompoundTag rowx = this.accepted.remove(this.finishRow).save();
                           rowx.putString("Conflict", Objects.toString(var17.getMessage(), "地块有冲突"));
                           if (var17 instanceof StreetZone.Facility f) {
                              rowx.putLong("Obstacle", f.pos.asLong());
                           }

                           this.result.set(this.finishRow, rowx);
                        }

                        this.release(level);
                     }
                  }

                  this.finishRow++;
                  if (System.nanoTime() > until) {
                     return;
                  }
               }

               this.batch = null;
               int skipped = this.cursor - this.accepted.size();
               int buildings = this.accepted.values().stream().mapToInt(l -> 1 + l.wings.size()).sum();
               HubPlacement.Link link = this.input.civic >= 6 && this.accepted.containsKey(0) ? this.accepted.get(0).link() : null;
               String access = link == null ? "" : (link.connected() ? " · 接入外路" : " · 仅站前路及停车场");
               CompoundTag msg = this.reply(
                  "可建 " + buildings + " 栋" + access + (skipped == 0 ? "" : " · 保留 " + skipped + " 块") + (this.accepted.isEmpty() ? "" : " · Enter 确认")
               );
               String earthwork = ZoneSurface.description(this.accepted.values());
               msg.putString("Earthwork", earthwork);
               msg.putString("Text", msg.getString("Text")+earthwork);
               msg.put("ZoneLots", this.result);
               msg.putUUID("ZoneToken", this.token);
               var selected = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Lot,Boolean>());
               selected.addAll(accepted.values());
               approvals.keySet().retainAll(selected);
               this.ready = true;
               this.previous = null;
               EditorNetwork.tell(player, msg);
            }
         }
      }
   }

   public static enum Use {
      HOME("低密住宅", 8838016),
      APARTMENT("高密住宅", 2668686),
      SHOP("低密商业", 7391487),
      MALL("高密商业", 6392575),
      FACTORY("工业", 16431190),
      OFFICE("办公", 13081599),
      FARM("农田", 15058522);

      public final String label;
      public final int color;

      private Use(String label, int color) {
         this.label = label;
         this.color = color;
      }
   }
}
