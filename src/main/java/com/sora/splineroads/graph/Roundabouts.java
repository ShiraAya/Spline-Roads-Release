package com.sora.splineroads.graph;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Roundabouts {
   public static final int MIN_RADIUS = 10;
   public static final int MAX_RADIUS = 96;
   public static final String RADIUS_HELP = "请输入 " + MIN_RADIUS + "–" + MAX_RADIUS + " 米的中心线半径";

   public static boolean validRadius(double radius) {
      return Double.isFinite(radius) && radius >= MIN_RADIUS && radius <= MAX_RADIUS;
   }

   public static List<RoadGraph.Segment> create(
      UUID owner, Point3 center, double radius, int lanes, boolean leftTraffic, boolean outerRail, RoadGraph.Structure structure, double clearance
   ) {
      return create(owner, center, radius, lanes, leftTraffic, outerRail, structure, clearance, false);
   }

   public static List<RoadGraph.Segment> create(
      UUID owner, Point3 center, double radius, int lanes, boolean leftTraffic, boolean outerRail, RoadGraph.Structure structure, double clearance, boolean planted
   ) {
      if (validRadius(radius) && lanes >= 1 && lanes <= 2) {
         return assemble(owner, UUID.randomUUID(), center, radius, lanes, 4.0, leftTraffic, outerRail, structure, clearance, planted);
      } else {
         throw new IllegalArgumentException(RADIUS_HELP + "，支持单、双车道");
      }
   }

   public static List<RoadGraph.Segment> fromLegacy(
      UUID owner, UUID assembly, Point3 center, double island, int lanes, double width, boolean leftTraffic, boolean outerRail
   ) {
      if (Double.isFinite(island)
         && Double.isFinite(width)
         && !(island < 6.0)
         && !(island > 48.0)
         && lanes >= 1
         && lanes <= 3
         && !(width < 2.0)
         && !(width > 6.0)) {
         return assemble(owner, assembly, center, island + lanes * width / 2.0, lanes, width, leftTraffic, outerRail, RoadGraph.Structure.GROUND, 5.0, true);
      } else {
         throw new IllegalArgumentException("旧环岛尺寸超出 SR 2.2 的范围");
      }
   }

   private static UUID part(UUID group, String key, int index) {
      return UUID.nameUUIDFromBytes((group + "/" + key + "/" + index).getBytes(StandardCharsets.UTF_8));
   }

   private static List<RoadGraph.Segment> assemble(
      UUID owner,
      UUID alignment,
      Point3 center,
      double radius,
      int lanes,
      double width,
      boolean leftTraffic,
      boolean outerRail,
      RoadGraph.Structure structure,
      double clearance,
      boolean planted
   ) {
      int sign = leftTraffic ? 1 : -1;
      ArrayList<RoadGraph.Node> nodes = new ArrayList<>();
      ArrayList<CrossSection.Band> bands = new ArrayList<>();

      for (int i = 0; i < lanes; i++) {
         bands.add(StandardSections.band("ring_lane_" + i, CrossSection.Kind.MOTOR, CrossSection.Flow.FORWARD, width));
      }

      CrossSection profile = new CrossSection(
         "roundabout_" + (leftTraffic ? "left" : "right") + (planted ? "" : "_guard") + (outerRail ? "_rail" : ""), 1, bands, false, Map.of(), CrossSection.RoadClass.ORDINARY
      );
      double step = sign * Math.PI / 4.0;
      double handle = radius * 4.0 * Math.tan(Math.PI / 16) / 3.0;

      for (int i = 0; i < 8; i++) {
         double angle = (-Math.PI / 2) + i * step;
         nodes.add(
            new RoadGraph.Node(
               part(alignment, "node", i),
               new Point3(center.x() + radius * Math.cos(angle), center.y(), center.z() + radius * Math.sin(angle)),
               Map.of(),
               null,
               TrafficSignals.NONE,
               true
            )
         );
      }

      ArrayList<RoadGraph.Segment> parts = new ArrayList<>();

      for (int i = 0; i < 8; i++) {
         RoadGraph.Node a = nodes.get(i);
         RoadGraph.Node b = nodes.get((i + 1) % 8);
         double t = (-Math.PI / 2) + i * step;
         Point3 out = RoadFixtures.offset(a.position(), -sign * Math.sin(t) * handle, 0.0, sign * Math.cos(t) * handle);
         Point3 in = RoadFixtures.offset(b.position(), sign * Math.sin(t + step) * handle, 0.0, -sign * Math.cos(t + step) * handle);
         RoadGraph.Edge e = new RoadGraph.Edge(part(alignment, "edge", i), owner, a.id(), b.id(), out, in, profile, clearance, structure)
            .withAlignment(alignment)
            .withPaintPhase(i * Math.abs(step) * radius);
         parts.add(new RoadGraph.Segment(a, b, e));
      }

      return List.copyOf(parts);
   }

   public static Point3 center(List<RoadGraph.Segment> roads) {
      if (roads.size() >= 8 && !roads.stream().anyMatch(s -> !ring(s.edge().profile()))) {
         HashMap<UUID, UUID> next = new HashMap<>();
         DoubleSummaryStatistics xs = new DoubleSummaryStatistics();
         DoubleSummaryStatistics zs = new DoubleSummaryStatistics();

         for (RoadGraph.Segment road : roads) {
            if (next.put(road.start().id(), road.end().id()) != null) {
               throw new IllegalArgumentException("环道存在岔路");
            }

            Point3 point = road.start().position();
            xs.accept(point.x());
            zs.accept(point.z());
         }

         RoadGraph.Node first = roads.get(0).start();
         UUID cursor = first.id();

         do {
            cursor = next.remove(cursor);
         } while (cursor != null && !cursor.equals(first.id()));

         if (cursor != null && next.isEmpty()) {
            return new Point3((xs.getMin() + xs.getMax()) * 0.5, first.position().y(), (zs.getMin() + zs.getMax()) * 0.5);
         } else {
            throw new IllegalArgumentException("请选择完整的闭合环道");
         }
      } else {
         throw new IllegalArgumentException("请选择完整的环道");
      }
   }

   public static List<RoadGraph.Segment> refit(List<RoadGraph.Segment> before, double radius, int lanes, boolean rail) {
      return refit(before, radius, lanes, rail, !before.isEmpty() && planted(before.get(0).edge().profile()));
   }

   public static List<RoadGraph.Segment> refit(List<RoadGraph.Segment> before, double radius, int lanes, boolean rail, boolean planted) {
      Point3 center = center(before);
      double oldRadius = radius(before, center);
      if (oldRadius < 1.0) {
         throw new IllegalArgumentException("无法确定环岛半径");
      } else {
         RoadGraph.Edge first = before.get(0).edge();
         CrossSection profile = create(first.owner(), center, radius, lanes, left(first.profile()), rail, first.structure(), first.clearance(), planted)
            .get(0)
            .edge()
            .profile();
         double factor = radius / oldRadius;
         ArrayList<RoadGraph.Segment> result = new ArrayList<>();

         for (RoadGraph.Segment road : before) {
            RoadGraph.Edge e = road.edge();
            if (!e.alignment().equals(first.alignment())) {
               throw new IllegalArgumentException("请选择同一环岛的路段");
            }

            RoadGraph.Node a = ringNode(road.start(), center, factor);
            RoadGraph.Node b = ringNode(road.end(), center, factor);
            Point3 out = scalePlan(e.out(), center, factor);
            Point3 in = scalePlan(e.in(), center, factor);
            List<CrossSection.Band> bands = profile.bands()
               .stream()
               .map(band -> e.profile().bands().stream().filter(old -> old.id().equals(band.id())).findFirst().orElse(band))
               .toList();
            // Preserve auxiliary bands and their taper IDs when editing the island finish.
            if (lanes == circulatingLanes(e.profile())) bands = e.profile().bands();
            CrossSection nextProfile = new CrossSection(
               profile.id(),
               e.profile().version(),
               bands,
               e.profile().dashedCenter(),
               e.profile().markings(),
               profile.roadClass(),
               e.profile().medianConversion(),
               e.profile().lighting(),
               e.profile().bridge(),
               e.profile().speedLimit()
            );
            List<Gantries.Gantry> fixtures = e.gantries().stream().map(g -> g.translate(scalePlan(g.anchor(), center, factor).sub(g.anchor()), false)).toList();
            RoadGraph.Edge edge = new RoadGraph.Edge(
                  e.id(),
                  e.owner(),
                  a.id(),
                  b.id(),
                  out,
                  in,
                  nextProfile,
                  e.clearance(),
                  e.structure(),
                  e.rail(),
                  e.leftBoundary(),
                  e.rightBoundary(),
                  e.terrainWork(),
                  e.startPort(),
                  e.endPort(),
                  e.paintPhase() * factor,
                  fixtures
               )
               .withAlignment(e.alignment())
               .withRampOptions(e.rampOptions())
               .withFreeRamp(e.freeRamp());
            if (!e.tapers().isEmpty()) {
               List<String> laneIds = bands.stream().map(CrossSection.Band::id).toList();
               RoadRibbon oldPath = road.ribbon();
               RoadRibbon newPath = RoadRibbon.of(new RoadCurve(a.position(), out, in, b.position()), a.curveCut(), b.curveCut());
               ArrayList<LaneTapers.Span> tapers = new ArrayList<>();

               for (LaneTapers.Span span : e.tapers()) {
                  if (!laneIds.contains(span.lane())
                     || !"__sr_closed_edge__".equals(span.receiver()) && !"__sr_shoulder_edge__".equals(span.receiver()) && !laneIds.contains(span.receiver())) {
                     throw new IllegalArgumentException("减少车道会删除现有合流的起点或接收车道，请先移除该合流");
                  }

                  double from = Gantries.project(newPath, scalePlan(oldPath.station(span.from()).center(), center, factor));
                  double to = Gantries.project(newPath, scalePlan(oldPath.station(span.to()).center(), center, factor));
                  tapers.add(
                     new LaneTapers.Span(
                        span.id(),
                        span.lane(),
                        span.receiver(),
                        from,
                        to,
                        span.begin(),
                        span.end(),
                        span.closedAt(),
                        span.reopenAt(),
                        span.painted(),
                        span.outerBegin(),
                        span.outerEnd()
                     )
                  );
               }

               edge = edge.withTapers(tapers);
            }

            result.add(new RoadGraph.Segment(a, b, edge));
         }

         return List.copyOf(result);
      }
   }

   public static double radius(List<RoadGraph.Segment> roads, Point3 center) {
      return roads.stream().mapToDouble(s -> s.start().position().x() - center.x()).max().orElseThrow();
   }

   private static Point3 scalePlan(Point3 p, Point3 center, double factor) {
      return new Point3(center.x() + (p.x() - center.x()) * factor, p.y(), center.z() + (p.z() - center.z()) * factor);
   }

   private static RoadGraph.Node ringNode(RoadGraph.Node n, Point3 center, double factor) {
      return new RoadGraph.Node(
         n.id(), scalePlan(n.position(), center, factor), n.rules(), n.socket(), n.signals(), n.curveCut(), n.oneSide(), n.mainPort(), n.furniture()
      );
   }

   public static int circulatingLanes(CrossSection profile) {
      return (int) profile.bands().stream().filter(b -> b.id().startsWith("ring_lane_")).count();
   }

   public static boolean ring(CrossSection profile) {
      if (!profile.id().startsWith("roundabout_")) return false;
      // A taper splits the ring into work sections. Some have extra lanes
      // or divider buffers, but still own the same circulating pavement.
      boolean circulating = false;
      for (var band : profile.bands()) {
         String id = band.id();
         if (id.startsWith("ring_lane_")) circulating = true;
         else if (!id.startsWith(RampSections.ADDED_PREFIX) && !id.startsWith(RampSections.SIDE_BUFFER_PREFIX)) return false;
      }
      return circulating;
   }

   public static boolean left(CrossSection profile) {
      return profile.id().startsWith("roundabout_left");
   }

   // Old profiles only carried the outer rail flag and always had a green centre.
   // Keep that encoding for planted islands, including those loaded from 2.2.
   public static boolean planted(CrossSection profile) {
      return ring(profile) && !profile.id().contains("_guard");
   }

   // The normals of a split *cubic* do not meet at the original circle
   // centre. Invert the two tangent directions on the original unit octant,
   // then use the chord to recover its scale and translation. This works on
   // old saves too, without storing extra nodes or depending on loaded peers.
   private static double parameter(RoadCurve unit, Point3 tangent, int sign) {
      double lo = 0, hi = 1;
      for (int i = 0; i < 44; i++) {
         double t = (lo + hi) / 2;
         Point3 u = unit.tangent(t);
         if (sign * (u.x() * tangent.z() - u.z() * tangent.x()) > 0) lo = t;
         else hi = t;
      }
      return (lo + hi) * 0.5;
   }

   private static Point3 originalCenter(RoadCurve arc, int sign) {
      double step = Math.PI / 4;
      Point3 middle = arc.tangent(.5);
      double angle = Math.atan2(middle.z(), middle.x()) - sign * Math.PI / 2;
      double from = Math.floor(angle / step) * step + (sign < 0 ? step : 0);
      double to = from + sign * step;
      Point3 p = new Point3(Math.cos(from), 0, Math.sin(from));
      Point3 q = new Point3(Math.cos(to), 0, Math.sin(to));
      double handle = sign * 4 * Math.tan(step / 4) / 3;
      RoadCurve unit = new RoadCurve(p, p.add(new Point3(-p.z(), 0, p.x()).mul(handle)),
         q.sub(new Point3(-q.z(), 0, q.x()).mul(handle)), q);
      double t0 = parameter(unit, arc.tangent(0), sign), t1 = parameter(unit, arc.tangent(1), sign);
      if (t1 - t0 < 1e-6) return null;
      Point3 u = unit.at(t0), v = unit.at(t1);
      double scale = arc.start().distance(arc.end()) / u.distance(v);
      if (!(scale > 0 && scale <= MAX_RADIUS + .5)) return null;
      Point3 center = arc.start().sub(u.mul(scale));
      // Fall back to normals for nonstandard or transformed legacy arcs.
      if (center.add(v.mul(scale)).distance(arc.end()) > 1e-6 ||
          center.add(unit.at((t0 + t1) * .5).mul(scale)).distance(arc.at(.5)) > 1e-6) return null;
      return new Point3(Math.rint(center.x() * 1e6) / 1e6, center.y(), Math.rint(center.z() * 1e6) / 1e6);
   }

   /** Return the common apex even when an arm splits an octant. */
   public static Point3 apex(RoadGraph.Segment road) {
      if (!ring(road.edge().profile())) return null;
      Point3 a = road.start().position(), b = road.end().position();
      Point3 original = originalCenter(road.curve(), left(road.edge().profile()) ? 1 : -1);
      if (original != null) return original;
      Point3 ta = road.curve().tangent(0.0), tb = road.curve().tangent(1.0);
      double ax = -ta.z(), az = ta.x(), bx = -tb.z(), bz = tb.x();
      double det = ax * bz - az * bx;
      if (Math.abs(det) < 1.0E-8) return null;
      double k = ((b.x() - a.x()) * bz - (b.z() - a.z()) * bx) / det;
      Point3 center = new Point3(a.x() + ax * k, a.y(), a.z() + az * k);
      double r = center.distance(a);
      return r <= MAX_RADIUS + 0.5 && Math.abs(r - center.distance(b)) <= 0.3 ? center : null;
   }

   public static void includeIslandCells(RoadGraph.Segment road, RoadRibbon path, java.util.Set<Footprint.Cell> cells) {
      // A planted sector's fixture triangles already contribute their cells.
      if (!ring(road.edge().profile()) || planted(road.edge().profile())) return;
      Point3 center = apex(road);
      if (center == null) return;
      var stations = path.stations();
      for (int i = 1; i < stations.size(); i++) {
         Footprint.visit(new Footprint.Triangle(stations.get(i - 1).center(), stations.get(i).center(), center), cells, 16384);
      }
   }

   private static void innerRail(List<RoadFixtures.Part> parts, RoadRibbon path, double inset) {
      var stations = path.stations();
      // Adjacent segments share a radial end plane. An ordinary rectangular
      // beam would extend its outside corners beyond that plane at each seam.
      // Use the road frame there and keep posts in the middle of their spans.
      for (int i = 1; i < stations.size(); i++) {
         RoadRibbon.Station start = stations.get(i - 1), end = stations.get(i);
         Point3 a = start.at(inset), b = end.at(inset);
         Point3 rightA = start.at(inset + 1).sub(a);
         Point3 rightB = end.at(inset + 1).sub(b);
         if (a.distance(b) < 1.0E-6) continue;
         for (double y : new double[]{0.36, 0.83}) {
            Point3 rise = new Point3(0, y, 0);
            parts.add(new RoadFixtures.Part(a.add(rise), b.add(rise), 0.14, 0.16, -4668990, true, true,
               rightA, rightB, RoadFixtures.Surface.METAL));
         }
      }
      int count = Math.max(1, (int)Math.ceil(path.length() / 2.5));
      for (int i = 0; i < count; i++) {
         Point3 p = path.station((i + 0.5) * path.length() / count).at(inset);
         parts.add(new RoadFixtures.Part(p, p, 0.17, 1.05, -4668990, true, true).withSurface(RoadFixtures.Surface.METAL));
      }
   }

   public static void island(List<RoadFixtures.Part> parts, RoadGraph.Segment road, RoadRibbon path) {
      CrossSection profile = road.edge().profile();
      Point3 center = apex(road);
      if (center == null) return;
      if (!planted(profile)) {
         innerRail(parts, path, (left(profile) ? 1 : -1) * (profile.width() / 2.0 + 0.25));
         return;
      }
      double inner = (left(profile) ? 1 : -1) * profile.width() / 2.0;
      List<RoadRibbon.Station> stations = path.stations();
      Point3 zero = new Point3(0.0, 0.0, 0.0);

      for (int i = 1; i < stations.size(); i++) {
         RoadRibbon.Station start = stations.get(i - 1);
         RoadRibbon.Station end = stations.get(i);
         double sign = left(profile) ? 1.0 : -1.0;
         double curb = 0.2;
         Point3 outerA = start.at(inner);
         Point3 outerB = end.at(inner);
         Point3 p = start.at(inner + sign * curb);
         Point3 q = end.at(inner + sign * curb);
         double width = p.distance(q);
         if (!(width < 1.0E-6)) {
            parts.add(
               new RoadFixtures.Part(
                  outerA.mix(p, 0.5),
                  outerB.mix(q, 0.5),
                  curb,
                  0.35,
                  -4078658,
                  true,
                  true,
                  p.sub(outerA).mul(sign / curb),
                  q.sub(outerB).mul(sign / curb),
                  RoadFixtures.Surface.CONCRETE
               )
            );
            Point3 mid = p.mix(q, 0.5);
            Point3 frame = p.sub(q).mul(sign / width);
            parts.add(new RoadFixtures.Part(mid, center, width, 0.35, -3492448, true, true, frame, zero, RoadFixtures.Surface.SOIL));
            Point3 rise = new Point3(0.0, 0.35, 0.0);
            parts.add(
               new RoadFixtures.Part(mid.add(rise), center.add(rise), width, 0.4, -8344745, true, true, frame, zero, RoadFixtures.Surface.LEAVES)
            );
         }
      }
   }

   private Roundabouts() {
   }
}
