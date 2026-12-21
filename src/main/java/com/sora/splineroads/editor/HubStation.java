package com.sora.splineroads.editor;

import com.sora.splineroads.editor.MetroPlan.Kind;
import com.sora.splineroads.editor.MetroPlan.Level;
import com.sora.splineroads.editor.MetroPlan.Mode;
import com.sora.splineroads.editor.MetroPlan.Request;
import com.sora.splineroads.editor.MetroPlan.Span;
import com.sora.splineroads.editor.MetroPlan.Stop;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class HubStation extends HubBuildings {
   private final boolean markers;
   private final boolean bridge;
   private final int last;
   private final int count;
   private final int half;
   private final int entry;
   private final int gate;
   private final int stair;
   private final int rim;

   HubStation(StreetZone.Lot lot, boolean markers) {
      super(lot);
      this.markers = markers;
      this.bridge = this.n == 3;
      this.count = islands(lot);
      this.last = axis(lot, this.count - 1);
      this.rim = railOffset(lot) - 2;
      this.half = this.c - 7;
      this.entry = axis(lot, 0) - this.rim - 4;
      int model = style(lot.variant());
      this.gate = (model == 3 ? 13 : model == 4 ? 12 : 10) + 2 * n;
      this.stair = (model == 3 ? 15 : model == 4 ? 11 : 13) + 5 * n;
   }

   static MetroPlan plan(StreetZone.Lot lot, boolean markers) {
      int length = 2 * halfPlatform(lot);
      int count = islands(lot);
      Direction along = lot.facing().getAxis() == Axis.Z ? Direction.EAST : Direction.SOUTH;
      ArrayList<Stop> stops = new ArrayList<>(count);
      ArrayList<Span> spans = new ArrayList<>(6 * count);

      for (int i = 0; i < count; i++) {
         BlockPos position = lot.pos(lot.width() / 2, 0, axis(lot, i));
         Stop stop = new Stop(
            position,
            family(lot.variant()),
            Level.ELEVATED,
            6,
            true,
            Integer.toString(2 * i + 1),
            Integer.toString(2 * i + 2),
            length,
            2 * railOffset(lot) - 3,
            List.of(),
            false
         );
         Request request = new Request(List.of(stop), length, null, Mode.SINGLE, along, List.of(), false, false);
         MetroPlan pair = markers ? MetroMarkers.plan(request) : MetroRails.plan(request);
         if (count == 1) {
            return pair;
         }

         stops.add(stop);

         for (Span s : pair.spans()) {
            spans.add(new Span(s.from(), s.to(), s.angle1(), s.angle2(), s.kind(), s.kind() == Kind.PLATFORM ? i : s.station(), s.track(), s.samples()));
         }
      }

      return new MetroPlan(new Request(stops, length, null, Mode.SINGLE, along, List.of(), false, false), along, spans, null, markers);
   }

   @Override
   void build() {
      this.plaza(this.half, true);
      this.hall(this.half, this.entry, this.bridge ? 17 : 7, this.bridge ? 22 : 12, 5);
      this.fill(0, 0, 0, 4, 10, this.last + this.rim, this.trim);
      this.fill(-this.half + 1, this.half - 1, 0, 3, this.entry, this.entry, Blocks.AIR);
      this.fill(0, 0, 0, 4, this.entry, this.entry, this.trim);

      for (int side : new int[]{-1, 1}) {
         for (int z = this.entry; z <= this.last + this.rim; z++) {
            this.column(side * this.half, 0, 4, z, (z - this.entry) % 5 == 0 ? this.skin : this.pane);
         }
      }

      this.fill(-this.half, this.half, 0, 4, this.last + this.rim, this.last + this.rim, this.skin);
      this.floor(-this.half, this.half, 6, this.entry, this.last + this.rim, Blocks.SMOOTH_STONE);

      for (int x = -this.half + 3; x < this.half; x += 6) {
         for (int z = this.entry; z <= this.last + this.rim - 1; z += 5) {
            this.put(x, 5, z, Blocks.SEA_LANTERN);
         }
      }

      for (int s : new int[]{-1, 1}) {
         this.floor(s * this.gate, s * this.gate, 0, 10, this.entry, s < 0 ? Blocks.YELLOW_CONCRETE : Blocks.CYAN_CONCRETE);
         this.floor(Math.min(3 * s, s * this.gate), Math.max(3 * s, s * this.gate), 0, 10, 10, s < 0 ? Blocks.YELLOW_CONCRETE : Blocks.CYAN_CONCRETE);
         int u = s * (this.stair + 1);
         this.floor(u, u, 0, this.entry - 1, this.bridge && s < 0 ? axis(this.lot, 0) : this.last, s < 0 ? Blocks.YELLOW_CONCRETE : Blocks.CYAN_CONCRETE);
         this.floor(
            Math.min(s * this.gate, u), Math.max(s * this.gate, u), 0, this.entry - 1, this.entry - 1, s < 0 ? Blocks.YELLOW_CONCRETE : Blocks.CYAN_CONCRETE
         );
      }

      this.fill(-10, -6, 0, 2, 13, 13, this.trim);
      this.desk(-this.half + (style(lot.variant()) > 2 ? 3 : 4), 0, 12, "售票 · 改签", "Tickets");
      this.desk(this.half - 5, 0, 12, "问讯 · 失物", "Information");

      for (int i = 0; i < 3; i++) {
         int x = -6 - i * 2;
         if (this.markers) {
            this.put(x, 0, 12, this.trim);
            this.put(x, 1, 12, Blocks.BLACK_CONCRETE);
            this.put(x, 2, 12, Blocks.SEA_LANTERN);
         } else {
            BlockState machine = MetroWorks.ticketMachine(this.front);
            this.set(this.at(x, 0, 12), MetroWorks.set(machine, "half", "lower"));
            this.set(this.at(x, 1, 12), MetroWorks.set(machine, "half", "upper"));
         }
      }

      this.overhead(-8, 0, 12, this.front, "自助售票", "Tickets");
      this.fill(-this.half + 1, -this.gate - 4, 0, 2, 15, 15, this.pane);
      this.fill(-this.gate + 4, -1, 0, 2, 15, 15, this.pane);
      this.control(-this.gate, 0, 15, this.front, "实名安检", "Security", true);
      this.fill(1, this.gate - 4, 0, 2, this.entry - 3, this.entry - 3, this.pane);
      this.fill(this.gate + 4, this.half - 1, 0, 2, this.entry - 3, this.entry - 3, this.pane);
      this.control(this.gate, 0, this.entry - 3, this.back, "到达 · 出站", "Exit", false);
      this.amenities(this.half - (n==1 && style(lot.variant())==3 ? 5 : 6), 0, this.entry - 8);
      this.bank(4, 0, 16, 5, this.front);
      this.overhead(6, 0, 16, this.back, "接站厅", "Arrivals");
      if (this.bridge) {
         this.skyHall();
      } else {
         this.lounge(0, 18, this.entry - 3);
      }

      if (style(lot.variant()) > 2) {
         portals();
      } else if (this.folded) {
         this.wings();
      }

      MetroPlan plan = plan(this.lot, this.markers);

      for (int ix = 0; ix < this.count; ix++) {
         this.island(plan, ix);
      }

      BlockState rail = this.markers
         ? (BlockState)Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, plan.forward().getAxis())
         : MetroWorks.node(MetroWorks.mtr("rail"), plan.forward().getAxis() == Axis.X ? 0 : 4);

      for (Span span : plan.spans()) {
         this.set(span.from(), rail);
         this.set(span.to(), rail);
      }
   }

   private void island(MetroPlan plan, int index) {
      int axis = axis(this.lot, index);
      Stop stop = (Stop)plan.request().stops().get(index);
      this.tracks(plan, index, axis);
      this.flight(this.stair, 0, axis, -1, 0, 7);
      if (this.bridge) {
         this.flight(-this.stair + 6, 7, axis, -1, 0, 7);
      } else {
         this.flight(-this.stair, 0, axis, 1, 0, 7);
      }

      this.label(this.stair - 9, 10, axis, this.left, "到达 ↓", "Exit");
      this.overhead(this.stair + 1, 0, axis - 3, this.back, "出站 ↑", "Exit");
      this.overhead(-this.stair - 1, this.bridge ? 14 : 0, axis - 3, this.front, "站台 →", stop.one() + " / " + stop.two());
   }

   private void lounge(int y, int first, int check) {
      int x = this.bridge ? this.stair + 1 : this.gate;

      for (int z = first; z < check - 1; z += 3) {
         this.bank(-x + 4, y, z, this.folded ? 4 : 5, this.front);
         this.bank(-x - 8, y, z, 5, this.back);
         if (this.n > 1) {
            this.bank(-5, y, z, 4, this.front);
         }
      }

      this.overhead(-x, y, first, this.front, "候车厅", "Waiting");
      this.fill(-this.half + 1, -x - 4, y, y + 2, check, check, this.pane);
      this.fill(-x + 4, -1, y, y + 2, check, check, this.pane);
      this.control(-x, y, check, this.front, this.count == 1 ? "检票 · 1 / 2" : "检票 · 1–" + this.count * 2, "Platforms", false);
   }

   private void skyHall() {
      this.floor(-this.half + 1, this.half - 1, 14, 10, this.entry, Blocks.SMOOTH_QUARTZ);
      this.fill(-this.half + 1, this.half - 1, 14, 14, 10, 10, Blocks.GLASS);
      this.fill(-this.half + 1, -1, 14, 17, this.entry, this.entry, Blocks.AIR);
      this.floor(-this.half, -1, 14, this.entry, this.last + 4, Blocks.SMOOTH_QUARTZ);

      for (int x : new int[]{-this.half, 0}) {
         this.fill(x, x, 14, 18, this.entry, this.last + 4, this.pane);
      }

      this.fill(-this.half, 0, 14, 18, this.last + 4, this.last + 4, this.pane);

      for (int x = -this.half; x <= 0; x++) {
         this.floor(x, x, 20, this.entry, this.last + 4, x % 6 == 0 ? this.trim : this.skin);
         if (x % 6 == 0) {
            for (int i = 0; i < this.count; i++) {
               this.put(x, 18, axis(this.lot, i), Blocks.SEA_LANTERN);
            }
         }
      }

      for (int xx = -this.half + 5; xx < this.half - 2; xx += 8) {
         for (int z = 13; z < this.entry; z += 8) {
            if (Math.abs(xx + this.gate) >= 4) {
               this.column(xx, 7, 12, z, Blocks.CHAIN);
               this.put(xx, 6, z, Blocks.SEA_LANTERN);
            }
         }
      }

      for (int s : new int[]{-1, 1}) {
         for (int zx = 19; zx < this.entry; zx += 8) {
            int xx = s * (this.half - 12);
            this.column(xx, 0, 12, zx, Blocks.QUARTZ_PILLAR);
            this.fill(xx - 2, xx + 2, 12, 12, zx, zx, this.skin);
         }
      }

      this.flight(-this.gate, 0, 18, 0, 1, 14);
      this.overhead(-this.gate, 0, 17, this.front, "上层候车 ↑", "Departures");
      this.floor(-this.stair - 1, -this.gate, 14, 33, 33, Blocks.YELLOW_CONCRETE);
      this.floor(-this.stair - 1, -this.stair - 1, 14, 33, this.last, Blocks.YELLOW_CONCRETE);

      for (int xx = -this.half + 3; xx < this.half - 5; xx += 10) {
         this.bank(xx, 14, 12, 5, this.back);
      }

      this.amenities(this.half - 8, 14, 15);
      this.desk(8, 14, 21, "旅客服务", "Service");
      this.desk(20, 14, 21, "餐饮区", "Café");

      for (int zx = 25; zx < this.entry - 2; zx += 4) {
         for (int xx = 5; xx < this.half - 6; xx += 9) {
            this.bank(xx, 14, zx, 5, this.front);
         }
      }

      this.lounge(14, 35, this.entry + 2);
   }

   // A pair of separate express portals in the three-vault terminal.
   // The sawtooth design instead connects the arrivals side to a sheltered
   // arcade at the edge of the building, parallel to the pick-up lane.
   private void portals() {
      if (!folded) {
         for (int side : new int[]{-1,1}) {
            int x = side * gate;
            fill(x-1,x+1,0,3,0,10,Blocks.AIR);
            floor(x,x,0,0,10,side < 0 ? Blocks.YELLOW_CONCRETE : Blocks.CYAN_CONCRETE);
            for (int s : new int[]{-1,1}) {
               column(x+2*s,0,4,1,trim);
               column(x+2*s,0,5,5,trim);
            }
            for (int k=-3;k<=3;k++) floor(x+k,x+k,7-Math.abs(k)/2,1,5,Math.abs(k)==3?trim:pane);
            overhead(x,0,2,front,side<0?"快速进站":"到达出口",side<0?"Express":"Arrivals");
         }
      } else {
         // Exit leads to the public side of the exit gates.
         int exitZ=10;
         fill(half,half,0,2,exitZ-1,exitZ+1,Blocks.AIR);
         floor(half-2,half+4,0,exitZ,exitZ,Blocks.CYAN_CONCRETE);
         overhead(half-2,0,exitZ,back,"接送区 →","Pick-up");
         for (int side : new int[]{-1,1}) {
            int x=side*(half+5);
            for(int z=2;z<entry-1;z++) {
               floor(Math.min(side*half,x),Math.max(side*half,x),6,z,z,
                  z%4==2 ? trim : Blocks.GLASS);
               if(z%4==2) {
                  column(x,0,4,z,skin);
                  put(x-side,4,z,Blocks.SEA_LANTERN);
               }
            }
            floor(x-side,x-side,0,1,exitZ,side<0?Blocks.GRAY_CONCRETE:Blocks.CYAN_CONCRETE);
         }
         fill(half+2,half+4,0,3,0,exitZ,Blocks.AIR);
      }
   }

   private void wings() {
      for (int side : new int[]{-1, 1}) {
         int u = side * (this.half + 3);

         for (int z = 6; z < this.entry; z += 4) {
            for (int h = 0; h <= 8; h++) {
               this.put(u - side * (h / 3), h, z, this.trim);
            }
         }

         for (int z = 6; z < this.entry; z++) {
            this.floor(Math.min(u, side * this.half), Math.max(u, side * this.half), 6, z, z, z % 4 == 2 ? this.trim : this.pane);
         }
      }
   }

   private void tracks(MetroPlan plan, int index, int axis) {
      int length = plan.request().length(index) / 2;
      BlockState edge = this.markers
         ? Blocks.SMOOTH_QUARTZ.defaultBlockState()
         : MetroWorks.set(MetroWorks.set(MetroWorks.mtr("platform"), "door_type", "none"), "side", "0");
      BlockState frontTile = this.markers ? edge : MetroWorks.set(edge, "facing", this.front.getName());
      BlockState rearTile = this.markers ? edge : MetroWorks.set(edge, "facing", this.back.getName());

      for (int x = -this.c; x <= this.c; x++) {
         for (int side : new int[]{-1, 1}) {
            int z = axis + side * (this.rim + 2);
            this.floor(x, x, 6, z - 1, z + 1, Blocks.POLISHED_ANDESITE);
            int guard = axis + side * (this.rim + 4);
            if (guard < this.d) {
               this.floor(x, x, 6, guard, guard, this.trim);
               this.put(x, 6, guard, Blocks.GLASS);
            }

            if (Math.abs(x) <= length) {
               this.set(this.at(x, 6, axis + side * this.rim), side < 0 ? frontTile : rearTile);
               this.put(x, 6, axis + side * (this.rim - 1), Blocks.YELLOW_CONCRETE);
            }
         }

         this.floor(x, x, 6, axis - this.rim, axis + this.rim, Blocks.SMOOTH_STONE);
         if (Math.abs(x) <= length) {
            this.floor(x, x, 7, axis - this.rim + 2, axis + this.rim - 2, Blocks.SMOOTH_QUARTZ);
            if (Math.abs(x) == length) {
               this.fill(x, x, 7, 7, axis - this.rim + 1, axis + this.rim - 1, Blocks.GLASS);
            }

            for (int k = -this.rim - 3; k <= this.rim + 3; k++) {
               if (!this.bridge || x < -this.half || x > 0 || axis + k > this.last + 4) {
                  int y = this.folded ? 12 + Math.abs(k) / 4 : 14 - Math.abs(k) / 4;
                  this.put(x, y, axis + k, x % 7 == 0 ? this.trim : (Math.abs(k) % 5 == 0 ? Blocks.GLASS : this.skin));
                  if (x % 7 == 0 && Math.abs(k) == this.rim) {
                     this.put(x, y - 1, axis + k, Blocks.SEA_LANTERN);
                  }
               }
            }

            if (x % 8 == 0 && Math.abs(x) < this.stair - 9) {
               this.column(x, 7, this.bridge ? 12 : (this.folded ? 11 : 13), axis, this.trim);
            }

            if (Math.abs(x) >= this.half + 1 && x % 6 == 0) {
               this.column(x, 0, 4, axis, this.skin);
            }
         }
      }

      Stop stop = (Stop)plan.request().stops().get(index);
      int outer = this.count == 1 ? 0 : 1;

      for (int bay = -outer; bay <= outer; bay++) {
         int x = bay * (this.half - 6);
         if (bay != 0) {
            this.column(x, 0, 4, axis, Blocks.QUARTZ_PILLAR);
            this.column(x, 7, this.bridge && x < 0 ? 12 : (this.folded ? 11 : 13), axis, this.trim);
         }

         for (int side : new int[]{-1, 1}) {
            Direction view = side > 0 ? this.back : this.front;
            this.bank(x - 2, 7, axis + 2 * side, 5, view);
            boolean one = view == plan.forward().getClockWise();
            this.label(x, 10, axis, view, (one ? stop.one() : stop.two()) + " 站台", "Platform");
         }
      }
   }
}
