package com.sora.splineroads.editor;

import net.minecraft.world.level.block.Blocks;

final class HubAirport extends HubBuildings {
   private final int end = this.d - 31;
   private final int half = this.c - 10;
   private final int up = this.n == 1 ? 0 : 5;
   private final int security = this.n == 1 ? 15 : 21;

   HubAirport(StreetZone.Lot lot) {
      super(lot);
   }

   @Override
   void build() {
      this.plaza(this.half, false);
      this.hall(this.half, this.end, this.up + 6, this.up + 10, 5);
      this.fill(0, 0, 0, 3, 10, this.end, this.trim);
      if (this.up > 0) {
         this.floor(-this.half + 1, this.half - 1, this.up, 9, this.end - 1, Blocks.SMOOTH_QUARTZ);
         this.fill(-this.half + 1, this.half - 1, this.up, this.up, 9, 9, Blocks.GLASS);

         for (int x = -this.half + 4; x < this.half; x += 6) {
            for (int z = 12; z < this.end; z += 6) {
               this.put(x, 4, z, Blocks.SEA_LANTERN);
            }
         }

         this.flight(-8, 0, 10, 0, 1, this.up);
         this.overhead(-8, 0, 9, this.front, "出发 ↑", "Departures");
         this.desk(-this.half + 5, 0, 13, "行李寄存", "Storage");
         this.amenities(-this.half + 7, 0, 18);
         this.desk(-8, 0, this.end - 6, "地面服务", "Services");

         for (int x = -this.half + 4; x < -14; x += 8) {
            this.bank(x, 0, this.end - 8, 4, this.back);
         }

         this.desk(9, this.up, 16, "问讯", "Information");
         this.amenities(this.half - 7, this.up, 12);
         this.desk(this.half - 7, this.up, this.end - 8, "餐饮区", "Café");

         for (int z = this.security + 3; z < this.end - 3; z += 4) {
            for (int x = 4; x < this.half - 13; x += 8) {
               this.bank(x, this.up, z, 5, this.back);
            }
         }
      }

      this.departures();
      this.arrivals();
      this.apron();
      this.tower();
   }

   private int gate(int i) {
      return -8 - i * (this.folded ? 13 : 12);
   }

   private void departures() {
      int check = this.n == 1 ? 12 : 17;
      this.desk(-this.half + 5, this.up, check, "值机 · 托运", "Check-in");
      if (this.n > 1) {
         this.desk(-17, this.up, check, "人工值机", "Check-in");
      }

      if (this.n == 3) {
         this.desk(-28, this.up, check, "团队值机", "Groups");
      }

      this.fill(-6, -2, this.up, this.up + 2, check + 1, check + 1, this.trim);

      for (int i = 0; i < 3; i++) {
         int x = -2 - 2 * i;
         this.put(x, this.up, check, this.trim);
         this.put(x, this.up + 1, check, Blocks.BLACK_CONCRETE);
         this.put(x, this.up + 2, check, Blocks.SEA_LANTERN);
      }

      this.overhead(-4, this.up, check, this.front, "自助值机", "Self check-in");
      this.fill(-this.half + 1, -12, this.up, this.up + 2, this.security, this.security, this.pane);
      this.fill(-4, this.up > 0 ? this.half - 1 : -1, this.up, this.up + 2, this.security, this.security, this.pane);
      this.control(-8, this.up, this.security, this.front, "安检", "Security", true);

      for (int i = 0; i < this.n; i++) {
         int x = this.gate(i);

         for (int z = this.security + 4; z < this.end - 4; z += 3) {
            this.bank(x - 5, this.up, z, 4, this.folded ? this.back : this.front);
            if (i == 0) {
               this.bank(-5, this.up, z, 4, this.back);
            }
         }

         this.control(x, this.up, this.end - 3, this.front, "登机口 " + (i + 1), "Boarding", false);
         this.floor(x, x, this.up, this.security + 1, this.end, Blocks.YELLOW_CONCRETE);
         int tip = this.end + (this.folded && i % 2 == 0 ? 8 : 5);
         this.floor(x - 2, x + 2, this.up, this.end, tip, Blocks.SMOOTH_QUARTZ);

         for (int zx = this.end; zx <= tip; zx++) {
            for (int s : new int[]{-2, 2}) {
               this.column(x + s, this.up, this.up + 2, zx, zx % 3 == 0 ? this.trim : this.pane);
            }

            this.floor(x - 2, x + 2, this.up + 4, zx, zx, this.skin);
            if (zx % 3 == 0) {
               this.put(x, this.up + 3, zx, Blocks.SEA_LANTERN);
            }
         }

         this.fill(x - 1, x + 1, this.up, this.up + 2, this.end, this.end, Blocks.AIR);
         if (this.up > 0) {
            for (int s : new int[]{-2, 2}) {
               this.column(x + s, 0, this.up - 2, tip, this.trim);
            }

            this.flight(x, 0, tip + this.up, 0, -1, this.up);
         }

         for (int zx = tip + this.up + 1; zx <= this.end + 15; zx++) {
            this.put(x, -1, zx, Blocks.YELLOW_CONCRETE);
         }

         this.floor(x - 5, x - 3, 0, this.end + 12, this.end + 12, Blocks.WHITE_CONCRETE);
         this.floor(x - 4, x - 4, 0, this.end + 8, this.end + 15, Blocks.YELLOW_CONCRETE);
      }

      this.overhead(-8, this.up, this.security + 3, this.front, "候机厅", "Gates");
      if (this.n == 1) {
         this.amenities(-this.half + 5, 0, this.end - 5);
      }
   }

   private void arrivals() {
      this.floor(9, 9, 0, 10, this.end + 14, Blocks.CYAN_CONCRETE);
      this.floor(3, 9, 0, 10, 10, Blocks.CYAN_CONCRETE);
      this.fill(7, 11, 0, 2, this.end, this.end, Blocks.AIR);

      for (int x : new int[]{6, 12}) {
         this.fill(x, x, 0, 2, this.end + 1, this.end + 5, this.pane);
      }

      this.floor(6, 12, 4, this.end + 1, this.end + 5, this.trim);
      this.overhead(9, 0, this.end + 5, this.back, "到达", "Arrivals");
      this.fill(1, 5, 0, 2, this.end - 3, this.end - 3, this.pane);
      this.fill(13, this.half - 1, 0, 2, this.end - 3, this.end - 3, this.pane);
      this.control(9, 0, this.end - 3, this.back, "到达通道", "Arrivals", false);
      int count = this.n == 1 ? 1 : this.n;

      for (int i = 0; i < count; i++) {
         int x = 15 + 10 * i;
         int z = this.end - 10;

         for (int u = -3; u <= 3; u++) {
            for (int v = -3; v <= 3; v++) {
               int a = Math.abs(u);
               int b = Math.abs(v);
               if (a + b != 6) {
                  if (a != 3 && b != 3 && a + b != 4) {
                     this.put(x + u, 0, z + v, Blocks.SMOOTH_STONE);
                  } else {
                     this.put(x + u, 0, z + v, Blocks.POLISHED_DEEPSLATE);
                  }
               }
            }
         }

         this.fill(x - 1, x + 1, 1, 1, z - 1, z + 1, this.trim);
         this.label(x, 2, z, this.back, "行李提取", "Belt " + (i + 1));
         this.label(x, 2, z, this.front, "行李提取", "Belt " + (i + 1));
         this.put(x - 2, 1, z - 2, Blocks.RED_TERRACOTTA);
         this.put(x + 2, 1, z + 2, Blocks.BROWN_TERRACOTTA);
      }

      this.desk(this.half - 5, 0, 12, "行李查询", "Lost bags");
      this.overhead(9, 0, 12, this.back, "出口 ↓", "Exit");
      if (this.n > 1) {
         this.bank(3, 0, 16, 4, this.front);
         this.bank(3, 0, 19, 4, this.front);
         this.amenities(this.half - 7, 0, this.end - 18);
      }
   }

   private void apron() {
      int runway = this.d - 7;
      int taxi = this.d - 15;
      this.floor(-this.c, this.c, 0, taxi - 2, taxi + 2, Blocks.POLISHED_ANDESITE);
      this.floor(-this.c, this.c, 0, runway - 5, runway + 5, Blocks.GRAY_CONCRETE);

      for (int x = -this.c; x <= this.c; x++) {
         this.put(x, -1, taxi, Blocks.YELLOW_CONCRETE);
         if (Math.abs(x) % 6 < 3) {
            this.put(x, -1, runway, Blocks.WHITE_CONCRETE);
         }

         for (int s : new int[]{-1, 1}) {
            this.put(x, -1, runway + s * 4, x % 8 == 0 ? Blocks.SEA_LANTERN : Blocks.WHITE_CONCRETE);
            if (x % 6 == 0) {
               this.put(x, -1, taxi + s * 2, Blocks.LIGHT_BLUE_CONCRETE);
            }

            if (this.c - Math.abs(x) >= 3 && this.c - Math.abs(x) <= 7) {
               this.put(x, -1, runway + s, Blocks.WHITE_CONCRETE);
               this.put(x, -1, runway + s * 3, Blocks.WHITE_CONCRETE);
            }
         }
      }

      for (int s : new int[]{-1, 1}) {
         int x = s * (this.c - 10);
         this.floor(x - 2, x + 2, 0, taxi + 1, runway - 1, Blocks.POLISHED_ANDESITE);
         this.floor(x, x, 0, taxi, runway - 1, Blocks.YELLOW_CONCRETE);

         for (int i = 0; i < 5; i++) {
            this.put(x - i * s, -1, taxi + i, Blocks.YELLOW_CONCRETE);
         }
      }

      int x = this.c - 8;

      for (int side : new int[]{-6, 6}) {
         this.fill(x + side, x + side, 0, 5, this.end + 2, this.end + 11, this.skin);
      }

      this.fill(x - 6, x + 6, 0, 5, this.end + 2, this.end + 2, this.trim);

      for (int i = -6; i <= 6; i++) {
         int h = 6 + (6 - Math.abs(i)) / 3;
         this.floor(x + i, x + i, h + 1, this.end + 2, this.end + 11, i % 4 == 0 ? Blocks.GLASS : this.skin);
         this.column(x + i, 5, h, this.end + 11, this.trim);
         this.column(x + i, 5, h, this.end + 2, this.trim);
      }

      this.label(x, 5, this.end + 11, this.back, "地勤机库", "Hangar");

      for (int i = -4; i <= 4; i += 4) {
         this.bank(x + i, 0, this.end + 3, 2, this.back);
      }
   }

   private void tower() {
      int x = this.c - 5;
      int z = 16;
      int h = 8 + 2 * this.n;
      this.fill(x - 1, x + 1, 0, h - 1, z - 1, z + 1, this.skin);
      this.floor(x - 3, x + 3, h, z - 3, z + 3, this.trim);

      for (int i = -3; i <= 3; i++) {
         for (int k = -3; k <= 3; k++) {
            if (Math.abs(i) == 3 || Math.abs(k) == 3) {
               this.column(x + i, h, h + 2, z + k, Math.abs(i * k) == 9 ? this.skin : this.pane);
            }
         }
      }

      for (int i = 0; i < h; i++) {
         this.face(x, i, z - 2, Blocks.LADDER, this.front);
      }

      this.label(x, 3, z + 1, this.back, "塔台", "Tower");
      this.floor(x - 4, x + 4, h + 4, z - 4, z + 4, this.trim);
      this.fill(x - 2, x + 2, h, h, z + 2, z + 2, Blocks.BLACK_CONCRETE);
      this.bank(x - 1, h, z, 3, this.back);
      this.put(x, h + 2, z, Blocks.SEA_LANTERN);
      this.column(x, h + 4, h + 5, z, Blocks.WHITE_CONCRETE);
      this.put(x, h + 6, z, Blocks.RED_CONCRETE);
   }
}
