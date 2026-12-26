package com.sora.splineroads.editor;

import com.sora.splineroads.graph.DeckClipIndex;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

final class MetroStreet {
   private final SpatialRoads roads;
   private final Map<Long, List<RoadEnvelope.Deck>> pieces = new HashMap<>();

   MetroStreet(SpatialRoads roads) {
      this.roads = roads;
   }

   private List<RoadEnvelope.Deck> chunk(int cx, int cz) {
      long key = ChunkPos.asLong(cx, cz);
      return this.roads.in(key).isEmpty() ? List.of() : this.pieces.computeIfAbsent(key, k -> {
         ArrayList<RoadEnvelope.Deck> hits = new ArrayList<>();
         int x = cx * 16;
         int z = cz * 16;

         for (UUID id : this.roads.in(k)) {
            for (RoadEnvelope.Deck face : this.roads.solid(id)) {
               if (face.mayCover(x, z, x + 16, z + 16)) {
                  hits.add(face);
               }
            }
         }

         return hits;
      });
   }

   boolean intrudes(BlockPos p) {
      int x = p.getX();
      int z = p.getZ();

      for (RoadEnvelope.Deck face : this.chunk(x >> 4, z >> 4)) {
         double bottom = Math.min(face.a().y(), Math.min(face.b().y(), face.c().y())) - face.thickness();
         double top = Math.max(face.a().y(), Math.max(face.b().y(), face.c().y())) + face.clearance();
         if (!(p.getY() + 1 <= bottom + 1.0E-6) && !(p.getY() >= top - 1.0E-6)) {
            double[] range = face.heights(x, z, x + 1, z + 1);
            if (range != null && p.getY() + 1 > range[0] - face.thickness() + 1.0E-6 && p.getY() < range[1] + face.clearance() - 1.0E-6) {
               return true;
            }
         }
      }

      return false;
   }

   MetroStreet.Survey survey(MetroPlan.Request raw) {
      if (raw.mode() == MetroPlan.Mode.LINK) {
         return new MetroStreet.Survey(raw, raw.direction(), Map.of());
      } else {
         ArrayList<MetroPlan.Stop> list = new ArrayList<>();
         HashMap<Integer, List<RoadEnvelope.Deck>> faces = new HashMap<>();
         Direction dir = raw.direction();
         if (raw.mode() == MetroPlan.Mode.GROUP) {
            BlockPos delta = raw.stops().get(raw.stops().size() - 1).center().subtract(raw.stops().get(0).center());
            dir = Math.abs(delta.getX()) >= Math.abs(delta.getZ())
               ? (delta.getX() > 0 ? Direction.EAST : Direction.WEST)
               : (delta.getZ() > 0 ? Direction.SOUTH : Direction.NORTH);
         }

         for (int i = 0; i < raw.stops().size(); i++) {
            MetroPlan.Stop s = raw.stops().get(i);
            MetroPlan.Stop stop = s.surveyed(s.name(), raw.length(i), false);
            if (stop.level() != MetroPlan.Level.GROUND) {
               MetroStreet.Frontage front = new MetroStreet.Frontage(stop, dir);
               stop = front.fit(raw.mode() == MetroPlan.Mode.EXTEND);
               if (raw.mode() != MetroPlan.Mode.EXTEND
                  && stop.level() == MetroPlan.Level.ELEVATED
                  && !s.exits().isEmpty()
                  && s.turns().contains(0)
                  && !front.street.isEmpty()) {
                  ArrayList<RoadEnvelope.Deck> decks = new ArrayList<>(front.street);
                  decks.addAll(front.fixtures);
                  faces.put(i, List.copyOf(decks));
               }
            }

            list.add(stop);
         }

         MetroPlan.Request physical = new MetroPlan.Request(
            list,
            list.stream().mapToInt(MetroPlan.Stop::length).max().orElseThrow(),
            raw.siding(),
            raw.mode(),
            raw.direction(),
            raw.sites(),
            raw.access(),
            raw.turnback()
         );
         return new MetroStreet.Survey(physical, dir, Map.copyOf(faces));
      }
   }

   void guard(BlockPos p, boolean link) {
      if (!com.sora.splineroads.graph.ForceBuild.enabled() && this.intrudes(p)) {
         throw new MetroSurvey.Conflict(p, link ? "区间构件侵入 SR 道路或通行净空，请调整轨道高差或走向" : "SR 道路或通行净空，请调整入口位置或车站高差");
      }
   }

   private final class Frontage {
      final MetroPlan.Stop stop;
      final Direction along;
      final Direction right;
      final List<RoadEnvelope.Deck> street = new ArrayList<>();
      final List<RoadEnvelope.Deck> fixtures = new ArrayList<>();
      final int grade;
      int search;

      Frontage(MetroPlan.Stop stop, Direction along) {
         this.stop = stop;
         this.along = along;
         this.right = along.getClockWise();
         this.grade = stop.surface().getY();
         int reach = Math.max(stop.halfWidth() + 6, Math.abs(stop.hallY() - this.grade) + 6);
         int half = Math.max(reach, stop.length() / 2 + 4);
         BlockPos p = stop.surface();
         double x = p.getX() + 0.5;
         double z = p.getZ() + 0.5;
         List<SpatialRoads.Geometry> local = MetroStreet.this.roads.query(x - half, z - half, x + half, z + half);
         if (!local.isEmpty()) {
            for (SpatialRoads.Geometry g : local) {
               this.search = Math.max(this.search, (int)Math.ceil(g.segment().edge().profile().width()) + 8);
            }

            this.search = Math.max(this.search, reach);
            double r = half + this.search + 4;

            for (SpatialRoads.Geometry g : MetroStreet.this.roads.query(x - r, z - r, x + r, z + r)) {
               UUID id = g.segment().edge().id();
               boolean surface = false;

               for (RoadEnvelope.Deck f : MetroStreet.this.roads.solid(id)) {
                  if (f.mayCover(x - r, z - r, x + r, z + r)) {
                     double bottom = Math.min(f.a().y(), Math.min(f.b().y(), f.c().y()));
                     double top = Math.max(f.a().y(), Math.max(f.b().y(), f.c().y()));
                     if (!(bottom - f.thickness() >= this.grade + f.clearance()) && !(top + f.clearance() <= this.grade - 1)) {
                        this.street.add(f);
                        surface = true;
                     }
                  }
               }

               if (surface) {
                  for (RoadEnvelope.Deck fx : g.fittings()) {
                     if (fx.mayCover(x - r, z - r, x + r, z + r) && !fx.pier()) {
                        this.fixtures.add(fx);
                     }
                  }

                  for (RoadEnvelope.Deck fxx : MetroStreet.this.roads.roadsideContacts(id)) {
                     if (fxx.mayCover(x - r, z - r, x + r, z + r) && !fxx.pier()) {
                        this.fixtures.add(fxx);
                     }
                  }
               }
            }
         }
      }

      private MetroStreet.Frontage.Rect box(int u0, int v0, int u1, int v1) {
         BlockPos a = this.stop.surface().relative(this.along, u0).relative(this.right, v0);
         BlockPos b = this.stop.surface().relative(this.along, u1).relative(this.right, v1);
         return new MetroStreet.Frontage.Rect(
            Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()), Math.max(a.getX(), b.getX()) + 1, Math.max(a.getZ(), b.getZ()) + 1
         );
      }

      private boolean blocked(MetroStreet.Frontage.Rect area) {
         for (RoadEnvelope.Deck f : this.street) {
            if (area.heights(f) != null) {
               return true;
            }
         }

         for (RoadEnvelope.Deck fx : this.fixtures) {
            if (area.heights(fx) != null) {
               return true;
            }
         }

         return false;
      }

      private BlockPos portal(int n, int side) {
         int width = this.stop.halfWidth() + 4;

         for (int sign : new int[]{1, -1}) {
            for (int d = 0; d <= this.search; d++) {
               for (int axis = 0; axis < (d == 0 ? 1 : 2); axis++) {
                  int v = side * (width + (axis == 0 ? d : 0));
                  int u = axis == 1 ? d : 0;
                  int mouth = sign * (n + u);
                  if (!this.blocked(this.box(sign * (u + 1), v - 2, mouth + 2 * sign, v + 2))) {
                     return this.stop.surface().relative(this.along, mouth).relative(this.right, v);
                  }
               }
            }
         }

         BlockPos p = this.stop.surface().relative(this.along, n).relative(this.right, side * width);
         if (com.sora.splineroads.graph.ForceBuild.enabled()) return p;
         throw new MetroSurvey.Conflict(p, "默认楼梯范围有道路或设施，请在「出入口」指定路边空地");
      }

      private int separation(int offset, MetroStreet.Frontage.Rect area, int bottom, int ceiling) {
         boolean high = this.stop.level() == MetroPlan.Level.ELEVATED;

         for (RoadEnvelope.Deck f : this.street) {
            double[] h = area.heights(f);
            if (h != null) {
               if (high) {
                  offset = Math.max(offset, (int)Math.ceil(h[1] + f.clearance() - this.grade - bottom - 1.0E-6));
               } else {
                  offset = Math.min(offset, (int)Math.floor(h[0] - f.thickness() - this.grade - ceiling + 1.0E-6));
               }
            }
         }

         if (high) {
            for (RoadEnvelope.Deck fx : this.fixtures) {
               double[] h = area.heights(fx);
               if (h != null) {
                  double lower = h[0] - fx.thickness();
                  if (!(lower >= this.grade + offset + ceiling - 1.0E-6)) {
                     offset = Math.max(offset, (int)Math.ceil(h[1] - this.grade - bottom - 1.0E-6));
                  }
               }
            }
         }

         return offset;
      }

      MetroPlan.Stop fit(boolean extension) {
         if (this.street.isEmpty()) {
            return this.stop;
         } else {
            int length = this.stop.length() / 2 + 2;
            int width = this.stop.halfWidth();
            MetroStreet.Frontage.Rect body = this.box(-length, -width, length, width);
            boolean crossing = this.stop.level() == MetroPlan.Level.ELEVATED && this.blocked(body);
            int offset = this.stop.offset();
            List<BlockPos> exits = this.stop.exits();
            if (!extension) {
               offset = this.separation(offset, body, -3, 7);
               MetroStreet.Frontage.Rect hall = this.box(-11, -width - 1, 11, width + 1);
               offset = this.separation(offset, hall, -8, 12);
               if (exits.isEmpty()) {
                  int v = width + 4;
                  int n = Math.abs(offset) - 3;
                  BlockPos a = this.portal(n, 1);
                  BlockPos b = this.portal(n, -1);

                  for (BlockPos mouth : List.of(a, b)) {
                     int side = Integer.signum(
                        (mouth.getX() - this.stop.surface().getX()) * this.right.getStepX()
                           + (mouth.getZ() - this.stop.surface().getZ()) * this.right.getStepZ()
                     );
                     int distance = Math.abs(mouth.get(this.right.getAxis()) - this.stop.surface().get(this.right.getAxis()));
                     int run = Math.abs(mouth.get(this.along.getAxis()) - this.stop.surface().get(this.along.getAxis())) - n;
                     int sign = Integer.signum(
                        (mouth.getX() - this.stop.surface().getX()) * this.along.getStepX()
                           + (mouth.getZ() - this.stop.surface().getZ()) * this.along.getStepZ()
                     );
                     offset = this.separation(offset, this.box(-2 * sign, side * (width + 1), sign * (run + 2), side * (distance + 2)), -8, 12);
                  }

                  int revised = Math.abs(offset) - 3;
                  if (revised != n) {
                     a = this.portal(revised, 1);
                     b = this.portal(revised, -1);
                  }

                  BlockPos base = this.stop.surface().relative(this.along, revised);
                  if (!a.equals(base.relative(this.right, v)) || !b.equals(base.relative(this.right, -v))) {
                     exits = List.of(a, b);
                  }
               }
            }

            return new MetroPlan.Stop(
               this.stop.surface(),
               this.stop.name(),
               this.stop.level(),
               offset,
               this.stop.island(),
               this.stop.one(),
               this.stop.two(),
               this.stop.length(),
               this.stop.width(),
               exits,
               crossing,
               this.stop.entryStyle(),
               this.stop.platformStyle(),
               this.stop.hallStyle(),
               this.stop.turns()
            );
         }
      }

      private record Rect(int x, int z, int xx, int zz) {
         double[] heights(RoadEnvelope.Deck f) {
            return f.heights(this.x, this.z, this.xx, this.zz);
         }
      }
   }

   record Survey(MetroPlan.Request request, Direction along, Map<Integer, List<RoadEnvelope.Deck>> faces) {
      MetroPlan.Request fit() {
         if (this.faces.isEmpty()) {
            return this.request;
         } else {
            ArrayList<MetroPlan.Stop> stops = new ArrayList<>(this.request.stops());
            this.faces.forEach((i, decks) -> {
               DeckClipIndex index = new DeckClipIndex((List<RoadEnvelope.Deck>)decks);
               ArrayList<RoadEnvelope.Deck> near = new ArrayList<>();
               stops.set(i, MetroAccess.fitStreet(this.along, stops.get(i), i, p -> {
                  int x = p.getX();
                  int z = p.getZ();
                  Point3 a = new Point3(x, 0.0, z);
                  Point3 b = new Point3(x + 1, 0.0, z + 1);
                  near.clear();
                  index.collect(a, b, b, a, near);

                  for (RoadEnvelope.Deck f : near) {
                     double[] range = f.heights(x, z, x + 1, z + 1);
                     if (range != null && p.getY() - 1 < range[1] + f.clearance() - 1.0E-6 && p.getY() + 5 > range[0] - f.thickness() + 1.0E-6) {
                        return true;
                     }
                  }

                  return false;
               }));
            });
            return new MetroPlan.Request(
               stops,
               this.request.length(),
               this.request.siding(),
               this.request.mode(),
               this.request.direction(),
               this.request.sites(),
               this.request.access(),
               this.request.turnback()
            );
         }
      }
   }
}
