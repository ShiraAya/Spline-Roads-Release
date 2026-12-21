package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Map.Entry;
import java.util.stream.Collectors;

public final class RoadPaint {
   public static final double SURFACE_LIFT = 0.036;
   public static final int WHITE_COLOR = 16316660;
   public static final String DIRECTION_ARROW_MATERIAL = "splineroads:paint/direction_arrow";
   public static final String CENTRAL_DIVIDER_MATERIAL = "splineroads:paint/central_divider";
   public static final String SYMBOL_MATERIAL = "splineroads:paint/symbol/";
   public static final double APPROACH_SOLID = 12.0;
   private static final String[] BUS_ROWS = new String[]{
      "   ##########   ",
      "  ############  ",
      " ###        ### ",
      " ############## ",
      " ##          ## ",
      "###          ###",
      "###          ###",
      "###          ###",
      " ##          ## ",
      " ############## ",
      " ############## ",
      " ##  ######  ## ",
      " ############## ",
      "  ############  ",
      "  ###      ###  ",
      "  ###      ###  "
   };

   public static boolean dividerPattern(RoadPaint.Pattern p) {
      if (p != null) {
         switch (p) {
            case WHITE:
            case DASH_WHITE:
            case WHITE_SD:
            case WHITE_DS:
            case YELLOW:
            case DASH_YELLOW:
            case YELLOW_SD:
            case YELLOW_DS:
               return true;
         }
      }

      return false;
   }

   public static String material(RoadPaint.Strip strip) {
      if (strip.directionArrow()) {
         return "splineroads:paint/direction_arrow" + (strip.symbol().isEmpty() ? "" : "/" + strip.symbol());
      } else if (!strip.symbol().isEmpty()) {
         return "splineroads:paint/symbol/" + strip.symbol();
      } else {
         return strip.centralDivider() ? "splineroads:paint/central_divider" : "";
      }
   }

   public static boolean directionArrow(RoadForm.Face face) {
      return face.layer() == RoadForm.Layer.PAINT
         && (face.material().equals("splineroads:paint/direction_arrow") || face.material().startsWith("splineroads:paint/direction_arrow/"));
   }

   public static boolean centralDivider(RoadForm.Face face) {
      return face.layer() == RoadForm.Layer.PAINT && face.material().equals("splineroads:paint/central_divider");
   }

   public static boolean savedPaint(RoadForm.Face face) {
      return directionArrow(face) || centralDivider(face) || face.layer() == RoadForm.Layer.PAINT && face.material().startsWith("splineroads:paint/symbol/");
   }

   public static boolean symbolMaterial(String material) {
      return material.startsWith("splineroads:paint/symbol/") || material.startsWith("splineroads:paint/direction_arrow/");
   }

   static String symbolKey(String kind, String lane, double meter) {
      return kind + "_" + Integer.toUnsignedString(lane.hashCode(), 16) + "_" + Long.toHexString(Math.round(meter * 1000000.0));
   }

   static double area(Point3 a, Point3 b, Point3 c) {
      return Math.abs((b.x() - a.x()) * (c.z() - a.z()) - (b.z() - a.z()) * (c.x() - a.x())) * 0.5;
   }

   static double area(RoadPaint.Strip s) {
      Point3 a = s.a().at(s.left());
      Point3 b = s.a().at(s.right());
      Point3 c = s.b().at(s.right());
      Point3 d = s.b().at(s.left());
      return area(a, b, c) + area(a, c, d);
   }

   static List<RoadPaint.Strip> completeSymbols(List<RoadPaint.Strip> original, List<RoadPaint.Strip> clipped) {
      HashMap<String, Double> expected = new HashMap<>();
      HashMap<String, Double> actual = new HashMap<>();

      for (RoadPaint.Strip s : original) {
         if (!s.symbol().isEmpty()) {
            expected.merge(s.symbol(), area(s), Double::sum);
         }
      }

      if (expected.isEmpty()) {
         return clipped;
      } else {
         for (RoadPaint.Strip sx : clipped) {
            if (!sx.symbol().isEmpty()) {
               actual.merge(sx.symbol(), area(sx), Double::sum);
            }
         }

         HashSet<String> missing = new HashSet<>();
         expected.forEach((key, value) -> {
            if (actual.getOrDefault(key, 0.0) < value - Math.max(1.0E-8, value * 1.0E-6)) {
               missing.add(key);
            }
         });
         return missing.isEmpty() ? clipped : clipped.stream().filter(sxx -> !missing.contains(sxx.symbol())).toList();
      }
   }

   static List<RoadForm.Face> completeFaces(List<RoadForm.Face> original, List<RoadForm.Face> clipped) {
      HashMap<String, Double> expected = new HashMap<>();
      HashMap<String, Double> actual = new HashMap<>();

      for (RoadForm.Face face : original) {
         if (face.layer() == RoadForm.Layer.PAINT && symbolMaterial(face.material())) {
            expected.merge(face.material(), area(face.a(), face.b(), face.c()), Double::sum);
         }
      }

      if (expected.isEmpty()) {
         return clipped;
      } else {
         for (RoadForm.Face facex : clipped) {
            if (expected.containsKey(facex.material())) {
               actual.merge(facex.material(), area(facex.a(), facex.b(), facex.c()), Double::sum);
            }
         }

         HashSet<String> incomplete = new HashSet<>();
         expected.forEach((key, value) -> {
            if (actual.getOrDefault(key, 0.0) < value - Math.max(1.0E-8, value * 1.0E-6)) {
               incomplete.add(key);
            }
         });
         return incomplete.isEmpty() ? clipped : clipped.stream().filter(f -> !incomplete.contains(f.material())).toList();
      }
   }

   static double approachEnd(double stop) {
      return stop + 0.225 + 12.0;
   }

   static List<RoadPaint.Strip> approachStrips(RoadGraph.Segment road, RoadRibbon path, List<RoadPaint.Strip> source, boolean starts, double stop) {
      return approachStrips(road, path, source, starts, stop, 0);
   }

   private static ArrayList<RoadPaint.Strip> approachStrips(
      RoadGraph.Segment road, RoadRibbon path, List<RoadPaint.Strip> source, boolean starts, double stop, int side
   ) {
      ArrayList<RoadPaint.Strip> result = new ArrayList<>(source);
      CrossSection profile = road.edge().profile();
      double lo = Math.max(path.stations().get(0).length(), starts ? stop + 0.225 : stop - 0.225 - 12.0);
      double hi = Math.min(path.length(), starts ? stop + 0.225 + 12.0 : stop - 0.225);
      if (hi <= lo + 1.0E-7) {
         return result;
      } else {
         CrossSection.Flow incoming = starts ? CrossSection.Flow.REVERSE : CrossSection.Flow.FORWARD;

         for (RoadPaint.Line line : lines(profile)) {
            if (dividerFlow(profile, line.key()) == incoming && (side == 0 || !(side * line.x() <= 0.0))) {
               RoadPaint.Style style = profile.markings().getOrDefault(line.key(), line.standard());
               if (style.pattern() != RoadPaint.Pattern.NONE) {
                  ArrayList<RoadPaint.DividerSpan> available = new ArrayList<>();
                  available.add(new RoadPaint.DividerSpan(lo, hi));

                  for (RoadPaint.Range range : style.ranges()) {
                     exclude(available, range.from() - road.edge().paintPhase(), range.to() - road.edge().paintPhase());
                  }

                  for (RoadPaint.DividerSpan crossing : RailCrossings.localWindows(road.edge())) {
                     exclude(available, crossing.from() - 1.7, crossing.to() + 1.7);
                  }

                  for (RoadRibbon.Pavement gap : path.crossingPaintGaps()) {
                     if (line.x() >= gap.left() && line.x() <= gap.right()) {
                        exclude(available, gap.from(), gap.to());
                     }
                  }

                  for (RoadPaint.DividerSpan span : available) {
                     clearDivider(result, path, line, style, span.from(), span.to());
                     List<RoadRibbon.Station> rows = path.stations();

                     for (int i = 1; i < rows.size(); i++) {
                        double a = Math.max(span.from(), rows.get(i - 1).length());
                        double b = Math.min(span.to(), rows.get(i).length());
                        if (b > a) {
                           result.add(strip(path.station(a), path.station(b), line.x(), style, line));
                        }
                     }
                  }
               }
            }
         }

         return result;
      }
   }

   private static void exclude(List<RoadPaint.DividerSpan> spans, double from, double to) {
      ArrayList<RoadPaint.DividerSpan> kept = new ArrayList<>();

      for (RoadPaint.DividerSpan span : spans) {
         if (!(to <= span.from()) && !(from >= span.to())) {
            if (from > span.from()) {
               kept.add(new RoadPaint.DividerSpan(span.from(), from));
            }

            if (to < span.to()) {
               kept.add(new RoadPaint.DividerSpan(to, span.to()));
            }
         } else {
            kept.add(span);
         }
      }

      spans.clear();
      spans.addAll(kept);
   }

   static List<RoadPaint.Strip> outsidePaintGaps(List<RoadPaint.Strip> strips, RoadRibbon path, List<RoadRibbon.Pavement> gaps) {
      for (RoadRibbon.Pavement gap : gaps) {
         ArrayList<RoadPaint.Strip> outside = new ArrayList<>();

         for (RoadPaint.Strip s : strips) {
            double mid = (s.left() + s.right()) / 2.0;
            if (!(mid < gap.left()) && !(mid > gap.right()) && !(s.b().length() <= gap.from()) && !(s.a().length() >= gap.to())) {
               if (s.a().length() < gap.from()) {
                  outside.add(
                     new RoadPaint.Strip(
                        s.a(), path.station(gap.from()), s.left(), s.right(), s.lift(), s.color(), s.directionArrow(), s.centralDivider(), s.symbol()
                     )
                  );
               }

               if (s.b().length() > gap.to()) {
                  outside.add(
                     new RoadPaint.Strip(
                        path.station(gap.to()), s.b(), s.left(), s.right(), s.lift(), s.color(), s.directionArrow(), s.centralDivider(), s.symbol()
                     )
                  );
               }
            } else {
               outside.add(s);
            }
         }

         strips = outside;
      }

      return strips;
   }

   static CrossSection within(CrossSection profile, double from, double to) {
      if (profile.markings().values().stream().allMatch(s -> s.ranges().isEmpty())) {
         return profile;
      } else {
         HashMap<String, RoadPaint.Style> next = new HashMap<>(profile.markings());

         for (RoadPaint.Line line : lines(profile)) {
            RoadPaint.Style style = next.get(line.key());
            if (style != null && !style.ranges().isEmpty()) {
               ArrayList<RoadPaint.Range> ranges = new ArrayList<>();

               for (RoadPaint.Range r : style.ranges()) {
                  double a = Math.max(from, r.from());
                  double b = Math.min(to, r.to());
                  if (b > a) {
                     ranges.add(new RoadPaint.Range(a, b, r.pattern()));
                  }
               }

               RoadPaint.Style clipped = new RoadPaint.Style(style.pattern(), style.width(), ranges);
               if (clipped.equals(line.standard())) {
                  next.remove(line.key());
               } else {
                  next.put(line.key(), clipped);
               }
            }
         }

         return profile.withMarkings(next);
      }
   }

   private static boolean motor(CrossSection.Band b) {
      return b.kind() == CrossSection.Kind.MOTOR || b.kind() == CrossSection.Kind.BUS;
   }

   public static boolean hasAuthoredLines(RoadGraph.Edge e) {
      return e.rail().sources().isEmpty()
         && e.toll() == null
         && (e.interchange() == null || !e.interchange().junctionFill())
         && (e.form() == null || !e.form().classic() && e.form().faces().isEmpty());
   }

   public static CrossSection.Flow dividerFlow(CrossSection profile, String key) {
      List<CrossSection.Band> bands = profile.bands();

      for (int i = 1; i < bands.size(); i++) {
         CrossSection.Band a = bands.get(i - 1);
         CrossSection.Band b = bands.get(i);
         if (motor(a) && motor(b) && a.direction() != CrossSection.Flow.NONE && a.direction() == b.direction() && lineKey(a, b).equals(key)) {
            return a.direction();
         }
      }

      return CrossSection.Flow.NONE;
   }

   private static String lineKey(CrossSection.Band a, CrossSection.Band b) {
      return a.id().compareTo(b.id()) < 0 ? a.id() + "/" + b.id() : b.id() + "/" + a.id();
   }

   public static List<RoadPaint.Line> lines(CrossSection profile) {
      ArrayList<RoadPaint.Line> list = new ArrayList<>();
      List<CrossSection.Band> bands = profile.bands();
      if (bands.stream().noneMatch(RoadPaint::motor)) {
         return list;
      } else {
         double x = -profile.width() / 2.0;
         CrossSection.Band before = null;

         for (CrossSection.Band band : bands) {
            if (before != null) {
               boolean l = motor(before);
               boolean r = motor(band);
               double h = Math.max(before.height(), band.height());
               String key = lineKey(before, band);
               if (l && r) {
                  boolean opposite = before.direction() != band.direction();
                  RoadPaint.Pattern p = opposite
                     ? (profile.dashedCenter() ? RoadPaint.Pattern.DASH_YELLOW : RoadPaint.Pattern.DOUBLE_YELLOW)
                     : RoadPaint.Pattern.DASH_WHITE;
                  list.add(new RoadPaint.Line(key, opposite ? "中央标线" : "车道分界线", x, h, new RoadPaint.Style(p, opposite && !profile.dashedCenter() ? 0.1 : 0.12)));
               } else if (l || r) {
                  CrossSection.Band other = l ? band : before;
                  double outward = l ? 1.0 : -1.0;
                  double shift = other.kind() == CrossSection.Kind.SHOULDER ? 0.0 : -outward * 0.12;
                  boolean narrow = other.kind() == CrossSection.Kind.SHOULDER
                     && other.width() <= 0.55
                     && Math.abs(other.height() - (l ? before.height() : band.height())) < 1.0E-7;
                  if (narrow) {
                     int otherIndex = bands.indexOf(other);
                     int outside = otherIndex + (l ? 1 : -1);
                     if (outside < 0 || outside >= bands.size()) {
                        before = band;
                        x += band.width();
                        continue;
                     }

                     shift = outward * Math.max(0.0, other.width() - 0.2);
                  }

                  list.add(
                     new RoadPaint.Line(
                        key, "车道边线", x + shift, l ? before.height() : band.height(), new RoadPaint.Style(RoadPaint.Pattern.WHITE, narrow ? 0.15 : 0.12)
                     )
                  );
               }
            }

            before = band;
            x += band.width();
         }

         for (int side : new int[]{-1, 1}) {
            int i = side < 0 ? 0 : bands.size() - 1;
            CrossSection.Band b = bands.get(i);
            if (b.kind() == CrossSection.Kind.SHOULDER || motor(b)) {
               list.add(
                  new RoadPaint.Line(
                     "outer:" + b.id(),
                     side < 0 ? "左侧边缘线" : "右侧边缘线",
                     side * (profile.width() / 2.0 - Math.min(0.2, b.width() / 2.0)),
                     b.height(),
                     new RoadPaint.Style(RoadPaint.Pattern.WHITE, 0.15)
                  )
               );
            }
         }

         list.sort(Comparator.comparingDouble(RoadPaint.Line::x));
         return List.copyOf(list);
      }
   }

   public static List<RoadPaint.Strip> strips(RoadGraph.Segment segment, RoadRibbon full, RoadRibbon clipped) {
      return strips(segment, full, clipped, RailCrossings.localWindows(segment.edge()));
   }

   public static List<RoadPaint.Strip> strips(RoadGraph.Segment segment, RoadRibbon full, RoadRibbon clipped, List<RoadPaint.DividerSpan> windows) {
      if (segment.edge().interchange() != null && segment.edge().interchange().junctionFill()) {
         return List.of();
      } else {
         RoadGraph.Edge edge = segment.edge();
         if (edge.toll() != null) {
            return TollMarkings.build(segment, full, clipped);
         } else {
            ArrayList<RoadPaint.Strip> strips = new ArrayList<>(strips(clipped, edge.profile(), edge.paintPhase(), edge));
            double cutA = clipped.stations().get(0).length();
            double cutB = full.length() - clipped.length();
            if (RoadRibbon.throughEstate(clipped.branchSideAtStart())) {
               cutA = 0.0;
            }

            if (RoadRibbon.throughEstate(clipped.branchSideAtEnd())) {
               cutB = 0.0;
            }

            if (cutA > 1.0E-5 || cutB > 1.0E-5) {
               HashMap<Double, CrossSection.Flow> dividers = new HashMap<>();
               List<CrossSection.Band> bands = edge.profile().bands();
               double boundary = -edge.profile().width() / 2.0;

               for (int i = 1; i < bands.size(); i++) {
                  CrossSection.Band previous = bands.get(i - 1);
                  boundary += previous.width();
                  if (motor(previous) && motor(bands.get(i)) && previous.direction() == bands.get(i).direction()) {
                     dividers.put(boundary, previous.direction());
                  }
               }

               ArrayList<RoadPaint.Strip> trimmed = new ArrayList<>();
               int sideA = clipped.branchSideAtStart();
               int sideB = clipped.branchSideAtEnd();
               double first = cutA > 1.0E-5 && sideA == 0 ? JunctionMarkings.crossingEnd(segment, true, cutA) : cutA;
               double last = full.length() - (cutB > 1.0E-5 && sideB == 0 ? JunctionMarkings.crossingEnd(segment, false, cutB) : cutB);
               double stopA = sideA == 0 ? JunctionMarkings.stopDistance(segment, true, cutA) : cutA + 0.225;
               double stopB = sideB == 0 ? JunctionMarkings.stopDistance(segment, false, cutB) : cutB + 0.225;

               for (RoadPaint.Strip line : strips) {
                  double center = (line.left() + line.right()) / 2.0;
                  double lo = Math.max(first, line.a().length());
                  double hi = Math.min(last, line.b().length());

                  for (Entry<Double, CrossSection.Flow> entry : dividers.entrySet()) {
                     if (Math.abs(entry.getKey() - center) < 0.45) {
                        if (cutA > 1.0E-5 && (sideA == 0 || sideA * center > 0.0) && entry.getValue() == CrossSection.Flow.REVERSE) {
                           lo = Math.max(lo, stopA + 0.225 + 12.0);
                        }

                        if (cutB > 1.0E-5 && (sideB == 0 || sideB * center > 0.0) && entry.getValue() == CrossSection.Flow.FORWARD) {
                           hi = Math.min(hi, full.length() - stopB - 0.225 - 12.0);
                        }
                     }
                  }

                  if (hi > lo + 1.0E-6) {
                     trimmed.add(
                        new RoadPaint.Strip(
                           clipped.station(lo),
                           clipped.station(hi),
                           line.left(),
                           line.right(),
                           line.lift(),
                           line.color(),
                           line.directionArrow(),
                           line.centralDivider(),
                           line.symbol()
                        )
                     );
                  }
               }

               for (RoadPaint.Line line : lines(edge.profile())) {
                  CrossSection.Flow flow = dividers.get(line.x());
                  if (flow != null) {
                     boolean start = flow == CrossSection.Flow.REVERSE;
                     double cut = start ? cutA : cutB;
                     if (!(cut < 1.0E-5)) {
                        RoadPaint.Style style = edge.profile().markings().getOrDefault(line.key(), line.standard());
                        if (style.pattern() != RoadPaint.Pattern.NONE) {
                           int side = start ? sideA : sideB;
                           if (side == 0 || !(side * line.x() <= 0.0)) {
                              double end = (start ? stopA : stopB) + 0.225;
                              double lo = start ? end : full.length() - end - 12.0;
                              double hi = start ? end + 12.0 : full.length() - end;
                              List<RoadRibbon.Station> stations = clipped.stations();

                              for (int ix = 1; ix < stations.size(); ix++) {
                                 double a = Math.max(lo, stations.get(ix - 1).length());
                                 double b = Math.min(hi, stations.get(ix).length());
                                 if (b > a) {
                                    trimmed.add(strip(clipped.station(a), clipped.station(b), line.x(), style, line));
                                 }
                              }
                           }
                        }
                     }
                  }
               }

               strips = trimmed;
            }

            for (RoadRibbon.Approach lead : clipped.approaches()) {
               strips = approachStrips(segment, clipped, strips, lead.starts(), lead.stop(), lead.side());
            }

            if (!windows.isEmpty()) {
               railApproaches(strips, segment, full, clipped, windows);
            }

            applyRanges(strips, segment, full, clipped, windows);
            busSymbols(strips, clipped, edge.profile(), edge.paintPhase());
            List<RoadPaint.Strip> guidance = CurveGuidance.paint(segment, clipped);
            strips.addAll(guidance);
            List<RoadPaint.Strip> symbols = List.copyOf(strips);
            strips = new ArrayList<>(outsidePaintGaps(strips, clipped, clipped.crossingPaintGaps()));
            List<RoadPaint.Strip> visible = (List<RoadPaint.Strip>)(windows.isEmpty() ? strips : outsideRailWindows(strips, clipped, windows));
            List<RoadPaint.Strip> lines = shoulderOutlines(
               segment, withoutCollapsedDividers(TerminalMarkings.apply(edge, clipped, visible), clipped, edge.profile())
            );
            List<RoadPaint.Strip> paint = withDirectionArrows(
               segment, clipped, completeSymbols(symbols, LaneReservationPaint.apply(segment, clipped, lines)), windows
            );
            return guidance.isEmpty() ? paint : CurveGuidance.keepCenterPaint(paint);
         }
      }
   }

   private static List<RoadPaint.Strip> outsideRailWindows(List<RoadPaint.Strip> strips, RoadRibbon clipped, List<RoadPaint.DividerSpan> windows) {
      ArrayList<RoadPaint.Strip> visible = new ArrayList<>();

      for (RoadPaint.Strip stripe : strips) {
         double begin = stripe.a().length();
         double end = stripe.b().length();
         if (!stripe.symbol().isEmpty()) {
            boolean blocked = false;

            for (RoadPaint.DividerSpan c : windows) {
               if (c.to() + 1.7 > begin && c.from() - 1.7 < end) {
                  blocked = true;
                  break;
               }
            }

            if (!blocked) {
               visible.add(stripe);
            }
         } else {
            for (RoadPaint.DividerSpan cx : windows) {
               if (!(cx.to() + 1.7 <= begin) && !(cx.from() - 1.7 >= end)) {
                  if (cx.from() - 1.7 > begin) {
                     visible.add(
                        new RoadPaint.Strip(
                           clipped.station(begin),
                           clipped.station(cx.from() - 1.7),
                           stripe.left(),
                           stripe.right(),
                           stripe.lift(),
                           stripe.color(),
                           stripe.directionArrow(),
                           stripe.centralDivider(),
                           stripe.symbol()
                        )
                     );
                  }

                  begin = Math.max(begin, cx.to() + 1.7);
               }
            }

            if (begin < end) {
               visible.add(
                  new RoadPaint.Strip(
                     clipped.station(begin),
                     stripe.b(),
                     stripe.left(),
                     stripe.right(),
                     stripe.lift(),
                     stripe.color(),
                     stripe.directionArrow(),
                     stripe.centralDivider(),
                     stripe.symbol()
                  )
               );
            }
         }
      }

      return visible;
   }

   private static List<RoadPaint.Strip> shoulderOutlines(RoadGraph.Segment road, List<RoadPaint.Strip> source) {
      Set<String> tapered = road.edge().tapers().stream().filter(LaneTapers.Span::shoulder).map(LaneTapers.Span::lane).collect(Collectors.toSet());
      if (tapered.isEmpty()) {
         return source;
      } else {
         CrossSection profile = road.edge().profile();
         List<RoadPaint.Line> lines = lines(profile).stream().filter(l -> l.key().startsWith("outer:") && tapered.contains(l.key().substring(6))).toList();
         if (lines.isEmpty()) {
            return source;
         } else {
            ArrayList<RoadPaint.Strip> result = new ArrayList<>();

            for (RoadPaint.Strip stripe : source) {
               if (!stripe.symbol().isEmpty()) {
                  result.add(stripe);
               } else {
                  double center = (stripe.left() + stripe.right()) / 2.0;
                  RoadPaint.Line line = lines.stream().filter(l -> Math.abs(l.x() - center) < 1.0E-7).findFirst().orElse(null);
                  if (line == null) {
                     result.add(stripe);
                  } else {
                     int side = line.x() < 0.0 ? -1 : 1;
                     double half = profile.width() / 2.0;
                     double inset = half - Math.abs(line.x());
                     result.add(
                        new RoadPaint.Strip(
                           physicalOutline(stripe.a(), center, side, half, inset),
                           physicalOutline(stripe.b(), center, side, half, inset),
                           stripe.left(),
                           stripe.right(),
                           stripe.lift(),
                           stripe.color(),
                           stripe.directionArrow(),
                           stripe.centralDivider(),
                           stripe.symbol()
                        )
                     );
                  }
               }
            }

            return List.copyOf(result);
         }
      }
   }

   private static RoadRibbon.Station physicalOutline(RoadRibbon.Station row, double center, int side, double half, double inset) {
      double n = Math.hypot(row.rightX(), row.rightZ());
      if (n < 1.0E-9) {
         return row;
      } else {
         double rx = row.rightX() / n;
         double rz = row.rightZ() / n;
         double grade = row.crossGrade() / n;
         Point3 edge = row.at(side * half);
         double offset = side * inset + center;
         Point3 origin = edge.sub(new Point3(rx * offset, grade * offset, rz * offset));
         return new RoadRibbon.Station(origin, rx, rz, row.length(), 1.0, null, grade);
      }
   }

   private static List<RoadPaint.Strip> withoutCollapsedDividers(List<RoadPaint.Strip> source, RoadRibbon path, CrossSection profile) {
      record Boundary(double x, double left, double right) {
      }

      if (path.stations().stream().noneMatch(r -> r.widening() != null && !r.widening().lateral().isEmpty())) {
         return source;
      } else {
         ArrayList<Boundary> candidates = new ArrayList<>();
         List<CrossSection.Band> bands = profile.bands();
         double x = -profile.width() / 2.0;

         for (int i = 1; i < bands.size(); i++) {
            CrossSection.Band a = bands.get(i - 1);
            CrossSection.Band b = bands.get(i);
            x += a.width();
            if (motor(a) && motor(b)) {
               candidates.add(new Boundary(x, x - a.width(), x + b.width()));
            }
         }

         if (candidates.isEmpty()) {
            return source;
         } else {
            ArrayList<RoadPaint.Strip> result = new ArrayList<>();

            for (RoadPaint.Strip stripe : source) {
               if (!stripe.symbol().isEmpty()) {
                  result.add(stripe);
               } else {
                  boolean hidden = false;
                  double center = (stripe.left() + stripe.right()) / 2.0;
                  Iterator var13 = candidates.iterator();

                  while (true) {
                     if (var13.hasNext()) {
                        Boundary line = (Boundary)var13.next();
                        if (Math.abs(center - line.x()) > 0.45) {
                           continue;
                        }

                        RoadRibbon.Station a = stripe.a();
                        RoadRibbon.Station b = stripe.b();
                        boolean left = a.at(line.x()).distance(a.at(line.left())) < 1.0E-5 && b.at(line.x()).distance(b.at(line.left())) < 1.0E-5;
                        boolean right = a.at(line.x()).distance(a.at(line.right())) < 1.0E-5 && b.at(line.x()).distance(b.at(line.right())) < 1.0E-5;
                        if (!left && !right) {
                           continue;
                        }

                        hidden = true;
                     }

                     if (!hidden) {
                        result.add(stripe);
                     }
                     break;
                  }
               }
            }

            return List.copyOf(result);
         }
      }
   }

   public static RoadRibbon dividerPath(RoadRibbon full, RoadRibbon path) {
      boolean head = RoadRibbon.throughEstate(path.branchSideAtStart());
      boolean tail = RoadRibbon.throughEstate(path.branchSideAtEnd());
      if (!head && !tail) {
         return path;
      } else {
         ArrayList<RoadRibbon.Station> stations = new ArrayList<>();
         if (head) {
            for (RoadRibbon.Station row : full.stations()) {
               if (row.length() < path.stations().get(0).length() - 1.0E-7) {
                  stations.add(row);
               }
            }
         }

         stations.addAll(path.stations());
         if (tail) {
            for (RoadRibbon.Station rowx : full.stations()) {
               if (rowx.length() > path.length() + 1.0E-7) {
                  stations.add(rowx);
               }
            }
         }

         return new RoadRibbon(
            stations,
            path.cycleSpans(),
            path.curbRamps(),
            path.branchSideAtStart(),
            path.branchSideAtEnd(),
            path.plainPavement(),
            path.crossingPaintGaps(),
            path.approaches()
         );
      }
   }

   public static List<RoadPaint.DividerSpan> dividerSpans(RoadGraph.Segment road, RoadRibbon full, RoadRibbon path, RoadPaint.Line line) {
      return dividerSpans(road, full, path, line, RailCrossings.localWindows(road.edge()));
   }

   private static List<RoadPaint.DividerSpan> dividerSpans(
      RoadGraph.Segment road, RoadRibbon full, RoadRibbon path, RoadPaint.Line line, List<RoadPaint.DividerSpan> windows
   ) {
      CrossSection.Flow flow = dividerFlow(road.edge().profile(), line.key());
      if (flow == CrossSection.Flow.NONE) {
         return List.of();
      } else {
         double cutA = path.stations().get(0).length();
         double cutB = full.length() - path.length();
         double from = cutA;
         double to = path.length();
         if (cutA > 1.0E-5 && path.branchSideAtStart() == 0) {
            from = JunctionMarkings.crossingEnd(road, true, cutA);
         }

         if (cutB > 1.0E-5 && path.branchSideAtEnd() == 0) {
            to = full.length() - JunctionMarkings.crossingEnd(road, false, cutB);
         }

         if (cutA > 1.0E-5
            && !RoadRibbon.throughEstate(path.branchSideAtStart())
            && flow == CrossSection.Flow.REVERSE
            && path.branchSideAtStart() * line.x() >= 0.0) {
            from = Math.max(from, (path.branchSideAtStart() == 0 ? JunctionMarkings.stopDistance(road, true, cutA) : cutA + 0.225) + 0.225);
         }

         if (cutB > 1.0E-5
            && !RoadRibbon.throughEstate(path.branchSideAtEnd())
            && flow == CrossSection.Flow.FORWARD
            && path.branchSideAtEnd() * line.x() >= 0.0) {
            to = Math.min(to, full.length() - (path.branchSideAtEnd() == 0 ? JunctionMarkings.stopDistance(road, false, cutB) : cutB + 0.225) - 0.225);
         }

         ArrayList<RoadPaint.DividerSpan> spans = new ArrayList<>();

         for (RoadPaint.DividerSpan crossing : windows) {
            if (!(crossing.to() + 1.7 <= from) && !(crossing.from() - 1.7 >= to)) {
               if (crossing.from() - 1.7 > from) {
                  spans.add(new RoadPaint.DividerSpan(from, crossing.from() - 1.7));
               }

               from = Math.max(from, crossing.to() + 1.7);
            }
         }

         if (to > from) {
            spans.add(new RoadPaint.DividerSpan(from, to));
         }

         return List.copyOf(spans);
      }
   }

   private static void clearDivider(List<RoadPaint.Strip> result, RoadRibbon path, RoadPaint.Line line, RoadPaint.Style style, double lo, double hi) {
      ArrayList<RoadPaint.Strip> ends = new ArrayList<>();
      result.removeIf(
         s -> {
            double offset = Math.abs((s.left() + s.right()) / 2.0 - line.x());
            if ((!(offset > 1.0E-6) || !(Math.abs(offset - (0.09 + style.width() / 2.0)) > 1.0E-6)) && !(s.a().length() >= hi) && !(s.b().length() <= lo)) {
               if (s.a().length() < lo) {
                  ends.add(
                     new RoadPaint.Strip(s.a(), path.station(lo), s.left(), s.right(), s.lift(), s.color(), s.directionArrow(), s.centralDivider(), s.symbol())
                  );
               }

               if (s.b().length() > hi) {
                  ends.add(
                     new RoadPaint.Strip(path.station(hi), s.b(), s.left(), s.right(), s.lift(), s.color(), s.directionArrow(), s.centralDivider(), s.symbol())
                  );
               }

               return true;
            } else {
               return false;
            }
         }
      );
      result.addAll(ends);
   }

   private static void railApproaches(
      List<RoadPaint.Strip> result, RoadGraph.Segment road, RoadRibbon full, RoadRibbon path, List<RoadPaint.DividerSpan> windows
   ) {
      CrossSection profile = road.edge().profile();

      for (RoadPaint.Line line : lines(profile)) {
         CrossSection.Flow flow = dividerFlow(profile, line.key());
         RoadPaint.Style style = profile.markings().getOrDefault(line.key(), line.standard());
         if (flow != CrossSection.Flow.NONE && style.pattern() != RoadPaint.Pattern.NONE) {
            List<RoadPaint.DividerSpan> available = dividerSpans(road, full, path, line, windows);

            for (RoadPaint.DividerSpan crossing : windows) {
               boolean forward = flow == CrossSection.Flow.FORWARD;
               double stop = forward ? crossing.from() - 1.7 : crossing.to() + 1.7;

               for (RoadPaint.DividerSpan span : available) {
                  double lo = Math.max(span.from(), forward ? stop - 12.0 : stop);
                  double hi = Math.min(span.to(), forward ? stop : stop + 12.0);
                  if (!(hi <= lo)) {
                     clearDivider(result, path, line, style, lo, hi);
                     List<RoadRibbon.Station> stations = path.stations();

                     for (int k = 1; k < stations.size(); k++) {
                        double a = Math.max(lo, stations.get(k - 1).length());
                        double b = Math.min(hi, stations.get(k).length());
                        if (b > a) {
                           result.add(strip(path.station(a), path.station(b), line.x(), style, line));
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static void applyRanges(
      ArrayList<RoadPaint.Strip> result, RoadGraph.Segment road, RoadRibbon full, RoadRibbon path, List<RoadPaint.DividerSpan> windows
   ) {
      RoadGraph.Edge edge = road.edge();
      CrossSection profile = edge.profile();
      if (!profile.markings().values().stream().noneMatch(s -> !s.ranges().isEmpty())) {
         for (RoadPaint.Line line : lines(profile)) {
            RoadPaint.Style style = profile.markings().get(line.key());
            if (style != null && !style.ranges().isEmpty()) {
               CrossSection.Flow flow = dividerFlow(profile, line.key());
               if (flow != CrossSection.Flow.NONE) {
                  for (RoadPaint.DividerSpan span : dividerSpans(road, full, path, line, windows)) {
                     for (RoadPaint.Range range : style.ranges()) {
                        double lo = Math.max(span.from(), range.from() - edge.paintPhase());
                        double hi = Math.min(span.to(), range.to() - edge.paintPhase());
                        if (!(hi <= lo + 1.0E-7)) {
                           clearDivider(result, path, line, style, lo, hi);
                           RoadPaint.Pattern pat = range.pattern();
                           RoadPaint.Style ink = new RoadPaint.Style(pat, style.width());

                           for (int i = 0; i < pat.strokes.size(); i++) {
                              double x = line.x()
                                 + (
                                    pat.strokes.size() == 1
                                       ? 0.0
                                       : (i == 0 ? -1 : 1) * (0.09 + style.width() / 2.0) * (flow == CrossSection.Flow.REVERSE ? -1 : 1)
                                 );
                              List<RoadRibbon.Station> stations = path.stations();

                              for (int k = 1; k < stations.size(); k++) {
                                 double a = Math.max(lo, stations.get(k - 1).length());
                                 double b = Math.min(hi, stations.get(k).length());
                                 if (b > a) {
                                    stroke(result, path, line, ink, x, pat.strokes.get(i), a, b, edge.paintPhase());
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static void stroke(
      List<RoadPaint.Strip> out,
      RoadRibbon path,
      RoadPaint.Line line,
      RoadPaint.Style style,
      double x,
      RoadPaint.Stroke stroke,
      double a,
      double b,
      double phase
   ) {
      if (stroke == RoadPaint.Stroke.SOLID) {
         out.add(strip(path.station(a), path.station(b), x, style, line));
      } else {
         double first = a;

         while (first < b - 1.0E-8) {
            double d = first + phase;
            double cycle = d - 6.0 * Math.floor(d / 6.0);
            if (cycle > 5.99999999) {
               cycle = 0.0;
            }

            boolean on = cycle < 2.99999999;
            double last = Math.min(b, first + (on ? 3 : 6) - cycle);
            if (last <= first) {
               break;
            }

            if (on) {
               out.add(strip(path.station(first), path.station(last), x, style, line));
            }

            first = last;
         }
      }
   }

   static List<RoadPaint.Strip> estatePaint(RoadGraph.Segment road, RoadRibbon path) {
      RoadGraph.Edge e = road.edge();
      ArrayList<RoadPaint.Strip> stripes = new ArrayList<>(strips(path, e.profile(), e.paintPhase(), e));
      RoadRibbon through = path.withBranchSides(3, 3);
      applyRanges(stripes, road, through, through, List.of());
      return withoutCollapsedDividers(stripes, path, e.profile());
   }

   static boolean internalMarking(CrossSection profile, double offset) {
      boolean left = false;
      boolean right = false;
      double x = -profile.width() / 2.0;

      for (CrossSection.Band band : profile.bands()) {
         double mid = x + band.width() / 2.0;
         if (motor(band)) {
            if (mid < offset) {
               left = true;
            }

            if (mid > offset) {
               right = true;
            }
         }

         x += band.width();
      }

      return left && right;
   }

   public static List<RoadPaint.Strip> strips(RoadRibbon ribbon, CrossSection profile, double phase) {
      return withoutCollapsedDividers(strips(ribbon, profile, phase, null), ribbon, profile);
   }

   static boolean convertsYellow(CrossSection profile, RoadPaint.Line line) {
      return profile.medianConversion().yellow
         && line.name().equals("中央标线")
         && profile.markings().getOrDefault(line.key(), line.standard()).pattern() == RoadPaint.Pattern.DOUBLE_YELLOW;
   }

   private static List<RoadPaint.Strip> strips(RoadRibbon ribbon, CrossSection profile, double phase, RoadGraph.Edge edge) {
      ArrayList<RoadPaint.Strip> out = new ArrayList<>();
      List<RoadRibbon.Station> stations = ribbon.stations();

      for (RoadPaint.Line line : lines(profile)) {
         RoadPaint.Style style = profile.markings().getOrDefault(line.key(), line.standard());
         RoadPaint.Pattern pattern = style.pattern();

         for (int i = 0; i < pattern.strokes.size(); i++) {
            RoadPaint.Stroke stroke = pattern.strokes.get(i);
            if (stroke != RoadPaint.Stroke.ABSENT) {
               double x = line.x() + (pattern.strokes.size() == 1 ? 0.0 : (i == 0 ? -1 : 1) * (0.09 + style.width() / 2.0));

               for (int k = 1; k < stations.size(); k++) {
                  RoadRibbon.Station a = stations.get(k - 1);
                  RoadRibbon.Station b = stations.get(k);
                  if (stroke != RoadPaint.Stroke.SOLID) {
                     stroke(out, ribbon, line, style, x, stroke, a.length(), b.length(), phase);
                  } else if (edge != null && convertsYellow(profile, line)) {
                     if (edge.structure() != RoadGraph.Structure.ELEVATED) {
                        double start = a.length();

                        for (BridgePiers.Span span : edge.supports().spans()) {
                           if (!(span.to() <= start) && !(span.from() >= b.length())) {
                              if (start < span.from()) {
                                 out.add(strip(ribbon.station(start), ribbon.station(span.from()), x, style, line));
                              }

                              start = Math.max(start, span.to());
                           }
                        }

                        if (start < b.length()) {
                           out.add(strip(ribbon.station(start), b, x, style, line));
                        }
                     }
                  } else {
                     out.add(strip(a, b, x, style, line));
                  }
               }
            }
         }
      }

      return List.copyOf(out);
   }

   private static List<RoadPaint.Strip> withDirectionArrows(
      RoadGraph.Segment segment, RoadRibbon path, List<RoadPaint.Strip> paint, List<RoadPaint.DividerSpan> windows
   ) {
      List<RoadPaint.Strip> arrows = directionArrows(segment, path, windows);
      if (arrows.isEmpty()) {
         return paint;
      } else {
         ArrayList<RoadPaint.Strip> result = new ArrayList<>(paint);
         result.addAll(arrows);
         return List.copyOf(result);
      }
   }

   public static List<RoadPaint.Strip> directionArrows(RoadGraph.Segment segment, RoadRibbon path, List<RoadPaint.DividerSpan> windows) {
      RoadGraph.Edge edge = segment.edge();
      CrossSection profile = edge.profile();
      CrossSection.Flow nominal = profile.oneWayFlow();
      return (nominal != CrossSection.Flow.NONE || !edge.tapers().isEmpty())
            && profile.roadClass() != CrossSection.RoadClass.TURN_LANE
            && edge.toll() == null
            && edge.rail().sources().isEmpty()
            && edge.interchange() == null
            && (edge.form() == null || edge.form().faces().isEmpty())
         ? arrows(profile, edge, path, windows)
         : List.of();
   }

   public static List<RoadPaint.Strip> previewStrips(RoadRibbon path, CrossSection profile) {
      return strips(path, profile, 0.0);
   }

   private static List<RoadPaint.Strip> arrows(CrossSection profile, RoadGraph.Edge edge, RoadRibbon path, List<RoadPaint.DividerSpan> windows) {
      CrossSection.Flow nominal = profile.oneWayFlow();
      double lo = path.stations().get(0).length();
      double hi = path.length();
      double phase = edge.paintPhase();
      ArrayList<RoadPaint.Strip> result = new ArrayList<>();

      for (LaneTapers.Lane lane : LaneTapers.lanes(profile)) {
         if (!profile.bands().stream().anyMatch(b -> b.id().equals(lane.id()) && b.kind() == CrossSection.Kind.BUS)) {
            double scale = Math.min(1.0, (lane.width() - 0.5) / 3.8);
            if (!(scale <= 0.0)) {
               for (double d = 16.0 - phase + 48.0 * Math.ceil((lo - 2.65 * scale + phase - 16.0) / 48.0); d < hi + 2.65 * scale; d += 48.0) {
                  CrossSection.Flow flow = edge.tapers().isEmpty() ? nominal : LaneTapers.oneWayFlow(profile, path.station(Math.max(lo, Math.min(hi, d))));
                  if (flow != CrossSection.Flow.NONE && lane.flow() == flow) {
                     int direction = flow == CrossSection.Flow.REVERSE ? -1 : 1;
                     double begin = d - 2.65 * scale;
                     double end = d + 2.65 * scale;
                     if (!(begin < lo - 1.0E-7)
                        && !(end > hi + 1.0E-7)
                        && !windows.stream().anyMatch(w -> w.from() - 4.0 < end && w.to() + 4.0 > begin)
                        && !path.crossingPaintGaps()
                           .stream()
                           .anyMatch(g -> g.from() - 3.0 < end && g.to() + 3.0 > begin && lane.center() >= g.left() && lane.center() <= g.right())) {
                        boolean room = true;

                        for (double probe : new double[]{Math.max(lo, begin), Math.max(lo, Math.min(hi, d)), Math.min(hi, end)}) {
                           RoadRibbon.Station row = path.station(probe);
                           if (row.at(lane.center() - lane.width() / 2.0).distance(row.at(lane.center() + lane.width() / 2.0)) < 2.0
                              || edge != null && !edge.tapers().isEmpty() && LaneTapers.oneWayFlow(profile, row) != flow) {
                              room = false;
                              break;
                           }
                        }

                        if (room) {
                           String symbol = symbolKey("arrow", lane.id(), phase + d);
                           arrowPart(result, path, lane, d, direction, scale, -2.1, 1.7, 0.11, 0.11, lo, hi, symbol);
                           arrowPart(result, path, lane, d, direction, scale, 1.7, 2.65, 0.4, 0.0, lo, hi, symbol);
                        }
                     }
                  }
               }
            }
         }
      }

      return List.copyOf(result);
   }

   private static void arrowPart(
      List<RoadPaint.Strip> out,
      RoadRibbon path,
      LaneTapers.Lane lane,
      double center,
      int direction,
      double scale,
      double from,
      double to,
      double halfA,
      double halfB,
      double lo,
      double hi,
      String symbol
   ) {
      double first = center + direction * scale * from;
      double last = center + direction * scale * to;
      if (first > last) {
         double swap = first;
         first = last;
         last = swap;
         swap = halfA;
         halfA = halfB;
         halfB = swap;
      }

      double a = Math.max(lo, first);
      double end = Math.min(hi, last);
      if (!(end <= a + 1.0E-8)) {
         while (a < end - 1.0E-8) {
            double b = Math.min(end, a + 0.5);
            double wa = scale * (halfA + (halfB - halfA) * (a - first) / (last - first));
            double wb = scale * (halfA + (halfB - halfA) * (b - first) / (last - first));
            out.add(
               new RoadPaint.Strip(
                  arrowRow(path.station(a), lane.center(), wa),
                  arrowRow(path.station(b), lane.center(), wb),
                  -0.5,
                  0.5,
                  lane.height() + 0.036,
                  16316660,
                  true,
                  false,
                  symbol
               )
            );
            a = b;
         }
      }
   }

   private static RoadRibbon.Station arrowRow(RoadRibbon.Station row, double offset, double half) {
      Point3 left = row.at(offset - half);
      Point3 right = row.at(offset + half);
      Point3 width = right.sub(left);
      return new RoadRibbon.Station(left.mix(right, 0.5), width.x(), width.z(), row.length(), 1.0, null, width.y());
   }

   private static void busSymbols(List<RoadPaint.Strip> out, RoadRibbon road, CrossSection profile, double phase) {
      double x = -profile.width() / 2.0;
      double lo = road.stations().get(0).length();
      double hi = road.length();

      for (CrossSection.Band band : profile.bands()) {
         double center = x + band.width() / 2.0;
         x += band.width();
         if (band.kind() == CrossSection.Kind.BUS) {
            double width = Math.min(2.3, band.width() * 0.78);
            double length = 3.6;
            int direction = band.direction() == CrossSection.Flow.REVERSE ? -1 : 1;

            for (double d = 16.0 - phase + 120.0 * Math.ceil((lo - length / 2.0 + phase - 16.0) / 120.0); d < hi + length / 2.0; d += 120.0) {
               if (!(d - length / 2.0 < lo - 1.0E-7) && !(d + length / 2.0 > hi + 1.0E-7) && !road.plainBusPavement(d - length / 2.0, d + length / 2.0, center)
                  )
                {
                  String symbol = symbolKey("bus", band.id(), phase + d);

                  for (int i = 0; i < BUS_ROWS.length; i++) {
                     String row = BUS_ROWS[i];
                     double from = d + direction * length * (0.5 - (double)i / BUS_ROWS.length);
                     double to = d + direction * length * (0.5 - (i + 1.0) / BUS_ROWS.length);
                     double a = Math.max(lo, Math.min(from, to));
                     double b = Math.min(hi, Math.max(from, to));
                     if (!(b <= a)) {
                        int col = 0;

                        while (col < row.length()) {
                           if (row.charAt(col) == ' ') {
                              col++;
                           } else {
                              int end = col + 1;

                              while (end < row.length() && row.charAt(end) == '#') {
                                 end++;
                              }

                              double l = center + direction * width * ((double)col / row.length() - 0.5);
                              double r = center + direction * width * ((double)end / row.length() - 0.5);
                              out.add(
                                 new RoadPaint.Strip(
                                    road.station(a), road.station(b), Math.min(l, r), Math.max(l, r), band.height() + 0.036, 16775411, false, false, symbol
                                 )
                              );
                              col = end;
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static RoadPaint.Strip strip(RoadRibbon.Station a, RoadRibbon.Station b, double x, RoadPaint.Style style, RoadPaint.Line line) {
      return new RoadPaint.Strip(
         a,
         b,
         x - style.width() / 2.0,
         x + style.width() / 2.0,
         line.height() + 0.036,
         style.pattern().yellow ? 16763968 : 16316660,
         false,
         line.standard().pattern().yellow
      );
   }

   private RoadPaint() {
   }

   public record DividerSpan(double from, double to) {
   }

   public record Line(String key, String name, double x, double height, RoadPaint.Style standard) {
   }

   public static enum Pattern {
      NONE("隐藏", false, RoadPaint.Stroke.ABSENT),
      WHITE("白实线", false, RoadPaint.Stroke.SOLID),
      DASH_WHITE("白虚线", false, RoadPaint.Stroke.DASH),
      YELLOW("黄实线", true, RoadPaint.Stroke.SOLID),
      DASH_YELLOW("黄虚线", true, RoadPaint.Stroke.DASH),
      DOUBLE_WHITE("双白实线", false, RoadPaint.Stroke.SOLID, RoadPaint.Stroke.SOLID),
      DOUBLE_YELLOW("双黄实线", true, RoadPaint.Stroke.SOLID, RoadPaint.Stroke.SOLID),
      WHITE_SD("左实右虚（白）", false, RoadPaint.Stroke.SOLID, RoadPaint.Stroke.DASH),
      WHITE_DS("左虚右实（白）", false, RoadPaint.Stroke.DASH, RoadPaint.Stroke.SOLID),
      YELLOW_SD("左实右虚（黄）", true, RoadPaint.Stroke.SOLID, RoadPaint.Stroke.DASH),
      YELLOW_DS("左虚右实（黄）", true, RoadPaint.Stroke.DASH, RoadPaint.Stroke.SOLID);

      public final String label;
      public final boolean yellow;
      final List<RoadPaint.Stroke> strokes;

      private Pattern(String label, boolean yellow, RoadPaint.Stroke... strokes) {
         this.label = label;
         this.yellow = yellow;
         this.strokes = List.of(strokes);
      }
   }

   public record Range(double from, double to, RoadPaint.Pattern pattern) {
      public Range(double from, double to, RoadPaint.Pattern pattern) {
         if (Double.isFinite(from) && Double.isFinite(to) && !(from >= to) && RoadPaint.dividerPattern(pattern)) {
            this.from = from;
            this.to = to;
            this.pattern = pattern;
         } else {
            throw new IllegalArgumentException("车道分界线区间或线型无效");
         }
      }
   }

   public record Strip(
      RoadRibbon.Station a,
      RoadRibbon.Station b,
      double left,
      double right,
      double lift,
      int color,
      boolean directionArrow,
      boolean centralDivider,
      String symbol
   ) {
      public Strip(RoadRibbon.Station a, RoadRibbon.Station b, double left, double right, double lift, int color) {
         this(a, b, left, right, lift, color, false, false, "");
      }

      public Strip(RoadRibbon.Station a, RoadRibbon.Station b, double left, double right, double lift, int color, boolean directionArrow) {
         this(a, b, left, right, lift, color, directionArrow, false, "");
      }

      public Strip(
         RoadRibbon.Station a, RoadRibbon.Station b, double left, double right, double lift, int color, boolean directionArrow, boolean centralDivider
      ) {
         this(a, b, left, right, lift, color, directionArrow, centralDivider, "");
      }

      public RoadPaint.Strip withSymbol(String key) {
         return new RoadPaint.Strip(this.a, this.b, this.left, this.right, this.lift, this.color, this.directionArrow, this.centralDivider, key);
      }
   }

   public static enum Stroke {
      ABSENT,
      SOLID,
      DASH;
   }

   public record Style(RoadPaint.Pattern pattern, double width, List<RoadPaint.Range> ranges) {
      public Style(RoadPaint.Pattern pattern, double width) {
         this(pattern, width, List.of());
      }

      public Style(RoadPaint.Pattern pattern, double width, List<RoadPaint.Range> ranges) {
         Objects.requireNonNull(pattern);
         if (Double.isFinite(width) && !(width <= 0.0)) {
            ranges = List.copyOf(ranges);
            if (ranges.size() > 256) {
               throw new IllegalArgumentException("单根分界线的局部设置超过 256 段");
            } else {
               double end = Double.NEGATIVE_INFINITY;

               for (RoadPaint.Range r : ranges) {
                  if (r.from() < end) {
                     throw new IllegalArgumentException("标线区间重叠");
                  }

                  end = r.to();
               }

               this.pattern = pattern;
               this.width = width;
               this.ranges = ranges;
            }
         } else {
            throw new IllegalArgumentException("标线宽度须为正数");
         }
      }

      public RoadPaint.Style paint(RoadPaint.Range change) {
         ArrayList<RoadPaint.Range> next = new ArrayList<>();

         for (RoadPaint.Range old : this.ranges) {
            if (!(old.to() <= change.from()) && !(old.from() >= change.to())) {
               if (old.from() < change.from()) {
                  next.add(new RoadPaint.Range(old.from(), change.from(), old.pattern()));
               }

               if (old.to() > change.to()) {
                  next.add(new RoadPaint.Range(change.to(), old.to(), old.pattern()));
               }
            } else {
               next.add(old);
            }
         }

         next.add(change);
         next.sort(Comparator.comparingDouble(RoadPaint.Range::from));
         ArrayList<RoadPaint.Range> merged = new ArrayList<>();

         for (RoadPaint.Range r : next) {
            if (!merged.isEmpty()) {
               RoadPaint.Range prev = merged.get(merged.size() - 1);
               if (prev.pattern() == r.pattern() && Math.abs(prev.to() - r.from()) < 1.0E-7) {
                  merged.set(merged.size() - 1, new RoadPaint.Range(prev.from(), r.to(), r.pattern()));
                  continue;
               }
            }

            merged.add(r);
         }

         return new RoadPaint.Style(this.pattern, this.width, merged);
      }
   }
}
