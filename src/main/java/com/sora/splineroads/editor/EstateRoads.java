package com.sora.splineroads.editor;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.ParkingFloor.Finish;
import com.sora.splineroads.ParkingFloor.Mark;
import com.sora.splineroads.editor.EditHistory.Change;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import com.sora.splineroads.editor.ParkingLayout.Cell;
import com.sora.splineroads.editor.ParkingLayout.Stop;
import com.sora.splineroads.editor.ZoneEstate.Drive;
import com.sora.splineroads.graph.AdvanceSigns;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadCurve;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.TrafficSignals;
import com.sora.splineroads.graph.BoundaryMesh.Policy;
import com.sora.splineroads.graph.CrossSection.Band;
import com.sora.splineroads.graph.CrossSection.Flow;
import com.sora.splineroads.graph.CrossSection.Kind;
import com.sora.splineroads.graph.RoadCurve.Sample;
import com.sora.splineroads.graph.RoadCurve.Split;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Node;
import com.sora.splineroads.graph.RoadGraph.RailPath;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadGraph.Structure;
import com.sora.splineroads.graph.RoadJunctions.Hub;
import com.sora.splineroads.graph.RoadJunctions.Layout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

final class EstateRoads {
   private EstateRoads() {
   }

   static Change plan(UUID owner, StreetZone.Lot lot, Collection<Segment> roads) {
      return planSelected(owner, lot, roads, Set.of());
   }

   static Change plan(UUID owner, StreetZone.Lot lot, Collection<Segment> roads, UUID selectedRoad) {
      if (selectedRoad == null) {
         return plan(owner, lot, roads);
      } else {
         Segment root = roads.stream()
            .filter(sx -> selectedRoad.equals(sx.edge().id()))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("选中街道已变化，请重新预览"));
         HashSet<UUID> ids = new HashSet<>(ZoneLayout.corridor(root, roads).ids());
         HashSet<UUID> selected = new HashSet<>();

         for (Segment s : roads) {
            if (ids.contains(s.edge().id())) {
               selected.add(s.edge().alignment());
            }
         }

         return planSelected(owner, lot, roads, selected);
      }
   }

   static Change planSelected(UUID owner, StreetZone.Lot lot, Collection<Segment> roads, Set<UUID> selected) {
      if (lot.link() != null && !lot.link().connected()) {
         BlockPos centre = lot.link().end(lot);
         Direction axis = lot.facing().getClockWise();
         Point3 mid = new Point3(centre.getX() + 0.5, centre.getY(), centre.getZ() + 0.5);
         double span = lot.width() * 0.5;
         Point3 half = new Point3(axis.getStepX() * span, 0.0, axis.getStepZ() * span);
         Node a = new Node(UUID.randomUUID(), mid.sub(half));
         Node b = new Node(UUID.randomUUID(), mid.add(half));
         Segment drive = leg(owner, UUID.randomUUID(), a, b, RoadCurve.line(a.position(), b.position()), CrossSection.ESTATE_DRIVE, true);
         return new Change(UUID.randomUUID(), List.of(), List.of(drive));
      } else {
         LinkedHashMap<UUID, Segment> original = new LinkedHashMap<>();

         for (Segment s : roads) {
            original.put(s.edge().id(), s);
         }

         LinkedHashMap<UUID, Segment> current = new LinkedHashMap<>(original);
         HubPlacement.Link link = lot.link();
         List<BlockPos> openings = link == null ? ZoneEstate.openings(lot) : List.of(link.gate().above(lot.lift()));

         for (Drive drive : link == null ? ZoneEstate.drives(lot) : List.of(new Drive(openings.get(0), link.end(lot)))) {
            BlockPos gate = drive.gate();
            BlockPos opening = openings.stream()
               .filter(p -> lot.facing().getStepX() == 0 ? p.getX() == gate.getX() : p.getZ() == gate.getZ())
               .findFirst()
               .orElse(gate);
            EstateRoads.Street host = street(current.values(), selected, opening, lot.facing(), lot.lift());
            Point3 start = sharedMouth(host, lot.facing(), current);
            if (start == host.at) {
               alignCurveSeam(host, current);
            }

            List<Segment> approach = access(owner, start, drive, lot.facing(), host, link == null ? 2 : link.lanes(), HubForecourt.present(lot));
            List<Segment> near = current.values().stream().filter(s -> incident(s, host.road.start()) || incident(s, host.road.end())).toList();
            Layout cut = RoadJunctions.connect(approach.get(0), near, true, false, null, null, true);
            if (cut.junctions().size() == 1 && ((Node)cut.junctions().get(0)).oneSide()) {
               for (Segment s : cut.before()) {
                  current.remove(s.edge().id());
               }

               for (Segment s : cut.after()) {
                  current.put(s.edge().id(), s);
               }

               for (int i = 1; i < approach.size(); i++) {
                  current.put(approach.get(i).edge().id(), approach.get(i));
               }

               Node mouth = (Node)cut.junctions().get(0);
               List<Segment> arms = current.values().stream().filter(s -> incident(s, mouth)).toList();
               Hub hub = RoadJunctions.hub(mouth, arms);
               UUID port = approach.get(0).edge().startPort();
               if (hub != null
                  && !hub.turns().stream().noneMatch(t -> t.key().to().equals(port))
                  && !hub.turns().stream().noneMatch(t -> t.key().from().equals(port))) {
                  if (HubForecourt.present(lot)) {
                     frontage(owner, lot, current, approach.get(approach.size() - 1).end(), host);
                  }
                  continue;
               }

               throw new IllegalArgumentException("园区出入口没有足够的双向转弯空间");
            }

            throw new IllegalArgumentException("园区车道与主街之间没有可接入的单边路口");
         }

         return new Change(
            UUID.randomUUID(),
            original.values().stream().filter(s -> !s.equals(current.get(s.edge().id()))).toList(),
            current.values().stream().filter(s -> !s.equals(original.get(s.edge().id()))).toList()
         );
      }
   }

   private static void frontage(UUID owner, StreetZone.Lot lot, Map<UUID, Segment> current, Node centre, EstateRoads.Street host) {
      List<Segment> roads = current.values().stream().filter(s -> incident(s, centre)).toList();
      if (roads.size() == 1 && roads.get(0).end().equals(centre)) {
         Segment access = roads.get(0);
         ArrayList<Segment> arms = new ArrayList<>(roads);
         CrossSection profile = driveProfile(host.road.edge().profile(), 2);
         Direction right = lot.facing().getClockWise();

         for (int side = -1; side <= 1; side += 2) {
            double offset = side * lot.width() * 0.5;
            Node tip = node(centre.position().add(new Point3(right.getStepX() * offset, 0.0, right.getStepZ() * offset)));
            Segment road = leg(
               owner, UUID.randomUUID(), centre, tip, RoadCurve.line(centre.position(), tip.position()), profile, true
            );
            arms.add(road);
            current.put(road.edge().id(), road);
         }

         Hub hub = RoadJunctions.hub(centre, arms);
         if (hub == null) {
            throw new IllegalArgumentException("站前接送路没有转弯空间");
         } else {
            UUID stem = access.edge().endPort();

            for (Segment wing : arms.subList(1, 3)) {
               UUID arm = wing.edge().startPort();
               if (hub.turns().stream().noneMatch(t -> t.key().from().equals(stem) && t.key().to().equals(arm))
                  || hub.turns().stream().noneMatch(t -> t.key().from().equals(arm) && t.key().to().equals(stem))) {
                  throw new IllegalArgumentException("站场停车区没有双向转弯空间");
               }
            }
         }
      } else {
         throw new IllegalArgumentException("站前接送路与接入线未能相连");
      }
   }

   private static boolean incident(Segment s, Node n) {
      return s.start().id().equals(n.id()) || s.end().id().equals(n.id());
   }

   private static Point3 sharedMouth(EstateRoads.Street host, Direction face, Map<UUID, Segment> current) {
      for (Node node : List.of(host.road.start(), host.road.end())) {
         if (!(node.position().distance(host.at) > 4.0)) {
            if (node.oneSide()) {
               for (Segment arm : current.values()) {
                  if (arm.start().equals(node) && arm.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
                     Point3 v = arm.end().position().sub(node.position());
                     if (v.x() * face.getStepX() + v.z() * face.getStepZ() > 0.0) {
                        return node.position();
                     }
                  }
               }
            } else if (!node.curveCut()
               && node.socket() == null
               && node.furniture().isEmpty()
               && node.rules().isEmpty()
               && !node.signals().enabled()
               && !(node.position().distance(host.at) > CrossSection.ESTATE_DRIVE.width() * 0.5 + 1.0E-6)) {
               List<Segment> pair = current.values().stream().filter(s -> incident(s, node)).toList();
               if (pair.size() == 2
                  && pair.stream()
                     .allMatch(
                        s -> s.edge().profile().equals(host.road.edge().profile())
                           && s.edge().toll() == null
                           && s.edge().form() == null
                           && s.edge().interchange() == null
                           && s.edge().rail().sources().isEmpty()
                     )) {
                  return node.position();
               }
            }
         }
      }

      return host.at;
   }

   private static void alignCurveSeam(EstateRoads.Street host, Map<UUID, Segment> current) {
      RoadCurve c = host.road.curve();
      RoadCurve line = RoadCurve.line(c.start(), c.end());
      if (!(line.out().distance(c.out()) < 1.0E-6) || !(line.in().distance(c.in()) < 1.0E-6)) {
         for (boolean start : new boolean[]{true, false}) {
            Node seam = start ? host.road.start() : host.road.end();
            double gap = seam.position().distance(host.at);
            if (!(gap < 1.0E-5)
               && !(gap > host.road.edge().profile().width())
               && seam.curveCut()
               && !seam.oneSide()
               && seam.socket() == null
               && seam.furniture().isEmpty()
               && seam.rules().isEmpty()) {
               List<Segment> peers = current.values().stream().filter(s -> incident(s, seam)).toList();
               if (peers.size() == 2) {
                  Segment other = peers.get(0) == host.road ? peers.get(1) : peers.get(0);
                  Segment left = start ? other : host.road;
                  Segment right = start ? host.road : other;
                  Edge e = left.edge();
                  Edge f = right.edge();
                  if (left.end().equals(seam)
                     && right.start().equals(seam)
                     && e.alignment().equals(f.alignment())
                     && e.owner().equals(f.owner())
                     && e.profile().equals(f.profile())
                     && pristine(e)
                     && pristine(f)) {
                     RoadCurve a = left.curve();
                     RoadCurve b = right.curve();
                     double da = a.in().distance(a.end());
                     double db = b.out().distance(b.start());
                     if (!(da < 1.0E-6) && !(db < 1.0E-6)) {
                        double original = da / (da + db);
                        RoadCurve whole = new RoadCurve(a.start(), a.start().mix(a.out(), 1.0 / original), b.end().mix(b.in(), 1.0 / (1.0 - original)), b.end());
                        Split pair = whole.split(original);
                        if (!(pair.first().end().distance(a.end()) > 1.0E-6)
                           && !(pair.first().in().distance(a.in()) > 1.0E-6)
                           && !(pair.second().out().distance(b.out()) > 1.0E-6)) {
                           Split halves = whole.split(start ? original + (1.0 - original) * host.parameter : original * host.parameter);
                           RoadCurve first = halves.first();
                           RoadCurve second = halves.second();
                           if (!(first.end().distance(host.at) > 1.0E-6)) {
                              Node moved = seam.moved(host.at);
                              Segment one = left.reshaped(left.start(), moved, first.out(), first.in());
                              Segment two = right.reshaped(moved, right.end(), second.out(), second.in());
                              current.put(e.id(), one);
                              current.put(
                                 f.id(),
                                 new Segment(moved, right.end(), two.edge().withPaintPhase(f.paintPhase() + one.ribbon().length() - left.ribbon().length()))
                              );
                              return;
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean pristine(Edge e) {
      return e.gantries().isEmpty()
         && e.tapers().isEmpty()
         && e.crossings().isEmpty()
         && e.cycleSpans().isEmpty()
         && e.leftBoundary().ranges().isEmpty()
         && e.rightBoundary().ranges().isEmpty()
         && e.structure() != Structure.ELEVATED
         && !e.structure().excavated()
         && e.form() == null
         && e.interchange() == null
         && e.rail().sources().isEmpty()
         && e.toll() == null;
   }

   private static double across(Point3 p, BlockPos gate, Direction face) {
      return face.getStepX() == 0 ? p.x() - gate.getX() - 0.5 : p.z() - gate.getZ() - 0.5;
   }

   static EstateRoads.Contact contact(Collection<Segment> roads, BlockPos door, Direction face, boolean attached, int width) {
      EstateRoads.Street hit = intersection(roads, Set.of(), door, face, 0, true);
      if (hit == null) {
         return null;
      } else {
         Edge e = hit.road.edge();
         Point3 tangent = hit.road.curve().tangent(hit.parameter);
         int x = face.getStepX();
         int z = face.getStepZ();
         double normal = tangent.z() * x - tangent.x() * z;
         double length = Math.hypot(tangent.x(), tangent.z());
         if (Math.abs(normal) >= length * 0.5 && !(length < 1.0E-6)) {
            List<Band> bands = e.profile().bands();
            Band edge = bands.get(normal < 0.0 ? 0 : bands.size() - 1);
            if (edge.kind() != Kind.BARRIER && edge.kind() != Kind.NOISE_WALL) {
               double run = (hit.at.x() - door.getX() - 0.5) * x + (hit.at.z() - door.getZ() - 0.5) * z;
               double setback = run - e.profile().width() * 0.5 * length / Math.abs(normal);
               double skew = Math.abs((tangent.x() * x + tangent.z() * z) / normal);
               return !(setback < 13.0) && !(setback > 192.000001) && (!attached || !(setback > 44.0 + (width * 0.5 + 1.0) * skew))
                  ? new EstateRoads.Contact(door.relative(face, (int)Math.floor(setback - 0.5 + 1.0E-6)), e.alignment())
                  : null;
            } else {
               return null;
            }
         } else {
            return null;
         }
      }
   }

   private static EstateRoads.Street street(Collection<Segment> roads, Set<UUID> selected, BlockPos gate, Direction face, int lift) {
      EstateRoads.Street result = intersection(roads, selected, gate, face, lift, false);
      if (result == null) {
         throw new IllegalArgumentException("园区门前没有相接的同层街道");
      } else {
         return result;
      }
   }

   private static EstateRoads.Street intersection(Collection<Segment> roads, Set<UUID> selected, BlockPos gate, Direction face, int lift, boolean fromDoor) {
      EstateRoads.Street best = null;
      double nearest = Double.POSITIVE_INFINITY;
      Iterator var9 = roads.iterator();

      while (true) {
         Segment s;
         Edge e;
         RoadCurve curve;
         while (true) {
            if (!var9.hasNext()) {
               return best;
            }

            s = (Segment)var9.next();
            e = s.edge();
            if ((selected.isEmpty() || selected.contains(e.alignment()))
               && e.structure() != Structure.ELEVATED
               && !e.structure().tunnel()
               && e.toll() == null
               && e.interchange() == null
               && e.form() == null
               && e.rail().sources().isEmpty()
               && !e.profile().roadClass().connector()
               && !e.profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
               curve = s.curve();
               double a0 = across(curve.start(), gate, face);
               double a1 = across(curve.out(), gate, face);
               double a2 = across(curve.in(), gate, face);
               double a3 = across(curve.end(), gate, face);
               if ((!(a0 > 0.0) || !(a1 > 0.0) || !(a2 > 0.0) || !(a3 > 0.0)) && (!(a0 < 0.0) || !(a1 < 0.0) || !(a2 < 0.0) || !(a3 < 0.0))) {
                  if (!fromDoor) {
                     break;
                  }

                  double limit = 192.0 + e.profile().width();
                  if (!outside(curve.start(), curve.out(), curve.in(), curve.end(), gate, face, limit)) {
                     break;
                  }
               }
            }
         }

         List<Sample> points = curve.parameterSamples(0.0125);

         for (int i = 1; i < points.size(); i++) {
            Sample a = points.get(i - 1);
            Sample b = points.get(i);
            double x = across(a.at(), gate, face);
            double z = across(b.at(), gate, face);
            if (!(x * z > 0.0) && !(Math.abs(x - z) < 1.0E-9)) {
               double lo = a.t();
               double hi = b.t();

               for (int k = 0; k < 48; k++) {
                  double t = (lo + hi) * 0.5;
                  if (across(curve.at(t), gate, face) * x > 0.0) {
                     lo = t;
                  } else {
                     hi = t;
                  }
               }

               Point3 point = curve.at((lo + hi) * 0.5);
               double run = (point.x() - gate.getX() - 0.5) * face.getStepX() + (point.z() - gate.getZ() - 0.5) * face.getStepZ();
               double rise = Math.abs(point.y() - gate.getY() + lift);
               if (!(run <= 0.0) && !(run >= nearest) && !(rise > 2.5)) {
                  Point3 t = curve.tangent((lo + hi) * 0.5);
                  double normal = run * Math.abs(t.x() * face.getStepZ() - t.z() * face.getStepX()) / Math.hypot(t.x(), t.z());
                  if (Double.isFinite(normal) && (fromDoor || !(Math.abs(normal - e.profile().width() * 0.5) > 2.25))) {
                     nearest = run;
                     best = new EstateRoads.Street(s, point, (lo + hi) * 0.5);
                  }
               }
            }
         }
      }
   }

   private static boolean outside(Point3 a, Point3 b, Point3 c, Point3 d, BlockPos door, Direction face, double reach) {
      double x = door.getX() + 0.5;
      double z = door.getZ() + 0.5;
      double fx = face.getStepX();
      double fz = face.getStepZ();
      double r0 = (a.x() - x) * fx + (a.z() - z) * fz;
      double r1 = (b.x() - x) * fx + (b.z() - z) * fz;
      double r2 = (c.x() - x) * fx + (c.z() - z) * fz;
      double r3 = (d.x() - x) * fx + (d.z() - z) * fz;
      return r0 > reach && r1 > reach && r2 > reach && r3 > reach || r0 <= 0.0 && r1 <= 0.0 && r2 <= 0.0 && r3 <= 0.0;
   }

   private static Node node(Point3 p) {
      return new Node(UUID.randomUUID(), p, Map.of(), null, TrafficSignals.NONE, true);
   }

   private static CrossSection driveProfile(CrossSection street, int lanes) {
      CrossSection drive = CrossSection.ESTATE_DRIVE;
      if (lanes == 4) {
         ArrayList<Band> bands = new ArrayList<>();

         for (int i = 0; i < 4; i++) {
            bands.add(new Band("lane_" + i, Kind.MOTOR, i < 2 ? Flow.REVERSE : Flow.FORWARD, 3.5, 0.0, "splineroads:road/asphalt"));
         }

         drive = new CrossSection(drive.id(), drive.version(), bands, false, Map.of()).withSpeedLimit(30);
      }

      if (!AdvanceSigns.leftTraffic(street)) {
         return drive;
      } else {
         ArrayList<Band> bands = new ArrayList<>(drive.bands());
         Collections.reverse(bands);
         return new CrossSection(
            drive.id(),
            drive.version(),
            bands,
            drive.dashedCenter(),
            drive.markings(),
            drive.roadClass(),
            drive.medianConversion(),
            drive.lighting(),
            drive.bridge(),
            drive.speedLimit(),
            drive.roadName()
         );
      }
   }

   private static List<Segment> access(UUID owner, Point3 start, Drive drive, Direction face, EstateRoads.Street host, int lanes, boolean frontage) {
      CrossSection street = host.road.edge().profile();
      CrossSection profile = driveProfile(street, lanes);
      boolean terrainWork = true;
      BlockPos end = drive.end();
      double rim = frontage ? 0.0 : 0.5;
      Point3 finish = new Point3(end.getX() + 0.5 - rim * face.getStepX(), end.getY(), end.getZ() + 0.5 - rim * face.getStepZ());
      Node a = node(start);
      Node b = frontage ? new Node(UUID.randomUUID(), finish) : node(finish);
      Point3 axis = face.getStepX() == 0 ? new Point3(finish.x(), finish.y(), start.z()) : new Point3(start.x(), finish.y(), finish.z());
      UUID id = UUID.randomUUID();
      if (start.distance(axis) < 1.0E-6) {
         return RoadJunctions.workSections(leg(owner, id, a, b, RoadCurve.line(start, finish), profile, terrainWork), 64.0, true);
      } else {
         double length = axis.distance(finish);
         Point3 t = host.road.curve().tangent(host.parameter);
         int fx = face.getStepX();
         int fz = face.getStepZ();
         double trim = (street.width() * 0.5 * Math.hypot(t.x(), t.z()) + profile.width() * 0.5 * Math.abs(t.x() * fx + t.z() * fz))
               / Math.abs(t.x() * fz - t.z() * fx)
            + (start.x() - host.at.x()) * fx
            + (start.z() - host.at.z()) * fz;
         double lead = trim >= 15.999999 ? trim + 1.0 : 16.0;
         Point3 at = axis.mix(finish, Math.min(1.0, lead / length));
         Node middle = at.distance(finish) < 1.0E-6 ? b : node(at);
         Point3 out = axis.mix(at, 0.3333333333333333);
         RoadCurve curve = new RoadCurve(start, new Point3(out.x(), start.y(), out.z()), axis.mix(at, 0.6666666666666666), at);
         Segment first = leg(owner, id, a, middle, curve, profile, terrainWork);
         if (middle == b) {
            return List.of(first);
         } else {
            Segment second = leg(owner, UUID.randomUUID(), middle, b, RoadCurve.line(at, finish), profile, terrainWork);
            ArrayList<Segment> all = new ArrayList<>();
            all.add(first);
            all.addAll(RoadJunctions.workSections(new Segment(middle, b, second.edge().withAlignment(id).withPaintPhase(first.ribbon().length())), 64.0, true));
            return all;
         }
      }
   }

   private static Segment leg(UUID owner, UUID id, Node a, Node b, RoadCurve curve, CrossSection profile, boolean terrainWork) {
      return new Segment(
         a, b, new Edge(id, owner, a.id(), b.id(), curve.out(), curve.in(), profile, 5.0, Structure.AUTO, RailPath.NONE, Policy.AUTO, Policy.AUTO, terrainWork)
      );
   }

   static int parkingY(StreetZone.Lot lot) {
      return (HubForecourt.present(lot) ? lot.door() : lot.estate().gate()).getY() - 1;
   }

   static List<ParkingLayout> parkingLayouts(StreetZone.Lot lot) {
      return HubForecourt.present(lot) ? HubForecourt.parking(lot) : ZoneEstate.parking(lot);
   }

   private static List<ParkingJobs.Site> sites(UUID owner, StreetZone.Lot lot) {
      ArrayList<ParkingJobs.Site> sites = new ArrayList<>();
      List<HubForecourt.Court> courts = HubForecourt.courts(lot);
      int index = 0;

      for (ParkingLayout p : parkingLayouts(lot)) {
         int y = parkingY(lot);
         Bounds area = new Bounds(p.x(), p.z(), p.widthX(), p.widthZ());
         Bounds paving = courts.isEmpty() ? area : courts.get(index++).paving();
         String key = owner + "/estate/" + p.x() + "/" + y + "/" + p.z() + "/" + p.widthX() + "/" + p.widthZ();
         sites.add(new ParkingJobs.Site(UUID.nameUUIDFromBytes((key + "/pad").getBytes(StandardCharsets.UTF_8)), paving, y, 0L));
         sites.add(new ParkingJobs.Site(UUID.nameUUIDFromBytes((key + "/mark").getBytes(StandardCharsets.UTF_8)), area, y, p.count()));
      }

      return sites;
   }

   static boolean validParking(ParkingJobs index, UUID owner, StreetZone.Lot lot, boolean undo) {
      return index.validEstate(owner, sites(owner, lot), undo);
   }

   static void parking(ParkingJobs index, UUID owner, StreetZone.Lot lot, boolean undo) {
      index.estate(owner, sites(owner, lot), undo);
   }

   private static Direction edge(int sign, Direction low) {
      return sign == 0 ? null : (sign < 0 ? low : low.getOpposite());
   }

   static void paintParking(StreetZone.Lot lot, Map<BlockPos, BlockState> cells) {
      if (BuiltInRegistries.BLOCK.containsKey(ResourceLocation.tryParse("splineroads:parking_floor"))) {
         BlockState floor = HandPaving.floor(Finish.ASPHALT);
         boolean flip = lot.facing() == Direction.NORTH || lot.facing() == Direction.WEST;

         for (ParkingLayout p : parkingLayouts(lot)) {
            Direction left = p.alongX() ? Direction.WEST : Direction.NORTH;
            Direction near = p.alongX() ? Direction.NORTH : Direction.WEST;
            if (flip) {
               near = near.getOpposite();
            }

            for (int u = 0; u < p.span(); u++) {
               for (int v = 0; v < p.depth(); v++) {
                  Cell cell = p.cell(u, v);
                  int depth = flip ? p.depth() - 1 - v : v;
                  BlockPos pos = new BlockPos(p.x() + (p.alongX() ? u : depth), parkingY(lot), p.z() + (p.alongX() ? depth : u));
                  Mark mark = Mark.of(edge(cell.side(), left), edge(cell.back(), near));
                  cells.put(pos, (BlockState)floor.setValue(ParkingFloor.MARK, mark));
                  if (cell.stop() != Stop.NONE) {
                     cells.put(pos.above(), HandPaving.stop(cell.stop(), left));
                  }
               }
            }
         }
      }
   }

   record Contact(BlockPos gate, UUID alignment) {
   }

   private record Street(Segment road, Point3 at, double parameter) {
   }
}
