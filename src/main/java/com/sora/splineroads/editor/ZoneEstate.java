package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;

import com.sora.splineroads.graph.Footprint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class ZoneEstate {
   public static final int GATE_RADIUS = 5;
   private static final int PARK_DEPTH = 12;

   private ZoneEstate() {
   }

   private static int pattern(int seed) {
      return Math.floorMod(seed ^ seed >>> 16, 3);
   }

   public static String label(StreetZone.Lot lot) {
      int i = pattern(lot.seed());

      return switch (lot.use()) {
         case APARTMENT -> i == 0 ? "林荫花园小区" : (i == 1 ? "合院住宅小区" : "错庭住宅小区");
         case OFFICE -> i == 0 ? "中轴办公园区" : (i == 1 ? "共享庭院办公园" : "花园办公园区");
         case FACTORY -> i == 0 ? "厂库生产园区" : (i == 1 ? "对列装卸园区" : "分区物流园");
         default -> ZoneBuildings.family(lot);
      };
   }

   private static int[] axes(int width) {
      int wings = width / 126;
      int[] axes = new int[2 * wings + 1];

      for (int i = -wings; i <= wings; i++) {
         axes[i + wings] = width / 2 + (int)Math.round((double)i * width / axes.length);
      }

      return axes;
   }

   private static BlockPos at(StreetZone.Lot lot, int x, int z) {
      StreetZone.Estate site = lot.estate();
      int fx = lot.facing().getStepX();
      int fz = lot.facing().getStepZ();
      int u = x - site.width() / 2;
      return site.gate().offset(-fz * u - fx * z, 0, fx * u - fz * z);
   }

   public static List<ZoneEstate.Drive> drives(StreetZone.Lot lot) {
      StreetZone.Estate site = lot.estate();
      if (site == null) {
         return List.of();
      } else {
         int[] axes = axes(site.width());
         ArrayList<ZoneEstate.Drive> list = new ArrayList<>(axes.length);

         for (int i = 0; i < axes.length; i++) {
            int x = axes[(i + axes.length / 2) % axes.length];
            list.add(new ZoneEstate.Drive(at(lot, x, 0), at(lot, x, site.depth() - 12 - 3)));
         }

         return List.copyOf(list);
      }
   }

   public static List<ParkingLayout> parking(StreetZone.Lot lot) {
      StreetZone.Estate site = lot.estate();
      if (site == null) {
         return List.of();
      } else {
         int d = site.depth();
         BlockPos a = at(lot, 2, d - 12 - 2);
         BlockPos b = at(lot, site.width() - 3, d - 3);
         ParkingLayout.Direction direction = lot.facing().getStepX() == 0 ? ParkingLayout.Direction.X : ParkingLayout.Direction.Z;
         return List.of(ParkingLayout.plan(a.getX(), a.getZ(), b.getX(), b.getZ(), new ParkingLayout.Size(5, 3, 5), direction));
      }
   }

   public static StreetZone.Lot plan(StreetZone.Lot anchor, int width, int depth, Predicate<BlockPos> clear) {
      return plan(anchor, width, depth, clear, null);
   }

   public static StreetZone.Lot plan(StreetZone.Lot anchor, int width, int depth, Predicate<BlockPos> clear, Set<Footprint.Cell> street) {
      return plan(anchor, width, depth, clear, street, ZonePresets.ALL);
   }

   static StreetZone.Lot plan(StreetZone.Lot anchor, int width, int depth, Predicate<BlockPos> clear, Set<Footprint.Cell> street, ZonePresets presets) {
      if (anchor.angle() == 0
         && width >= 34
         && depth >= 36
         && !anchor.path().isEmpty()
         && (anchor.use() == StreetZone.Use.APARTMENT || anchor.use() == StreetZone.Use.FACTORY || anchor.use() == StreetZone.Use.OFFICE)) {
         ZoneEstate.Site site = new ZoneEstate.Site(anchor, width, depth);
         ArrayList<StreetZone.Lot> parts = new ArrayList<>();

         for (ZoneEstate.Band line : site.lines) {
            for (ZoneEstate.Band b : site.banks) {
               parts.add(site.building(anchor, b, line, presets));
            }
         }

         ArrayList<BlockPos> walk = new ArrayList<>();
         BlockPos kerb = anchor.path().get(anchor.path().size() - 1);
         int approach = anchor.path().size();
         if (street == null) {
            walk.addAll(anchor.path().subList(0, approach - 1));
         } else {
            int reach = width + anchor.door().distManhattan(kerb) * 2 + 2;
            long extra = 0L;
            long remaining = Runtime.getRuntime().maxMemory() - (long)width * depth * (600L + 260L * anchor.floors());

            for (int x = 0; x < width; x++) {
               int z;
               for (z = -1; z >= -reach; z--) {
                  BlockPos p = anchor.pos(x, -1, z);
                  if (street.contains(new Footprint.Cell(p.getX(), p.getZ())) || !clear.test(p)) {
                     break;
                  }
               }

               site.edge[x] = z < -reach ? 0 : z + 1;
               extra -= site.edge[x];
               if (extra * 600L > remaining) {
                  return null;
               }

               if (Math.abs(site.offset[x]) <= 3) {
                  BlockPos p = anchor.pos(x, -1, site.edge[x] - 1);
                  if (!street.contains(new Footprint.Cell(p.getX(), p.getZ()))) {
                     return null;
                  }
               }
            }

            kerb = anchor.pos(site.c, -1, site.edge[site.c]);
            approach = 1;

            for (int x = 0; x < width; x++) {
               for (int zx = site.edge[x]; zx < 0; zx++) {
                  if (x != site.c || zx != site.edge[x]) {
                     walk.add(anchor.pos(x, -1, zx));
                  }
               }
            }
         }

         for (int zxx = 0; zxx < depth; zxx++) {
            for (int x = 0; x < width; x++) {
               BlockPos p = anchor.pos(x, -1, zxx);
               if (!clear.test(p)) {
                  return null;
               }

               if (!site.occupied(x, zxx) && !p.equals(kerb)) {
                  walk.add(p);
               }
            }
         }

         walk.add(kerb);
         StreetZone.Lot first = parts.remove(0);
         return new StreetZone.Lot(
               first.use(),
               first.variant(),
               first.seed(),
               first.width(),
               first.depth(),
               first.floors(),
               first.door(),
               first.facing(),
               walk,
               first.station(),
               first.side(),
               0,
               parts,
               approach
            )
            .withEstate(anchor.door(), width, depth);
      } else {
         return null;
      }
   }

   private static ZoneEstate.Site frame(StreetZone.Lot lot) {
      StreetZone.Estate estate = lot.estate();
      ZoneEstate.Site site = new ZoneEstate.Site(lot, estate.width(), estate.depth());
      BlockPos origin = estate.gate();
      int fx = lot.facing().getStepX();
      int fz = lot.facing().getStepZ();

      for (int i = lot.apronSize() - 1; i < lot.path().size() && (i != lot.path().size() - 1 || lot.apronSize() <= 1); i++) {
         BlockPos p = lot.path().get(i);
         int dx = p.getX() - origin.getX();
         int dz = p.getZ() - origin.getZ();
         int x = site.c - fz * dx + fx * dz;
         int z = -fx * dx - fz * dz;
         if (z < 0 && x >= 0 && x < site.w) {
            site.edge[x] = Math.min(site.edge[x], z);
         }
      }

      return site;
   }

   static StreetZone.Lot inset(StreetZone.Lot raw, StreetZone.Lot graded, Set<BlockPos> added) {
      if (!added.isEmpty() && raw.apronSize() == 1) {
         ZoneEstate.Site site = frame(raw);
         int[] edge = (int[])site.edge.clone();
         BlockPos gate = raw.estate().gate();
         int fx = raw.facing().getStepX();
         int fz = raw.facing().getStepZ();
         boolean changed = false;

         for (int i = 0; i < raw.path().size() - 1; i++) {
            BlockPos p = graded.path().get(i);
            int dx = p.getX() - gate.getX();
            int dz = p.getZ() - gate.getZ();
            int x = site.c - fz * dx + fx * dz;
            int z = -fx * dx - fz * dz;
            if (z < 0 && z == edge[x] && Math.abs(site.offset[x]) > 5) {
               for (int h = Math.max(0, graded.door().getY() - p.getY()); h <= 3; h++) {
                  if (added.contains(p.above(h))) {
                     edge[x]++;
                     changed = true;
                     break;
                  }
               }
            }
         }

         if (!changed) {
            return raw;
         } else {
            ArrayList<BlockPos> path = new ArrayList<>();

            for (BlockPos p : raw.path()) {
               int dx = p.getX() - gate.getX();
               int dz = p.getZ() - gate.getZ();
               if (-fx * dx - fz * dz >= edge[site.c - fz * dx + fx * dz]) {
                  path.add(p);
               }
            }

            int dy = raw.lift();
            List<StreetZone.Lot> wings = dy == 0
               ? raw.wings()
               : raw.wings()
                  .stream()
                  .map(
                     b -> new StreetZone.Lot(
                        b.use(),
                        b.variant(),
                        b.seed(),
                        b.width(),
                        b.depth(),
                        b.floors(),
                        b.door().below(dy),
                        b.facing(),
                        List.of(),
                        b.station(),
                        b.side(),
                        b.angle(),
                        List.of(),
                        0
                     )
                  )
                  .toList();
            return new StreetZone.Lot(
                  raw.use(),
                  raw.variant(),
                  raw.seed(),
                  raw.width(),
                  raw.depth(),
                  raw.floors(),
                  raw.door().below(dy),
                  raw.facing(),
                  path,
                  raw.station(),
                  raw.side(),
                  raw.angle(),
                  wings,
                  raw.apronSize()
               )
               .withEstate(gate.below(dy), site.w, site.d)
               .adjustment(null, raw.adjusted());
         }
      } else {
         return raw;
      }
   }

   static Set<BlockPos> access(StreetZone.Lot lot, StreetZone.Lot moved, Set<BlockPos> walk) {
      ZoneEstate.Site site = frame(lot);
      BlockPos gate = lot.estate().gate();
      int fx = lot.facing().getStepX();
      int fz = lot.facing().getStepZ();
      if (moved != null && !ForceBuild.enabled()) {
         for (BlockPos p : moved.footprint()) {
            int dx = p.getX() - gate.getX();
            int dz = p.getZ() - gate.getZ();
            int x = site.c - fz * dx + fx * dz;
            int z = -fx * dx - fz * dz;
            if (x < 1 || x >= site.w - 1 || z < 5 || z >= site.d - 1) {
               throw ZoneMove.error("超出围合区或占用门岗", p);
            }

            if (z >= site.pad) {
               throw ZoneMove.error("与园区停车场重叠", p);
            }

            if (Math.abs(site.offset[x]) <= 5) {
               throw ZoneMove.error("与园区车道或人行道重叠", p);
            }
         }
      }

      LinkedHashSet<BlockPos> roots = new LinkedHashSet<>();

      for (BlockPos p : lot.path()) {
         int dxx = p.getX() - gate.getX();
         int dzx = p.getZ() - gate.getZ();
         int xx = site.c - fz * dxx + fx * dzx;
         int zx = -fx * dxx - fz * dzx;
         if (xx >= 1 && xx < site.w - 1 && zx >= 5 && zx < site.pad && Math.abs(site.offset[xx]) >= 4) {
            walk.add(p.atY(0));
            if (Math.abs(site.offset[xx]) == 5) {
               roots.add(p.atY(0));
            }
         }
      }

      return roots;
   }

   public static int[] frontage(StreetZone.Lot lot) {
      return frame(lot).edge;
   }

   public static List<BlockPos> openings(StreetZone.Lot lot) {
      if (lot.estate() == null) {
         return List.of();
      } else {
         ZoneEstate.Site site = frame(lot);
         ArrayList<BlockPos> result = new ArrayList<>();

         for (int i = 0; i < site.drive.length; i++) {
            int x = site.drive[(i + site.drive.length / 2) % site.drive.length];
            result.add(at(lot, x, site.edge[x]));
         }

         return List.copyOf(result);
      }
   }

   public static void decorate(StreetZone.Lot lot, Map<BlockPos, BlockState> blocks) {
      StreetZone.Estate estate = lot.estate();
      if (estate != null) {
         ZoneEstate.Site site = frame(lot);
         ZoneEstate.Garden garden = new ZoneEstate.Garden(site, blocks);
         BlockPos origin = estate.gate();
         int fx = lot.facing().getStepX();
         int fz = lot.facing().getStepZ();

         for (int i = lot.apronSize() - 1; i < lot.path().size() && (i != lot.path().size() - 1 || lot.apronSize() <= 1); i++) {
            BlockPos p = lot.path().get(i);
            int dx = p.getX() - origin.getX();
            int dz = p.getZ() - origin.getZ();
            int x = site.c - fz * dx + fx * dz;
            int z = -fx * dx - fz * dz;
            garden.paint(p, x, z);
         }

         if (lot.adjusted()) {
            ZoneMove.pave(lot, blocks);
         }

         EstateRoads.paintParking(lot, blocks);
      }
   }

   private record Band(int start, int end, int number) {
   }

   public record Drive(BlockPos gate, BlockPos end) {
   }

   private static final class Garden {
      final ZoneEstate.Site site;
      final Map<BlockPos, BlockState> blocks;
      final boolean factory;
      final boolean home;
      final Block trim;
      final Block stone;
      final Block glass;
      final int[] booth;
      BlockPos floor;

      Garden(ZoneEstate.Site site, Map<BlockPos, BlockState> blocks) {
         this.site = site;
         this.blocks = blocks;
         this.booth = new int[site.w];

         for (int axis : site.drive) {
            int start = axis + 5 + 2;
            int z = site.edge[start - 1];

            for (int x = start; x <= start + 4; x++) {
               z = Math.max(z, site.edge[x]);
            }

            Arrays.fill(this.booth, start, start + 4, z + 1);
         }

         this.home = site.use == StreetZone.Use.APARTMENT;
         this.factory = site.use == StreetZone.Use.FACTORY;
         this.trim = this.home ? Blocks.DARK_OAK_PLANKS : (this.factory ? Blocks.POLISHED_DEEPSLATE : Blocks.GRAY_CONCRETE);
         this.stone = this.home ? Blocks.SMOOTH_SANDSTONE : (this.factory ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_QUARTZ);
         this.glass = this.home ? Blocks.GRAY_STAINED_GLASS : (this.factory ? Blocks.LIGHT_GRAY_STAINED_GLASS : Blocks.LIGHT_BLUE_STAINED_GLASS);
      }

      void put(int h, Block b) {
         BlockState state = b.defaultBlockState();
         if (b instanceof LeavesBlock) {
            state = (BlockState)state.setValue(LeavesBlock.PERSISTENT, true);
         }

         this.blocks.put(this.floor.above(h), state);
      }

      void post(Block a, Block b, Block cap) {
         this.put(1, a);
         this.put(2, b);
         this.put(3, cap);
      }

      void paint(BlockPos p, int x, int z) {
         this.floor = p;
         int edge = Math.min(x, this.site.w - 1 - x);
         int signed = this.site.offset[x];
         int a = Math.abs(signed);
         if (edge != 0 && z != this.site.d - 1) {
            if (z <= Math.max(this.site.edge[x], Math.max(this.site.edge[x - 1], this.site.edge[x + 1])) && a > 5) {
               if (a == 6 && z == this.site.edge[x]) {
                  this.put(0, this.trim);
                  this.post(this.stone, this.factory ? Blocks.YELLOW_CONCRETE : this.stone, Blocks.SEA_LANTERN);
               } else {
                  this.boundary(x, z, edge);
               }
            } else if (z < this.site.pad) {
               if (a <= 5) {
                  if (a <= 3) {
                     this.blocks.remove(this.floor);
                  } else {
                     this.put(0, a == 4 ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE);
                  }
               } else {
                  if (z < this.site.front) {
                     this.arrival(x, z, signed, edge);
                  } else if (this.site.courts[z] != null) {
                     this.court(x, z, this.site.courts[z]);
                  } else {
                     this.put(0, this.factory ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE);
                  }
               }
            } else {
               if (z == this.site.d - 2 || edge == 1) {
                  this.put(0, Blocks.SMOOTH_STONE);
               }
            }
         } else {
            this.boundary(x, z, edge);
         }
      }

      void boundary(int x, int z, int edge) {
         this.put(0, this.trim);
         int run = edge == 0 ? z : x;
         if (run % 5 == 0 || edge == 0 && (z == this.site.edge[x] || z == this.site.d - 1)) {
            this.post(this.trim, this.stone, run % 10 == 0 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE_SLAB);
         } else {
            this.put(1, this.stone);
            this.put(2, this.home ? this.trim : this.glass);
         }
      }

      void arrival(int x, int z, int signed, int edge) {
         int a = Math.abs(signed) - 5;
         if (z >= this.site.front - 2) {
            this.put(0, Blocks.SMOOTH_STONE);
         } else {
            int v = z - this.booth[x];
            if (signed > 0 && a >= 2 && a <= 5 && v >= 0 && v <= 4) {
               this.put(0, Blocks.SMOOTH_STONE);
               if (v != 4) {
                  if (v != 0 && v != 3 && a != 2 && a != 5) {
                     if (v == 1 && a == 4) {
                        this.put(1, Blocks.OAK_SLAB);
                     }
                  } else if (v != 3 || a != 3) {
                     this.put(1, this.stone);
                     this.put(2, v != 0 && v != 3 || a != 2 && a != 5 ? this.glass : this.trim);
                  }

                  this.put(3, v == 1 && a == 3 ? Blocks.SEA_LANTERN : this.trim);
               }
            } else {
               if (a != 1 && edge != 1 && z != 0 && (z != this.site.front - 3 || signed >= 0)) {
                  if (z < 0) {
                     this.forecourt(x, z, a);
                  } else {
                     this.put(0, Blocks.MOSS_BLOCK);
                     if (z == 2 && a == 3 && signed < 0) {
                        this.post(this.trim, this.trim, Blocks.SEA_LANTERN);
                     } else if (z > 0 && a % 4 == 0 && z % 3 == 0) {
                        this.put(1, Blocks.FLOWERING_AZALEA);
                     } else if (z >= 2 && a % 8 == 6 && z == this.site.front - 4) {
                        this.put(1, Blocks.SPRUCE_SLAB);
                     }
                  }
               } else {
                  this.put(0, Blocks.SMOOTH_STONE);
               }
            }
         }
      }

      void forecourt(int x, int z, int a) {
         int margin = z - Math.max(this.site.edge[x], Math.max(this.site.edge[x - 1], this.site.edge[x + 1]));
         int u = x % 12;
         int v = -z % 12;
         if (margin > 2 && a > 2 && u > 1 && v > 1) {
            this.put(0, this.factory ? Blocks.GRAY_CONCRETE : Blocks.MOSS_BLOCK);
            if (this.factory) {
               if (margin >= 4 && a >= 5 && u >= 5 && u <= 7 && v >= 4 && v <= 7) {
                  this.put(1, v == 7 ? Blocks.STRIPPED_OAK_WOOD : Blocks.STRIPPED_SPRUCE_WOOD);
               }
            } else if (u >= 5 && u <= 7 && v >= 5 && v <= 7 && a > 6) {
               int cx = x + 6 - u;
               int cz = z + v - 6;
               if (cx >= 3 && cx < this.site.w - 3 && Math.abs(this.site.offset[cx]) >= 13) {
                  for (int j = cx - 2; j <= cx + 2; j++) {
                     if (cz - 4 <= this.site.edge[j]) {
                        return;
                     }
                  }

                  if (u == 6 && v == 6) {
                     this.put(1, Blocks.SPRUCE_PLANKS);
                     this.put(2, Blocks.SPRUCE_PLANKS);
                  }

                  this.put(3, this.home ? Blocks.FLOWERING_AZALEA_LEAVES : Blocks.AZALEA_LEAVES);
               }
            } else if (v == 3 && u >= 5 && u <= 7) {
               this.put(1, Blocks.SPRUCE_SLAB);
            } else if (u == 3 && v % 3 == 1) {
               this.put(1, Blocks.FLOWERING_AZALEA);
            }
         } else {
            this.put(0, this.factory ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE);
         }
      }

      void court(int x, int z, ZoneEstate.Band court) {
         ZoneEstate.Band b = this.site.columns[x];
         int v = z - court.start;
         int n = court.end - court.start;
         if (v >= 2 && v < n - 2 && b != null) {
            int u = x - b.start;
            int a = b.end - b.start;
            int i = u - a / 2;
            int j = v - n / 2;
            int side = Math.min(u, a - 1 - u);
            if (this.factory) {
               this.freight(u, v, n, a, side);
            } else if ((b.number + court.number + this.site.layout + (this.site.right(b) ? 1 : 0) & 1) == 0) {
               if (this.home) {
                  this.play(i, j, side, v, n);
               } else {
                  this.reflecting(i, j, side, v, n);
               }
            } else {
               this.grove(u, v, a, n, i, j);
            }
         } else {
            this.put(
               0,
               this.factory
                  ? (v == 1 && x % 4 == 0 ? Blocks.YELLOW_CONCRETE : Blocks.GRAY_CONCRETE)
                  : ((x + z) % 6 == 0 ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE)
            );
         }
      }

      void freight(int u, int v, int n, int a, int side) {
         boolean band = v == 2 || v == n - 3;
         this.put(0, band ? ((u + v) % 2 == 0 ? Blocks.YELLOW_CONCRETE : Blocks.BLACK_CONCRETE) : Blocks.GRAY_CONCRETE);
         if (!band && side >= 1) {
            if (u <= 3 && v < n - 4) {
               boolean end = v == 3 || v == n - 5;
               Block skin = this.site.layout == 1 ? Blocks.BLUE_CONCRETE : Blocks.RED_CONCRETE;
               this.post(end ? Blocks.IRON_BLOCK : skin, end ? Blocks.IRON_BLOCK : skin, skin);
            } else if (u >= a - 4 && v % 4 < 2) {
               this.put(1, Blocks.STRIPPED_SPRUCE_WOOD);
               if (v % 4 == 1) {
                  this.put(2, Blocks.BIRCH_PLANKS);
               }
            }
         }
      }

      void play(int i, int j, int side, int v, int n) {
         boolean mat = Math.abs(i) <= 3 && Math.abs(j) <= 2;
         this.put(0, mat ? (j == 0 ? Blocks.YELLOW_CONCRETE : Blocks.ORANGE_TERRACOTTA) : Blocks.MOSS_BLOCK);
         if (side == 0 && v % 3 == 0) {
            this.put(1, Blocks.SPRUCE_SLAB);
         }

         if (j == 0 && Math.abs(i) <= 2) {
            this.put(1, Blocks.RED_CONCRETE);
            if (i >= -1 && i <= 1) {
               this.put(2, Blocks.RED_CONCRETE);
            }
         }

         if (Math.abs(i) == 1 && Math.abs(j) == 1) {
            this.post(Blocks.BIRCH_PLANKS, Blocks.BIRCH_PLANKS, Blocks.BLUE_CONCRETE);
         } else if (Math.abs(i) <= 1 && Math.abs(j) <= 1) {
            this.put(3, Blocks.LIGHT_BLUE_CONCRETE);
         }

         if (side == 1 && (v == 2 || v == n - 3)) {
            this.put(1, Blocks.FLOWERING_AZALEA);
         }
      }

      void reflecting(int i, int j, int side, int v, int n) {
         int distance = Math.abs(i) + Math.abs(j);
         this.put(0, side == 0 ? Blocks.MOSS_BLOCK : (distance <= 3 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_QUARTZ));
         if (distance <= 3) {
            this.put(1, distance == 3 ? Blocks.QUARTZ_SLAB : Blocks.CYAN_STAINED_GLASS);
         }

         if (distance == 0) {
            this.post(Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.SEA_LANTERN, Blocks.LIGHT_BLUE_STAINED_GLASS);
         }

         if (side == 0 && v > 2 && v < n - 3) {
            this.put(1, Blocks.AZALEA);
         }
      }

      void grove(int u, int v, int a, int n, int i, int j) {
         int tree = Math.min(Math.abs(u - 2), Math.abs(u - a + 3));
         boolean alley = Math.abs(i) <= 1;
         this.put(0, alley ? Blocks.SMOOTH_STONE : Blocks.MOSS_BLOCK);
         if (tree <= 1 && Math.abs(j) <= 1) {
            if (tree == 0 && j == 0) {
               this.put(1, Blocks.SPRUCE_PLANKS);
               this.put(2, Blocks.SPRUCE_PLANKS);
            }

            this.put(3, this.home ? Blocks.FLOWERING_AZALEA_LEAVES : Blocks.AZALEA_LEAVES);
         }

         if (tree <= 1 && (v == 2 || v == n - 3)) {
            this.put(1, Blocks.SPRUCE_SLAB);
         }

         if (Math.abs(i) == 2) {
            if (Math.abs(j) == 2) {
               this.post(this.trim, this.trim, this.trim);
            } else if (Math.abs(j) < 2) {
               this.put(3, this.trim);
            }
         }

         if (alley && Math.abs(j) <= 2 && j % 2 == 0) {
            this.put(3, this.home ? Blocks.SPRUCE_SLAB : this.glass);
         }

         if (u == 0 || u == a - 1) {
            this.put(1, v % 3 == 0 ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA);
         }
      }
   }

   private static final class Site {
      final StreetZone.Use use;
      final int w;
      final int d;
      final int c;
      final int layout;
      final int front;
      final int pad;
      final int[] drive;
      final int[] offset;
      final int[] edge;
      final ZoneEstate.Band[] columns;
      final ZoneEstate.Band[] rows;
      final ZoneEstate.Band[] courts;
      final List<ZoneEstate.Band> banks = new ArrayList<>();
      final List<ZoneEstate.Band> lines = new ArrayList<>();

      Site(StreetZone.Lot lot, int width, int depth) {
         this.use = lot.use();
         this.w = width;
         this.d = depth;
         this.c = this.w / 2;
         this.layout = ZoneEstate.pattern(lot.seed());
         this.drive = ZoneEstate.axes(this.w);
         this.offset = new int[this.w];
         this.edge = new int[this.w];
         this.columns = new ZoneEstate.Band[this.w];
         this.rows = new ZoneEstate.Band[this.d];
         this.courts = new ZoneEstate.Band[this.d];
         int lo = 2;

         for (int x : this.drive) {
            this.bank(lo, x - 5);
            lo = x + 5 + 1;
         }

         this.bank(lo, this.w - 2);
         int x = 0;

         for (int k = 0; x < this.w; x++) {
            if (k + 1 < this.drive.length && this.drive[k + 1] - x < x - this.drive[k]) {
               k++;
            }

            this.offset[x] = x - this.drive[k];
         }

         this.front = this.d >= 43 ? 9 : 7;
         this.pad = this.d - 12 - 2;
         x = this.pad - 2 - this.front;
         int count = 1 + (x - 11) / (this.use == StreetZone.Use.FACTORY ? 29 : 20);
         int target = this.use == StreetZone.Use.FACTORY ? 20 : (this.layout == 1 ? 16 : 14);
         int total = count == 1 ? (x < 20 ? x : Math.min(target, x - 9)) : Math.min(target * count, x - 9 * (count - 1));
         int gaps = Math.max(1, count - 1);
         int space = x - total;
         int z = this.front;

         for (int i = 0; i < count; i++) {
            int end = z + total / count + (i < total % count ? 1 : 0);
            ZoneEstate.Band line = new ZoneEstate.Band(z, end, i);
            this.lines.add(line);
            Arrays.fill(this.rows, z, end, line);
            z = end;
            if (i < gaps) {
               int var21 = end + space / gaps + (i < space % gaps ? 1 : 0);
               Arrays.fill(this.courts, end, var21, new ZoneEstate.Band(end, var21, i));
               z = var21;
            }
         }
      }

      void bank(int lo, int hi) {
         int span = hi - lo;
         int gap = this.use == StreetZone.Use.FACTORY ? 5 : 4;
         int count = Math.max(1, (span + gap) / (this.use == StreetZone.Use.FACTORY ? 23 : 19));
         int total = span - gap * (count - 1);

         for (int i = 0; i < count; i++) {
            int hiX = lo + total / count + (i < total % count ? 1 : 0);
            ZoneEstate.Band b = new ZoneEstate.Band(lo, hiX, i);
            this.banks.add(b);
            Arrays.fill(this.columns, lo, hiX, b);
            lo = hiX + gap;
         }
      }

      boolean right(ZoneEstate.Band b) {
         return b.start > this.c;
      }

      int inset(ZoneEstate.Band b, ZoneEstate.Band line) {
         return this.layout == 2 && (line.number + b.number + (this.right(b) ? 0 : 1) & 1) == 0 ? Math.min(3, line.end - line.start - 10) : 0;
      }

      boolean occupied(int x, int z) {
         ZoneEstate.Band b = this.columns[x];
         ZoneEstate.Band line = this.rows[z];
         return b != null && line != null && z >= line.start + this.inset(b, line);
      }

      StreetZone.Lot building(StreetZone.Lot anchor, ZoneEstate.Band b, ZoneEstate.Band line, ZonePresets presets) {
         int h = line.start + this.inset(b, line);
         int a = b.end - b.start;
         int n = line.end - h;
         boolean east = this.right(b);
         boolean inward = this.layout == 1 && (east || line.number > 0);
         int floors = anchor.floors();
         int variant = anchor.variant();
         if (this.use == StreetZone.Use.FACTORY) {
            if (east) {
               variant = switch (variant) {
                  case 0, 4, 7, 8, 11 -> 1;
                  case 1, 5, 9 -> 6;
                  default -> 8;
                  case 3, 6 -> 9;
                  case 12, 13, 14, 15, 16, 17, 18, 19 -> variant ^ 1;
               };
            }

            if (!presets.enabled(variant)) {
               variant = anchor.variant();
            }
         } else if (line.number > 0 && floors > 4 && this.layout == 2) {
            floors--;
         }

         Direction facing = anchor.facing();
         BlockPos door;
         if (inward) {
            facing = east ? facing.getCounterClockWise() : facing.getClockWise();
            door = anchor.pos(east ? b.start : b.end - 1, 0, east ? line.end - 1 - n / 2 : h + n / 2);
         } else {
            door = anchor.pos(b.start + a / 2, 0, h);
         }

         return new StreetZone.Lot(
            this.use, variant, anchor.seed(), inward ? n : a, inward ? a : n, floors, door, facing, List.of(), anchor.station(), anchor.side()
         );
      }
   }
}
