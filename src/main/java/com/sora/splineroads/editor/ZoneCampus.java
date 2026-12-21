package com.sora.splineroads.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class ZoneCampus {
   private ZoneCampus() {
   }

   public static String label(StreetZone.Lot lot) {
      if (lot.wings().isEmpty()) {
         return ZoneBuildings.family(lot);
      } else {
         boolean pair = lot.wings().size() == 2;
         boolean inward = lot.wings().get(0).facing() != lot.facing();

         return switch (lot.use()) {
            case APARTMENT -> inward ? "里巷花园小区" : (pair ? "三栋花园小区" : "双楼庭院住宅");
            case OFFICE -> inward ? "中央步廊园区" : (pair ? "总部办公园区" : "双楼办公园区");
            case FACTORY -> inward ? "双侧装卸园区" : (pair ? "仓储配送园区" : "厂库联合院");
            default -> ZoneBuildings.family(lot);
         };
      }
   }

   public static StreetZone.Lot extend(StreetZone.Lot primary, Predicate<BlockPos> clear) {
      if (primary.angle() == 0 && primary.wings().isEmpty() && primary.path().size() >= 2) {
         if (primary.use() != StreetZone.Use.APARTMENT && primary.use() != StreetZone.Use.OFFICE && primary.use() != StreetZone.Use.FACTORY) {
            return primary;
         } else {
            for (BlockPos p : primary.path()) {
               if (p.getY() != primary.door().getY() - 1) {
                  return primary;
               }
            }

            Random random = new Random(1843770141L * primary.seed() + primary.variant());
            boolean left = random.nextBoolean();

            for (int count = primary.width() >= 13 && random.nextInt(3) != 0 ? 2 : 1; count > 0; count--) {
               for (int i = 0; i < 2; i++) {
                  StreetZone.Lot site = fit(primary, clear, i == 0 ? left : !left, count == 2);
                  if (site != null) {
                     return site;
                  }
               }
            }

            return primary;
         }
      } else {
         return primary;
      }
   }

   private static boolean pave(StreetZone.Lot lot, Predicate<BlockPos> clear, Set<BlockPos> path, int x0, int x1, int z0, int z1) {
      for (int x = x0; x < x1; x++) {
         for (int z = z0; z < z1; z++) {
            BlockPos p = lot.pos(x, -1, z);
            if (path.add(p) && !clear.test(p)) {
               return false;
            }
         }
      }

      return true;
   }

   private static StreetZone.Lot fit(StreetZone.Lot main, Predicate<BlockPos> clear, boolean left, boolean pair) {
      Random random = new Random(1104108153L * main.seed() + main.variant());
      int w = main.width();
      int d = main.depth();
      int lane = main.use() == StreetZone.Use.FACTORY ? 4 : 2;
      int extra = pair ? Math.max(lane, Math.min(8, 23 - w)) : lane;
      int x0 = left ? -extra : 0;
      int span = w + extra;

      int court = Math.min(31 - d, switch (main.use()) {
         case OFFICE -> 8;
         case FACTORY -> 9;
         default -> 7;
      });
      int rear = d + court;
      int run = Math.min(40 - rear, Math.max(29 - rear, 9 + random.nextInt(4)));
      LinkedHashSet<BlockPos> path = new LinkedHashSet<>(main.path());
      if (pave(main, clear, path, left ? -lane : w, left ? 0 : w + lane, 0, d)
         && pave(main, clear, path, left ? -lane : w / 2, left ? w / 2 + 1 : w + lane, -2, 0)
         && pave(main, clear, path, x0, x0 + span, d, rear)) {
         ArrayList<StreetZone.Lot> wings = new ArrayList<>();
         if (pair) {
            int alley = Math.min(5, span - 18);
            int a = (span - alley) / 2;
            int b = span - alley - a;
            int split = x0 + a;
            if (!pave(main, clear, path, split, split + alley, rear, rear + run)) {
               return null;
            }

            if (random.nextBoolean()) {
               wing(main, wings, random, split - 1, rear + run / 2, run, a, main.facing().getClockWise());
               wing(main, wings, random, split + alley, rear + (run - 1) / 2, run, b, main.facing().getCounterClockWise());
            } else {
               wing(main, wings, random, x0 + a / 2, rear, a, run, main.facing());
               wing(main, wings, random, split + alley + b / 2, rear, b, run, main.facing());
            }
         } else {
            int width = Math.min(w, 10 + random.nextInt(4));
            wing(main, wings, random, left ? w - width + width / 2 : width / 2, rear, width, run, main.facing());
         }

         HashSet<BlockPos> used = new HashSet<>(path);

         for (BlockPos floor : main.footprint()) {
            if (!used.add(floor)) {
               return null;
            }
         }

         for (StreetZone.Lot wing : wings) {
            if (!path.contains(wing.door().relative(wing.facing()).below())) {
               return null;
            }

            for (BlockPos floorx : wing.footprint()) {
               if (!used.add(floorx) || !clear.test(floorx)) {
                  return null;
               }
            }
         }

         BlockPos kerb = main.path().get(main.path().size() - 1);
         path.remove(kerb);
         path.add(kerb);
         return new StreetZone.Lot(
            main.use(),
            main.variant(),
            main.seed(),
            w,
            d,
            main.floors(),
            main.door(),
            main.facing(),
            List.copyOf(path),
            main.station(),
            main.side(),
            0,
            wings,
            main.path().size()
         );
      } else {
         return null;
      }
   }

   private static void wing(StreetZone.Lot main, List<StreetZone.Lot> wings, Random random, int u, int v, int w, int d, Direction facing) {
      int[] var10000;
      if (ZoneBuildings.newDesign(main.use(), main.variant())) {
         var10000 = new int[]{16, 17, 18, 19};
      } else {
         switch (main.use()) {
            case APARTMENT:
               var10000 = new int[]{0, 6, 7, 8, 9};
               break;
            case FACTORY:
               var10000 = new int[]{0, 4, 6, 7, 8, 11};
               break;
            default:
               var10000 = new int[]{2, 3, 7, 9};
         }
      }

      int[] variants = var10000;
      int pick = random.nextInt(variants.length);

      while (variants[pick] == main.variant() || !wings.isEmpty() && variants[pick] == wings.get(0).variant()) {
         pick = (pick + 1) % variants.length;
      }

      int height = main.use() == StreetZone.Use.FACTORY ? 1 : 3 + random.nextInt(3);
      if (!wings.isEmpty() && height > 1 && height == wings.get(0).floors()) {
         height = height == 5 ? 3 : height + 1;
      }

      wings.add(
         new StreetZone.Lot(main.use(), variants[pick], random.nextInt(), w, d, height, main.pos(u, 0, v), facing, List.of(), main.station(), main.side())
      );
   }

   public static void decorate(StreetZone.Lot lot, Map<BlockPos, BlockState> blocks) {
      if (!lot.wings().isEmpty()) {
         int width = lot.width();
         int depth = lot.depth();
         Direction right = lot.facing().getClockWise();
         int lo = 0;
         int hi = width - 1;

         for (BlockPos p : lot.path()) {
            int dx = p.getX() - lot.door().getX();
            int dz = p.getZ() - lot.door().getZ();
            if (dx * lot.facing().getStepX() + dz * lot.facing().getStepZ() == -depth) {
               int x = width / 2 + dx * right.getStepX() + dz * right.getStepZ();
               lo = Math.min(lo, x);
               hi = Math.max(hi, x);
            }
         }

         int mid = (lo + hi) / 2;

         for (int i = lot.apronSize() - 1; i < lot.path().size() - 1; i++) {
            BlockPos px = lot.path().get(i);
            int dx = px.getX() - lot.door().getX();
            int dz = px.getZ() - lot.door().getZ();
            int u = width / 2 + dx * right.getStepX() + dz * right.getStepZ();
            int v = -dx * lot.facing().getStepX() - dz * lot.facing().getStepZ();
            int z = v - depth;
            int x = Math.abs(u - mid);
            int edge = Math.min(u - lo, hi - u);
            Block floor;
            if (lot.use() == StreetZone.Use.FACTORY) {
               boolean stripe = z < 0 ? u == -4 || u == width + 3 : z == 1 || z == 6;
               floor = stripe ? Blocks.YELLOW_CONCRETE : Blocks.GRAY_CONCRETE;
               if (z >= 2 && z <= 5 && (u - lo) % 4 == 1) {
                  floor = Blocks.WHITE_CONCRETE;
               }

               if (edge == 2 && z >= 2 && z <= 5) {
                  floor = z % 2 == 0 ? Blocks.BLACK_CONCRETE : Blocks.YELLOW_CONCRETE;
                  if (z == 3 || z == 4) {
                     blocks.put(px.above(), Blocks.STRIPPED_SPRUCE_WOOD.defaultBlockState());
                     if (z == 4) {
                        blocks.put(px.above(2), Blocks.BIRCH_PLANKS.defaultBlockState());
                     }
                  }
               }
            } else if (lot.use() == StreetZone.Use.APARTMENT) {
               floor = z != 0 && z != 6 && x != 1 ? Blocks.SMOOTH_STONE : Blocks.BRICKS;
               if (z >= 2 && z <= 4) {
                  if (edge == 2 || edge == 3) {
                     blocks.put(px.above(), Blocks.MOSS_BLOCK.defaultBlockState());
                     blocks.put(px.above(2), (z == 3 ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA).defaultBlockState());
                  } else if (edge == 4) {
                     blocks.put(px.above(), Blocks.SPRUCE_SLAB.defaultBlockState());
                  }
               }

               if (z == 1 && edge == 2 || v >= 0 && z < 0 && v % 5 == 2) {
                  floor = Blocks.SEA_LANTERN;
               }
            } else {
               floor = x % 4 != 0 && z != 1 && z != 6 ? Blocks.SMOOTH_QUARTZ : Blocks.POLISHED_ANDESITE;
               if (z >= 2 && z <= 5 && x <= 2) {
                  boolean rim = x == 2 || z == 2 || z == 5;
                  floor = rim ? Blocks.POLISHED_ANDESITE : Blocks.SEA_LANTERN;
                  blocks.put(px.above(), (rim ? Blocks.SMOOTH_QUARTZ_SLAB : Blocks.CYAN_STAINED_GLASS).defaultBlockState());
                  if (x == 0 && !rim) {
                     blocks.put(px.above(2), Blocks.QUARTZ_PILLAR.defaultBlockState());
                     blocks.put(px.above(3), (z == 3 ? Blocks.SEA_LANTERN : Blocks.CYAN_STAINED_GLASS).defaultBlockState());
                  }
               }
            }

            blocks.put(px, floor.defaultBlockState());
         }

         if (lot.adjusted()) {
            ZoneMove.pave(lot, blocks);
         }
      }
   }
}
