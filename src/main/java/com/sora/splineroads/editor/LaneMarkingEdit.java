package com.sora.splineroads.editor;

import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

final class LaneMarkingEdit {
   static EditHistory.Change plan(ServerPlayer player, GraphStorage store, CompoundTag input) {
      ListTag rows = input.getList("Selected", 10);
      if (!rows.isEmpty() && rows.size() <= 256) {
         String key = input.getString("Divider");

         RoadPaint.Pattern pattern;
         try {
            pattern = RoadPaint.Pattern.valueOf(input.getString("Pattern"));
         } catch (IllegalArgumentException var29) {
            throw new IllegalArgumentException("请选择白或黄的车道分界线线型");
         }

         if (!RoadPaint.dividerPattern(pattern)) {
            throw new IllegalArgumentException("不支持此局部分界线线型");
         } else {
            ArrayList<RoadGraph.Segment> before = new ArrayList<>();
            ArrayList<RoadGraph.Segment> after = new ArrayList<>();
            HashSet<UUID> seen = new HashSet<>();
            Set<UUID> authored = null;
            RoadGraph.Segment previous = null;
            double previousEnd = 0.0;

            for (Tag item : rows) {
               CompoundTag row = (CompoundTag)item;
               UUID id = row.getUUID("Id");
               RoadGraph.Segment road = store.graph.segment(id);
               if (road != null && seen.add(id) && row.contains("Version", 4) && row.getLong("Version") == store.graph.versionOf(id)) {
                  EditorServer.requireOwner(player, road);
                  EditorServer.checkArea(player, store.spatial.get(id));
                  if (authored == null) {
                     authored = store.spatial.dividerRoad(id);
                  }

                  RoadGraph.Edge edge = road.edge();
                  CrossSection profile = edge.profile();
                  if (authored.contains(id) && RoadPaint.hasAuthoredLines(edge) && RoadPaint.dividerFlow(profile, key) != CrossSection.Flow.NONE) {
                     double from = row.getDouble("From");
                     double to = row.getDouble("To");
                     RoadRibbon path = RoadPaint.dividerPath(store.spatial.get(id).ribbon(), store.spatial.ribbon(id));
                     RoadPaint.Line line = RoadPaint.lines(profile).stream().filter(l -> l.key().equals(key)).findFirst().orElseThrow();
                     List<RoadPaint.DividerSpan> spans = RoadPaint.dividerSpans(road, store.spatial.get(id).ribbon(), path, line);
                     if (row.contains("From", 6)
                        && row.contains("To", 6)
                        && Double.isFinite(from)
                        && Double.isFinite(to)
                        && !(to - from < 1.0E-5)
                        && !spans.stream().noneMatch(span -> from >= span.from() - 1.0E-5 && to <= span.to() + 1.0E-5)) {
                        if (previous == null
                           || previous.end().id().equals(road.start().id()) && !(Math.abs(previousEnd - previous.ribbon().length()) > 0.01) && !(from > 0.01)) {
                           HashMap<String, RoadPaint.Style> styles = new HashMap<>(profile.markings());
                           RoadPaint.Style style = styles.getOrDefault(key, line.standard());
                           styles.put(key, style.paint(new RoadPaint.Range(edge.paintPhase() + from, edge.paintPhase() + to, pattern)));
                           before.add(road);
                           after.add(new RoadGraph.Segment(road.start(), road.end(), edge.withProfile(profile.withMarkings(styles))));
                           previous = road;
                           previousEnd = to;
                           continue;
                        }

                        throw new IllegalArgumentException("框选区域须沿同一根分界线连续");
                     }

                     throw new IllegalArgumentException("分界线起止里程无效，请重新框选路面");
                  }

                  throw new IllegalArgumentException("只能选择同一路段上一条同向机动车道分界线");
               }

               throw new IllegalArgumentException("道路已变化，请重新框选分界线");
            }

            if (before.equals(after)) {
               throw new IllegalArgumentException("框选范围已使用此线型");
            } else {
               TerrainEdits.Ownership terrain = TerrainEdits.subset(store.terrain, before);
               return new EditHistory.Change(UUID.randomUUID(), before, after, terrain, terrain, TerrainEdits.Ownership.EMPTY);
            }
         }
      } else {
         throw new IllegalArgumentException("请框选同一条车道分界线的一段");
      }
   }

   static boolean onlyMarkings(EditHistory.Change change) {
      if (!change.before().isEmpty() && change.before().size() == change.after().size() && change.previous().equals(change.next())) {
         boolean changed = false;
         int i = 0;

         while (i < change.before().size()) {
            RoadGraph.Segment old = change.before().get(i);
            RoadGraph.Segment next = change.after().get(i);
            if (old.start().equals(next.start()) && old.end().equals(next.end())) {
               CrossSection profile = next.edge().profile();
               CrossSection previous = old.edge().profile();
               if (old.edge().equals(next.edge().withProfile(previous)) && previous.sameBaseAs(profile)) {
                  changed |= !previous.markings().equals(profile.markings());
                  i++;
                  continue;
               }

               return false;
            }

            return false;
         }

         return changed;
      } else {
         return false;
      }
   }

   static List<SpatialRoads.Geometry> geometry(GraphStorage store, EditHistory.Change change) {
      ArrayList<SpatialRoads.Geometry> result = new ArrayList<>();

      for (int i = 0; i < change.after().size(); i++) {
         RoadGraph.Segment road = change.after().get(i);
         SpatialRoads.Geometry g = store.spatial.get(road.edge().id());
         if (g == null || !g.segment().equals(change.before().get(i))) {
            throw new IllegalStateException("道路已变化，请重新框选分界线");
         }

         RoadGraph.Segment s = g.presented();
         RoadGraph.Edge visible = s.edge().withProfile(s.edge().profile().withMarkings(road.edge().profile().markings()));
         result.add(
            new SpatialRoads.Geometry(
               road,
               new RoadGraph.Segment(s.start(), s.end(), visible),
               g.ribbon(),
               g.decks(),
               g.cells(),
               g.chunks(),
               g.fixtures(),
               g.fittings(),
               g.fixtureCells()
            )
         );
      }

      return List.copyOf(result);
   }

   private LaneMarkingEdit() {
   }
}
