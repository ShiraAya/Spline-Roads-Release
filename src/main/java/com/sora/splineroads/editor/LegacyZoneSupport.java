package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import com.sora.splineroads.editor.SpatialRoads.Geometry;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.Footprint.Triangle;
import com.sora.splineroads.graph.RoadEnvelope.Deck;
import com.sora.splineroads.graph.RoadFixtures.Part;
import com.sora.splineroads.graph.RoadFixtures.Surface;
import com.sora.splineroads.graph.StreetLights.Site;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Direction.Plane;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

/** Read-only support verification of pre-Beta.4 history (old ground hash). */
final class LegacyZoneSupport {
   private static final double EPS = 1.0E-6;

   private LegacyZoneSupport() {
   }

   static StreetZone.Lot inspect(ServerLevel level, StreetZone.Lot lot, Map<BlockPos, BlockState> edits, Set<BlockPos> keep) {
      return inspect(level, lot, edits, keep, null);
   }

   static StreetZone.Lot inspect(ServerLevel level, StreetZone.Lot lot, Map<BlockPos, BlockState> edits, Set<BlockPos> keep, Map<BlockPos, BlockState> template) {
      boolean farm = ZoneFarm.isFarm(lot);
      ArrayList<BlockPos> cells = new ArrayList<>();
      int[] ends = new int[1 + lot.wings().size()];
      int index = 0;

      for (StreetZone.Lot member : lot.members()) {
         cells.addAll(member.footprint());
         ends[index++] = cells.size();
      }

      int shell = cells.size();
      cells.addAll(lot.path());
      int datum = lot.door().getY() - lot.lift();
      int[] supports = new int[cells.size()];
      double[] surface = new double[cells.size()];
      boolean[] fixed = new boolean[cells.size()];
      boolean legacy = lot.ground() != 0L && lot.halfSteps().isEmpty();
      int floor = legacy ? datum : datum - 1;
      long profile = -3750763034362895579L;
      IdentityHashMap<BlockState, Integer> names = new IdentityHashMap<>();
      GraphStorage store = GraphStorage.stored(level);
      List<ParkingJobs.Site> sites = store.parking.sites();
      ZoneVegetation vegetation = new ZoneVegetation(level);

      for (int i = 0; i < cells.size(); i++) {
         BlockPos p = cells.get(i);
         if (!level.getWorldBorder().isWithinBounds(p)) {
            throw new IllegalArgumentException("超出世界边界");
         }

         if (!level.hasChunkAt(p)) {
            throw new IllegalArgumentException("区块未就绪");
         }

         MutableBlockPos probe = new MutableBlockPos(p.getX(), datum, p.getZ());
         double top = surface[i] = surface(level, store, probe, vegetation);
         if (top > datum + 1.0E-6 && !terrace(level, probe, vegetation)) {
            throw obstacle(store, probe, level.getBlockState(probe), "地面障碍");
         }

         if (top < datum - 4 - 1.0E-6) {
            throw problem("地基落差超过 4 格", probe);
         }

         int y = supports[i] = probe.getY();
         profile = (profile ^ Double.hashCode(top - datum)) * 1099511628211L;
         profile = (profile ^ y - datum) * 1099511628211L;
         if (legacy) {
            floor = Math.max(floor, y + 2);
         } else {
            BlockState state = level.getBlockState(probe);
            fixed[i] = retain(level, probe, state, sites);
            if (farm && i < shell && fixed[i]) {
               throw obstacle(store, probe, state, "田区受保护设施或铺装");
            }

            if (fixed[i] && keep != null) {
               keep.add(probe.immutable());
            }

            int key = names.computeIfAbsent(state, s -> s.toString().hashCode());
            profile = (profile ^ (fixed[i] ? ~key : key)) * 1099511628211L;
            if (i < shell) {
               int feet = y + 1;
               if (fixed[i] && (!state.isFaceSturdy(level, probe, Direction.UP) || top < feet - 1.0E-6)) {
                  feet++;
               }

               floor = Math.max(floor, feet);
            }
         }
      }

      if (profile == 0L) {
         profile = 1L;
      }

      int lift = floor - datum;
      int move = lift - lot.lift();
      if (legacy) {
         if (lot.ground() != profile || lift != lot.lift()) {
            throw new IllegalArgumentException("原地面支撑已变化");
         }
      } else {
         ArrayList<BlockPos> path = new ArrayList<>();
         ArrayList<Boolean> halves = new ArrayList<>();
         walk(level, lot, datum, floor, shell, supports, surface, fixed, path, halves);
         if (lot.ground() == 0L) {
            lot = lot.placed(lift, profile, path, halves);
         } else if (lot.lift() != lift || lot.ground() != profile || !lot.path().equals(path) || !lot.halfSteps().equals(halves)) {
            throw new IllegalArgumentException("地表方块或支撑已变化，请重新预览");
         }
      }

      StreetDecorStore decor = StreetDecorStore.server(level);
      List<ParkingJobs.Site> occupied = sites.stream().filter(s -> !s.paving()).toList();
      int i = 0;
      index = 0;

      for (StreetZone.Lot member : lot.members()) {
         int end = ends[index++];
         int height = ZoneBuildings.roofHeight(member);
         HashSet<BlockPos> house = farm ? new HashSet<>(ZoneFarm.house(member).footprint()) : null;

         for (LegacyZoneSupport.Envelope envelope = farm ? null : new LegacyZoneSupport.Envelope(member, template); i < end; i++) {
            BlockPos at = cells.get(i).above(move);
            clear(level, store, decor, vegetation, occupied, at, supports[i], farm && !house.contains(at) ? 2 : height, edits, envelope);
         }
      }

      while (i < cells.size()) {
         clear(level, store, decor, vegetation, occupied, lot.path().get(i - shell), supports[i], 3, edits, null);
         i++;
      }

      return lot;
   }

   private static boolean retain(ServerLevel level, BlockPos at, BlockState s, List<ParkingJobs.Site> sites) {
      if (!s.hasBlockEntity() && s.getFluidState().isEmpty() && !(s.getDestroySpeed(level, at) < 0.0F)) {
         if (s.getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(at.below()))) {
            return true;
         } else {
            for (ParkingJobs.Site site : sites) {
               if (site.paving() && site.y() == at.getY()) {
                  Bounds b = site.bounds();
                  if (at.getX() >= b.x() && at.getX() < b.x() + b.width() && at.getZ() >= b.z() && at.getZ() < b.z() + b.depth()) {
                     return true;
                  }
               }
            }

            return false;
         }
      } else {
         return true;
      }
   }

   private static double street(ServerLevel level, BlockPos p, int datum) {
      double best = Double.NaN;

      for (Direction d : Plane.HORIZONTAL) {
         for (int y = datum - 1; y <= datum + 1; y++) {
            BlockPos q = p.relative(d).atY(y);
            if (level.hasChunkAt(q)) {
               BlockState state = level.getBlockState(q);
               if (RoadCollisionBlocks.isDeck(state)) {
                  VoxelShape shape = state.getCollisionShape(level, q);
                  if (!shape.isEmpty()) {
                     double top = y + shape.max(Axis.Y);
                     if (Math.abs(top - datum) <= 0.75 && (Double.isNaN(best) || Math.abs(top - datum) < Math.abs(best - datum))) {
                        best = top;
                     }
                  }
               }
            }
         }
      }

      return best;
   }

   static void walk(
      ServerLevel level,
      StreetZone.Lot lot,
      int datum,
      int floor,
      int start,
      int[] supports,
      double[] surface,
      boolean[] fixed,
      List<BlockPos> path,
      List<Boolean> halves
   ) {
      int n = lot.path().size();
      if (n != 0) {
         HashMap<BlockPos, Integer> cells = new HashMap<>();
         int[] goals = new int[n];
         int[] limits = new int[n];
         int[] minimum = new int[n];
         int[] unavailable = new int[n];
         Arrays.fill(unavailable, Integer.MIN_VALUE);

         for (int i = 0; i < n; i++) {
            BlockPos p = lot.path().get(i).atY(0);
            cells.put(p, i);
            int s = start + i;
            minimum[i] = 2 * supports[s] + 1;
            goals[i] = (int)Math.ceil(surface[s] * 2.0 - 1.0E-6);
            limits[i] = 2 * (datum + 2);
            if (fixed[s]) {
               if (Math.abs(goals[i] * 0.5 - surface[s]) > 1.0E-6) {
                  goals[i] = 2 * supports[s] + 3;
               }

               minimum[i] = goals[i];
               if (goals[i] == 2 * supports[s] + 1) {
                  unavailable[i] = goals[i] + 1;
               }
            }

            if (lot.link() != null) {
               if (minimum[i] > floor * 2 || fixed[s] && surface[s] != floor) {
                  throw problem("站前广场地面不平或已有设施", p);
               }

               minimum[i] = goals[i] = limits[i] = floor * 2;
            } else if (i >= lot.apronSize() - 1 && i < n - 1) {
               goals[i] = Math.max(goals[i], floor * 2);
            } else {
               double edge = street(level, p, datum);
               if (Double.isNaN(edge) && i == n - 1) {
                  edge = datum;
               }

               if (!Double.isNaN(edge)) {
                  minimum[i] = Math.max(minimum[i], (int)Math.ceil(2.0 * edge - 1.2 - 1.0E-6));
                  limits[i] = (int)Math.floor(2.0 * edge + 1.2 + 1.0E-6);
               }
            }
         }

         for (StreetZone.Lot b : lot.members()) {
            Integer i = cells.get(b.door().relative(b.facing()).atY(0));
            if (i == null) {
               throw problem("门外缺少步道", b.door());
            }

            minimum[i] = Math.max(minimum[i], 2 * floor - 1);
            limits[i] = Math.min(limits[i], 2 * floor + 1);
         }

         spread(cells, limits, unavailable, 1);

         for (int i = 0; i < n; i++) {
            goals[i] = Math.max(minimum[i], Math.min(goals[i], limits[i]));
         }

         spread(cells, goals, unavailable, -1);

         for (int i = 0; i < n; i++) {
            BlockPos px = lot.path().get(i);
            int h = goals[i];
            if (h > limits[i]) {
               throw problem("入户路高差过大", px.atY(supports[start + i]));
            }

            path.add(px.atY(Math.floorDiv(h - 1, 2)));
            halves.add((h & 1) != 0);
         }
      }
   }

   private static void spread(Map<BlockPos, Integer> cells, int[] h, int[] unavailable, int step) {
      for (int i = 0; i < h.length; i++) {
         if (h[i] == unavailable[i]) {
            h[i] -= step;
         }
      }

      ArrayDeque<BlockPos> queue = new ArrayDeque<>(cells.keySet());

      while (!queue.isEmpty()) {
         BlockPos p = queue.remove();
         int target = h[cells.get(p)] + step;

         for (Direction d : Plane.HORIZONTAL) {
            BlockPos q = p.relative(d);
            Integer j = cells.get(q);
            if (j != null && step * (h[j] - target) > 0) {
               h[j] = target == unavailable[j] ? target - step : target;
               queue.add(q);
            }
         }
      }
   }

   private static IllegalArgumentException problem(String text, BlockPos at) {
      return new IllegalArgumentException(text + " · " + at.toShortString());
   }

   private static boolean soft(ServerLevel level, BlockPos p, BlockState state, ZoneVegetation vegetation) {
      return state.is(Blocks.LIGHT)
         ? false
         : state.isAir()
            || vegetation.removable(p, state)
            || !state.hasBlockEntity() && state.getFluidState().isEmpty() && state.canBeReplaced() && state.getCollisionShape(level, p).isEmpty();
   }

   static boolean streetLamp(GraphStorage store, BlockPos pos, boolean light) {
      for (UUID id : store.spatial.in(ChunkPos.asLong(pos))) {
         Geometry road = store.spatial.get(id);
         if (road != null) {
            for (Site lamp : road.segment().edge().streetLights()) {
               for (Part part : lamp.parts()) {
                  if (light) {
                     if (part.surface() == Surface.LAMP) {
                        Point3 c = part.a().mix(part.b(), 0.5);
                        BlockPos head = BlockPos.containing(c.x(), c.y() - 0.05, c.z());
                        if (pos.equals(head) || pos.equals(head.below(4))) {
                           return true;
                        }
                     }
                  } else if (part.solid()) {
                     for (Deck face : part.collision()) {
                        double min = Math.min(face.a().y(), Math.min(face.b().y(), face.c().y())) - face.thickness();
                        double max = Math.max(face.a().y(), Math.max(face.b().y(), face.c().y()));
                        if (!(min >= pos.getY() + 1)
                           && !(max <= pos.getY())
                           && Footprint.coversCell(new Triangle(face.a(), face.b(), face.c()), pos.getX(), pos.getZ())) {
                           return true;
                        }
                     }
                  }
               }
            }
         }
      }

      return false;
   }

   private static StreetZone.Facility obstacle(GraphStorage store, BlockPos pos, BlockState state, String detail) {
      String name = state.is(Blocks.LIGHT)
         ? (streetLamp(store, pos, true) ? "SR 路灯光源" : "光源方块")
         : (RoadCollisionBlocks.isDeck(state) ? "SR 道路碰撞体" : state.getBlock().getName().getString());
      return new StreetZone.Facility(detail + " · " + name + " (" + BuiltInRegistries.BLOCK.getKey(state.getBlock()) + ")", pos);
   }

   private static double surface(ServerLevel level, GraphStorage store, MutableBlockPos probe, ZoneVegetation vegetation) {
      int bottom = Math.max(level.getMinBuildHeight(), probe.getY() - 5);

      while (probe.getY() >= bottom) {
         BlockState state = level.getBlockState(probe);
         if (!soft(level, probe, state, vegetation)) {
            if (RoadCollisionBlocks.isDeck(state)) {
               throw obstacle(store, probe, state, "占用道路");
            }

            BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(probe) : null;
            if (!(entity instanceof Container) && (entity == null || !entity.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent())) {
               VoxelShape shape = state.getCollisionShape(level, probe);
               if (shape.isEmpty()) {
                  throw obstacle(store, probe, state, state.getFluidState().isEmpty() ? "地基附着物" : "地基积液");
               }

               double top = shape.max(Axis.Y);
               if (!(top > 1.000001) && !(top <= 1.0E-6)) {
                  return probe.getY() + top;
               }

               throw obstacle(store, probe, state, "方块凸入地板");
            }

            throw obstacle(store, probe, state, "地基处有容器");
         }

         probe.move(Direction.DOWN);
      }

      throw problem("下方缺少支撑", probe);
   }

   private static boolean terrace(ServerLevel level, BlockPos p, ZoneVegetation vegetation) {
      for (int dx : new int[]{-1, 1}) {
         for (int dz : new int[]{-1, 1}) {
            if (supported(level, vegetation, p.offset(dx, 0, 0))
               && supported(level, vegetation, p.offset(0, 0, dz))
               && supported(level, vegetation, p.offset(dx, 0, dz))) {
               return true;
            }
         }
      }

      return false;
   }

   private static boolean supported(ServerLevel level, ZoneVegetation vegetation, BlockPos p) {
      if (!level.hasChunkAt(p)) {
         return false;
      } else {
         BlockState state = level.getBlockState(p);
         return !vegetation.removable(p, state) && !state.getCollisionShape(level, p).isEmpty();
      }
   }

   private static void clear(
      ServerLevel level,
      GraphStorage store,
      StreetDecorStore decor,
      ZoneVegetation vegetation,
      List<ParkingJobs.Site> occupied,
      BlockPos floor,
      int support,
      int height,
      Map<BlockPos, BlockState> edits,
      LegacyZoneSupport.Envelope envelope
   ) {
      int y = floor.getY();
      int x = floor.getX();
      int z = floor.getZ();
      int top = y + height;
      if (!level.isOutsideBuildHeight(floor) && top < level.getMaxBuildHeight()) {
         top = vegetation.clearanceTop(floor, support + 1, top, level.getMaxBuildHeight());

         for (ParkingJobs.Site site : occupied) {
            Bounds b = site.bounds();
            if (site.y() >= support && site.y() <= top && x >= b.x() && x < b.x() + b.width() && z >= b.z() && z < b.z() + b.depth()) {
               throw new StreetZone.Facility("与既有 SR 车位重叠", floor.atY(site.y()));
            }
         }

         AABB bounds = new AABB(x, support, z, x + 1, top + 1, z + 1).deflate(0.001);
         if (!decor.objects().isEmpty() && decor.overlaps(bounds)) {
            for (StreetDecor item : decor.objects()) {
               if (item.bounds().intersects(bounds)) {
                  BlockPos at = floor.atY((int)Math.floor(Math.max(bounds.minY, item.bounds().minY)));
                  throw new StreetZone.Facility("与道路设施重叠 · " + item.label(), at);
               }
            }
         }

         List<VoxelShape> contacts = store.spatial.collisionShapes(level, bounds);
         if (!contacts.isEmpty()) {
            BlockPos at = floor.atY((int)Math.floor(Math.max(bounds.minY, contacts.get(0).min(Axis.Y))));
            throw new StreetZone.Facility(streetLamp(store, at, false) ? "与 SR 路灯重叠" : "与 SR 道路或附属结构重叠", at);
         } else {
            MutableBlockPos probe = new MutableBlockPos();

            for (int h = support + 1; h <= top; h++) {
               BlockState state = level.getBlockState(probe.set(x, h, z));
               if (!soft(level, probe, state, vegetation)) {
                  if (envelope == null || state.hasBlockEntity() || !RoadCollisionBlocks.isDeck(state) || !envelope.above(level, floor, height, h)) {
                     throw obstacle(store, probe, state, !state.getFluidState().isEmpty() ? "净空积液" : "净空障碍");
                  }
               } else if (edits != null) {
                  if (h < y) {
                     edits.put(probe.immutable(), Blocks.STONE_BRICKS.defaultBlockState());
                  } else if (h > y && !state.isAir()) {
                     edits.put(probe.immutable(), Blocks.AIR.defaultBlockState());
                  }
               }
            }
         }
      } else {
         throw problem("超出建造高度", floor);
      }
   }

   private static final class Envelope {
      final StreetZone.Lot member;
      Map<BlockPos, BlockState> blocks;

      Envelope(StreetZone.Lot member, Map<BlockPos, BlockState> template) {
         this.member = member;
         this.blocks = template;
      }

      boolean above(ServerLevel level, BlockPos floor, int height, int h) {
         int base = floor.getY();
         if (h <= base + 1) {
            return false;
         } else {
            if (this.blocks == null) {
               this.blocks = ZoneBuildings.memberBlocks(this.member);
            }

            for (int y = base + height; y > base; y--) {
               BlockPos p = floor.atY(y);
               BlockState state = this.blocks.get(p);
               if (state != null) {
                  if (h <= y) {
                     return false;
                  }

                  return h > y + 2 || y == base + 1 && state.isCollisionShapeFullBlock(level, p);
               }
            }

            return h > base + 3;
         }
      }
   }
}
