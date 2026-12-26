package com.sora.splineroads.editor;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.rail.RailSelection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Plane;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

final class MetroSurvey {
   private final ServerLevel world;
   private final GraphStorage store;
   private final MetroStreet street;
   private final ZoneVegetation plants;
   private final List<ParkingJobs.Site> parking;
   private final StreetDecorStore decor;
   private final Map<BlockPos, TerrainEdits.Delta> roadBlocks;
   private final MetroPlan plan;
   private final MetroWorks.Layout work;
   private final Map<BlockPos, BlockState> ports;
   private final List<TerrainEdits.Delta> volume = new ArrayList<>();
   private final Iterator<Entry<BlockPos, BlockState>> cursor;
   int cuts;
   int placed;
   MetroSeats seats;

   static void validate(ServerLevel world, MetroPlan.Request r) {
      switch (r.mode()) {
         case GROUP:
            if (r.stops().size() < 2) {
               throw new IllegalArgumentException("请添加两站或改用单独建站");
            }
            break;
         case SINGLE:
            if (r.stops().size() != 1
               || r.siding() != null
               || r.access()
               || r.turnback()
               || !r.sites().isEmpty()
               || r.direction() != Direction.EAST && r.direction() != Direction.SOUTH) {
               throw new IllegalArgumentException("请选择一座车站和东西或南北朝向");
            }
            break;
         case EXTEND:
            if (r.stops().size() != 1
               || r.sites().isEmpty()
               || r.siding() != null
               || r.access()
               || r.turnback()
               || r.direction() != Direction.EAST && r.direction() != Direction.SOUTH) {
               throw new IllegalArgumentException("请先选择要增加站台的车站");
            }
            break;
         case LINK:
            if (r.stops().size() != 2 || r.sites().size() != 2 || r.siding() != null && !r.access()) {
               throw new IllegalArgumentException("请选择两座已建车站，接车厂时需启用引出轨");
            }
      }

      if (r.length() >= 24 && r.length() % 2 == 0) {
         long estimate = 0L;
         BlockPos last = r.siding();
         if (last == null || world.getWorldBorder().isWithinBounds(last) && !world.isOutsideBuildHeight(last)) {
            int index = 0;

            for (MetroPlan.Stop s : r.stops()) {
               int length = r.length(index++);
               if (length >= 24 && length % 2 == 0) {
                  if (s.width() < (s.island() ? 7 : 5)) {
                     throw new MetroSurvey.Conflict(s.surface(), "站台最小宽度为岛式 7 米、侧式 5 米");
                  }

                  if (!s.exits().isEmpty() && r.mode() != MetroPlan.Mode.LINK) {
                     HashSet<BlockPos> positions = new HashSet<>();

                     for (BlockPos at : s.exits()) {
                        if (!positions.add(at)) {
                           throw new MetroSurvey.Conflict(at, "出入口位置重复", index - 1, positions.size());
                        }

                        if (!world.getWorldBorder().isWithinBounds(at) || world.isOutsideBuildHeight(at)) {
                           throw new MetroSurvey.Conflict(at, "出入口超出世界边界或高度");
                        }

                        estimate += (at.distManhattan(s.center()) + 20L) * 70L;
                     }
                  }

                  if (!s.name().isBlank()
                     && s.name().length() <= 80
                     && !s.one().isBlank()
                     && !s.two().isBlank()
                     && s.one().length() <= 24
                     && s.two().length() <= 24
                     && !s.one().trim().equals(s.two().trim())
                     && !(s.name() + s.one() + s.two()).chars().anyMatch(Character::isISOControl)) {
                     if ((s.level() != MetroPlan.Level.UNDERGROUND || s.offset() <= -12)
                        && (s.level() != MetroPlan.Level.ELEVATED || s.offset() >= 7)
                        && (s.level() != MetroPlan.Level.GROUND || s.offset() == 0)) {
                        if (world.getWorldBorder().isWithinBounds(s.surface())
                           && !world.isOutsideBuildHeight(s.surface())
                           && Math.abs((long)s.offset()) <= world.getHeight()
                           && !world.isOutsideBuildHeight(s.center())) {
                           if (last != null) {
                              estimate += (long)Math.ceil(Math.sqrt(last.distSqr(s.center()))) * 160L;
                           }

                           double body = (length + 6.0) * (2.0 * s.halfWidth() + 1.0) * 15.0;
                           if (body > Runtime.getRuntime().maxMemory() / 1000L) {
                              throw new MetroSurvey.Conflict(s.surface(), "当前内存不足以安全保留站体快照");
                           }

                           estimate += (long)body + Math.abs(s.offset()) * 180L;
                           last = s.center();
                           continue;
                        }

                        throw new MetroSurvey.Conflict(s.surface(), "站位超出世界边界或高度");
                     }

                     throw new IllegalArgumentException("地下站埋深至少 12 米，高架站净高至少 7 米，地面站高差为 0");
                  }

                  throw new IllegalArgumentException("请填写站名和两个不同的站台编号");
               }

               throw new MetroSurvey.Conflict(s.surface(), "各站台长度须为不小于 24 米的偶数");
            }

            if (estimate > Runtime.getRuntime().maxMemory() / 1000L) {
               throw new IllegalArgumentException("当前内存不足以安全保留施工前快照，请缩短区间或增加内存");
            }
         } else {
            throw new MetroSurvey.Conflict(last, "车厂侧线超出世界边界");
         }
      } else {
         throw new IllegalArgumentException("站台长度请用不小于 24 米的偶数");
      }
   }

   MetroSurvey(ServerLevel world, GraphStorage store, MetroPlan plan, MetroWorks.Layout work) {
      this.world = world;
      this.store = store;
      this.plan = plan;
      this.work = work;
      this.plants = new ZoneVegetation(world);
      this.parking = store.parking.sites();
      this.decor = StreetDecorStore.server(world);
      this.roadBlocks = new TerrainEdits.Ownership(store.terrain).positions();
      this.street = new MetroStreet(store.spatial);
      if (plan.markers()) {
         MetroWorks.surveyedColumns(plan, work, this::postClear, base -> {
            for (BlockPos p = base.below(); !world.isOutsideBuildHeight(p); p = p.below()) {
               if (work.blocks().containsKey(p) || this.roadBlocks.containsKey(p) || this.street.intrudes(p)) return false;
               BlockState state = world.getBlockState(p);
               if (state.isFaceSturdy(world, p, Direction.UP)) {
                  return !RoadCollisionBlocks.isDeck(state) && !state.hasBlockEntity() && !(state.getBlock() instanceof ParkingFloor);
               }
               if (!postClear(p)) return false;
            }
            return false;
         });
      }

      LinkedHashMap<BlockPos, BlockState> blocks = new LinkedHashMap<>(work.blocks());
      this.ports = plan.request().mode() == MetroPlan.Mode.EXTEND ? MetroAccess.transferDoors(plan) : Map.of();

      for (BlockPos door : this.ports.keySet()) {
         BlockState prior = blocks.remove(door);
         if (!ForceBuild.enabled() && prior != null && !prior.isAir()) {
            throw new MetroSurvey.Conflict(door, "换乘口与新站体重叠，请调整高差或方向");
         }

         blocks.put(door, Blocks.AIR.defaultBlockState());
      }

      label45:
      for (BlockPos base : work.piers()) {
         BlockState state = blocks.get(base);
         if (state == null) {
            throw new MetroSurvey.Conflict(base, "桥墩底座缺失");
         }

         for (BlockPos p = base.below(); !world.isOutsideBuildHeight(p); p = p.below()) {
            BlockState floor = world.getBlockState(p);
            if (floor.isFaceSturdy(world, p, Direction.UP)) {
               continue label45;
            }

            blocks.putIfAbsent(p, state);
         }

         throw new MetroSurvey.Conflict(base, "桥墩下没有承托面");
      }

      this.cursor = blocks.entrySet().iterator();
   }

   private boolean postClear(BlockPos px) {
      if (!world.hasChunkAt(px) || world.isOutsideBuildHeight(px) || !world.getWorldBorder().isWithinBounds(px)
            || this.street.intrudes(px) || this.roadBlocks.containsKey(px)) return false;
      try {
         clear(world, store.spatial, px, this.parking, this.decor);
      } catch (MetroSurvey.Conflict blocked) {
         return false;
      }
      BlockState state = world.getBlockState(px);
      return state.isAir() || !state.hasBlockEntity() && state.getFluidState().isEmpty() && this.plants.removable(px, state);
   }

   private static boolean reservedDoor(BlockState state) {
      return state.is(Blocks.CRIMSON_DOOR) || state.is(Blocks.CRIMSON_FENCE_GATE);
   }

   static boolean room(MetroPlan.Site site, BlockPos p) {
      MetroPlan.Stop s = site.stop();
      BlockPos delta = p.subtract(s.center());
      int u = Math.abs(delta.get(site.forward().getAxis()));
      int v = Math.abs(delta.get(site.forward().getClockWise().getAxis()));
      int y = delta.getY();
      int hall = s.hallY() - s.y();
      if (u <= 11 && v <= s.halfWidth() && y >= hall - 1 && y <= hall + (hall < 0 ? 5 : 4)) {
         return true;
      } else {
         return u <= site.length() / 2 + 2 && v <= (s.island() ? s.spacing() + 4 : s.width() + 5)
            ? y >= (s.level() == MetroPlan.Level.GROUND ? -1 : -2) && y <= (s.level() == MetroPlan.Level.UNDERGROUND ? 6 : 5)
            : false;
      }
   }

   private int grade(BlockPos pos) {
      if (this.plan.request().corner()) {
         return MetroBed.bendGrade(this.plan.request(), pos.getX() + 0.5, pos.getZ() + 0.5);
      } else {
         int vx = this.plan.forward().getStepX();
         int vz = this.plan.forward().getStepZ();
         List<MetroPlan.Stop> stops = this.plan.request().stops();
         BlockPos a = stops.get(0).surface();

         for (int i = 1; i < stops.size(); i++) {
            BlockPos b = stops.get(i).surface();
            int n = (pos.getX() - a.getX()) * vx + (pos.getZ() - a.getZ()) * vz;
            if (n <= 0) {
               return a.getY();
            }

            int d = (b.getX() - a.getX()) * vx + (b.getZ() - a.getZ()) * vz;
            if (n < d) {
               return a.getY() + (int)Math.round((double)n * (b.getY() - a.getY()) / d);
            }

            a = b;
         }

         return a.getY();
      }
   }

   private boolean pendingBed(BlockPos p, BlockState state) {
      return this.plan.request().mode() == MetroPlan.Mode.LINK
         && this.work.bedCells().contains(p)
         && this.work.blocks().get(p).isAir()
         && state.is((Block)RoadCollisionBlocks.SHAPED.get())
         && this.world.getBlockEntity(p) instanceof RoadCollisionBlocks.Cell;
   }

   static MetroSurvey.Conflict wrongBed(BlockPos p) {
      MetroSurvey.Conflict hit = new MetroSurvey.Conflict(p, "已有交通设施，碰撞形状与拟建路基不符");
      hit.source = "区间";
      hit.object = "splineroads:deck_shape";
      return hit;
   }

   private void inspect(BlockPos p, BlockState s) {
      if (!s.getFluidState().isEmpty()) {
         throw new MetroSurvey.Conflict(p, "开挖范围有流体，请先止水");
      } else if (RoadCollisionBlocks.isDeck(s)
         || RailSelection.preserve(s.getBlock())
         || s.getBlock() instanceof ParkingFloor
         || HandPaving.isStop(s)
         || BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals("mtr")) {
         throw new MetroSurvey.Conflict(p, "已有交通设施");
      } else if (s.hasBlockEntity()) {
         throw new MetroSurvey.Conflict(p, "已有方块实体或容器");
      } else if (s.getDestroySpeed(this.world, p) < 0.0F) {
         throw new MetroSurvey.Conflict(p, "不可开挖的支撑");
      } else if (!this.plants.removable(p, s)) {
         int grade = this.grade(p);
         if (!s.isCollisionShapeFullBlock(this.world, p)) {
            if (p.getY() != grade - 1
               || !(s.getBlock() instanceof SlabBlock) && !(s.getBlock() instanceof StairBlock)
               || !this.world.getBlockState(p.below()).isFaceSturdy(this.world, p.below(), Direction.UP)) {
               throw new MetroSurvey.Conflict(p, "净空内有现存构件");
            }
         } else if (!s.isSignalSource() && !(s.getBlock() instanceof EntityBlock) && !(s.getBlock() instanceof BaseRailBlock)) {
            if (p.getY() < grade) {
               if (!this.world.getBlockState(p.below()).isFaceSturdy(this.world, p.below(), Direction.UP)
                  && !this.pendingBed(p.below(), this.world.getBlockState(p.below()))) {
                  throw new MetroSurvey.Conflict(p, "下方已有空腔或结构，请检查开挖标高");
               }
            } else {
               int count = 0;

               for (Direction dir : Plane.HORIZONTAL) {
                  BlockPos q = p.relative(dir);
                  if (this.world.getBlockState(q).isCollisionShapeFullBlock(this.world, q)) {
                     count++;
                  }
               }

               if (count < 3 || !this.world.getBlockState(p.below()).isFaceSturdy(this.world, p.below(), Direction.UP)) {
                  throw new MetroSurvey.Conflict(p, "地面上已有建筑或设施");
               }
            }
         } else {
            throw new MetroSurvey.Conflict(p, "已有设备或轨道");
         }
      }
   }

   static void permission(ServerPlayer player, BlockPos p) {
      ServerLevel w = player.serverLevel();
      if (!w.hasChunkAt(p) || w.isOutsideBuildHeight(p) || !w.getWorldBorder().isWithinBounds(p) || !w.mayInteract(player, p)) {
         throw new MetroSurvey.Conflict(p, "超出可施工范围或缺少权限");
      }
   }

   static void clear(ServerLevel w, SpatialRoads spatial, BlockPos p, List<ParkingJobs.Site> parking, StreetDecorStore decor) {
      clear(w, spatial, p, parking, decor, null);
   }

   static void clear(ServerLevel w, SpatialRoads spatial, BlockPos p, List<ParkingJobs.Site> parking, StreetDecorStore decor, MetroSeats seats) {
      if (ForceBuild.enabled()) return;
      for (ParkingJobs.Site site : parking) {
         ParkingLayout.Bounds b = site.bounds();
         if (p.getY() >= site.y()
            && p.getY() <= site.y() + 3
            && p.getX() >= b.x()
            && p.getX() < b.x() + b.width()
            && p.getZ() >= b.z()
            && p.getZ() < b.z() + b.depth()) {
            throw new MetroSurvey.Conflict(p, "已有停车场");
         }
      }

      if (spatial.in(ChunkPos.asLong(p)).isEmpty()
         || spatial.collisionShapes(w, new AABB(p).deflate(0.001)).isEmpty()
         || seats != null && seats.allowed(w, spatial, p)) {
         if (!decor.objects().isEmpty() && decor.overlaps(new AABB(p).deflate(0.001))) {
            throw new MetroSurvey.Conflict(p, "已有道路设施");
         }
      } else {
         throw new MetroSurvey.Conflict(p, "与已有道路相交");
      }
   }

   private MetroSurvey.Conflict locate(MetroSurvey.Conflict hit) {
      BlockPos p = hit.pos;
      List<MetroPlan.Stop> stops = this.plan.request().stops();
      MetroWorks.Flight flight = this.work.stairAt(p);
      if (flight != null) {
         hit.entry(stops.indexOf(flight.stop()), flight.number(), "楼梯");
      } else if (this.plan.request().mode() == MetroPlan.Mode.LINK) {
         hit.source = "区间";
      } else {
         int line = 0;
         List<List<BlockPos>> routes = MetroWorks.connections(this.plan);

         for (int i = 0; i < stops.size(); i++) {
            MetroPlan.Stop s = stops.get(i);
            BlockPos d = p.subtract(s.surface());
            int u = Math.abs(d.get(this.plan.forward().getAxis()));
            int v = Math.abs(d.get(this.plan.forward().getClockWise().getAxis()));
            boolean atHall = p.getY() >= s.hallY() - 1 && p.getY() <= s.hallY() + 5;
            if (atHall && u <= 11 && v <= s.halfWidth() + 1) {
               hit.station = i;
               hit.source = "站厅";
               break;
            }

            if (u <= s.length() / 2 + 2 && v <= s.halfWidth()) {
               hit.station = i;
               hit.source = p.getY() < s.y() - 3 ? "支承" : "站台层";
               break;
            }

            if (this.plan.request().mode() == MetroPlan.Mode.EXTEND) {
               hit.source = "换乘连廊";
               break;
            }

            int count = s.exits().isEmpty() ? 2 : s.exits().size();
            if (atHall) {
               for (int j = 0; j < count && line + j < routes.size(); j++) {
                  List<BlockPos> route = routes.get(line + j);

                  for (int k = 1; k < route.size(); k++) {
                     BlockPos a = route.get(k - 1);
                     BlockPos b = route.get(k);
                     if (a.getY() == s.hallY()
                        && b.getY() == s.hallY()
                        && p.getX() >= Math.min(a.getX(), b.getX()) - 2
                        && p.getX() <= Math.max(a.getX(), b.getX()) + 2
                        && p.getZ() >= Math.min(a.getZ(), b.getZ()) - 2
                        && p.getZ() <= Math.max(a.getZ(), b.getZ()) + 2) {
                        hit.entry(i, j, "通道");
                        return hit;
                     }
                  }
               }
            }

            line += count;
         }
      }

      return hit;
   }

   boolean advance(ServerPlayer player) {
      try {
         return this.scan(player);
      } catch (MetroSurvey.Conflict var3) {
         throw this.locate(var3);
      }
   }

   private boolean scan(ServerPlayer player) {
      long until = System.nanoTime() + 4000000L;
      boolean forced = ForceBuild.enabled();

      while (this.cursor.hasNext()) {
         Entry<BlockPos, BlockState> cell = this.cursor.next();
         BlockPos p = cell.getKey();
         permission(player, p);
         if (!forced && this.roadBlocks.containsKey(p)) {
            throw new MetroSurvey.Conflict(p, "已有道路挖填记录");
         }

         if (!cell.getValue().isAir()) {
            this.street.guard(p, this.plan.request().mode() == MetroPlan.Mode.LINK);
         }

         clear(this.world, this.store.spatial, p, this.parking, this.decor, this.seats);
         TerrainEdits.State old = TerrainEdits.State.raw(this.world, p);
         // Existing native nodes belong to another graph. Overlap may pass
         // through that space without erasing a node or its block entity.
         if (forced && !old.block().isAir() && RailSelection.preserve(old.block().getBlock())) {
            this.volume.add(new TerrainEdits.Delta(p, old, old));
         } else if (this.ports.containsKey(p)) {
            BlockState expected = this.ports.get(p);
            if (!reservedDoor(expected) || !forced && (!old.block().equals(expected) || old.data() != null)) {
               throw new MetroSurvey.Conflict(p, "原站预留通道已使用或门体已改动，请选择另一侧或其他站台组");
            }

            this.volume.add(new TerrainEdits.Delta(p, old, TerrainEdits.AIR));
            if (!old.block().isAir()) this.cuts++;
         } else {
            if (!forced && this.plan.request().mode() == MetroPlan.Mode.EXTEND) {
               for (MetroPlan.Site site : this.plan.request().sites()) {
                  if (room(site, p)) {
                     throw new MetroSurvey.Conflict(p, "与既有 " + site.stop().one() + " / " + site.stop().two() + " 站台组重叠，请调整高差或位置");
                  }
               }
            }

            if (this.pendingBed(p, old.block())) {
               this.volume.add(new TerrainEdits.Delta(p, old, TerrainEdits.AIR));
            } else {
               if (!forced && !old.block().isAir()) {
                  try {
                     this.inspect(p, old.block());
                  } catch (MetroSurvey.Conflict var9) {
                     var9.object = BuiltInRegistries.BLOCK.getKey(old.block().getBlock()).toString();
                     throw var9;
                  }
               }

               TerrainEdits.State next = new TerrainEdits.State(cell.getValue(), cell.getValue().hasBlockEntity() ? this.work.signs().get(p) : null);
               this.volume.add(new TerrainEdits.Delta(p, old, next));
               if (!old.equals(next)) {
                  if (!old.block().isAir()) {
                     this.cuts++;
                  }

                  if (!next.block().isAir()) {
                     this.placed++;
                  }
               }

               if ((this.volume.size() & 127) == 0 && System.nanoTime() >= until) {
                  return false;
               }
            }
         }
      }

      return true;
   }

   MetroPage finish(UUID id) {
      return MetroPage.create(id, this.plan, this.volume);
   }

   static final class Conflict extends IllegalArgumentException {
      final BlockPos pos;
      final String reason;
      private int station = -1;
      private int exit = -1;
      private String source = "";
      private String object = "";

      Conflict(BlockPos pos, String why) {
         super(why + " · " + pos.toShortString());
         this.pos = pos;
         this.reason = why;
      }

      Conflict(BlockPos pos, String why, int station, int exit) {
         this(pos, why);
         this.entry(station, exit, "楼梯");
      }

      private void entry(int stop, int n, String kind) {
         this.station = stop;
         this.exit = n;
         this.source = (n < 26 ? String.valueOf((char)(65 + n)) : Integer.toString(n + 1)) + " 口" + kind;
      }

      void write(CompoundTag t) {
         t.putLong("MetroConflict", this.pos.asLong());
         t.put("ConflictAt", GraphStorage.point(new Point3(this.pos.getX() + 0.5, this.pos.getY() + 0.5, this.pos.getZ() + 0.5)));
         t.putInt("MetroStation", this.station);
         t.putInt("MetroExit", this.exit);
         String what = this.object.isEmpty() ? this.reason.split("[，·]", 2)[0] : this.object;
         t.putString("MetroLabel", this.source.isEmpty() ? what : this.source + " × " + what);
         String caption = (this.source.isEmpty() ? "" : this.source + " · ") + (this.object.isEmpty() ? "" : this.object + " · ");
         if (!caption.isEmpty()) {
            t.putString("Text", caption + this.getMessage());
         }
      }
   }
}
