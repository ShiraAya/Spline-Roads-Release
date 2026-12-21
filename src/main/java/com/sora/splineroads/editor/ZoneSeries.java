package com.sora.splineroads.editor;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class ZoneSeries {
   private final StreetZone.Lot lot;
   private final Map<BlockPos, BlockState> out;
   private final int w;
   private final int d;
   private final int c;
   private final int m;
   private final int n;
   private final int plan;
   private final StreetZone.Use use;

   ZoneSeries(StreetZone.Lot lot, Map<BlockPos, BlockState> out) {
      this.lot = lot;
      this.out = out;
      this.use = lot.use();
      this.w = lot.width();
      this.d = lot.depth();
      this.n = lot.floors();
      this.c = this.w / 2;
      this.m = this.d / 2;

      this.plan = lot.variant() - switch (this.use) {
         case HOME -> 33;
         case SHOP -> 21;
         default -> 16;
      };
   }

   private void put(int u, int y, int v, Block b) {
      this.out.put(this.lot.pos(u, y, v), b.defaultBlockState());
   }

   boolean room(int u, int v, int f, int x, int z, int a, int dock) {
      int b = Math.abs(v - this.m);
      int spine = Math.max(2, this.d / 6);

      return switch (this.use) {
         case HOME -> {
            switch (this.plan) {
               case 0:
                  yield v < this.d - 1 && (b <= spine || x < this.w / 3 || a <= 1);
               case 1:
                  yield x >= 1 && v >= (u < this.c ? 1 : 3) && v < this.d - (f == 0 ? 1 : 2);
               case 2:
                  yield v >= 1 + f && x >= Math.min(2, f) && x + z >= 3;
               default:
                  yield v >= 1 && v < this.d - 1 && (u >= this.w / 3 || v <= this.m + 1 && f == 0);
            }
         }
         case SHOP -> {
            switch (this.plan) {
               case 0:
                  yield v >= (f == 0 ? 3 : 1) && v < this.d - 1;
               case 1:
                  yield x + z >= 2 && (u <= this.c + 1 || v >= this.d / 3);
               case 2:
                  yield u >= this.w / 4 && v >= 1 || v >= this.m - 1 && v < this.d - 1;
               default:
                  yield v >= 1 + 3 * a * a / (this.c * this.c) && x + z >= 3 && v < this.d - 1;
            }
         }
         case APARTMENT -> {
            switch (this.plan) {
               case 0:
                  yield v >= 1 + (u / 3 + f / 2) % 3 && v < this.d - 1;
               case 1:
                  yield b <= spine || a <= 2 || (u < this.c ? v >= this.m : v <= this.m);
               case 2:
                  yield x < this.w / 3 || b <= spine || f % 3 == 0 && z >= 1 + f * 2 / this.n;
               default:
                  yield x + z >= 2 && ((f + 1) % 4 != 0 || x >= 2 && z >= 2);
            }
         }
         case MALL -> {
            switch (this.plan) {
               case 0:
                  yield v >= f * (this.d / 3) / this.n && (u < this.c || v < this.d - 1);
               case 1:
                  yield b <= spine || x < this.w / 4 || a <= 2 || f == 0 && v > this.m;
               case 2:
                  yield a <= this.w / 5 || b <= this.d / 5 || f == 0 && x + z >= 2;
               default:
                  yield x >= Math.max(0, this.w / 4 - v / 2) && v >= 1 && x + z >= 2 + f / 2;
            }
         }
         case FACTORY -> {
            switch (this.plan) {
               case 0:
                  yield v >= dock && (v < this.d - 2 || x < this.w / 3);
               case 1:
                  yield v >= dock && (u < this.c + 2 || v < this.d - 2);
               case 2:
                  yield v >= dock && v < this.d - 1 && (v < this.m || x > 0);
               default:
                  yield v >= dock && v <= this.d - 1 - u * 3 / this.w;
            }
         }
         case OFFICE -> {
            switch (this.plan) {
               case 0:
                  yield b <= spine || x <= this.w / 5 || a <= 1 || v >= this.d - 3;
               case 1:
                  yield f == 0 ? x >= 2 && z >= 1 : x + z >= 2 && (u < this.c + 2 || v >= this.d / 4);
               case 2:
                  yield x + z >= 2 + f * (Math.min(this.c, this.m) / 2) / this.n && u + v >= Math.min(this.c, this.m);
               default:
                  yield f % 4 == 0 ? x + z >= 1 : x >= 1 && z >= 1 && x + z >= 3;
            }
         }
         default -> throw new IllegalArgumentException("未定义的建筑用途");
      };
   }

   Block facade(int u, int v, int axis, int h, int f, boolean corner, Block wall, Block frame, Block accent, Block glass) {
      boolean pier = corner || axis % (this.plan + 3) == 0;

      return switch (this.use) {
         case HOME -> pier
            ? frame
            : (
               (this.plan != 1 || Math.abs(u - this.c) > 1) && (this.plan != 3 || u >= this.c || h <= 0)
                  ? (h != 1 && (h != 2 || axis % 3 == 0) ? wall : glass)
                  : glass
            );
         case SHOP -> corner
            ? frame
            : (
               this.plan == 2 && f == 0 && h == 0 && axis % 4 != 1
                  ? Blocks.BOOKSHELF
                  : (h == 2 && v <= 3 ? (axis % 4 == 2 ? Blocks.SEA_LANTERN : accent) : (pier ? wall : glass))
            );
         case APARTMENT -> corner ? accent : (h == 0 ? (f % 3 == 0 ? frame : wall) : (pier ? wall : glass));
         case MALL -> corner || axis % 6 == 0
            ? Blocks.QUARTZ_PILLAR
            : (
               h == 2 && this.plan == 0
                  ? (axis % 3 == 0 ? Blocks.SEA_LANTERN : accent)
                  : (f > 0 && this.plan == 3 && v >= this.m ? (h == 0 ? accent : wall) : (f != 0 && h <= 0 ? wall : glass))
            );
         case FACTORY -> !corner && axis % 6 != 0 ? (h < 4 && (this.plan != 2 || h != 2) ? (h == 3 && v <= this.d / 3 ? accent : wall) : glass) : frame;
         case OFFICE -> !corner || this.plan == 2 && h != 0
            ? (
               (this.plan != 0 || h != 0 || axis % 3 != 0) && (this.plan != 1 || f != 0 || axis % 4 != 1)
                  ? ((this.plan != 2 || (axis + f) % 9 != 1) && (this.plan != 3 || h != 0 || f % 4 != 0) ? glass : accent)
                  : wall
            )
            : frame;
         default -> wall;
      };
   }

   void court(int u, int y, int v, int f, boolean edge, boolean below, Block frame, Block accent, Block glass) {
      int a = Math.abs(u - this.c);
      if (this.use == StreetZone.Use.SHOP && f == 0 && v < 3 && this.plan == 0) {
         if (v == 0 && u % 4 == 0 && a > 1) {
            for (int h = 0; h < 3; h++) {
               this.put(u, h, v, frame);
            }
         }

         this.put(u, 3, v, v == 0 && u % 4 == 2 ? Blocks.SEA_LANTERN : accent);
      } else if (this.use == StreetZone.Use.APARTMENT && this.plan == 0 && v < 3) {
         this.put(u, y + 3, v, frame);
         if (v == 0) {
            this.put(u, y, v, f == 0 ? Blocks.MOSS_BLOCK : glass);
         }
      } else if (f == 0 && a >= 2) {
         if (this.use == StreetZone.Use.HOME && v < 2 && this.xBorder(u)) {
            this.put(u, 0, v, Blocks.STONE_BRICK_SLAB);
         }

         if (this.use == StreetZone.Use.SHOP && this.plan == 1 && v % 3 == 1 && !edge) {
            this.put(u, -1, v, Blocks.MOSS_BLOCK);
            this.put(u, 0, v, Blocks.FLOWERING_AZALEA);
         }

         if (edge && v > 0) {
            this.put(u, 0, v, Blocks.MOSS_BLOCK);
         }

         if (this.use == StreetZone.Use.OFFICE && this.plan == 1 && v == 1 && this.xBorder(u)) {
            for (int h = 0; h <= 3; h++) {
               this.put(u, h, v, Blocks.QUARTZ_PILLAR);
            }
         }
      } else if (below && (edge || v <= 1 || a > 2 && u % 4 == 0)) {
         this.put(u, y, v, this.use != StreetZone.Use.HOME && u % 3 != 0 ? glass : Blocks.MOSS_BLOCK);
      }
   }

   private boolean xBorder(int u) {
      return u == 1 || u == this.w - 2;
   }

   void roof(int u, int v, int y, int cap, boolean rim, int x, int a, Block wall, Block frame, Block accent, Block glass) {
      int b = Math.abs(v - this.m);
      Block under = frame;
      Block skin = accent;
      int h;
      switch (this.use) {
         case HOME:
            h = switch (this.plan) {
               case 0 -> 1 + a * (cap - 1) / this.c;
               case 1 -> Math.max(1, cap - a);
               case 2 -> {
                  if (a <= 1 && b <= 1) {
                     yield cap;
                  }

                  yield rim ? 1 : 0;
               }
               default -> Math.max(1, cap - Math.min(a, b) / 2);
            };
            if (this.plan == 1 && a == 0) {
               skin = glass;
            }

            if (this.plan == 2) {
               skin = rim ? Blocks.MOSS_BLOCK : wall;
            }

            if (this.plan == 3 && b == 0) {
               skin = glass;
            }
            break;
         case SHOP:
            h = switch (this.plan) {
               case 0 -> Math.max(1, cap - b / 2);
               case 1 -> Math.max(1, cap - Math.max(a, b) / 2);
               case 2 -> {
                  if (a <= 1 && b <= 1) {
                     yield cap;
                  }

                  yield rim ? 1 : 0;
               }
               default -> Math.max(1, cap - a * a * cap / (this.c * this.c));
            };
            if (this.plan == 1 && u % 4 != 0 || this.plan == 3 && b <= 1) {
               skin = glass;
            }

            if (this.plan == 2 && h == cap) {
               under = glass;
               skin = Blocks.SEA_LANTERN;
            }
            break;
         case APARTMENT:
            h = switch (this.plan) {
               case 0 -> {
                  if (b <= 1 && a % 5 <= 1) {
                     yield cap;
                  }

                  yield rim ? 1 : 0;
               }
               case 1 -> b <= 1 ? Math.max(1, cap - a / 2) : 0;
               case 2 -> (a > 1 || b > 1) && (x != 1 || b > 2) ? (rim ? 1 : 0) : cap;
               default -> Math.max(0, cap - Math.max(a, b));
            };
            skin = this.plan == 3 ? glass : (rim ? Blocks.MOSS_BLOCK : wall);
            break;
         case MALL:
            h = switch (this.plan) {
               case 0 -> b <= 1 ? cap : Math.max(0, cap - b);
               case 1 -> {
                  if (b != 0 && a != 0) {
                     yield rim ? 1 : 0;
                  }

                  yield cap;
               }
               case 2 -> Math.max(0, cap - Math.min(a, b));
               default -> Math.max(1, cap - a * cap / (this.c + 1));
            };
            if (this.plan == 0 && b <= 1) {
               skin = Blocks.SEA_LANTERN;
            }

            if (this.plan == 1 || this.plan == 2 && u % 5 != 0 && v % 5 != 0) {
               skin = glass;
            }

            if (this.plan == 3) {
               under = wall;
            }
            break;
         case FACTORY:
            int ridges = Math.abs(a - this.c / 2);

            h = switch (this.plan) {
               case 0 -> Math.max(1, cap - ridges);
               case 1 -> Math.max(1, cap - b % 5);
               case 2 -> a <= 1 ? cap : 2;
               default -> cap - a % cap;
            };
            under = wall;
            skin = Blocks.IRON_BLOCK;
            if (this.plan == 0 && ridges == 0 || this.plan == 1 && b % 5 == 0 || this.plan == 2 && a == 1 || this.plan == 3 && a % cap == 0) {
               skin = glass;
            }
            break;
         case OFFICE:
            h = switch (this.plan) {
               case 0 -> {
                  if (a <= 1 && b <= 2) {
                     yield cap;
                  }

                  yield rim ? 1 : 0;
               }
               case 1 -> b <= 1 ? cap : (rim ? 2 : 0);
               case 2 -> Math.max(1, cap - Math.abs(u - this.c + v - this.m) / 2);
               default -> Math.max(0, cap - (a + b) / 2);
            };
            skin = this.plan == 0 && rim ? Blocks.MOSS_BLOCK : (this.plan == 3 ? Blocks.SEA_LANTERN : accent);
            under = glass;
            break;
         default:
            throw new IllegalArgumentException("未定义的屋顶用途");
      }

      if (h > 0 && skin == glass) {
         under = glass;
         this.put(u, y - 1, v, glass);
      }

      for (int j = 0; j < h; j++) {
         this.put(u, y + j, v, j == h - 1 ? skin : under);
      }
   }
}
