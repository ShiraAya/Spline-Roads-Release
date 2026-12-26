package com.sora.splineroads.editor;

import com.sora.splineroads.graph.BridgePiers;
import com.sora.splineroads.graph.DeckClipIndex;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadRibbon;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

final class MetroBearings {
   private final MetroPlan plan;
   private final Map<String, MetroPlan.Stop> platforms = new HashMap<>();
   private final DeckClipIndex streets;
   private final DeckClipIndex seats;
   private final DeckClipIndex hardware;
   private final DeckClipIndex tracks;
   private final boolean hasSeats;
   private final Set<BlockPos> building;
   private final Predicate<BlockPos> envelope;
   private final List<BridgePiers.Pier> placed = new ArrayList<>();
   private final List<RoadEnvelope.Deck> nearby = new ArrayList<>();
   private final List<RoadEnvelope.Deck> otherFrames = new ArrayList<>();
   private final Map<UUID, List<RoadEnvelope.Deck>> faces = new HashMap<>();

   MetroBearings(MetroPlan plan, List<RoadGraph.Segment> beds, List<RoadEnvelope.Deck> pavement, List<RoadEnvelope.Deck> fixtures, Set<BlockPos> building) {
      this.plan = plan;
      this.building = building;
      this.envelope = MetroWorks.pierEnvelope(plan);

      for (MetroPlan.Span span : plan.spans()) {
         if (span.kind() == MetroPlan.Kind.PLATFORM && span.track() == 1) {
            this.platforms.put(MetroRails.railId(span), plan.request().stops().get(span.station()));
         }
      }

      this.streets = new DeckClipIndex(pavement);
      List<RoadEnvelope.Deck> planted = pavement.stream().filter(RoadEnvelope.Deck::plantingSeat).toList();
      this.seats = new DeckClipIndex(planted);
      this.hasSeats = !planted.isEmpty();
      this.hardware = new DeckClipIndex(fixtures);
      ArrayList<RoadEnvelope.Deck> all = new ArrayList<>();

      for (RoadGraph.Segment bed : beds) {
         RoadGraph.Edge edge = bed.edge();
         List<RoadEnvelope.Deck> local = RoadEnvelope.decks(bed.ribbon(), edge.profile(), edge.clearance());
         this.faces.put(edge.id(), local);
         all.addAll(local);
      }

      this.tracks = new DeckClipIndex(all);
   }

   private boolean hits(RoadEnvelope.Deck face, DeckClipIndex index) {
      this.nearby.clear();
      index.collect(face.a(), face.b(), face.c(), face.c(), this.nearby);

      for (RoadEnvelope.Deck other : this.nearby) {
         if (RoadEnvelope.check(face, other) != null) {
            return true;
         }
      }

      return false;
   }

   private boolean free(RoadFixtures.Part part, boolean planted) {
      for (RoadEnvelope.Deck face : part.collision()) {
         if (this.hits(planted ? face.asPier() : face, this.streets) || this.hits(face, this.hardware) || this.hits(face, this.tracks)) {
            return false;
         }

         for (RoadEnvelope.Deck other : this.otherFrames) {
            if (RoadEnvelope.check(face, other) != null) {
               return false;
            }
         }
      }

      return true;
   }

   private boolean occupied(BlockPos at, boolean station) {
      if (this.envelope.test(at) && (!station || !this.building.contains(at))) {
         if (this.plan.request().mode() == MetroPlan.Mode.EXTEND) {
            for (MetroPlan.Site site : this.plan.request().sites()) {
               if (MetroTransfer.intersects(site, at) || MetroSurvey.room(site, at)) {
                  return true;
               }
            }
         }

         return false;
      } else {
         return true;
      }
   }

   private boolean fits(BridgePiers.Pier p, boolean planted, boolean station) {
      for (RoadFixtures.Part part : p.parts()) {
         if (!this.free(part, planted)) {
            return false;
         }
      }

      for (BlockPos at : MetroBed.shaft(p)) {
         if (this.occupied(at, station)) {
            return false;
         }

         int x = at.getX();
         int z = at.getZ();
         int y = at.getY();
         if (!planted || !(y < p.floor() + 1.07)) {
            Point3 a = new Point3(x, y, z);
            Point3 b = new Point3(x + 1, y, z + 1);
            this.nearby.clear();
            this.hardware.collect(a, b, b, a, this.nearby);
            this.streets.collect(a, b, b, a, this.nearby);

            for (RoadEnvelope.Deck f : this.nearby) {
               double[] h = f.heights(x, z, x + 1, z + 1);
               if (h != null && y < h[1] - 0.001 && y + 1 > h[0] - f.thickness() + 0.001) {
                  return false;
               }
            }
         }
      }

      return true;
   }

   private static Point3 shift(Point3 p, RoadRibbon.Station row, double dx, double y) {
      return new Point3(p.x() + row.rightX() * dx, y, p.z() + row.rightZ() * dx);
   }

   private MetroBearings.Section section(RoadRibbon path, List<RoadEnvelope.Deck> decks, double at, MetroPlan.Stop stop) {
      RoadRibbon.Station row = path.station(at);
      if (stop != null) {
         Point3 center = BridgePiers.physicalOffset(row, -stop.trackOffset(1));
         BlockPos surface = stop.center();
         double u = Math.abs((center.x() - surface.getX() - 0.5) * row.rightZ() - (center.z() - surface.getZ() - 0.5) * row.rightX());
         boolean hall = u <= 12.56;
         double top = stop.y() - (hall ? 8 : 2);
         return new MetroBearings.Section(
            row,
            shift(center, row, 0.0, top),
            (double)stop.surface().getY(),
            hall ? stop.halfWidth() - 0.5 : (stop.island() ? stop.spacing() + 3 : stop.width() + 4),
            true
         );
      } else {
         BridgePiers.Pier post = MetroBed.bearing(this.plan, path, decks, at);
         return post == null ? null : new MetroBearings.Section(row, post.soffit(), post.floor(), 1.6, false);
      }
   }

   private BridgePiers.Pier planted(MetroBearings.Section c, double at) {
      if (!this.hasSeats) {
         return null;
      } else {
         for (int n = 0; n <= (c.station ? 16 : 48); n++) {
            double dx = (n + 1) / 2 * 0.5 * ((n & 1) == 0 ? 1 : -1);
            Point3 head = c.at(dx, c.center.y());
            double y = BridgePiers.seatHeight(head, 1.9, this.seats, c.row.rightX(), c.row.rightZ());
            if (Double.isFinite(y) && !(head.y() - y <= 2.0) && !(Math.abs(y - c.floor) > 2.0)) {
               BridgePiers.Pier p = new BridgePiers.Pier(at, head, y, c.row.rightX(), c.row.rightZ(), Math.abs(dx) + c.width, false);
               if (this.fits(p, true, c.station)) {
                  return p;
               }
            }
         }

         return null;
      }
   }

   private List<Double> sides(MetroBearings.Section c, int side) {
      ArrayList<Double> slots = new ArrayList<>();
      double first = Math.max(c.width - 1.0, 2.5);

      label43:
      for (double offset = first; offset <= 48.0 - first && slots.size() < 5; offset += 0.5) {
         double dx = side * offset;
         Point3 foot = c.at(dx, c.floor);
         if (this.free(BridgePiers.post(foot, 2.15, c.center.y() - 0.8 - c.floor, c.row.rightX(), c.row.rightZ()), false)) {
            if (c.station) {
               for (Footprint.Cell cell : BridgeFoundations.foundationCells(foot, 2.15, c.row.rightX(), c.row.rightZ())) {
                  for (int y = (int)Math.floor(c.floor); y < c.center.y() - 0.8; y++) {
                     if (this.occupied(new BlockPos(cell.x(), y, cell.z()), true)) {
                        continue label43;
                     }
                  }
               }
            }

            slots.add(dx);
         }
      }

      return slots;
   }

   private BridgePiers.Pier portal(MetroBearings.Section c, double at) {
      List<Double> left = this.sides(c, -1);
      if (left.isEmpty()) {
         return null;
      } else {
         List<Double> right = this.sides(c, 1);

         for (double a : left) {
            for (double b : right) {
               double reach = (b - a) * 0.5;
               if (!(reach > 24.0)) {
                  BridgePiers.Pier p = new BridgePiers.Pier(
                     at, c.at((a + b) * 0.5, c.center.y()), c.floor, c.row.rightX(), c.row.rightZ(), reach, false, c.floor
                  );
                  if (this.fits(p, false, c.station)) {
                     return p;
                  }
               }
            }
         }

         return null;
      }
   }

   private boolean carried(BridgePiers.Pier post, RoadRibbon path) {
      for (BridgePiers.Pier p : this.placed) {
         if (!p.single()) {
            Point3 d = post.soffit().sub(p.soffit());
            double run = d.x() * p.rightZ() - d.z() * p.rightX();
            if (!(Math.abs(run) > 8.0) && !(Math.abs(d.y()) > 0.02)) {
               RoadRibbon.Station row = path.station(post.station());
               double dot = row.rightX() * p.rightX() + row.rightZ() * p.rightZ();
               if (!(Math.abs(dot) < 0.995)) {
                  double at = post.station() - run / dot;
                  if (!(at < 0.0) && !(at > path.length())) {
                     Point3 q = path.station(at).center().sub(p.soffit());
                     if (!(Math.abs(q.y() - 0.35) > 0.01)
                        && !(Math.abs(q.x() * p.rightZ() - q.z() * p.rightX()) > 0.2)
                        && Math.abs(q.x() * p.rightX() + q.z() * p.rightZ()) <= p.reach() + 0.25) {
                        return true;
                     }
                  }
               }
            }
         }
      }

      return false;
   }

   private BridgePiers.Pier search(RoadRibbon path, List<RoadEnvelope.Deck> decks, MetroPlan.Stop stop, double station, double lo, double hi) {
      int range = stop == null ? 16 : 10;
      if (stop == null) {
         for (int n = 0; n <= range * 2; n++) {
            double at = station + (n + 1) / 2 * 0.5 * ((n & 1) == 0 ? 1 : -1);
            if (!(at < lo) && !(at > hi)) {
               BridgePiers.Pier p = MetroBed.bearing(this.plan, path, decks, at);
               if (p != null && this.fits(p, false, false)) {
                  return p;
               }
            }
         }
      }

      TreeMap<Integer, MetroBearings.Section> rows = new TreeMap<>();

      for (int nx = 0; nx <= range * 2; nx++) {
         double at = station + (nx + 1) / 2 * 0.5 * ((nx & 1) == 0 ? 1 : -1);
         if (!(at < lo) && !(at > hi)) {
            MetroBearings.Section c = this.section(path, decks, at, stop);
            if (c != null && !(c.center.y() - c.floor <= 2.0)) {
               BridgePiers.Pier planted = this.planted(c, at);
               if (planted != null) {
                  return planted;
               }

               rows.put(nx, c);
            }
         }
      }

      for (MetroBearings.Section c : rows.values()) {
         BridgePiers.Pier p = this.portal(c, c.row.length());
         if (p != null) {
            return p;
         }
      }

      return null;
   }

   List<RoadGraph.Segment> fit(List<RoadGraph.Segment> beds) {
      ArrayList<RoadGraph.Segment> adjusted = new ArrayList<>();
      RoadEnvelope.Violation worst = null;

      for (RoadGraph.Segment road : beds) {
         RoadGraph.Edge edge = road.edge();
         RoadRibbon path = road.ribbon();
         List<RoadEnvelope.Deck> decks = this.faces.get(edge.id());

         for (RoadEnvelope.Deck face : decks) {
            this.nearby.clear();
            this.streets.collect(face.a(), face.b(), face.c(), face.c(), this.nearby);

            for (RoadEnvelope.Deck f : this.nearby) {
               RoadEnvelope.Violation hit = RoadEnvelope.check(face, f);
               if (hit != null && (worst == null || hit.required() - hit.available() > worst.required() - worst.available())) {
                  worst = hit;
               }
            }
         }

         MetroPlan.Stop stop = this.platforms.get(edge.rail().sources().get(0));
         List<BridgePiers.Pier> posts = edge.supports().piers();
         int count = stop == null ? posts.size() : Math.max(1, (int)Math.ceil(path.length() / 17.0));
         ArrayList<BridgePiers.Pier> fixed = new ArrayList<>();

         for (int i = 0; i < count; i++) {
            double at = (i + 0.5) * path.length() / count;
            double hi = path.length() - 2.0;
            if (stop == null) {
               if (this.carried(posts.get(i), path)) {
                  continue;
               }

               at = posts.get(i).station();
               if (i + 1 < count) {
                  hi = posts.get(i + 1).station() - 10.0;
               }
            } else if (i + 1 < count) {
               hi = (i + 1.5) * path.length() / count - 9.0;
            }

            double lo = fixed.isEmpty() ? 2.0 : fixed.get(fixed.size() - 1).station() + 9.0;
            BridgePiers.Pier p = this.search(path, decks, stop, at, lo, hi);
            if (p != null) {
               fixed.add(p);
               this.placed.add(p);

               for (RoadFixtures.Part part : p.parts()) {
                  this.otherFrames.addAll(part.collision());
               }
            }
         }

         if (!fixed.equals(posts)) {
            BridgePiers.Layout layout = edge.supports();
            BridgePiers.Layout support = new BridgePiers.Layout(true, fixed, layout.spans(), layout.offset(), layout.runLength());
            road = new RoadGraph.Segment(road.start(), road.end(), edge.withSupports(support));
         }

         adjusted.add(road);
      }

      if (worst != null && !com.sora.splineroads.graph.ForceBuild.enabled()) {
         Point3 atx = worst.at();
         String msg = worst.available() <= 0.0
            ? "区间路基与 SR 道路重叠，请调整轨道高差或走向"
            : String.format(
               Locale.ROOT, "区间与 SR 道路净距 %.3f m，需 %.2f m，差 %.3f m，请调整轨道高差或走向", worst.available(), worst.required(), worst.required() - worst.available()
            );
         throw new MetroSurvey.Conflict(BlockPos.containing(atx.x(), atx.y(), atx.z()), msg);
      } else {
         return adjusted.equals(beds) ? beds : List.copyOf(adjusted);
      }
   }

   private record Section(RoadRibbon.Station row, Point3 center, double floor, double width, boolean station) {
      Point3 at(double dx, double height) {
         return MetroBearings.shift(this.center, this.row, dx, height);
      }
   }
}
