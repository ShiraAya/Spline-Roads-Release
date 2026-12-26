package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.CrossSection.Band;
import com.sora.splineroads.graph.CrossSection.Kind;
import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.Footprint.Triangle;
import com.sora.splineroads.graph.RoadEnvelope.Deck;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Node;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadGraph.Structure;
import com.sora.splineroads.graph.RoadJunctions.Hub;
import com.sora.splineroads.graph.RoadRibbon.Station;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NavigableMap;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Plane;
import net.minecraft.nbt.CompoundTag;

public final class ZoneLayout {
   private ZoneLayout() {
   }

   public static double length(Segment road) {
      return road.ribbon().length();
   }

   public static double nearest(Segment road, Point3 p) {
      return Gantries.project(road.ribbon(), p);
   }

   public static Point3 at(Segment road, double distance) {
      return road.ribbon().station(distance).center();
   }

   public static double length(ZoneLayout.Corridor road) {
      return road.ribbon.length();
   }

   public static double nearest(ZoneLayout.Corridor road, Point3 p) {
      return Gantries.project(road.ribbon, p);
   }

   public static ZoneLayout.Corridor corridor(Segment root, Collection<Segment> segments) {
      return chain(root, segments, null, null);
   }

   static ZoneLayout.Corridor chain(Segment root, Collection<Segment> segments, UUID first, UUID last) {
      HashMap<UUID, List<Segment>> links = new HashMap<>();

      for (Segment s : segments) {
         for (UUID id : List.of(s.edge().start(), s.edge().end())) {
            links.computeIfAbsent(id, k -> new ArrayList<>()).add(s);
         }
      }

      ArrayDeque<ZoneLayout.Piece> parts = new ArrayDeque<>();
      parts.add(new ZoneLayout.Piece(root, false));
      HashSet<UUID> used = new HashSet<>();
      used.add(root.edge().id());

      for (boolean left : new boolean[]{true, false}) {
         UUID stop = left ? first : last;

         while (true) {
            ZoneLayout.Piece piece = left ? parts.getFirst() : parts.getLast();
            if (piece.segment.edge().id().equals(stop)) {
               break;
            }

            Node node = piece.end(left);
            List<Segment> neighbors = links.get(node.id());
            if (neighbors == null) {
               break;
            }

            if (neighbors.size() != 2) {
               if (!RoadJunctions.estateEntrance(node, neighbors) || piece.segment.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
                  break;
               }

               neighbors = neighbors.stream().filter(sx -> !sx.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())).toList();
            }

            Segment next = neighbors.get(0).edge().id().equals(piece.segment.edge().id()) ? neighbors.get(1) : neighbors.get(0);
            Edge edge = next.edge();
            if (!edge.profile().sameBaseAs(root.edge().profile())
               || edge.structure().tunnel()
               || edge.structure() == Structure.ELEVATED
               || !edge.rail().sources().isEmpty()
               || !used.add(edge.id())) {
               break;
            }

            ZoneLayout.Piece extra = new ZoneLayout.Piece(next, left == edge.start().equals(node.id()));
            if (left) {
               parts.addFirst(extra);
            } else {
               parts.addLast(extra);
            }
         }
      }

      List<UUID> ids = parts.stream().map(p -> p.segment.edge().id()).toList();
      if (first != null && (!first.equals(ids.get(0)) || !last.equals(ids.get(ids.size() - 1)))) {
         throw new IllegalArgumentException("连续道路已变化，请重选");
      } else if (parts.size() == 1) {
         return new ZoneLayout.Corridor(root.edge(), root.start(), root.end(), root.ribbon(), ids);
      } else {
         ArrayList<Station> all = new ArrayList<>();
         double d = 0.0;

         for (ZoneLayout.Piece part : parts) {
            RoadRibbon r = part.segment.ribbon();
            List<Station> stations = r.stations();
            int sign = part.reverse ? -1 : 1;

            for (int j = all.isEmpty() ? 0 : 1; j < stations.size(); j++) {
               Station s = stations.get(part.reverse ? stations.size() - j - 1 : j);
               all.add(
                  new Station(
                     s.center(),
                     sign * s.rightX(),
                     sign * s.rightZ(),
                     d + (part.reverse ? r.length() - s.length() : s.length()),
                     s.widthScale(),
                     s.widening(),
                     sign * s.crossGrade()
                  )
               );
            }

            d += r.length();
         }

         return new ZoneLayout.Corridor(root.edge(), parts.getFirst().end(true), parts.getLast().end(false), new RoadRibbon(all, List.of()), ids);
      }
   }

   public static List<StreetZone.Lot> plan(StreetZone.Request request, Collection<Segment> segments) {
      return plan(request, segments, request.road(), request.road());
   }

   static List<StreetZone.Lot> plan(StreetZone.Request request, Collection<Segment> segments, UUID first, UUID last) {
      return planGroups(request, segments, first, last).stream().map(ZoneLayout.Group::lot).toList();
   }

   static List<ZoneLayout.Group> planGroups(StreetZone.Request request, Collection<Segment> segments, UUID first, UUID last) {
      Segment root = segments.stream()
         .filter(s -> s.edge().id().equals(request.road()))
         .findFirst()
         .orElseThrow(() -> new IllegalArgumentException("道路已变更，请重新选择"));
      ZoneLayout.Corridor road = chain(root, segments, first, last);
      RoadRibbon ribbon = road.ribbon();
      double from = request.from();
      double to = request.to();
      if (to > ribbon.length() + 0.001) {
         throw new IllegalArgumentException("范围超出路段，请重新选择");
      } else if (road.edge().structure() != Structure.ELEVATED && !road.edge().structure().tunnel() && road.edge().rail().sources().isEmpty()) {
         CrossSection profile = road.edge().profile();
         if (request.civic() >= 6 && !request.presets().enabled(HubBuildings.code(request.civic(), request.size(), request.model()))) {
            throw new IllegalArgumentException("该站场款式已关闭，请在建筑预设中开启或更换款式");
         } else {
            Set<Cell> street = Footprint.cells(ribbon, profile.width(), Integer.MAX_VALUE);
            Set<Cell> taken = obstacles(request, segments, road);
            if (request.civic() >= 6) {
               return List.of(new ZoneLayout.Group(HubPlacement.plan(request, road, street, taken), List.of()));
            } else {
               ArrayList<ZoneLayout.Group> groups = new ArrayList<>();
               boolean merge = request.merge() && request.estate() && request.civic() == 0;
               ZoneLayout.Reservations holds = new ZoneLayout.Reservations(request.held());

               for (int side = -1; side <= 1; side += 2) {
                  if (request.side() == 0 || request.side() == side) {
                     List<Band> bands = profile.bands();
                     Band outer = bands.get(side < 0 ? 0 : bands.size() - 1);
                     if (outer.kind() != Kind.BARRIER && outer.kind() != Kind.NOISE_WALL) {
                        ArrayList<StreetZone.Lot> lots = new ArrayList<>();
                        double reach = Math.max(55.0, 1.5 * Math.max(request.frontage(), request.depth()) + 32.0);
                        if (request.estate() || request.use() == StreetZone.Use.FARM) {
                           reach = Math.max(reach, 2.0 * Math.max(76, Math.max(request.frontage(), request.depth())) + 8.0);
                        }

                        ZoneLayout.Strip strip = new ZoneLayout.Strip(
                           ribbon,
                           profile.width() * 0.5 * side,
                           outer.height(),
                           ribbon.station(from),
                           ribbon.station(to),
                           street,
                           taken,
                           reach,
                           request.presets()
                        );
                        if (merge) {
                           ZoneLayout.Strip split = new ZoneLayout.Strip(
                              ribbon, strip.offset, strip.rise, strip.start, strip.end, street, new HashSet<>(taken), reach, request.presets()
                           );
                           split.divide(request, side, lots);
                           strip.combine(lots, holds, groups);
                        } else {
                           strip.divide(request, side, lots);

                           for (StreetZone.Lot lot : lots) {
                              groups.add(new ZoneLayout.Group(lot, List.of()));
                           }
                        }
                     }
                  }
               }

               return List.copyOf(groups);
            }
         }
      } else {
         throw new IllegalArgumentException("请选择地面街道");
      }
   }

   private static Set<Cell> obstacles(StreetZone.Request request, Collection<Segment> segments, ZoneLayout.Corridor road) {
      CrossSection profile = road.edge().profile();
      RoadRibbon ribbon = road.ribbon();
      HashSet<Cell> taken = new HashSet<>();
      if (ForceBuild.enabled()) return taken;
      HashSet<UUID> selected = new HashSet<>(road.ids());
      DoubleSummaryStatistics xs = ribbon.stations().stream().mapToDouble(sx -> sx.center().x()).summaryStatistics();
      DoubleSummaryStatistics zs = ribbon.stations().stream().mapToDouble(sx -> sx.center().z()).summaryStatistics();
      double margin = profile.width() + 2.0 * Math.max(90, Math.max(request.frontage(), request.depth()));
      if (request.civic() >= 6) {
         margin += 160.0;
      }

      for (Segment other : segments) {
         if (!selected.contains(other.edge().id())) {
            Edge edge = other.edge();
            if (edge.form() == null && edge.interchange() == null && edge.rail().sources().isEmpty()) {
               double gap = margin + edge.profile().width();
               List<Point3> controls = List.of(other.start().position(), edge.out(), edge.in(), other.end().position());
               if (controls.stream().allMatch(p -> p.x() < xs.getMin() - gap)
                  || controls.stream().allMatch(p -> p.x() > xs.getMax() + gap)
                  || controls.stream().allMatch(p -> p.z() < zs.getMin() - gap)
                  || controls.stream().allMatch(p -> p.z() > zs.getMax() + gap)) {
                  continue;
               }
            }

            Footprint.visit(other.ribbon(), other.edge().profile().width(), taken, Integer.MAX_VALUE);
         }
      }

      LinkedHashMap<UUID, Node> ends = new LinkedHashMap<>();
      ends.put(road.start().id(), road.start());
      ends.put(road.end().id(), road.end());

      for (Segment s : segments) {
         if (selected.contains(s.edge().id())) {
            if (s.start().oneSide()) {
               ends.put(s.start().id(), s.start());
            }

            if (s.end().oneSide()) {
               ends.put(s.end().id(), s.end());
            }
         }
      }

      HashMap<UUID, List<Segment>> attached = new HashMap<>();

      for (Segment sx : segments) {
         if (ends.containsKey(sx.edge().start())) {
            attached.computeIfAbsent(sx.edge().start(), k -> new ArrayList<>()).add(sx);
         }

         if (ends.containsKey(sx.edge().end())) {
            attached.computeIfAbsent(sx.edge().end(), k -> new ArrayList<>()).add(sx);
         }
      }

      for (Node node : ends.values()) {
         List<Segment> arms = attached.getOrDefault(node.id(), List.of());
         if (arms.size() >= 3) {
            Hub hub = RoadJunctions.hub(node, arms);
            if (hub != null) {
               for (Deck face : hub.deck()) {
                  Footprint.visit(new Triangle(face.a(), face.b(), face.c()), taken, Integer.MAX_VALUE);
               }
            }
         }
      }

      return taken;
   }

   static List<StreetZone.Lot> retries(
      StreetZone.Request request, Collection<Segment> snapshot, UUID first, UUID last, List<ZoneLayout.Group> groups, int index
   ) {
      return retries(request, snapshot, first, last, groups, index, Set.of());
   }

   static List<StreetZone.Lot> retries(
      StreetZone.Request request, Collection<Segment> snapshot, UUID first, UUID last, List<ZoneLayout.Group> groups, int index, Set<Cell> avoid
   ) {
      StreetZone.Lot lot = groups.get(index).lot();
      ZoneLayout.Reservations held = new ZoneLayout.Reservations(request.held());
      List<BlockPos> original = lot.coverage();
      if (!request.held().isEmpty() && original.stream().anyMatch(held::contains)) {
         return List.of();
      } else {
         Segment root = snapshot.stream().filter(s -> s.edge().id().equals(request.road())).findFirst().orElseThrow();
         ZoneLayout.Corridor road = chain(root, snapshot, first, last);
         RoadRibbon ribbon = road.ribbon();
         CrossSection profile = road.edge().profile();
         List<Band> bands = profile.bands();
         Band outer = bands.get(lot.side() < 0 ? 0 : bands.size() - 1);
         Set<Cell> street = Footprint.cells(ribbon, profile.width(), Integer.MAX_VALUE);
         Set<Cell> taken = obstacles(request, snapshot, road);
         taken.addAll(avoid);

         for (int j = 0; j < groups.size(); j++) {
            if (j != index) {
               ZoneLayout.Group other = groups.get(j);

               for (BlockPos p : other.lot().coverage()) {
                  taken.add(cell(p));
               }

               for (StreetZone.Lot part : other.fallback()) {
                  for (BlockPos p : part.coverage()) {
                     taken.add(cell(p));
                  }
               }
            }
         }

         int w = lot.estate() == null ? lot.width() : lot.estate().width();
         int d = lot.estate() == null ? lot.depth() : lot.estate().depth();
         ZoneLayout.Strip strip = new ZoneLayout.Strip(
            ribbon,
            profile.width() * 0.5 * lot.side(),
            outer.height(),
            ribbon.station(request.from()),
            ribbon.station(request.to()),
            street,
            taken,
            Math.max(64.0, 2.0 * Math.max(w, d) + 16.0),
            request.presets()
         );
         ArrayList<StreetZone.Lot> options = new ArrayList<>();
         HashSet<Cell> seen = new HashSet<>();
         StreetZone.Lot same = strip.move(lot, lot.station(), 0, w, d, seen);
         if (same != null && (request.held().isEmpty() || same.coverage().stream().noneMatch(held::contains))) {
            if (!same.equals(lot)) {
               options.add(same);
            }

            if (!ZoneFarm.isFarm(same) && same.estate() == null && same.wings().isEmpty()) {
               strip.footpaths(same, options);
            }
         }

         for (int step = 1; step <= 6; step++) {
            for (int mode = 0; mode < 5; mode++) {
               int move = switch (mode) {
                  case 0 -> 0;
                  case 1 -> -step;
                  case 2 -> step;
                  case 3 -> -1;
                  default -> 1;
               };
               double station = lot.station() + move;
               if (!(station < request.from()) && !(station > request.to())) {
                  StreetZone.Lot fit = strip.move(lot, station, mode != 0 && mode < 3 ? 0 : step, w, d, seen);
                  if (fit != null && (request.held().isEmpty() || !fit.coverage().stream().anyMatch(held::contains))) {
                     options.add(fit);
                     if ((long)options.size() * original.size() * 400L > Runtime.getRuntime().maxMemory()) {
                        return List.copyOf(options);
                     }
                  }
               }
            }
         }

         return List.copyOf(options);
      }
   }

   static StreetZone.Lot drag(
      StreetZone.Request request,
      Collection<Segment> snapshot,
      UUID first,
      UUID last,
      List<ZoneLayout.Group> groups,
      int index,
      int dx,
      int dz,
      ZoneLayout.Reservations held
   ) {
      StreetZone.Lot base = groups.get(index).lot();
      Segment root = snapshot.stream().filter(s -> s.edge().id().equals(request.road())).findFirst().orElseThrow();
      ZoneLayout.Corridor road = chain(root, snapshot, first, last);
      BlockPos p = base.door().offset(dx, 0, dz);
      RoadRibbon ribbon = road.ribbon();
      int side = base.side();
      CrossSection profile = road.edge().profile();
      List<Band> bands = profile.bands();
      double offset = side * profile.width() * 0.5;
      double rise = bands.get(side < 0 ? 0 : bands.size() - 1).height();
      double station = nearest(road, new Point3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
      if (!(station < request.from()) && !(station > request.to())) {
         Station st = ribbon.station(station);
         double norm = Math.hypot(st.rightX(), st.rightZ());
         double nx = side * st.rightX() / norm;
         double nz = side * st.rightZ() / norm;
         Point3 curb = ribbon.band(st, offset - side * 0.001).at(offset);
         double run = (p.getX() + 0.5 - curb.x()) * nx + (p.getZ() + 0.5 - curb.z()) * nz;
         double reach = Math.max(64.0, 2.0 * Math.max(base.width(), base.depth()) + 16.0);
         if (run > 0.0 && run <= reach) {
            BlockPos door = p.atY((int)Math.ceil(curb.y() + rise - 0.500001));
            HashSet<Cell> other = new HashSet<>();

            for (int j = 0; j < groups.size(); j++) {
               if (j != index) {
                  for (BlockPos q : groups.get(j).lot().coverage()) {
                     other.add(cell(q));
                  }
               }
            }

            Set<Cell> street = Footprint.cells(ribbon, profile.width(), Integer.MAX_VALUE);
            Set<Cell> taken = obstacles(request, snapshot, road);
            ZoneLayout.Strip strip = new ZoneLayout.Strip(
               ribbon, offset, rise, ribbon.station(request.from()), ribbon.station(request.to()), street, taken, reach * 2.0, request.presets()
            );
            StreetZone.Lot moved = new StreetZone.Lot(
               base.use(),
               base.variant(),
               base.seed(),
               base.width(),
               base.depth(),
               base.floors(),
               door,
               base.facing(),
               List.of(),
               station,
               side,
               base.angle(),
               List.of()
            );
            List<BlockPos> floor = moved.footprint();

            for (BlockPos q : floor) {
               if (held.contains(q)) {
                  throw ZoneMove.error("占用预留地块", q);
               }

               if (!ForceBuild.enabled() && other.contains(cell(q))) {
                  throw ZoneMove.error("与相邻地块重叠", q);
               }

               if (!ForceBuild.enabled() && (street.contains(cell(q)) || taken.contains(cell(q)))) {
                  throw ZoneMove.error("与道路或路口重叠", q);
               }

               if (!strip.clear(q, station)) {
                  throw ZoneMove.error("超出沿路范围", q);
               }
            }

            taken.addAll(other);
            List<BlockPos> path = strip.apron(door, base.facing(), curb, nx, nz, new HashSet<>(floor), (int)Math.ceil(run) + 2);
            if (path.isEmpty()) {
               throw ZoneMove.error("门口无法接通路边", door);
            } else {
               for (BlockPos q : path) {
                  if (!strip.clear(q, station)) {
                     throw ZoneMove.error("入户路超出沿路范围", q);
                  }
               }

               return new StreetZone.Lot(
                     base.use(),
                     base.variant(),
                     base.seed(),
                     base.width(),
                     base.depth(),
                     base.floors(),
                     door,
                     base.facing(),
                     path,
                     station,
                     side,
                     base.angle(),
                     List.of()
                  )
                  .adjustment(null, true);
            }
         } else {
            throw ZoneMove.error("超出所选街道一侧的规划范围", p);
         }
      } else {
         throw ZoneMove.error("超出沿路范围", p);
      }
   }

   private static Cell cell(BlockPos pos) {
      return new Cell(pos.getX(), pos.getZ());
   }

   private static ZoneLayout.Shape shape(StreetZone.Use use, int variant, Random random) {
      int w;
      int d;
      int levels;
      switch (use) {
         case HOME:
            w = 11;
            d = 11;
            levels = 1 + random.nextInt(2);
            break;
         case APARTMENT:
            w = 13;
            d = 11;
            levels = 4 + random.nextInt(5);
            break;
         case SHOP:
            w = 12;
            d = 11;
            levels = 1 + random.nextInt(2);
            break;
         case MALL:
            w = variant >= 6 ? 19 : 17;
            d = 17;
            levels = 4 + random.nextInt(3);
            break;
         case FACTORY:
            w = variant >= 6 ? 18 : 16;
            d = 15;
            levels = 1;
            break;
         case OFFICE:
            w = 14;
            d = 14;
            levels = variant >= 6 ? 9 + random.nextInt(4) : 3 + random.nextInt(5);
            break;
         default:
            throw new IllegalArgumentException("未知用地类型");
      }
      w += switch (variant) {
         case 1 -> random.nextInt(2);
         case 2, 3 -> 3 + random.nextInt(2);
         default -> random.nextInt(5);
      };
      d += random.nextInt(use != StreetZone.Use.MALL && use != StreetZone.Use.SHOP ? 5 : 4);
      if (variant == 1 && (use == StreetZone.Use.APARTMENT || use == StreetZone.Use.OFFICE)) {
         levels = Math.max(6, levels);
      }

      return new ZoneLayout.Shape(random.nextInt(), w, d, levels, (double)(3 + random.nextInt(use == StreetZone.Use.HOME ? 3 : 2)));
   }

   public record Corridor(Edge edge, Node start, Node end, RoadRibbon ribbon, List<UUID> ids) {
      public void identify(CompoundTag t) {
         t.putUUID("First", this.ids.get(0));
         t.putUUID("Last", this.ids.get(this.ids.size() - 1));
      }
   }

   record Group(StreetZone.Lot lot, List<StreetZone.Lot> fallback) {
   }

   private record Piece(Segment segment, boolean reverse) {
      Node end(boolean left) {
         return left != this.reverse ? this.segment.start() : this.segment.end();
      }
   }

   static final class Reservations {
      final NavigableMap<Long, Long> spans = new TreeMap<>();

      static long key(int x, int z) {
         return (long)z << 32 | Integer.toUnsignedLong(x ^ Integer.MIN_VALUE);
      }

      Reservations(List<StreetZone.Hold> holds) {
         for (StreetZone.Hold h : holds) {
            this.spans.merge(key(h.x(), h.z()), key(h.end(), h.z()), Math::max);
         }
      }

      boolean contains(BlockPos pos) {
         if (this.spans.isEmpty()) {
            return false;
         } else {
            long k = key(pos.getX(), pos.getZ());
            Entry<Long, Long> hit = this.spans.floorEntry(k);
            return hit != null && hit.getValue() >= k;
         }
      }
   }

   private record Shape(int seed, int width, int depth, int floors, double setback) {
   }

   private record Strip(
      RoadRibbon ribbon, double offset, double rise, Station start, Station end, Set<Cell> street, Set<Cell> taken, double reach, ZonePresets presets
   ) {
      void divide(StreetZone.Request request, int side, List<StreetZone.Lot> lots) {
         Point3 origin = this.start.center();
         long seed = 31L * request.seed() + request.use().ordinal() + side * 131L;
         Random random = new Random(seed * 65537L + Math.round(origin.x() * 10.0) * 131L + Math.round(origin.z() * 10.0));
         if (this.presets.unrestricted()
            && request.use() != StreetZone.Use.FARM
            && request.model() < 0
            && request.civic() == 0
            && !request.estate()
            && request.size() != 4) {
            ArrayDeque<Integer> families = new ArrayDeque<>();
            ArrayDeque<Integer> towers = new ArrayDeque<>();
            int previous = -1;
            int plots = 0;
            double cursor = this.start.length() + 1.0;

            while (cursor < this.end.length()) {
               if (families.isEmpty()) {
                  int count = ZoneBuildings.families(request.use());
                  ArrayList<Integer> low = new ArrayList<>();
                  ArrayList<Integer> high = new ArrayList<>();

                  for (int i = 0; i < count; i++) {
                     (i < 6 ? low : high).add(i);
                  }

                  Collections.shuffle(low, random);
                  Collections.shuffle(high, random);
                  if (low.get(0) == previous) {
                     Collections.swap(low, 0, 1);
                  }

                  if (request.use() == StreetZone.Use.OFFICE) {
                     if (towers.isEmpty()) {
                        towers.addAll(high);
                     }

                     for (int i = 0; i < low.size(); i++) {
                        families.add(low.get(i));
                        if (i % 2 == 1 && !towers.isEmpty()) {
                           families.add(towers.remove());
                        }
                     }
                  } else {
                     for (int ix = 0; ix < low.size(); ix++) {
                        families.add(low.get(ix));
                        if (ix < high.size()) {
                           families.add(high.get(ix));
                        }
                     }

                     for (int ixx = low.size(); ixx < high.size(); ixx++) {
                        families.add(high.get(ixx));
                     }
                  }
               }

               int variant = families.remove();
               ZoneLayout.Shape shape = ZoneLayout.shape(request.use(), variant, random);
               StreetZone.Lot best = null;
               double until = this.end.length();

               for (double s = cursor; s < until; s++) {
                  Station station = this.ribbon.station(s);

                  for (int step = 0; step <= 2; step++) {
                     int w = shape.width - (shape.width - 9) * step / 2;
                     int d = shape.depth - (shape.depth - 9) * step / 2;
                     if (step == 1) {
                        w = Math.max(11, w);
                        d = Math.max(11, d);
                     }

                     if (best != null && w * d <= best.width() * best.depth()) {
                        break;
                     }

                     StreetZone.Lot lot = this.fit(request.use(), side, variant, shape, station, w, d, false);
                     if (lot != null) {
                        if (best == null) {
                           until = Math.min(until, s + Math.max(7, shape.width / 2));
                        }

                        best = lot;
                        if (step == 0) {
                           until = s;
                        }
                        break;
                     }
                  }
               }

               if (best == null) {
                  break;
               }

               if (best.angle() == 0
                  && best.width() >= 12
                  && best.depth() >= 11
                  && plots % 4 == 1
                  && (best.use() == StreetZone.Use.APARTMENT || best.use() == StreetZone.Use.FACTORY || best.use() == StreetZone.Use.OFFICE)) {
                  int size = best.path().size();
                  double at = best.station();
                  StreetZone.Lot grown = ZoneCampus.extend(best, p -> this.clear(p, at));
                  if (grown != null && !grown.wings().isEmpty()) {
                     best = grown.withApproach(size);
                  }
               }

               lots.add(best);
               plots++;
               previous = variant;

               for (StreetZone.Lot part : best.members()) {
                  for (BlockPos pos : part.footprint()) {
                     int x = pos.getX();
                     int z = pos.getZ();

                     for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                           this.taken.add(new Cell(x + dx, z + dz));
                        }
                     }
                  }
               }

               for (BlockPos tile : best.path()) {
                  this.taken.add(ZoneLayout.cell(tile));
               }

               cursor = best.station() + Math.max(3.0, best.width() * 0.45);
            }
         } else {
            this.arrange(request, side, lots, random);
         }
      }

      private void arrange(StreetZone.Request r, int side, List<StreetZone.Lot> lots, Random random) {
         boolean single = r.civic() != 0 && r.frontage() == 0;
         boolean estate = r.estate()
            && r.civic() == 0
            && (r.use() == StreetZone.Use.APARTMENT || r.use() == StreetZone.Use.FACTORY || r.use() == StreetZone.Use.OFFICE);
         double space = r.frontage() == 0 ? this.end.length() - this.start.length() : r.frontage();
         double room = r.depth() == 0 ? Double.POSITIVE_INFINITY : r.depth();
         boolean mixed = r.size() == 4;
         int fixed = r.size();
         if (fixed == 0) {
            fixed = (!estate || !(space >= 53.0) || !(room >= 56.0)) && (r.civic() == 0 || !(space >= 24.0) || !(room >= 24.0)) ? 1 : 2;
         }

         if (r.civic() != 0 && r.size() == 0 && !this.presets.unrestricted() && !this.available(r, fixed)) {
            for (int size = 1; size <= 3; size++) {
               if (this.available(r, size)) {
                  fixed = size;
                  break;
               }
            }
         }

         int min = minimum(r, estate, mixed ? 1 : fixed);
         if (!this.presets.custom().isEmpty()) {
            min = 1;
         }

         int minDepth = estate ? 36 : min;
         if ((r.frontage() == 0 || r.frontage() >= min) && (r.depth() == 0 || r.depth() >= minDepth)) {
            HashSet<Integer> drawn = new HashSet<>();
            ArrayDeque<Integer> bag = new ArrayDeque<>();
            int previous = -1;
            double cursor = this.start.length();
            boolean auto = !estate && r.civic() == 0 && r.frontage() == 0 && r.depth() == 0 && r.size() == 0;
            ArrayList<Integer> pool = new ArrayList<>();
            if (r.civic() > 0) {
               for (int j = 1; j <= 6; j++) {
                  if (r.model() <= 0 || r.model() == j) {
                     for (int sizex = mixed ? 1 : fixed; sizex <= (mixed ? 3 : fixed); sizex++) {
                        if (this.presets.enabled(ZoneCivic.code(r.civic(), sizex, j))) {
                           pool.add(j);
                           break;
                        }
                     }
                  }
               }
            } else {
               for (int i = 0; i < ZoneBuildings.selectionCount(r.use()); i++) {
                  if ((r.frontage() == 0 || r.frontage() >= 9) && (r.depth() == 0 || r.depth() >= 9) && this.presets.enabled(i)) {
                     if (r.style() == 6) {
                        if (ZoneBuildings.newDesign(r.use(), i)) {
                           pool.add(i);
                        }
                     } else if ((r.use() != StreetZone.Use.HOME || r.style() == 0 || homeStyle(i) == r.style())
                        && (r.use() != StreetZone.Use.SHOP || r.style() == 0 || i >= 12 && i < 12 + 3 * r.style() && i >= 9 + 3 * r.style())
                        && (r.use() != StreetZone.Use.OFFICE || r.style() == 0 || tower(i) == (r.style() == 2))) {
                        pool.add(i);
                     }
                  }
               }

               if (!estate && r.style() == 0) {
                  for (int id : this.presets.custom()) {
                     CustomBuildings.Entry template = CustomBuildings.get(id);
                     if (template.use() != r.use()) {
                        throw new IllegalArgumentException("预设与用地不符");
                     }

                     if ((r.frontage() == 0 || template.width() == r.frontage()) && (r.depth() == 0 || template.depth() == r.depth())) {
                        pool.add(id);
                     }
                  }
               }
            }

            if (pool.isEmpty()) {
               throw new IllegalArgumentException("当前用地、风格和尺寸没有启用的预设，请调整条件或开启建筑预设");
            } else {
               HashSet<Integer> failed = new HashSet<>();

               while (cursor + min <= this.end.length()) {
                  if (bag.isEmpty()) {
                     ArrayList<Integer> choices = new ArrayList<>(pool);
                     Collections.shuffle(choices, random);
                     if (choices.size() > 1 && choices.get(0) == previous) {
                        Collections.swap(choices, 0, 1);
                     }

                     bag.addAll(choices);
                  }

                  int model = bag.remove();
                  ArrayList<Integer> sizes = new ArrayList<>(mixed ? List.of(1, 2, 3) : List.of(fixed));
                  if (mixed) {
                     if (drawn.size() == 3) {
                        drawn.clear();
                     }

                     Collections.shuffle(sizes, random);
                     sizes.sort(Comparator.comparing(drawn::contains));
                  }

                  StreetZone.Lot best = null;

                  for (int sizexx : sizes) {
                     int required = model < 0 ? 1 : minimum(r, estate, sizexx);
                     if ((r.frontage() == 0 || r.frontage() >= required) && (r.depth() == 0 || r.depth() >= required)) {
                        int variant = r.civic() == 0 ? model : ZoneCivic.code(r.civic(), sizexx, model);
                        if (this.presets.enabled(variant)) {
                           best = this.place(r, side, variant, sizexx, estate, random, single, auto && variant >= 0, space, cursor, required);
                           if (best != null) {
                              if (mixed) {
                                 drawn.add(sizexx);
                              }
                              break;
                           }
                        }
                     }
                  }

                  if (best == null) {
                     if (this.presets.unrestricted()) {
                        break;
                     }

                     failed.add(model);
                     if (failed.size() == pool.size()) {
                        break;
                     }
                  } else {
                     failed.clear();
                     lots.add(best);
                     previous = model;
                     if (single) {
                        break;
                     }

                     this.occupy(best);
                     cursor = best.station() + Math.max(3.0, (estate ? best.estate().width() : best.width()) * 0.44);
                  }
               }
            }
         } else {
            throw new IllegalArgumentException("本款至少需要 " + min + " × " + minDepth + " 米，请调整面宽或进深");
         }
      }

      private boolean available(StreetZone.Request r, int size) {
         for (int m = 1; m <= 6; m++) {
            if ((r.model() <= 0 || r.model() == m) && this.presets.enabled(ZoneCivic.code(r.civic(), size, m))) {
               return true;
            }
         }

         return false;
      }

      private static int minimum(StreetZone.Request r, boolean estate, int size) {
         return estate ? 34 : (r.civic() != 0 ? new int[]{0, 13, 21, 33}[size] : (r.use() == StreetZone.Use.FARM ? 15 : 9));
      }

      private StreetZone.Lot place(
         StreetZone.Request r,
         int side,
         int variant,
         int size,
         boolean estate,
         Random random,
         boolean single,
         boolean auto,
         double space,
         double cursor,
         int min
      ) {
         int minDepth = estate ? 36 : min;
         ZoneLayout.Shape spec = specification(r, variant, size, estate, random);
         int w = spec.width;
         int d = spec.depth;
         if (r.size() == 0 && (estate || r.civic() != 0)) {
            if (r.frontage() == 0) {
               w = Math.max(min, Math.min(w, (int)space - 1));
            }

            if (r.depth() == 0 && r.frontage() != 0 && r.civic() != 0) {
               d = Math.max(d, w);
            }
         }

         if (w > this.end.length() - cursor && !auto) {
            return null;
         } else {
            long area = (long)w * d;
            long available = Runtime.getRuntime().maxMemory();
            long sampleSide = 3L + 2L * d + w;
            if (area <= 2147483647L
               && area <= available / (600L + 260L * spec.floors)
               && (
                  estate
                     || !(sampleSide > Math.sqrt(available / 32.0))
                     || !this.ribbon.stations().stream().anyMatch(t -> Math.min(Math.abs(t.rightX()), Math.abs(t.rightZ())) > 1.0E-4)
               )) {
               StreetZone.Lot best = null;
               double mid = (cursor + this.end.length()) / 2.0;
               double lo = cursor + (auto ? min * 0.4 : w * 0.45);
               double hi = this.end.length() - (auto ? min * 0.4 : w * 0.45);
               double until = hi;

               for (int index = 0; index <= Math.ceil(hi - lo) + 2.0; index++) {
                  double station = single ? mid + (index % 2 == 0 ? -1 : 1) * ((index + 1) / 2) : lo + index;
                  if (!(station < lo) && !(station > until)) {
                     Station st = this.ribbon.station(station);
                     int step = 0;

                     label145: {
                        StreetZone.Lot fit;
                        while (true) {
                           if (step > (auto ? 2 : 0)) {
                              break label145;
                           }

                           int a = w - (w - min) * step / 2;
                           int b = d - (d - minDepth) * step / 2;
                           if (step == 1) {
                              a = Math.max(11, a);
                              b = Math.max(11, b);
                           }

                           if (best != null && (long)a * b <= (long)best.width() * best.depth()) {
                              break label145;
                           }

                           fit = this.fit(r.use(), side, variant, spec, st, a, b, estate);
                           if (fit != null) {
                              if (!estate) {
                                 break;
                              }

                              fit = ZoneEstate.plan(fit, a, b, p -> this.clear(p, station), this.street, this.presets);
                              if (fit != null && this.connects(fit)) {
                                 break;
                              }
                           }

                           step++;
                        }

                        best = fit;
                        until = step == 0 ? station : Math.min(until, station + Math.max(7, w / 2));
                     }

                     if (best != null && (single || station >= until)) {
                        break;
                     }
                  }
               }

               return best;
            } else {
               throw new IllegalArgumentException("单地块预计超过当前内存，需拆分建造");
            }
         }
      }

      private boolean connects(StreetZone.Lot lot) {
         List<Station> stations = this.ribbon.stations();
         int fx = lot.facing().getStepX();
         int fz = lot.facing().getStepZ();
         double half = CrossSection.ESTATE_DRIVE.width() * 0.5;

         for (BlockPos gate : ZoneEstate.openings(lot)) {
            double gx = gate.getX() + 0.5;
            double gz = gate.getZ() + 0.5;
            double nearest = Double.POSITIVE_INFINITY;
            boolean fits = false;

            for (int i = 1; i < stations.size(); i++) {
               Station a = stations.get(i - 1);
               Station b = stations.get(i);
               Point3 p = a.center();
               Point3 q = b.center();
               double l = (p.x() - gx) * fz - (p.z() - gz) * fx;
               double r = (q.x() - gx) * fz - (q.z() - gz) * fx;
               if (!(l * r > 0.0) && !(Math.abs(l - r) < 1.0E-9)) {
                  double t = l / (l - r);
                  double dx = q.x() - p.x();
                  double dz = q.z() - p.z();
                  double distance = (p.x() + t * dx - gx) * fx + (p.z() + t * dz - gz) * fz;
                  if (!(distance <= 0.0) && !(distance >= nearest)) {
                     double station = a.length() + t * (b.length() - a.length());
                     double trim = (half * Math.hypot(dx, dz) + Math.abs(this.offset * (dx * fx + dz * fz))) / Math.abs(l - r);
                     nearest = distance;
                     fits = Math.min(station, this.ribbon.length() - station) > trim + 1.0E-6;
                  }
               }
            }

            if (!fits) {
               return false;
            }
         }

         return true;
      }

      private void occupy(StreetZone.Lot lot) {
         for (BlockPos pos : lot.coverage()) {
            int x = pos.getX();
            int z = pos.getZ();

            for (int dx = -1; dx <= 1; dx++) {
               for (int dz = -1; dz <= 1; dz++) {
                  this.taken.add(new Cell(x + dx, z + dz));
               }
            }
         }
      }

      private static int front(StreetZone.Lot lot) {
         BlockPos gate = lot.estate().gate();
         Direction f = lot.facing();
         return -f.getStepX() * gate.getX() - f.getStepZ() * gate.getZ();
      }

      private static int left(StreetZone.Lot lot) {
         BlockPos gate = lot.estate().gate();
         Direction f = lot.facing();
         return -f.getStepZ() * gate.getX() + f.getStepX() * gate.getZ() - lot.estate().width() / 2;
      }

      private boolean adjacent(StreetZone.Lot a, StreetZone.Lot b) {
         StreetZone.Estate x = a.estate();
         StreetZone.Estate y = b.estate();
         if (x != null
            && y != null
            && a.use() == b.use()
            && a.facing() == b.facing()
            && x.depth() == y.depth()
            && x.gate().getY() == y.gate().getY()
            && Math.abs(front(a) - front(b)) < x.depth()) {
            int gap = Math.max(left(a), left(b)) - Math.min(left(a) + x.width(), left(b) + y.width());
            return gap >= 0 && gap <= 1;
         } else {
            return false;
         }
      }

      void combine(List<StreetZone.Lot> lots, ZoneLayout.Reservations holds, List<ZoneLayout.Group> output) {
         Long2IntOpenHashMap owners = new Long2IntOpenHashMap();
         owners.defaultReturnValue(-1);
         BitSet fixed = new BitSet();

         for (int i = 0; i < lots.size(); i++) {
            StreetZone.Lot lot = lots.get(i);

            for (BlockPos p : lot.coverage()) {
               owners.put(BlockPos.asLong(p.getX(), 0, p.getZ()), i);
               if (holds.contains(p)) {
                  fixed.set(i);
               }
            }
         }

         int i = 0;

         while (i < lots.size()) {
            int stop = i + 1;
            if (!fixed.get(i)) {
               while (stop < lots.size() && !fixed.get(stop) && this.adjacent(lots.get(stop - 1), lots.get(stop))) {
                  stop++;
               }
            }

            this.rebuild(lots, i, stop, owners, holds, output);
            i = stop;
         }
      }

      private void rebuild(List<StreetZone.Lot> lots, int i, int stop, Long2IntOpenHashMap owners, ZoneLayout.Reservations holds, List<ZoneLayout.Group> output) {
         StreetZone.Lot first = lots.get(i);
         if (stop == i + 1) {
            output.add(new ZoneLayout.Group(first, List.of()));
            this.occupy(first);
         } else {
            int lo = left(first);
            int hi = lo + first.estate().width();
            int rear = front(first);

            for (int j = i + 1; j < stop; j++) {
               StreetZone.Lot next = lots.get(j);
               lo = Math.min(lo, left(next));
               hi = Math.max(hi, left(next) + next.estate().width());
               rear = Math.max(rear, front(next));
            }

            int width = hi - lo;
            int depth = first.estate().depth();
            int mid = lo + width / 2;
            Direction face = first.facing();
            int fx = face.getStepX();
            int fz = face.getStepZ();
            BlockPos gate = new BlockPos(-fz * mid - fx * rear, first.estate().gate().getY(), fx * mid - fz * rear);
            double s = (first.station() + lots.get(stop - 1).station()) * 0.5;
            long area = (long)width * depth;
            if (area <= 2147483647L && area <= Runtime.getRuntime().maxMemory() / (600L + 260L * first.floors())) {
               BlockPos tile = gate.relative(face).below();
               StreetZone.Lot anchor = new StreetZone.Lot(
                  first.use(), first.variant(), first.seed(), width, depth, first.floors(), gate, face, List.of(tile), s, first.side()
               );
               double limit = Math.max(this.reach, width + 2.0 * depth);
               StreetZone.Lot joined = ZoneEstate.plan(
                  anchor,
                  width,
                  depth,
                  p -> {
                     int x = p.getX();
                     int z = p.getZ();
                     int owner = owners.get(BlockPos.asLong(x, 0, z));
                     return (owner < 0 || owner >= i && owner < stop)
                        && (s - this.start.length() > limit || inside(this.start, 1, x, z, x, z))
                        && (this.end.length() - s > limit || inside(this.end, -1, x, z, x, z))
                        && !this.taken.contains(ZoneLayout.cell(p))
                        && !holds.contains(p)
                        && !this.street.contains(ZoneLayout.cell(p));
                  },
                  this.street,
                  this.presets
               );
               if (joined != null && this.connects(joined)) {
                  output.add(new ZoneLayout.Group(joined, List.copyOf(lots.subList(i, stop))));
                  this.occupy(joined);
                  return;
               }
            }

            int pivot = i + (stop - i) / 2;
            this.rebuild(lots, i, pivot, owners, holds, output);
            this.rebuild(lots, pivot, stop, owners, holds, output);
         }
      }

      private static int homeStyle(int variant) {
         return variant >= 12 && variant < 33 ? (variant < 15 ? 4 : (variant < 18 ? 5 : (variant < 21 ? 3 : (variant < 27 ? 1 : 2)))) : 0;
      }

      private static boolean tower(int k) {
         return k >= 6 && k < 12 || k >= 14 && k < 16 || k >= 18;
      }

      private static ZoneLayout.Shape specification(StreetZone.Request r, int k, int size, boolean estate, Random random) {
         if (k < 0) {
            CustomBuildings.Entry entry = CustomBuildings.get(k);
            return new ZoneLayout.Shape(random.nextInt(), entry.width(), entry.depth(), 1, 3.0);
         } else {
            int w;
            int d;
            int f;
            if (r.civic() != 0) {
               w = new int[]{0, 15, 23, 37}[size];
               d = new int[]{0, 16, 24, 36}[size];

               f = switch (r.civic()) {
                  case 1 -> size == 3 ? 5 : size + 1;
                  case 2, 4 -> size;
                  case 3 -> size == 3 ? 8 : 2 * size + 1;
                  default -> 1;
               };
            } else if (r.use() == StreetZone.Use.FARM) {
               int scale = r.size() == 0 ? 2 : size;
               w = new int[]{0, 19, 29, 47}[scale] + random.nextInt(2 * scale + 3);
               d = new int[]{0, 21, 32, 52}[scale] + random.nextInt(2 * scale + 5);
               f = 1;
            } else {
               ZoneLayout.Shape base = ZoneLayout.shape(r.use(), k, random);
               w = base.width;
               d = base.depth;
               f = base.floors;
               if (estate) {
                  w = new int[]{0, 36, 52, 72}[size];
                  d = new int[]{0, 38, 56, 76}[size];
               } else if (r.use() == StreetZone.Use.HOME && k >= 21 && k < 33) {
                  boolean jp = k < 27;
                  w = (jp ? 12 : 13) + random.nextInt(4);
                  d = (jp ? 13 : 14) + random.nextInt(4);
                  f = jp ? (k == 26 ? 1 : 2) : (k == 27 ? 2 : (k == 31 ? 3 : 2 + random.nextInt(2)));
               } else if (r.size() > 0) {
                  int span = new int[]{0, 13, 22, 34}[size];
                  w = span + random.nextInt(4);
                  d = span + random.nextInt(3);
                  if (r.use() == StreetZone.Use.MALL || r.use() == StreetZone.Use.FACTORY) {
                     w += 2;
                  }
               }

               if (r.use() == StreetZone.Use.OFFICE) {
                  f = tower(k) ? Math.min(12, 8 + size + random.nextInt(2)) : 2 + size + random.nextInt(2);
               }

               if (r.size() > 0 && r.use() == StreetZone.Use.APARTMENT) {
                  f = 2 + size * 2 + random.nextInt(3);
               }

               if (r.size() > 0 && r.use() == StreetZone.Use.MALL) {
                  f = 2 + size + random.nextInt(2);
               }
            }

            return new ZoneLayout.Shape(
               random.nextInt(), r.frontage() == 0 ? w : r.frontage(), r.depth() == 0 ? d : r.depth(), f, estate ? 6.0 : 3 + random.nextInt(2)
            );
         }
      }

      private boolean clear(BlockPos p, double station) {
         int x = p.getX();
         int z = p.getZ();
         return (station - this.start.length() > this.reach || inside(this.start, 1, x, z, x, z))
            && (this.end.length() - station > this.reach || inside(this.end, -1, x, z, x, z))
            && !this.street.contains(ZoneLayout.cell(p))
            && !this.taken.contains(ZoneLayout.cell(p));
      }

      private void footpaths(StreetZone.Lot base, List<StreetZone.Lot> options) {
         HashSet<BlockPos> cells = new HashSet<>(base.path());
         BlockPos entrance = base.door().relative(base.facing()).below();
         if (cells.contains(entrance)) {
            BlockPos end = base.path().get(base.path().size() - 1);
            HashMap<BlockPos, BlockPos> parent = new HashMap<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            parent.put(entrance, null);
            queue.add(entrance);

            while (!queue.isEmpty() && options.size() < 5) {
               BlockPos p = queue.remove();
               boolean landing = false;

               for (Direction dir : Plane.HORIZONTAL) {
                  BlockPos q = p.relative(dir);
                  if (this.street.contains(ZoneLayout.cell(q))) {
                     landing = true;
                  }

                  if (cells.contains(q) && !parent.containsKey(q)) {
                     parent.put(q, p);
                     queue.add(q);
                  }
               }

               if (landing && !(p.distSqr(end) > 4.01) && !p.equals(entrance)) {
                  ArrayList<BlockPos> walk = new ArrayList<>();

                  for (BlockPos qx = p; qx != null; qx = parent.get(qx)) {
                     walk.add(qx);
                  }

                  Collections.reverse(walk);
                  if (!walk.equals(base.path())) {
                     options.add(
                        new StreetZone.Lot(
                           base.use(),
                           base.variant(),
                           base.seed(),
                           base.width(),
                           base.depth(),
                           base.floors(),
                           base.door(),
                           base.facing(),
                           walk,
                           base.station(),
                           base.side(),
                           base.angle(),
                           List.of()
                        )
                     );
                  }
               }
            }
         }
      }

      private StreetZone.Lot move(StreetZone.Lot base, double station, int back, int w, int d, Set<Cell> seen) {
         Station st = this.ribbon.station(station);
         int side = base.side();
         Point3 curb = this.ribbon.band(st, this.offset - side * 0.001).at(this.offset);
         Point3 prior = this.ribbon.band(this.ribbon.station(base.station()), this.offset - side * 0.001).at(this.offset);
         double norm = Math.hypot(st.rightX(), st.rightZ());
         double nx = side * st.rightX() / norm;
         double nz = side * st.rightZ() / norm;
         BlockPos origin = base.estate() == null ? base.door() : base.estate().gate();
         BlockPos door = BlockPos.containing(
            origin.getX() + 0.5 + curb.x() - prior.x() + nx * back,
            Math.ceil(curb.y() + this.rise - 0.500001),
            origin.getZ() + 0.5 + curb.z() - prior.z() + nz * back
         );
         if (seen.add(ZoneLayout.cell(door)) && this.clear(door, station)) {
            Direction face = base.facing();
            if (base.estate() == null) {
               StreetZone.Lot lot = new StreetZone.Lot(
                  base.use(), base.variant(), base.seed(), w, d, base.floors(), door, face, List.of(), station, side, base.angle(), List.of()
               );
               List<BlockPos> floor = lot.footprint();

               for (BlockPos p : floor) {
                  if (!this.clear(p, station)) {
                     return null;
                  }
               }

               List<BlockPos> path = this.apron(door, face, curb, nx, nz, (Set<BlockPos>)(base.angle() == 0 ? Set.of() : new HashSet<>(floor)), 6 + back);
               if (ZoneFarm.isFarm(lot)) {
                  path = this.yard(lot, floor, path);
               }

               if (path.isEmpty()) {
                  return null;
               } else {
                  for (BlockPos px : path) {
                     if (!this.clear(px, station)) {
                        return null;
                     }
                  }

                  StreetZone.Lot moved = new StreetZone.Lot(
                     base.use(), base.variant(), base.seed(), w, d, base.floors(), door, face, path, station, side, base.angle(), List.of()
                  );
                  if (base.wings().isEmpty()) {
                     return moved;
                  } else {
                     StreetZone.Lot campus = ZoneCampus.extend(moved, pxx -> this.clear(pxx, station));
                     return campus.wings().size() == base.wings().size() ? campus.withApproach(path.size()) : null;
                  }
               }
            } else {
               StreetZone.Lot anchor = new StreetZone.Lot(
                  base.use(), base.variant(), base.seed(), w, d, base.floors(), door, face, List.of(base.path().get(base.path().size() - 1)), station, side
               );
               StreetZone.Lot estate = ZoneEstate.plan(anchor, w, d, pxx -> this.clear(pxx, station), this.street, this.presets);
               return estate != null && this.connects(estate) ? estate : null;
            }
         } else {
            return null;
         }
      }

      StreetZone.Lot fit(StreetZone.Use use, int side, int variant, ZoneLayout.Shape shape, Station st, int w, int d, boolean estate) {
         Point3 curb = this.ribbon.band(st, this.offset - side * 0.001).at(this.offset);
         double norm = Math.hypot(st.rightX(), st.rightZ());
         double nx = side * st.rightX() / norm;
         double nz = side * st.rightZ() / norm;
         Direction face = Math.abs(nx) > Math.abs(nz) ? (nx > 0.0 ? Direction.WEST : Direction.EAST) : (nz > 0.0 ? Direction.NORTH : Direction.SOUTH);
         int fx = face.getStepX();
         int fz = face.getStepZ();
         int angle = (int)Math.round(100.0 * Math.toDegrees(Math.atan2(-fz * nx + fx * nz, -fx * nx - fz * nz)));
         if (variant < 0 || estate || Math.abs(angle) < 850 && w <= 24 && use != StreetZone.Use.FARM || w < 11 || d < 11) {
            angle = 0;
         }

         double back = shape.setback + (angle == 0 ? (w / 2 + 0.5) * Math.min(Math.abs(nx), Math.abs(nz)) : 0.0);
         BlockPos door = BlockPos.containing(curb.x() + back * nx, Math.ceil(curb.y() + this.rise - 0.500001), curb.z() + back * nz);
         if (this.clear(door, st.length()) && this.clear(door.relative(face).below(), st.length())) {
            StreetZone.Lot lot = new StreetZone.Lot(use, variant, shape.seed, w, d, shape.floors, door, face, List.of(), st.length(), side, angle, List.of());
            List<BlockPos> floor = lot.footprint();

            for (BlockPos p : floor) {
               if (!this.clear(p, st.length())) {
                  return null;
               }
            }

            List<BlockPos> path = this.apron(door, face, curb, nx, nz, (Set<BlockPos>)(angle == 0 ? Set.of() : new HashSet<>(floor)), 6);
            if (ZoneFarm.isFarm(lot)) {
               path = this.yard(lot, floor, path);
            }

            if (path.isEmpty()) {
               return null;
            } else {
               for (BlockPos px : path) {
                  if (!this.clear(px, st.length())) {
                     return null;
                  }
               }

               return new StreetZone.Lot(use, variant, shape.seed, w, d, shape.floors, door, face, path, st.length(), side, angle, List.of());
            }
         } else {
            return null;
         }
      }

      private List<BlockPos> yard(StreetZone.Lot lot, List<BlockPos> floor, List<BlockPos> path) {
         if (path.isEmpty()) {
            return path;
         } else {
            HashSet<BlockPos> shell = new HashSet<>(floor);
            HashSet<BlockPos> house = new HashSet<>(ZoneFarm.house(lot).footprint());
            HashSet<BlockPos> rim = new HashSet<>();

            for (BlockPos p : house) {
               for (int dx = -1; dx <= 1; dx++) {
                  for (int dz = -1; dz <= 1; dz++) {
                     BlockPos q = p.offset(dx, 0, dz);
                     if (!shell.contains(q) && this.clear(q, lot.station())) {
                        rim.add(q);
                     }
                  }
               }
            }

            ArrayDeque<BlockPos> queue = new ArrayDeque<>(path);
            LinkedHashSet<BlockPos> walk = new LinkedHashSet<>(path);
            boolean connected = false;

            while (!queue.isEmpty()) {
               BlockPos p = queue.remove();

               for (Direction dir : Plane.HORIZONTAL) {
                  BlockPos q = p.relative(dir);
                  if (shell.contains(q) && !house.contains(q)) {
                     connected = true;
                  }

                  if (rim.contains(q) && walk.add(q)) {
                     queue.add(q);
                  }
               }
            }

            if (!connected) {
               return List.of();
            } else {
               BlockPos curb = path.get(path.size() - 1);
               walk.remove(curb);
               walk.add(curb);
               return List.copyOf(walk);
            }
         }
      }

      private static boolean inside(Station end, int sign, int x0, int z0, int x1, int z1) {
         double dx = sign * end.rightZ();
         double dz = -sign * end.rightX();
         return dx * ((dx > 0.0 ? x0 : x1 + 1) - end.center().x()) + dz * ((dz > 0.0 ? z0 : z1 + 1) - end.center().z()) >= -1.0E-6;
      }

      private List<BlockPos> apron(BlockPos door, Direction face, Point3 curb, double nx, double nz, Set<BlockPos> floor, int extent) {
         ArrayList<BlockPos> tiles = new ArrayList<>();
         HashSet<Cell> seen = new HashSet<>();
         ArrayDeque<BlockPos> queue = new ArrayDeque<>();
         queue.add(door.relative(face).below());
         int landing = -1;
         double best = Double.POSITIVE_INFINITY;

         while (!queue.isEmpty()) {
            BlockPos p = queue.remove();
            Cell cell = ZoneLayout.cell(p);
            if (seen.add(cell) && !this.taken.contains(cell) && !this.street.contains(cell) && !floor.contains(p)) {
               int ahead = (p.getX() - door.getX()) * face.getStepX() + (p.getZ() - door.getZ()) * face.getStepZ();
               if (ahead >= 1 || !floor.isEmpty()) {
                  double dx = p.getX() + 0.5 - curb.x();
                  double dz = p.getZ() + 0.5 - curb.z();
                  double run = dx * nx + dz * nz;
                  double across = Math.abs(dx * nz - dz * nx);
                  if (!(run < 0.0)
                     && (!(run > extent) || floor.isEmpty())
                     && !(across > (floor.isEmpty() ? Math.max(1.65, 4.0 - run) : Math.max(2.5, 4.5 - run * 0.55)))) {
                     tiles.add(p);

                     for (Direction dir : Plane.HORIZONTAL) {
                        BlockPos q = p.relative(dir);
                        if (tiles.size() > 1 && this.street.contains(ZoneLayout.cell(q)) && run < 2.2 && across < best) {
                           landing = tiles.size() - 1;
                           best = across;
                        }

                        queue.add(q);
                     }
                  }
               }
            }
         }

         if (landing < 0) {
            return List.of();
         } else {
            Collections.swap(tiles, landing, tiles.size() - 1);
            return List.copyOf(tiles);
         }
      }
   }
}
