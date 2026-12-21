package com.sora.splineroads.editor;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class ZoneBuildings {
   private static final String[][] TYPES = new String[][]{
      {
            "坡顶独栋",
            "双山墙联排",
            "侧院宅",
            "露台别墅",
            "木屋",
            "花架小宅",
            "四坡庭屋",
            "车库住宅",
            "暖房别墅",
            "门廊乡居",
            "交叉坡屋",
            "半庭叠宅",
            "格子町屋",
            "寄栋庭居",
            "入母屋邸",
            "徽派马头墙宅",
            "合院门楼宅",
            "重檐翘角宅",
            "山墙木构宅",
            "法式阁楼宅",
            "英伦双墅",
            "庭木玄关宅",
            "车棚晒台宅",
            "错坡双翼宅",
            "并列山墙宅",
            "木格露台宅",
            "转角平屋",
            "平顶堂屋楼",
            "带厢房村宅",
            "围院晒场宅",
            "退台坡顶楼",
            "三层明梯楼",
            "双开间晒台楼",
            "蝶顶双庭宅",
            "采光廊排屋",
            "花园退台宅",
            "折角书斋宅"
      },
      {
            "阳台板楼",
            "收顶公寓塔",
            "裙房住宅",
            "阶梯公寓",
            "双翼住宅",
            "错层公寓",
            "中廊花园公寓",
            "八角点式高层",
            "外廊住宅",
            "高低叠楼",
            "弧退台公寓",
            "风车形公寓",
            "通廊阳台公寓",
            "折角阶梯住宅",
            "十字景观塔",
            "联体花园住宅",
            "锯齿阳台公寓",
            "对角双庭住宅",
            "连桥叠台公寓",
            "腰庭公寓塔"
      },
      {
            "雨棚小店",
            "街角橱窗店",
            "餐厅",
            "拱廊市场",
            "茶馆",
            "天窗书店",
            "石拱面包房",
            "花市温室",
            "汽修店",
            "露台咖啡馆",
            "雨廊生鲜店",
            "街角药房",
            "暖帘食堂",
            "檐廊茶寮",
            "入母屋旅店",
            "徽州老号",
            "门楼客栈",
            "重檐酒楼",
            "木架糕点屋",
            "拱窗咖啡馆",
            "双尖顶花店",
            "廊柱面馆",
            "花庭玻璃店",
            "灯塔书屋",
            "弧檐甜品店"
      },
      {
            "百货大楼",
            "转角商厦",
            "商业综合体",
            "退台商场",
            "中庭商厦",
            "连廊商城",
            "中央百货",
            "玻璃穹顶购物中心",
            "双翼商业广场",
            "屋顶花园商城",
            "巨幕影城",
            "会展商业中心",
            "骑楼百货",
            "层台美食广场",
            "拱顶商廊",
            "花园中庭百货",
            "阶梯灯廊商城",
            "双庭集市",
            "十字天街",
            "扇面剧场商厦"
      },
      {
            "坡顶仓库",
            "锯齿工场",
            "烟囱厂房",
            "装卸货站",
            "双跨仓库",
            "设备车间",
            "多门物流库",
            "冷链货站",
            "双坞配送库",
            "高窗装配厂",
            "筒仓磨坊",
            "连跨货棚",
            "货运分拨库",
            "桁架联营厂",
            "筒仓储运站",
            "采光检修库",
            "双脊分拣厂",
            "横跨冷库",
            "灯笼顶机修厂",
            "阶梯装卸厂"
      },
      {
            "横窗办公楼",
            "写字塔",
            "园区双翼楼",
            "空中花园楼",
            "切角玻璃楼",
            "错体办公楼",
            "金融双翼塔",
            "切角水晶塔",
            "斜冠总部塔",
            "竖肋幕墙塔",
            "阶梯双塔楼",
            "空中连廊塔",
            "庭院研发楼",
            "叠院办公楼",
            "灯冠幕墙塔",
            "斜顶双帆塔",
            "内院设计所",
            "悬厅办公楼",
            "折面商务塔",
            "空中环廊大厦"
      },
      {"白墙山屋", "瓦顶廊舍", "折脊谷仓屋", "暖房农宅", "双坡晒廊农舍", "前院风窗谷仓"}
   };
   public static final int NEW_STYLE = 6;
   private static final int[][] CAPS = new int[][]{
      {5, 3, 1, 3, 5, 3, 4, 4, 3, 3, 4, 3, 4, 4, 5, 6, 4, 5, 6, 4, 5, 3, 3, 3, 4, 2, 3, 2, 3, 3, 3, 3, 4, 4, 5, 3, 4},
      {2, 4, 2, 2, 2, 2, 3, 4, 2, 3, 2, 3, 3, 4, 5, 3, 3, 4, 3, 5},
      {1, 2, 2, 2, 4, 2, 5, 3, 2, 3, 2, 4, 4, 4, 5, 6, 4, 5, 6, 4, 5, 3, 4, 6, 4},
      {2, 2, 3, 2, 3, 2, 5, 5, 4, 3, 4, 5, 4, 3, 5, 4, 4, 4, 5, 5},
      {4, 3, 6, 1, 3, 3, 2, 3, 4, 4, 7, 3, 3, 4, 6, 4, 4, 3, 5, 4},
      {3, 5, 2, 3, 3, 3, 5, 7, 6, 5, 4, 5, 3, 3, 6, 7, 3, 4, 6, 6}
   };
   private final StreetZone.Lot lot;
   private final StreetZone.Use use;
   private final int w;
   private final int d;
   private final int c;
   private final int k;
   private final int n;
   private final int flight;
   private final int rise;
   private final Map<BlockPos, BlockState> out = new LinkedHashMap<>();
   private final Block wall;
   private final Block frame;
   private final Block accent;
   private final Block glass;
   private final ZoneHomes home;
   private final ZoneSeries series;

   public static String family(StreetZone.Use use, int variant) {
      return TYPES[use.ordinal()][variant];
   }

   public static String family(StreetZone.Lot lot) {
      if (lot.variant() < 0) {
         return CustomBuildings.get(lot.variant()).name();
      } else if (HubBuildings.isHub(lot.variant())) {
         return HubBuildings.family(lot.variant());
      } else {
         return lot.variant() >= 100 ? ZoneCivic.family(lot) : TYPES[lot.use().ordinal()][lot.variant()];
      }
   }

   public static int families(StreetZone.Use use) {
      return use == StreetZone.Use.FARM ? selectionCount(use) : 12;
   }

   public static int selectionCount(StreetZone.Use use) {
      return TYPES[use.ordinal()].length;
   }

   static boolean newDesign(StreetZone.Use use, int variant) {
      if (variant < 100) {
         if (variant >= switch (use) {
            case HOME -> 33;
            case SHOP -> 21;
            case FARM -> 4;
            default -> 16;
         }) {
            return true;
         }
      }

      return false;
   }

   private static int pitch(StreetZone.Lot lot) {
      return lot.use() == StreetZone.Use.FACTORY && lot.floors() == 1 ? 7 : 4;
   }

   public static int height(StreetZone.Lot lot) {
      int top = 0;

      for (StreetZone.Lot part : lot.members()) {
         top = Math.max(top, roofHeight(part));
      }

      return top;
   }

   public static int roofHeight(StreetZone.Lot lot) {
      if (lot.variant() < 0) {
         return CustomBuildings.get(lot.variant()).height();
      } else if (HubBuildings.isHub(lot.variant())) {
         return HubBuildings.height(lot.variant());
      } else if (lot.variant() >= 100) {
         return ZoneCivic.height(lot);
      } else if (ZoneFarm.isFarm(lot)) {
         return switch (lot.variant()) {
            case 4 -> 6;
            case 5 -> 8;
            default -> 9;
         };
      } else {
         return pitch(lot) * lot.floors() + CAPS[lot.use().ordinal()][lot.variant()];
      }
   }

   public static Map<BlockPos, BlockState> blocks(StreetZone.Lot lot) {
      if (ZoneFarm.isFarm(lot)) {
         return ZoneFarm.blocks(lot);
      } else if (lot.wings().isEmpty()) {
         return memberBlocks(lot);
      } else {
         Map<BlockPos, BlockState> combined = new LinkedHashMap<>();

         for (StreetZone.Lot member : lot.members()) {
            combined.putAll(memberBlocks(member));
         }

         return combined;
      }
   }

   static Map<BlockPos, BlockState> memberBlocks(StreetZone.Lot member) {
      if (member.variant() < 0) {
         return CustomBuildings.blocks(member);
      } else if (HubBuildings.isHub(member.variant())) {
         return HubBuildings.build(member);
      } else if (member.variant() >= 100) {
         return ZoneAngle.rotate(member, ZoneCivic.blocks(member));
      } else {
         ZoneBuildings b = new ZoneBuildings(member);
         b.build();
         return ZoneAngle.rotate(member, b.out);
      }
   }

   ZoneBuildings(StreetZone.Lot lot) {
      this.lot = lot;
      this.use = lot.use();
      this.k = lot.variant();
      this.n = lot.floors();
      this.w = lot.width();
      this.d = lot.depth();
      this.c = this.w / 2;
      this.rise = pitch(lot);
      this.flight = (this.d - 4) / 2;
      int p = Math.floorMod(lot.seed(), 4);
      this.series = newDesign(this.use, this.k) && this.use != StreetZone.Use.FARM ? new ZoneSeries(lot, this.out) : null;
      this.home = this.use == StreetZone.Use.HOME && this.k >= 21 && this.k < 33 ? new ZoneHomes(lot, this.out, p) : null;
      if (this.home != null) {
         this.frame = this.home.trim;
         this.wall = this.home.wall;
         this.accent = this.home.tile;
         this.glass = this.home.glass;
      } else if (this.regional()) {
         boolean jp = this.k < 15;
         boolean cn = this.k < 18 && !jp;
         this.wall = jp
            ? Blocks.SMOOTH_SANDSTONE
            : (cn ? Blocks.WHITE_CONCRETE : pick(p, Blocks.CALCITE, Blocks.BRICKS, Blocks.SMOOTH_SANDSTONE, Blocks.WHITE_TERRACOTTA));
         this.frame = jp
            ? pick(p, Blocks.DARK_OAK_PLANKS, Blocks.STRIPPED_SPRUCE_LOG, Blocks.SPRUCE_PLANKS, Blocks.STRIPPED_DARK_OAK_LOG)
            : (
               cn
                  ? pick(p, Blocks.RED_TERRACOTTA, Blocks.DARK_OAK_PLANKS, Blocks.STRIPPED_MANGROVE_LOG, Blocks.STRIPPED_SPRUCE_LOG)
                  : (this.k == 19 ? Blocks.SMOOTH_QUARTZ : Blocks.STRIPPED_DARK_OAK_LOG)
            );
         this.accent = jp
            ? Blocks.DEEPSLATE_TILES
            : (cn ? Blocks.POLISHED_DEEPSLATE : (this.k == 19 ? Blocks.DEEPSLATE_BRICKS : (this.k == 20 ? Blocks.BRICKS : Blocks.RED_TERRACOTTA)));
         this.glass = jp ? Blocks.WHITE_STAINED_GLASS : (cn ? Blocks.LIGHT_GRAY_STAINED_GLASS : Blocks.LIGHT_BLUE_STAINED_GLASS);
      } else {
         this.wall = switch (this.use) {
            case HOME, FARM -> this.k == 4
               ? Blocks.SPRUCE_PLANKS
               : pick(p, Blocks.WHITE_TERRACOTTA, Blocks.SMOOTH_SANDSTONE, Blocks.BRICKS, Blocks.BIRCH_PLANKS);
            case SHOP -> pick(p, Blocks.SMOOTH_SANDSTONE, Blocks.WHITE_TERRACOTTA, Blocks.BRICKS, Blocks.SMOOTH_QUARTZ);
            case APARTMENT -> pick(p, Blocks.WHITE_CONCRETE, Blocks.SMOOTH_SANDSTONE, Blocks.BRICKS, Blocks.LIGHT_GRAY_CONCRETE);
            case MALL -> pick(p, Blocks.SMOOTH_QUARTZ, Blocks.LIGHT_GRAY_CONCRETE, Blocks.WHITE_CONCRETE, Blocks.SMOOTH_SANDSTONE);
            case FACTORY -> pick(p, Blocks.BRICKS, Blocks.LIGHT_GRAY_CONCRETE, Blocks.STONE_BRICKS, Blocks.CYAN_TERRACOTTA);
            case OFFICE -> pick(p, Blocks.SMOOTH_QUARTZ, Blocks.POLISHED_ANDESITE, Blocks.LIGHT_GRAY_CONCRETE, Blocks.GRAY_CONCRETE);
         };

         this.frame = switch (this.use) {
            case HOME, SHOP -> this.k == 4
               ? Blocks.DARK_OAK_LOG
               : pick(p, Blocks.STRIPPED_SPRUCE_LOG, Blocks.DARK_OAK_PLANKS, Blocks.SMOOTH_SANDSTONE, Blocks.STRIPPED_OAK_LOG);
            default -> p == 3 ? Blocks.SMOOTH_QUARTZ : Blocks.GRAY_CONCRETE;
            case APARTMENT -> pick(p, Blocks.GRAY_CONCRETE, Blocks.BROWN_TERRACOTTA, Blocks.SMOOTH_QUARTZ, Blocks.WHITE_CONCRETE);
            case FACTORY -> Blocks.POLISHED_DEEPSLATE;
         };

         this.accent = switch (this.use) {
            case HOME -> pick(p, Blocks.BRICKS, Blocks.DARK_PRISMARINE, Blocks.DEEPSLATE_TILES, Blocks.SPRUCE_PLANKS);
            default -> pick(p, Blocks.RED_CONCRETE, Blocks.DARK_PRISMARINE, Blocks.ORANGE_CONCRETE, Blocks.BLUE_CONCRETE);
            case APARTMENT -> pick(p, Blocks.STRIPPED_ACACIA_LOG, Blocks.WHITE_CONCRETE, Blocks.DARK_OAK_PLANKS, Blocks.DARK_PRISMARINE);
            case FACTORY -> Blocks.YELLOW_CONCRETE;
            case OFFICE -> pick(p, Blocks.CYAN_CONCRETE, Blocks.OXIDIZED_COPPER, Blocks.BLUE_TERRACOTTA, Blocks.LIGHT_BLUE_CONCRETE);
         };

         this.glass = switch (this.use) {
            case HOME, SHOP -> Blocks.GLASS;
            case FACTORY -> Blocks.LIGHT_GRAY_STAINED_GLASS;
            default -> pick(p, Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.CYAN_STAINED_GLASS, Blocks.GRAY_STAINED_GLASS, Blocks.BLUE_STAINED_GLASS);
         };
      }
   }

   private static Block pick(int i, Block a, Block b, Block c, Block d) {
      return i == 0 ? a : (i == 1 ? b : (i == 2 ? c : d));
   }

   private void put(int u, int h, int v, Block b) {
      this.out.put(this.lot.pos(u, h, v), b.defaultBlockState());
   }

   private void build() {
      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            this.put(u, -1, v, Blocks.SMOOTH_STONE);
         }
      }

      for (int f = 0; f < this.n; f++) {
         this.storey(f);
      }

      if (this.home == null) {
         this.rooftop();
      } else {
         this.home.finish(this);
      }

      this.access();
   }

   boolean inside(int u, int v, int f) {
      if (u >= 0 && u < this.w && v >= 0 && v < this.d && f >= 0 && f < this.n) {
         int x = Math.min(u, this.w - 1 - u);
         int z = Math.min(v, this.d - 1 - v);
         int a = Math.abs(u - this.c);
         if (this.k >= 100) {
            return ZoneCivic.inside(this.lot, u, v, f);
         } else if (u < this.c - 1 || u > this.c + 2 || v > this.flight + 5 || v < this.flight - 2 && f != 0) {
            if (this.home != null) {
               return this.home.room(u, v, f);
            } else if (this.series != null) {
               return this.series.room(u, v, f, x, z, a, this.dock());
            } else if (this.k >= 12) {
               return this.form(u, v, f, x, z, a);
            } else {
               return switch (this.use) {
                  case HOME, FARM -> {
                     switch (this.k) {
                        case 0:
                           yield x > 0 && v < this.d - 1;
                        case 1:
                           yield u >= this.c || v > 0;
                        case 2:
                           yield u >= this.c - 1 || z < this.d / 3;
                        case 3:
                           yield f == 0 ? u < this.w - 2 : u >= 2 && v >= 2;
                        case 4:
                           yield x > 0 && z > 0;
                        case 5:
                           yield u >= this.c - 1 || v >= this.d / 3;
                        case 6:
                           yield x + z >= 2;
                        case 7:
                           yield u >= this.c - 1 || f == 0 && v >= 2;
                        case 8:
                           yield u < this.c + 2 || v >= 2 && v < this.d - 2;
                        case 9:
                           yield v >= 2 && x >= 1;
                        case 10:
                           yield a <= this.w / 4 || Math.abs(v - this.d / 2) <= this.d / 4;
                        default:
                           yield f == 0 ? u + v >= 4 : u + v >= 6 && x >= 1 && v < this.d - 1;
                     }
                  }
                  case SHOP -> {
                     switch (this.k) {
                        case 0:
                           yield a <= 1 || v > 0;
                        case 1:
                           yield u + v >= 3;
                        case 2:
                           yield x + z >= 2 && v < this.d - 1;
                        case 3:
                           yield a <= 1 || v >= 2;
                        case 4:
                           yield x > 0 && z > 0;
                        case 5:
                           yield u < this.w - 2 || v >= this.d / 2;
                        case 6:
                           yield x >= 1 && v < this.d - 1;
                        case 7:
                           yield v > 0 && x + z >= 2;
                        case 8:
                           yield u >= this.c - 1 || v >= 2;
                        case 9:
                           yield u < this.w - 3 || v >= this.d / 3;
                        case 10:
                           yield v >= 2 && v < this.d - 1;
                        default:
                           yield this.w - 1 - u + v >= 4;
                     }
                  }
                  case APARTMENT -> {
                     switch (this.k) {
                        case 0:
                           yield z >= (this.d >= 12 ? 2 : 1) || a <= 1;
                        case 1:
                           yield x + z >= (f == this.n - 1 ? 4 : 2) && x >= (f == this.n - 1 ? 1 : 0);
                        case 2:
                           yield f <= 1 || x >= 2 && z >= 2;
                        case 3:
                           yield u >= f * 4 / this.n && v >= f * 4 / this.n;
                        case 4:
                           yield x < this.w / 3 || z >= 2;
                        case 5:
                           yield x + z > 0 && (f / 2 % 2 == 0 ? u < this.w - 2 : u >= 2);
                        case 6:
                           yield Math.abs(v - this.d / 2) < this.d / 4 || z >= 1 && x >= 2;
                        case 7:
                           yield x + z >= Math.min(this.w, this.d) / 3 && (f < this.n - 1 || x * z > 0);
                        case 8:
                           yield v >= 2 && u < this.w - 1;
                        case 9:
                           yield f <= this.n / 2 || u >= this.c - 1 && v >= 1;
                        case 10:
                           yield x + z >= 1 + 4 * f / this.n && z >= 2 * f / this.n;
                        default:
                           yield this.pinwheel(u, v);
                     }
                  }
                  case MALL -> {
                     switch (this.k) {
                        case 0:
                           yield z > 0 || a <= 1 || x <= 1;
                        case 1:
                           yield x + z >= Math.min(4, this.c - 1);
                        case 2:
                           yield u < this.c || f < this.n - 1 || v >= this.d / 2;
                        case 3:
                           yield x >= f && v >= 2 * f;
                        case 4:
                           yield z < this.d / 4 || u < this.w - 3;
                        case 5:
                           yield x < this.w / 3 || z > 1;
                        case 6:
                           yield v >= 2 || x <= 1 || a <= 2;
                        case 7:
                           yield x + z >= Math.min(this.w, this.d) / 4;
                        case 8:
                           yield x < this.w / 3 || v >= this.d / 3 || f == 1;
                        case 9:
                           yield f < this.n - 2 || x >= f - (this.n - 3) && z >= f - (this.n - 3);
                        case 10:
                           yield f == 0 || u >= 2 && v < this.d - 2;
                        default:
                           yield x > 0 && z >= 1 || a <= 2;
                     }
                  }
                  case FACTORY -> {
                     switch (this.k) {
                        case 0:
                           yield v < this.d - 1;
                        case 1:
                           yield u < this.w - 1;
                        case 2:
                           yield u >= 3 || v >= 2;
                        case 3:
                           yield u <= this.c + 1 || v >= this.d / 3;
                        case 4:
                           yield u < this.c || v > 0;
                        case 5:
                           yield x > 0 || v < this.d / 2;
                        case 6:
                           yield v >= 3;
                        case 7:
                           yield u >= this.c - 1 || v >= 3;
                        case 8:
                           yield v >= this.d / 3;
                        case 9:
                           yield v >= 1 && v < this.d - 1;
                        case 10:
                           yield u >= 3 || v < this.d / 2;
                        default:
                           yield v >= 2;
                     }
                  }
                  case OFFICE -> {
                     switch (this.k) {
                        case 0:
                           yield x + z >= 1;
                        case 1:
                           yield x >= f * 2 / this.n && z >= f * 2 / this.n && x + z >= 2;
                        case 2:
                           yield z >= this.d / 4 || x < this.w / 3;
                        case 3:
                           yield x >= f * 3 / this.n && v >= f * 4 / this.n;
                        case 4:
                           yield x + z >= Math.min(this.c - 1, 4);
                        case 5:
                           yield f < this.n / 2 ? u < this.w - 2 && v < this.d - 1 : u >= 2 && v >= 1;
                        case 6:
                           yield f < 2 || x < this.w / 3 || z >= 2;
                        case 7:
                           yield x + z >= Math.min(this.w, this.d) / 3 && (f < this.n - 2 || x > 0 && z > 0);
                        case 8:
                           yield x + z >= 2 && u >= 4 * f / this.n && v < this.d - f * 2 / this.n;
                        case 9:
                           yield f == 0 || x > 0 && z > 0;
                        case 10:
                           yield f < 2 || u >= this.c - 1 && v < this.d - 2 || f < 3 * this.n / 4 && x >= 1 && v >= 2;
                        default:
                           yield f == 0 || f % 4 == 3 || v >= this.d / 3 || x < this.w / 4;
                     }
                  }
               };
            }
         } else {
            return true;
         }
      } else {
         return false;
      }
   }

   private boolean regional() {
      return (this.use == StreetZone.Use.HOME || this.use == StreetZone.Use.SHOP) && this.k >= 12 && this.k <= 20;
   }

   private boolean form(int u, int v, int f, int x, int z, int a) {
      int b = Math.abs(v - this.d / 2);
      if (this.regional()) {
         boolean shop = this.use == StreetZone.Use.SHOP;

         return switch (this.k) {
            case 12 -> v >= (shop ? 2 : 1) && v < this.d - 1;
            case 13 -> x > 0 && z > 0 && (shop ? u <= this.c || v > 2 : v < this.d - 2);
            case 14 -> x > 0 && z > 0 && (u >= this.c || v >= this.d / 3 || shop && f == 0);
            case 15 -> x == 0 || v >= (shop ? 1 : 2);
            case 16 -> x < this.w / 4 || v >= this.d / 3 || f == 0 && a <= 2;
            case 17 -> x + z > 2 && x > 0 && z > 0 && (f == 0 || x >= 2 && v >= 2);
            case 18 -> x > 0 && v >= (shop ? 2 : 1);
            case 19 -> x + z >= 3 && (v > 1 || x >= 2 && a <= 2);
            default -> u <= this.c - 2 || v >= (shop ? 2 : 1) || f == 0 && a == this.w / 4;
         };
      } else {
         return switch (this.use) {
            case APARTMENT -> {
               switch (this.k) {
                  case 12:
                     yield z >= 2 || u % 6 == 0;
                  case 13:
                     yield u >= f * (this.w / 3) / this.n && (u >= this.w / 3 || v <= this.d * 2 / 3) && v >= f * 3 / this.n;
                  case 14:
                     yield (a <= this.w / 4 || b <= this.d / 4) && x + z >= 2;
                  default:
                     yield x < this.w / 3 || b <= this.d / 4 || f % 4 == 0 && v > 0;
               }
            }
            case MALL -> {
               switch (this.k) {
                  case 12:
                     yield (f != 0 || v >= 3) && (f != this.n - 1 || x >= 1);
                  case 13:
                     yield x >= f * (this.w / 4) / this.n && v >= f * (this.d / 2) / this.n;
                  case 14:
                     yield a <= this.w / 4 || z > 0 && x + z >= Math.min(this.w, this.d) / 4;
                  default:
                     yield x < this.w / 4 || b <= this.d / 4 || f < 2;
               }
            }
            case FACTORY -> {
               switch (this.k) {
                  case 12:
                     yield v >= this.dock();
                  case 13:
                     yield u >= 2 || z > 1;
                  case 14:
                     yield x + z >= 2 && u + v >= this.w / 4;
                  default:
                     yield v >= this.dock() && v < this.d - 1;
               }
            }
            case OFFICE -> {
               switch (this.k) {
                  case 12:
                     yield x < this.w / 3 || v >= this.d / 3 && v < this.d - 1;
                  case 13:
                     yield f < this.n / 2 ? x + z >= 2 : v >= this.d / 4 && u >= this.w / 4;
                  case 14:
                     yield x + z >= f * (Math.min(this.w, this.d) / 3) / this.n && (f < this.n - 2 || x > 0 && z > 0);
                  default:
                     yield f < 2 || x + z >= 2 && (x < this.w / 3 || b <= this.d / 5);
               }
            }
            default -> throw new IllegalArgumentException("未知楼型");
         };
      }
   }

   private Block frontage(int u, int v, int axis, int h, int f, boolean corner, int a) {
      boolean pier = axis % 4 == 0 || corner;
      if (this.regional()) {
         boolean shop = this.use == StreetZone.Use.SHOP && f == 0;
         if (this.k != 15 || u != 0 && u != this.w - 1) {
            if (this.k < 15) {
               if (corner || axis % (this.k == 12 ? 2 : 3) == 0) {
                  return this.frame;
               } else if (h == 0) {
                  return shop ? Blocks.SPRUCE_PLANKS : this.frame;
               } else {
                  return h != 1 && this.k != 12 ? this.wall : this.glass;
               }
            } else if (this.k < 18) {
               if (!pier && (this.k != 16 || v != 0 || a != 2)) {
                  if (h == 2) {
                     return this.k == 17 ? Blocks.DARK_PRISMARINE : this.wall;
                  } else {
                     return !shop && h != 1 ? (this.k == 15 ? Blocks.STONE_BRICKS : this.wall) : this.glass;
                  }
               } else {
                  return this.frame;
               }
            } else if (this.k == 19) {
               if (h == 2 && axis % 4 == 2) {
                  return Blocks.SMOOTH_QUARTZ;
               } else {
                  return corner ? this.frame : (pier ? this.wall : this.glass);
               }
            } else if (!corner && axis % 3 != 0 && (this.k != 18 || h != 2)) {
               if (h == 0 && !shop) {
                  return this.wall;
               } else {
                  return this.k == 20 && h == 2 ? this.wall : this.glass;
               }
            } else {
               return this.frame;
            }
         } else {
            return h == 0 ? Blocks.STONE_BRICKS : this.wall;
         }
      } else {
         return switch (this.use) {
            case APARTMENT -> (this.k != 14 || !corner) && (this.k != 15 || axis % 6 > 1)
               ? (h == 0 ? (this.k == 13 && f % 3 == 0 ? this.frame : this.wall) : (pier ? this.frame : this.glass))
               : this.accent;
            case MALL -> f != 0 && (this.k != 14 || a > this.w / 4)
               ? (
                  this.k == 12 && axis % 6 <= 1
                     ? (h == 1 ? Blocks.SEA_LANTERN : this.accent)
                     : (
                        this.k == 13 || this.k == 15 && f % 2 == 1
                           ? (pier ? this.frame : this.glass)
                           : (h == 2 ? this.accent : (axis % 5 <= 1 ? this.glass : this.wall))
                     )
               )
               : (pier ? Blocks.QUARTZ_PILLAR : this.glass);
            case FACTORY -> v == this.dock() && this.lane(u) >= 0 && h == 3
               ? this.accent
               : (!corner && axis % 6 != 0 ? (h < 4 && (this.k != 13 || h != 2) ? (h == 1 && this.k == 14 ? this.accent : this.wall) : this.glass) : this.frame);
            case OFFICE -> this.k >= 14
               ? (
                  corner
                     ? (this.k == 14 ? this.wall : this.frame)
                     : ((this.k != 14 || axis % 7 != 0) && (this.k != 15 || f % 4 != 3 || h != 0) ? this.glass : this.accent)
               )
               : ((this.k != 12 || axis % 3 != 0) && (this.k != 13 || !corner) ? (h == 0 ? this.wall : this.glass) : this.frame);
            default -> this.wall;
         };
      }
   }

   private void veranda(int u, int y, int v, int f, boolean edge, boolean below) {
      int a = Math.abs(u - this.c);
      if (this.regional()) {
         boolean shop = this.use == StreetZone.Use.SHOP;
         if (y == 0 && v == 0 && a > 1 && u % 4 == 0 && this.k != 15 && this.k != 19) {
            for (int i = 0; i < 3; i++) {
               this.put(u, i, v, this.frame);
            }
         }

         if (y == 0 && v > 0 && edge && !shop) {
            this.put(u, 0, v, Blocks.MOSS_BLOCK);
         }

         if (v < 2) {
            Block eave = this.k <= 14 ? Blocks.SPRUCE_SLAB : (this.k <= 17 ? Blocks.DEEPSLATE_TILE_SLAB : Blocks.BRICK_SLAB);
            if (this.k == 17) {
               eave = Blocks.DARK_PRISMARINE_SLAB;
            }

            if (shop && v == 0 && this.k >= 18) {
               eave = u % 2 == 0 ? Blocks.WHITE_CONCRETE : Blocks.RED_CONCRETE;
            }

            this.put(u, y + 3, v, eave);
            if (y == 0 && v == 0 && a > 1 && shop) {
               if (this.k < 15 && u % 4 != 0) {
                  this.put(u, 2, v, u % 4 == 2 ? Blocks.BLUE_TERRACOTTA : Blocks.CYAN_TERRACOTTA);
               }

               if (u % 4 == 1) {
                  this.put(u, 2, v, Blocks.SEA_LANTERN);
               }

               if (this.k >= 18 && u % 4 == 2) {
                  this.out.put(this.lot.pos(u, 0, v), (BlockState)Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
               }
            }
         }

         if (this.k == 17 && v == 0 && edge && u % 4 == 0 && a > 1) {
            for (int i = 0; i < 3; i++) {
               this.put(u, y + i, v, this.frame);
            }
         }

         if (this.k == 16 && f == 0 && v == 2 && u % 2 == 0 && a > 2) {
            this.put(u, 0, v, Blocks.MOSS_BLOCK);
         }
      } else {
         if (this.use == StreetZone.Use.APARTMENT && this.k == 12) {
            this.put(u, y + 3, v, this.wall);
            if (edge) {
               this.put(u, y, v, f == 0 ? Blocks.MOSS_BLOCK : this.glass);
            }
         } else if (this.use == StreetZone.Use.MALL && this.k == 12 && f == 0 && v < 3) {
            if (v == 0 && u % 4 == 0) {
               for (int h = 0; h < 3; h++) {
                  this.put(u, h, v, Blocks.QUARTZ_PILLAR);
               }
            }

            this.put(u, 3, v, u % 4 == 1 ? Blocks.SEA_LANTERN : this.accent);
         } else if (this.use == StreetZone.Use.FACTORY && v < this.dock()) {
            this.put(u, -1, v, this.lane(u) < 0 ? this.accent : Blocks.POLISHED_ANDESITE);
            if (v == 0 && this.lane(u) < 0) {
               for (int h = 0; h < 4; h++) {
                  this.put(u, h, v, this.frame);
               }
            }

            this.put(u, 4, v, this.lane(u) < 0 ? this.accent : Blocks.IRON_BLOCK);
         } else if (!below || this.inside(u - 1, v, f - 1) && this.inside(u + 1, v, f - 1) && this.inside(u, v - 1, f - 1) && this.inside(u, v + 1, f - 1)) {
            if (f == 0 && edge && v > 0 && (this.use == StreetZone.Use.OFFICE || this.use == StreetZone.Use.MALL)) {
               this.put(u, y, v, Blocks.MOSS_BLOCK);
            }
         } else {
            this.put(u, y, v, (u + v) % 3 == 0 ? Blocks.MOSS_BLOCK : this.glass);
         }
      }
   }

   private void furnishing(int u, int y, int v) {
      int a = Math.abs(u - this.c);
      if (a > 2 && v > 2 && v < this.d - 2) {
         int module = (a - 3) % 7;
         switch (this.use) {
            case HOME:
               if (module == 0 && v % 5 == 4) {
                  this.put(u, y, v, Blocks.BOOKSHELF);
               }

               if (module == 1 && v % 5 == 4) {
                  this.put(u, y, v, Blocks.SPRUCE_SLAB);
               }
               break;
            case SHOP:
               if (module == 0 && v % 5 != 0) {
                  this.put(u, y, v, this.k == 16 ? Blocks.SMOOTH_SANDSTONE : Blocks.OAK_PLANKS);
               }

               if (module == 1 && v % 5 == 3) {
                  this.put(u, y, v, Blocks.OAK_SLAB);
               }
            case FARM:
            default:
               break;
            case APARTMENT:
               if (module == 1 && v % 6 == 2) {
                  this.put(u, y, v, Blocks.BOOKSHELF);
               }

               if (module == 0 && v % 6 == 2) {
                  this.put(u, y, v, Blocks.SPRUCE_SLAB);
               }
               break;
            case MALL:
               if (module <= 2 && v % 8 == 4) {
                  this.put(u, y, v, module == 2 ? this.accent : Blocks.SMOOTH_QUARTZ);
               }

               if (module == 4 && v % 8 == 3) {
                  for (int h = 0; h < 3; h++) {
                     this.put(u, y + h, v, Blocks.QUARTZ_PILLAR);
                  }
               }
               break;
            case FACTORY:
               if (v <= Math.max(this.d / 3 + 2, 5) || module >= 3 || v % 7 >= 4) {
                  return;
               }

               int height = this.k != 12 && this.k != 14 ? 2 : 3;

               for (int h = 0; h < height; h++) {
                  this.put(u, y + h, v, height == 3 ? (h == 0 ? Blocks.SPRUCE_PLANKS : Blocks.STRIPPED_OAK_WOOD) : (h == 1 ? Blocks.IRON_BLOCK : this.frame));
               }
               break;
            case OFFICE:
               if (v % 6 == 4 && module < 3) {
                  this.put(u, y, v, Blocks.BIRCH_PLANKS);
               }

               if (v % 6 == 3 && module == 1) {
                  this.put(u, y, v, Blocks.SMOOTH_STONE_SLAB);
               }
         }
      }
   }

   private void streetRoof(int u, int v, int y, int cap, int x, int z, int a) {
      int e = Math.min(x, z);
      Block skin = this.accent;
      Block under = this.frame;
      int h;
      switch (this.k) {
         case 12:
            h = gable(v, this.d, cap);
            if (x == 0) {
               under = this.wall;
            }
            break;
         case 13:
            h = 1 + Math.min(cap - 1, e);
            if (h == cap) {
               skin = Blocks.POLISHED_BLACKSTONE;
            }
            break;
         case 14:
            h = e == 0 ? 1 : 1 + gable(u, this.w, cap - 1);
            if (z == 1) {
               under = this.wall;
            }
            break;
         case 15:
            int tier = z * 3 / ((this.d - 1) / 2);
            h = x == 0 ? 3 + tier : gable(v, this.d, 4);
            under = this.wall;
            if (x == 1) {
               skin = Blocks.DEEPSLATE_TILE_SLAB;
            }
            break;
         case 16:
            int wing = Math.max(2, this.w / 4);
            if (v < this.d / 3 && x >= wing && a > 1) {
               return;
            }

            h = x < wing
               ? 2 + Math.min(2, Math.min(x, wing - 1 - x))
               : (v < this.d / 3 ? 1 + Math.min(2, 2 - a) : gable(v - this.d / 3, this.d - this.d / 3, cap));
            if (v == 0 && a <= 1) {
               skin = Blocks.DARK_PRISMARINE;
            }
            break;
         case 17:
            h = e < 2 ? (x + z <= 1 ? 2 : 1) : Math.min(cap, e + 1);
            skin = e >= 2 ? Blocks.DARK_PRISMARINE : this.accent;
            if (e >= 2) {
               this.put(u, y + 1, v, Blocks.RED_TERRACOTTA);
            }
            break;
         case 18:
            h = gable(u, this.w, cap);
            under = a == 0 ? this.frame : this.wall;
            if (u == this.w - 3 && v == this.d - 3) {
               h = cap;
               skin = Blocks.STONE_BRICK_SLAB;
               under = Blocks.BRICKS;
            }
            break;
         case 19:
            h = e == 0 ? 1 : (e == 1 ? 3 : 4);
            if (e == 1 && (z == 1 ? u : v) % 4 == 2) {
               skin = Blocks.SMOOTH_QUARTZ_SLAB;
               under = this.glass;
            } else {
               under = this.accent;
            }
            break;
         default:
            int span = u < this.c ? this.c : this.w - this.c;
            h = u < this.c ? gable(u, span, cap) : gable(u - this.c, span, cap - 1);
            if (v == 0) {
               under = this.wall;
            }
      }

      boolean opening = z == 0 && h >= 4 && this.k >= 18 && (this.k == 18 ? a == 0 : u % 3 == 2);

      for (int i = 0; i < h; i++) {
         if (this.k != 17 || i != 1 || e < 2) {
            Block fill = i == h - 1 ? skin : (opening && i == 1 ? this.glass : under);
            if (i == 0 && this.k == 17 && e < 2) {
               fill = this.accent;
            }

            this.put(u, y + i, v, fill);
         }
      }
   }

   private void districtRoof(int u, int v, int y, int cap, boolean rim, int x, int z, int a) {
      int b = Math.abs(v - this.d / 2);
      int h = 0;
      Block base = this.frame;
      Block top = this.accent;
      if (rim) {
         this.put(u, y, v, Blocks.SMOOTH_STONE_SLAB);
      }

      label240:
      switch (this.use) {
         case APARTMENT:
            int var17;
            label271: {
               switch (this.k) {
                  case 12:
                     if ((b > 1 || u % 6 > 2) && (a != 0 || b != 0)) {
                        var17 = 0;
                        break label271;
                     }

                     var17 = cap;
                     break label271;
                  case 13:
                     if (a <= 1 && b <= 1) {
                        var17 = cap;
                        break label271;
                     }

                     var17 = rim ? 1 : 0;
                     break label271;
                  case 14:
                     var17 = Math.max(0, cap - (a + b) / 2);
                     break label271;
               }

               var17 = b > 1 || x > this.w / 4 && a > 1 ? 0 : cap;
            }

            h = var17;
            top = this.k == 13 && rim ? Blocks.MOSS_BLOCK : this.wall;
            break;
         case MALL:
            switch (this.k) {
               case 12:
                  if (b <= 2 && a <= 2) {
                     h = cap - a;
                     top = Blocks.SMOOTH_QUARTZ;
                  }

                  if (v <= 1 && rim) {
                     h = 2;
                     top = this.accent;
                  }
                  break label240;
               case 13:
                  if (a <= 2 && b <= 1) {
                     h = cap;
                     top = Blocks.QUARTZ_SLAB;
                  } else if (rim) {
                     h = 1;
                     top = Blocks.MOSS_BLOCK;
                  }
                  break label240;
               case 14:
                  h = Math.max(0, cap - a / 2);
                  top = v % 6 == 0 ? Blocks.SMOOTH_QUARTZ : this.glass;
                  break label240;
               default:
                  if (a <= this.w / 5 && b <= this.d / 5) {
                     h = Math.max(2, cap - a / 2);
                     top = this.glass;
                  } else if (rim || u % 4 == 0) {
                     h = 1;
                     top = Blocks.MOSS_BLOCK;
                  }
                  break label240;
            }
         case FACTORY:
            base = this.wall;

            h = switch (this.k) {
               case 12 -> {
                  if (b == 0 && a <= 1) {
                     yield cap;
                  }

                  yield 1 + Math.min(1, z / 3);
               }
               case 13 -> cap - Math.min(3, a % 7);
               case 14 -> (a > 1 || b > 1) && (x % 7 > 2 || b > 2) ? 1 : cap;
               default -> a > 1 && u % 7 > 1 ? 2 : cap;
            };

            top = switch (this.k) {
               case 12 -> u % 5 == 0 ? this.glass : Blocks.LIGHT_GRAY_CONCRETE;
               case 13 -> a % 7 == 0 ? this.glass : Blocks.IRON_BLOCK;
               case 14 -> h == cap ? this.frame : this.wall;
               default -> h == cap ? this.glass : Blocks.LIGHT_GRAY_CONCRETE;
            };
            break;
         case OFFICE:
            h = switch (this.k) {
               case 12 -> {
                  if (a <= 2 && b <= 1) {
                     yield cap;
                  }

                  yield rim ? 1 : 0;
               }
               case 13 -> {
                  if (a <= 1 && b <= 2) {
                     yield cap;
                  }

                  yield rim ? 2 : 0;
               }
               case 14 -> Math.max(0, cap - Math.max(a, b));
               default -> Math.max(1, cap - Math.min(a, b) / 2);
            };
            top = this.k < 14 ? (rim ? Blocks.MOSS_BLOCK : this.wall) : (this.k == 14 ? Blocks.SEA_LANTERN : this.wall);
            if (this.k >= 14) {
               base = this.glass;
            }
            break;
         default:
            throw new IllegalArgumentException("未知楼顶");
      }

      if (top == this.glass && h > 0 && !rim) {
         base = this.glass;
         this.put(u, y - 1, v, this.glass);
      }

      for (int i = 0; i < h; i++) {
         Block fill = i + 1 == h ? top : base;
         if (this.use == StreetZone.Use.FACTORY && this.k == 14 && i == 3) {
            fill = this.accent;
         }

         if (this.use == StreetZone.Use.MALL && this.k == 12 && i == 1) {
            fill = Blocks.SEA_LANTERN;
         }

         this.put(u, y + i, v, fill);
      }
   }

   private boolean pinwheel(int u, int v) {
      return u < this.c ? (v < this.d / 2 ? u >= 2 : v < this.d - 2) : (v < this.d / 2 ? v >= 2 : u < this.w - 2);
   }

   private void storey(int f) {
      int y = f * this.rise;

      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            if (!this.inside(u, v, f)) {
               this.outside(u, y, v, f);
            } else {
               boolean side = !this.inside(u - 1, v, f) || !this.inside(u + 1, v, f);
               boolean end = !this.inside(u, v - 1, f) || !this.inside(u, v + 1, f);
               boolean edge = side || end;
               boolean lamp = !edge && u % 5 == 2 && v % 5 == 2;
               Block floor = this.use == StreetZone.Use.HOME ? Blocks.OAK_PLANKS : Blocks.SMOOTH_STONE;
               if (f == 0 || !this.inside(u, v, f - 1)) {
                  this.put(u, y - 1, v, floor);
               }

               this.put(u, y + this.rise - 1, v, edge ? this.cornice(f) : (lamp ? Blocks.SEA_LANTERN : floor));
               if (!edge) {
                  if (this.k >= 12) {
                     this.furnishing(u, y, v);
                  } else if (u < this.c - 2 && v >= 3 && v < this.d - 2 && !this.inside(u - 2, v, f)) {
                     this.furniture(u, y, v);
                  }
               } else {
                  int axis = end ? u : v;

                  for (int i = 0; i < this.rise - 1; i++) {
                     this.put(u, y + i, v, this.facade(u, v, axis, i, f, side && end));
                  }
               }
            }
         }
      }
   }

   Block cornice(int f) {
      if (this.home != null) {
         return this.home.band(f);
      } else if (this.k >= 100) {
         return ZoneCivic.cornice(this.lot, f);
      } else if (this.k >= 12) {
         if (this.regional()) {
            return this.k == 15 ? this.wall : this.frame;
         } else if (this.use == StreetZone.Use.OFFICE && this.k >= 14) {
            return f != this.n - 1 && f % 5 != 0 ? this.glass : this.frame;
         } else if (this.use == StreetZone.Use.MALL) {
            return f % 2 == 0 ? this.accent : this.frame;
         } else {
            return this.use == StreetZone.Use.APARTMENT ? this.wall : this.frame;
         }
      } else {
         return switch (this.use) {
            case HOME, FARM -> this.k == 3 ? Blocks.WHITE_CONCRETE : this.frame;
            case SHOP -> this.k == 2 ? Blocks.RED_CONCRETE : this.accent;
            case APARTMENT -> this.k == 2 && f == 1 ? this.accent : this.wall;
            case MALL -> f != 0 && this.k != 3 ? this.wall : this.accent;
            case FACTORY -> this.frame;
            case OFFICE -> this.k == 0
               ? this.wall
               : (this.k < 6 ? this.frame : (f != 0 && f != this.n - 1 ? (f % 4 == 3 ? this.frame : this.glass) : this.accent));
         };
      }
   }

   Block facade(int u, int v, int axis, int i, int f, boolean corner) {
      int a = Math.abs(u - this.c);
      if (this.k >= 100) {
         return ZoneCivic.facade(this.lot, u, v, axis, i, f, corner);
      } else if (v != 0 || f != 0 || i != 2 || u != this.c && (u != this.c + 1 || !this.doubleDoor())) {
         if (this.home != null) {
            return this.home.front(u, v, axis, i, f, corner);
         } else if (this.series != null) {
            return this.series.facade(u, v, axis, i, f, corner, this.wall, this.frame, this.accent, this.glass);
         } else if (this.k >= 12) {
            return this.frontage(u, v, axis, i, f, corner, a);
         } else if (this.use == StreetZone.Use.OFFICE && this.k >= 6) {
            if (this.k == 7) {
               return corner && f % 4 == 0 ? this.accent : this.glass;
            } else if (this.k == 8) {
               return corner ? this.wall : (axis % 6 == 0 ? this.frame : this.glass);
            } else if (this.k == 11 && v < this.d / 3 && f % 4 == 3) {
               return i == 0 ? this.accent : this.glass;
            } else {
               return !corner && (this.k != 6 || axis % 4 != 0) ? this.glass : this.wall;
            }
         } else {
            if (this.use == StreetZone.Use.MALL) {
               if (f == 0 && v == 0 && a <= 2) {
                  return i == 2 ? this.accent : this.glass;
               }

               if (this.k == 10 && v == 0 && f >= 1 && a <= this.w / 4) {
                  return a != this.w / 4 && (f != this.n - 1 || i != 2) ? (f == 1 ? Blocks.BLACK_CONCRETE : Blocks.RED_CONCRETE) : Blocks.SEA_LANTERN;
               }

               if (this.k == 6 && v == 0 && a <= 2) {
                  return a == 2 ? Blocks.QUARTZ_PILLAR : this.glass;
               }

               if (this.k == 7 && a <= 2 || this.k == 8 && f == 1 || this.k == 11 && v > 0 && i > 0) {
                  return this.glass;
               }

               if (this.k >= 6 && f > 0) {
                  return corner ? this.frame : (i == 1 && axis % 4 != 0 ? this.glass : (this.k == 9 && i == 2 ? this.accent : this.wall));
               }
            }

            if (this.use == StreetZone.Use.FACTORY && this.k >= 6) {
               if (v == this.dock() && this.lane(u) >= 0 && i <= 3) {
                  if (i == 3) {
                     return this.lane(u) % 2 == 0 ? this.accent : this.frame;
                  } else {
                     return i == 1 ? Blocks.IRON_BLOCK : Blocks.POLISHED_ANDESITE;
                  }
               } else if (corner || axis % 5 == 0) {
                  return this.frame;
               } else if (i < 4 && (this.k != 9 || i < 2)) {
                  return i == 1 && this.k == 7 ? Blocks.BLUE_CONCRETE : this.wall;
               } else {
                  return this.glass;
               }
            } else if (!corner || this.k == 1 && this.use == StreetZone.Use.SHOP || this.k == 4 && this.use == StreetZone.Use.OFFICE) {
               boolean pier = axis % 4 == 0;

               return switch (this.use) {
                  case HOME, FARM -> this.k == 7 && v == 2 && u > 0 && u < this.c - 1 && f == 0
                     ? (i == 2 ? this.frame : Blocks.POLISHED_ANDESITE)
                     : (
                        this.k == 8 && u >= this.c + 2
                           ? this.glass
                           : (
                              (this.k != 1 || u != this.c - 1) && (this.k != 4 || !pier) && (this.k != 9 || !pier)
                                 ? (this.k == 3 ? (!pier && i < 2 ? this.glass : this.wall) : (i != 0 && axis % 4 >= 2 ? this.glass : this.wall))
                                 : this.frame
                           )
                     );
                  case SHOP -> this.k == 2 && i == 0
                     ? (axis % 2 == 0 ? Blocks.WHITE_CONCRETE : Blocks.RED_CONCRETE)
                     : (
                        this.k == 6 && i == 2
                           ? (axis % 4 == 2 ? this.glass : Blocks.BRICKS)
                           : (
                              this.k == 7 && !pier
                                 ? this.glass
                                 : (
                                    this.k == 8 && v == 2 && u < this.c - 1
                                       ? (i == 2 ? this.accent : Blocks.IRON_BLOCK)
                                       : (
                                          this.k == 11 && i == 2
                                             ? Blocks.GREEN_CONCRETE
                                             : (
                                                this.k == 1 && u + v <= 4
                                                   ? this.glass
                                                   : (i == 2 ? (this.k == 4 ? this.frame : this.accent) : (pier ? this.frame : this.glass))
                                             )
                                       )
                                 )
                           )
                     );
                  case APARTMENT -> {
                     if (this.k == 2 && f < 2) {
                        yield pier ? this.frame : this.glass;
                     } else {
                        if (this.k >= 6) {
                           if (this.k == 7 && axis % 3 == 0 || this.k == 11 && v == 0) {
                              yield this.accent;
                           }

                           if (this.k == 8 && v <= 2) {
                              yield pier ? this.wall : this.glass;
                           }

                           if (this.k == 9 && u < this.c && i == 0) {
                              yield this.accent;
                           }

                           if (this.k == 10 && i == 2) {
                              yield this.frame;
                           }
                        }

                        if ((this.k != 1 || axis % 3 != 0) && (this.k != 4 || axis % 5 != 0)) {
                           if (this.k == 5 && i == 0) {
                              yield f / 2 % 2 == 0 ? this.accent : this.frame;
                           }

                           if (i != 0 && !pier) {
                              yield this.glass;
                           }

                           yield this.wall;
                        }

                        yield this.accent;
                     }
                  }
                  case MALL -> this.k == 1 && Math.min(u, this.w - 1 - u) + Math.min(v, this.d - 1 - v) <= 5
                     ? this.glass
                     : (
                        v == 0 && a <= 1 && this.k == 4
                           ? this.glass
                           : (
                              f == 0
                                 ? (pier ? this.frame : this.glass)
                                 : (
                                    this.k == 2 && u > this.c
                                       ? (axis % 3 == 0 ? this.accent : this.glass)
                                       : (this.k == 3 ? (pier ? this.wall : this.glass) : (i == 1 && !pier ? this.glass : this.wall))
                                 )
                           )
                     );
                  case FACTORY -> v == 0 && u > 0 && u < this.c - 1 && i < 4
                     ? (i == 3 ? this.accent : Blocks.POLISHED_ANDESITE)
                     : (
                        pier
                           ? this.frame
                           : ((this.k != 2 || i <= 0 || i > 4) && (i < 3 || i > 4) ? (this.k == 5 && i == 1 ? this.accent : this.wall) : this.glass)
                     );
                  case OFFICE -> this.k == 0
                     ? (i == 0 ? this.wall : this.glass)
                     : (
                        this.k == 1 && axis % 3 == 0
                           ? this.wall
                           : (this.k == 4 ? this.glass : (pier ? this.frame : (i == 0 && (f + this.k) % 3 == 0 ? this.accent : this.glass)))
                     );
               };
            } else {
               return this.frame;
            }
         }
      } else {
         return Blocks.SEA_LANTERN;
      }
   }

   private void outside(int u, int y, int v, int f) {
      boolean below = this.inside(u, v, f - 1);
      boolean edge = u == 0 || u == this.w - 1 || v == 0 || v == this.d - 1;
      if (this.home == null) {
         if (this.series != null && this.use != StreetZone.Use.FACTORY) {
            this.series.court(u, y, v, f, edge, below, this.frame, this.accent, this.glass);
         } else if (this.k >= 12) {
            this.veranda(u, y, v, f, edge, below);
         } else {
            if (f == 0 && edge && v > 0 && this.use == StreetZone.Use.HOME) {
               this.put(u, 0, v, Blocks.MOSS_BLOCK);
            }

            if (below
               && (u % 2 != 1 || v % 2 != 1)
               && (!this.inside(u - 1, v, f - 1) || !this.inside(u + 1, v, f - 1) || !this.inside(u, v - 1, f - 1) || !this.inside(u, v + 1, f - 1))) {
               this.put(u, y, v, this.use != StreetZone.Use.OFFICE && this.use != StreetZone.Use.HOME ? this.glass : Blocks.MOSS_BLOCK);
            }

            if (this.use == StreetZone.Use.APARTMENT && this.k == 8 && v < 2) {
               this.put(u, y + 3, v, this.wall);
               if (v == 0 && u % 5 == 0) {
                  for (int i = 0; i < 3; i++) {
                     this.put(u, y + i, v, this.accent);
                  }
               } else if (f > 0 && v == 0) {
                  this.put(u, y, v, this.glass);
               }
            }

            if (this.use == StreetZone.Use.APARTMENT && this.k == 6 && f == 0 && (v == 0 || v == this.d - 1)) {
               this.put(u, 0, v, Blocks.MOSS_BLOCK);
            }

            if (this.use == StreetZone.Use.OFFICE && this.k == 9 && (u % 3 == 1 || v % 3 == 1) && edge) {
               for (int i = 0; i < 4; i++) {
                  this.put(u, y + i, v, f % 4 == 3 && i == 3 ? Blocks.SEA_LANTERN : this.wall);
               }
            }

            if (this.use == StreetZone.Use.APARTMENT && this.k == 0) {
               this.put(u, y + 3, v, this.wall);
               if (f > 0 && edge) {
                  this.put(u, y, v, this.glass);
               }
            }

            if (this.use == StreetZone.Use.MALL && f == 0 && v <= 1) {
               if (this.k == 6 && v == 0 && u % 3 == 0) {
                  for (int i = 0; i < 3; i++) {
                     this.put(u, i, v, Blocks.QUARTZ_PILLAR);
                  }
               }

               if (this.k == 6 || this.k == 8 || this.k == 0 || this.k == 11) {
                  this.put(u, 3, v, u % 4 == 0 ? Blocks.SEA_LANTERN : this.accent);
               }

               if (this.k == 7 && v == 1) {
                  this.put(u, 0, v, Blocks.MOSS_BLOCK);
               }
            }

            if (this.use == StreetZone.Use.MALL && this.k == 5) {
               if (f == 0 && v == 0) {
                  this.put(u, 3, v, this.accent);
               }

               if (f == 1 && v == 0) {
                  this.put(u, 4, v, this.glass);
               }
            }

            if (this.use == StreetZone.Use.SHOP && f == 0) {
               if (this.k == 0 && v == 0) {
                  this.put(u, 2, 0, u % 2 == 0 ? Blocks.WHITE_CONCRETE : this.accent);
               }

               if (this.k == 3 && v < 2) {
                  if (v == 0 && u % 4 == 0) {
                     for (int h = 0; h < 3; h++) {
                        this.put(u, h, v, this.frame);
                     }
                  }

                  this.put(u, 3, v, this.wall);
               }
            }

            if (this.use == StreetZone.Use.FACTORY && this.k == 3 && f == 0) {
               if (v % 3 == 0) {
                  this.put(u, -1, v, this.accent);
               }

               if (u == this.w - 1 && v == 0) {
                  for (int h = 0; h < 4; h++) {
                     this.put(u, h, v, this.frame);
                  }
               }

               this.put(u, 4, v, Blocks.IRON_BLOCK);
            }

            if (this.use == StreetZone.Use.FACTORY && this.k >= 6 && f == 0 && v < this.dock()) {
               int bay = this.lane(u);
               this.put(u, -1, v, bay < 0 ? this.accent : Blocks.POLISHED_ANDESITE);
               if (this.k != 9) {
                  this.put(u, 4, v, v == 0 && u % 3 == 0 ? this.accent : Blocks.IRON_BLOCK);
                  if (v == 0 && (bay < 0 || u == this.w - 1)) {
                     for (int i = 0; i < 4; i++) {
                        this.put(u, i, v, this.frame);
                     }
                  }
               }
            }

            if (this.use == StreetZone.Use.HOME && this.k == 9 && v < 2 || this.use == StreetZone.Use.SHOP && this.k == 10 && v < 2 && f == 0) {
               this.put(u, y + 3, v, this.use == StreetZone.Use.HOME ? Blocks.SPRUCE_SLAB : (u % 2 == 0 ? Blocks.WHITE_CONCRETE : this.accent));
               if (v == 0 && u % 4 == 0) {
                  for (int i = 0; i < 3; i++) {
                     this.put(u, y + i, v, this.frame);
                  }
               }
            }

            if (this.use == StreetZone.Use.SHOP && f == 0) {
               if (this.k == 7 && v == 0) {
                  this.put(u, 0, v, Blocks.MOSS_BLOCK);
               }

               if (this.k == 9 && v == 0) {
                  this.put(u, 0, v, Blocks.OAK_SLAB);
                  this.put(u, 2, v, this.accent);
               }

               if (this.k == 9 && v == 1 && u == this.w - 1) {
                  for (int i = 0; i < 3; i++) {
                     this.put(u, i, v, this.frame);
                  }
               }
            }

            if (this.use == StreetZone.Use.HOME && this.k == 5 && f == 0) {
               if (u == 0 && v == 0) {
                  for (int h = 0; h < 3; h++) {
                     this.put(u, h, v, this.frame);
                  }
               }

               if (v % 2 == 0 || u == 0) {
                  this.put(u, 3, v, Blocks.SPRUCE_SLAB);
               }
            }
         }
      }
   }

   private int lane(int u) {
      if (this.k == 7 && u >= this.c) {
         return -1;
      } else {
         int offset = u < this.c ? this.c - 2 - u : u - this.c - 3;
         return offset >= 0 && u != 0 && u != this.w - 1 && offset % 4 != 3 ? offset : -1;
      }
   }

   private int dock() {
      return switch (this.k) {
         case 6, 7 -> 3;
         case 8 -> this.d / 3;
         case 9 -> 1;
         default -> -1;
         case 11 -> 2;
         case 12 -> 2;
         case 15 -> 1;
         case 16 -> 2;
         case 17 -> 3;
         case 18 -> 1;
         case 19 -> this.d / 3;
      };
   }

   boolean loadingBay(int u, int v) {
      if (this.k >= 100) {
         return ZoneCivic.loadingBay(this.lot, u, v);
      } else if (this.use != StreetZone.Use.FACTORY || v < 0 || u <= 0 || u >= this.w - 1) {
         return false;
      } else {
         return this.k == 3
            ? v == this.d / 3 && u >= this.c + 3 && u < this.w - 1
            : v == this.dock() && this.k != 7 && this.lane(u) >= 0 && (this.k != 6 || this.lane(u) < 4);
      }
   }

   private void furniture(int u, int y, int v) {
      switch (this.use) {
         case HOME:
            if (v % 3 == 0) {
               this.put(u, y, v, Blocks.BOOKSHELF);
            }
            break;
         case SHOP:
            this.put(u, y, v, this.k == 2 ? Blocks.SMOOTH_QUARTZ : Blocks.OAK_PLANKS);
            if (this.k == 5) {
               this.put(u, y + 1, v, Blocks.BOOKSHELF);
            }
         case FARM:
         default:
            break;
         case APARTMENT:
            if (v % 4 == 0) {
               this.put(u, y, v, Blocks.SPRUCE_PLANKS);
            }
            break;
         case MALL:
            if (v % 4 != 0) {
               this.put(u, y, v, this.accent);
            }
            break;
         case FACTORY:
            if (this.dock() > 0 && v <= this.dock() + 2) {
               return;
            }

            this.put(u, y, v, Blocks.OAK_PLANKS);
            if (v % 3 != 0) {
               this.put(u, y + 1, v, Blocks.SPRUCE_PLANKS);
            }
            break;
         case OFFICE:
            if (v % 3 != 0) {
               this.put(u, y, v, Blocks.BIRCH_PLANKS);
            }
      }
   }

   private static int gable(int u, int span, int cap) {
      int distance = Math.min(u, span - 1 - u);
      return 1 + distance * (cap - 1) / ((span - 1) / 2);
   }

   private void rooftop() {
      int y = this.n * this.rise;
      int cap = roofHeight(this.lot) - y;

      for (int u = 0; u < this.w; u++) {
         for (int v = 0; v < this.d; v++) {
            boolean slab = this.inside(u, v, this.n - 1);
            int x = Math.min(u, this.w - 1 - u);
            int z = Math.min(v, this.d - 1 - v);
            int a = Math.abs(u - this.c);
            boolean rim = slab
               && (
                  !this.inside(u - 1, v, this.n - 1)
                     || !this.inside(u + 1, v, this.n - 1)
                     || !this.inside(u, v - 1, this.n - 1)
                     || !this.inside(u, v + 1, this.n - 1)
               );
            if (this.k >= 12) {
               if (this.series != null) {
                  if (slab) {
                     this.series.roof(u, v, y, cap, rim, x, a, this.wall, this.frame, this.accent, this.glass);
                  }
               } else if (this.regional()) {
                  this.streetRoof(u, v, y, cap, x, z, a);
               } else if (slab) {
                  this.districtRoof(u, v, y, cap, rim, x, z, a);
               }
            } else if (this.k >= 6) {
               if (slab) {
                  this.crown(u, y, v, cap, rim);
               }
            } else {
               int h;
               Block material;
               boolean centre = a <= 1 && Math.abs(v - this.d / 2) <= 1;
               h = 0;
               material = this.accent;
               label372:
               switch (this.use) {
                  case HOME:
                     if (this.k == 0) {
                        h = gable(u, this.w, cap);
                     }

                     if (this.k == 1) {
                        h = u < this.c ? gable(u, this.c, cap) : gable(u - this.c, this.w - this.c, cap);
                     }

                     if (this.k == 4) {
                        h = gable(v, this.d, cap);
                     }

                     if (this.k == 2 && rim) {
                        this.put(u, y, v, Blocks.SPRUCE_SLAB);
                     }

                     if (this.k == 3 && slab) {
                        if (rim) {
                           this.put(u, y, v, Blocks.QUARTZ_SLAB);
                        }

                        if (centre) {
                           h = 3;
                           material = Blocks.SMOOTH_QUARTZ;
                        }
                     }

                     if (this.k == 5 && slab) {
                        if (rim) {
                           this.put(u, y, v, Blocks.MOSS_BLOCK);
                        }

                        if (centre && a == 1) {
                           h = 3;
                           material = this.frame;
                        } else if (centre && v % 2 == 0) {
                           this.put(u, y + 2, v, Blocks.SPRUCE_SLAB);
                        }
                     }
                     break;
                  case SHOP:
                     if (rim) {
                        this.put(u, y, v, Blocks.SMOOTH_STONE_SLAB);
                     }

                     switch (this.k) {
                        case 1:
                           if (slab && u + v <= 4) {
                              h = 2;
                           }
                           break label372;
                        case 2:
                           if (u == this.c + 1 && v == this.d - 3) {
                              h = 2;
                              material = Blocks.IRON_BLOCK;
                           }
                           break label372;
                        case 3:
                           if (slab && v == 0) {
                              h = 2;
                           }
                           break label372;
                        case 4:
                           h = 1 + Math.min(3, Math.min(x, z));
                           material = Blocks.DARK_PRISMARINE;
                           break label372;
                        case 5:
                           if (centre) {
                              h = 2;
                              material = this.glass;
                           }
                        default:
                           break label372;
                     }
                  case FACTORY:
                     material = Blocks.LIGHT_GRAY_CONCRETE;
                     if (this.k == 0) {
                        h = gable(u, this.w, cap);
                     }

                     if (this.k == 1) {
                        h = 1 + u % 3;
                        if (u % 3 == 2) {
                           material = this.glass;
                        }
                     }

                     if (this.k == 2 && v == this.d - 3 && (u == this.c - 1 || u == this.c + 2)) {
                        h = 6;
                     }

                     if (this.k == 4) {
                        h = u < this.c ? gable(u, this.c, cap) : gable(u - this.c, this.w - this.c, cap);
                     }

                     if (this.k == 5 && v >= 2 && v < this.d - 2 && x >= 2 && u % 3 == 2) {
                        h = 3;
                        material = Blocks.IRON_BLOCK;
                     }

                     if (rim && (this.k == 2 || this.k == 3 || this.k == 5)) {
                        this.put(u, y, v, Blocks.STONE_BRICK_SLAB);
                     }
                     break;
                  default:
                     if (rim) {
                        this.put(u, y, v, (this.k == 3 || this.k == 2) && u % 3 != 1 ? Blocks.MOSS_BLOCK : Blocks.SMOOTH_STONE_SLAB);
                     }

                     if (!slab) {
                        continue;
                     }

                     if (this.use == StreetZone.Use.MALL) {
                        if (this.k == 0 && v == 0 && a <= 1) {
                           h = 2;
                        }

                        if (this.k == 1 && rim && x + z < 6) {
                           h = 2;
                           material = this.glass;
                        }

                        if (this.k == 2 && centre) {
                           h = 3;
                           material = this.wall;
                        }

                        if (this.k == 3 && centre) {
                           h = 2;
                           material = this.glass;
                        }

                        if (this.k == 4 && a <= 2 && Math.abs(v - this.d / 2) <= 2) {
                           h = 3 - a;
                           material = this.glass;
                        }

                        if (this.k == 5 && a <= 1 && v >= this.d / 3 && v < this.d * 2 / 3) {
                           h = 2;
                           material = this.glass;
                        }
                     } else {
                        if (centre) {
                           h = cap;
                           material = this.wall;
                        }

                        if (this.use == StreetZone.Use.OFFICE && this.k == 1 && centre && a == 1) {
                           h = 3;
                        }

                        if (this.k == 2 && x == 2 && v == this.d / 2) {
                           h = 2;
                           material = this.frame;
                        }
                     }
               }

               if (h > 0 && slab && material == this.glass && !rim) {
                  this.put(u, y - 1, v, this.glass);
               }

               for (int i = 0; i < h; i++) {
                  if (i + 1 >= h
                     || u <= 0
                     || v <= 0
                     || u >= this.w - 1
                     || v >= this.d - 1
                     || (this.use != StreetZone.Use.HOME || this.k != 0 && this.k != 1 && this.k != 4)
                        && (this.use != StreetZone.Use.SHOP || this.k != 4)
                        && (this.use != StreetZone.Use.FACTORY || this.k != 0 && this.k != 4)) {
                     Block b = i == h - 1 ? material : this.frame;
                     if (this.use == StreetZone.Use.FACTORY && this.k == 2) {
                        b = i % 2 == 0 ? Blocks.BRICKS : Blocks.WHITE_CONCRETE;
                     }

                     if (material == this.glass) {
                        b = this.glass;
                     }

                     if (this.use == StreetZone.Use.MALL && this.k == 0 && i == 0) {
                        b = Blocks.SEA_LANTERN;
                     }

                     this.put(u, y + i, v, b);
                  }
               }
            }
         }
      }
   }

   private void crown(int u, int y, int v, int cap, boolean rim) {
      int a = Math.abs(u - this.c);
      int b = Math.abs(v - this.d / 2);
      int radial = Math.max(a, b) + (Math.min(a, b) + 1) / 2;
      int x = Math.min(u, this.w - 1 - u);
      int z = Math.min(v, this.d - 1 - v);
      boolean core = a <= 1 && b <= 1;
      int h = 0;
      Block top = this.accent;
      Block base = this.frame;
      if (rim) {
         this.put(u, y, v, Blocks.SMOOTH_STONE_SLAB);
      }

      label363:
      switch (this.use) {
         case HOME:
            switch (this.k) {
               case 6:
                  h = 1 + Math.min(3, Math.min(x, z));
                  break label363;
               case 7:
                  if (u >= this.c - 1) {
                     h = Math.max(1, cap - (u - this.c + 1) / 2);
                  }
                  break label363;
               case 8:
                  if (u >= this.c) {
                     h = Math.max(1, 3 - a);
                     top = this.glass;
                  }
                  break label363;
               case 9:
                  h = gable(v, this.d, 3);
                  break label363;
               case 10:
                  h = Math.max(gable(u, this.w, cap), gable(v, this.d, cap));
                  break label363;
               case 11:
                  if (z > 0 && b <= 1 && a <= 2) {
                     h = u == this.c ? 3 : 1;
                     top = u == this.c ? Blocks.BRICKS : Blocks.BLUE_STAINED_GLASS;
                  }
               default:
                  break label363;
            }
         case SHOP:
            switch (this.k) {
               case 6:
                  h = u == this.c + 1 && v == this.d / 2 ? 5 : Math.min(3, x);
                  top = Blocks.BRICKS;
                  break;
               case 7:
                  h = 1 + Math.min(2, x);
                  top = this.glass;
                  break;
               case 8:
                  if (v == 0 || core) {
                     h = 2;
                  }
                  break;
               case 9:
                  if (a <= 1 && b <= 1) {
                     h = 3;
                     top = Blocks.OAK_SLAB;
                  }
                  break;
               case 10:
                  if (v == 0 || a == 0) {
                     h = 2;
                     top = Blocks.SEA_LANTERN;
                  }
                  break;
               case 11:
                  if (a <= 1 && v == 0) {
                     h = a == 0 ? 4 : 3;
                     top = Blocks.GREEN_CONCRETE;
                  }
            }
         case FARM:
         default:
            break;
         case APARTMENT:
            if (rim && this.k == 6) {
               this.put(u, y, v, Blocks.MOSS_BLOCK);
            }
            h = switch (this.k) {
               case 6 -> {
                  if (b <= 1 && a >= 2) {
                     yield 3;
                  }

                  yield 0;
               }
               case 7 -> Math.max(0, cap - radial / 2);
               case 8 -> v == 2 ? 2 : 0;
               case 9 -> {
                  if (b <= 1 && u >= this.c && u <= this.c + 2) {
                     yield 3;
                  }

                  yield 0;
               }
               case 10 -> {
                  if (b != 0 && a != 0) {
                     yield 0;
                  }

                  yield 2;
               }
               default -> core ? cap : (a != 0 && b != 0 ? 0 : 1);
            };
            if (this.k == 7 || this.k == 10) {
               top = this.glass;
            }
            break;
         case MALL:
            switch (this.k) {
               case 6:
                  if (a <= 3 && v <= 1) {
                     h = a == 0 ? 5 : 4 - a / 2;
                     top = Blocks.SMOOTH_QUARTZ;
                  }
                  break label363;
               case 7:
                  h = Math.max(0, 5 - radial / 2);
                  top = this.glass;
                  break label363;
               case 8:
                  if (b <= 2 && x < 3) {
                     h = 4 - x;
                     top = Blocks.SMOOTH_QUARTZ;
                  }
                  break label363;
               case 9:
                  if (!rim && (a <= 2 || v % 3 != 1)) {
                     if (a <= 2 && b <= 2) {
                        h = 3;
                        top = Blocks.QUARTZ_SLAB;
                     }
                  } else {
                     h = 1;
                     top = Blocks.MOSS_BLOCK;
                  }
                  break label363;
               case 10:
                  if (a <= 2 && b <= 1) {
                     h = 4;
                     top = Blocks.IRON_BLOCK;
                  }
                  break label363;
               case 11:
                  h = Math.max(1, cap - a / 2);
                  top = v % 4 == 0 ? this.wall : this.glass;
               default:
                  break label363;
            }
         case FACTORY:
            top = Blocks.IRON_BLOCK;
            switch (this.k) {
               case 6:
                  if (b <= 1 && u % 4 <= 1) {
                     h = 2;
                  }
                  break label363;
               case 7:
                  if (a <= 1 && v % 4 <= 2 || b == 0 && u >= this.c) {
                     h = 3;
                  }
                  break label363;
               case 8:
                  if (a <= 1 && b <= 2) {
                     h = 4;
                     top = this.glass;
                  }
                  break label363;
               case 9:
                  h = a <= 2 ? 4 : 1;
                  top = a <= 2 ? this.glass : this.wall;
                  break label363;
               case 10:
                  int r = Math.abs(a - 2) + b;
                  if (r <= 2) {
                     h = r == 2 ? 6 : 7;
                     base = Blocks.LIGHT_GRAY_CONCRETE;
                  }
                  break label363;
               case 11:
                  h = 3 - Math.min(2, a % 5);
                  top = a % 5 == 0 ? this.glass : this.wall;
               default:
                  break label363;
            }
         case OFFICE:
            base = this.glass;

            h = switch (this.k) {
               case 6 -> {
                  if (x <= 2 && b <= 2) {
                     yield cap - x;
                  }

                  yield 0;
               }
               case 7 -> Math.max(0, cap - radial);
               case 8 -> Math.max(1, cap - (this.d - 1 - v) / 2);
               case 9 -> {
                  if (core) {
                     yield cap;
                  } else {
                     if (rim && u % 3 == 1) {
                        yield 2;
                     }

                     yield 0;
                  }
               }
               case 10 -> {
                  if (u >= this.c && a <= 2 && b <= 2) {
                     yield 4;
                  }

                  yield 0;
               }
               default -> b <= 1 && x <= 1 ? 5 : (rim ? 1 : 0);
            };
            if (this.k == 9 || this.k == 11) {
               top = this.wall;
            }
      }

      if (top == this.glass && !rim && h > 0) {
         this.put(u, y - 1, v, this.glass);
         base = this.glass;
      }

      for (int i = 0; i < h; i++) {
         if (this.use != StreetZone.Use.MALL || this.k != 9 || h != 3 || i >= 2 || a == 2 && b == 2) {
            Block block = i == h - 1 ? top : base;
            if (this.use == StreetZone.Use.MALL && this.k == 6 && i == 1) {
               block = Blocks.SEA_LANTERN;
            }

            if (this.use == StreetZone.Use.FACTORY && this.k == 10 && i == 4) {
               block = this.accent;
            }

            if (this.use == StreetZone.Use.OFFICE && this.k == 7 && i == h - 1) {
               block = a == 0 ? Blocks.SEA_LANTERN : this.wall;
            }

            this.put(u, y + i, v, block);
         }
      }
   }

   private boolean doubleDoor() {
      return this.use == StreetZone.Use.MALL
         || this.use == StreetZone.Use.OFFICE
         || this.use == StreetZone.Use.APARTMENT
         || this.use == StreetZone.Use.SHOP
            && (this.k == 1 || this.k == 3 || this.k == 7 || this.k == 10 || this.k == 14 || this.k == 16 || this.k == 17 || this.k == 19);
   }

   private void door(int u, int y, int v, Block material, DoorHingeSide hinge) {
      BlockState state = (BlockState)((BlockState)material.defaultBlockState().setValue(DoorBlock.FACING, this.lot.facing())).setValue(DoorBlock.HINGE, hinge);
      this.out.put(this.lot.pos(u, y, v), state);
      this.out.put(this.lot.pos(u, y + 1, v), (BlockState)state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
   }

   private void access() {
      Block material = switch (this.use) {
         case HOME -> this.k == 4 ? Blocks.DARK_OAK_DOOR : (this.k == 3 ? Blocks.BIRCH_DOOR : Blocks.SPRUCE_DOOR);
         case FACTORY -> Blocks.ACACIA_DOOR;
         default -> Blocks.OAK_DOOR;
      };
      if (this.home != null) {
         material = this.home.japan ? Blocks.DARK_OAK_DOOR : Blocks.MANGROVE_DOOR;
      }

      if (this.regional()) {
         material = this.k < 15 ? Blocks.SPRUCE_DOOR : (this.k < 18 ? Blocks.DARK_OAK_DOOR : Blocks.OAK_DOOR);
      }

      this.door(this.c, 0, 0, material, DoorHingeSide.LEFT);
      if (this.doubleDoor()) {
         this.door(this.c + 1, 0, 0, material, DoorHingeSide.RIGHT);
      }

      if (this.home != null && this.lot.angle() == 0) {
         for (int f = 1; f < this.n; f++) {
            for (int v = 2; v < this.d - 2; v++) {
               if (this.inside(this.c, v, f) && !this.inside(this.c, v - 1, f)) {
                  if (this.inside(this.c, v - 1, f - 1) && this.inside(this.c, v - 2, f - 1) && !this.out.containsKey(this.lot.pos(this.c, f * 4, v - 1))) {
                     this.door(this.c, f * 4, v, Blocks.OAK_DOOR, DoorHingeSide.LEFT);
                  }
                  break;
               }
            }
         }
      }

      if (this.use == StreetZone.Use.HOME && this.k == 1) {
         this.door(this.c - 3, 0, 1, material, DoorHingeSide.RIGHT);
      }

      if (this.use == StreetZone.Use.APARTMENT && (this.k == 0 && this.d >= 12 || this.k == 8)) {
         for (int f = 1; f < this.n; f++) {
            this.door(this.c - 2, f * this.rise, 2, material, DoorHingeSide.LEFT);
         }
      }

      if (this.use == StreetZone.Use.FACTORY) {
         int vx = this.k == 3 ? this.d / 3 : this.dock();

         for (int u = 1; u < this.w - 1; u++) {
            if (this.loadingBay(u, vx)) {
               for (int i = 0; i < 3; i++) {
                  this.out.remove(this.lot.pos(u, i, vx));
               }

               if (this.k == 3) {
                  this.put(u, 3, vx, u % 2 == 0 ? this.accent : this.frame);
               }
            }
         }
      }

      BlockState step = (BlockState)(this.use == StreetZone.Use.HOME ? Blocks.OAK_STAIRS : Blocks.STONE_BRICK_STAIRS)
         .defaultBlockState()
         .setValue(StairBlock.FACING, this.lot.facing().getOpposite());

      for (int floor = 0; floor < this.n - 1; floor++) {
         for (int i = 0; i < this.rise; i++) {
            this.out.remove(this.lot.pos(this.c + 1, (floor + 1) * this.rise - 1, this.flight + i));
            this.out.put(this.lot.pos(this.c + 1, floor * this.rise + i, this.flight + i), step);

            for (int h = 0; h <= i; h++) {
               this.out.putIfAbsent(this.lot.pos(this.c + 2, floor * this.rise + h, this.flight + i), this.frame.defaultBlockState());
            }
         }
      }
   }
}
