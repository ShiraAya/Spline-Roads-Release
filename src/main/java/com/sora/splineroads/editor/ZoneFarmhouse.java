package com.sora.splineroads.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class ZoneFarmhouse {
   private final Map<BlockPos, BlockState> out = new LinkedHashMap<>();
   private final Set<BlockPos> room = new HashSet<>();
   private final List<ZoneFarmhouse.Cell> inside = new ArrayList<>();
   private final int k;
   private final int r;
   private final int d;
   private final Block timber;
   private final Block boards;
   private final Block door;

   static Map<BlockPos, BlockState> blocks(StreetZone.Lot house) {
      return (new ZoneFarmhouse(house)).out;
   }

   private ZoneFarmhouse(StreetZone.Lot lot) {
      this.k = lot.variant();
      this.r = lot.width() / 2;
      this.d = lot.depth() - 1;

      this.timber = switch (this.k) {
         case 0 -> Blocks.SPRUCE_LOG;
         case 1 -> Blocks.STRIPPED_DARK_OAK_LOG;
         case 2 -> Blocks.STRIPPED_OAK_LOG;
         default -> Blocks.STRIPPED_SPRUCE_LOG;
         case 4 -> Blocks.STRIPPED_MANGROVE_LOG;
         case 5 -> Blocks.DARK_OAK_LOG;
      };

      this.boards = switch (this.k) {
         case 0 -> Blocks.OAK_PLANKS;
         case 1 -> Blocks.BIRCH_PLANKS;
         case 2 -> Blocks.SPRUCE_PLANKS;
         default -> Blocks.JUNGLE_PLANKS;
         case 4 -> Blocks.BAMBOO_PLANKS;
         case 5 -> Blocks.OAK_PLANKS;
      };

      this.door = switch (this.k) {
         case 0 -> Blocks.SPRUCE_DOOR;
         case 1 -> Blocks.DARK_OAK_DOOR;
         case 2 -> Blocks.OAK_DOOR;
         default -> Blocks.JUNGLE_DOOR;
         case 4 -> Blocks.BAMBOO_DOOR;
         case 5 -> Blocks.SPRUCE_DOOR;
      };
      double a = Math.toRadians(lot.angle() * 0.01);
      double cos = StrictMath.cos(a);
      double sin = StrictMath.sin(a);
      int fx = lot.facing().getStepX();
      int fz = lot.facing().getStepZ();
      List<ZoneFarmhouse.Cell> cells = new ArrayList<>();

      for (BlockPos floor : lot.footprint()) {
         BlockPos p = floor.above();
         int dx = p.getX() - lot.door().getX();
         int dz = p.getZ() - lot.door().getZ();
         int x = dz * fx - dx * fz;
         int z = -dx * fx - dz * fz;
         int u = (int)Math.round(x * cos - z * sin);
         int v = (int)Math.round(x * sin + z * cos);
         cells.add(new ZoneFarmhouse.Cell(p, u, v));

         boolean enclosed = switch (this.k) {
            case 0 -> Math.abs(u) < this.r;
            case 1 -> Math.abs(u) < this.r && v < this.d && (v >= 2 || Math.abs(u) <= 1);
            default -> true;
            case 4 -> u >= -this.r + 2 && (u <= 1 || v >= 2);
            case 5 -> v >= 3 || Math.abs(u) <= 1;
         };
         if (enclosed || Math.abs(x) <= 1 && z >= 0 && z <= 3 || x == 0 && z == 4) {
            this.room.add(p);
         }
      }

      BlockPos step = lot.door().relative(lot.facing().getOpposite());

      for (ZoneFarmhouse.Cell c : cells) {
         BlockPos p = c.p;
         boolean jamb = p.distManhattan(lot.door()) == 1 && !p.equals(step);
         boolean enclosed = this.room.contains(p);
         boolean edge = enclosed
            && (jamb || !this.room.contains(p.north()) || !this.room.contains(p.south()) || !this.room.contains(p.east()) || !this.room.contains(p.west()));
         this.put(p, -1, enclosed ? this.boards : (this.k == 1 ? Blocks.SMOOTH_SANDSTONE : Blocks.STONE_BRICKS));
         if (enclosed && !edge && !p.equals(lot.door())) {
            this.inside.add(c);
         }

         if (p.equals(lot.door())) {
            BlockState lower = (BlockState)this.door.defaultBlockState().setValue(DoorBlock.FACING, lot.facing());
            this.out.put(p, lower);
            this.out.put(p.above(), (BlockState)lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            this.put(p, 2, Blocks.OCHRE_FROGLIGHT);
         } else if (edge) {
            this.wall(c, jamb);
         }

         this.roof(c, edge);
      }

      if (this.k == 1) {
         for (int side : new int[]{-1, 1}) {
            ZoneFarmhouse.Cell post = closest(cells, side * (this.r - 1), 0);
            if (!this.room.contains(post.p)) {
               this.put(post.p, 0, Blocks.CHISELED_STONE_BRICKS);
               this.put(post.p, 1, this.timber);
               this.put(post.p, 2, this.timber);
            }
         }
      }

      if (this.k >= 4) {
         for (ZoneFarmhouse.Cell c : cells) {
            if (!this.room.contains(c.p)) {
               if (this.k == 4 && c.u == -this.r && (c.v == 0 || c.v == this.d || c.v == this.d / 2) || this.k == 5 && Math.abs(c.u) >= this.r - 1 && c.v == 0) {
                  for (int y = 0; y <= 3; y++) {
                     this.put(c.p, y, this.timber);
                  }
               } else if (this.k == 4 && c.u == -this.r && c.v >= this.d - 2) {
                  this.put(c.p, 0, Blocks.HAY_BLOCK);
               } else if (this.k == 5 && c.v == 2 && c.u >= 3) {
                  this.put(c.p, 0, Blocks.OAK_SLAB);
               }
            }
         }
      }

      this.furnish(lot.door());
   }

   private void wall(ZoneFarmhouse.Cell c, boolean jamb) {
      int q = Math.abs(c.u);
      boolean end = this.k == 1 ? c.v <= 2 || c.v == this.d - 1 : c.v == 0 || c.v == this.d;
      boolean post = jamb || q >= (this.k < 2 ? this.r - 1 : this.r) && end || (end ? q == 0 : c.v % 4 == 0);
      if (post) {
         for (int y = 0; y < 3; y++) {
            this.put(c.p, y, this.timber);
         }
      } else {
         boolean window = end ? q >= 2 && q <= 3 : c.v % 4 != 3;
         Block sill;
         Block plaster;
         Block glass;
         switch (this.k) {
            case 0:
               sill = Blocks.STONE_BRICKS;
               plaster = Blocks.WHITE_TERRACOTTA;
               glass = Blocks.LIGHT_BLUE_STAINED_GLASS;
               break;
            case 1:
               sill = Blocks.MUD_BRICKS;
               plaster = Blocks.SMOOTH_SANDSTONE;
               glass = Blocks.WHITE_STAINED_GLASS;
               break;
            case 2:
               sill = Blocks.TUFF;
               plaster = Blocks.RED_TERRACOTTA;
               glass = Blocks.GLASS;
               break;
            case 3:
            default:
               boolean bay = c.u >= 2;
               sill = bay ? Blocks.BRICKS : Blocks.POLISHED_ANDESITE;
               plaster = bay ? Blocks.GLASS : Blocks.CALCITE;
               glass = bay ? Blocks.GLASS : Blocks.LIGHT_GRAY_STAINED_GLASS;
               break;
            case 4:
               sill = Blocks.MUD_BRICKS;
               plaster = Blocks.SMOOTH_SANDSTONE;
               glass = Blocks.WHITE_STAINED_GLASS;
               break;
            case 5:
               sill = Blocks.BRICKS;
               plaster = Blocks.STRIPPED_OAK_WOOD;
               glass = Blocks.LIGHT_BLUE_STAINED_GLASS;
         }

         this.put(c.p, 0, sill);
         this.put(c.p, 1, window ? glass : plaster);
         this.put(c.p, 2, !window || this.k == 2 && !end ? plaster : glass);
      }
   }

   private void roof(ZoneFarmhouse.Cell c, boolean edge) {
      int q = Math.abs(c.u);
      int run = this.r - q;
      boolean rib = c.v % 4 == 2;
      int rise;
      Block tile;
      Block cap;
      switch (this.k) {
         case 0:
            rise = run * 6 / this.r;
            tile = Blocks.DEEPSLATE_TILES;
            cap = Blocks.DEEPSLATE_TILE_SLAB;
            break;
         case 1:
            rise = Math.min(run, Math.min(c.v, this.d - c.v));
            tile = Blocks.BRICKS;
            cap = Blocks.BRICK_SLAB;
            break;
         case 2:
            rise = q == 0 ? 10 : (run < 2 ? 2 + run * 2 : Math.min(7, 4 + run));
            tile = Blocks.POLISHED_BLACKSTONE_BRICKS;
            cap = Blocks.POLISHED_BLACKSTONE_BRICK_SLAB;
            break;
         case 3:
         default:
            rise = c.u <= 1 ? 3 + (c.u + this.r) * 4 / (this.r + 1) : run;
            tile = c.u > 1 && !rib ? Blocks.GLASS : Blocks.DARK_PRISMARINE;
            cap = Blocks.DARK_PRISMARINE_SLAB;
            break;
         case 4:
            rise = c.u <= -this.r + 1 ? 2 * run : Math.max(0, 5 - Math.abs(2 * q - this.r));
            tile = Blocks.BRICKS;
            cap = Blocks.BRICK_SLAB;
            break;
         case 5:
            rise = c.v < 3 ? 1 : (Math.abs(c.v - this.d / 2) <= 1 ? 9 : Math.min(5, 2 * run));
            tile = Blocks.DEEPSLATE_TILES;
            cap = Blocks.DEEPSLATE_TILE_SLAB;
      }

      int height = 3 + rise / 2;
      Block top = (rise & 1) == 0 && tile != Blocks.GLASS ? cap : tile;

      for (int y = 3; y < height; y++) {
         Block b = null;
         if (edge) {
            b = y != 3 && q != 0 ? (this.k == 0 ? Blocks.WHITE_TERRACOTTA : (this.k == 2 ? Blocks.RED_TERRACOTTA : this.boards)) : this.timber;
         } else if (rib && y == 3) {
            b = this.timber;
         }

         if (y == height - 1 && b == null) {
            b = tile == Blocks.GLASS ? Blocks.GLASS : this.boards;
         }

         if (this.k == 2 && q == 0 && y >= 6) {
            b = !rib && !edge ? Blocks.GLASS : this.timber;
         }

         if (this.k == 3 && c.u == 1 && y >= 4) {
            b = rib ? this.timber : Blocks.LIGHT_BLUE_STAINED_GLASS;
         }

         if (this.k == 0 && edge && q == 0 && y == 4) {
            b = Blocks.GLASS;
         }

         if (this.k == 5 && y >= 5 && height == 7) {
            b = q % 3 == 0 ? this.timber : Blocks.LIGHT_BLUE_STAINED_GLASS;
         }

         if (b != null) {
            this.put(c.p, y, b);
         }
      }

      if (!edge && rib && q == 0 && height > 3) {
         this.put(c.p, 3, Blocks.OCHRE_FROGLIGHT);
      }

      this.put(c.p, height, top);
   }

   private static ZoneFarmhouse.Cell closest(List<ZoneFarmhouse.Cell> cells, int u, int v) {
      ZoneFarmhouse.Cell best = null;
      int min = Integer.MAX_VALUE;

      for (ZoneFarmhouse.Cell c : cells) {
         int x = c.u - u;
         int z = c.v - v;
         if (x * x + z * z < min) {
            min = x * x + z * z;
            best = c;
         }
      }

      return best;
   }

   private void furnish(BlockPos entry) {
      ZoneFarmhouse.Cell bench = closest(this.inside, 0, this.d);
      this.inside.remove(bench);
      this.put(bench.p, 0, Blocks.CRAFTING_TABLE);
      ZoneFarmhouse.Cell left = closest(this.inside, -this.r, this.d);
      this.inside.remove(left);
      ZoneFarmhouse.Cell right = closest(this.inside, this.r, this.d);
      this.inside.remove(right);

      this.put(left.p, 0, switch (this.k) {
         case 0 -> Blocks.BOOKSHELF;
         case 1 -> Blocks.CARTOGRAPHY_TABLE;
         case 2 -> Blocks.FLETCHING_TABLE;
         default -> Blocks.SMITHING_TABLE;
      });

      this.put(right.p, 0, switch (this.k) {
         case 0 -> Blocks.BRICKS;
         case 1 -> Blocks.BAMBOO_SLAB;
         case 2 -> Blocks.HAY_BLOCK;
         default -> Blocks.MELON;
      });
      if (this.k == 0) {
         for (int y = 1; y <= 7; y++) {
            this.put(right.p, y, Blocks.BRICKS);
         }

         this.put(right.p, 8, Blocks.STONE_BRICK_SLAB);
      }

      for (ZoneFarmhouse.Cell c : this.inside) {
         if (c.p.distManhattan(entry) > 3) {
            if (this.k == 3 && c.u == this.r - 1 && c.v >= 3 && c.v < this.d - 1) {
               this.put(c.p, 0, c.v % 2 == 0 ? Blocks.MELON : Blocks.PUMPKIN);
            }

            if (this.k == 2 && c.u == this.r - 1 && c.v >= this.d - 3) {
               this.put(c.p, 0, Blocks.HAY_BLOCK);
            }

            if (c.u == -this.r + 2 && c.v >= 3 && c.v <= 4) {
               this.put(c.p, 0, Blocks.SPRUCE_SLAB);
            }
         }
      }
   }

   private void put(BlockPos p, int y, Block block) {
      this.out.put(p.above(y), block.defaultBlockState());
   }

   private record Cell(BlockPos p, int u, int v) {
   }
}
