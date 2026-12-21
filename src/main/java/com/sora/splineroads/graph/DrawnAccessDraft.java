package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class DrawnAccessDraft {
   private static double dot(Point3 a, Point3 b) {
      return a.x() * b.x() + a.z() * b.z();
   }

   private static boolean target(DrawnAccessDraft.Contact contact) {
      if (contact != null && contact.hit() != null && contact.road() != null && contact.hit().node() != null && contact.degree() == 1) {
         RoadGraph.Segment road = contact.road();
         UUID id = contact.hit().node();
         if (!road.start().id().equals(id) && !road.end().id().equals(id)) {
            return false;
         } else {
            RoadGraph.Structure kind = road.edge().structure();
            return road.edge().rail().sources().isEmpty() && (kind == RoadGraph.Structure.AUTO || kind == RoadGraph.Structure.ELEVATED || kind.excavated());
         }
      } else {
         return false;
      }
   }

   // A long road is stored in short pieces. The shared cut is inside the
   // original road, even though picking it returns NODE at station 0 or L.
   // A branch, a real endpoint and a transfer socket are never such cuts.
   public static boolean workCut(DrawnAccessDraft.Contact contact) {
      if (contact == null || contact.road() == null || contact.hit() == null
         || contact.hit().node() == null || contact.degree() != 2) return false;
      RoadGraph.Segment s = contact.road();
      UUID id = contact.hit().node();
      boolean start = id.equals(s.start().id());
      RoadGraph.Node n = start ? s.start() : s.end();
      if (!id.equals(n.id()) || n.socket() != null) return false;
      return n.curveCut() || (start ? s.edge().startPort() : s.edge().endPort())
         .equals(RoadJunctions.cutPort(s.edge().alignment(), id, start));
   }

   private static boolean ground(DrawnAccessDraft.Contact contact) {
      if (contact != null && contact.hit() != null && contact.road() != null && (contact.hit().node() == null || workCut(contact))) {
         RoadGraph.Edge edge = contact.road().edge();
         return edge.profile().roadClass() == CrossSection.RoadClass.ORDINARY
            && edge.structure() != RoadGraph.Structure.ELEVATED
            && !edge.structure().excavated()
            && edge.form() == null
            && edge.interchange() == null
            && edge.rail().sources().isEmpty();
      } else {
         return false;
      }
   }

   public static DrawnAccessDraft.Match match(CrossSection profile, List<RoadCurve> curves, DrawnAccessDraft.Contact first, DrawnAccessDraft.Contact last) {
      return match(profile, curves, first, last, CrossSection.Flow.NONE);
   }

   public static DrawnAccessDraft.Match match(
      CrossSection profile, List<RoadCurve> curves, DrawnAccessDraft.Contact first, DrawnAccessDraft.Contact last, CrossSection.Flow groundFlow
   ) {
      if (curves.isEmpty()) {
         return null;
      } else {
         boolean atStart = target(first) && ground(last);
         boolean atEnd = target(last) && ground(first);
         if (atStart == atEnd) {
            return null;
         } else {
            DrawnAccessDraft.Contact elevated = atStart ? first : last;
            DrawnAccessDraft.Contact receiving = atStart ? last : first;
            RoadGraph.Segment host = receiving.road();
            RoadGraph.Segment target = elevated.road();
            RoadRibbon path = host.ribbon();
            UUID seam = receiving.hit().node(); // ground() only accepts an interior work cut here
            double station = seam == null ? Gantries.project(path, receiving.hit().point())
               : host.start().id().equals(seam) ? 0.0 : path.length();
            if (seam != null || (station > 0.05 && station < path.length() - 0.05)) {
               RoadRibbon.Station row = path.station(station);
               UUID node = elevated.hit().node();
               boolean targetStarts = target.start().id().equals(node);
               RoadGraph.Node port = targetStarts ? target.start() : target.end();
               double height = port.position().y() - row.center().y();
               if (Math.abs(height) < 0.5) {
                  return null;
               } else if ((!(height > 0.0) || !target.edge().structure().excavated())
                  && (!(height < 0.0) || target.edge().structure() != RoadGraph.Structure.ELEVATED)) {
                  RoadCurve contactCurve = curves.get(atStart ? 0 : curves.size() - 1);
                  Point3 tangent = contactCurve.tangent(atStart ? 0.0 : 1.0);
                  boolean reverseTarget = dot(tangent, target.curve().tangent(targetStarts ? 0.0 : 1.0)) < 0.0;
                  profile = DrawnAccess.connectionProfile(profile, target.edge().profile(), reverseTarget);
                  RoadCurve mouthCurve = curves.get(atStart ? curves.size() - 1 : 0);
                  boolean reversed = DrawnAccess.mouthBackwards(
                     profile, groundFlow, dot(mouthCurve.tangent(atStart ? 1.0 : 0.0), new Point3(row.rightZ(), 0.0, -row.rightX())) < 0.0
                  );
                  Point3 landing = DrawnAccess.landing(host, station, profile, reversed);
                  ArrayList<RoadCurve> connected = new ArrayList<>(curves);
                  connected.set(
                     atStart ? curves.size() - 1 : 0,
                     DrawnAccess.mouthCurve(mouthCurve, !atStart, row, landing, reversed, groundFlow != CrossSection.Flow.NONE)
                  );
                  return new DrawnAccessDraft.Match(host, target, node, atStart, station, reversed, landing, profile, List.copyOf(connected));
               } else {
                  return null;
               }
            } else {
               return null;
            }
         }
      }
   }

   private DrawnAccessDraft() {
   }

   public record Contact(RoadSnapping.Hit hit, RoadGraph.Segment road, int degree) {
   }

   public record Match(
      RoadGraph.Segment host,
      RoadGraph.Segment target,
      UUID endpoint,
      boolean targetAtStart,
      double station,
      boolean backwards,
      Point3 landing,
      CrossSection profile,
      List<RoadCurve> curves
   ) {
   }
}
