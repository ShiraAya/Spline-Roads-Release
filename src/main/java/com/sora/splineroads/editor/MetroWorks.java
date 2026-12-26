package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.RoadGraph;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;

public final class MetroWorks {
   private static final int[] SIDES = new int[]{1, -1};
   private static final int HALL_END = 11;

   private MetroWorks() {
   }

   public static int halfLength(MetroPlan plan) {
      return plan.request().length() / 2 + 2;
   }

   public static int halfWidth(MetroPlan.Stop stop) {
      return stop.halfWidth();
   }

   public static int hall(MetroPlan.Stop stop) {
      return stop.hallY() - stop.y();
   }

   private static BlockPos at(Direction dir, MetroPlan.Stop stop, int u, int h, int v) {
      return stop.center().relative(dir, u).relative(dir.getClockWise(), v).above(h);
   }

   private static int rim(MetroPlan.Stop stop, int side) {
      return stop.island() ? stop.trackOffset(side > 0 ? 1 : 2) - 2 * side : side * 5;
   }

   public static List<BlockPos> entrances(MetroPlan plan) {
      return plan.request().mode() == MetroPlan.Mode.LINK ? List.of() : MetroAccess.entrances(plan);
   }

   public static List<List<BlockPos>> sketch(MetroPlan plan) {
      return MetroAccess.sketch(plan);
   }

   public static List<List<BlockPos>> connections(MetroPlan plan) {
      return plan.request().mode() == MetroPlan.Mode.LINK ? List.of() : MetroAccess.connections(plan);
   }

   public static List<BlockPos> platforms(MetroPlan plan) {
      if (plan.request().mode() == MetroPlan.Mode.LINK) {
         return List.of();
      } else {
         ArrayList<BlockPos> points = new ArrayList<>();

         for (MetroPlan.Stop s : plan.request().stops()) {
            for (int side : SIDES) {
               points.add(at(plan.forward(), s, 0, 1, rim(s, side)));
            }
         }

         return List.copyOf(points);
      }
   }

   static void sign(MetroWorks.Layout out, BlockPos pos, Direction face, String line, String title, String sub) {
      BlockState state = (BlockState)Blocks.DARK_OAK_WALL_SIGN.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, face);
      out.blocks.put(pos, state);
      // Match the complete state that the transaction reads back after placement,
      // including the back face of the sign and vanilla component metadata.
      var server = FabricEvents.server();
      var registries = server == null
         ? net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
         : server.registryAccess();
      CompoundTag tag = new SignBlockEntity(pos, state).saveWithFullMetadata(registries);
      SignText text = new SignText()
         .setColor(DyeColor.WHITE)
         .setHasGlowingText(true)
         .setMessage(0, Component.literal(line))
         .setMessage(1, Component.literal(title))
         .setMessage(2, Component.literal(sub));
      tag.put("front_text", (Tag)SignText.DIRECT_CODEC.encodeStart(NbtOps.INSTANCE, text).result().orElseThrow());
      tag.putBoolean("is_waxed", true);
      out.signs.put(pos, tag);
   }

   static BlockState mtr(String name) {
      ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mtr", name);
      return ((Block)BuiltInRegistries.BLOCK.getOptional(id).orElseThrow(() -> new IllegalArgumentException("缺少 MTR 方块 " + id))).defaultBlockState();
   }

   private static <T extends Comparable<T>> BlockState property(BlockState state, Property<T> property, String value) {
      return (BlockState)state.setValue(property, property.getValue(value).orElseThrow());
   }

   static BlockState set(BlockState state, String name, String value) {
      Property<? extends Comparable<?>> key = state.getBlock().getStateDefinition().getProperty(name);
      if (key == null) {
         throw new IllegalArgumentException("MTR 方块缺少属性 " + name);
      } else {
         return property(state, key, value);
      }
   }

   static BlockState ticketMachine(Direction aisle) {
      return set(mtr("ticket_machine"), "facing", aisle.getOpposite().getName());
   }

   static BlockState node(BlockState rail, int angle) {
      rail = set(rail, "facing", Boolean.toString((angle & 4) == 0));
      rail = set(rail, "is_22_5", Boolean.toString((angle & 1) != 0));
      rail = set(rail, "is_45", Boolean.toString((angle & 2) != 0));
      return set(rail, "is_connected", "true");
   }

   public static Map<BlockPos, BlockState> blocks(MetroPlan plan) {
      return layout(plan).blocks();
   }

   public static Map<BlockPos, CompoundTag> signs(MetroPlan plan) {
      return layout(plan).signs();
   }

   public static List<BlockPos> piers(MetroPlan plan) {
      return layout(plan).piers();
   }

   public static MetroWorks.Layout layout(MetroPlan plan) {
      return layout(plan, null);
   }

   static MetroWorks.Layout layout(MetroPlan plan, List<RoadGraph.Segment> resolved) {
      return layout(plan, resolved, false);
   }

   // A marker column is provisional until its entire footing can be surveyed.
   static MetroWorks.Layout layout(MetroPlan plan, List<RoadGraph.Segment> resolved, boolean deferColumns) {
      MetroWorks.Layout out = new MetroWorks.Layout(new LinkedHashMap<>(), new LinkedHashMap<>(), new ArrayList<>());
      MetroWorks.Alignment alignment = new MetroWorks.Alignment(plan, out);
      List<RoadGraph.Segment> beds = resolved;
      if (plan.markers()) {
         alignment.markerAprons();
      } else {
         if (resolved == null) {
            beds = MetroBed.roads(new UUID(0L, 0L), new UUID(0L, 0L), plan);
         }

         LinkedHashSet<BlockPos> air = new LinkedHashSet<>();
         HashSet<BlockPos> lights = new HashSet<>();

         for (RoadGraph.Segment bed : beds) {
            MetroBed.bore(bed, air, lights);
         }

         for (BlockPos p : air) {
            if (alignment.owns(p.getX(), p.getZ()) && !p.equals(plan.request().siding())) {
               out.blocks.put(p, (lights.contains(p) ? Blocks.LIGHT : Blocks.AIR).defaultBlockState());
            }
         }
      }

      HashSet<BlockPos> existing = new HashSet<>();
      if (plan.request().siding() != null) {
         existing.add(plan.request().siding());
      }

      if (plan.request().mode() == MetroPlan.Mode.LINK) {
         for (MetroPlan.Site site : plan.request().sites()) {
            for (int side : SIDES) {
               for (int track = 1; track <= 2; track++) {
                  existing.add(site.node(side, track));
               }
            }
         }
      } else {
         BlockState edge = plan.markers() ? Blocks.SMOOTH_QUARTZ.defaultBlockState() : set(set(mtr("platform"), "door_type", "none"), "side", "0");

         for (MetroPlan.Stop stop : plan.request().stops()) {
            new MetroWorks.Station(plan, stop, out, edge).build();
         }

         if (plan.markers() && !deferColumns) {
            columns(plan, out, false, px -> true, px -> true);
         }
      }

      if (!plan.markers()) {
         BlockState rail = mtr("rail");
         MetroBed.Volume volume = MetroBed.volume(beds);

         for (BlockPos px : volume.shafts()) {
            if (!alignment.owns(px.getX(), px.getZ())) {
               throw new MetroSurvey.Conflict(px, "桥墩超出接轨断面");
            }

            BlockState before = out.blocks.putIfAbsent(px, Blocks.AIR.defaultBlockState());
            if (before != null && !before.isAir() && !ForceBuild.enabled()) {
               throw new MetroSurvey.Conflict(px, "桥墩与站体重叠");
            }
         }

         for (BlockPos px : volume.cells()) {
            if (!alignment.owns(px.getX(), px.getZ())) {
               throw new MetroSurvey.Conflict(px, "路基超出接轨断面");
            }

            out.blocks.put(px, Blocks.AIR.defaultBlockState());
         }

         for (BlockPos px : MetroBed.fittingCells(beds)) {
            if (alignment.owns(px.getX(), px.getZ())) {
               BlockState block = out.blocks.get(px);
               if (block != null && !block.isAir() && !canopy(plan, px, block) && !ForceBuild.enabled()) {
                  throw new MetroSurvey.Conflict(px, "高架铁路护栏或接触网与站体重叠");
               }

               out.blocks.put(px, Blocks.AIR.defaultBlockState());
            }
         }

         for (MetroPlan.Span span : plan.spans()) {
            if (!existing.contains(span.from())) {
               out.blocks.put(span.from(), node(rail, span.angle1()));
            }

            if (!existing.contains(span.to())) {
               out.blocks.put(span.to(), node(rail, span.angle2()));
            }
         }

         for (BlockPos pxx : existing) {
            if (out.blocks.containsKey(pxx)) {
               // A shared native node is already owned by the earlier project.
               // Keep its block and data instead of replacing it with a bore.
               if (ForceBuild.enabled()) {
                  out.blocks.remove(pxx);
                  out.signs.remove(pxx);
                  continue;
               }
               throw new MetroSurvey.Conflict(pxx, "站体或正线与既有节点重叠");
            }
         }

         return plan.request().mode() == MetroPlan.Mode.LINK ? new MetroWorks.Layout(out.blocks, out.signs, out.piers, out.flights, volume.cells()) : out;
      } else {
         BlockState marker = (BlockState)Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, plan.forward().getAxis());

         for (MetroPlan.Span span : plan.spans()) {
            out.blocks.put(span.from(), marker);
            out.blocks.put(span.to(), marker);
         }

         return out;
      }
   }

   private static boolean canopy(MetroPlan plan, BlockPos p, BlockState state) {
      if (plan.request().mode() == MetroPlan.Mode.LINK) {
         return false;
      } else {
         Axis axis = plan.forward().getAxis();
         Axis cross = plan.forward().getClockWise().getAxis();

         for (MetroPlan.Stop s : plan.request().stops()) {
            if (s.level() == MetroPlan.Level.ELEVATED
               && (p.getY() == s.y() + 6 || p.getY() == s.y() + 5 && s.platformStyle() == MetroPlan.Style.ARCH && state.is(Blocks.SEA_LANTERN))) {
               BlockPos d = p.subtract(s.center());
               if (Math.abs(d.get(axis)) <= (s.length() > 0 ? s.length() : plan.request().length()) / 2 + 2 && Math.abs(d.get(cross)) <= s.halfWidth()) {
                  return true;
               }
            }
         }

         return false;
      }
   }

   static Predicate<BlockPos> pierEnvelope(MetroPlan plan) {
      MetroWorks.Alignment alignment = new MetroWorks.Alignment(plan, null);
      return p -> alignment.owns(p.getX(), p.getZ());
   }

   private static List<Integer> beams(int half) {
      ArrayList<Integer> rows = new ArrayList<>();
      int count = (int)Math.ceil(half / 8.0);

      for (int i = 0; i <= count; i++) {
         rows.add((int)Math.round(i * 2.0 * half / count) - half);
      }

      return rows;
   }

   public static void roadColumns(MetroPlan plan, MetroWorks.Layout out, Predicate<BlockPos> clear) {
      columns(plan, out, true, clear, px -> true);
   }

   static void surveyedColumns(MetroPlan plan, Layout out, Predicate<BlockPos> clear, Predicate<BlockPos> footing) {
      columns(plan, out, false, clear, footing);
      columns(plan, out, true, clear, footing);
   }

   private static void columns(MetroPlan plan, MetroWorks.Layout out, boolean road, Predicate<BlockPos> clear, Predicate<BlockPos> footing) {
      if (plan.request().mode() != MetroPlan.Mode.LINK) {
         for (MetroPlan.Stop stop : plan.request().stops()) {
            if (stop.level() == MetroPlan.Level.ELEVATED && stop.overRoad() == road) {
               int length = stop.length() > 0 ? stop.length() : plan.request().length();

               for (int u : beams(length / 2)) {
                  label125:
                  for (int side : SIDES) {
                     int cap = Math.abs(u) <= 11 ? -9 : -4;
                     if (stop.offset() + cap >= 0) {
                        int width = stop.halfWidth();

                        label122:
                        for (int slot = 0; slot < 4 + (road ? width : 0); slot++) {
                           int r = switch (slot) {
                              case 0 -> width - 1;
                              case 1 -> width;
                              case 2, 3 -> width - slot;
                              default -> width + slot - 3;
                           };
                           int v = r * side;
                           BlockPos base = at(plan.forward(), stop, u, -stop.offset(), v);
                           int height = stop.offset() + cap;

                           for (int y = 0; y <= height; y++) {
                              BlockPos p = base.above(y);
                              if (out.blocks.containsKey(p) || !clear.test(p)) {
                                 continue label122;
                              }
                           }

                           // Try the next transverse slot before committing any of this
                           // post or its cap. A high pivot can stand several blocks above grade.
                           if (!footing.test(base)) continue;

                           if (r > width) {
                              for (int k = width; k < r; k++) {
                                 BlockPos p = at(plan.forward(), stop, u, cap, k * side);
                                 if (out.blocks.containsKey(p) || !clear.test(p)) {
                                    continue label125;
                                 }
                              }

                              for (int kx = width; kx < r; kx++) {
                                 out.blocks.put(at(plan.forward(), stop, u, cap, kx * side), Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState());
                              }
                           }

                           for (int yx = 0; yx <= height; yx++) {
                              Block block = Blocks.LIGHT_GRAY_CONCRETE;
                              out.blocks.put(base.above(yx), block.defaultBlockState());
                           }

                           out.piers.add(base);
                           break;
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static final class Alignment {
      final MetroPlan plan;
      final MetroWorks.Layout out;
      final Map<BlockPos, MetroWorks.Column> nearest = new LinkedHashMap<>();
      final boolean xAxis;
      int start;
      int firstEnd;
      int lastStart;
      int end;

      Alignment(MetroPlan plan, MetroWorks.Layout out) {
         this.plan = plan;
         this.out = out;
         this.xAxis = plan.forward().getAxis() == Axis.X;
         MetroPlan.Request r = plan.request();
         if (r.mode() == MetroPlan.Mode.SINGLE || r.mode() == MetroPlan.Mode.EXTEND) {
            int center = this.axis(r.stops().get(0).center());
            this.start = center - r.length() / 2 - 4;
            this.end = center + r.length() / 2 + 4;
         } else if (r.mode() == MetroPlan.Mode.LINK) {
            MetroPlan.Site a = r.sites().get(0);
            MetroPlan.Site b = r.sites().get(1);
            this.start = this.axis(a.node(-1, 1));
            this.firstEnd = this.axis(a.node(1, 1));
            this.lastStart = this.axis(b.node(-1, 1));
            this.end = this.axis(b.node(1, 1));
         }
      }

      int axis(BlockPos p) {
         return this.xAxis ? p.getX() : p.getZ();
      }

      boolean owns(int x, int z) {
         int u = this.xAxis ? x : z;
         MetroPlan.Request r = this.plan.request();
         if (r.corner()) {
            BlockPos a = r.stops().get(0).center();
            BlockPos b = r.stops().get(1).center();
            int du = (u - this.axis(a)) * r.sign(0);
            int dv = (this.xAxis ? z - b.getZ() : x - b.getX()) * r.sign(1);
            int first = r.length(0) / 2 + 4;
            int last = r.length(1) / 2 + 4;
            return du > first && dv < -last || r.access() && du < -first || r.turnback() && dv > last;
         } else {
            return switch (r.mode()) {
               case SINGLE, EXTEND -> u >= this.start && u <= this.end;
               case LINK -> u > this.firstEnd && u < this.lastStart || r.access() && u < this.start || r.turnback() && u > this.end;
               case GROUP -> true;
            };
         }
      }

      int ground(Vec3 p) {
         if (this.plan.request().corner()) {
            return MetroBed.bendGrade(this.plan.request(), p.x, p.z);
         } else {
            List<MetroPlan.Stop> stops = this.plan.request().stops();
            Direction dir = this.plan.forward();
            MetroPlan.Stop prev = stops.get(0);

            for (int n = 1; n < stops.size(); n++) {
               MetroPlan.Stop next = stops.get(n);
               BlockPos a = prev.surface();
               BlockPos b = next.surface();
               double part = (p.x - a.getX() - 0.5) * dir.getStepX() + (p.z - a.getZ() - 0.5) * dir.getStepZ();
               double span = (b.getX() - a.getX()) * dir.getStepX() + (b.getZ() - a.getZ()) * dir.getStepZ();
               if (part <= span && span > 0.0) {
                  return (int)Math.round(a.getY() + Math.max(0.0, part / span) * (b.getY() - a.getY()));
               }

               prev = next;
            }

            return prev.surface().getY();
         }
      }

      void sample(MetroPlan.Span span) {
         if (span.kind() != MetroPlan.Kind.PLATFORM) {
            BlockPos siding = this.plan.request().siding();
            int angle = span.from().equals(siding) ? span.angle1() : (span.to().equals(siding) ? span.angle2() : -1);
            double ax = Math.cos(angle * Math.PI / 8.0);
            double az = Math.sin(angle * Math.PI / 8.0);

            for (Vec3 point : span.samples()) {
               int ground = this.ground(point);
               int y = (int)Math.floor(point.y + 1.0E-6);
               int cx = (int)Math.floor(point.x);
               int cz = (int)Math.floor(point.z);

               for (int dx = -4; dx <= 4; dx++) {
                  for (int dz = -4; dz <= 4; dz++) {
                     int x = cx + dx;
                     int z = cz + dz;
                     if (this.owns(x, z) && (angle < 0 || !((x - siding.getX()) * ax + (z - siding.getZ()) * az < 0.5))) {
                        double rx = x + 0.5 - point.x;
                        double rz = z + 0.5 - point.z;
                        double d = rx * rx + rz * rz;
                        if (!(d > 14.822500000000002)) {
                           BlockPos pos = new BlockPos(x, 0, z);
                           this.nearest.computeIfAbsent(pos, k -> new MetroWorks.Column()).include(d, y, ground);
                        }
                     }
                  }
               }
            }
         }
      }

      void put(BlockPos foot, int y, Block block) {
         this.out.blocks.put(foot.atY(y), block.defaultBlockState());
      }

      void markerAprons() {
         for (MetroPlan.Span span : this.plan.spans()) {
            this.sample(span);
         }

         this.nearest.forEach((p, c) -> {
            boolean inside = c.low <= c.high;
            int y = inside ? c.low : c.y;
            int ground = c.ground;
            int roof = (inside ? c.high : c.y) + 6;
            boolean tunnel = roof + 1 < ground;
            boolean stripe = Math.floorMod(p.getX() + p.getZ(), 11) == 0;
            if (inside) {
               this.put(p, y - 1, Blocks.SMOOTH_STONE);
               if (y < ground) {
                  this.put(p, y - 2, Blocks.STONE_BRICKS);
               }

               for (int h = y; h < roof; h++) {
                  this.put(p, h, Blocks.AIR);
               }

               if (tunnel) {
                  this.put(p, roof, stripe ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE);
               } else if (y < ground) {
                  for (int h = roof; h < ground; h++) {
                     this.put(p, h, Blocks.AIR);
                  }
               }
            } else if (y < ground) {
               for (int h = y - 2; h <= (tunnel ? y + 6 : ground); h++) {
                  Block b = h == y + 2 ? (stripe ? Blocks.SEA_LANTERN : Blocks.CYAN_TERRACOTTA) : (h < y ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS);
                  this.put(p, h, b);
               }
            }
         });
      }
   }

   private static final class Column {
      double distance = Double.POSITIVE_INFINITY;
      int y;
      int ground;
      int low = Integer.MAX_VALUE;
      int high = Integer.MIN_VALUE;

      void include(double d, int level, int surface) {
         if (d < this.distance) {
            this.distance = d;
            this.y = level;
            this.ground = surface;
         }

         if (d < 7.952399999999999) {
            this.low = Math.min(this.low, level);
            this.high = Math.max(this.high, level);
         }
      }
   }

   record Flight(MetroPlan.Stop stop, int number, int floor) {
   }

   public record Layout(
      Map<BlockPos, BlockState> blocks, Map<BlockPos, CompoundTag> signs, List<BlockPos> piers, Map<Long, MetroWorks.Flight> flights, Set<BlockPos> bedCells
   ) {
      public Layout(Map<BlockPos, BlockState> blocks, Map<BlockPos, CompoundTag> signs, List<BlockPos> piers, Map<Long, MetroWorks.Flight> flights) {
         this(blocks, signs, piers, flights, Set.of());
      }

      public Layout(Map<BlockPos, BlockState> blocks, Map<BlockPos, CompoundTag> signs, List<BlockPos> piers) {
         this(blocks, signs, piers, new HashMap<>());
      }

      void stair(BlockPos p, MetroPlan.Stop stop, int index) {
         this.flights.put(p.atY(0).asLong(), new MetroWorks.Flight(stop, index, p.getY()));
      }

      MetroWorks.Flight stairAt(BlockPos p) {
         MetroWorks.Flight f = this.flights.get(p.atY(0).asLong());
         return f != null && p.getY() >= f.floor() - 1 && p.getY() <= f.floor() + 7 ? f : null;
      }
   }

   private static final class Station {
      final Direction dir;
      final Direction across;
      final MetroPlan plan;
      final MetroPlan.Stop stop;
      final MetroWorks.Layout out;
      final int length;
      final int width;
      final int body;
      final int level;
      final int gate;
      final boolean below;
      final boolean high;
      final BlockState edge;
      final MetroPlan.Style platform;
      final MetroPlan.Style hall;
      final Block accent;

      Station(MetroPlan plan, MetroPlan.Stop stop, MetroWorks.Layout out, BlockState edge) {
         this.dir = plan.forward();
         this.across = this.dir.getClockWise();
         this.plan = plan;
         this.stop = stop;
         this.out = out;
         this.edge = edge;
         this.length = (stop.length() > 0 ? stop.length() : plan.request().length()) / 2 + 2;
         this.width = stop.halfWidth();
         this.level = MetroWorks.hall(stop);
         this.gate = this.width - 4;
         this.body = stop.island() ? stop.spacing() + 4 : 5 + stop.width();
         this.below = stop.level() == MetroPlan.Level.UNDERGROUND;
         this.high = stop.level() == MetroPlan.Level.ELEVATED;
         this.platform = stop.platformStyle();
         this.hall = stop.hallStyle();

         this.accent = switch (this.platform) {
            case LIGHT -> Blocks.CYAN_CONCRETE;
            case GALLERY -> Blocks.BLUE_CONCRETE;
            case ARCH -> Blocks.RED_TERRACOTTA;
         };
      }

      BlockPos p(int u, int h, int v) {
         return MetroWorks.at(this.dir, this.stop, u, h, v);
      }

      void put(int u, int h, int v, Block block) {
         this.put(u, h, v, block.defaultBlockState());
      }

      void put(int u, int h, int v, BlockState state) {
         this.out.blocks.put(this.p(u, h, v), state);
      }

      void column(int u, int v, int bottom, int top, Block block) {
         for (int h = bottom; h <= top; h++) {
            this.put(u, h, v, block);
         }
      }

      Direction facing(int side) {
         return side > 0 ? this.across : this.across.getOpposite();
      }

      void build() {
         for (int u = -this.length; u <= this.length; u++) {
            for (int v = -this.body; v <= this.body; v++) {
               this.section(u, v);
            }
         }

         if (this.high && this.plan.markers()) {
            for (int u : MetroWorks.beams(this.length - 2)) {
               for (int v = -this.width; v <= this.width; v++) {
                  this.put(u, -3, v, Blocks.LIGHT_GRAY_CONCRETE);
                  if (Math.abs(v) > this.body) {
                     this.put(u, -2, v, Blocks.STONE_BRICKS);
                  }
               }
            }
         }

         this.concourse();
         if (this.stop.island()) {
            this.stairs(0);
         } else {
            for (int side : MetroWorks.SIDES) {
               this.stairs(side * (5 + this.stop.width() / 2));
            }
         }

         for (int side : MetroWorks.SIDES) {
            this.fittings(side);
            if (this.plan.request().mode() != MetroPlan.Mode.EXTEND) {
               this.validators(side);
            }
         }

         MetroAccess.build(this.out, this.plan, this.stop);
      }

      boolean deck(int v) {
         return this.stop.island() ? v >= MetroWorks.rim(this.stop, -1) && v <= MetroWorks.rim(this.stop, 1) : Math.abs(v) >= 5 && Math.abs(v) < this.body;
      }

      void section(int u, int v) {
         int x = Math.abs(u);
         int a = Math.abs(v);
         int rail = Math.min(Math.abs(v - this.stop.trackOffset(1)), Math.abs(v - this.stop.trackOffset(2)));
         boolean end = x == this.length;
         this.put(u, -1, v, rail <= 1 ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE);
         if (this.high || this.below) {
            this.put(u, -2, v, Blocks.STONE_BRICKS);
         }

         this.column(u, v, 0, 5, Blocks.AIR);
         if (this.deck(v)) {
            int side = v >= 0 ? 1 : -1;
            int distance = Math.abs(v - MetroWorks.rim(this.stop, side));
            if (end) {
               this.put(u, 0, v, Blocks.SMOOTH_STONE);
               this.put(u, 1, v, Blocks.GRAY_CONCRETE);
            } else if (distance == 0 && x <= this.length - 2) {
               this.put(
                  u, 0, v, this.plan.markers() ? this.edge : MetroWorks.set(this.edge, "facing", this.facing(this.stop.island() ? side : -side).getName())
               );
            } else {
               Block tile = switch (this.platform) {
                  case LIGHT -> u % 8 == 0 ? Blocks.LIGHT_GRAY_CONCRETE : Blocks.SMOOTH_STONE;
                  case GALLERY -> (u + v) % 5 == 0 ? Blocks.GRAY_CONCRETE : Blocks.POLISHED_ANDESITE;
                  case ARCH -> u % 4 == 0 ? Blocks.POLISHED_GRANITE : Blocks.SMOOTH_SANDSTONE;
               };
               this.put(u, 0, v, distance == 1 ? Blocks.YELLOW_CONCRETE : tile);
            }
         }
         boolean bay = switch (this.platform) {
            case LIGHT -> u % 8 == 0;
            case GALLERY -> u % 6 == 0;
            case ARCH -> u % 5 == 0;
         };
         if (!this.below) {
            if (a == this.body) {
               this.put(u, 0, v, Blocks.POLISHED_DEEPSLATE);

               int height = switch (this.platform) {
                  case LIGHT -> 2;
                  case GALLERY -> 5;
                  case ARCH -> bay ? 5 : 3;
               };
               this.column(u, v, 1, height, bay ? this.accent : Blocks.LIGHT_BLUE_STAINED_GLASS);
               if (bay) {
                  this.put(u, 2, v, Blocks.SEA_LANTERN);
               }
            }
         } else {
            this.put(u, 6, v, rail == 0 && bay ? Blocks.SEA_LANTERN : Blocks.SMOOTH_STONE);
            if (a == this.body || end && rail > 1) {
               this.column(u, v, 0, 5, this.platform == MetroPlan.Style.ARCH ? Blocks.SMOOTH_SANDSTONE : Blocks.SMOOTH_QUARTZ);
               this.put(u, 1, v, Blocks.POLISHED_DEEPSLATE);
               this.put(u, 3, v, this.accent);
               if (bay) {
                  this.put(u, 4, v, Blocks.SEA_LANTERN);
               }

               return;
            }
         }

         if (!this.below || rail > 1) {
            int margin = this.body - a;
            switch (this.platform) {
               case LIGHT:
                  if (!this.below && (this.deck(v) || this.deck(v - 1) || this.deck(v + 1))) {
                     this.put(u, 7, v, bay ? Blocks.SMOOTH_STONE : Blocks.LIGHT_BLUE_STAINED_GLASS);
                     if (rail == 1) {
                        this.put(u, 6, v, this.accent);
                     }
                  }

                  if (rail == 2 && this.deck(v) && u % 4 == 0) {
                     this.put(u, this.below ? 5 : 6, v, Blocks.SEA_LANTERN);
                  }
                  break;
               case GALLERY:
                  if (!this.below) {
                     boolean ridge = Math.floorMod(u, 6) <= 2;
                     this.put(u, 7, v, ridge ? Blocks.WHITE_CONCRETE : Blocks.LIGHT_BLUE_STAINED_GLASS);
                     if (bay || Math.floorMod(u, 6) == 3) {
                        this.put(u, 6, v, bay ? Blocks.POLISHED_DEEPSLATE : this.accent);
                     }
                  }

                  if (rail == 3 || a == this.body - 1) {
                     this.put(u, this.below ? 5 : 6, v, bay ? this.accent : Blocks.SEA_LANTERN);
                  } else if (bay && rail >= 2) {
                     this.put(u, this.below ? 5 : 6, v, Blocks.SMOOTH_QUARTZ);
                  }
                  break;
               case ARCH:
                  int arch = rail <= 1 ? 6 : Math.min(6, 4 + margin);
                  if (!this.below) {
                     this.put(u, 7, v, bay ? Blocks.RED_TERRACOTTA : Blocks.SMOOTH_SANDSTONE);
                  }

                  if (bay || margin <= 1) {
                     this.column(u, v, arch, 6, Blocks.SMOOTH_QUARTZ);
                  }

                  if (bay && rail == 2) {
                     this.put(u, 5, v, Blocks.SEA_LANTERN);
                  }
            }

            if (!this.below && end && this.deck(v) && (this.stop.island() ? v == 0 : a == this.body - 2)) {
               this.column(u, v, 1, 6, this.platform == MetroPlan.Style.ARCH ? Blocks.SMOOTH_SANDSTONE : Blocks.POLISHED_DEEPSLATE);
               this.put(u, 3, v, Blocks.SEA_LANTERN);
            }
         }
      }

      void concourse() {
         int roof = this.high ? -2 : 11;

         for (int u = -11; u <= 11; u++) {
            for (int v = -this.width; v <= this.width; v++) {
               int x = Math.abs(u);
               int a = Math.abs(v);
               boolean wall = x == 11 || a == this.width;
               boolean port = a == this.width && Math.abs(u + 7) <= 1;

               Block tile = switch (this.hall) {
                  case LIGHT -> x == 1 ? Blocks.GRAY_CONCRETE : Blocks.SMOOTH_STONE;
                  case GALLERY -> x != 1 && x != 5 && a != this.gate - 1 ? Blocks.SMOOTH_QUARTZ : Blocks.BLUE_TERRACOTTA;
                  case ARCH -> x % 5 != 0 && a % 5 != 0 ? Blocks.SMOOTH_SANDSTONE : Blocks.POLISHED_GRANITE;
               };
               this.put(u, this.level - 1, v, tile);
               this.column(u, v, this.level, roof - 1, Blocks.AIR);
               if (wall && !port) {
                  boolean post = x == 11 && v % 5 == 0 || a == this.width && u % 5 == 0;
                  Block material = this.below ? Blocks.SMOOTH_QUARTZ : Blocks.LIGHT_BLUE_STAINED_GLASS;
                  if (post) {
                     material = this.hall == MetroPlan.Style.ARCH ? Blocks.RED_TERRACOTTA : Blocks.POLISHED_DEEPSLATE;
                  }

                  this.column(u, v, this.level, roof - 1, material);
                  this.put(u, this.level, v, this.hall == MetroPlan.Style.ARCH ? Blocks.POLISHED_GRANITE : Blocks.GRAY_CONCRETE);
               }

               switch (this.hall) {
                  case LIGHT:
                     this.put(
                        u,
                        roof,
                        v,
                        x % 4 == 0 ? Blocks.SEA_LANTERN : (!this.below && !this.high && !wall ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.SMOOTH_STONE)
                     );
                     break;
                  case GALLERY:
                     boolean glass = !this.below && !this.high && x % 4 == 2 && !wall;
                     this.put(u, roof, v, glass ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.WHITE_CONCRETE);
                     if (!port && x % 4 == 0) {
                        this.put(u, roof - 1, v, a % 3 == 0 ? Blocks.SEA_LANTERN : Blocks.BLUE_TERRACOTTA);
                     }
                     break;
                  case ARCH:
                     this.put(u, roof, v, Blocks.SMOOTH_SANDSTONE);
                     if (!port && v % 4 == 0) {
                        int rise = x >= 9 ? 2 : 3;
                        this.column(u, v, this.level + rise, roof - 1, x == 8 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_QUARTZ);
                        if (x == 1) {
                           this.put(u, roof - 1, v, Blocks.SEA_LANTERN);
                        }
                     }
               }
            }
         }

         if (this.plan.request().mode() != MetroPlan.Mode.EXTEND) {
            for (int side : MetroWorks.SIDES) {
               int front = side * (this.width - 2);
               int first = this.hall == MetroPlan.Style.GALLERY ? 8 : 6;
               int last = this.hall == MetroPlan.Style.GALLERY ? 8 : 9;

               for (int u = first; u <= last; u++) {
                  this.put(u, this.level, front, Blocks.SMOOTH_STONE_SLAB);
               }

               if (this.hall != MetroPlan.Style.LIGHT) {
                  this.put(10, this.level, front, Blocks.POLISHED_ANDESITE);
                  this.put(10, this.level + 1, front, Blocks.SEA_LANTERN);
               }
            }
         }
      }

      BlockState barrier(String name, Direction travel) {
         return this.plan.markers()
            ? (BlockState)((BlockState)Blocks.DARK_OAK_FENCE_GATE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, travel))
               .setValue(BlockStateProperties.OPEN, true)
            : MetroWorks.set(MetroWorks.set(MetroWorks.mtr(name), "facing", travel.getName()), "open", "closed");
      }

      void validators(int side) {
         int h = this.level;
         int v = this.gate * side;
         Direction outward = this.facing(side);
         BlockState entrance = this.barrier("ticket_barrier_entrance_1", outward.getOpposite());
         BlockState exit = this.barrier("ticket_barrier_exit_1", outward);

         Block trim = switch (this.hall) {
            case LIGHT -> Blocks.CYAN_CONCRETE;
            case GALLERY -> Blocks.BLUE_CONCRETE;
            case ARCH -> Blocks.RED_TERRACOTTA;
         };

         for (int j = this.gate; j < this.width; j++) {
            this.put(-5, h, j * side, Blocks.POLISHED_ANDESITE);
            this.put(-5, h + 1, j * side, Blocks.LIGHT_GRAY_STAINED_GLASS);
         }

         for (int u = -4; u < 11; u++) {
            boolean in = u == 2 || this.hall == MetroPlan.Style.GALLERY && u == 5;
            boolean outLane = u == -2 || this.hall == MetroPlan.Style.GALLERY && u == 7;
            if (in || outLane) {
               this.put(u, h, v, in ? entrance : exit);
               this.put(u, h - 1, v, in ? Blocks.LIME_TERRACOTTA : Blocks.ORANGE_TERRACOTTA);
               this.put(u, h + 3, v, Blocks.SEA_LANTERN);
            } else if (u == 0) {
               this.put(u, h - 1, v, Blocks.YELLOW_CONCRETE);
               this.put(u, h + 3, v, trim);
            } else {
               this.put(u, h, v, Blocks.POLISHED_ANDESITE);
               this.put(u, h + 1, v, Math.abs(u) == 1 ? Blocks.SEA_LANTERN : Blocks.LIGHT_GRAY_STAINED_GLASS);
               if (this.hall != MetroPlan.Style.LIGHT || Math.abs(u) <= 3) {
                  this.put(u, h + 3, v, trim);
               }

               if (this.hall == MetroPlan.Style.ARCH && (u == -4 || u == 4 || u == 9)) {
                  this.column(u, v, h + 1, h + 3, Blocks.SMOOTH_SANDSTONE);
               }
            }
         }

         MetroWorks.sign(this.out, this.p(2, h + 3, v + side), outward, "↓ 进站", this.stop.name(), "IN");
         MetroWorks.sign(this.out, this.p(-2, h + 3, v - side), outward.getOpposite(), "↓ 出站", this.stop.name(), "OUT");
         MetroWorks.sign(this.out, this.p(0, h + 3, v + side), outward, "↓ 通道", "常开", "OPEN");
         int kiosk = this.hall == MetroPlan.Style.GALLERY ? 9 : 4;
         if (this.plan.markers()) {
            this.put(kiosk, h, v + side, Blocks.GRAY_CONCRETE);
            this.put(kiosk, h + 1, v + side, Blocks.SEA_LANTERN);
         } else {
            BlockState machine = MetroWorks.ticketMachine(outward);
            this.put(kiosk, h, v + side, MetroWorks.set(machine, "half", "lower"));
            this.put(kiosk, h + 1, v + side, MetroWorks.set(machine, "half", "upper"));
         }

         if (this.hall == MetroPlan.Style.GALLERY) {
            MetroWorks.sign(this.out, this.p(5, h + 3, v + side), outward, "↓ 进站", "IN", "");
            MetroWorks.sign(this.out, this.p(7, h + 3, v - side), outward.getOpposite(), "↓ 出站", "OUT", "");
         }
      }

      void stairs(int axis) {
         int radius = this.stop.width() >= (this.stop.island() ? 9 : 7) ? 1 : 0;
         int count = this.high ? 8 : 6;

         for (int way : MetroWorks.SIDES) {
            Direction ascent = (this.high ? way : -way) > 0 ? this.dir : this.dir.getOpposite();
            BlockState stair = (BlockState)Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, ascent);

            for (int k = 0; k < count; k++) {
               int u = way * (3 + k);
               int h = this.high ? this.level + k : 6 - k;

               for (int dv = -radius - 1; dv <= radius + 1; dv++) {
                  int v = axis + dv;
                  if (Math.abs(dv) == radius + 1) {
                     this.column(u, v, this.high ? this.level : 1, this.high ? 0 : 6, Blocks.SMOOTH_STONE);
                     this.put(u, this.high ? 1 : 7, v, k % 3 == 0 ? Blocks.SEA_LANTERN : Blocks.LIGHT_GRAY_STAINED_GLASS);
                     if (k % 3 == 0) {
                        this.put(u, h + 1, v, Blocks.SEA_LANTERN);
                     }
                  } else {
                     this.column(u, v, this.high ? this.level : 1, h - 1, Blocks.STONE_BRICKS);
                     this.put(u, h, v, stair);
                     this.column(u, v, h + 1, this.high ? 3 : 10, Blocks.AIR);
                  }
               }
            }

            for (int dvx = -radius; dvx <= radius; dvx++) {
               this.put(way * (this.high ? 2 : 9), this.high ? 1 : 7, axis + dvx, Blocks.LIGHT_GRAY_STAINED_GLASS);
            }
         }
      }

      void fittings(int side) {
         int edgeV = MetroWorks.rim(this.stop, side);
         int inset = this.stop.island() ? -side : side;
         Direction face = this.facing(-inset);
         Direction travel = side > 0 ? this.dir : this.dir.getOpposite();

         String arrow = switch (travel) {
            case EAST -> "向东";
            case WEST -> "向西";
            case SOUTH -> "向南";
            default -> "向北";
         };
         String label = (side > 0 ? this.stop.one() : this.stop.two()) + " 站台";

         for (int u : new int[]{3 - this.length, 0, this.length - 3}) {
            int anchor = edgeV + inset;
            this.column(u, anchor, 4, !this.below && (this.high || Math.abs(u) > 11) ? 6 : 5, this.accent);
            this.put(u, 5, anchor, Blocks.SEA_LANTERN);
            MetroWorks.sign(this.out, this.p(u, 4, edgeV), face, this.stop.name(), label, arrow);
         }
         int pitch = switch (this.platform) {
            case LIGHT -> 12;
            case GALLERY -> 9;
            case ARCH -> 7;
         };
         int axis = this.stop.island() ? side : side * (5 + this.stop.width() / 2);

         for (int row = 13; row <= this.length - 2; row += pitch) {
            for (int way : MetroWorks.SIDES) {
               int u = row * way;
               if (!this.stop.island() || side == 1) {
                  int post = this.stop.island() ? 0 : axis;
                  this.column(u, post, 1, this.below ? 5 : 6, this.platform == MetroPlan.Style.ARCH ? Blocks.SMOOTH_SANDSTONE : Blocks.POLISHED_DEEPSLATE);
                  this.put(u, 3, post, Blocks.SEA_LANTERN);
                  if (this.platform == MetroPlan.Style.ARCH) {
                     this.put(u, 4, post, Blocks.RED_TERRACOTTA);
                  }
               }

               int seats = this.platform == MetroPlan.Style.LIGHT ? 2 : (this.platform == MetroPlan.Style.GALLERY ? 4 : 3);

               for (int i = 1; i <= seats && row + i <= this.length - 2; i++) {
                  if (this.platform == MetroPlan.Style.LIGHT) {
                     this.put(u + i * way, 1, axis, Blocks.SMOOTH_STONE_SLAB);
                  } else {
                     this.put(
                        u + i * way,
                        1,
                        axis,
                        (BlockState)(this.platform == MetroPlan.Style.GALLERY ? Blocks.DARK_OAK_STAIRS : Blocks.SANDSTONE_STAIRS)
                           .defaultBlockState()
                           .setValue(BlockStateProperties.HORIZONTAL_FACING, face.getOpposite())
                     );
                  }
               }
            }
         }
      }
   }
}
