package com.sora.splineroads.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class MetroAccess {
   private static final int TRANSFER = -7;
   private final MetroPlan.Stop stop;
   private final Direction along;
   private final Direction across;
   private final int half;
   private final int hall;
   private final List<MetroAccess.Route> paths = new ArrayList<>();
   private final Set<MetroAccess.Cell> ramps = new HashSet<>();
   private final Set<MetroAccess.Cell> fronts = new HashSet<>();
   private final Map<MetroAccess.Cell, Boolean> walk = new LinkedHashMap<>();
   private final Set<MetroAccess.Cell> doors = new HashSet<>();
   private int incoming;
   private int incomingU = -7;
   private MetroAccess.Obstruction hit;
   private MetroAccess.Route attempt;

   private MetroAccess(Direction dir, MetroPlan.Stop s) {
      this.stop = s;
      this.along = dir;
      this.across = dir.getClockWise();
      this.half = s.halfWidth();
      this.hall = s.hallY();
   }

   private int project(Direction d, BlockPos p) {
      return (p.getX() - this.stop.surface().getX()) * d.getStepX() + (p.getZ() - this.stop.surface().getZ()) * d.getStepZ();
   }

   private MetroAccess.Cell local(BlockPos p) {
      return new MetroAccess.Cell(this.project(this.along, p), this.project(this.across, p));
   }

   private BlockPos pos(MetroAccess.Cell c) {
      return this.stop.surface().atY(this.hall).relative(this.along, c.u).relative(this.across, c.v);
   }

   private List<BlockPos> mouths() {
      if (!this.stop.exits().isEmpty()) {
         return this.stop.exits();
      } else {
         int n = Math.abs(this.hall - this.stop.surface().getY()) + 4;
         BlockPos base = this.stop.surface().relative(this.along, n);
         return List.of(base.relative(this.across, this.half + 4), base.relative(this.across, -this.half - 4));
      }
   }

   static List<BlockPos> entrances(MetroPlan p) {
      if (p.request().mode() != MetroPlan.Mode.LINK && p.request().mode() != MetroPlan.Mode.EXTEND) {
         ArrayList<BlockPos> entries = new ArrayList<>();

         for (MetroPlan.Stop stop : p.request().stops()) {
            entries.addAll(new MetroAccess(p.forward(), stop).mouths());
         }

         return List.copyOf(entries);
      } else {
         return List.of();
      }
   }

   static List<List<BlockPos>> connections(MetroPlan p) {
      return lines(p, false);
   }

   static List<List<BlockPos>> sketch(MetroPlan p) {
      return lines(p, true);
   }

   private static List<List<BlockPos>> lines(MetroPlan p, boolean sketch) {
      if (p.request().mode() == MetroPlan.Mode.LINK) {
         return List.of();
      } else {
         ArrayList<List<BlockPos>> lines = new ArrayList<>();
         int station = 0;

         for (MetroPlan.Stop stop : p.request().stops()) {
            MetroAccess access = new MetroAccess(p.forward(), stop);
            if (p.request().mode() == MetroPlan.Mode.EXTEND) {
               lines.add(MetroTransfer.route(p));
            } else {
               access.route(station++, sketch);

               for (MetroAccess.Route path : access.paths) {
                  ArrayList<BlockPos> line = new ArrayList<>();
                  line.add(path.origin);
                  if (path.corner()) {
                     line.add(path.start());
                  }

                  line.add(path.start().relative(path.flight, path.lead - 1));
                  if (path.rise != 0 || !path.bends.isEmpty()) {
                     line.add(path.start().relative(path.flight, path.run()).atY(path.origin.getY() + path.rise));
                  }

                  for (MetroAccess.Cell c : path.bends) {
                     BlockPos at = access.pos(c);
                     if (!at.equals(line.get(line.size() - 1))) {
                        line.add(at);
                     }
                  }

                  lines.add(List.copyOf(line));
               }
            }
         }

         return List.copyOf(lines);
      }
   }

   static int extensionGap(MetroPlan.Stop stop, Direction forward, int side, int gap) {
      MetroAccess access = new MetroAccess(forward, stop);
      access.route(0, false);

      for (MetroAccess.Cell cell : access.ramps) {
         gap = Math.max(gap, side * cell.v + 2);
      }

      for (MetroAccess.Cell cell : access.walk.keySet()) {
         gap = Math.max(gap, side * cell.v + 2);
      }

      return gap;
   }

   private boolean manual() {
      return this.stop.turns().stream().anyMatch(t -> t != 0);
   }

   private MetroAccess.Cell obstructs(int side, int u) {
      for (Set<MetroAccess.Cell> cells : List.of(this.ramps, this.fronts, this.walk.keySet())) {
         for (MetroAccess.Cell c : cells) {
            if (side * c.v > this.half && Math.abs(c.u - u) <= 2) {
               return c;
            }
         }
      }

      return null;
   }

   private int transfer(int side) {
      if (this.manual() && this.obstructs(side, -7) != null) {
         for (int u = 0; u <= 8; u++) {
            if (this.obstructs(side, u) == null) {
               return u;
            }

            if (u != 5 && this.obstructs(side, -u) == null) {
               return -u;
            }
         }

         return -7;
      } else {
         return -7;
      }
   }

   static boolean paidPort(MetroPlan.Site site, int side) {
      MetroAccess a = new MetroAccess(site.forward(), site.stop());
      if (!a.manual()) {
         return true;
      } else {
         a.route(0, false);
         return a.transfer(side) == -7 && a.obstructs(side, -7) == null;
      }
   }

   static Map<BlockPos, BlockState> transferDoors(MetroPlan plan) {
      if (plan.request().mode() != MetroPlan.Mode.EXTEND) {
         return Map.of();
      } else {
         List<BlockPos> line = MetroTransfer.route(plan);
         Direction d = MetroTransfer.along(line.get(0), line.get(1));
         BlockPos door = line.get(0).relative(d);
         LinkedHashMap<BlockPos, BlockState> result = new LinkedHashMap<>();

         for (int w = -1; w <= 1; w++) {
            BlockPos p = door.relative(d.getClockWise(), w);
            if (plan.request().sites().get(0).stop().level() == MetroPlan.Level.UNDERGROUND) {
               BlockState closed = (BlockState)Blocks.CRIMSON_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, d);
               result.put(p, (BlockState)closed.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
               result.put(p.above(), (BlockState)closed.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
            } else {
               result.put(p, (BlockState)Blocks.CRIMSON_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, d));
            }
         }

         return result;
      }
   }

   private boolean blocked(BlockPos at, String what) {
      if (this.hit == null) {
         this.hit = new MetroAccess.Obstruction(at, what);
      }

      return false;
   }

   private static String label(int n) {
      return n < 26 ? String.valueOf((char)(65 + n)) : Integer.toString(n + 1);
   }

   static MetroPlan.Stop fitStreet(Direction along, MetroPlan.Stop s, int station, Predicate<BlockPos> obstructed) {
      MetroAccess access = new MetroAccess(along, s);
      ArrayList<Integer> turns = new ArrayList<>(s.turns());

      try {
         access.route(station, false, obstructed, turns);
      } catch (MetroSurvey.Conflict var7) {
         return s;
      }

      return turns.equals(s.turns())
         ? s
         : new MetroPlan.Stop(
            s.surface(),
            s.name(),
            s.level(),
            s.offset(),
            s.island(),
            s.one(),
            s.two(),
            s.length(),
            s.width(),
            s.exits(),
            s.overRoad(),
            s.entryStyle(),
            s.platformStyle(),
            s.hallStyle(),
            turns
         );
   }

   private boolean crossesRoad(BlockPos start, Direction d, Predicate<BlockPos> obstructed) {
      Direction right = d.getClockWise();

      for (int j = -1; j <= 1; j++) {
         if (obstructed.test(start.relative(d, -1).relative(right, j))) {
            return true;
         }
      }

      MetroAccess.Route flight = new MetroAccess.Route(start, d, d, 3, this.hall - start.getY(), List.of());

      for (int i = 0; i < flight.run(); i++) {
         for (int jx = -2; jx <= 2; jx++) {
            if (obstructed.test(flight.foot(i).relative(right, jx))) {
               return true;
            }
         }
      }

      return false;
   }

   private void route(int station, boolean sketch) {
      this.route(station, sketch, null, null);
   }

   private void route(int station, boolean sketch, Predicate<BlockPos> obstructed, List<Integer> turns) {
      int number = 0;

      for (BlockPos p : this.mouths()) {
         MetroAccess.Cell c = this.local(p);
         int side = c.v < 0 ? -1 : 1;
         Direction in = c.u >= 0 ? this.along.getOpposite() : this.along;
         Direction out = side > 0 ? this.across : this.across.getOpposite();
         Direction chosen = this.stop.travel(number);
         this.attempt = null;
         this.hit = null;
         boolean placed = false;
         if (chosen == null) {
            boolean skipped = false;

            for (Direction d : List.of(in, in.getOpposite(), out.getOpposite(), out)) {
               if (obstructed != null && this.crossesRoad(p, d, obstructed)) {
                  this.blocked(p, "道路净空");
                  skipped = true;
               } else if (this.tryFlight(p, d, d, side, out)) {
                  if (skipped) {
                     turns.set(number, switch (d) {
                        case NORTH -> 1;
                        case EAST -> 2;
                        case SOUTH -> 3;
                        case WEST -> 4;
                        default -> throw new IllegalStateException("vertical entrance");
                     });
                  }

                  placed = true;
                  break;
               }
            }
         } else {
            placed = this.tryFlight(p, chosen, chosen, side, out);
            if (!placed) {
               Direction turn = chosen.getAxis() == this.along.getAxis() ? out : in;
               placed = this.tryFlight(p, chosen, turn, side, out) || this.tryFlight(p, chosen, turn.getOpposite(), side, out);
            }
         }

         if (!placed) {
            if (!sketch) {
               throw new MetroSurvey.Conflict(this.hit.at, this.hit.what + "，请拖动或旋转入口楼梯", station, number);
            }

            int end = this.project(this.attempt.travel, this.hit.at) - this.project(this.attempt.travel, p);
            int lead = Math.min(this.attempt.lead, Math.max(2, end + 1));
            int rise = Math.min(Math.abs(this.attempt.rise), Math.max(0, end - lead + 1));
            this.paths.add(new MetroAccess.Route(p, this.attempt.travel, this.attempt.flight, lead, Integer.signum(this.attempt.rise) * rise, List.of()));
         }

         number++;
      }
   }

   private boolean tryFlight(BlockPos start, Direction travel, Direction flight, int side, Direction out) {
      int rise = this.hall - start.getY();
      int lead = 3;
      boolean corner = travel != flight;
      BlockPos elbow = corner ? start.relative(travel, 2) : start;
      int lateral = side * this.local(elbow).v;
      if (lateral <= this.half && flight == out && start.getY() - 1 > this.hall + 4) {
         lead = Math.max(lead, this.half + 1 - lateral);
      }

      MetroAccess.Route path = new MetroAccess.Route(start, travel, flight, lead, rise, List.of());
      if (this.attempt == null) {
         this.attempt = path;
      }

      HashSet<MetroAccess.Cell> front = new HashSet<>();

      for (int j = -1; j <= 1; j++) {
         BlockPos p = start.relative(travel.getOpposite()).relative(travel.getClockWise(), j);
         MetroAccess.Cell c = this.local(p);
         if (this.ramps.contains(c) || this.walk.containsKey(c) || this.fronts.contains(c)) {
            return this.blocked(p, "其他入口或通道");
         }

         if (side * c.v <= this.half && start.getY() - 1 <= this.hall + 4) {
            return this.blocked(p, "站体");
         }

         if (Math.abs(c.u - -7) <= 2 && side * c.v == this.half + 1) {
            return this.blocked(this.pos(c), "站厅联络口");
         }

         front.add(c);
      }

      HashSet<MetroAccess.Cell> occupied = new HashSet<>();

      for (int i = 0; i < (corner ? 5 : 0); i++) {
         for (int j = -2; j <= 2; j++) {
            BlockPos px = start.relative(travel, i).relative(travel.getClockWise(), j);
            if (!this.claim(px, side, true, occupied)) {
               return false;
            }
         }
      }

      for (int i = corner ? 3 : 0; i < path.run(); i++) {
         for (int jx = -2; jx <= 2; jx++) {
            BlockPos px = path.foot(i).relative(flight.getClockWise(), jx);
            if (!this.claim(px, side, i < lead, occupied)) {
               return false;
            }
         }
      }

      MetroAccess.Cell landing = this.local(elbow.relative(flight, path.run() + 1));
      if (landing.v * side < this.half + 3) {
         return this.blocked(this.pos(landing.add(0, -2 * side)), "站厅外墙");
      } else {
         for (int u : new int[]{0, 7, -3, 4}) {
            MetroAccess.Cell door = new MetroAccess.Cell(u, side * this.half);
            int a = landing.u;
            int b = landing.v;

            for (int v : new int[]{b, side * (this.half + 3), b + side * 6}) {
               List<MetroAccess.Cell> bends = List.of(landing, new MetroAccess.Cell(a, v), new MetroAccess.Cell(u, v), door);
               if (this.passage(bends, occupied, front)) {
                  this.paths.add(new MetroAccess.Route(start, travel, flight, lead, rise, bends));
                  this.ramps.addAll(occupied);
                  this.fronts.addAll(front);
                  return true;
               }
            }
         }

         return false;
      }
   }

   private boolean claim(BlockPos p, int side, boolean level, Set<MetroAccess.Cell> occupied) {
      MetroAccess.Cell c = this.local(p);
      if (c.v * side > this.half || level && p.getY() - 1 > this.hall + 4) {
         if (Math.abs(c.u - -7) <= 2 && side * c.v == this.half + 1) {
            return this.blocked(this.pos(c), "站厅联络口");
         } else if (!this.ramps.contains(c) && !this.fronts.contains(c) && !Boolean.TRUE.equals(this.walk.get(c))) {
            occupied.add(c);
            return true;
         } else {
            return this.blocked(p, "其他入口或通道");
         }
      } else {
         return this.blocked(p, "站体");
      }
   }

   private boolean passage(List<MetroAccess.Cell> bends, Set<MetroAccess.Cell> flight, Set<MetroAccess.Cell> front) {
      LinkedHashMap<MetroAccess.Cell, Boolean> tiles = new LinkedHashMap<>();
      MetroAccess.Cell door = bends.get(bends.size() - 1);
      int i = 1;

      while (i < bends.size()) {
         MetroAccess.Cell c = bends.get(i - 1);
         MetroAccess.Cell end = bends.get(i);
         int dx = Integer.compare(end.u, c.u);
         int dz = Integer.compare(end.v, c.v);

         while (true) {
            for (int x = -2; x <= 2; x++) {
               for (int z = -2; z <= 2; z++) {
                  MetroAccess.Cell t = c.add(x, z);
                  if (Math.abs(t.v) > this.half) {
                     if (this.fronts.contains(t) || front.contains(t)) {
                        return this.blocked(this.pos(t), "门前通道");
                     }

                     boolean open = Math.abs(x) < 2 && Math.abs(z) < 2;
                     if (open && (flight.contains(t) || this.ramps.contains(t))) {
                        return this.blocked(this.pos(t), "楼梯步道");
                     }

                     if (open && Math.abs(t.u - -7) <= 2 && Math.abs(t.v) == this.half + 1) {
                        return this.blocked(this.pos(t), "站厅联络口");
                     }

                     tiles.merge(t, open, Boolean::logicalOr);
                  }
               }
            }

            if (c.equals(end)) {
               i++;
               break;
            }

            c = c.add(dx, dz);
         }
      }

      tiles.forEach((cx, openx) -> this.walk.merge(cx, openx, Boolean::logicalOr));
      this.doors.add(door);
      return true;
   }

   static void build(MetroWorks.Layout out, MetroPlan plan, MetroPlan.Stop stop) {
      MetroAccess access = new MetroAccess(plan.forward(), stop);
      if (plan.request().mode() == MetroPlan.Mode.EXTEND) {
         List<BlockPos> line = MetroTransfer.route(plan);
         access.incoming = Integer.signum(access.local(line.get(line.size() - 1)).v);
         MetroTransfer.build(out, plan, line);
      } else {
         access.route(plan.request().stops().indexOf(stop), false);
      }

      access.finish(out);
   }

   private void finish(MetroWorks.Layout out) {
      for (MetroAccess.Cell door : this.doors) {
         for (int x = -1; x <= 1; x++) {
            BlockPos p = this.pos(door.add(x, 0));

            for (int h = 0; h <= 3; h++) {
               set(out, p.above(h), Blocks.AIR);
            }
         }
      }

      for (Entry<MetroAccess.Cell, Boolean> tile : this.walk.entrySet()) {
         this.flat(out, tile.getKey(), tile.getValue());
      }

      for (int side : new int[]{-1, 1}) {
         int axis = side == this.incoming ? this.incomingU : this.transfer(side);
         if (axis != -7) {
            for (int x = -1; x <= 1; x++) {
               for (int h = 0; h < 4; h++) {
                  BlockPos p = this.pos(new MetroAccess.Cell(-7 + x, side * this.half)).above(h);
                  set(
                     out,
                     p,
                     h == 0
                        ? Blocks.GRAY_CONCRETE
                        : (this.stop.level() == MetroPlan.Level.UNDERGROUND ? Blocks.SMOOTH_QUARTZ : Blocks.LIGHT_BLUE_STAINED_GLASS)
                  );
               }
            }

            for (int x = -1; x <= 1; x++) {
               for (int h = 0; h < 4; h++) {
                  set(out, this.pos(new MetroAccess.Cell(axis + x, side * this.half)).above(h), Blocks.AIR);
               }
            }
         }

         if (side != this.incoming) {
            this.reserve(out, side, axis);
         }
      }

      for (int i = 0; i < this.paths.size(); i++) {
         this.entrance(out, this.paths.get(i), i);
      }
   }

   private static void set(MetroWorks.Layout out, BlockPos p, Block block) {
      out.blocks().put(p, block.defaultBlockState());
   }

   private void flat(MetroWorks.Layout out, MetroAccess.Cell c, boolean open) {
      BlockPos p = this.pos(c);
      boolean buried = this.hall < this.stop.surface().getY();
      boolean rib = Math.floorMod(c.u + c.v, 6) == 0;
      set(out, p.below(), open ? Blocks.SMOOTH_STONE : Blocks.POLISHED_DEEPSLATE);

      for (int h = 0; h < 4; h++) {
         set(
            out,
            p.above(h),
            open
               ? Blocks.AIR
               : (
                  h == 0
                     ? Blocks.GRAY_CONCRETE
                     : (rib ? (h == 2 ? Blocks.SEA_LANTERN : Blocks.WHITE_CONCRETE) : (buried ? Blocks.SMOOTH_QUARTZ : Blocks.LIGHT_BLUE_STAINED_GLASS))
               )
         );
      }

      set(out, p.above(4), rib && open ? Blocks.SEA_LANTERN : Blocks.WHITE_CONCRETE);
   }

   private void reserve(MetroWorks.Layout out, int side, int axis) {
      Direction d = side == 1 ? this.across : this.across.getOpposite();

      for (int x = -2; x <= 2; x++) {
         MetroAccess.Cell c = new MetroAccess.Cell(axis + x, side * (this.half + 1));
         this.flat(out, c, Math.abs(x) < 2);
         if (Math.abs(x) < 2) {
            BlockPos p = this.pos(c);
            if (this.stop.level() == MetroPlan.Level.UNDERGROUND) {
               BlockState door = (BlockState)Blocks.CRIMSON_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, d);
               out.blocks().put(p, (BlockState)door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
               out.blocks().put(p.above(), (BlockState)door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
               set(out, p.above(2), Blocks.POLISHED_DEEPSLATE);
            } else {
               out.blocks().put(p, (BlockState)Blocks.CRIMSON_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, d));
            }

            set(out, p.above(3), x == 0 ? Blocks.SEA_LANTERN : Blocks.BLUE_CONCRETE);
         }
      }

      MetroWorks.sign(out, this.pos(new MetroAccess.Cell(axis, side * this.half)).above(3), d.getOpposite(), "地铁", "站厅联络口", "接通后通行");
   }

   private void vestibule(MetroWorks.Layout out, MetroAccess.Route path, int number) {
      Direction right = path.travel.getClockWise();
      int opening = path.flight == right ? 2 : -2;

      for (int i = 0; i < 5; i++) {
         for (int x = -2; x <= 2; x++) {
            BlockPos p = path.origin.relative(path.travel, i).relative(right, x);
            out.stair(p, this.stop, number);
            boolean wall = i == 4 || Math.abs(x) == 2 && (x != opening || i == 0);
            set(out, p.below(), Blocks.SMOOTH_STONE);

            for (int h = 0; h <= 4; h++) {
               set(out, p.above(h), Blocks.AIR);
            }

            if (wall) {
               set(out, p, Blocks.POLISHED_DEEPSLATE);

               for (int h = 1; h <= 3; h++) {
                  set(out, p.above(h), Blocks.LIGHT_BLUE_STAINED_GLASS);
               }
            }

            this.shell(out, p, i, wall ? 2 : Math.min(1, Math.abs(x)), false, false);
            if (this.stop.entryStyle() == MetroPlan.Style.LIGHT && i >= 3) {
               set(out, p.above(4), Blocks.WHITE_CONCRETE);
            }
         }
      }
   }

   private void entrance(MetroWorks.Layout out, MetroAccess.Route path, int number) {
      if (path.corner()) {
         this.vestibule(out, path, number);
      }

      Direction d = path.flight;
      Direction across = d.getClockWise();
      int rise = Integer.signum(path.rise);

      for (int i = path.corner() ? 3 : 0; i < path.run(); i++) {
         boolean stair = i >= path.lead;
         BlockPos at = path.foot(i);

         for (int x = -2; x <= 2; x++) {
            BlockPos p = at.relative(across, x);
            out.stair(p, this.stop, number);
            int a = Math.abs(x);
            boolean wall = a == 2;
            boolean low = at.getY() < path.origin.getY();
            set(out, p.below(), stair ? Blocks.STONE_BRICKS : Blocks.SMOOTH_STONE);
            if (stair && !wall) {
               Direction face = rise > 0 ? d : d.getOpposite();
               out.blocks().put(p, (BlockState)Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, face));
            } else {
               set(out, p, wall ? Blocks.POLISHED_DEEPSLATE : Blocks.AIR);
            }

            for (int y = 1; y <= 4; y++) {
               set(out, p.above(y), Blocks.AIR);
            }

            this.shell(out, p, i, a, low, stair);
         }
      }

      Direction face = path.travel.getOpposite();

      for (int x = -1; x <= 1; x++) {
         BlockPos p = path.origin.relative(face).relative(face.getClockWise(), x);
         out.stair(p, this.stop, number);
         if (this.stop.travel(number) != null) {
            for (int h = 0; h < 3; h++) {
               set(out, p.above(h), Blocks.AIR);
            }
         }
      }

      MetroWorks.sign(out, path.origin.relative(face).above(3), face, "地铁", this.stop.name(), label(number) + " 入口");
   }

   private void shell(MetroWorks.Layout out, BlockPos p, int i, int a, boolean low, boolean stair) {
      MetroPlan.Style style = this.stop.entryStyle();
      boolean edge = a == 2;
      boolean bay = i % 4 == 0;
      if (i == 0) {
         set(out, p.above(3), a == 1 ? Blocks.SEA_LANTERN : Blocks.BLUE_CONCRETE);
      }

      if (style == MetroPlan.Style.LIGHT) {
         if (edge) {
            set(out, p.above(), bay ? Blocks.SEA_LANTERN : Blocks.LIGHT_BLUE_STAINED_GLASS);
            if (i == 0 || i == 2 || low) {
               for (int y = 2; y <= 4; y++) {
                  set(out, p.above(y), low ? Blocks.SMOOTH_STONE : Blocks.POLISHED_ANDESITE);
               }
            }
         }

         if (i < 3) {
            set(out, p.above(4), edge ? Blocks.WHITE_CONCRETE : Blocks.SMOOTH_QUARTZ_SLAB);
         }

         if (low) {
            set(out, p.above(5), a == 0 && bay ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE);
         }
      } else if (style == MetroPlan.Style.GALLERY) {
         if (edge) {
            for (int y = 1; y <= 4; y++) {
               set(out, p.above(y), bay ? Blocks.POLISHED_DEEPSLATE : (low && y == 1 ? Blocks.SMOOTH_STONE : Blocks.LIGHT_BLUE_STAINED_GLASS));
            }
         }

         int top = stair ? 5 : 4;
         set(out, p.above(top), bay ? (a == 1 ? Blocks.SEA_LANTERN : Blocks.POLISHED_DEEPSLATE) : Blocks.LIGHT_BLUE_STAINED_GLASS);
      } else {
         int top = (stair ? 5 : 4) + 2 - a;
         if (edge) {
            for (int y = 1; y < top; y++) {
               set(out, p.above(y), !bay && y != 1 ? Blocks.GREEN_STAINED_GLASS : Blocks.BRICKS);
            }
         }

         for (int y = 5; y < top; y++) {
            if (!edge) {
               set(out, p.above(y), Blocks.AIR);
            }
         }

         set(out, p.above(top), a == 0 && bay ? Blocks.SEA_LANTERN : (bay ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS));
      }
   }

   private record Cell(int u, int v) {
      MetroAccess.Cell add(int du, int dv) {
         return new MetroAccess.Cell(this.u + du, this.v + dv);
      }
   }

   private record Obstruction(BlockPos at, String what) {
   }

   private record Route(BlockPos origin, Direction travel, Direction flight, int lead, int rise, List<MetroAccess.Cell> bends) {
      boolean corner() {
         return this.travel != this.flight;
      }

      BlockPos start() {
         return this.corner() ? this.origin.relative(this.travel, 2) : this.origin;
      }

      int run() {
         return this.lead + Math.abs(this.rise);
      }

      BlockPos foot(int i) {
         int h = i < this.lead ? 0 : Integer.signum(this.rise) * (i - this.lead) + Math.min(0, Integer.signum(this.rise));
         return this.start().relative(this.flight, i).above(h);
      }
   }
}
