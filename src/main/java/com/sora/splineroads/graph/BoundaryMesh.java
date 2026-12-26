package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

public final class BoundaryMesh {
   public static List<BoundaryMesh.Face> generate(
      RoadRibbon ribbon,
      double width,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      BoundaryMesh.Terrain terrain,
      List<RoadEnvelope.Deck> neighbors
   ) {
      return generate(ribbon, width, structure, left, right, terrain, neighbors, 0.0, 0.0);
   }

   public static List<BoundaryMesh.Face> generate(
      RoadRibbon ribbon,
      double width,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      BoundaryMesh.Terrain terrain,
      List<RoadEnvelope.Deck> neighbors,
      double leftLift,
      double rightLift
   ) {
      return generate(ribbon, width, structure, left, right, terrain, neighbors, leftLift, rightLift, RoadCut.Layout.NONE);
   }

   public static List<BoundaryMesh.Face> generate(
      RoadRibbon ribbon,
      double width,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      BoundaryMesh.Terrain terrain,
      List<RoadEnvelope.Deck> neighbors,
      double leftLift,
      double rightLift,
      RoadCut.Layout lining
   ) {
      return generate(ribbon, width, structure, left, right, terrain, neighbors, leftLift, rightLift, lining, false, false);
   }

   public static List<BoundaryMesh.Face> generate(
      RoadRibbon ribbon,
      double width,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      BoundaryMesh.Terrain terrain,
      List<RoadEnvelope.Deck> neighbors,
      double leftLift,
      double rightLift,
      RoadCut.Layout lining,
      boolean leftWalk,
      boolean rightWalk
   ) {
      return generate(ribbon, width, structure, left, right, terrain, neighbors, leftLift, rightLift, lining, leftWalk, rightWalk, false);
   }

   public static List<BoundaryMesh.Face> generate(
      RoadRibbon ribbon,
      double width,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      BoundaryMesh.Terrain terrain,
      List<RoadEnvelope.Deck> neighbors,
      double leftLift,
      double rightLift,
      RoadCut.Layout lining,
      boolean leftWalk,
      boolean rightWalk,
      boolean capNeedsSkin
   ) {
      return generate(ribbon, width, structure, left, right, terrain, neighbors, leftLift, rightLift, lining,
         leftWalk, rightWalk, capNeedsSkin, leftLift > 0 ? "minecraft:smooth_stone" : "splineroads:road/asphalt",
         rightLift > 0 ? "minecraft:smooth_stone" : "splineroads:road/asphalt");
   }

   /** A non-road bore has an inset or independent shell and no road-edge seat. */
   public static List<Face> generate(RoadRibbon ribbon, double width, RoadGraph.Structure structure,
                                     Policy left, Policy right, Terrain terrain, List<RoadEnvelope.Deck> neighbors,
                                     double leftLift, double rightLift, RoadCut.Layout lining,
                                     boolean leftWalk, boolean rightWalk, boolean capNeedsSkin,
                                     String leftSeat, String rightSeat) {
      if (structure == RoadGraph.Structure.ELEVATED) {
         return List.of();
      } else {
         ArrayList<BoundaryMesh.Face> out = new ArrayList<>();
         BoundaryMesh.NeighborCells nearby = new BoundaryMesh.NeighborCells(neighbors);

         for (int side : new int[]{-1, 1}) {
            BoundaryMesh.Policy policy = side < 0 ? left : right;
            if (!policy.ranges().isEmpty() || policy.mode() != BoundaryMesh.Mode.PROTECT && policy.reach() != 0.0) {
               List<RoadRibbon.Station> stations = ribbon.stations();
               List<RoadCut.Span> spans = lining.spans();
               int spanIndex = 0;
               HashMap<Double, Double> closedHeights = new HashMap<>();
               HashMap<Double, Double> wallHeights = new HashMap<>();
               BoundaryMesh.End lastContour = null;
               String seat = side < 0 ? leftSeat : rightSeat;
               int lastWall = -1;
               RoadRibbon.Station wallA = null, wallB = null;
               Point3 edgeA = null, edgeB = null;

               for (int i = 1; i < stations.size(); i++) {
                  RoadRibbon.Station a = stations.get(i - 1);
                  RoadRibbon.Station b = stations.get(i);
                  double offset = side * width / 2.0;
                  double lift = side < 0 ? leftLift : rightLift;
                  double inside = side * (width / 2.0 - Math.min(0.001, width / 4.0));
                  Point3 low = ribbon.band(a, inside).at(offset);
                  Point3 high = ribbon.band(b, inside).at(offset);
                  Point3 from = new Point3(low.x(), low.y() + lift, low.z());
                  Point3 to = new Point3(high.x(), high.y() + lift, high.z());
                  int steps = Math.max(1, (int)Math.ceil(from.distance(to) * 2.0));
                  if (steps > 32768 || policy.reach() > 64.0 || policy.height() > 64.0) {
                     throw new IllegalArgumentException("边界采样超出资源预算");
                  }

                  boolean simple = spans.isEmpty() && policy.ranges().isEmpty();
                  TreeSet<Double> cuts = simple ? null : new TreeSet<>();
                  if (!simple) {
                     for (int j = 0; j <= steps; j++) {
                        cuts.add((double)j / steps);
                     }
                  }

                  while (spanIndex < spans.size() && spans.get(spanIndex).to() <= a.length()) {
                     spanIndex++;
                  }

                  for (int j = spanIndex; j < spans.size() && spans.get(j).from() < b.length(); j++) {
                     RoadCut.Span span = spans.get(j);
                     if (span.from() > a.length()) {
                        cuts.add((span.from() - a.length()) / (b.length() - a.length()));
                     }

                     if (span.to() < b.length()) {
                        cuts.add((span.to() - a.length()) / (b.length() - a.length()));
                     }
                  }

                  for (BoundaryMesh.Range range : policy.ranges()) {
                     for (double cut : new double[]{range.from(), range.to()}) {
                        if (cut > a.length() && cut < b.length()) {
                           cuts.add((cut - a.length()) / (b.length() - a.length()));
                        }
                     }
                  }

                  double previous = 0.0;
                  int seam = -1;
                  Iterator<Double> iterator = simple ? null : cuts.iterator();
                  BoundaryMesh.End shared = null;
                  boolean reuse = false;

                  for (int j = 1; simple ? j <= steps : iterator.hasNext(); j++) {
                     double f = simple ? (double)j / steps : iterator.next();
                     if (!(f <= previous)) {
                        double meter = a.length() + (b.length() - a.length()) * (f + previous) * 0.5;
                        BoundaryMesh.Policy local = policy.at(meter);
                        if (local.mode() != BoundaryMesh.Mode.PROTECT && local.reach() > 0.0) {
                           while (spanIndex < spans.size() && spans.get(spanIndex).to() <= meter) {
                              spanIndex++;
                           }

                           double wall = 0.0;
                           double verticalWall = 0.0;
                           boolean roof = false;
                           if (spanIndex < spans.size() && spans.get(spanIndex).from() <= meter) {
                              RoadCut.Span spanx = spans.get(spanIndex);
                              wall = side < 0 ? spanx.left() : spanx.right();
                              if (spanx.roof() && wall > 0.0) {
                                 roof = true;
                                 verticalWall = wallHeights.computeIfAbsent(spanx.clearance(), head -> RoadCut.closedWallHeight(structure, width / 2.0, head));
                                 boolean portal = RoadCut.portalSpan(spans, spanIndex, ribbon.length());
                                 wall = closedHeights.computeIfAbsent(
                                    portal ? -spanx.clearance() : spanx.clearance(),
                                    key -> RoadCut.outsideCrownHeight(structure, width / 2.0, spanx.clearance(), portal)
                                 );
                              }
                           } else if (!lining.resolved() && structure.tunnel()) {
                              roof = true;
                              verticalWall = wallHeights.computeIfAbsent(6.0, head -> RoadCut.closedWallHeight(structure, width / 2.0, head));
                              wall = closedHeights.computeIfAbsent(6.0, head -> RoadCut.outsideCrownHeight(structure, width / 2.0, head, false));
                           }

                           boolean curb = local.mode() == BoundaryMesh.Mode.AUTO && wall == 0.0 && (side < 0 ? leftWalk : rightWalk) && lift >= 0.0;
                           Point3 start = curb ? a.at(offset) : from;
                           Point3 finish = curb ? b.at(offset) : to;
                           if (local.mode() == BoundaryMesh.Mode.AUTO && wall > 0.0) {
                              double height = wall;
                              double vertical = verticalWall;
                              boolean covered = roof;
                              BoundaryMesh.Survey survey;
                              double lo = previous, hi = f;
                              if (seat != null && spanIndex < spans.size() && spans.get(spanIndex).from() <= meter) {
                                 // Surveyed walls are straight chords between metre marks.
                                 // The road ribbon uses different knots. Interpolating its
                                 // normals here leaves narrow wedges outside a curved wall.
                                 RoadCut.Span span = spans.get(spanIndex);
                                 if (lastWall != spanIndex) {
                                    boolean consecutive = wallB != null && wallB.length() == span.from();
                                    wallA = consecutive ? wallB : ribbon.station(span.from());
                                    edgeA = consecutive ? edgeB : wallA.at(offset);
                                    wallB = ribbon.station(span.to());
                                    edgeB = wallB.at(offset);
                                    lastWall = spanIndex;
                                 }
                                 var p = wallA;
                                 var q = wallB;
                                 var u = edgeA;
                                 var v = edgeB;
                                 survey = t -> endAt(p, q, u, v, t, side, local, terrain, height, covered, vertical);
                                 double delta = b.length() - a.length(), run = span.to() - span.from();
                                 lo = Math.max(0, (a.length() - span.from() + previous * delta) / run);
                                 hi = Math.min(1, (a.length() - span.from() + f * delta) / run);
                                 if (seam != spanIndex || !policy.ranges().isEmpty()) {
                                    seam = spanIndex;
                                    double begin = policy.ranges().isEmpty() ? Math.max(0, (a.length() - span.from()) / run) : lo;
                                    double end = policy.ranges().isEmpty() ? Math.min(1, (b.length() - span.from()) / run) : hi;
                                    wallSeat(out, side, nearby, from, to, a.length(), delta, u, v, span.from(), run,
                                       begin, end, seat);
                                 }
                              } else {
                                 survey = t -> endAt(a, b, start, finish, t, side, local, terrain, height, covered, vertical);
                              }
                              lastContour = contour(out, lo, hi, survey, side, nearby, roof ? null : terrain, Math.max(wall, local.height()), lastContour);
                              previous = f;
                              continue;
                           }

                           if (local.mode() != BoundaryMesh.Mode.AUTO) {
                              lastContour = null;
                           }

                           BoundaryMesh.End old = reuse ? shared : endAt(a, b, start, finish, previous, side, local, terrain, wall, roof, verticalWall);
                           BoundaryMesh.End next = endAt(a, b, start, finish, f, side, local, terrain, wall, roof, verticalWall);
                           shared = next;
                           reuse = simple;
                           double begin = previous;
                           double end = f;
                           boolean autoFill = structure == RoadGraph.Structure.AUTO && local.mode() == BoundaryMesh.Mode.AUTO && wall == 0.0;
                           if (autoFill && old == null != (next == null)) {
                              double yes = old != null ? previous : f;
                              double no = old != null ? f : previous;
                              BoundaryMesh.End contact = old != null ? old : next;

                              for (int step = 0; step < 16; step++) {
                                 double middle = (yes + no) / 2.0;
                                 BoundaryMesh.End probe = endAt(a, b, start, finish, middle, side, local, terrain, 0.0, false, 0.0);
                                 if (probe != null) {
                                    yes = middle;
                                    contact = probe;
                                 } else {
                                    no = middle;
                                 }
                              }

                              if (old == null) {
                                 begin = yes;
                                 old = contact;
                              } else {
                                 end = yes;
                                 next = contact;
                              }
                           }

                           if (old != null && next != null && end > begin + 1.0E-9) {
                              if (local.mode() == BoundaryMesh.Mode.EMBANKMENT && wall == 0.0) {
                                 Point3 aLayer = ballastBase(old);
                                 Point3 bLayer = ballastBase(next);
                                 emit(out, old.edge, next.edge, bLayer, "minecraft:gravel", side, nearby);
                                 emit(out, old.edge, bLayer, aLayer, "minecraft:gravel", side, nearby);
                                 emit(out, aLayer, bLayer, next.outside, "minecraft:coarse_dirt", side, nearby);
                                 emit(out, aLayer, next.outside, old.outside, "minecraft:coarse_dirt", side, nearby);
                                 if (i == 1 && previous == 0.0) {
                                    cap(out, old, a, -1, side, nearby);
                                 }

                                 if (i == stations.size() - 1 && f == 1.0) {
                                    cap(out, next, b, 1, side, nearby);
                                 }

                                 previous = f;
                                 continue;
                              }

                              int firstSkin = out.size();
                              BoundaryMesh.Terrain skinTerrain = local.mode() == BoundaryMesh.Mode.AUTO ? terrain : null;
                              double skinHeight = Math.max(wall, local.height());
                              if (local.mode() == BoundaryMesh.Mode.AUTO) {
                                 double startT = begin, finishT = end;
                                 BoundaryMesh.End startValue = old;
                                 BoundaryMesh.End finishValue = next;
                                 BoundaryMesh.Survey survey = t -> t == startT
                                    ? startValue
                                    : (t == finishT ? finishValue : endAt(a, b, start, finish, t, side, local, terrain, 0.0, false, 0.0));
                                 lastContour = contour(out, begin, end, survey, side, nearby, terrain, skinHeight, lastContour);
                              } else {
                                 emit(out, old.edge, next.edge, next.outside, old.material, side, nearby, skinTerrain, skinHeight);
                                 emit(out, old.edge, next.outside, old.outside, old.material, side, nearby, skinTerrain, skinHeight);
                              }

                              if (!old.apron.equals(old.outside) || !next.apron.equals(next.outside)) {
                                 double height = Math.max(wall, local.height());
                                 emit(out, old.outside, next.outside, next.apron, old.material, side, nearby, terrain, height);
                                 emit(out, old.outside, next.apron, old.apron, old.material, side, nearby, terrain, height);
                              }

                              if (autoFill && (!capNeedsSkin || out.size() > firstSkin)) {
                                 if (begin > previous + 1.0E-9 || i == 1 && previous == 0.0) {
                                    RoadRibbon.Station first = ribbon.station(a.length() + (b.length() - a.length()) * begin);
                                    if (begin > previous + 1.0E-9 || !continues(old, first, -1, side, local, terrain, nearby)) {
                                       cap(out, old, first, -1, side, nearby);
                                    }
                                 }

                                 if (end < f - 1.0E-9 || i == stations.size() - 1 && f == 1.0) {
                                    RoadRibbon.Station last = ribbon.station(a.length() + (b.length() - a.length()) * end);
                                    if (end < f - 1.0E-9 || !continues(next, last, 1, side, local, terrain, nearby)) {
                                       cap(out, next, last, 1, side, nearby);
                                    }
                                 }
                              }
                           } else {
                              lastContour = null;
                           }
                        } else {
                           lastContour = null;
                        }

                        previous = f;
                     }
                  }
               }
            }
         }

         return List.copyOf(out);
      }
   }

   /** Join only the positive gap between the inside of the measured wall and
    * the actual deck chord. Do not widen the wall into a lane or move a curb. */
   private static void wallSeat(List<Face> out, int side, NeighborCells nearby, Point3 a, Point3 b, double start, double length,
                                Point3 u, Point3 v, double offset, double run, double lo, double hi, String material) {
      double du = side * cross(a, b, u), dv = side * cross(a, b, v);
      if (Math.max(du, dv) <= 1e-9) return;
      if (du < 0) lo = Math.max(lo, du / (du - dv));
      if (dv < 0) hi = Math.min(hi, du / (du - dv));
      if (hi <= lo + 1e-9) return;
      Point3 p = a.mix(b, (offset - start + lo * run) / length);
      Point3 q = a.mix(b, (offset - start + hi * run) / length);
      Point3 m = u.mix(v, lo), n = u.mix(v, hi);
      m = new Point3(m.x(), p.y(), m.z());
      n = new Point3(n.x(), q.y(), n.z());
      emit(out, p, q, n, material, side, nearby);
      emit(out, p, n, m, material, side, nearby);
   }

   private static BoundaryMesh.End contour(
      List<BoundaryMesh.Face> out,
      double from,
      double to,
      BoundaryMesh.Survey survey,
      int side,
      BoundaryMesh.NeighborCells neighbors,
      BoundaryMesh.Terrain terrain,
      double searchHeight,
      BoundaryMesh.End previous
   ) {
      ArrayList<BoundaryMesh.Contour> runs = new ArrayList<>();
      double epsilon = Math.min(1.0E-7, (to - from) * 1.0E-4);
      trace(runs, from, to, survey.at(from + epsilon), survey.at(to - epsilon), survey, 0);

      for (BoundaryMesh.Contour run : runs) {
         if (run.start() != null && run.end() != null) {
            BoundaryMesh.End first = contactAt(run.start(), survey.at(run.from()));
            BoundaryMesh.End last = contactAt(run.end(), survey.at(run.to()));
            if (first != null && last != null) {
               if (previous != null && Math.hypot(previous.edge().x() - first.edge().x(), previous.edge().z() - first.edge().z()) < 1.0E-4) {
                  terraceSide(out, previous, first, side);
               }

               emit(out, first.edge(), last.edge(), last.outside(), first.material(), side, neighbors, terrain, searchHeight);
               emit(out, first.edge(), last.outside(), first.outside(), first.material(), side, neighbors, terrain, searchHeight);
               previous = last;
            } else {
               previous = null;
            }
         } else {
            previous = null;
         }
      }

      return previous;
   }

   private static boolean sameTop(BoundaryMesh.End a, BoundaryMesh.End b) {
      if (a != null && b != null) {
         boolean relative = outerFollowsRoad(a);
         if (relative == outerFollowsRoad(b) && a.material().equals(b.material())) {
            double one = a.outside().y() - (relative ? a.edge().y() : 0.0);
            double two = b.outside().y() - (relative ? b.edge().y() : 0.0);
            return Math.abs(one - two) < 1.0E-6;
         } else {
            return false;
         }
      } else {
         return a == b;
      }
   }

   private static boolean outerFollowsRoad(BoundaryMesh.End end) {
      return end.bank() != null && end.bank().outerFollowsRoad();
   }

   private static double outsideY(BoundaryMesh.End surface, double edgeY) {
      return surface.outside().y() + (outerFollowsRoad(surface) ? edgeY - surface.edge().y() : 0.0);
   }

   private static boolean sameContact(BoundaryMesh.End a, BoundaryMesh.End b) {
      if (!sameTop(a, b) || a == null) {
         return a == b;
      } else {
         return a.bank() != null && b.bank() != null
            ? a.bank().axis() == b.bank().axis() && Math.abs(a.bank().plane() - b.bank().plane()) < 1.0E-6
            : a.bank() == b.bank();
      }
   }

   private static void trace(
      List<BoundaryMesh.Contour> out, double from, double to, BoundaryMesh.End a, BoundaryMesh.End b, BoundaryMesh.Survey survey, int depth
   ) {
      double mid = (from + to) * 0.5;
      BoundaryMesh.End center = survey.at(mid);
      if (sameContact(a, b) && sameContact(a, center)) {
         append(out, new BoundaryMesh.Contour(from, to, a, b));
      } else if (depth < 14 && !(to - from < 1.0E-7)) {
         trace(out, from, mid, a, center, survey, depth + 1);
         trace(out, mid, to, center, b, survey, depth + 1);
      } else {
         append(out, new BoundaryMesh.Contour(from, mid, a, a));
         append(out, new BoundaryMesh.Contour(mid, to, b, b));
      }
   }

   private static void append(List<BoundaryMesh.Contour> out, BoundaryMesh.Contour next) {
      if (!out.isEmpty()) {
         BoundaryMesh.Contour last = out.get(out.size() - 1);
         if (sameContact(last.end(), next.start()) && sameContact(last.start(), next.end())) {
            out.set(out.size() - 1, new BoundaryMesh.Contour(last.from(), next.to(), last.start(), next.end()));
            return;
         }
      }

      out.add(next);
   }

   private static BoundaryMesh.End contactAt(BoundaryMesh.End surface, BoundaryMesh.End exact) {
      if (surface == null) {
         return null;
      } else if (exact == null) {
         return surface;
      } else if (sameContact(surface, exact)) {
         return exact;
      } else {
         if (surface.bank() != null && exact.bank() != null && surface.bank().axis() != 0) {
            BoundaryMesh.Bank bank = surface.bank();
            BoundaryMesh.Bank direction = exact.bank();
            Point3 edge = new Point3(exact.edge().x(), bank.followRoad() ? exact.edge().y() : surface.edge().y(), exact.edge().z());
            double component = bank.axis() == 1 ? direction.nx() : direction.nz();
            if (Math.abs(component) > 1.0E-10) {
               double distance = Math.max(0.0, (bank.plane() - (bank.axis() == 1 ? edge.x() : edge.z())) / component);
               Point3 outside = new Point3(edge.x() + distance * direction.nx(), outsideY(surface, edge.y()), edge.z() + distance * direction.nz());
               return new BoundaryMesh.End(
                  edge,
                  outside,
                  outside,
                  surface.material(),
                  new BoundaryMesh.Bank(direction.nx(), direction.nz(), bank.axis(), bank.plane(), bank.followRoad(), bank.outerFollowsRoad())
               );
            }
         }

         Point3 edge = new Point3(exact.edge().x(), outerFollowsRoad(surface) ? exact.edge().y() : surface.edge().y(), exact.edge().z());
         double dx = exact.outside().x() - exact.edge().x();
         double dz = exact.outside().z() - exact.edge().z();
         double distance = Math.hypot(surface.outside().x() - surface.edge().x(), surface.outside().z() - surface.edge().z());
         double length = Math.hypot(dx, dz);
         if (length < 1.0E-9) {
            dx = surface.outside().x() - surface.edge().x();
            dz = surface.outside().z() - surface.edge().z();
            length = Math.hypot(dx, dz);
         }

         Point3 outside = length < 1.0E-9
            ? new Point3(edge.x(), outsideY(surface, edge.y()), edge.z())
            : new Point3(edge.x() + dx / length * distance, outsideY(surface, edge.y()), edge.z() + dz / length * distance);
         return new BoundaryMesh.End(edge, outside, outside, surface.material(), outerFollowsRoad(surface) ? surface.bank() : null);
      }
   }

   private static void terraceSide(List<BoundaryMesh.Face> out, BoundaryMesh.End a, BoundaryMesh.End b, int side) {
      String material = a.outside().y() > b.outside().y() ? a.material() : b.material();
      if (material.equals("minecraft:grass_block") || material.equals("minecraft:podzol") || material.equals("minecraft:mycelium")) {
         material = "minecraft:dirt";
      }

      boolean endCap = a.bank() == null || !a.bank().followRoad();
      sideTriangle(out, a.edge(), a.outside(), b.outside(), material, side, endCap);
      sideTriangle(out, a.edge(), b.outside(), b.edge(), material, side, endCap);
   }

   private static void sideTriangle(List<BoundaryMesh.Face> out, Point3 a, Point3 b, Point3 c, String material, int side, boolean endCap) {
      double ux = b.x() - a.x();
      double uy = b.y() - a.y();
      double uz = b.z() - a.z();
      double vx = c.x() - a.x();
      double vy = c.y() - a.y();
      double vz = c.z() - a.z();
      if (!(Math.pow(uy * vz - uz * vy, 2.0) + Math.pow(uz * vx - ux * vz, 2.0) + Math.pow(ux * vy - uy * vx, 2.0) < 1.0E-12)) {
         out.add(new BoundaryMesh.Face(a, b, c, (int)Math.floor(a.x()), (int)Math.floor(a.z()), material, side, endCap));
      }
   }

   private static BoundaryMesh.End endAt(
      RoadRibbon.Station a,
      RoadRibbon.Station b,
      Point3 from,
      Point3 to,
      double f,
      int side,
      BoundaryMesh.Policy policy,
      BoundaryMesh.Terrain terrain,
      double wall,
      boolean roof,
      double verticalWall
   ) {
      double nx = side * ((1.0 - f) * a.rightX() + f * b.rightX());
      double nz = side * ((1.0 - f) * a.rightZ() + f * b.rightZ());
      double len = Math.hypot(nx, nz);
      if (len < 1.0E-9) {
         return null;
      } else {
         Point3 edge = from.mix(to, f);
         if (wall > 0.0) {
            edge = RoadFixtures.offset(edge, nx * 1.6, 0.0, nz * 1.6);
         }

         BoundaryMesh.End end = project(edge, nx / len, nz / len, policy, terrain, wall, roof);
         if (end != null && roof && end.edge().y() > edge.y() + verticalWall + 1.0E-6) {
            double inset = 0.050000000000000044;
            return new BoundaryMesh.End(RoadFixtures.offset(end.edge(), -nx * inset, 0.0, -nz * inset), end.outside(), end.apron(), end.material(), end.bank());
         } else {
            return end;
         }
      }
   }

   private static void cap(
      List<BoundaryMesh.Face> out, BoundaryMesh.End end, RoadRibbon.Station at, int direction, int side, BoundaryMesh.NeighborCells neighbors
   ) {
      if (!(end.edge().y() - end.outside().y() < 1.0E-5)) {
         Point3 foot = new Point3(end.edge().x() + direction * 0.08 * at.rightZ(), end.outside().y(), end.edge().z() - direction * 0.08 * at.rightX());
         capFace(out, end.edge(), end.outside(), foot, direction, side, neighbors, end.material());
         Point3 top = at.center();
         Point3 base = new Point3(top.x() + direction * 0.08 * at.rightZ(), foot.y(), top.z() - direction * 0.08 * at.rightX());
         capFace(out, end.edge(), foot, base, direction, side, neighbors, end.material());
         capFace(out, end.edge(), base, top, direction, side, neighbors, end.material());
      }
   }

   private static void capFace(
      List<BoundaryMesh.Face> out, Point3 a, Point3 b, Point3 c, int direction, int side, BoundaryMesh.NeighborCells neighbors, String material
   ) {
      if (direction * side < 0) {
         emit(out, a, c, b, material, side, neighbors, null, 0.0, true);
      } else {
         emit(out, a, b, c, material, side, neighbors, null, 0.0, true);
      }
   }

   private static boolean continues(
      BoundaryMesh.End end,
      RoadRibbon.Station at,
      int direction,
      int side,
      BoundaryMesh.Policy policy,
      BoundaryMesh.Terrain terrain,
      BoundaryMesh.NeighborCells neighbors
   ) {
      Point3 point = new Point3(at.center().x() + direction * 0.15 * at.rightZ(), at.center().y(), at.center().z() - direction * 0.15 * at.rightX());

      for (BoundaryMesh.Contact contact : neighbors.at((int)Math.floor(point.x()), (int)Math.floor(point.z()))) {
         RoadEnvelope.Deck deck = contact.deck();
         if (deck.containsXZ(point) && Math.abs(deck.yAt(point) - point.y()) < 0.15) {
            Point3 edge = new Point3(
               end.edge().x() + direction * 0.15 * at.rightZ(),
               end.edge().y() + deck.yAt(point) - at.center().y(),
               end.edge().z() - direction * 0.15 * at.rightX()
            );
            if (project(edge, side * at.rightX(), side * at.rightZ(), policy, terrain, 0.0, false) != null) {
               return true;
            }
         }
      }

      return false;
   }

   private static Point3 ballastBase(BoundaryMesh.End end) {
      double drop = end.edge().y() - end.outside().y();
      return drop <= 0.45 ? end.outside() : end.edge().mix(end.outside(), 0.45 / drop);
   }

   private static BoundaryMesh.End embankment(Point3 edge, double nx, double nz, BoundaryMesh.Policy policy, BoundaryMesh.Terrain terrain) {
      double maximum = Math.min(policy.reach(), 1.5 * policy.height());
      double toe = maximum;
      double y = edge.y() - maximum / 1.5;

      for (double d = Math.min(1.5, maximum); d <= maximum; d = Math.min(maximum, d + 0.5)) {
         int x = (int)Math.floor(edge.x() + nx * d);
         int z = (int)Math.floor(edge.z() + nz * d);
         BoundaryMesh.Ground ground = terrain.find(x, z, edge.y() - policy.height() * 0.5, policy.height() * 0.5 + 0.01);
         if (ground != null && ground.y() >= edge.y() - d / 1.5) {
            toe = Math.min(d, Math.max(0.0, (edge.y() - ground.y()) * 1.5));
            y = Math.min(edge.y(), ground.y());
            break;
         }

         if (d == maximum) {
            break;
         }
      }

      Point3 outside = new Point3(edge.x() + nx * toe, y, edge.z() + nz * toe);
      return new BoundaryMesh.End(edge, outside, outside, "minecraft:coarse_dirt");
   }

   private static BoundaryMesh.End project(Point3 p, double nx, double nz, BoundaryMesh.Policy policy, BoundaryMesh.Terrain terrain, double wall, boolean roof) {
      if (policy.mode() == BoundaryMesh.Mode.EMBANKMENT && wall == 0.0) {
         return embankment(p, nx, nz, policy, terrain);
      } else {
         BoundaryMesh.End best = null;
         double bestHeight = Double.NEGATIVE_INFINITY;
         double firstDistance = Double.NaN;
         double t = 0.0;
         double low = p.y() - policy.height();
         double high = p.y() + (wall > 0.0 ? wall + (roof ? policy.height() : 0.0) : policy.height());

         for (int pass = 0; pass < 132 && t <= policy.reach() + 1.0E-8; pass++) {
            double x = p.x() + nx * (t + 1.0E-7);
            double z = p.z() + nz * (t + 1.0E-7);
            int cx = (int)Math.floor(x);
            int cz = (int)Math.floor(z);
            double tx = nx > 0.0 ? (cx + 1 - p.x()) / nx : (nx < 0.0 ? (cx - p.x()) / nx : Double.POSITIVE_INFINITY);
            double tz = nz > 0.0 ? (cz + 1 - p.z()) / nz : (nz < 0.0 ? (cz - p.z()) / nz : Double.POSITIVE_INFINITY);
            double exit = Math.min(tx, tz);
            BoundaryMesh.Ground ground = terrain.find(cx, cz, (low + high) * 0.5, (high - low) * 0.5);
            if (ground != null && ground.y() >= low - 1.0E-8 && ground.y() <= high + 1.0E-8) {
               double distance = t;
               if (t == 0.0 && Math.abs(ground.y() - p.y()) > 1.0E-6) {
                  distance = Math.min(exit, policy.reach());
               }

               double innerY = p.y();
               double outerY = ground.y();
               boolean outerFollowsRoad = false;

               String mat = switch (policy.mode()) {
                  case MATERIAL -> policy.material();
                  case EXTEND -> "splineroads:road/asphalt";
                  default -> ground.material();
               };
               if (wall > 0.0) {
                  innerY = Math.max(p.y() - 0.35, outerY);
                  distance = t;
                  if (roof && innerY > p.y() + wall) {
                     innerY = p.y() + wall;
                     if (t < 1.0E-6) {
                        distance = Math.min(exit, policy.reach());
                     }
                  }
               } else if (policy.mode() == BoundaryMesh.Mode.AUTO && outerY > p.y() + 0.45) {
                  distance = t;
                  mat = "minecraft:gravel";
                  outerY = p.y();
                  outerFollowsRoad = true;
               }

               Point3 outside = new Point3(p.x() + nx * distance, outerY, p.z() + nz * distance);
               int axis = Math.abs(nx) > 1.0E-10 && Math.abs(outside.x() - Math.rint(outside.x())) < 1.0E-6
                  ? 1
                  : (Math.abs(nz) > 1.0E-10 && Math.abs(outside.z() - Math.rint(outside.z())) < 1.0E-6 ? 2 : 0);
               double plane = axis == 1 ? Math.rint(outside.x()) : (axis == 2 ? Math.rint(outside.z()) : 0.0);
               BoundaryMesh.End end = new BoundaryMesh.End(
                  new Point3(p.x(), innerY, p.z()),
                  outside,
                  new Point3(p.x() + nx * distance, outerY, p.z() + nz * distance),
                  mat,
                  new BoundaryMesh.Bank(nx, nz, axis, plane, wall == 0.0, outerFollowsRoad)
               );
               if (policy.mode() != BoundaryMesh.Mode.AUTO) {
                  return end;
               }

               if (wall == 0.0) {
                  double closest = nx * ((nx >= 0.0 ? cx : cx + 1) - p.x()) + nz * ((nz >= 0.0 ? cz : cz + 1) - p.z());
                  if (closest >= -1.0E-7) {
                     if (best != null && Math.abs(ground.y() - bestHeight) < 1.0E-6 && !restoreTopsoil(best.material(), mat)) {
                        return new BoundaryMesh.End(end.edge(), end.outside(), end.apron(), best.material(), end.bank());
                     }

                     return end;
                  }

                  if (best == null || ground.y() > bestHeight + 1.0E-6 || Math.abs(ground.y() - bestHeight) < 1.0E-6 && restoreTopsoil(best.material(), mat)) {
                     if (best == null) {
                        firstDistance = t;
                     }

                     best = end;
                     bestHeight = ground.y();
                  }

                  t = exit;
                  continue;
               }

               if (!roof) {
                  double nearest = nx * ((nx >= 0.0 ? cx : cx + 1) - p.x()) + nz * ((nz >= 0.0 ? cz : cz + 1) - p.z());
                  if (nearest >= -1.0E-7) {
                     return end;
                  }
               }

               if (best == null) {
                  firstDistance = t;
               }

               boolean topsoil = best != null && firstDistance == 0.0 && restoreTopsoil(best.material(), mat);
               if (best == null || ground.y() > bestHeight + 1.0E-6 || Math.abs(ground.y() - bestHeight) < 1.0E-6 && topsoil) {
                  best = end;
                  bestHeight = ground.y();
               }
            }

            t = exit;
            if (best != null && exit > firstDistance + 1.0 + Math.sqrt(2.0) + 1.0E-7) {
               break;
            }
         }

         return best;
      }
   }

   public static List<BoundaryMesh.Face> exposedEnd(
      RoadRibbon path, double width, boolean start, RoadCut.Layout lining, BoundaryMesh.Terrain terrain, List<RoadEnvelope.Deck> neighbors
   ) {
      RoadRibbon.Station row = path.stations().get(start ? 0 : path.stations().size() - 1);
      double left = -width / 2.0;
      double right = width / 2.0;
      List<RoadCut.Span> spans = lining.spans();
      if (!spans.isEmpty()) {
         RoadCut.Span span = spans.get(start ? 0 : spans.size() - 1);
         if (start ? span.from() <= 1.0E-6 : span.to() >= path.length() - 1.0E-6) {
            if (span.left() > 0.0) {
               left -= RoadCut.WALL_WIDTH;
            }

            if (span.right() > 0.0) {
               right += RoadCut.WALL_WIDTH;
            }
         }
      }

      // The lining projects a constant distance from the actual ribbon edge,
      // even on a flared or banked approach.
      Point3 a = left < -width / 2 ? outer(row, width, -1) : row.at(left);
      Point3 b = right > width / 2 ? outer(row, width, 1) : row.at(right);
      return exposedEnd(a, b, start, terrain, new NeighborCells(neighbors), left < -width / 2 || right > width / 2);
   }

   private static Point3 outer(RoadRibbon.Station row, double width, int side) {
      double overhang = side * RoadCut.WALL_WIDTH;
      return RoadFixtures.offset(row.at(side * width / 2), row.rightX() * overhang, 0, row.rightZ() * overhang);
   }

   /** A wall can start or stop independently of the road. Its transverse
    * footing cuts a whole voxel even when only a corner intersects the wall.
    * Use the actual lining caps, including those at connected approaches and
    * in the middle of an open cut. Subtract real travel decks in emit(). */
   public static void wallEnds(List<Face> out, RoadRibbon path, double width, List<RoadFixtures.Part> parts,
                               Policy left, Policy right, Terrain terrain, List<RoadEnvelope.Deck> neighbors,
                               boolean openStart, boolean openEnd) {
      NeighborCells nearby = null;
      for (var part : parts) {
         var run = part.lining();
         if (run == null || !run.roadWall() || !run.startCap() && !run.endCap()) continue;
         int side = run.left() < 0 ? -1 : 1;
         for (int i = 0; i < 2; i++) {
            boolean start = i == 0;
            if (!(start ? run.startCap() : run.endCap())) continue;
            double at = start ? run.from() : run.to();
            if (at < path.stations().get(0).length() - 1e-6 || at > path.length() + 1e-6) continue;
            // An open, natural end has already been processed across its whole width.
            if ((start ? openStart && at <= 1e-6 : openEnd && at >= path.length() - 1e-6)
                   && left.at(at).mode() == Mode.AUTO && right.at(at).mode() == Mode.AUTO
                   && left.at(at).reach() > 0 && right.at(at).reach() > 0) continue;
            Policy policy = (side < 0 ? left : right).at(at);
            if (policy.mode() != Mode.AUTO || policy.reach() <= 0) continue;
            var row = path.station(at);
            var inner = row.at(side * width / 2);
            var outer = outer(row, width, side);
            if (nearby == null) nearby = new NeighborCells(neighbors);
            out.addAll(exposedEnd(side < 0 ? outer : inner, side < 0 ? inner : outer, start, terrain, nearby, true));
         }
      }
   }

   private static List<Face> exposedEnd(Point3 a, Point3 b, boolean start, Terrain terrain, NeighborCells nearby, boolean lined) {
      double dx = b.x() - a.x();
      double dz = b.z() - a.z();
      double length = Math.hypot(dx, dz);
      if (length < 1.0E-6) {
         return List.of();
      } else {
         double pad = Math.sqrt(2.0) / length;
         Point3 from = a.mix(b, -pad);
         Point3 to = a.mix(b, 1.0 + pad);
         TreeSet<Double> cuts = new TreeSet<>();
         cuts.add(-pad);
         cuts.add(1.0 + pad);
         if (Math.abs(dx) > 1.0E-8) {
            for (int i = (int)Math.floor(Math.min(from.x(), to.x())) + 1; i < Math.max(from.x(), to.x()); i++) {
               cuts.add((i - a.x()) / dx);
            }
         }

         if (Math.abs(dz) > 1.0E-8) {
            for (int i = (int)Math.floor(Math.min(from.z(), to.z())) + 1; i < Math.max(from.z(), to.z()); i++) {
               cuts.add((i - a.z()) / dz);
            }
         }

         ArrayList<BoundaryMesh.Face> out = new ArrayList<>();
         double last = -pad;

         for (double next : cuts) {
            if (!(next - last < 1.0E-8)) {
               Point3 center = a.mix(b, (last + next) / 2.0);
               last = next;
               int x = (int)Math.floor(center.x());
               int z = (int)Math.floor(center.z());
               double lateral = ((x + 0.5 - a.x()) * dx + (z + 0.5 - a.z()) * dz) / length;
               double extent = (Math.abs(dx) + Math.abs(dz)) / (2.0 * length);
               if (!(lateral + extent <= 1.0E-8) && !(lateral - extent >= length - 1.0E-8)) {
                  Point3 mid = a.mix(b, Math.max(0.0, Math.min(1.0, lateral / length)));
                  BoundaryMesh.Ground floor = terrain.find(x, z, mid.y(), 1.51);
                  if (floor != null && !(floor.y() < mid.y() - 1.5) && !(floor.y() > mid.y() + 1.0E-6)) {
                     // A full intact block needs no replacement. Only dirt may
                     // still require its original grass, podzol or mycelium top.
                     if (lined && floor.y() > mid.y() - 0.5 && !floor.material().equals("minecraft:dirt")) continue;
                     BoundaryMesh.Ground verge = null;

                     for (int r = 1; r <= 2 && verge == null; r++) {
                        for (int u = -r; u <= r && verge == null; u++) {
                           for (int v = -r; v <= r; v++) {
                              if (Math.max(Math.abs(u), Math.abs(v)) == r && !((start ? 1 : -1) * (dx * v - dz * u) <= 1.0E-8)) {
                                 BoundaryMesh.Ground g = terrain.find(x + u, z + v, mid.y(), 0.51);
                                 if (g != null
                                    && g.y() >= floor.y()
                                    && g.y() >= mid.y() - 0.5
                                    && g.y() <= mid.y() + 0.5
                                    && g.y() - floor.y() <= 1.000001
                                    && (lined && g.y() > floor.y() || restoreTopsoil("minecraft:dirt", g.material()))) {
                                    verge = g;
                                    break;
                                 }
                              }
                           }
                        }
                     }

                     if (verge != null && (floor.y() != verge.y() || restoreTopsoil(floor.material(), verge.material()))) {
                        double y = verge.y();
                        List<Point3> square = List.of(new Point3(x, y, z), new Point3(x + 1, y, z), new Point3(x + 1, y, z + 1), new Point3(x, y, z + 1));
                        ArrayList<Point3> poly = new ArrayList<>(clip(square, a, b, start ? 1.0 : -1.0));
                        if (RoadEnvelope.hasArea(poly)) {
                           int anchor = 0;

                           for (int i = 1; i < poly.size(); i++) {
                              if (Math.abs(cross(a, b, poly.get(i))) > Math.abs(cross(a, b, poly.get(anchor)))) {
                                 anchor = i;
                              }
                           }

                           Collections.rotate(poly, -anchor);
                           double previous = Double.NaN;

                           for (int ix = 0; ix < poly.size(); ix++) {
                              Point3 p = poly.get(ix);
                              if (Math.abs(cross(a, b, p)) >= 1.0E-7) {
                                 previous = Double.NaN;
                              } else {
                                 double t = ((p.x() - a.x()) * dx + (p.z() - a.z()) * dz) / (dx * dx + dz * dz);
                                 if (t >= -1.0E-8 && t <= 1.00000001) {
                                    poly.set(ix, new Point3(p.x(), a.y() + t * (b.y() - a.y()), p.z()));
                                 }

                                 for (int j = 0; j < 2; j++) {
                                    int corner = previous < t ? j : 1 - j;
                                    if (Math.min(previous, t) < corner - 1.0E-8 && Math.max(previous, t) > corner + 1.0E-8) {
                                       poly.add(ix, corner == 0 ? a : b);
                                       ix++;
                                    }
                                 }

                                 previous = t;
                              }
                           }

                           for (int ixx = 2; ixx < poly.size(); ixx++) {
                              emit(out, poly.get(0), poly.get(ixx - 1), poly.get(ixx), verge.material(), start ? -1 : 1, nearby);
                           }
                        }
                     }
                  }
               }
            }
         }

         return List.copyOf(out);
      }
   }

   private static boolean restoreTopsoil(String current, String surface) {
      return current.equals("minecraft:dirt")
         && (surface.equals("minecraft:grass_block") || surface.equals("minecraft:podzol") || surface.equals("minecraft:mycelium"));
   }

   private static double cross(Point3 a, Point3 b, Point3 p) {
      return (b.x() - a.x()) * (p.z() - a.z()) - (b.z() - a.z()) * (p.x() - a.x());
   }

   private static List<Point3> clip(List<Point3> poly, Point3 a, Point3 b, double sign) {
      if (poly.isEmpty()) {
         return poly;
      } else {
         ArrayList<Point3> result = new ArrayList<>();
         Point3 prev = poly.get(poly.size() - 1);
         double last = sign * cross(a, b, prev);

         for (Point3 p : poly) {
            double d = sign * cross(a, b, p);
            if (d < 0.0 != last < 0.0) {
               result.add(prev.mix(p, last / (last - d)));
            }

            if (d >= 0.0) {
               result.add(p);
            }

            prev = p;
            last = d;
         }

         return result;
      }
   }

   private static void emit(List<BoundaryMesh.Face> out, Point3 a, Point3 b, Point3 c, String material, int side, BoundaryMesh.NeighborCells neighbors) {
      emit(out, a, b, c, material, side, neighbors, null, 0.0);
   }

   private static void emit(
      List<BoundaryMesh.Face> out,
      Point3 a,
      Point3 b,
      Point3 c,
      String material,
      int side,
      BoundaryMesh.NeighborCells neighbors,
      BoundaryMesh.Terrain terrain,
      double searchHeight
   ) {
      emit(out, a, b, c, material, side, neighbors, terrain, searchHeight, false);
   }

   private static void emit(
      List<BoundaryMesh.Face> out,
      Point3 a,
      Point3 b,
      Point3 c,
      String material,
      int side,
      BoundaryMesh.NeighborCells neighbors,
      BoundaryMesh.Terrain terrain,
      double searchHeight,
      boolean endCap
   ) {
      if (!(Math.abs(cross(a, b, c)) < 1.0E-9)) {
         int minX = (int)Math.floor(Math.min(a.x(), Math.min(b.x(), c.x())));
         int maxX = (int)Math.ceil(Math.max(a.x(), Math.max(b.x(), c.x())));
         int minZ = (int)Math.floor(Math.min(a.z(), Math.min(b.z(), c.z())));
         int maxZ = (int)Math.ceil(Math.max(a.z(), Math.max(b.z(), c.z())));

         for (int x = minX; x < maxX; x++) {
            for (int z = minZ; z < maxZ; z++) {
               Point3 sw = new Point3(x, 0.0, z);
               Point3 se = new Point3(x + 1, 0.0, z);
               Point3 ne = new Point3(x + 1, 0.0, z + 1);
               Point3 nw = new Point3(x, 0.0, z + 1);
               List<Point3> cell = clip(clip(clip(clip(List.of(a, b, c), sw, se, 1.0), se, ne, 1.0), ne, nw, 1.0), nw, sw, 1.0);
               if (RoadEnvelope.hasArea(cell)) {
                  if (terrain != null) {
                     double top = Double.NEGATIVE_INFINITY;
                     double bottom = Double.POSITIVE_INFINITY;

                     for (Point3 vertex : cell) {
                        top = Math.max(top, vertex.y());
                        bottom = Math.min(bottom, vertex.y());
                     }

                     double slack = 1.0E-6;
                     double limit = (top - bottom + searchHeight) * 0.5 + slack;
                     BoundaryMesh.Ground ground = terrain.find(x, z, (bottom + top + searchHeight) * 0.5, limit);
                     if (ground != null && (ground.y() > top + slack || ground.y() >= top - slack && !restoreTopsoil(ground.material(), material))) {
                        continue;
                     }

                     if (ground != null && ground.y() > bottom + slack) {
                        cell = aboveTerrain(cell, ground.y());
                        if (!RoadEnvelope.hasArea(cell)) {
                           continue;
                        }
                     }
                  }

                  List<List<Point3>> fragments = List.of(cell);

                  for (BoundaryMesh.Contact contact : neighbors.at(x, z)) {
                     RoadEnvelope.Deck deck = contact.deck();
                     if (endCap
                        ? !(contact.high() + deck.clearance() < Math.min(a.y(), Math.min(b.y(), c.y())) - 1.0E-6)
                           && !(contact.low() - deck.thickness() > Math.max(a.y(), Math.max(b.y(), c.y())) + 1.0E-6)
                        : !(contact.high() < Math.min(a.y(), Math.min(b.y(), c.y())) - 0.35)
                           && !(contact.low() > Math.max(a.y(), Math.max(b.y(), c.y())) + 0.35)) {
                        double sign = Math.signum(cross(deck.a(), deck.b(), deck.c()));
                        ArrayList<List<Point3>> parts = new ArrayList<>();
                        List<Point3> edges = List.of(deck.a(), deck.b(), deck.c());

                        for (List<Point3> poly : fragments) {
                           List<Point3> shared = poly;

                           for (int i = 0; i < 3 && RoadEnvelope.hasArea(shared); i++) {
                              shared = clip(shared, edges.get(i), edges.get((i + 1) % 3), sign);
                           }

                           if (!RoadEnvelope.hasArea(shared)) {
                              parts.add(poly);
                           } else {
                              List<Point3> interior = poly;

                              for (int i = 0; i < 3 && RoadEnvelope.hasArea(interior); i++) {
                                 Point3 u = edges.get(i);
                                 Point3 v = edges.get((i + 1) % 3);
                                 List<Point3> exterior = clip(interior, u, v, -sign);
                                 if (RoadEnvelope.hasArea(exterior)) {
                                    parts.add(exterior);
                                 }

                                 interior = clip(interior, u, v, sign);
                              }

                              if (endCap && RoadEnvelope.hasArea(interior)) {
                                 List<Point3> below = heightClip(interior, deck, -deck.thickness() - 1.0E-6, true);
                                 List<Point3> above = heightClip(interior, deck, deck.clearance() + 1.0E-6, false);
                                 if (RoadEnvelope.hasArea(below)) {
                                    parts.add(below);
                                 }

                                 if (RoadEnvelope.hasArea(above)) {
                                    parts.add(above);
                                 }
                              }
                           }
                        }

                        fragments = parts;
                        if (parts.isEmpty()) {
                           break;
                        }
                     }
                  }

                  for (List<Point3> poly : fragments) {
                     for (int i = 2; i < poly.size(); i++) {
                        if (Math.abs(cross(poly.get(0), poly.get(i - 1), poly.get(i))) > 1.0E-9) {
                           out.add(new BoundaryMesh.Face(poly.get(0), poly.get(i - 1), poly.get(i), x, z, material, side, endCap));
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static List<Point3> aboveTerrain(List<Point3> polygon, double height) {
      ArrayList<Point3> result = new ArrayList<>();
      Point3 previous = polygon.get(polygon.size() - 1);
      double old = previous.y() - height;

      for (Point3 point : polygon) {
         double current = point.y() - height;
         if (old < 0.0 != current < 0.0) {
            result.add(previous.mix(point, old / (old - current)));
         }

         if (current >= 0.0) {
            result.add(point);
         }

         previous = point;
         old = current;
      }

      return result;
   }

   private static List<Point3> heightClip(List<Point3> input, RoadEnvelope.Deck deck, double limit, boolean below) {
      if (input.isEmpty()) {
         return input;
      } else {
         ArrayList<Point3> result = new ArrayList<>();
         Point3 previous = input.get(input.size() - 1);
         double old = previous.y() - deck.yAt(previous) - limit;

         for (Point3 point : input) {
            double current = point.y() - deck.yAt(point) - limit;
            if (old < 0.0 != current < 0.0) {
               result.add(previous.mix(point, old / (old - current)));
            }

            if (below ? current <= 0.0 : current >= 0.0) {
               result.add(point);
            }

            previous = point;
            old = current;
         }

         return result;
      }
   }

   private BoundaryMesh() {
   }

   private record Bank(double nx, double nz, int axis, double plane, boolean followRoad, boolean outerFollowsRoad) {
   }

   private record Contact(RoadEnvelope.Deck deck, double low, double high) {
   }

   private record Contour(double from, double to, BoundaryMesh.End start, BoundaryMesh.End end) {
   }

   private record End(Point3 edge, Point3 outside, Point3 apron, String material, BoundaryMesh.Bank bank) {
      End(Point3 edge, Point3 outside, Point3 apron, String material) {
         this(edge, outside, apron, material, null);
      }
   }

   public record Face(Point3 a, Point3 b, Point3 c, int cellX, int cellZ, String material, int side, boolean endCap) {
      public Face(Point3 a, Point3 b, Point3 c, int cellX, int cellZ, String material, int side) {
         this(a, b, c, cellX, cellZ, material, side, false);
      }
   }

   public record Ground(double y, String material) {
   }

   public static enum Mode {
      AUTO,
      MATERIAL,
      EXTEND,
      PROTECT,
      EMBANKMENT;
   }

   private static final class NeighborCells {
      private final List<RoadEnvelope.Deck> decks;
      private final Map<Footprint.Cell, List<BoundaryMesh.Contact>> clipped = new HashMap<>();
      private final Map<Footprint.Cell, List<RoadEnvelope.Deck>> chunks = new HashMap<>();

      NeighborCells(List<RoadEnvelope.Deck> decks) {
         this.decks = decks;
      }

      private List<RoadEnvelope.Deck> inChunk(Footprint.Cell chunk) {
         double x = chunk.x() * 16.0;
         double z = chunk.z() * 16.0;
         ArrayList<RoadEnvelope.Deck> candidates = new ArrayList<>();

         for (RoadEnvelope.Deck d : this.decks) {
            Point3 a = d.a();
            Point3 b = d.b();
            Point3 c = d.c();
            if (Math.max(a.x(), Math.max(b.x(), c.x())) > x
               && Math.min(a.x(), Math.min(b.x(), c.x())) < x + 16.0
               && Math.max(a.z(), Math.max(b.z(), c.z())) > z
               && Math.min(a.z(), Math.min(b.z(), c.z())) < z + 16.0) {
               candidates.add(d);
            }
         }

         return candidates;
      }

      List<BoundaryMesh.Contact> at(int x, int z) {
         return this.decks.isEmpty() ? List.of() : this.clipped.computeIfAbsent(new Footprint.Cell(x, z), cell -> {
            ArrayList<BoundaryMesh.Contact> local = new ArrayList<>();

            for (RoadEnvelope.Deck deck : this.chunks.computeIfAbsent(new Footprint.Cell(x >> 4, z >> 4), this::inChunk)) {
               double[] heights = deck.heights(x, z, x + 1, z + 1);
               if (heights != null) {
                  local.add(new BoundaryMesh.Contact(deck, heights[0], heights[1]));
               }
            }

            return local;
         });
      }
   }

   public record Policy(BoundaryMesh.Mode mode, double reach, double height, String material, List<BoundaryMesh.Range> ranges) {
      public static final BoundaryMesh.Policy EMBANKMENT = new BoundaryMesh.Policy(BoundaryMesh.Mode.EMBANKMENT, 24.0, 16.0, "");
      public static final BoundaryMesh.Policy AUTO = new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO, 2.0, 2.0, "");

      public Policy(BoundaryMesh.Mode mode, double reach, double height, String material) {
         this(mode, reach, height, material, List.of());
      }

      public Policy(BoundaryMesh.Mode mode, double reach, double height, String material, List<BoundaryMesh.Range> ranges) {
         Objects.requireNonNull(mode);
         Objects.requireNonNull(material);
         ranges = List.copyOf(ranges);
         if (ranges.size() <= 128 && !(reach > 64.0) && !(height > 64.0)) {
            double previous = 0.0;

            for (BoundaryMesh.Range r : ranges) {
               if (r.from() < previous) {
                  throw new IllegalArgumentException("边界里程范围重叠");
               }

               previous = r.to();
            }

            if (Double.isFinite(reach) && Double.isFinite(height) && !(reach < 0.0) && !(height < 0.0)) {
               this.mode = mode;
               this.reach = reach;
               this.height = height;
               this.material = material;
               this.ranges = ranges;
            } else {
               throw new IllegalArgumentException("边界宽度和高差须为非负有限数");
            }
         } else {
            throw new IllegalArgumentException("边界采样超出资源预算");
         }
      }

      public BoundaryMesh.Policy at(double meters) {
         for (BoundaryMesh.Range range : this.ranges) {
            if (meters >= range.from() && meters < range.to()) {
               return range.value();
            }
         }

         return this;
      }

      public double maximumReach() {
         return this.ranges.stream().mapToDouble(r -> r.value().reach()).reduce(this.reach, Math::max);
      }

      public double maximumHeight() {
         return this.ranges.stream().mapToDouble(r -> r.value().height()).reduce(this.height, Math::max);
      }

      public BoundaryMesh.Policy within(double from, double to) {
         ArrayList<BoundaryMesh.Range> clipped = new ArrayList<>();

         for (BoundaryMesh.Range r : this.ranges) {
            if (r.from() < to && r.to() > from) {
               clipped.add(new BoundaryMesh.Range(Math.max(0.0, r.from() - from), Math.min(to, r.to()) - from, r.value()));
            }
         }

         return new BoundaryMesh.Policy(this.mode, this.reach, this.height, this.material, clipped);
      }

      public BoundaryMesh.Policy paint(double from, double to, BoundaryMesh.Policy value) {
         ArrayList<BoundaryMesh.Range> next = new ArrayList<>();

         for (BoundaryMesh.Range r : this.ranges) {
            if (!(r.to() <= from) && !(r.from() >= to)) {
               if (r.from() < from) {
                  next.add(new BoundaryMesh.Range(r.from(), from, r.value()));
               }

               if (r.to() > to) {
                  next.add(new BoundaryMesh.Range(to, r.to(), r.value()));
               }
            } else {
               next.add(r);
            }
         }

         next.add(new BoundaryMesh.Range(from, to, value));
         next.sort(Comparator.comparingDouble(BoundaryMesh.Range::from));
         return new BoundaryMesh.Policy(this.mode, this.reach, this.height, this.material, next);
      }
   }

   public record Range(double from, double to, BoundaryMesh.Policy value) {
      public Range(double from, double to, BoundaryMesh.Policy value) {
         if (Double.isFinite(from) && Double.isFinite(to) && !(from < 0.0) && !(to <= from) && value.ranges().isEmpty()) {
            this.from = from;
            this.to = to;
            this.value = value;
         } else {
            throw new IllegalArgumentException("边界里程须是有效的起止区间");
         }
      }
   }

   @FunctionalInterface
   private interface Survey {
      BoundaryMesh.End at(double var1);
   }

   @FunctionalInterface
   public interface Terrain {
      BoundaryMesh.Ground find(int var1, int var2, double var3, double var5);
   }
}
