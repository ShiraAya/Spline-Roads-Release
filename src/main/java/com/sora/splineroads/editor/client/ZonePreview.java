package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.editor.HubBuildings;
import com.sora.splineroads.editor.HubForecourt;
import com.sora.splineroads.editor.HubPlacement;
import com.sora.splineroads.editor.ParkingLayout;
import com.sora.splineroads.editor.StreetZone;
import com.sora.splineroads.editor.ZoneBuildings;
import com.sora.splineroads.editor.ZoneCampus;
import com.sora.splineroads.editor.ZoneEstate;
import com.sora.splineroads.editor.ZoneFarm;
import com.sora.splineroads.editor.ZoneLayout;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import com.sora.splineroads.editor.ZoneEstate.Drive;
import com.sora.splineroads.editor.ZoneFarm.Tile;
import com.sora.splineroads.editor.client.ParkingPreview.Rect;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.RoadRibbon.Station;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

final class ZonePreview {
   private ZonePreview.Hit moving;
   private int shiftX;
   private int shiftZ;
   private BitSet reserved = new BitSet();
   private volatile boolean retired;
   private final List<Station> stations = new ArrayList<>();
   private CompletableFuture<List<ZonePreview.Plot>> plots;
   private static final int OBSTACLE = -2;
   private static final int CONNECTION = -3;
   static final List<Tile> FIELD_TILES = List.of(Tile.values());

   void move(ZonePreview.Hit target, int dx, int dz) {
      this.moving = target;
      this.shiftX = dx;
      this.shiftZ = dz;
   }

   void retire() {
      this.retired = true;
   }

   void reservations(BitSet marks) {
      this.reserved = (BitSet)marks.clone();
   }

   int pick(Vec3 eye, Vec3 ray) {
      ZonePreview.Hit hit = this.target(eye, ray);
      return hit == null ? -1 : hit.plot;
   }

   ZonePreview.Hit target(Vec3 eye, Vec3 ray) {
      if (this.plots == null) {
         return null;
      } else {
         int selected = -1;
         int member = -1;
         double distance = Double.POSITIVE_INFINITY;
         List<ZonePreview.Plot> list = this.plots.getNow(List.of());

         for (int i = 0; i < list.size(); i++) {
            ZonePreview.Plot plot = list.get(i);
            if (plot.bounds.contains(eye)
               || !plot.bounds
                  .clip(eye, eye.add(ray.scale(Math.min(distance, eye.distanceTo(plot.bounds.getCenter()) + plot.bounds.getSize() * 3.0))))
                  .isEmpty()) {
               for (ZonePreview.Face face : this.reserved.get(i) ? plot.empty : plot.faces) {
                  if (face.member != -2) {
                     double hit = face.hit(eye, ray, distance);
                     if (hit < distance) {
                        selected = i;
                        member = face.member;
                        distance = hit;
                     }
                  }
               }
            }
         }

         return selected < 0 ? null : new ZonePreview.Hit(selected, member, eye.add(ray.scale(distance)));
      }
   }

   ZonePreview(ZoneLayout.Corridor road, double from, double to) {
      if (road != null) {
         RoadRibbon path = road.ribbon();

         for (double d = from; d < to; d += 4.0) {
            this.stations.add(path.station(d));
         }

         this.stations.add(path.station(to));
      }
   }

   void build(List<StreetZone.Lot> lots, BitSet conflicts) {
      this.build(lots, conflicts, Map.of());
   }

   void build(List<StreetZone.Lot> lots, BitSet conflicts, Map<Integer, BlockPos> obstacles) {
      BitSet blocked = (BitSet)conflicts.clone();
      this.plots = CompletableFuture.supplyAsync(() -> {
         ArrayList<ZonePreview.Plot> next = new ArrayList<>(lots.size());

         for (int i = 0; i < lots.size() && !this.retired; i++) {
            next.add(plot(lots.get(i), blocked.get(i), obstacles.get(i)));
         }

         return next;
      });
   }

   private static ZonePreview.Plot plot(StreetZone.Lot lot, boolean blocked, BlockPos obstacle) {
      ArrayList<ZonePreview.Face> faces = new ArrayList<>();
      ArrayList<ZonePreview.Face> empty = new ArrayList<>();
      List<BlockPos> columns = lot.coverage();
      IntSummaryStatistics xs = columns.stream().mapToInt(Vec3i::getX).summaryStatistics();
      IntSummaryStatistics zs = columns.stream().mapToInt(Vec3i::getZ).summaryStatistics();
      int x = xs.getMin();
      int z = zs.getMin();
      int y = lot.door().getY();
      int w = xs.getMax() - x + 1;
      int d = zs.getMax() - z + 1;
      int tint = blocked ? 16738141 : lot.use().color;
      boolean farm = ZoneFarm.isFarm(lot);
      AABB bounds = new AABB(x, y, z, x + w, y + ZoneBuildings.height(lot), z + d).inflate(2.0);
      int[][] h = new int[d + 2][w + 2];
      int[][] owner = new int[d + 2][w + 2];
      List<StreetZone.Lot> members = farm ? List.of(ZoneFarm.house(lot)) : lot.members();

      for (BlockPos p : columns) {
         h[p.getZ() - z + 1][p.getX() - x + 1] = 1;
      }

      for (int v = 1; v <= d; v++) {
         int u = 1;

         while (u <= w) {
            if (h[v][u] == 0) {
               u++;
            } else {
               int start = u;

               while (u <= w && h[v][u] == 1) {
                  u++;
               }

               empty.add(new ZonePreview.Face(x + start - 1, y + 0.19, z + v - 1, x + u - 1, y + 0.19, z + v, v % 4 < 2 ? -950405395 : -1473343854));
            }
         }
      }

      for (BlockPos p : lot.path()) {
         h[p.getZ() - z + 1][p.getX() - x + 1] = 0;
      }

      if (!blocked && farm) {
         field(lot, h, x, y, z, faces);
      }

      if (blocked) {
         for (int i = 0; i < members.size(); i++) {
            for (BlockPos p : members.get(i).footprint()) {
               int u = p.getX() - x + 1;
               int v = p.getZ() - z + 1;
               if (u > 0 && u <= w && v > 0 && v <= d) {
                  owner[v][u] = i + 1;
               }
            }
         }
      }

      for (int v = 1; v <= d; v++) {
         int u = 1;

         while (u <= w) {
            if (h[v][u] == 0) {
               u++;
            } else {
               int start = u;

               int id;
               for (id = owner[v][u]; u <= w && h[v][u] == 1 && owner[v][u] == id; u++) {
                  h[v][u] = 0;
               }

               int alpha = id > 0 ? -486539264 : (blocked ? -1728053248 : 1409286144);
               faces.add(
                  new ZonePreview.Face(
                     (double)(x + start - 1), y + 0.08, (double)(z + v - 1), (double)(x + u - 1), y + 0.08, (double)(z + v), alpha | tint, id - 1
                  )
               );
            }
         }
      }

      for (int i = 0; i < members.size(); i++) {
         StreetZone.Lot part = members.get(i);
         StreetZone.Lot one = part.wings().isEmpty()
            ? part
            : new StreetZone.Lot(
               part.use(),
               part.variant(),
               part.seed(),
               part.width(),
               part.depth(),
               part.floors(),
               part.door(),
               part.facing(),
               List.of(),
               part.station(),
               part.side(),
               part.angle(),
               List.of()
            );
         if (AirportRelief.accepts(one)) {
            AirportRelief relief = AIRPORTS.computeIfAbsent(one.variant(), key -> AirportRelief.measure(one));
            relief.place(one, x, z, h, owner, i+1, blocked, faces);
            continue;
         }
         Map<BlockPos, BlockState> blocks = farm
            ? ZoneFarm.houseBlocks(lot)
            : (HubBuildings.isHub(one.variant()) ? HubBuildings.preview(one) : ZoneBuildings.blocks(one));
         heights(blocks, x, y, z, h, owner, i + 1);
      }

      HashMap<BlockPos, BlockState> garden = new HashMap<>();
      if (lot.estate() != null || !lot.wings().isEmpty()) {
         if (lot.estate() != null) {
            ZoneEstate.decorate(lot, garden);
         } else {
            ZoneCampus.decorate(lot, garden);
         }

         heights(garden, x, y, z, h, owner, 0);
      }

      for (int v = 1; v <= d; v++) {
         int u = 1;

         while (u <= w) {
            int top = h[v][u];
            int end = u + 1;
            int id = owner[v][u];

            while (end <= w && top == h[v][end] && owner[v][end] == id) {
               end++;
            }

            if (top > 0) {
               int start = x + u - 1;
               int stop = x + end - 1;
               int row = z + v - 1;
               faces.add(
                  new ZonePreview.Face(
                     (double)start, (double)(y + top), (double)row, (double)stop, (double)(y + top), (double)(row + 1), -1996488704 | tint, id - 1
                  )
               );
               if (top > h[v][u - 1]) {
                  faces.add(
                     new ZonePreview.Face(
                        (double)start, (double)(y + h[v][u - 1]), (double)row, (double)start, (double)(y + top), (double)(row + 1), 1291845632 | tint, id - 1
                     )
                  );
               }

               if (top > h[v][end]) {
                  faces.add(
                     new ZonePreview.Face(
                        (double)stop, (double)(y + h[v][end]), (double)row, (double)stop, (double)(y + top), (double)(row + 1), 1291845632 | tint, id - 1
                     )
                  );
               }

               for (int side = -1; side <= 1; side += 2) {
                  int edge = side < 0 ? row : row + 1;
                  int k = u;

                  while (k < end) {
                     int base = h[v + side][k];
                     int next = k + 1;

                     while (next < end && h[v + side][next] == base) {
                        next++;
                     }

                     if (top > base) {
                        faces.add(
                           new ZonePreview.Face(
                              (double)(x + k - 1),
                              (double)(y + base),
                              (double)edge,
                              (double)(x + next - 1),
                              (double)(y + top),
                              (double)edge,
                              1744830464 | tint,
                              id - 1
                           )
                        );
                     }

                     k = next;
                  }
               }
            }

            u = end;
         }
      }

      int pavingStart = faces.size();

      for (int i = 0; i < lot.path().size(); i++) {
         BlockPos tile = lot.path().get(i);
         double surface = tile.getY() + (!lot.halfSteps().isEmpty() && lot.halfSteps().get(i) ? 0.5 : 1.0);
         int color = -754985624;
         if (!garden.isEmpty() && i >= lot.apronSize() - 1 && i < lot.path().size() - 1) {
            BlockState floor = garden.get(tile);
            color = floor == null
               ? -1262037801
               : (
                  floor.is(Blocks.MOSS_BLOCK)
                     ? -695677077
                     : (
                        floor.is(Blocks.GRAY_CONCRETE)
                           ? -1065972839
                           : (floor.is(Blocks.WHITE_CONCRETE) ? -385875969 : (floor.is(Blocks.YELLOW_CONCRETE) ? -369112231 : -1262037801))
                     )
               );
         }

         int tx = tile.getX();
         int tz = tile.getZ();
         double top = surface + 0.16;
         if (faces.size() > pavingStart) {
            int last = faces.size() - 1;
            ZonePreview.Face f = faces.get(last);
            if (color == f.color
               && top == f.y
               && (f.z == tz && f.endZ == tz + 1 && (f.endX == tx || f.x == tx + 1) || f.x == tx && f.endX == tx + 1 && (f.endZ == tz || f.z == tz + 1))) {
               faces.set(
                  last,
                  new ZonePreview.Face(
                     Math.min((double)tx, f.x),
                     top,
                     Math.min((double)tz, f.z),
                     Math.max((double)(tx + 1), f.endX),
                     top,
                     Math.max((double)(tz + 1), f.endZ),
                     color
                  )
               );
               continue;
            }
         }

         faces.add(new ZonePreview.Face(tx, top, tz, tx + 1, top, tz + 1, color));
      }

      if (lot.estate() != null) {
         access(lot, faces);
      }

      if (HubBuildings.train(lot.variant())) {
         tracks(lot, faces);
      }

      if (lot.link() != null) {
         HubPlacement.Link link = lot.link();
         BlockPos a = link.gate();
         BlockPos b = link.end(lot);
         double r = link.width() / 2.0;
         double ax = a.getX() + 0.5;
         double az = a.getZ() + 0.5;
         double bx = b.getX() + 0.5;
         double bz = b.getZ() + 0.5;
         double level = lot.door().getY() + 0.28;
         if (link.connected()) {
            stripe(faces, ax, az, bx, bz, level, r, -398698912, -3);

            for (int i = 1; i < link.lanes(); i++) {
               double offset = i * 3.5 - r;
               double mx = offset * lot.facing().getStepZ();
               double mz = offset * lot.facing().getStepX();
               stripe(faces, ax + mx, az + mz, bx + mx, bz + mz, level + 0.04, 0.095, i * 2 == link.lanes() ? -8350 : -1118482, -3);
            }
         }

         if (HubForecourt.present(lot)) {
            Direction right = lot.facing().getClockWise();
            double dx = lot.width() * 0.5 * right.getStepX();
            double dz = lot.width() * 0.5 * right.getStepZ();
            stripe(faces, bx - dx, bz - dz, bx + dx, bz + dz, level + 0.05, 3.5, -214413479);
            double gap = link.connected() ? r + 1.0 : 0.0;

            for (int side : new int[]{-1, 1}) {
               stripe(faces, bx + side * right.getStepX() * gap, bz + side * right.getStepZ() * gap, bx + side * dx, bz + side * dz, level + 0.08, 0.1, -6495);
            }

            for (HubForecourt.Court court : HubForecourt.courts(lot)) {
               Bounds px = court.paving();
               faces.add(new ZonePreview.Face(px.x(), level, px.z(), px.x() + px.width(), level, px.z() + px.depth(), -214413479));
            }

            parking(HubForecourt.parking(lot), faces, level + 0.04, lot.facing().getStepX() < 0 || lot.facing().getStepZ() < 0);
         }

         bounds = bounds.minmax(new AABB(a).inflate(r));
      }

      for (int i = 0; i < members.size(); i++) {
         StreetZone.Lot part = members.get(i);
         BlockPos px = part.door();
         int dx = part.facing().getStepX();
         int dz = part.facing().getStepZ();
         double cx = px.getX() + 0.5 + 0.51 * dx;
         double cz = px.getZ() + 0.5 + 0.51 * dz;
         faces.add(new ZonePreview.Face(cx - 0.6 * dz, (double)y, cz - 0.6 * dx, cx + 0.6 * dz, y + 2.3, cz + 0.6 * dx, -4713, i));
         faces.add(new ZonePreview.Face((double)px.getX(), y + 2.3, (double)px.getZ(), (double)(px.getX() + 1), y + 2.3, (double)(px.getZ() + 1), -4713, i));
      }

      if (blocked && obstacle != null) {
         double px = obstacle.getX() + 0.5;
         double pz = obstacle.getZ() + 0.5;
         double py = obstacle.getY();
         int u = obstacle.getX() - x + 1;
         int v = obstacle.getZ() - z + 1;
         double top = Math.max(py + 1.0, (double)(y + (u > 0 && u <= w && v > 0 && v <= d ? h[v][u] : 0))) + 0.25;
         faces.add(new ZonePreview.Face(px - 0.15, py, pz, px + 0.15, top, pz, -352325700, -2));
         faces.add(new ZonePreview.Face(px, py, pz - 0.15, px, top, pz + 0.15, -352325700, -2));
         faces.add(new ZonePreview.Face(px - 0.71, top, pz - 0.71, px + 0.71, top, pz + 0.71, -6286320, -2));
         faces.add(new ZonePreview.Face(px - 0.5, top + 0.02, pz - 0.5, px + 0.5, top + 0.02, pz + 0.5, -4677, -2));
         bounds = bounds.minmax(new AABB(px - 1.0, py, pz - 1.0, px + 1.0, top + 1.0, pz + 1.0));
      }

      return new ZonePreview.Plot(bounds, faces, empty, HubBuildings.isHub(lot.variant()));
   }

   // Only the twelve fixed airport shells can enter this cache. Signs, block
   // entities, world positions, the link and parking are deliberately omitted.
   // The array and the compressed paint list are never mutated after publication.
   private static final Map<Integer, AirportRelief> AIRPORTS = new java.util.concurrent.ConcurrentHashMap<>();
   private record Paint(int left, int front, int right, int back, int color) {}

   private record AirportRelief(byte[] roof, List<Paint> markings) {
      static boolean accepts(StreetZone.Lot p) {
         int v = p.variant();
         return HubBuildings.isHub(v) && !HubBuildings.train(v) && p.angle() == 0
               && p.width() == HubBuildings.width(v) && p.depth() == HubBuildings.depth(v)
               && p.floors() == HubBuildings.floors(v);
      }

      static int ink(BlockState state) {
         Block b = state.getBlock();
         if (b == Blocks.GRAY_CONCRETE) return 0xe32d3443;
         if (b == Blocks.LIGHT_GRAY_CONCRETE) return 0xc78d979e;
         if (b == Blocks.POLISHED_ANDESITE) return 0xe35b646e;
         if (b == Blocks.WHITE_CONCRETE) return 0xffeff5fa;
         if (b == Blocks.YELLOW_CONCRETE) return 0xffffce4a;
         if (b == Blocks.CYAN_CONCRETE) return 0xff38bcd5;
         if (b == Blocks.RED_CONCRETE) return 0xffed6960;
         if (b == Blocks.LIGHT_BLUE_CONCRETE) return 0xff64caff;
         if (b == Blocks.SEA_LANTERN) return 0xfff2ffc7;
         return 0;
      }

      static AirportRelief measure(StreetZone.Lot p) {
         int width = p.width(), depth = p.depth();
         int dx = p.facing().getStepX(), dz = p.facing().getStepZ();
         int[] paint = new int[width * depth];
         byte[] roof = new byte[width * depth];
         BlockPos door = p.door();
         HubBuildings.preview(p).forEach((pos,state) -> {
            int x = pos.getX() - door.getX(), z = pos.getZ() - door.getZ();
            int index = (width / 2 - dz * x + dx * z) + width * (-dx * x - dz * z);
            int top = pos.getY() - door.getY() + 1;
            if (top == 0) paint[index] = ink(state);
            else if (top > roof[index]) roof[index] = (byte)top;
         });
         List<Paint> flat = new ArrayList<>();
         for (int v = 0; v < depth; v++) {
            for (int u = 0; u < width;) {
               int color = paint[v * width + u];
               if (color == 0) { u++; continue; }
               int next = u + 1;
               while (next < width && paint[v * width + next] == color) next++;
               int end = v + 1;
               more: while (end < depth) {
                  for (int k = u; k < next; k++) if (paint[end * width + k] != color) break more;
                  end++;
               }
               for (int row = v + 1; row < end; row++) Arrays.fill(paint, row * width + u, row * width + next, 0);
               flat.add(new Paint(u, v, next - 1, end - 1, color));
               u = next;
            }
         }
         return new AirportRelief(roof, List.copyOf(flat));
      }

      void place(StreetZone.Lot p, int minX, int minZ, int[][] h, int[][] owner,
                 int id, boolean blocked, List<Face> faces) {
         int dx = p.facing().getStepX(), dz = p.facing().getStepZ();
         BlockPos origin = p.pos(0, 0, 0);
         int index = 0;
         for (int v = 0; v < p.depth(); v++) {
            int x = origin.getX() - minX + 1 - v * dx;
            int z = origin.getZ() - minZ + 1 - v * dz;
            for (int u = 0; u < p.width(); u++, x -= dz, z += dx) {
               int top = roof[index++];
               if (top > h[z][x]) {
                  h[z][x] = top;
                  owner[z][x] = id;
               }
            }
         }
         double level = origin.getY() + .17;
         for (Paint rect : markings) {
            BlockPos a = p.pos(rect.left(), 0, rect.front());
            BlockPos b = p.pos(rect.right(), 0, rect.back());
            int color = blocked ? 0x52000000 | (rect.color() & 0xffffff) : rect.color();
            faces.add(new Face(Math.min(a.getX(),b.getX()),level,Math.min(a.getZ(),b.getZ()),
                        Math.max(a.getX(),b.getX()) + 1,level,Math.max(a.getZ(),b.getZ()) + 1,
                        color,id - 1));
         }
      }
   }

   private static void tracks(StreetZone.Lot lot, List<ZonePreview.Face> faces) {
      int mid = lot.width() / 2;
      int half = HubBuildings.halfPlatform(lot);

      for (int i = 0; i < HubBuildings.islands(lot); i++) {
         for (int sign = -1; sign <= 1; sign += 2) {
            int v = HubBuildings.axis(lot, i) + sign * HubBuildings.railOffset(lot);
            BlockPos a = lot.pos(0, 6, v);
            BlockPos b = lot.pos(lot.width() - 1, 6, v);
            BlockPos start = lot.pos(mid - half, 6, v);
            BlockPos end = lot.pos(mid + half, 6, v);
            stripe(faces, a.getX() + 0.5, a.getZ() + 0.5, b.getX() + 0.5, b.getZ() + 0.5, a.getY() + 0.28, 0.38, -13286045);
            stripe(faces, start.getX() + 0.5, start.getZ() + 0.5, end.getX() + 0.5, end.getZ() + 0.5, a.getY() + 0.31, 0.17, -5376004);
         }
      }
   }

   private static void heights(Map<BlockPos, BlockState> blocks, int x, int y, int z, int[][] h, int[][] owner, int id) {
      blocks.forEach((pos, state) -> {
         if (!state.isAir()) {
            int u = pos.getX() - x + 1;
            int v = pos.getZ() - z + 1;
            int top = pos.getY() + 1 - y;
            if (top > h[v][u]) {
               h[v][u] = top;
               owner[v][u] = id;
            }
         }
      });
   }

   static int fieldColor(Tile tile) {
      return switch (tile) {
         case RIDGE -> -694654910;
         case WATER -> -466443796;
         case WHEAT -> -892675484;
         case CARROT -> -890009018;
         case POTATO -> -900482710;
         case BEET -> -891722100;
         default -> throw new IncompatibleClassChangeError();
      };
   }

   private static void field(StreetZone.Lot lot, int[][] grid, int x, int y, int z, List<ZonePreview.Face> faces) {
      ZoneFarm.field(lot).forEach((p, tilex) -> grid[p.getZ() - z + 1][p.getX() - x + 1] = -tilex.ordinal() - 1);

      for (int v = 1; v < grid.length - 1; v++) {
         int u = 1;

         while (u < grid[v].length - 1) {
            int code = grid[v][u];
            if (code >= 0) {
               u++;
            } else {
               int right = u + 1;

               while (right < grid[v].length - 1 && grid[v][right] == code) {
                  right++;
               }

               int end = v;

               label49:
               while (true) {
                  if (end < grid.length - 1) {
                     int k = u;

                     while (true) {
                        if (k >= right) {
                           Arrays.fill(grid[end], u, right, 0);
                           end++;
                           continue label49;
                        }

                        if (grid[end][k] != code) {
                           break;
                        }

                        k++;
                     }
                  }

                  Tile tile = FIELD_TILES.get(-code - 1);

                  double top = y + switch (tile) {
                     case RIDGE -> 0.12;
                     case WATER -> 0.08;
                     default -> 0.23;
                  };
                  faces.add(new ZonePreview.Face(x + u - 1, top, z + v - 1, x + right - 1, top, z + end - 1, fieldColor(tile)));
                  u = right;
                  break;
               }
            }
         }
      }
   }

   private static void access(StreetZone.Lot lot, List<ZonePreview.Face> faces) {
      int dx = lot.facing().getStepX();
      int dz = lot.facing().getStepZ();
      double y = lot.estate().gate().getY() + 0.25;
      BlockPos origin = lot.estate().gate();
      int[] edge = ZoneEstate.frontage(lot);

      for (Drive drive : ZoneEstate.drives(lot)) {
         BlockPos gate = drive.gate();
         BlockPos last = drive.end();
         int axis = edge.length / 2 - dz * (gate.getX() - origin.getX()) + dx * (gate.getZ() - origin.getZ());

         for (int i = -4; i <= 4; i++) {
            double reach = 0.5 - edge[axis + i];
            double x = gate.getX() + 0.5 - dz * i + dx * reach;
            double z = gate.getZ() + 0.5 + dx * i + dz * reach;
            if (Math.abs(i) == 4) {
               stripe(faces, x, z, x - dx * 1.5, z - dz * 1.5, y + 0.05, 0.42, -13478);
            } else {
               double a = last.getX() + 0.5 - dz * i - 0.5 * dx;
               double b = last.getZ() + 0.5 + dx * i - 0.5 * dz;
               stripe(faces, x, z, a, b, y, 0.5, -214413479);
               if (i == 0) {
                  stripe(faces, x, z, a, b, y + 0.03, 0.11, -6495);
               }
            }
         }
      }

      parking(ZoneEstate.parking(lot), faces, y, dx < 0 || dz < 0);
   }

   private static void parking(List<ParkingLayout> pads, List<ZonePreview.Face> faces, double y, boolean flip) {
      for (ParkingLayout park : pads) {
         for (int u = 0; u < park.span(); u += 224) {
            ParkingPreview view = ParkingPreview.build(park, true, u + 112, park.depth() / 2);

            for (Rect tile : view.faces()) {
               if (!(tile.x() < u) && !(tile.endX() > u + 224)) {
                  double v = flip ? park.depth() - tile.endZ() : tile.z();
                  double end = flip ? park.depth() - tile.z() : tile.endZ();

                  int color = switch (tile.ink()) {
                     case 0 -> -264021144;
                     case 1 -> -214413479;
                     case 2 -> -394241;
                     default -> tile.ink();
                  };
                  faces.add(
                     new ZonePreview.Face(
                        park.x() + (park.alongX() ? tile.x() : v),
                        y,
                        park.z() + (park.alongX() ? v : tile.x()),
                        park.x() + (park.alongX() ? tile.endX() : end),
                        y,
                        park.z() + (park.alongX() ? end : tile.endX()),
                        color
                     )
                  );
               }
            }
         }
      }
   }

   private static void stripe(List<ZonePreview.Face> faces, double ax, double az, double bx, double bz, double y, double r, int color) {
      stripe(faces, ax, az, bx, bz, y, r, color, -1);
   }

   private static void stripe(List<ZonePreview.Face> faces, double ax, double az, double bx, double bz, double y, double r, int color, int member) {
      double x = ax == bx ? r : 0.0;
      double z = az == bz ? r : 0.0;
      faces.add(new ZonePreview.Face(Math.min(ax, bx) - x, y, Math.min(az, bz) - z, Math.max(ax, bx) + x, y, Math.max(az, bz) + z, color, member));
   }

   void draw(VertexConsumer out, Matrix4f mat, Frustum frustum) {
      for (int i = 1; i < this.stations.size(); i++) {
         Station a = this.stations.get(i - 1);
         Station b = this.stations.get(i);

         for (Point3 p : List.of(a.at(-0.23), a.at(0.23), b.at(0.23), b.at(-0.23))) {
            vertex(out, mat, p.x(), p.y() + 0.4, p.z(), -378805505);
         }

         if (i % 4 == 1) {
            Point3 tip = b.center();

            for (Point3 p : List.of(a.at(-1.4), a.at(1.4), tip, tip)) {
               vertex(out, mat, p.x(), p.y() + 0.41, p.z(), -324144385);
            }
         }
      }

      if (this.plots != null) {
         List<ZonePreview.Plot> list = this.plots.getNow(List.of());

         for (int i = 0; i < list.size(); i++) {
            ZonePreview.Plot plot = list.get(i);
            boolean movingPlot = this.moving != null && this.moving.plot == i;
            if (movingPlot || frustum.isVisible(plot.bounds)) {
               Matrix4f shifted = movingPlot ? new Matrix4f(mat).translate(this.shiftX, 0.0F, this.shiftZ) : mat;

               for (ZonePreview.Face face : this.reserved.get(i) ? plot.empty : plot.faces) {
                  if (movingPlot && plot.terminal) {
                     if (face.member != -3) {
                        face.draw(out, face.member == -2 ? mat : shifted, face.color);
                     }
                  } else {
                     boolean drag = movingPlot && face.member == this.moving.member;
                     int color = drag && face.color != -4713 ? (face.y == face.endY ? -898569473 : -1975073824) : face.color;
                     face.draw(out, drag ? shifted : mat, color);
                  }
               }
            }
         }
      }
   }

   private static void vertex(VertexConsumer out, Matrix4f mat, double x, double y, double z, int color) {
      out.vertex(mat, (float)x, (float)y, (float)z).color(color).endVertex();
   }

   private record Face(double x, double y, double z, double endX, double endY, double endZ, int color, int member) {
      Face(double x, double y, double z, double endX, double endY, double endZ, int color) {
         this(x, y, z, endX, endY, endZ, color, -1);
      }

      double hit(Vec3 eye, Vec3 ray, double best) {
         double t = this.y == this.endY ? (this.y - eye.y) / ray.y : (this.x == this.endX ? (this.x - eye.x) / ray.x : (this.z - eye.z) / ray.z);
         if (t > 0.0 && t < best) {
            return between(eye.x + ray.x * t, this.x, this.endX)
                  && between(eye.z + ray.z * t, this.z, this.endZ)
                  && between(eye.y + ray.y * t, this.y, this.endY)
               ? t
               : best;
         } else {
            return best;
         }
      }

      private static boolean between(double p, double a, double b) {
         return p >= Math.min(a, b) - 1.0E-6 && p <= Math.max(a, b) + 1.0E-6;
      }

      void draw(VertexConsumer out, Matrix4f mat, int color) {
         ZonePreview.vertex(out, mat, this.x, this.y, this.z, color);
         if (this.y == this.endY) {
            ZonePreview.vertex(out, mat, this.x, this.y, this.endZ, color);
            ZonePreview.vertex(out, mat, this.endX, this.y, this.endZ, color);
            ZonePreview.vertex(out, mat, this.endX, this.y, this.z, color);
         } else {
            ZonePreview.vertex(out, mat, this.x, this.endY, this.z, color);
            ZonePreview.vertex(out, mat, this.endX, this.endY, this.endZ, color);
            ZonePreview.vertex(out, mat, this.endX, this.y, this.endZ, color);
         }
      }
   }

   record Hit(int plot, int member, Vec3 at) {
   }

   private record Plot(AABB bounds, List<ZonePreview.Face> faces, List<ZonePreview.Face> empty, boolean terminal) {
   }
}
