package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.BakedRoadDecks.Preparation;
import com.sora.splineroads.editor.EditHistory.Change;
import com.sora.splineroads.editor.SpatialRoads.Geometry;
import com.sora.splineroads.editor.StreetLighting.ObstacleChecks;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.CrossSection.Kind;
import com.sora.splineroads.graph.LaneTapers.Lane;
import com.sora.splineroads.graph.RoadEnvelope.Deck;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadRibbon.Station;
import com.sora.splineroads.graph.StreetLights.Site;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class ZoneRoadwork implements AutoCloseable {
   final StreetZone.Lot lot;
   final long revision;
   private final CompletableFuture<Change> layout;
   private final boolean replay;
   private final boolean undo;
   private EditorServer.ChangeValidation validation;
   private List<Geometry> geometry;
   private TerrainEdits.Preparation terrain;
   private Preparation bake;
   private int refreshed;
   private Change change;
   private List<TerrainEdits.Delta> pavement;

   ZoneRoadwork(GraphStorage store, UUID owner, StreetZone.Lot lot, Change saved, boolean undo, Set<UUID> streets) {
      this.lot = lot;
      this.undo = undo;
      this.replay = saved != null;
      this.revision = store.graph.revision();
      if (this.replay) {
         this.layout = CompletableFuture.completedFuture(saved);
      } else {
         List<Segment> roads = store.graph.edges().stream().map(e -> store.graph.segment(e.id())).toList();
         boolean forced = ForceBuild.enabled();
         this.layout = CompletableFuture.supplyAsync(() -> {
            try (var policy = ForceBuild.scope(forced)) {
               return EstateRoads.planSelected(owner, lot, roads, streets);
            }
         });
      }
   }

   @Override
   public void close() {
      this.layout.cancel(false);
      if (this.bake != null) {
         this.bake.close();
      }
   }

   private static IllegalArgumentException conflict(Throwable e) {
      return new IllegalArgumentException(Objects.requireNonNullElse(e.getMessage(), "入口或车场有冲突"), e);
   }

   private void check(GraphStorage store, UUID owner) {
      if (this.revision != store.graph.revision()) {
         throw new IllegalArgumentException("园区接路期间路网已变化");
      } else if (!EstateRoads.validParking(store.parking, owner, this.lot, this.undo)) {
         throw new IllegalArgumentException(this.undo ? "停车场已修改，保留此地块" : "与现有停车场重叠");
      }
   }

   static boolean isolatedDrive(Change change, boolean undo) {
      List<Segment> before = undo ? change.after() : change.before();
      List<Segment> after = undo ? change.before() : change.after();
      if (after.size() != before.size() + 1) {
         return false;
      } else if (before.isEmpty()) {
         return after.get(0).edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id());
      } else {
         HashMap<UUID, Segment> additions = new HashMap<>();

         for (Segment s : after) {
            if (additions.put(s.edge().id(), s) != null) {
               return false;
            }
         }

         ArrayList<Segment> updated = new ArrayList<>();

         for (Segment sx : before) {
            Segment replacement = additions.remove(sx.edge().id());
            if (replacement == null) {
               return false;
            }

            updated.add(replacement);
         }

         Segment drive = additions.values().iterator().next();
         if (!drive.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
            return false;
         } else {
            for (int i = 0; i < before.size(); i++) {
               if (!PierPriority.frontageAdjustment(before.get(i), updated.get(i), drive)) {
                  return false;
               }
            }

            return true;
         }
      }
   }

   boolean advance(ServerPlayer player, GraphStorage live, ZoneRoadwork.Batch batch) {
      GraphStorage store = batch == null ? live : batch.shadow;
      Map<BlockPos, TerrainEdits.State> projected = batch == null ? Map.of() : batch.projected;
      this.check(store, player.getUUID());
      if (batch != null && !EstateRoads.validParking(live.parking, player.getUUID(), this.lot, false)) {
         throw new IllegalArgumentException("与现有停车场重叠");
      } else if (!this.layout.isDone()) {
         return false;
      } else {
         long until = System.nanoTime() + 3000000L;

         try {
            if (this.validation == null) {
               this.change = Objects.requireNonNull(this.layout.join());
               boolean isolated = this.lot.link() != null && !this.lot.link().connected();
               if (!isolated && (this.change.after().isEmpty() || this.change.before().isEmpty())) {
                  throw new IllegalArgumentException("入口未连接到所选街道");
               }

               if (!this.replay) {
                  if (this.lot.estate() != null || HubForecourt.present(this.lot)) {
                     ZoneSurface.checkParking(player.serverLevel(), this.lot, live.parking.sites());
                  }

                  this.change = keepVergeLights(EditorServer.planStructures(player.serverLevel(), store, this.change));
               }

               if (isolated && !isolatedDrive(this.change, this.undo)) {
                  throw new IllegalArgumentException("独立站场的站前路记录无效");
               }

               this.validation = new EditorServer.ChangeValidation(player, store, this.change, null);
            }

            if (this.geometry == null) {
               while (!this.validation.advance()) {
                  if (System.nanoTime() >= until) {
                     return false;
                  }
               }

               this.geometry = this.validation.result();
               BridgeFoundations.verify(player.serverLevel(), this.change, this.geometry);
               if (this.replay) {
                  return true;
               }
            }

            if (!this.replay && this.pavement == null) {
               if (this.terrain == null) {
                  this.terrain = new TerrainEdits.Preparation(player, store, this.change, this.geometry, p -> {
                     TerrainEdits.State prior = projected.get(p);
                     if (prior == null) {
                        return TerrainEdits.State.at(player.serverLevel(), p);
                     } else {
                        return RoadCollisionBlocks.isDeck(prior.block()) ? TerrainEdits.AIR : prior;
                     }
                  }).forZone();
               }

               if (this.bake == null) {
                  while (!this.terrain.advance()) {
                     if (System.nanoTime() >= until) {
                        return false;
                     }
                  }

                  if (!this.terrain.current()) {
                     throw new BakedRoadDecks.Stale();
                  }

                  this.change = this.terrain.result();
                  // TerrainEdits already limits edits to the fitted road volume, checks
                  // bedrock, and records block entities. A second material filter here
                  // rejected valid cuts before they could reach the zone journal.
                  this.bake = new Preparation(
                     player, store, this.change, this.change.before().stream().map(s -> store.spatial.get(s.edge().id())).toList(), this.geometry, projected
                  );
               }

               while (!this.bake.tracking(this.terrain).advance()) {
                  if (this.bake.progress() == 0 || System.nanoTime() >= until) {
                     return false;
                  }
               }

               this.pavement = this.bake.result().refreshed(player,this.terrain).verify(player, store, this.change);
               return true;
            } else {
               return true;
            }
         } catch (BakedRoadDecks.Stale stale) {
            // Keep the selected street/layout, rebuild only the short-lived
            // observations. On commit they must still match the approval.
            if(++refreshed>3)throw new StreetZone.Facility("接路处地形持续变化",lot.door());
            if(bake!=null)bake.close();
            bake=null; terrain=null;
            return false;
         } catch (CompletionException var15) {
            if (!(var15.getCause() instanceof IllegalArgumentException) && !(var15.getCause() instanceof IllegalStateException)) {
               throw var15;
            } else {
               throw conflict(var15.getCause());
            }
         } catch (IllegalStateException var16) {
            throw conflict(var16);
         }
      }
   }

   void remember(SiteApproval approval){approval.road(this.pavement);}
   void check(SiteApproval approval){approval.checkRoad(this.pavement);}

   Set<BlockPos> additions() {
      HashSet<BlockPos> result = new HashSet<>();

      for (TerrainEdits.Delta d : this.pavement) {
         if (RoadCollisionBlocks.isDeck(d.after().block()) && !RoadCollisionBlocks.isDeck(d.before().block())) {
            result.add(d.pos());
         }
      }

      return result;
   }

   StreetZone.Lot fitted(ServerLevel level) {
      if (this.lot.link() != null) {
         return this.lot;
      } else {
         StreetZone.Lot next = ZoneEstate.inset(this.lot, this.lot, this.additions());
         if (next == this.lot) {
            return this.lot;
         } else {
            StreetZone.check(level, this.lot);
            return ZoneSurface.inspect(level, next, null, null);
         }
      }
   }

   void project(ServerPlayer player, ZoneRoadwork.Batch batch, Set<BlockPos> additions) {
      GraphStorage s = batch.shadow;
      s.graph.replace(this.revision, this.change.before(), this.change.after(), player.getUUID(), EditorServer.administrator(player));
      s.spatial.replaceGeometry(this.change.before().stream().map(r -> r.edge().id()).toList(), this.geometry);
      s.spatial.refreshGuides();

      for (Segment r : this.change.before()) {
         s.terrain.remove(r.edge().id());
      }

      s.terrain.putAll(this.change.next().entries());
      EstateRoads.parking(s.parking, player.getUUID(), this.lot, false);

      for (TerrainEdits.Delta d : this.pavement) {
         batch.projected.put(d.pos(), d.after());
      }

      ZoneSurface.includeRoad(this.lot,this.change.deltas());
      batch.added.addAll(additions);
   }

   private static Change keepVergeLights(Change c) {
      LinkedHashMap<UUID, List<Site>> lamps = new LinkedHashMap<>();
      HashSet<UUID> walk = new HashSet<>();

      for (Segment s : c.before()) {
         Edge e = s.edge();
         lamps.computeIfAbsent(e.alignment(), k -> new ArrayList<>()).addAll(e.streetLights());
         if (e.profile().bands().stream().anyMatch(b -> b.kind() == Kind.WALK)) {
            walk.add(e.alignment());
         }
      }

      if (lamps.isEmpty()) {
         return c;
      } else {
         ArrayList<Segment> after = new ArrayList<>(c.after());
         HashMap<UUID, List<Deck>> openings = new HashMap<>();

         for (Segment drive : after) {
            Edge e = drive.edge();
            if (drive.start().oneSide() && !lamps.containsKey(e.alignment()) && e.profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
               HashSet<UUID> hosts = new HashSet<>();

               for (Segment section : after) {
                  Edge h = section.edge();
                  if (walk.contains(h.alignment())
                     && (h.start().equals(e.start()) || h.end().equals(e.start()))
                     && !h.profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
                     hosts.add(h.alignment());
                  }
               }

               if (!hosts.isEmpty()) {
                  List<Deck> decks = RoadEnvelope.decks(drive.ribbon(), e.profile(), e.clearance());

                  for (UUID host : hosts) {
                     openings.computeIfAbsent(host, k -> new ArrayList<>()).addAll(decks);
                  }
               }
            }
         }

         ObstacleChecks checks = new ObstacleChecks();

         for (Entry<UUID, List<Site>> entry : lamps.entrySet()) {
            LinkedHashMap<Integer, RoadRibbon> paths = new LinkedHashMap<>();
            HashMap<Integer, List<Site>> lights = new HashMap<>();

            for (int i = 0; i < after.size(); i++) {
               if (after.get(i).edge().alignment().equals(entry.getKey())) {
                  paths.put(i, after.get(i).ribbon());
                  lights.put(i, new ArrayList<>());
               }
            }

            List<Deck> drives = openings.get(entry.getKey());

            for (Site site : entry.getValue()) {
               int nearest = -1;
               double distance = Double.POSITIVE_INFINITY;

               for (Entry<Integer, RoadRibbon> path : paths.entrySet()) {
                  RoadRibbon ribbon = path.getValue();
                  double d = ribbon.station(Gantries.project(ribbon, site.foot())).center().distance(site.foot());
                  if (d < distance) {
                     nearest = path.getKey();
                     distance = d;
                  }
               }

               if (nearest < 0) {
                  throw new IllegalArgumentException("接路会移除原有路灯");
               }

               if (drives != null && checks.blocked(site.parts().stream().flatMap(p -> p.collision().stream()).toList(), drives)) {
                  RoadRibbon pathx = paths.get(nearest);
                  Station at = pathx.station(Gantries.project(pathx, site.foot()));
                  Point3 d = site.foot().sub(at.center());
                  double x = d.x() * at.rightX() + d.z() * at.rightZ();
                  List<Lane> lanes = LaneTapers.lanes(after.get(nearest).edge().profile());
                  if (lanes.stream().noneMatch(l -> l.center() < x) || lanes.stream().noneMatch(l -> l.center() > x)) {
                     continue;
                  }
               }

               lights.get(nearest).add(site);
            }

            for (Integer ix : paths.keySet()) {
               Segment sx = after.get(ix);
               after.set(ix, new Segment(sx.start(), sx.end(), sx.edge().withStreetLights(lights.get(ix))));
            }
         }

         return new Change(c.id(), c.before(), List.copyOf(after), c.previous(), c.next(), c.shared());
      }
   }

   Change change() {
      return this.change;
   }

   List<TerrainEdits.Delta> combine(List<TerrainEdits.Delta> plot) {
      return combine(plot, this.pavement, this.lot.door().getY());
   }

   // Both inputs already have unique coordinates. Keep insertion order for
   // recovery and reverse replay without indexing the much larger excavation.
   static List<TerrainEdits.Delta> combine(List<TerrainEdits.Delta> plot, List<TerrainEdits.Delta> pavement, int doorY) {
      if (pavement.isEmpty()) return plot;
      LinkedHashMap<BlockPos, TerrainEdits.Delta> road = new LinkedHashMap<>();
      for (var d : pavement) road.put(d.pos(), d);
      ArrayList<TerrainEdits.Delta> combined = new ArrayList<>(plot.size() + road.size());
      for (var old : plot) {
         var d = road.remove(old.pos());
         if (d == null) {
            combined.add(old);
            continue;
         }
         if (!ForceBuild.enabled() && !old.after().equals(d.after())
               && !old.after().block().isAir()
               && (!RoadCollisionBlocks.isDeck(d.after().block()) || d.pos().getY() >= doorY)) {
            throw new IllegalArgumentException("园区铺装与接路相交 · " + d.pos().toShortString());
         }
         combined.add(d);
      }
      combined.addAll(road.values());
      return List.copyOf(combined);
   }

   void verify(ServerPlayer player, GraphStorage store) {
      this.check(store, player.getUUID());
      if (!TerrainEdits.subset(store.terrain, this.change.before()).equals(this.change.previous())) {
         throw new IllegalArgumentException("接路处地形归属已变化");
      } else {
         if (!this.replay) {
            try {
               TerrainEdits.verify(player, this.change.deltas());
               this.bake.result().refreshed(player,this.terrain).verify(player, store, this.change);
            } catch (BakedRoadDecks.Stale stale) {
               throw new SiteApproval.Refresh("接路处地形持续变化 · "+lot.door().toShortString());
            } catch (IllegalStateException var4) {
               throw conflict(var4);
            }
         }
      }
   }

   void finish(ServerPlayer player, GraphStorage store) {
      this.check(store, player.getUUID());
      EditorServer.installEstate(player, store, this.revision, this.change, this.geometry, this.lot, this.undo);
   }

   static final class Batch {
      final GraphStorage shadow;
      final Map<BlockPos, TerrainEdits.State> projected = new HashMap<>();
      final Set<BlockPos> added = new HashSet<>();
      final Map<Integer, StreetZone.Lot> sources = new LinkedHashMap<>();

      Batch(GraphStorage live) {
         this.shadow = live.planningCopy();
      }
   }
}
