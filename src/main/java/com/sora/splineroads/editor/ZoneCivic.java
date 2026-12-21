package com.sora.splineroads.editor;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class ZoneCivic {
   public static final int MODELS = 6;
   private static final String[][] NAMES = new String[][]{
      {"街角警务所", "侧楼派出所", "围院警署", "阶梯警务楼", "柱廊警务中心", "双翼指挥中心"},
      {"街坊消防站", "双跨消防站", "锯齿顶消防站", "侧塔消防站", "双向出勤中心", "围院消防总队"},
      {"十字街医院", "花园医院", "双翼住院楼", "阶梯康复医院", "综合急救中心", "双塔医学中心"},
      {"坡顶诊所", "玻璃门诊所", "合院门诊部", "侧庭诊疗所", "连廊社区卫生院", "退台健康中心"},
      {"竹影小游园", "镜池口袋公园", "海棠亭园", "双环运动公园", "曲桥湖园", "林荫剧场公园"},
      {"横檐警务站", "折角巡逻所", "中庭警务楼", "前厅派出所", "阶台警察署", "四翼指挥楼"},
      {"双拱消防站", "后院消防所", "贯通车库消防站", "中央值勤楼", "分翼训练站", "双院消防中心"},
      {"街坊日间医院", "切角专科医院", "三翼住院楼", "高塔门诊楼", "蝶形康复医院", "连桥医疗中心"},
      {"花架小诊所", "拱顶药房诊所", "双坡门诊部", "采光庭诊所", "回廊康复中心", "花园健康站"},
      {"荷塘小园", "紫藤廊园", "棋坪花园", "童趣乐园", "喷泉树阵广场", "环跑球场公园"},
      {"退廊警务所", "折线街警所", "三庭巡警楼", "阶台执勤楼", "回字警署", "连翼指挥中心"},
      {"侧廊出勤站", "双向备勤站", "悬厅消防站", "弧顶消防所", "中轴训练中心", "跨庭消防队"},
      {"斜翼社区医院", "庭台日间医院", "环庭住院楼", "错翼急救中心", "多庭康复医院", "折线综合医院"},
      {"双坡街坊诊所", "廊台诊所", "中庭诊疗所", "药草园门诊部", "联翼卫生院", "环廊康复医院"},
      {"竹桥庭园", "花架街园", "听雨廊园", "双亭溪园", "中轴观景广场", "环湖长廊公园"}
   };
   private final StreetZone.Lot lot;
   private final boolean second;
   private final int w;
   private final int d;
   private final int c;
   private final int m;
   private final int n;
   private final int kind;
   private final int p;
   private final int s;
   private final int roof;
   private final Map<BlockPos, BlockState> out = new LinkedHashMap<>();

   public static int code(int civic, int size, int model) {
      if (civic >= 1 && civic <= 5 && size >= 1 && size <= 3 && model >= 1 && model <= 6) {
         return (model + 1) / 2 * 100 + (civic - 1) * 10 + (size - 1) * 2 + (model - 1) % 2;
      } else {
         throw new IllegalArgumentException("公共建筑款式或规模无效");
      }
   }

   private static int type(int variant) {
      return variant % 100 / 10;
   }

   public static String family(int variant) {
      return NAMES[type(variant) + (variant / 100 - 1) * 5][variant % 10];
   }

   public static String family(StreetZone.Lot l) {
      return family(l.variant());
   }

   static boolean park(StreetZone.Lot l) {
      return l.variant() >= 100 && type(l.variant()) == 4;
   }

   public static int height(StreetZone.Lot l) {
      int p = l.variant() % 10;
      if (l.variant() >= 300) {
         return l.floors() * 4 + switch (type(l.variant())) {
            case 0 -> 6 + p / 2;
            case 1 -> 7 + p / 2;
            case 2 -> 5;
            case 3 -> 4;
            default -> p < 2 ? 2 : (p < 4 ? 4 : 5);
         };
      } else if (l.variant() >= 200) {
         return l.floors() * 4 + switch (type(l.variant())) {
            case 0 -> p % 2 == 0 ? 5 : 7;
            case 1 -> 6 + p;
            case 2 -> p % 2 == 0 ? 5 : 4;
            case 3 -> p % 2 == 0 ? 4 : 3;
            default -> p < 2 ? 2 : (p < 4 ? 3 : 5);
         };
      } else {
         return l.floors() * 4 + switch (type(l.variant())) {
            case 0 -> p % 2 == 0 ? 4 : 6;
            case 1 -> p % 2 == 0 ? 3 + p : 5 + p;
            case 2 -> p < 4 ? 4 : 3;
            case 3 -> p % 2 == 0 ? 4 : 2;
            default -> switch (p) {
               case 0, 1 -> 2;
               case 2, 4 -> 4;
               default -> 3;
            };
         };
      }
   }

   public static boolean inside(StreetZone.Lot l, int u, int v, int f) {
      int w = l.width();
      int d = l.depth();
      int c = w / 2;
      int t = (d - 4) / 2;
      if (u >= 0 && v >= 0 && u < w && v < d && f >= 0 && f < l.floors() && !park(l)) {
         int x = Math.min(u, w - 1 - u);
         int z = Math.min(v, d - 1 - v);
         int a = Math.abs(u - c);
         int b = Math.abs(v - d / 2);
         if (u >= c - 2 && u <= c + 3 && (f == 0 || v >= t - 2) && v <= t + 5) {
            return true;
         } else {
            int span = Math.max(3, w / 6);
            int cross = Math.max(3, d / 6);

            return switch (l.variant()) {
               case 100 -> x + z >= 2 && v >= f;
               case 101 -> v >= 2 && v < d - 2 || u > w * 2 / 3;
               case 102 -> v >= d / 3 || x < span;
               case 103 -> x >= f && v >= f * 2 && x + z >= d / 8;
               case 104 -> x <= span || b <= cross || f == 0 && v >= 3 && v < d / 2;
               case 105 -> f < 2 ? x + z >= 4 : x >= 2 && (v >= d / 3 && v < d * 2 / 3 || u < w / 3 || u > w * 2 / 3);
               default -> false;
               case 110 -> v >= 1 && v < d - 2 || a <= 2;
               case 111 -> x >= 1 || v < d / 2;
               case 112 -> f == 0 ? v >= 2 : a <= span || v >= d / 2;
               case 113 -> v >= 1 && (f == 0 || u < w / 3 || b <= cross);
               case 114 -> f == 0 || b <= cross;
               case 115 -> v >= d / 3 || x <= span;
               case 120 -> a <= span || b <= cross;
               case 121 -> v >= d / 3 && v < d - 1 || u < w / 3;
               case 122 -> f == 0 || x <= span || b <= cross;
               case 123 -> x >= f && v >= f * 2 && v < d - 2;
               case 124 -> f < 2 ? x + z >= 4 : v >= d / 3 && v < d * 2 / 3 || a <= span;
               case 125 -> f < 3 ? x >= 1 : x >= 3 && (u < w / 3 || u > w * 2 / 3 || b <= cross);
               case 130 -> x >= 1 && z >= 1;
               case 131 -> x + z >= 3 && v < d - 1;
               case 132 -> v >= d / 3 || x <= span;
               case 133 -> v >= 2 && v < d - 2 && (u < w * 2 / 3 || b <= cross);
               case 134 -> x >= 1 && (b <= cross || x <= span);
               case 135 -> x >= f + 1 && v >= 3 * f && v < d - 1 && x + z >= 4;
               case 200 -> v >= (f == 0 ? 3 : 1) && v < d - 1 && x >= f;
               case 201 -> x + z >= 3 + f && (u < c + 2 || v >= d / 4) && v < d - 2 * f;
               case 202 -> x >= 1 && v >= 2 && v < d - 1 && (v <= d / 3 || v >= 2 * d / 3 || u < c + 3 || x <= span);
               case 203 -> b <= cross || f < 2 && v >= 1 && u < w / 2 || v >= d / 2 && u >= w / 3;
               case 204 -> x >= f && v >= f + 1 && v < d - f && (a <= span || v > d / 4 || x <= span);
               case 205 -> x + z >= 3 && (a <= span || b <= cross || x <= span + 1);
               case 210 -> v >= 2 && v < d - 1;
               case 211 -> v >= (u < c ? 1 : 3) && (u >= w / 3 || v <= d * 2 / 3);
               case 212 -> f == 0 ? v >= 1 : (a <= span + 1 || b <= cross) && z >= 1;
               case 213 -> f == 0 ? v >= (a <= 5 ? 3 : 1) && v < d - 1 : x + z >= d / 5 && a <= w / 3;
               case 214 -> f == 0 ? v >= (u < c ? 2 : 4) : v >= d / 2 || x >= 2 && x <= span + 1;
               case 215 -> f == 0 ? v >= d / 4 : (a <= span || b <= cross || u <= span) && z >= 1 + f;
               case 220 -> x >= 1 && v >= 2 && v < d - 1 && (f == 0 || a <= span || b <= cross);
               case 221 -> x + z >= 2 + f && (v >= d / 4 || u < w / 2);
               case 222 -> b <= cross || z >= 1 && (u <= w / 4 || u >= 3 * w / 4 || a <= span && v >= d / 2);
               case 223 -> f <= 1 ? v > 1 && x + z >= 3 : x >= w / 5 && v >= d / 3 && v < d - 2;
               case 224 -> b <= cross || x >= f / 2 && (u < w / 3 && v >= f || u > 2 * w / 3 && v < d - f);
               case 225 -> f <= 1 ? x + z >= 2 : b <= cross || x <= span || z >= 1 && z <= cross;
               case 230 -> v >= 2 && u >= w / 4 && v < d - 1;
               case 231 -> z >= 1 && x + z >= 2 && v <= d - 3;
               case 232 -> b <= cross || x >= 1 && z >= 2 && (u < w / 2 || f == 0);
               case 233 -> x + z >= 4 && z >= f && (a <= span || v >= d / 3);
               case 234 -> z >= 2 && (b <= cross || x <= span + 1 || v >= d - cross - 2);
               case 235 -> z >= f && x >= 1 + f && (v < d / 2 || u < w / 2 || b <= cross);
               case 300 -> v >= (f == 0 ? 3 : 1) && x >= 1 && v < d - 2;
               case 301 -> u + v >= 4 && x + z >= 2 && v < d - (u < c ? 1 : 3);
               case 302 -> b <= cross || x <= span || a <= span;
               case 303 -> x + z >= 3 && v >= f * 2 && v < d - f && (u >= w / 4 || v <= d / 2);
               case 304 -> z <= cross || x <= span || b <= cross || a <= span;
               case 305 -> b <= cross || z >= 1 && (a <= span || u < w / 3 && f < 3 || u >= 2 * w / 3);
               case 310 -> v >= 2 && v < d - 1;
               case 311 -> v >= 1;
               case 312 -> f == 0 ? v >= 3 : x >= 1 && v >= 1 && v < d - 2;
               case 313 -> f == 0 ? v >= 2 : x + z >= 4 && u >= w / 4;
               case 314 -> f == 0 ? v >= d / 4 : b <= cross || a <= span || x <= 2;
               case 315 -> f == 0 ? v >= 2 : x <= span || b <= cross || v >= d - cross;
               case 320 -> u + v >= 3 + f && v >= 1 && v < d - 1 && x + z >= 2;
               case 321 -> b <= cross || x >= f && v >= f + 1 && v < d - 2;
               case 322 -> x <= span || z <= cross || b <= cross;
               case 323 -> b <= cross || u < c && v >= d / 4 || u >= c && v < 3 * d / 4;
               case 324 -> b <= cross || a <= span || x <= span || f < 2 && x + z >= 3;
               case 325 -> b <= cross || z >= 1 && (u < w / 3 && v >= f || u >= 2 * w / 3 && v < d - f || a <= span);
               case 330 -> v >= 1 && v < d - 1 && x >= 1;
               case 331 -> v >= (u < c ? 3 : 1) && v < d - 1 && x + z >= 2;
               case 332 -> b <= cross || x <= span || v >= d - cross - 1;
               case 333 -> b <= cross || z >= 1 && (u < c + 1 || f == 0 && v >= d / 3);
               case 334 -> z >= f + 1 && (a <= span || b <= cross || x <= span);
               case 335 -> z >= 1 && x >= 1 && (x <= span || z <= cross || b <= cross);
            };
         }
      } else {
         return false;
      }
   }

   public static Block cornice(StreetZone.Lot l, int f) {
      if (l.variant() >= 200) {
         return switch (type(l.variant())) {
            case 0 -> f % 2 == 0 ? Blocks.BLUE_CONCRETE : Blocks.POLISHED_ANDESITE;
            case 1 -> f == 0 ? Blocks.RED_CONCRETE : Blocks.POLISHED_DEEPSLATE;
            case 2 -> f % 2 == 0 ? Blocks.SMOOTH_QUARTZ : Blocks.OXIDIZED_COPPER;
            default -> l.variant() % 2 == 0 ? Blocks.BRICKS : Blocks.STRIPPED_SPRUCE_WOOD;
         };
      } else {
         return switch (type(l.variant())) {
            case 0 -> f == 0 ? Blocks.BLUE_CONCRETE : Blocks.SMOOTH_QUARTZ;
            case 1 -> f == 0 ? Blocks.RED_CONCRETE : Blocks.POLISHED_BLACKSTONE;
            case 2 -> f % 3 == 1 ? Blocks.CYAN_CONCRETE : Blocks.SMOOTH_QUARTZ;
            default -> l.variant() % 2 == 0 ? Blocks.DARK_OAK_PLANKS : Blocks.OXIDIZED_COPPER;
         };
      }
   }

   public static Block facade(StreetZone.Lot l, int u, int v, int band, int h, int f, boolean corner) {
      int kind = type(l.variant());
      int p = l.variant() % 10;
      int a = Math.abs(u - l.width() / 2);
      boolean pier = corner || band % (p % 2 == 0 ? 4 : 5) == 0;
      if (v == 0 && f == 0 && a <= 2) {
         return h == 2 ? cornice(l, f) : Blocks.LIGHT_BLUE_STAINED_GLASS;
      } else if (l.variant() >= 200) {
         int step = p % 2 == 0 ? 3 : 5;
         boolean jamb = corner || band % step == 0;

         return switch (kind) {
            case 0 -> a < 2
               ? Blocks.BLUE_STAINED_GLASS
               : (jamb ? Blocks.SMOOTH_QUARTZ : (h == 2 ? Blocks.LIGHT_GRAY_CONCRETE : (f % 2 == 1 ? Blocks.BLUE_STAINED_GLASS : Blocks.GRAY_STAINED_GLASS)));
            case 1 -> jamb
               ? Blocks.BRICKS
               : (h == 0 ? Blocks.POLISHED_BLACKSTONE : (h == 2 && p % 2 == 1 ? Blocks.RED_CONCRETE : Blocks.LIGHT_GRAY_STAINED_GLASS));
            case 2 -> jamb
               ? Blocks.QUARTZ_PILLAR
               : (a <= 2 ? Blocks.CYAN_STAINED_GLASS : (h == 0 && f > 0 ? Blocks.WHITE_CONCRETE : Blocks.LIGHT_BLUE_STAINED_GLASS));
            default -> jamb
               ? Blocks.STRIPPED_SPRUCE_LOG
               : (h == 0 ? Blocks.BRICKS : (h != 1 && p % 2 != 1 ? Blocks.SMOOTH_SANDSTONE : Blocks.WHITE_STAINED_GLASS));
         };
      } else if (kind == 0) {
         if (!corner && (p != 4 || band % 3 != 0)) {
            if (p % 2 == 1 && a <= 2) {
               return Blocks.BLUE_STAINED_GLASS;
            } else {
               return h != 0 && !pier ? Blocks.GRAY_STAINED_GLASS : Blocks.LIGHT_GRAY_CONCRETE;
            }
         } else {
            return Blocks.QUARTZ_PILLAR;
         }
      } else if (kind == 1) {
         if (!corner && !pier) {
            return h == 0 ? Blocks.BRICKS : (h == 1 ? Blocks.LIGHT_GRAY_STAINED_GLASS : Blocks.WHITE_CONCRETE);
         } else {
            return Blocks.RED_CONCRETE;
         }
      } else if (kind == 2) {
         if (pier) {
            return Blocks.SMOOTH_QUARTZ;
         } else if (p % 2 == 1 && a <= 2) {
            return Blocks.CYAN_STAINED_GLASS;
         } else {
            return h == 0 ? Blocks.WHITE_CONCRETE : (h == 2 && f % 2 == 0 ? Blocks.CYAN_CONCRETE : Blocks.LIGHT_BLUE_STAINED_GLASS);
         }
      } else if (p % 2 == 0) {
         return pier ? Blocks.STRIPPED_SPRUCE_LOG : (h == 1 ? Blocks.GLASS : Blocks.SMOOTH_SANDSTONE);
      } else {
         return pier ? Blocks.QUARTZ_PILLAR : (h == 0 && f > 0 ? Blocks.WHITE_CONCRETE : Blocks.CYAN_STAINED_GLASS);
      }
   }

   private static boolean bayLane(StreetZone.Lot l, int u) {
      int a = Math.abs(u - l.width() / 2);
      return a >= 3 && u > 0 && u < l.width() - 1 && a % 4 != 2;
   }

   public static boolean loadingBay(StreetZone.Lot l, int u, int v) {
      if (!bayLane(l, u)) {
         return false;
      } else if (l.variant() >= 310 && l.variant() <= 315) {
         int stop = switch (l.variant()) {
            case 311 -> 1;
            case 312 -> 3;
            default -> 2;
            case 314 -> l.depth() / 4;
         };
         return v >= 0 && v <= stop || l.variant() == 311 && v == l.depth() - 1;
      } else if (l.variant() >= 210 && l.variant() <= 215) {
         int stop = switch (l.variant()) {
            case 210 -> 2;
            case 211 -> u < l.width() / 2 ? 1 : 3;
            case 212 -> 1;
            case 213 -> Math.abs(u - l.width() / 2) <= 5 ? 3 : 1;
            case 214 -> u < l.width() / 2 ? 2 : 4;
            default -> l.depth() / 4;
         };
         return v >= 0 && v <= stop || l.variant() == 212 && v == l.depth() - 1;
      } else if (l.variant() >= 110 && l.variant() <= 115) {
         int stop = switch (l.variant()) {
            case 110, 113 -> 1;
            default -> 0;
            case 112 -> 2;
            case 115 -> l.depth() / 3;
         };
         return v >= 0 && v <= stop || l.variant() == 114 && v == l.depth() - 1;
      } else {
         return false;
      }
   }

   private ZoneCivic(StreetZone.Lot lot) {
      this.lot = lot;
      this.second = lot.variant() >= 200;
      this.w = lot.width();
      this.d = lot.depth();
      this.c = this.w / 2;
      this.m = this.d / 2;
      this.n = lot.floors();
      this.kind = type(lot.variant());
      this.p = lot.variant() % 10;
      this.s = this.p / 2;
      this.roof = 4 * this.n;
   }

   public static Map<BlockPos, BlockState> blocks(StreetZone.Lot lot) {
      ZoneCivic design = new ZoneCivic(lot);
      if (park(lot)) {
         design.garden();
      } else {
         design.building();
      }

      return design.out;
   }

   private void put(int u, int y, int v, Block b) {
      this.out.put(this.lot.pos(u, y, v), b.defaultBlockState());
   }

   private void remove(int u, int y, int v) {
      this.out.remove(this.lot.pos(u, y, v));
   }

   private void column(int u, int v, int from, int to, Block b) {
      for (int y = from; y <= to; y++) {
         this.put(u, y, v, b);
      }
   }

   private boolean floor(int u, int v, int f) {
      return inside(this.lot, u, v, f);
   }

   private void building() {
      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            int a = Math.abs(u - this.c);
            int x = Math.min(u, this.w - 1 - u);
            Block base = Blocks.SMOOTH_STONE;
            if (this.kind == 1) {
               base = a % 4 == 2 ? Blocks.WHITE_CONCRETE : Blocks.GRAY_CONCRETE;
            } else if (!this.floor(u, v, 0) && a > 3 && v > 0) {
               base = v % 6 != 0 && x % 6 != 2 ? Blocks.MOSS_BLOCK : Blocks.POLISHED_ANDESITE;
            } else if (a <= 1) {
               base = this.kind == 0 ? Blocks.LIGHT_BLUE_TERRACOTTA : Blocks.POLISHED_DIORITE;
            }

            this.put(u, -1, v, base);
            if (base == Blocks.MOSS_BLOCK && x % 6 == 0 && v % 6 == 3) {
               this.put(u, 0, v, Blocks.MOSS_BLOCK);
            }

            for (int f = 0; f < this.n; f++) {
               if (this.floor(u, v, f)) {
                  boolean side = !this.floor(u - 1, v, f) || !this.floor(u + 1, v, f);
                  boolean end = !this.floor(u, v - 1, f) || !this.floor(u, v + 1, f);
                  int y = f * 4;
                  if (f > 0 && !this.floor(u, v, f - 1)) {
                     this.put(u, y - 1, v, Blocks.SMOOTH_STONE);
                  }

                  if (!side && !end) {
                     this.furniture(u, y, v);
                  } else {
                     for (int h = 0; h < 3; h++) {
                        this.put(u, y + h, v, facade(this.lot, u, v, end ? u : v, h, f, side && end));
                     }
                  }

                  this.put(u, y + 3, v, !side && !end ? (u % 5 == 2 && v % 5 == 2 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE) : cornice(this.lot, f));
                  if (f != this.n - 1) {
                     if (!this.floor(u, v, f + 1) && (side || end)) {
                        this.put(u, y + 4, v, Blocks.LIGHT_GRAY_STAINED_GLASS);
                     }
                  } else {
                     this.cap(u, v, side || end);
                  }
               }
            }
         }
      }

      if (this.kind == 0) {
         this.police();
      }

      if (this.kind == 1) {
         this.fire();
      }

      if (this.kind == 2 || this.kind == 3) {
         this.medical();
      }

      this.entrance();
   }

   private void furniture(int u, int y, int v) {
      int a = Math.abs(u - this.c);
      if (a > 2) {
         if (this.kind == 1) {
            if (v >= this.d - 3 && this.p != 4 && (!this.second || this.p != 2) && this.lot.variant() != 311 && u % 3 != 0) {
               this.column(u, v, y, y + 1, u % 3 == 1 ? Blocks.RED_CONCRETE : Blocks.IRON_BLOCK);
            }
         } else {
            if (y == 0 && u < this.c && a <= 5 && v == this.m - 1) {
               this.put(u, y, v, this.kind == 0 ? Blocks.BLUE_CONCRETE : Blocks.STRIPPED_BIRCH_WOOD);
               if (a == 5) {
                  this.put(u, y + 1, v, Blocks.BLACK_STAINED_GLASS);
               }
            } else if (y == 0 && u > this.c && a <= 5 && v % 5 == 3) {
               this.put(u, y, v, Blocks.BIRCH_SLAB);
            } else if (y > 0 && a >= 4 && v % 5 == 2 && u % 5 != 0) {
               if (this.kind == 0) {
                  this.put(u, y, v, u % 5 == 2 ? Blocks.SPRUCE_SLAB : Blocks.SMOOTH_QUARTZ);
                  if (u % 5 == 4) {
                     this.put(u, y + 1, v, Blocks.BLACK_STAINED_GLASS);
                  }
               } else if (u % 5 == 1) {
                  this.column(u, v, y, y + 1, Blocks.LIGHT_BLUE_STAINED_GLASS);
               } else {
                  this.put(u, y, v, u % 5 == 2 ? Blocks.WHITE_CONCRETE : Blocks.QUARTZ_SLAB);
               }
            }
         }
      }
   }

   private void cap(int u, int v, boolean edge) {
      int x = Math.min(u, this.w - 1 - u);
      int z = Math.min(v, this.d - 1 - v);
      if (this.lot.variant() >= 300) {
         int a = Math.abs(u - this.c);
         int b = Math.abs(v - this.m);

         int h = switch (this.kind) {
            case 0 -> this.p % 2 == 0 ? (edge ? 1 : 0) : Math.max(0, 3 - b);
            case 1 -> this.p % 2 == 0 ? 1 + a % 4 : Math.max(1, 4 - a * 4 / this.c);
            case 2 -> edge ? 1 : (a > 1 && b > 1 ? 0 : 2);
            default -> this.p % 2 == 0 ? Math.max(1, 4 - a % 5) : Math.max(1, 4 - b);
         };

         Block cover = switch (this.kind) {
            case 0 -> edge ? Blocks.POLISHED_ANDESITE : Blocks.BLUE_STAINED_GLASS;
            case 1 -> a % 4 == 3 ? Blocks.GLASS : Blocks.IRON_BLOCK;
            case 2 -> edge ? Blocks.WHITE_CONCRETE : Blocks.LIGHT_BLUE_STAINED_GLASS;
            default -> this.p % 2 == 0 ? Blocks.DEEPSLATE_TILES : (u % 4 == 2 ? Blocks.GLASS : Blocks.OXIDIZED_COPPER);
         };
         this.column(u, v, this.roof, this.roof + h - 1, cover);
      } else if (this.second) {
         this.crown(u, v, x, z, edge);
      } else {
         if (this.kind == 1 && this.p % 2 == 0) {
            int slope = Math.min(2, Math.floorMod(u - 1, 5) / 2);

            for (int j = 0; j <= slope; j++) {
               this.put(u, this.roof + j, v, j == 2 ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.IRON_BLOCK);
            }
         } else if (this.kind == 3 && this.p % 2 == 0) {
            int rise = Math.max(0, Math.min(3, Math.min(x, z) - 1));
            this.column(u, v, this.roof, this.roof + rise, Blocks.DEEPSLATE_TILES);
         } else if (edge) {
            this.put(u, this.roof, v, this.kind == 0 ? Blocks.POLISHED_ANDESITE : cornice(this.lot, this.n - 1));
         } else if (this.p % 2 == 1 && v % 6 == 2 && x > 1) {
            this.put(u, this.roof, v, Blocks.LIGHT_BLUE_STAINED_GLASS);
         }

         if (this.kind == 3 && this.p % 2 == 1 && Math.abs(u - this.c) <= 1 && Math.abs(v - this.m) <= 1) {
            this.column(u, v, this.roof, this.roof + 1, Blocks.CYAN_STAINED_GLASS);
         }
      }
   }

   private void crown(int u, int v, int x, int z, boolean edge) {
      int a = Math.abs(u - this.c);
      int b = Math.abs(v - this.m);
      if (this.kind == 3) {
         int rise = switch (this.p) {
            case 0 -> Math.min(3, z / 2);
            case 1 -> Math.min(2, Math.min(u % 7, 6 - u % 7));
            case 2 -> Math.min(3, Math.min(u % 10, 9 - u % 10));
            case 3 -> Math.max(0, 2 - Math.max(a, b) / 2);
            case 4 -> Math.min(3, Math.min(x, z) / 2);
            default -> Math.min(2, z / 4);
         };
         this.column(u, v, this.roof, this.roof + rise, this.p % 2 == 0 ? Blocks.BRICKS : (a <= 1 ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.OXIDIZED_COPPER));
      } else if (this.kind == 1) {
         int rise = this.p % 2 == 0 ? (a % 4 == 0 ? 1 : 0) : Math.min(2, z / 2);
         this.column(u, v, this.roof, this.roof + rise, a % 4 == 0 ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.POLISHED_DEEPSLATE);
      } else if (edge) {
         this.put(u, this.roof, v, this.p % 2 == 0 ? Blocks.WHITE_CONCRETE : Blocks.LIGHT_GRAY_STAINED_GLASS);
      } else if ((this.p % 2 == 0 ? u : v) % 6 == 3) {
         this.put(u, this.roof, v, this.kind == 0 ? Blocks.BLUE_STAINED_GLASS : Blocks.CYAN_STAINED_GLASS);
      }
   }

   private void police() {
      for (int x = -2; x <= 2; x++) {
         for (int h = 0; h < 3; h++) {
            if (Math.abs(x) <= h) {
               this.put(this.c + x, 4 + h, 0, x == 0 && h > 0 ? Blocks.YELLOW_CONCRETE : Blocks.BLUE_CONCRETE);
            }
         }
      }

      if (this.second) {
         for (int x = -3; x <= 3; x++) {
            for (int v = 0; v <= 2; v++) {
               this.put(this.c + x, 3, v, Blocks.BLUE_CONCRETE);
            }
         }

         for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
               int r = Math.max(Math.abs(x), Math.abs(z));
               if (this.p % 2 != 0 || Math.abs(x) + Math.abs(z) <= 2) {
                  this.column(
                     this.c + x, this.m + z, this.roof, this.roof + (this.p % 2 == 0 ? 1 : 2), r == 2 ? Blocks.BLUE_STAINED_GLASS : Blocks.LIGHT_GRAY_CONCRETE
                  );
                  if (this.p % 2 == 1) {
                     this.put(this.c + x, this.roof + 3, this.m + z, Blocks.BLUE_CONCRETE);
                  }
               }
            }
         }

         if (this.p == 1 || this.p == 3 || this.p == 4) {
            for (int dx : new int[]{-3, 3}) {
               this.column(this.c + dx, 0, 0, 2, Blocks.QUARTZ_PILLAR);
            }
         }
      } else if (this.p % 2 == 1) {
         for (int x = -2; x <= 2; x++) {
            for (int zx = -1; zx <= 1; zx++) {
               this.column(this.c + x, this.m + zx, this.roof, this.roof + 1, Math.abs(x) == 2 ? Blocks.BLUE_CONCRETE : Blocks.LIGHT_BLUE_STAINED_GLASS);
            }
         }
      }

      int top = height(this.lot) - 1;
      this.column(this.c, this.m, this.roof, top - 1, Blocks.POLISHED_ANDESITE);
      this.put(this.c, top, this.m, Blocks.SEA_LANTERN);
      if (!this.second && this.p == 4) {
         for (int x = 1; x < this.w - 1; x += 3) {
            if (Math.abs(x - this.c) > 3) {
               this.column(x, 0, 0, 3, Blocks.QUARTZ_PILLAR);

               for (int v = 0; v <= 3; v++) {
                  this.put(x, 3, v, Blocks.SMOOTH_QUARTZ);
               }
            }
         }
      }
   }

   private void fire() {
      int top = height(this.lot) - 1;
      if (this.lot.variant() >= 300) {
         int span = switch (this.p) {
            case 1 -> 1;
            case 2 -> 3;
            default -> 2;
            case 4 -> this.d / 4;
         };

         for (int u = 0; u < this.w; u++) {
            for (int v = 0; v <= span; v++) {
               this.put(u, 3, v, v == 0 ? Blocks.RED_CONCRETE : Blocks.POLISHED_ANDESITE);
               if (v == 0 && !bayLane(this.lot, u) && Math.abs(u - this.c) >= 3) {
                  this.column(u, v, 0, 2, Blocks.BRICKS);
               }
            }
         }
      }

      for (int u = 0; u < this.w; u++) {
         for (int vx = 0; vx < this.d; vx++) {
            if (loadingBay(this.lot, u, vx)) {
               for (int y = 0; y < 3; y++) {
                  this.remove(u, y, vx);
               }

               boolean centre = Math.abs(u - this.c) % 4 == 0;
               this.put(u, 3, vx, centre ? Blocks.SEA_LANTERN : Blocks.RED_CONCRETE);
               if (this.second && vx == 0) {
                  this.put(u, -1, vx, Blocks.YELLOW_CONCRETE);
                  if (centre) {
                     this.put(u, 4, vx, Blocks.SEA_LANTERN);
                  }
               }
            }
         }
      }

      int a = this.p % 2 == 0 ? 0 : -1;

      for (int i = -1; i <= 1; i++) {
         for (int j = -1; j <= 1; j++) {
            int u = this.c + a + i;
            int vxx = this.m + j;

            for (int y = this.roof; y <= top; y++) {
               this.put(
                  u,
                  y,
                  vxx,
                  y == top
                     ? Blocks.POLISHED_BLACKSTONE
                     : (y == top - 1 ? Blocks.YELLOW_STAINED_GLASS : ((y - this.roof) % 3 == 1 ? Blocks.WHITE_CONCRETE : Blocks.RED_CONCRETE))
               );
            }
         }
      }
   }

   private void medical() {
      for (int x = -1; x <= 1; x++) {
         for (int y = 0; y < 3; y++) {
            this.put(this.c + x, 3 + y, 0, x != 0 && y != 1 ? Blocks.SEA_LANTERN : (this.kind == 2 ? Blocks.CYAN_CONCRETE : Blocks.GREEN_CONCRETE));
         }
      }

      if (this.second) {
         if (this.kind == 3) {
            if (this.p == 0 || this.p == 4) {
               int depth = this.d / 3;

               for (int x = 1; x <= this.w / 4; x++) {
                  if (x % 2 == 1) {
                     for (int v = 0; v <= depth; v++) {
                        this.put(x, 3, v, Blocks.STRIPPED_SPRUCE_WOOD);
                     }
                  }

                  this.put(x, 3, 0, Blocks.STRIPPED_SPRUCE_WOOD);
                  this.put(x, 3, depth, Blocks.STRIPPED_SPRUCE_WOOD);
                  if (x % 4 == 1) {
                     for (int v = 0; v <= depth; v += 5) {
                        this.column(x, v, 0, 2, Blocks.STRIPPED_SPRUCE_LOG);
                     }
                  }
               }
            }
         } else {
            int top = height(this.lot) - 1;

            for (int x = -2; x <= 2; x++) {
               for (int z = -2; z <= 2; z++) {
                  if (this.p % 2 != 1 || Math.abs(x) + Math.abs(z) <= 2) {
                     this.column(this.c + x, this.m + z, this.roof, top - 2, Math.abs(x) == 2 ? Blocks.SMOOTH_QUARTZ : Blocks.CYAN_STAINED_GLASS);
                     if (Math.abs(x) == 2 && Math.abs(z) == 2) {
                        this.put(this.c + x, top - 1, this.m + z, Blocks.SEA_LANTERN);
                     }
                  }
               }
            }

            for (int x = -1; x <= 1; x++) {
               for (int h = 0; h < 3; h++) {
                  if (x == 0 || h == 1) {
                     this.put(this.c + x, top - 2 + h, this.m, Blocks.CYAN_CONCRETE);
                  }
               }
            }
         }
      } else if (this.kind == 2) {
         if (this.s < 2) {
            for (int i = -2; i <= 2; i++) {
               for (int j = -1; j <= 1; j++) {
                  this.column(this.c + i, this.m + j, this.roof, this.roof + 1, Math.abs(i) == 2 ? Blocks.SMOOTH_QUARTZ : Blocks.CYAN_STAINED_GLASS);
               }
            }

            for (int i = -1; i <= 1; i++) {
               for (int y = 0; y < 3; y++) {
                  if (i == 0 || y == 1) {
                     this.put(this.c + i, this.roof + 1 + y, this.m, Blocks.CYAN_CONCRETE);
                  }
               }
            }
         } else {
            for (int x = -5; x <= 5; x++) {
               for (int zx = -5; zx <= 5; zx++) {
                  int r = x * x + zx * zx;
                  if (r <= 30) {
                     boolean mark = Math.abs(x) == 2 && Math.abs(zx) <= 3 || Math.abs(x) < 2 && zx == 0;
                     this.put(this.c + x, this.roof, this.m + zx, r >= 21 ? Blocks.YELLOW_CONCRETE : (mark ? Blocks.WHITE_CONCRETE : Blocks.GREEN_CONCRETE));
                     if (r == 25 && (x == 0 || zx == 0)) {
                        this.column(this.c + x, this.m + zx, this.roof + 1, this.roof + 2, Blocks.SEA_LANTERN);
                     }
                  }
               }
            }
         }
      }
   }

   private void entrance() {
      for (int i = 0; i < 2; i++) {
         BlockState state = (BlockState)((BlockState)(this.kind == 3 && this.p % 2 == 0 ? Blocks.SPRUCE_DOOR : Blocks.BIRCH_DOOR)
               .defaultBlockState()
               .setValue(DoorBlock.FACING, this.lot.facing()))
            .setValue(DoorBlock.HINGE, i == 0 ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT);
         this.out.put(this.lot.pos(this.c + i, 0, 0), state);
         this.out.put(this.lot.pos(this.c + i, 1, 0), (BlockState)state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
         this.put(this.c + i, 2, 0, Blocks.SEA_LANTERN);
      }

      BlockState step = (BlockState)Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, this.lot.facing().getOpposite());
      int start = (this.d - 4) / 2;

      for (int f = 0; f < this.n - 1; f++) {
         for (int i = 0; i < 4; i++) {
            this.remove(this.c + 1, 4 * f + 3, start + i);
            this.out.put(this.lot.pos(this.c + 1, 4 * f + i, start + i), step);

            for (int h = 0; h <= i; h++) {
               this.put(this.c + 2, 4 * f + h, start + i, Blocks.POLISHED_ANDESITE);
            }
         }
      }
   }

   private void garden() {
      if (this.lot.variant() >= 300) {
         this.promenade();
      } else if (this.second) {
         this.playground();
      } else {
         int cx = this.w / 4;
         int cz = this.d / 4;

         for (int u = 0; u < this.w; u++) {
            for (int v = 0; v < this.d; v++) {
               int x = Math.min(u, this.w - 1 - u);
               int z = Math.min(v, this.d - 1 - v);
               int a = Math.abs(u - this.c);
               int b = Math.abs(v - this.m);
               boolean edge = x == 0 || z == 0;
               boolean path = a <= 1 || b <= 1 || x == 2 || z == 2;
               boolean pool = false;
               Block tile = Blocks.POLISHED_DIORITE;
               switch (this.p) {
                  case 0:
                     path |= a == 3 && v >= this.m;
                     tile = Blocks.BIRCH_PLANKS;
                     break;
                  case 1:
                     pool = a * a + b * b < Math.min(this.c, this.m) * Math.min(this.c, this.m) / 2;
                     tile = Blocks.SMOOTH_QUARTZ;
                     break;
                  case 2:
                     path |= a == b;
                     tile = Blocks.BRICKS;
                     break;
                  case 3:
                     double dx = (a - cx) / (cx * 0.7);
                     double dz = (v - this.m) / (this.m * 0.7);
                     if (Math.abs(dx * dx + dz * dz - 1.0) < 0.44) {
                        path = true;
                        tile = Blocks.RED_TERRACOTTA;
                     }
                     break;
                  case 4:
                     double dxx = (u - this.c) / (0.72 * this.c);
                     double dzx = (v - this.m) / (0.7 * this.m);
                     pool = dxx * dxx + dzx * dzx < 1.0;
                     if (pool) {
                        path = b <= 1 || Math.abs(u - this.c - Math.round(2.0 * Math.sin((v - this.m) * 0.4))) <= 1L;
                        tile = Blocks.SPRUCE_PLANKS;
                     }
                     break;
                  case 5:
                     int r = Math.max(a, b);
                     if (r <= Math.min(this.c, this.m) / 2) {
                        path = true;
                        tile = Blocks.SMOOTH_SANDSTONE;
                        if (r > 2 && a > 1 && v >= this.m && r % 2 == 0) {
                           this.put(u, 0, v, Blocks.BRICK_SLAB);
                        }
                     }
               }

               if (path) {
                  this.put(u, -1, v, a == 1 && v % 6 == 2 ? Blocks.SEA_LANTERN : tile);
               } else if (pool) {
                  this.put(u, -1, v, (u + v) % 6 == 0 ? Blocks.CYAN_STAINED_GLASS : Blocks.LIGHT_BLUE_STAINED_GLASS);
               } else {
                  this.put(u, -1, v, Blocks.MOSS_BLOCK);
                  if (edge) {
                     this.put(u, 0, v, Blocks.MOSS_BLOCK);
                  } else if ((u + v) % 9 == 0) {
                     this.put(u, 0, v, Blocks.FLOWERING_AZALEA);
                  }

                  if (x == 3 && v % 5 == 0) {
                     this.put(u, 0, v, Blocks.OAK_SLAB);
                  }
               }
            }
         }

         for (int side : new int[]{-1, 1}) {
            int x = this.c + side * (this.c - 2);

            for (int z = 3; z < this.d - 2; z += 6) {
               if (Math.abs(z - this.m) > 1) {
                  this.tree(x, z);
               }
            }

            if (this.p == 0) {
               for (int zx = this.m - 2; zx <= this.m + 2; zx += 2) {
                  this.column(this.c + 4 * side, zx, 0, 3, Blocks.BAMBOO_BLOCK);
               }

               for (int zx = this.m - 2; zx <= this.m + 2; zx++) {
                  this.put(this.c + 4 * side, 4, zx, Blocks.BAMBOO_SLAB);
               }
            } else if (this.p == 1) {
               this.column(this.c + 3 * side, this.m, 0, 1, Blocks.PRISMARINE_BRICKS);
               this.put(this.c + 3 * side, 2, this.m, Blocks.SEA_LANTERN);
            } else if (this.p != 3) {
               if (this.p == 4) {
                  this.pavilion(this.c + side * cx, this.m - side * cz);
               } else if (this.p == 5) {
                  for (int zx = 4; zx < this.d - 4; zx += 6) {
                     this.tree(this.c + side * (this.c - 6), zx);
                  }
               }
            } else {
               int u = this.c + side * cx;

               for (int zx = this.m - 2; zx <= this.m + 2; zx += 4) {
                  this.column(u, zx, 0, 2, Blocks.IRON_BLOCK);
               }

               for (int zx = this.m - 2; zx <= this.m + 2; zx++) {
                  this.put(u, 3, zx, Blocks.YELLOW_CONCRETE);
               }
            }
         }

         if (this.p == 2) {
            this.pavilion(this.c, this.m);
         }

         if (this.p == 5) {
            for (int x = -5; x <= 5; x++) {
               for (int zx = this.m - 6; zx <= this.m - 3; zx++) {
                  int u = this.c + x;
                  this.put(u, -1, zx, Blocks.DARK_OAK_PLANKS);
                  if (Math.abs(x) == 5 && zx % 3 == 0) {
                     this.column(u, zx, 0, 4, Blocks.STRIPPED_SPRUCE_WOOD);
                  }

                  this.put(u, 4, zx, Blocks.RED_TERRACOTTA);
                  if (x % 2 == 0) {
                     this.put(u, 5, zx, Blocks.ACACIA_SLAB);
                  }
               }
            }
         }

         for (int i = -2; i <= 2; i++) {
            if (Math.abs(i) == 2) {
               this.column(this.c + i, 0, 0, 2, Blocks.STRIPPED_DARK_OAK_WOOD);
            }

            this.put(this.c + i, 3, 0, i == 0 ? Blocks.SEA_LANTERN : Blocks.SPRUCE_PLANKS);
         }
      }
   }

   private void playground() {
      int q = this.w / 4;

      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            int x = Math.min(u, this.w - 1 - u);
            int z = Math.min(v, this.d - 1 - v);
            int a = Math.abs(u - this.c);
            int b = Math.abs(v - this.m);
            boolean outside = x == 0 || z == 0;
            boolean path = a <= 1 || b == 0 || x == 2 || z == 2;
            Block tile = Blocks.MOSS_BLOCK;
            switch (this.p) {
               case 0 -> {
                  double dx = (u - this.c) / (0.74 * this.c);
                  double dz = (v - this.m) / (0.77 * this.m);
                  if (dx * dx + dz * dz < 1.0) {
                     tile = (u + v) % 5 == 0 ? Blocks.PRISMARINE_BRICKS : Blocks.CYAN_STAINED_GLASS;
                  }

                  if (path) {
                     tile = Blocks.BIRCH_PLANKS;
                  }
               }
               case 1 -> {
                  if (path || a == 4) {
                     tile = Blocks.BRICKS;
                  } else if (a == 3 && b <= this.m / 2) {
                     tile = Blocks.PINK_TERRACOTTA;
                  }
               }
               case 2 -> {
                  if (path || a + b == this.m) {
                     tile = Blocks.POLISHED_ANDESITE;
                  }

                  if (a <= 4 && b <= 4) {
                     tile = (u + v) % 2 == 0 ? Blocks.POLISHED_BLACKSTONE : Blocks.SMOOTH_QUARTZ;
                  }
               }
               case 3 -> {
                  if (path) {
                     tile = Blocks.SMOOTH_SANDSTONE;
                  } else if (Math.abs(a - q) <= 3 && b < this.m - 3) {
                     tile = u < this.c ? Blocks.YELLOW_TERRACOTTA : Blocks.LIGHT_BLUE_TERRACOTTA;
                  }
               }
               case 4 -> {
                  int r = Math.max(a, b) + Math.min(a, b) / 2;
                  if (path || r <= 9 || b == this.m / 2) {
                     tile = r == 6 ? Blocks.PRISMARINE_BRICKS : Blocks.POLISHED_DIORITE;
                  }

                  if (r <= 4) {
                     tile = Blocks.LIGHT_BLUE_STAINED_GLASS;
                  }
               }
               case 5 -> {
                  int j = Math.abs(a - q);
                  if (path) {
                     tile = Blocks.POLISHED_ANDESITE;
                  }

                  if (x == 3 || z == 3) {
                     tile = Blocks.RED_TERRACOTTA;
                  }

                  if (j <= 4 && b <= 8) {
                     tile = j == 4 || b == 8 || b == 0 || j + b == 3 ? Blocks.WHITE_CONCRETE : Blocks.GREEN_TERRACOTTA;
                  }
               }
            }

            this.put(u, -1, v, tile);
            if (tile == Blocks.MOSS_BLOCK) {
               if (outside) {
                  this.put(u, 0, v, Blocks.MOSS_BLOCK);
               } else if ((u + 3 * v) % 13 == 0) {
                  this.put(u, 0, v, Blocks.FLOWERING_AZALEA);
               }
            }
         }
      }

      for (int side : new int[]{-1, 1}) {
         int left = this.c + side * q;

         for (int z = 3; z < this.d - 2; z += 6) {
            if (Math.abs(z - this.m) > 1) {
               this.tree(this.c + side * (this.c - 2), z);
            }
         }

         switch (this.p) {
            case 0:
               for (int zx = this.m - 2; zx <= this.m + 2; zx += 4) {
                  this.column(this.c + 2 * side, zx, 0, 1, Blocks.DARK_OAK_PLANKS);
                  this.put(this.c + 2 * side, 2, zx, Blocks.SEA_LANTERN);
               }
               break;
            case 1:
               for (int zx = this.m - 3; zx <= this.m + 3; zx++) {
                  int u = this.c + 3 * side;
                  if ((zx - this.m) % 3 == 0) {
                     this.column(u, zx, 0, 3, Blocks.STRIPPED_DARK_OAK_WOOD);
                  }

                  this.put(u, 4, zx, Blocks.MOSS_BLOCK);
                  if ((zx - this.m) % 2 == 0) {
                     for (int i = -1; i <= 1; i++) {
                        this.put(u + i, 4, zx, Blocks.PURPUR_BLOCK);
                     }
                  }
               }
               break;
            case 2:
               for (int jx = -2; jx <= 2; jx++) {
                  int v = this.m + side * 6;
                  this.put(this.c + jx, 0, v, Blocks.SPRUCE_SLAB);
                  if (Math.abs(jx) == 2) {
                     this.column(this.c + jx, v + side, 0, 3, Blocks.STRIPPED_BIRCH_LOG);
                  }

                  for (int zx = -1; zx <= 1; zx++) {
                     this.put(this.c + jx, 4, v + side + zx, Blocks.RED_TERRACOTTA);
                  }
               }
               break;
            case 3:
               for (int ux = left - 2; ux <= left + 2; ux++) {
                  if (Math.abs(ux - left) == 2) {
                     this.column(ux, this.m, 0, 3, Blocks.RED_CONCRETE);
                  } else {
                     this.put(ux, 4, this.m - 1, Blocks.LIGHT_BLUE_CONCRETE);
                  }

                  this.put(ux, 4, this.m, Blocks.YELLOW_CONCRETE);
               }

               for (int jx = 0; jx <= 3; jx++) {
                  this.column(left, this.m - 1 - jx, 0, 3 - jx, Blocks.ORANGE_CONCRETE);
               }
               break;
            case 4:
               for (int zx = 4; zx < this.d - 3; zx += 5) {
                  this.tree(this.c + side * (this.c - 6), zx);
               }

               for (int zx = this.m - 3; zx <= this.m + 3; zx++) {
                  if (zx % 3 == 0) {
                     this.column(left, zx, 0, 3, Blocks.STRIPPED_SPRUCE_WOOD);
                  }

                  this.put(left, 4, zx, Blocks.SPRUCE_PLANKS);

                  for (int i = -1; i <= 1; i++) {
                     this.put(left + i, 5, zx, Blocks.DEEPSLATE_TILES);
                  }
               }
               break;
            case 5:
               for (int jx : new int[]{-1, 1}) {
                  int zx = this.m + jx * 8;
                  this.column(left, zx, 0, 3, Blocks.IRON_BLOCK);
                  this.put(left, 3, zx - jx, Blocks.ORANGE_CONCRETE);

                  for (int h = 3; h <= 4; h++) {
                     for (int i = -1; i <= 1; i++) {
                        this.put(left + i, h, zx, Blocks.WHITE_CONCRETE);
                     }
                  }

                  this.column(this.c + side * (this.c - 4), zx, 0, 7, Blocks.GRAY_CONCRETE);

                  for (int i = -1; i <= 1; i++) {
                     this.put(this.c + side * (this.c - 4) + i, 8, zx, Blocks.SEA_LANTERN);
                  }
               }
         }
      }

      if (this.p == 4) {
         this.column(this.c, this.m, 0, 7, Blocks.CYAN_STAINED_GLASS);

         for (int k = -1; k <= 1; k++) {
            for (int jx = -1; jx <= 1; jx++) {
               this.put(this.c + k, 5, this.m + jx, Blocks.LIGHT_BLUE_STAINED_GLASS);
            }
         }

         this.put(this.c, 8, this.m, Blocks.SEA_LANTERN);
      }

      for (int i : new int[]{-2, 2}) {
         this.column(this.c + i, 0, 0, 1, Blocks.BRICKS);
         this.put(this.c + i, 2, 0, Blocks.SEA_LANTERN);
      }
   }

   private void promenade() {
      int offset = Math.max(3, this.w / 4);

      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            int x = Math.min(u, this.w - 1 - u);
            int z = Math.min(v, this.d - 1 - v);
            int a = Math.abs(u - this.c);
            int b = Math.abs(v - this.m);
            boolean walk = a <= 1 || b <= 1 || x == 2 || z == 2;

            boolean basin = switch (this.p) {
               case 0 -> b <= 2 && x > 0;
               case 1 -> false;
               case 2 -> x > 3 && a >= 2 && b <= this.m / 2;
               case 3 -> Math.abs(u - this.c - (int)Math.round(3.0 * Math.sin(v * 0.4))) <= 2;
               case 4 -> Math.abs(a - offset) <= 2 && b < this.m / 2;
               default -> (double)(a * a) / (this.c * this.c) + (double)(b * b) / (this.m * this.m) < 0.45;
            };
            if (this.p == 1 || this.p == 4) {
               walk |= a + b == Math.min(this.c, this.m) - 1;
            }

            if (this.p == 5) {
               walk |= a == offset || b == this.m / 2;
            }

            Block ground = walk ? (basin ? Blocks.SPRUCE_PLANKS : Blocks.POLISHED_DIORITE) : (basin ? Blocks.CYAN_STAINED_GLASS : Blocks.MOSS_BLOCK);
            this.put(u, -1, v, ground);
            if (ground == Blocks.MOSS_BLOCK) {
               if (x == 0 || z == 0) {
                  this.put(u, 0, v, Blocks.MOSS_BLOCK);
               } else if ((u + v) % 7 == 1) {
                  this.put(u, 0, v, Blocks.FLOWERING_AZALEA);
               }
            }

            if (walk && b == 1 && a % 5 == 3) {
               this.put(u, -1, v, Blocks.SEA_LANTERN);
            }
         }
      }

      for (int side : new int[]{-1, 1}) {
         int x = this.c + side * offset;

         for (int v = 3; v < this.d - 2; v += 6) {
            if (Math.abs(v - this.m) > 1) {
               this.tree(this.c + side * (this.c - 2), v);
            }
         }

         switch (this.p) {
            case 0:
               for (int vx = this.m - 2; vx <= this.m + 2; vx++) {
                  if (vx != this.m) {
                     this.column(this.c + side * 2, vx, 0, vx % 2 == 0 ? 1 : 0, Blocks.BAMBOO_BLOCK);
                     this.put(this.c + side * 2, vx % 2 == 0 ? 2 : 1, vx, Blocks.BAMBOO_SLAB);
                  }
               }
               break;
            case 1:
               this.arcade(x, this.m, 2, Blocks.CHERRY_PLANKS);
               break;
            case 2:
               this.arcade(x, this.m, this.m - 3, Blocks.DEEPSLATE_TILES);

               for (int vx = this.m - 2; vx <= this.m + 2; vx += 4) {
                  this.put(x - side, 0, vx, Blocks.SPRUCE_SLAB);
               }

               this.column(x, this.m, 5, 7, Blocks.OXIDIZED_COPPER);
               break;
            case 3:
               this.pavilion(x, this.m + side * (this.m / 2));
               break;
            case 4:
               for (int vxx = 3; vxx <= this.d - 3; vxx += 6) {
                  this.tree(x + side * 4, vxx);
               }

               this.column(x, this.m, 0, 7, Blocks.QUARTZ_PILLAR);

               for (int i = -2; i <= 2; i++) {
                  this.put(x + i, 7, this.m, Blocks.QUARTZ_SLAB);
               }

               this.put(x, 8, this.m, Blocks.SEA_LANTERN);
               break;
            case 5:
               this.arcade(x, this.m, this.m / 2, Blocks.DARK_PRISMARINE);
               this.pavilion(x, this.m + side * (this.m / 2));
               this.put(x, 8, this.m + side * (this.m / 2), Blocks.SEA_LANTERN);
         }
      }

      for (int side : new int[]{-2, 2}) {
         this.column(this.c + side, 0, 0, 2, Blocks.SMOOTH_SANDSTONE);
         this.put(this.c + side, 3, 0, Blocks.SEA_LANTERN);
      }
   }

   private void arcade(int x, int z, int half, Block roofBlock) {
      for (int v = z - half; v <= z + half; v++) {
         for (int i = -1; i <= 1; i++) {
            if (i != 0 && (Math.abs(v - z) == half || (v - z) % 5 == 0)) {
               this.column(x + i, v, 0, 3, Blocks.STRIPPED_SPRUCE_LOG);
            }

            this.put(x + i, 4, v, i == 0 && v % 3 == 0 ? Blocks.SEA_LANTERN : roofBlock);
         }
      }
   }

   private void tree(int x, int z) {
      int top = this.p < 2 ? 5 : 6;
      this.column(x, z, 0, top - 2, Blocks.STRIPPED_OAK_LOG);

      for (int u = -1; u <= 1; u++) {
         for (int v = -1; v <= 1; v++) {
            this.put(x + u, top - 1, z + v, this.p == 2 ? Blocks.PINK_WOOL : Blocks.MOSS_BLOCK);
            if (Math.abs(u) + Math.abs(v) <= 1) {
               this.put(x + u, top, z + v, this.p == 2 ? Blocks.PINK_WOOL : Blocks.MOSS_BLOCK);
            }
         }
      }
   }

   private void pavilion(int x, int z) {
      for (int u = -3; u <= 3; u++) {
         for (int v = -3; v <= 3; v++) {
            int a = Math.max(Math.abs(u), Math.abs(v));
            if (a <= 2) {
               this.put(x + u, -1, z + v, Blocks.SPRUCE_PLANKS);
            }

            if (Math.abs(u) == 2 && Math.abs(v) == 2) {
               this.column(x + u, z + v, 0, 3, Blocks.RED_TERRACOTTA);
            }

            this.column(x + u, z + v, 4, 7 - a, a == 0 ? Blocks.OXIDIZED_COPPER : Blocks.DEEPSLATE_TILES);
         }
      }
   }
}
