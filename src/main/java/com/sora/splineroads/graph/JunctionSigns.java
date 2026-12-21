package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.RoadGeometry;
import com.sora.splineroads.legacy22.RoadSurface;
import com.sora.splineroads.legacy22.SmartSignFaces;
import com.sora.splineroads.legacy22.SmartSigns;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class JunctionSigns {
   static void plan(
      RoadJunctions.Arm arm,
      List<RoadJunctions.Arm> arms,
      RoadJunctions.Arm sideBranch,
      List<RoadJunctions.Turn> turns,
      double cut,
      ClassicSignRoutes.Route slip,
      ClassicSignRoutes.Group survey,
      RoundaboutSigns routes,
      List<RoadFixtures.Part> solids,
      List<Gantries.Face> faces,
      List<Gantries.Inscription> labels,
      List<JunctionFurniture.Sign> objects
   ) {
      RoadGraph.Segment road = arm.segment();
      CrossSection profile = road.edge().profile();
      int side = arm.starts() ? -1 : 1;
      if (!(arm.starts() ? road.start() : road.end()).oneSide()
         || !arms.stream().anyMatch(a -> a.segment().edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id()))) {
         boolean court = arms.size() == 3 && arms.stream().allMatch(a -> a.segment().edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id()));
         List<LaneTapers.Lane> motor = LaneTapers.lanes(profile);
         CrossSection.Flow incoming = arm.starts() ? CrossSection.Flow.REVERSE : CrossSection.Flow.FORWARD;
         List<LaneTapers.Lane> approach = motor.stream().filter(l -> l.flow().permits(incoming)).toList();
         if (!approach.isEmpty()) {
            if (sideBranch == null || !approach.stream().noneMatch(l -> RoadJunctions.onBranchSide(arm, l.center(), sideBranch))) {
               HashSet<UUID> destinations = new HashSet<>();

               for (RoadJunctions.Turn turn : turns) {
                  if (turn.enabled() && turn.key().from().equals(TrafficSignals.port(arm))) {
                     destinations.add(turn.key().to());
                  }
               }

               if (slip != null) {
                  destinations.add(slip.destination());
               }

               boolean left = approach.stream().mapToDouble(LaneTapers.Lane::center).average().orElse(0.0) * side < -0.01;
               int trafficSide = left ? -1 : 1;
               double edge = profile.width() / 2.0;
               boolean circulating = Roundabouts.ring(profile);
               boolean entrance = !circulating && arms.stream().anyMatch(a -> Roundabouts.ring(a.segment().edge().profile()));
               RoundaboutSigns.Diagram diagram = entrance && routes != null ? routes.from(arm) : null;

               for (int slot = 0; slot < 2; slot++) {
                  boolean advance = slot == 0;
                  JunctionFurniture.Key key = new JunctionFurniture.Key(TrafficSignals.port(arm), slot);
                  RoadGraph.Node node = arm.starts() ? road.start() : road.end();
                  JunctionFurniture.Edit edit = node.furniture().getOrDefault(key, JunctionFurniture.Edit.DEFAULT);
                  if ((!circulating && !court || !edit.equals(JunctionFurniture.Edit.DEFAULT)) && (!entrance || !advance || diagram != null)) {
                     ArrayList<RoadFixtures.Part> parts = new ArrayList<>();
                     ArrayList<Gantries.Face> polygons = new ArrayList<>();
                     ArrayList<Gantries.Inscription> inscriptions = new ArrayList<>();
                     LinkedHashSet<String> fields = new LinkedHashSet<>();
                     double distance = Math.min(JunctionMarkings.stopDistance(road, arm.starts(), cut) + (advance ? 36 : 6), arm.ribbon().length() - 2.0);
                     double crossingEnd = JunctionMarkings.crossingEnd(road, arm.starts(), cut);
                     if (slip != null || !(distance <= cut) && (!(crossingEnd > cut) || !(distance <= crossingEnd + 0.35))) {
                        RoadRibbon.Station st = arm.portal(distance);
                        if (advance && slip != null && slip.advance() != null) {
                           RoadRibbon.Station a = slip.advance();
                           st = new RoadRibbon.Station(a.center(), side * a.rightX(), side * a.rightZ(), 0.0, a.widthScale(), null, side * a.crossGrade());
                        }

                        Point3 right = new Point3(st.rightX(), 0.0, st.rightZ()).mul(side);
                        Point3 front = new Point3(right.z(), 0.0, -right.x()).mul(-1.0);
                        double lateral = side * trafficSide * (edge + (advance ? 0.8 : 0.45));
                        double height = 0.0;
                        double offset = -edge;
                        boolean median = false;
                        boolean planted = false;
                        Double walkSeat = null;
                        double walkHeight = 0.0;

                        for (CrossSection.Band band : profile.bands()) {
                           double mid = offset + band.width() / 2.0;
                           offset += band.width();
                           if (band.kind() == CrossSection.Kind.WALK && mid * side * trafficSide > 0.0) {
                              walkSeat = mid - Math.signum(mid) * (band.width() / 2.0 - Math.min(band.width() / 2.0, advance ? 0.8 : 0.45));
                              walkHeight = band.height();
                           }
                        }

                        if (walkSeat != null) {
                           lateral = walkSeat;
                           height = walkHeight;
                        }

                        Point3 foot;
                        foot = st.at(lateral).add(new Point3(0.0, height, 0.0));
                        label337:
                        if (advance) {
                           Iterator var77 = JunctionSignSeats.preferred(profile, incoming).iterator();

                           Point3 candidate;
                           JunctionSignSeats.Seat seat;
                           while (true) {
                              if (!var77.hasNext()) {
                                 break label337;
                              }

                              seat = (JunctionSignSeats.Seat)var77.next();
                              candidate = st.at(seat.lateral()).add(new Point3(0.0, seat.height(), 0.0));
                              if (survey == null) {
                                 break;
                              }

                              Point3 soil = survey.planted(candidate, new Point3(st.rightX(), 0.0, st.rightZ()), Math.max(2.0, seat.width() + 2.0));
                              if (soil != null) {
                                 candidate = soil.add(new Point3(0.0, 0.13, 0.0));
                                 break;
                              }
                           }

                           foot = candidate;
                           median = seat.median();
                           planted = true;
                        }

                        Point3 normal = advance ? front : right.mul(-trafficSide);
                        if (!advance && slip != null) {
                           foot = slip.roadside().add(new Point3(0.0, walkHeight, 0.0));
                           normal = slip.outside().mul(-1.0);
                        }

                        if (!planted) {
                           foot = ClassicSignRoutes.ground(survey, foot, !advance && slip != null ? slip.outside() : right.mul(trafficSide), st.center().y());
                        }

                        foot = foot.add(edit.offset());
                        Point3 axis = advance ? right : new Point3(normal.z(), 0.0, -normal.x());
                        ArrayList<SmartSigns.Branch> branches = new ArrayList<>();
                        HashMap<String, String> words = new HashMap<>();
                        if (advance) {
                           if (median) {
                              branches.add(new SmartSigns.Branch("__median__", List.of(), 0, true, List.of()));
                           }

                           if (diagram != null) {
                              branches.add(new SmartSigns.Branch("__entry__", List.of(), 0, true, List.of(project(diagram.entry(), right, front))));

                              for (RoundaboutSigns.Exit exit : diagram.exits()) {
                                 RoadGeometry.V d = project(exit.radial(), right, front);
                                 String id = "arm:" + TrafficSignals.port(exit.arm());
                                 branches.add(new SmartSigns.Branch(id, List.of(), Math.abs(d.x()) < 0.1 ? 0 : (d.x() < 0.0 ? -1 : 1), true, List.of(d)));
                                 name(words, id, exit.arm());
                              }
                           } else {
                              for (RoadJunctions.Arm exit : arms) {
                                 if (!exit.segment().edge().id().equals(road.edge().id()) && destinations.contains(TrafficSignals.port(exit))) {
                                    Point3 outward = new Point3(exit.x(), 0.0, exit.z());
                                    double x = outward.x() * right.x() + outward.z() * right.z();
                                    double z = -outward.x() * front.x() - outward.z() * front.z();
                                    String id = "arm:" + TrafficSignals.port(exit);
                                    branches.add(
                                       new SmartSigns.Branch(
                                          id, List.of(), Math.abs(x) < 0.22 && z > 0.0 ? 0 : (x < 0.0 ? -1 : 1), true, List.of(new RoadGeometry.V(x, 0.0, z))
                                       )
                                    );
                                    name(words, id, exit);
                                 }
                              }
                           }
                        } else {
                           name(words, "road", arm);
                           branches.add(new SmartSigns.Branch("road", List.of(), 0, true, List.of()));
                        }

                        words.putAll(edit.words());
                        SmartSigns.Mode mode = advance ? SmartSigns.Mode.JUNCTION_ADVANCE : SmartSigns.Mode.ROAD_NAME;
                        axis = FacilityTransform.rotateVector(axis, edit.rotation());
                        normal = FacilityTransform.rotateVector(normal, edit.rotation());
                        SmartSigns.Support mount = new SmartSigns.Support(ClassicRoads.v(foot), ClassicRoads.v(axis), ClassicRoads.v(normal), left);
                        SmartSigns.State state = SmartSigns.State.empty(new SmartSigns.Key(road.edge().id(), slot, 1))
                           .layout(
                              mode,
                              road.edge().id(),
                              branches,
                              "",
                              advance && diagram != null ? (diagram.clockwise() ? "roundabout_cw" : "roundabout_ccw") : "junction"
                           )
                           .supported(mount);

                        for (SmartSigns.Branch branch : branches) {
                           if (!branch.path().isEmpty() && !branch.id().equals("__entry__")) {
                              fields.add(branch.id() + "/main");
                              fields.add(branch.id() + "/sub");
                           }
                        }

                        SmartSigns.Layout layout = SmartSigns.junctionLayout(state, id -> words.getOrDefault(id, ""));

                        for (SmartSigns.Layout view : SmartSigns.views(layout, mode)) {
                           for (RoadSurface.Face face : SmartSignFaces.compose(view)) {
                              List<Point3> vs = face.points().stream().map(ClassicRoads::point).toList();

                              for (int i = 1; i + 1 < vs.size(); i++) {
                                 polygons.add(new Gantries.Face(vs.get(0), vs.get(i), vs.get(i + 1), face.color(), SmartSignFaces.front(face, view)));
                              }
                           }

                           for (SmartSigns.Field field : view.fields()) {
                              fields.add(field.id());
                              String text = words.getOrDefault(field.id(), "");
                              if (!text.isEmpty()) {
                                 double y = field.y() - (advance ? 0.0 : (field.id().equals("road/main") ? 0.042 : 0.026));
                                 Point3 pos = ClassicRoads.point(view.at(field.x(), y, 0.34400000000000003));
                                 inscriptions.add(
                                    new Gantries.Inscription(
                                       pos,
                                       Math.atan2(-view.front().x(), view.front().z()),
                                       field.width(),
                                       advance ? field.height() : field.height() * 0.94,
                                       text,
                                       field.color(),
                                       120.0,
                                       0.0,
                                       advance
                                    )
                                 );
                              }
                           }
                        }

                        parts.add(new RoadFixtures.Part(foot, foot, advance ? 0.14 : 0.09, advance ? 6.73 : 2.13, -4339767, true, false));
                        if (median) {
                           Point3 base = foot.add(new Point3(0.0, -0.4, 0.0));
                           parts.add(new RoadFixtures.Part(base, base, 0.65, 0.4, -6841452, true, true).withSurface(RoadFixtures.Surface.CONCRETE));
                        }

                        SmartSigns.Board board = layout.boards().get(0);
                        Point3 p = ClassicRoads.point(layout.at(board.x() - board.width() / 2.0 + 0.06, board.bottom() + 0.06, 0.19));
                        Point3 q = ClassicRoads.point(layout.at(board.x() + board.width() / 2.0 - 0.06, board.bottom() + 0.06, 0.19));
                        parts.add(new RoadFixtures.Part(p, q, 0.1, board.height() - 0.12, -7891053, true, false));
                        objects.add(
                           new JunctionFurniture.Sign(
                              road.edge().id(), key, foot, List.copyOf(parts), List.copyOf(polygons), List.copyOf(fields), Map.copyOf(words), edit
                           )
                        );
                        if (!edit.hidden()) {
                           solids.addAll(parts);
                           faces.addAll(polygons);
                           labels.addAll(inscriptions);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static RoadGeometry.V project(Point3 p, Point3 right, Point3 front) {
      return new RoadGeometry.V(p.x() * right.x() + p.z() * right.z(), 0.0, -p.x() * front.x() - p.z() * front.z());
   }

   private static void name(Map<String, String> words, String id, RoadJunctions.Arm arm) {
      String name = arm.segment().edge().profile().roadName();
      if (!name.isEmpty()) {
         int sep = name.indexOf(124);
         words.put(id + "/main", sep < 0 ? name : name.substring(0, sep).strip());
         if (sep >= 0) {
            words.put(id + "/sub", name.substring(sep + 1).strip());
         }
      }
   }

   private JunctionSigns() {
   }
}
