package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.DoublePredicate;

public record RoadRibbon(
   List<RoadRibbon.Station> stations,
   List<CycleUnderpass.Span> cycleSpans,
   List<RoadRibbon.CurbRamp> curbRamps,
   int branchSideAtStart,
   int branchSideAtEnd,
   List<RoadRibbon.Pavement> plainPavement,
   List<RoadRibbon.Pavement> crossingPaintGaps,
   List<RoadRibbon.Approach> approaches
) {
   public static final int ESTATE_LEFT = -2;
   public static final int ESTATE_RIGHT = 2;
   public static final int ESTATE_BOTH = 3;

   public RoadRibbon(
      List<RoadRibbon.Station> stations,
      List<CycleUnderpass.Span> spans,
      List<RoadRibbon.CurbRamp> ramps,
      int start,
      int end,
      List<RoadRibbon.Pavement> plain,
      List<RoadRibbon.Pavement> gaps
   ) {
      this(stations, spans, ramps, start, end, plain, gaps, List.of());
   }

   public RoadRibbon(
      List<RoadRibbon.Station> stations, List<CycleUnderpass.Span> spans, List<RoadRibbon.CurbRamp> ramps, int start, int end, List<RoadRibbon.Pavement> plain
   ) {
      this(stations, spans, ramps, start, end, plain, List.of());
   }

   public RoadRibbon(List<RoadRibbon.Station> stations, List<CycleUnderpass.Span> spans, List<RoadRibbon.CurbRamp> ramps, int start, int end) {
      this(stations, spans, ramps, start, end, List.of());
   }

   public RoadRibbon(List<RoadRibbon.Station> stations, List<CycleUnderpass.Span> cycleSpans, List<RoadRibbon.CurbRamp> curbRamps) {
      this(stations, cycleSpans, curbRamps, 0, 0);
   }

   public RoadRibbon(List<RoadRibbon.Station> stations, List<CycleUnderpass.Span> cycleSpans) {
      this(stations, cycleSpans, List.of());
   }

   public RoadRibbon(List<RoadRibbon.Station> stations) {
      this(stations, List.of());
   }

   public RoadRibbon(
      List<RoadRibbon.Station> stations,
      List<CycleUnderpass.Span> cycleSpans,
      List<RoadRibbon.CurbRamp> curbRamps,
      int branchSideAtStart,
      int branchSideAtEnd,
      List<RoadRibbon.Pavement> plainPavement,
      List<RoadRibbon.Pavement> crossingPaintGaps,
      List<RoadRibbon.Approach> approaches
   ) {
      approaches = List.copyOf(approaches);
      plainPavement = List.copyOf(plainPavement);
      stations = List.copyOf(stations);
      cycleSpans = List.copyOf(cycleSpans);
      curbRamps = List.copyOf(curbRamps);
      if (stations.size() < 2) {
         throw new IllegalArgumentException("路段缺少有效里程");
      } else {
         this.stations = stations;
         this.cycleSpans = cycleSpans;
         this.curbRamps = curbRamps;
         this.branchSideAtStart = branchSideAtStart;
         this.branchSideAtEnd = branchSideAtEnd;
         this.plainPavement = plainPavement;
         this.crossingPaintGaps = crossingPaintGaps;
         this.approaches = approaches;
      }
   }

   public RoadRibbon withApproach(RoadRibbon.Approach approach) {
      ArrayList<RoadRibbon.Approach> result = new ArrayList<>(this.approaches);
      result.add(approach);
      return new RoadRibbon(
         this.stations, this.cycleSpans, this.curbRamps, this.branchSideAtStart, this.branchSideAtEnd, this.plainPavement, this.crossingPaintGaps, result
      );
   }

   public static boolean throughEstate(int side) {
      return side == -2 || side == 2 || side == 3;
   }

   public boolean plainBusPavement(double from, double to, double lateral) {
      for (RoadRibbon.Pavement p : this.plainPavement) {
         if (from <= p.to() && to >= p.from() && lateral >= p.left() && lateral <= p.right()) {
            return true;
         }
      }

      return false;
   }

   public RoadRibbon withPlainBusPavement(CrossSection profile, double from, double to, DoublePredicate include) {
      if (!(from >= this.length()) && !(to <= this.stations.get(0).length()) && !(to <= from)) {
         ArrayList<RoadRibbon.Pavement> ranges = new ArrayList<>(this.plainPavement);
         double x = -profile.width() / 2.0;

         for (CrossSection.Band band : profile.bands()) {
            if (band.kind() == CrossSection.Kind.BUS && include.test(x + band.width() / 2.0)) {
               ranges.add(new RoadRibbon.Pavement(from, to, x, x + band.width()));
            }

            x += band.width();
         }

         if (ranges.size() == this.plainPavement.size()) {
            return this;
         } else {
            TreeMap<Double, RoadRibbon.Station> samples = new TreeMap<>();

            for (RoadRibbon.Station s : this.stations) {
               samples.put(s.length(), s);
            }

            for (double cut : new double[]{from, to}) {
               if (cut > this.stations.get(0).length() && cut < this.length()) {
                  samples.put(cut, this.station(cut));
               }
            }

            return new RoadRibbon(
               List.copyOf(samples.values()),
               this.cycleSpans,
               this.curbRamps,
               this.branchSideAtStart,
               this.branchSideAtEnd,
               ranges,
               this.crossingPaintGaps,
               this.approaches
            );
         }
      } else {
         return this;
      }
   }

   public RoadRibbon withBranchSides(int start, int end) {
      return start == this.branchSideAtStart && end == this.branchSideAtEnd
         ? this
         : new RoadRibbon(this.stations, this.cycleSpans, this.curbRamps, start, end, this.plainPavement, this.crossingPaintGaps, this.approaches);
   }

   public RoadRibbon withCrossing(RoadGraph.Segment road, boolean starts, double cut) {
      return this.withCrossing(road, starts, cut, lateral -> true);
   }

   public RoadRibbon withCrossing(RoadGraph.Segment road, boolean starts, double cut, DoublePredicate crosses) {
      double limit = JunctionMarkings.crossingEnd(road, starts, cut);
      if (limit <= cut) {
         return this;
      } else {
         double begin = JunctionMarkings.passageStart(cut, limit);
         double from = starts ? begin : road.ribbon().length() - limit;
         double end = starts ? limit : road.ribbon().length() - begin;
         return !(end > this.length()) && !(from < this.stations.get(0).length()) ? this.withCrossingRange(road.edge().profile(), from, end, crosses) : this;
      }
   }

   public RoadRibbon withCrossingRange(CrossSection profile, double from, double end, DoublePredicate crosses) {
      return this.withCrossingRange(profile, from, end, crosses, false);
   }

   public RoadRibbon withSidewalkLanding(CrossSection profile, double at, int side) {
      double x = -profile.width() / 2.0;

      for (CrossSection.Band band : profile.bands()) {
         double low = x;
         double high = x + band.width();
         x = high;
         if (band.kind() == CrossSection.Kind.WALK && (low + high) * side > 0.0) {
            return this.withCrossingRange(profile, at, at, v -> v > low && v < high, false);
         }
      }

      return this;
   }

   public RoadRibbon withRailOpening(CrossSection profile, double from, double end) {
      return this.withCrossingRange(profile, from, end, x -> true, true);
   }

   public RoadRibbon withDividerOpening(CrossSection profile, double from, double end, String id) {
      double x = -profile.width() / 2.0;

      for (CrossSection.Band band : profile.bands()) {
         double low = x;
         double high = x + band.width();
         x = high;
         if (band.id().equals(id)) {
            return this.withCrossingRange(profile, from, end, v -> v > low && v < high, true);
         }
      }

      return this;
   }

   private RoadRibbon withCrossingRange(CrossSection profile, double from, double end, DoublePredicate crosses, boolean railway) {
      if (!(end + 1.5 <= this.stations.get(0).length()) && !(from - 1.5 >= this.length())) {
         ArrayList<RoadRibbon.CurbRamp> ramps = new ArrayList<>(this.curbRamps);
         ArrayList<RoadRibbon.Pavement> gaps = new ArrayList<>(this.crossingPaintGaps);
         double x = -profile.width() / 2.0;

         for (int i = 0; i < profile.bands().size(); i++) {
            CrossSection.Band band = profile.bands().get(i);
            if (crosses.test(x + band.width() / 2.0)) {
               if (!railway && end > from) {
                  if (!gaps.isEmpty()) {
                     RoadRibbon.Pavement prev = gaps.get(gaps.size() - 1);
                     if (prev.from() == from && prev.to() == end && Math.abs(prev.right() - x) < 1.0E-8) {
                        gaps.set(gaps.size() - 1, new RoadRibbon.Pavement(from, end, prev.left(), x + band.width()));
                     } else {
                        gaps.add(new RoadRibbon.Pavement(from, end, x, x + band.width()));
                     }
                  } else {
                     gaps.add(new RoadRibbon.Pavement(from, end, x, x + band.width()));
                  }
               }

               if (railway) {
                  ramps.add(new RoadRibbon.CurbRamp(x, x + band.width(), from, end, band.height(), true));
               } else if (band.raisedPaving() && band.height() > 0.0) {
                  ramps.add(new RoadRibbon.CurbRamp(x, x + band.width(), from, end, band.height()));
               }

               if (!railway && JunctionMarkings.divider(profile.bands(), i)) {
                  ramps.add(new RoadRibbon.CurbRamp(x, x + band.width(), from, end, band.height(), true));
               }
            }

            x += band.width();
         }

         if (profile.medianConversion().yellow) {
            for (RoadPaint.Line line : RoadPaint.lines(profile)) {
               if (RoadPaint.convertsYellow(profile, line) && crosses.test(line.x())) {
                  ramps.add(new RoadRibbon.CurbRamp(line.x() - 0.32, line.x() + 0.32, from, end, 0.0, true));
               }
            }
         }

         if (ramps.size() == this.curbRamps.size() && gaps.equals(this.crossingPaintGaps)) {
            return this;
         } else {
            TreeMap<Double, RoadRibbon.Station> samples = new TreeMap<>();

            for (RoadRibbon.Station st : this.stations) {
               samples.put(st.length(), st);
            }

            for (double at : new double[]{from - 1.5, from, end, end + 1.5}) {
               if (at > this.stations.get(0).length() && at < this.length()) {
                  samples.put(at, this.station(at));
               }
            }

            return new RoadRibbon(
               List.copyOf(samples.values()),
               this.cycleSpans,
               ramps,
               this.branchSideAtStart,
               this.branchSideAtEnd,
               this.plainPavement,
               List.copyOf(gaps),
               this.approaches
            );
         }
      } else {
         return this;
      }
   }

   public boolean asphaltSurface(CrossSection.Band band, double meter, double lateral) {
      return band.kind() == CrossSection.Kind.BUS && band.material().equals("splineroads:road/bus_asphalt") || this.dividerOpening(meter, lateral, 0.0);
   }

   public String surfaceMaterial(CrossSection.Band band, double meter, double lateral) {
      return this.asphaltSurface(band, meter, lateral) ? "splineroads:road/asphalt" : band.material();
   }

   public boolean dividerOpening(double meter, double lateral, double margin) {
      for (RoadRibbon.CurbRamp ramp : this.curbRamps) {
         if (ramp.divider
            && lateral >= ramp.lateralMin - 1.0E-7
            && lateral <= ramp.lateralMax + 1.0E-7
            && meter >= ramp.from - margin - 1.0E-7
            && meter <= ramp.to + margin + 1.0E-7) {
            return true;
         }
      }

      return false;
   }

   public RoadRibbon.Station band(RoadRibbon.Station s, double lateral) {
      double dy = CycleUnderpass.offset(this.cycleSpans, s.length(), lateral);
      double lower = 0.0;
      double upper = 0.0;

      for (RoadRibbon.CurbRamp ramp : this.curbRamps) {
         double offset = ramp.offset(s.length(), lateral);
         lower = Math.min(lower, offset);
         upper = Math.max(upper, offset);
      }

      dy += lower + upper;
      return dy == 0.0
         ? s
         : new RoadRibbon.Station(
            RoadFixtures.offset(s.center(), 0.0, dy, 0.0), s.rightX(), s.rightZ(), s.length(), s.widthScale(), s.widening(), s.crossGrade()
         );
   }

   public double length() {
      return this.stations.get(this.stations.size() - 1).length();
   }

   public RoadRibbon.Station station(double meters) {
      if (meters <= this.stations.get(0).length()) {
         return this.stations.get(0);
      } else if (meters >= this.length()) {
         return this.stations.get(this.stations.size() - 1);
      } else {
         int lo = 0;
         int hi = this.stations.size() - 1;

         while (hi - lo > 1) {
            int mid = (lo + hi) / 2;
            if (this.stations.get(mid).length() < meters) {
               lo = mid;
            } else {
               hi = mid;
            }
         }

         RoadRibbon.Station a = this.stations.get(lo);
         RoadRibbon.Station b = this.stations.get(hi);
         double f = (meters - a.length()) / (b.length() - a.length());
         double nx = a.rightX() + (b.rightX() - a.rightX()) * f;
         double nz = a.rightZ() + (b.rightZ() - a.rightZ()) * f;
         double len = Math.hypot(nx, nz);
         if (Math.abs(a.rightX() * a.rightX() + a.rightZ() * a.rightZ() - 1.0) > 1.0E-8
            || Math.abs(b.rightX() * b.rightX() + b.rightZ() * b.rightZ() - 1.0) > 1.0E-8) {
            len = 1.0;
         }

         RoadRibbon.Widening wa = a.widening();
         RoadRibbon.Widening wb = b.widening();
         RoadRibbon.Widening widening = wa != null && wb != null ? wa.mix(wb, f) : null;
         return new RoadRibbon.Station(
            a.center().mix(b.center(), f),
            len > 1.0E-9 ? nx / len : a.rightX(),
            len > 1.0E-9 ? nz / len : a.rightZ(),
            meters,
            a.widthScale() + (b.widthScale() - a.widthScale()) * f,
            widening,
            a.crossGrade() + (b.crossGrade() - a.crossGrade()) * f
         );
      }
   }

   public RoadRibbon trim(double begin, double end) {
      if (begin <= 0.0 && end >= this.length()) {
         return this;
      } else if (end <= begin) {
         throw new IllegalArgumentException("路口接入区占满整段道路");
      } else {
         ArrayList<RoadRibbon.Station> result = new ArrayList<>();
         result.add(this.station(begin));

         for (RoadRibbon.Station s : this.stations) {
            if (s.length() > begin + 1.0E-7 && s.length() < end - 1.0E-7) {
               result.add(s);
            }
         }

         result.add(this.station(end));
         return new RoadRibbon(
            result, this.cycleSpans, this.curbRamps, this.branchSideAtStart, this.branchSideAtEnd, this.plainPavement, this.crossingPaintGaps, this.approaches
         );
      }
   }

   public static RoadRibbon of(RoadCurve curve) {
      return of(curve, false, false);
   }

   public static RoadRibbon of(RoadCurve curve, boolean startCut, boolean endCut) {
      RoadRibbon sampled = fromPoints(curve.samples(0.025));
      return sampled.withEndpointFrames(curve, startCut, endCut);
   }

   RoadRibbon withEndpointFrames(RoadCurve curve, boolean startCut, boolean endCut) {
      if (!startCut && !endCut) {
         return this;
      } else {
         ArrayList<RoadRibbon.Station> stations = new ArrayList<>(this.stations());

         for (int end = 0; end <= 1; end++) {
            if (end == 0 ? startCut : endCut) {
               int index = end == 0 ? 0 : stations.size() - 1;
               Point3 direction = curve.tangent(end);
               double length = Math.hypot(direction.x(), direction.z());
               if (length > 1.0E-9) {
                  RoadRibbon.Station s = stations.get(index);
                  stations.set(index, new RoadRibbon.Station(s.center(), -direction.z() / length, direction.x() / length, s.length()));
               }
            }
         }

         return new RoadRibbon(stations);
      }
   }

   public static RoadRibbon fromPoints(List<Point3> points) {
      return fromPoints(points, false);
   }

   static RoadRibbon fromMeasuredPoints(List<Point3> points) {
      return fromPoints(points, true);
   }

   private static RoadRibbon fromPoints(List<Point3> points, boolean measured) {
      ArrayList<RoadRibbon.Station> stations = new ArrayList<>(points.size());
      double distance = 0.0;

      for (int i = 0; i < points.size(); i++) {
         Point3 here = points.get(i);
         Point3 before = points.get(Math.max(0, i - 1));
         Point3 after = points.get(Math.min(points.size() - 1, i + 1));
         if (i > 0) {
            distance += before.distance(here);
         }

         double dx = after.x() - before.x();
         double dz = after.z() - before.z();
         if (measured && i > 0 && i + 1 < points.size()) {
            double ax = here.x() - before.x();
            double az = here.z() - before.z();
            double bx = after.x() - here.x();
            double bz = after.z() - here.z();
            double a = Math.hypot(ax, az);
            double b = Math.hypot(bx, bz);
            if (a < 1.0E-9 || b < 1.0E-9) {
               throw new IllegalArgumentException("道路切线退化，无法定义左右侧");
            }

            dx = b / a * ax + a / b * bx;
            dz = b / a * az + a / b * bz;
         }

         double horizontal = Math.hypot(dx, dz);
         if (horizontal < 1.0E-9) {
            throw new IllegalArgumentException("道路切线退化，无法定义左右侧");
         }

         stations.add(new RoadRibbon.Station(here, -dz / horizontal, dx / horizontal, distance));
      }

      return new RoadRibbon(stations);
   }

   public record Approach(boolean starts, double stop, int side) {
   }

   public record CurbRamp(double lateralMin, double lateralMax, double from, double to, double drop, boolean divider) {
      public CurbRamp(double lateralMin, double lateralMax, double from, double to, double drop) {
         this(lateralMin, lateralMax, from, to, drop, false);
      }

      double offset(double meter, double lateral) {
         if (!(lateral < this.lateralMin) && !(lateral > this.lateralMax)) {
            double outside = Math.max(this.from - meter, meter - this.to);
            return -this.drop * Math.max(0.0, 1.0 - Math.max(0.0, outside) / 1.5);
         } else {
            return 0.0;
         }
      }
   }

   public record Lateral(double from, double to) {
   }

   public record Pavement(double from, double to, double left, double right) {
   }

   public record Station(Point3 center, double rightX, double rightZ, double length, double widthScale, RoadRibbon.Widening widening, double crossGrade) {
      public Station(Point3 center, double rightX, double rightZ, double length, double widthScale, RoadRibbon.Widening widening) {
         this(center, rightX, rightZ, length, widthScale, widening, 0.0);
      }

      public Station(Point3 center, double rightX, double rightZ, double length, double widthScale) {
         this(center, rightX, rightZ, length, widthScale, null);
      }

      public Station(Point3 center, double rightX, double rightZ, double length) {
         this(center, rightX, rightZ, length, 1.0);
      }

      public Point3 at(double offset) {
         double lateral = this.widening == null ? offset * this.widthScale : this.widening.offset(offset);
         return new Point3(this.center.x() + this.rightX * lateral, this.center.y() + lateral * this.crossGrade, this.center.z() + this.rightZ * lateral);
      }
   }

   public record Widening(double left, double right, double extra, double shift, double scale, List<RoadRibbon.Lateral> lateral) {
      public Widening(double left, double right, double extra, double shift, double scale) {
         this(left, right, extra, shift, scale, List.of());
      }

      public Widening(double left, double right, double extra, double shift) {
         this(left, right, extra, shift, 1.0);
      }

      public Widening(double left, double right, double extra) {
         this(left, right, extra, 0.0);
      }

      public Widening(double left, double right, double extra, double shift, double scale, List<RoadRibbon.Lateral> lateral) {
         lateral = List.copyOf(lateral);
         this.left = left;
         this.right = right;
         this.extra = extra;
         this.shift = shift;
         this.scale = scale;
         this.lateral = lateral;
      }

      double offset(double at) {
         if (!this.lateral.isEmpty()) {
            RoadRibbon.Lateral first = this.lateral.get(0);
            if (at <= first.from()) {
               return at + first.to() - first.from();
            } else {
               for (int i = 1; i < this.lateral.size(); i++) {
                  RoadRibbon.Lateral b = this.lateral.get(i);
                  if (!(at > b.from())) {
                     RoadRibbon.Lateral a = this.lateral.get(i - 1);
                     double fraction = (at - a.from()) / (b.from() - a.from());
                     return a.to() + (b.to() - a.to()) * fraction;
                  }
               }

               RoadRibbon.Lateral last = this.lateral.get(this.lateral.size() - 1);
               return at + last.to() - last.from();
            }
         } else {
            double fraction = Math.max(0.0, Math.min(1.0, (at - this.left) / (this.right - this.left)));
            return at * this.scale + this.extra * (fraction - 0.5) + this.shift;
         }
      }

      RoadRibbon.Widening mix(RoadRibbon.Widening other, double fraction) {
         if (this.lateral.isEmpty() && other.lateral.isEmpty()) {
            return new RoadRibbon.Widening(
               this.left,
               this.right,
               this.extra + (other.extra - this.extra) * fraction,
               this.shift + (other.shift - this.shift) * fraction,
               this.scale + (other.scale - this.scale) * fraction
            );
         } else {
            TreeSet<Double> knots = new TreeSet<>();
            if (this.lateral.isEmpty()) {
               knots.add(this.left);
               knots.add(this.right);
            } else {
               this.lateral.forEach(v -> knots.add(v.from()));
            }

            if (other.lateral.isEmpty()) {
               knots.add(other.left);
               knots.add(other.right);
            } else {
               other.lateral.forEach(v -> knots.add(v.from()));
            }

            ArrayList<RoadRibbon.Lateral> mapped = new ArrayList<>(knots.size());

            for (double at : knots) {
               mapped.add(new RoadRibbon.Lateral(at, this.offset(at) + (other.offset(at) - this.offset(at)) * fraction));
            }

            return new RoadRibbon.Widening(this.left, this.right, this.extra + (other.extra - this.extra) * fraction, 0.0, 1.0, mapped);
         }
      }
   }
}
