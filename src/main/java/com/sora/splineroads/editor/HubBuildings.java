package com.sora.splineroads.editor;

import com.sora.splineroads.editor.MetroWorks.Layout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.fml.ModList;

public abstract class HubBuildings {
   private static final String[][] NAMES = new String[][]{
      {"拱廊小站", "折檐小站", "弧顶站厅", "双翼站厅", "穹顶跨线站", "层叠跨线站"}, {"拱顶支线机场", "折翼支线机场", "连桥航站楼", "双指廊机场", "长廊枢纽机场", "飞翼枢纽机场"}
   };
   private static final String[][] NEW_NAMES = {
      {"三跨小站", "山墙小站", "玻璃连拱站", "锯齿天窗站", "连拱跨线站", "叠峰跨线站"},
      {"卫星候机站", "斜翼支线机场", "中场卫星厅", "分叉廊机场", "卫星枢纽机场", "斜翼枢纽机场"}
   };
   public static final int STYLES = 4;
   public static final int RAIL_Y = 6;
   private final HubBuildings.Shell out = new HubBuildings.Shell();
   private final Layout labels = new Layout(this.out, this.out.signs, new ArrayList());
   final StreetZone.Lot lot;
   final int c;
   final int d;
   final int n;
   final boolean folded;
   final Block trim;
   final Block skin;
   final Block pane;
   final Direction front;
   final Direction back;
   final Direction left;
   final Direction right;

   // Preserve the original twelve IDs. The second bank adds models 3 and 4.
   public static int code(int civic, int size, int model) {
      if (civic < 6 || civic > 7 || size < 1 || size > 3 || model < 1 || model > STYLES)
         throw new IllegalArgumentException("请选择站场、规模与款式");
      return 1000 + (civic - 6) * 10 + (model > 2 ? 20 : 0) + 2 * (size - 1) + (model - 1) % 2;
   }

   public static int style(int v) {
      return (v >= 1020 ? 3 : 1) + (v & 1);
   }

   public static boolean train(int v) {
      return (v >= 1000 && v <= 1005) || (v >= 1020 && v <= 1025);
   }

   public static boolean isHub(int v) {
      return train(v) || (v >= 1010 && v <= 1015) || (v >= 1030 && v <= 1035);
   }

   public static String family(int v) {
      return (v >= 1020 ? NEW_NAMES : NAMES)[train(v) ? 0 : 1][v % 10];
   }

   static int size(int v) {
      return v % 10 / 2 + 1;
   }

   public static int width(int v) {
      return train(v) ? 41 + 24 * size(v) : switch(size(v)) {
         case 1 -> 113;
         case 2 -> 161;
         default -> 257;
      };
   }

   private static int singleDepth(int v) {
      return switch (size(v)) {
         case 1 -> 49;
         case 2 -> 55;
         default -> 63;
      };
   }

   private static int pitch(int v) {
      return 2 * (railOffset(v) + 2);
   }

   private static int railOffset(int v) {
      return 6 + size(v);
   }

   public static int railOffset(StreetZone.Lot lot) {
      return railOffset(lot.variant());
   }

   public static int halfPlatform(StreetZone.Lot lot) {
      return (lot.width() - 9) / 2;
   }

   public static int depth(int v) {
      return train(v) ? singleDepth(v) + (size(v) - 1) * pitch(v) : switch(size(v)) {
         case 1 -> 91;
         case 2 -> 133;
         default -> 183;
      };
   }

   // Old receipts retain their original footprint and terminal builder. Never
   // resize an airport from a saved plan or relabel its parking layout.
   private static boolean legacyAirport(StreetZone.Lot lot) {
      int v = lot.variant();
      return v >= 1010 && v <= 1015 && lot.width() == 41 + 24 * size(v) &&
         lot.depth() == (size(v) == 1 ? 59 : size(v) == 2 ? 67 : 73);
   }

   public static int islands(StreetZone.Lot lot) {
      int v = lot.variant();
      return !train(v) ? 0 : (lot.depth() == singleDepth(v) ? 1 : size(v));
   }

   public static int axis(StreetZone.Lot lot, int index) {
      Objects.checkIndex(index, islands(lot));
      return singleDepth(lot.variant()) - 12 + index * pitch(lot.variant());
   }

   public static int floors(int v) {
      return train(v) ? (size(v) == 3 ? 3 : 2) : (size(v) == 1 ? 1 : 2);
   }

   public static int height(int v) {
      return train(v) ? (size(v) == 3 ? 23 : 15) : 15 + size(v) * 2;
   }

   static boolean markers() {
      if (ModList.get() == null || !ModList.get().isLoaded("mtr")) {
         return true;
      } else if (!MetroBridge.available()) {
         throw new IllegalArgumentException("高铁站铺轨需要 MTR 4.1.0-beta.2（NeoForge 1.21.1）");
      } else {
         return false;
      }
   }

   public static MetroPlan rails(StreetZone.Lot lot) {
      if (!train(lot.variant())) {
         throw new IllegalArgumentException("请选择高铁站");
      } else {
         return HubStation.plan(lot, markers());
      }
   }

   public static Map<BlockPos, BlockState> preview(StreetZone.Lot lot) {
      return build(lot, true);
   }

   public static Map<BlockPos, BlockState> build(StreetZone.Lot lot) {
      return build(lot, train(lot.variant()) && markers());
   }

   static Map<BlockPos, BlockState> build(StreetZone.Lot lot, boolean markers) {
      int v = lot.variant();
      boolean legacy = legacyAirport(lot);
      boolean depthMatches = lot.depth() == depth(v) || (v >= 1000 && v <= 1005 && lot.depth() == singleDepth(v));
      if (isHub(v) && lot.angle() == 0 && (legacy || (lot.width() == width(v) && depthMatches)) && lot.floors() == floors(v)) {
         HubBuildings site = train(v) ? new HubStation(lot, markers) :
                 legacy ? new HubAirport(lot) : new HubAerodrome(lot);
         site.build();
         return site.out;
      } else {
         throw new IllegalArgumentException("站场尺寸或朝向已变化，请重新预览");
      }
   }

   static CompoundTag data(Map<BlockPos, BlockState> shell, BlockPos p) {
      return shell instanceof HubBuildings.Shell site ? site.signs.get(p) : null;
   }

   HubBuildings(StreetZone.Lot lot) {
      this.lot = lot;
      this.c = lot.width() / 2;
      this.d = lot.depth();
      this.n = size(lot.variant());
      this.folded = lot.variant() % 2 == 1;
      this.front = lot.facing();
      this.back = this.front.getOpposite();
      this.right = this.front.getClockWise();
      this.left = this.right.getOpposite();
      int model = style(lot.variant());
      this.trim = model == 3 ? Blocks.DEEPSLATE_TILES : model == 4 ? Blocks.RED_TERRACOTTA : this.folded ? Blocks.OXIDIZED_COPPER : Blocks.BLUE_TERRACOTTA;
      this.skin = model == 3 ? Blocks.SMOOTH_QUARTZ : model == 4 ? Blocks.BIRCH_PLANKS : this.folded ? Blocks.SMOOTH_SANDSTONE : Blocks.WHITE_CONCRETE;
      this.pane = model == 3 ? Blocks.GREEN_STAINED_GLASS : model == 4 ? Blocks.LIGHT_GRAY_STAINED_GLASS : this.folded ? Blocks.CYAN_STAINED_GLASS : Blocks.LIGHT_BLUE_STAINED_GLASS;
   }

   abstract void build();

   BlockPos at(int x, int y, int z) {
      return this.lot.pos(this.c + x, y, z);
   }

   void set(BlockPos p, BlockState state) {
      if (state.isAir()) {
         this.out.remove(p);
      } else {
         this.out.put(p, state);
      }
   }

   void put(int x, int y, int z, Block b) {
      this.set(this.at(x, y, z), b.defaultBlockState());
   }

   void fill(int x0, int x1, int y0, int y1, int z0, int z1, Block block) {
      BlockState state = block.defaultBlockState();

      for (int y = y0; y <= y1; y++) {
         for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
               this.set(this.at(x, y, z), state);
            }
         }
      }
   }

   void floor(int x0, int x1, int feet, int z0, int z1, Block block) {
      this.fill(x0, x1, feet - 1, feet - 1, z0, z1, block);
   }

   void column(int x, int lo, int hi, int z, Block block) {
      this.fill(x, x, lo, hi, z, z, block);
   }

   void face(int x, int y, int z, Block b, Direction dir) {
      this.set(this.at(x, y, z), (BlockState)b.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, dir));
   }

   void label(int x, int y, int z, Direction dir, String title, String line) {
      BlockPos support = this.at(x, y, z);
      this.set(support, Blocks.BLACK_CONCRETE.defaultBlockState());
      MetroWorks.sign(this.labels, support.relative(dir), dir, "", title, line);
   }

   void overhead(int x, int feet, int z, Direction dir, String title, String line) {
      this.fill(x - 2, x + 2, feet + 3, feet + 3, z, z, this.trim);
      this.put(x - 1, feet + 3, z, Blocks.SEA_LANTERN);
      this.put(x + 1, feet + 3, z, Blocks.SEA_LANTERN);
      this.label(x, feet + 3, z, dir, title, line);
   }

   void flight(int x, int feet, int z, int dx, int dz, int steps) {
      Direction along = dx == 0 ? (dz > 0 ? this.back : this.front) : (dx > 0 ? this.right : this.left);

      for (int i = 0; i < steps; i++) {
         for (int side = -2; side <= 2; side++) {
            int u = x + dx * i + dz * side;
            int v = z + dz * i - dx * side;
            int h = feet + i;
            this.column(u, h, feet + steps - 1, v, Blocks.AIR);
            if (Math.abs(side) == 2) {
               this.column(u, h - 1, h, v, this.trim);
               this.column(u, h + 1, feet + steps, v, Blocks.GLASS);
            } else {
               if (i > 0) {
                  this.put(u, h - 1, v, this.skin);
               }

               this.face(u, h, v, Blocks.SMOOTH_QUARTZ_STAIRS, along);
            }
         }
      }

      for (int sidex = -1; sidex <= 1; sidex++) {
         int u = x - dx + dz * sidex;
         int v = z - dz - dx * sidex;
         if (this.out.containsKey(this.at(u, feet + steps - 1, v))) {
            this.put(u, feet + steps, v, Blocks.GLASS);
         }
      }
   }

   void bank(int x, int y, int z, int seats, Direction view) {
      for (int i = 0; i < seats; i++) {
         this.face(x + i, y, z, this.folded ? Blocks.SPRUCE_STAIRS : Blocks.DARK_OAK_STAIRS, view.getOpposite());
      }
   }

   void desk(int x, int y, int z, String title, String sub) {
      this.fill(x - 2, x + 2, y, y, z, z, this.skin);

      for (int s : new int[]{-1, 1}) {
         this.put(x + s, y + 1, z, Blocks.BLACK_CONCRETE);
         this.put(x + s, y, z, this.trim);
      }

      this.label(x, y + 1, z, this.front, title, sub);
      this.bank(x - 1, y, z + 1, 3, this.front);
   }

   void control(int x, int y, int z, Direction view, String title, String sub, boolean scanner) {
      for (int i = -3; i <= 3; i += 2) {
         this.column(x + i, y, y + (scanner ? 2 : 0), z, scanner ? Blocks.GRAY_CONCRETE : Blocks.SMOOTH_QUARTZ);
         if (scanner) {
            this.put(x + i, y + 2, z, Blocks.SEA_LANTERN);
         } else {
            this.put(x + i, y + 1, z, Blocks.LIME_STAINED_GLASS);
         }
      }

      this.fill(x - 3, x + 3, y + 3, y + 3, z, z, this.trim);

      for (int ix = -2; ix <= 2; ix += 2) {
         this.put(x + ix, y + 3, z, Blocks.SEA_LANTERN);
      }

      this.label(x, y + 3, z, view, title, sub);
      if (scanner) {
         this.fill(x - 5, x - 4, y, y, z - 2, z + 2, Blocks.POLISHED_DEEPSLATE);

         for (int k = -5; k <= -4; k++) {
            this.put(x + k, y + 1, z, Blocks.BLACK_CONCRETE);
         }

         this.put(x - 5, y + 2, z, Blocks.YELLOW_CONCRETE);
      }
   }

   void amenities(int x, int y, int z) {
      this.fill(x - 4, x + 4, y, y + 3, z + 4, z + 4, this.skin);

      for (int s : new int[]{-4, 0, 4}) {
         this.fill(x + s, x + s, y, y + 3, z, z + 3, this.skin);
      }

      this.fill(x - 4, x + 4, y + 3, y + 3, z, z, this.trim);

      for (int s : new int[]{-2, 2}) {
         this.face(x + s, y, z + 3, Blocks.QUARTZ_STAIRS, this.back);
         this.put(x + s - 1, y, z + 1, Blocks.CAULDRON);
         this.put(x + s, y + 3, z + 2, Blocks.SEA_LANTERN);
      }

      this.label(x, y + 3, z, this.front, "卫生间", "WC");
   }

   void plaza(int extent, boolean station) {
      this.floor(-this.c, this.c, 0, 0, this.d - 1, Blocks.SMOOTH_STONE);

      for (int s : new int[]{-1, 1}) {
         int x = s * extent;
         this.floor(Math.min(s * 6, x), Math.max(s * 6, x), 0, 0, 3, Blocks.GRAY_CONCRETE);

         for (int i = 8; i <= extent; i += 5) {
            this.floor(i * s, i * s, 0, 0, 2, Blocks.WHITE_CONCRETE);
         }

         for (int i = 6; i <= extent; i += 8) {
            this.column(i * s, 0, 3, 4, this.trim);
            this.put(i * s, 4, 4, Blocks.SEA_LANTERN);
         }

         this.column(s * 4, 0, 3, 3, this.skin);
      }

      for (int x = -extent; x <= extent; x++) {
         this.floor(x, x, 5, 2, 5, x % 8 == 0 ? this.trim : this.pane);
         if (Math.abs(x) < 5 && x % 2 == 0) {
            this.floor(x, x, 0, 0, 3, Blocks.WHITE_CONCRETE);
         }

         if (Math.abs(x) >= 6 && Math.abs(x) % 8 == 6) {
            this.put(x, 4, 4, Blocks.SEA_LANTERN);
         }
      }

      for (int x : new int[]{-4, 4}) {
         this.put(x, 4, 3, Blocks.SEA_LANTERN);
      }

      this.overhead(0, 0, 4, this.front, station ? "高铁站" : "航站楼", "← 出发  到达 →");
   }

   void hall(int half, int end, int eave, int ridge, int frontZ) {
      if (style(lot.variant()) > 2) {
         lanternHall(half,end,eave,ridge,frontZ);
         return;
      }
      for (int x = -half; x <= half; x++) {
         int dist = Math.abs(x);
         int from = frontZ + (this.folded && dist < half / 2 ? 2 : 0);
         int span = this.folded ? Math.abs(dist * 2 - half) : dist;
         int y = this.folded ? ridge - (ridge - eave) * span / half : ridge - (ridge - eave) * dist * dist / (half * half);

         for (int z = from; z <= end; z++) {
            boolean edge = z == from || z == end || dist == half;
            boolean rib = (z - frontZ) % 6 == 0;
            if (edge) {
               boolean pier = dist == half ? (z - frontZ) % 5 == 0 : x % 6 == 0;
               this.column(x, 0, y - 1, z, pier ? this.skin : this.pane);
               this.put(x, 4, z, this.trim);
            }

            if (this.folded && dist == half / 2 && z < frontZ + 2) {
               this.column(x, 0, y - 1, z, this.pane);
            }

            this.put(x, y, z, rib ? this.trim : (dist % 9 < 2 ? Blocks.GLASS : this.skin));
            if (rib && z > from && z < end && dist < half) {
               this.put(x, eave - 1, z, this.trim);
               if (x % 6 == 0) {
                  this.column(x, eave, y - 1, z, this.folded ? Blocks.STRIPPED_DARK_OAK_WOOD : Blocks.QUARTZ_PILLAR);
                  this.put(x, eave - 1, z, Blocks.SEA_LANTERN);
               }
            }
         }
      }

      this.fill(-4, 4, 0, 2, frontZ, frontZ + 2, Blocks.AIR);

      for (int side : new int[]{-1, 1}) {
         int x = side * 5;
         this.column(x, 0, 3, frontZ + (this.folded ? 2 : 0), this.skin);
      }
   }

   /** The new bays span the lobby independently. Their clerestory walls
    * seal every roof step, so the saw teeth do not open into the lounge. */
   private void lanternHall(int half, int end, int eave, int ridge, int start) {
      int radius = folded ? 7 : Math.max(6, (half + 1) / 3);
      int cycle = radius * 2;
      int previous = eave;
      for (int x = -half; x <= half; x++) {
         int offset = Math.floorMod(x + radius, cycle);
         int dist = Math.abs(offset - radius);
         int y = folded ? eave + offset * (ridge - eave) / (cycle - 1)
                        : ridge - (ridge - eave) * dist * dist / (radius * radius);
         boolean post = Math.abs(x) == half;
         boolean web = offset == 0 || post;
         for (int z = start; z <= end; z++) {
            boolean edge = z == start || z == end;
            boolean arch = (z - start) % 8 == 0 || edge;
            if (post || edge) {
               column(x, 0, y - 1, z, (post ? arch : (web || x % 6 == 0)) ? trim : pane);
               put(x, 4, z, skin);
               if (eave > 10) put(x, 9, z, skin);
            }
            Block roof = folded ? (offset >= cycle - 3 ? pane : skin) : (dist <= 2 ? Blocks.GLASS : skin);
            put(x, y, z, arch || web ? trim : roof);
            if (x > -half && Math.abs(y - previous) > 1) {
               column(y > previous ? x : x - 1, Math.min(previous,y), Math.max(previous,y)-1,
                      z, arch ? trim : Blocks.GLASS);
            }
            if (arch && !edge && !post) {
               put(x, y-1, z, x % 5 == 0 ? Blocks.SEA_LANTERN : trim);
               if (web && eave > 7 && eave != 17) fill(x-1, x+1, eave-2, eave-2, z, z, trim);
            }
         }
         previous = y;
         if (web && Math.abs(x) > 5) {
            column(x, 0, eave-1, start-1, trim);
            put(x,eave,start-1,Blocks.SEA_LANTERN);
         }
      }
      fill(-4,4,0,2,start,start,Blocks.AIR);
      for (int x : new int[]{-5,5}) column(x,0,3,start,skin);
   }

   private static final class Shell extends LinkedHashMap<BlockPos, BlockState> {
      final Map<BlockPos, CompoundTag> signs = new HashMap<>();
   }
}
