package com.sora.splineroads.editor;

import com.sora.splineroads.graph.BridgePiers;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.DeckClipIndex;
import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadRibbon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;

final class PierPriority {
   private PierPriority() {
   }

   static EditHistory.Change plan(
      LevelReader level, GraphStorage store, EditHistory.Change change, Map<Long, List<RoadEnvelope.Deck>> reserved, Function<BlockPos, BlockState> blocks
   ) {
      // The caller opted into an overlap. Leave neighbouring roads' existing
      // bearings and ownership intact instead of moving or deleting a pier.
      if (ForceBuild.enabled()) return change;
      if (!change.after().isEmpty() && !store.spatial.empty()) {
         HashSet<UUID> replaced = new HashSet<>();
         HashSet<UUID> existing = new HashSet<>();

         for (RoadGraph.Segment road : change.before()) {
            replaced.add(road.edge().id());
            existing.add(road.edge().alignment());
         }

         ArrayList<SpatialRoads.Geometry> incoming = new ArrayList<>();
         TreeMap<UUID, SpatialRoads.Geometry> hosts = new TreeMap<>();

         for (RoadGraph.Segment road : change.after()) {
            RoadGraph.Edge edge = road.edge();
            if (!existing.contains(edge.alignment())) {
               SpatialRoads.Geometry g = SpatialRoads.Geometry.of(road, store.spatial.guided(road));
               incoming.add(g);

               for (long chunk : g.chunks()) {
                  for (UUID id : store.spatial.in(chunk)) {
                     if (!replaced.contains(id)) {
                        SpatialRoads.Geometry host = store.spatial.get(id);
                        if (automatic(host.segment().edge())) {
                           hosts.put(id, host);
                        }
                     }
                  }
               }
            }
         }

         if (incoming.isEmpty()) {
            return change;
         } else {
            for (RoadGraph.Segment roadx : change.after()) {
               if (existing.contains(roadx.edge().alignment()) && automatic(roadx.edge())) {
                  hosts.put(roadx.edge().id(), SpatialRoads.Geometry.of(roadx, store.spatial.guided(roadx)));
               }
            }

            if (hosts.isEmpty()) {
               return change;
            } else {
               ArrayList<RoadEnvelope.Deck> surfaces = new ArrayList<>();

               for (SpatialRoads.Geometry g : incoming) {
                  surfaces.addAll(g.decks());
                  surfaces.addAll(g.fittings());
               }

               DeckClipIndex drawn = new DeckClipIndex(surfaces);
               ArrayList<RoadGraph.Segment> before = new ArrayList<>(change.before());
               LinkedHashMap<UUID, RoadGraph.Segment> after = new LinkedHashMap<>();

               for (RoadGraph.Segment roadxx : change.after()) {
                  after.put(roadxx.edge().id(), roadxx);
               }

               boolean changed = false;

               for (SpatialRoads.Geometry host : hosts.values()) {
                  RoadGraph.Segment roadxx = host.segment();
                  RoadGraph.Edge edge = roadxx.edge();
                  BridgePiers.Layout layout = edge.supports();
                  HashSet<BridgePiers.Pier> hit = new HashSet<>();

                  for (BridgePiers.Pier pier : layout.piers()) {
                     if (intersects(BridgePiers.parts(pier, edge, host.decks()), drawn)) {
                        hit.add(pier);
                     }
                  }

                  if (!hit.isEmpty()) {
                     ArrayList<RoadEnvelope.Deck> obstacles = new ArrayList<>();
                     ArrayList<RoadEnvelope.Deck> seats = new ArrayList<>();
                     HashSet<UUID> ids = new HashSet<>();
                     HashSet<RoadJunctions.Hub> hubs = new HashSet<>();
                     HashSet<RoadEnvelope.Deck> future = new HashSet<>();

                     for (long key : host.chunks()) {
                        ids.addAll(store.spatial.in(key));
                        future.addAll(reserved.getOrDefault(key, List.of()));
                     }

                     ids.removeAll(replaced);
                     ids.removeAll(after.keySet());
                     ids.remove(edge.id());

                     for (UUID idx : ids) {
                        SpatialRoads.Geometry other = store.spatial.get(idx);
                        List<RoadEnvelope.Deck> decks = BridgeFoundations.seatingDecks(store.spatial.solid(idx), other.segment());
                        obstacles.addAll(decks);
                        seats.addAll(decks);
                        obstacles.addAll(other.fittings());
                        store.spatial.gatherHubs(other, hubs);
                     }

                     for (RoadJunctions.Hub hub : hubs) {
                        obstacles.addAll(hub.deck());
                     }

                     for (RoadGraph.Segment peer : after.values()) {
                        if (!peer.edge().id().equals(edge.id())) {
                           SpatialRoads.Geometry g = SpatialRoads.Geometry.of(peer, store.spatial.guided(peer));
                           obstacles.addAll(g.decks());
                           seats.addAll(g.decks());
                           obstacles.addAll(g.fittings());
                        }
                     }

                     obstacles.addAll(future);

                     for (RoadEnvelope.Deck face : host.fittings()) {
                        if (!face.pier()) {
                           obstacles.add(face);
                        }
                     }

                     ArrayList<BridgePiers.Pier> fixed = new ArrayList<>();

                     for (BridgePiers.Pier pierx : layout.piers()) {
                        if (!hit.contains(pierx)) {
                           fixed.add(pierx);
                           addFaces(obstacles, host, pierx);
                        }
                     }

                     DeckClipIndex bearing = new DeckClipIndex(seats.stream().filter(RoadEnvelope.Deck::plantingSeat).toList());

                     for (BridgePiers.Pier pierxx : layout.piers()) {
                        if (hit.contains(pierxx)) {
                           LatestPreviewWork.check();
                           BridgePiers.Pier moved = move(level, blocks, host, pierxx, fixed, new DeckClipIndex(obstacles), bearing);
                           if (moved != null) {
                              fixed.add(moved);
                              addFaces(obstacles, host, moved);
                           }
                        }
                     }

                     fixed.sort(Comparator.comparingDouble(BridgePiers.Pier::station));
                     BridgePiers.Layout updated = new BridgePiers.Layout(true, fixed, layout.spans(), layout.offset(), layout.runLength());
                     if (!after.containsKey(edge.id())) {
                        before.add(roadxx);
                     }

                     after.put(edge.id(), new RoadGraph.Segment(roadxx.start(), roadxx.end(), edge.withSupports(updated)));
                     changed = true;
                  }
               }

               return changed
                  ? new EditHistory.Change(change.id(), before, List.copyOf(after.values()), change.previous(), change.next(), change.shared())
                  : change;
            }
         }
      } else {
         return change;
      }
   }

   static boolean onlySupports(RoadGraph.Segment old, RoadGraph.Segment next) {
      if (old != null && old.start().equals(next.start()) && old.end().equals(next.end())) {
         BridgePiers.Layout a = old.edge().supports();
         BridgePiers.Layout b = next.edge().supports();
         return a.resolved()
            && b.resolved()
            && a.offset() == b.offset()
            && a.runLength() == b.runLength()
            && a.spans().equals(b.spans())
            && !a.piers().equals(b.piers())
            && old.edge().withSupports(b).equals(next.edge());
      } else {
         return false;
      }
   }

   static boolean frontageAdjustment(RoadGraph.Segment old, RoadGraph.Segment next, RoadGraph.Segment drive) {
      if (automatic(old.edge()) && onlySupports(old, next)) {
         List<BridgePiers.Pier> prior = old.edge().supports().piers();
         List<BridgePiers.Pier> adjusted = next.edge().supports().piers();
         if (adjusted.size() > prior.size()) {
            return false;
         } else {
            SpatialRoads.Geometry base = SpatialRoads.Geometry.of(old);
            SpatialRoads.Geometry incoming = SpatialRoads.Geometry.of(drive);
            ArrayList<RoadEnvelope.Deck> surfaces = new ArrayList<>(incoming.decks());
            surfaces.addAll(incoming.fittings());
            DeckClipIndex drawn = new DeckClipIndex(surfaces);
            ArrayList<BridgePiers.Pier> displaced = new ArrayList<>();

            for (BridgePiers.Pier pier : prior) {
               if (!adjusted.contains(pier)) {
                  if (!intersects(BridgePiers.parts(pier, old.edge(), base.decks()), drawn)) {
                     return false;
                  }

                  displaced.add(pier);
               }
            }

            if (displaced.isEmpty()) {
               return false;
            } else {
               for (BridgePiers.Pier pierx : adjusted) {
                  if (!prior.contains(pierx)) {
                     if (intersects(BridgePiers.parts(pierx, next.edge(), base.decks()), drawn)) {
                        return false;
                     }

                     if (displaced.stream().noneMatch(p -> Math.abs(p.station() - pierx.station()) <= 16.0)) {
                        return false;
                     }
                  }
               }

               return true;
            }
         }
      } else {
         return false;
      }
   }

   private static boolean automatic(RoadGraph.Edge e) {
      return e.supports().resolved()
         && !e.supports().piers().isEmpty()
         && (e.structure() == RoadGraph.Structure.ELEVATED || e.structure() == RoadGraph.Structure.AUTO);
   }

   private static void addFaces(List<RoadEnvelope.Deck> output, SpatialRoads.Geometry host, BridgePiers.Pier pier) {
      for (RoadFixtures.Part part : BridgePiers.parts(pier, host.segment().edge(), host.decks())) {
         for (RoadEnvelope.Deck face : part.collision()) {
            output.add(face.asPier());
         }
      }
   }

   private static boolean intersects(List<RoadFixtures.Part> parts, DeckClipIndex index) {
      ArrayList<RoadEnvelope.Deck> local = new ArrayList<>();

      for (RoadFixtures.Part part : parts) {
         for (RoadEnvelope.Deck face : part.collision()) {
            local.clear();
            index.collect(face.a(), face.b(), face.c(), face.c(), local);
            RoadEnvelope.Deck solid = face.asPier();

            for (RoadEnvelope.Deck other : local) {
               if (RoadEnvelope.check(solid, other) != null) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private static BridgePiers.Pier move(
      LevelReader level,
      Function<BlockPos, BlockState> blocks,
      SpatialRoads.Geometry host,
      BridgePiers.Pier old,
      List<BridgePiers.Pier> fixed,
      DeckClipIndex obstacles,
      DeckClipIndex seats
   ) {
      if (old.shared() != null) {
         return null;
      } else {
         RoadGraph.Segment road = host.segment();
         RoadGraph.Edge edge = road.edge();
         RoadRibbon ribbon = host.ribbon();
         RoadRibbon.Station origin = ribbon.station(old.station());
         Point3 offset = old.soffit().sub(origin.center());
         double lateral = offset.x() * origin.rightX() + offset.z() * origin.rightZ();
         double depth = edge.structure() == RoadGraph.Structure.ELEVATED ? edge.profile().bridge().girderDepth() : 0.0;
         double lift = edge.profile().bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0.0);
         boolean portal = old.rightFloor() != null;
         double lo = 0.0;
         double hi = ribbon.length() - 1.0E-7;

         for (BridgePiers.Pier other : fixed) {
            if (other.station() < old.station()) {
               lo = Math.max(lo, other.station() + 10.0);
            } else {
               hi = Math.min(hi, other.station() - 10.0);
            }
         }

         for (boolean side : new boolean[]{false, true}) {
            for (int i = 0; i <= 64 && (!side || !portal); i++) {
               double at = old.station() + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 0.5;
               if (!(at < lo) && !(at > hi) && !edge.supports().spans().stream().noneMatch(s -> at >= s.from() && at < s.to())) {
                  RoadRibbon.Station row = ribbon.station(at);
                  double half = edge.profile().width() * row.widthScale() / 2.0;
                  double roof = row.center().y() + lift - 0.35 - depth;
                  double limit = half - (old.single() ? 1.1 : 1.4);

                  for (int j = 0; j <= (side ? 4.0 * limit : 0.0); j++) {
                     double x = side ? (j % 2 == 0 ? 1 : -1) * ((j + 1) / 2) * 0.5 : lateral;
                     if ((portal || !(Math.abs(x) > limit + 1.0E-7)) && (!(Math.abs(x - lateral) < 1.0E-7) || !side && i != 0)) {
                        double reach = portal ? old.reach() : Math.min(half, Math.max(old.reach(), Math.abs(x) + 1.25));
                        Point3 center = BridgePiers.physicalOffset(row, x);
                        Point3 probe = new Point3(center.x(), roof, center.z());
                        Point3 delta = new Point3(row.rightX() * reach, 0.0, row.rightZ() * reach);
                        double floor = BridgeFoundations.foundation(
                           level, blocks, portal ? probe.sub(delta) : probe, portal ? 2.15 : (old.single() ? 1.5 : 1.9), seats, row.rightX(), row.rightZ()
                        );
                        if (Double.isFinite(floor) && !(roof - floor < 2.0)) {
                           Point3 foot = portal ? probe.sub(delta) : probe;
                           RoadFixtures.Part post = BridgePiers.post(new Point3(foot.x(), floor, foot.z()), portal ? 1.9 : 1.5, 1.0, row.rightX(), row.rightZ());
                           if (!intersects(List.of(post), obstacles)) {
                              double y = BridgePiers.bearingHeight(
                                 ribbon, host.decks(), at, reach, old.single(), portal, depth, roof, !old.single() && !portal ? 0.0 : x
                              );
                              if (!(y - floor < 2.0)) {
                                 Point3 head = new Point3(center.x(), y, center.z());
                                 Double right = portal
                                    ? BridgeFoundations.foundation(level, blocks, head.add(delta), 2.15, seats, row.rightX(), row.rightZ())
                                    : null;
                                 if (right == null || Double.isFinite(right) && !(y - right < 2.0)) {
                                    BridgePiers.Pier next = new BridgePiers.Pier(
                                       at, head, floor, row.rightX(), row.rightZ(), reach, old.single(), right, !old.single() && !portal ? -x : 0.0
                                    );
                                    if (BridgeFoundations.fitsParts(
                                       level, blocks, BridgePiers.parts(next, edge, host.decks()), obstacles, false, state -> !state.hasBlockEntity()
                                    )) {
                                       return next;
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

         return null;
      }
   }
}
