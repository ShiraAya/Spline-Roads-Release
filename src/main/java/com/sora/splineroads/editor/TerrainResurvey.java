package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadGraph;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.TallGrassBlock;
import net.minecraft.world.level.block.state.BlockState;

final class TerrainResurvey {
   static boolean compatible(GraphStorage store, ConstructionJobs.Job job, EditHistory.Change planned, EditHistory.Change actual) {
      if (planned.forced() != actual.forced()) return false;
      if (!job.historyRecorded && job.phase == ConstructionJobs.Phase.BUILD) {
         // A staged ramp or a join has an edit request, just like a direct
         // edit. Permit a fresh, equivalent survey, never rewrite history.
         if (job.editRequest!=null) return refreshable(planned,actual);
         if (!planned.previous().equals(actual.previous()) || !planned.shared().equals(actual.shared())) {
            Map<UUID, List<TerrainEdits.Delta>> earlier = new HashMap<>();

            for (int i = 0; i < job.applied; i++) {
               EditHistory.Change step = job.steps.get(i);

               for (RoadGraph.Segment road : step.before()) {
                  earlier.remove(road.edge().id());
               }

               for (RoadGraph.Segment road : step.after()) {
                  earlier.put(road.edge().id(), step.next().entries().getOrDefault(road.edge().id(), List.of()));
               }
            }

            earlier.entrySet().removeIf(entry -> !entry.getValue().equals(store.terrain.getOrDefault(entry.getKey(), List.of())));
            if (!consistent(planned.previous(), actual.previous(), earlier) || !consistent(planned.shared(), actual.shared(), earlier)) {
               return false;
            }
         }

         return consistent(planned.next(), actual.next(), null);
      } else {
         return false;
      }
   }

   static boolean refreshable(EditHistory.Change planned, EditHistory.Change actual) {
      return planned.forced()==actual.forced() && planned.id().equals(actual.id()) && planned.before().equals(actual.before())
         && planned.after().equals(actual.after()) && planned.previous().equals(actual.previous())
         && planned.shared().equals(actual.shared()) && planned.retained().equals(actual.retained())
         && java.util.Objects.equals(planned.decoration(), actual.decoration())
         && consistent(planned.next(),actual.next(),null);
   }

   static IllegalStateException changed(EditHistory.Change planned, EditHistory.Change actual) {
      var expected=new HashMap<BlockPos,TerrainEdits.Delta>();
      for(var d:planned.deltas())expected.put(d.pos(),d);
      for(var d:actual.deltas())if(!d.equals(expected.remove(d.pos())))
         return new IllegalStateException("预览后道路挖填发生变化 · "+d.pos().toShortString());
      if(!expected.isEmpty())return new IllegalStateException("预览后道路挖填发生变化 · "+expected.keySet().iterator().next().toShortString());
      return new IllegalStateException("预览后道路挖填归属已变化，请复核");
   }

   private static boolean consistent(TerrainEdits.Ownership planned, TerrainEdits.Ownership actual, Map<UUID, List<TerrainEdits.Delta>> earlier) {
      HashSet<UUID> roads = new HashSet<>(planned.entries().keySet());
      roads.addAll(actual.entries().keySet());

      label89:
      for (UUID id : roads) {
         List<TerrainEdits.Delta> from = planned.entries().getOrDefault(id, List.of());
         List<TerrainEdits.Delta> to = actual.entries().getOrDefault(id, List.of());
         if (!from.equals(to)) {
            if (earlier == null || earlier.containsKey(id) && new HashSet<>(earlier.get(id)).containsAll(to)) {
               HashMap<BlockPos, TerrainEdits.Delta> left = new HashMap<>();

               for (TerrainEdits.Delta d : from) {
                  left.put(d.pos(), d);
               }

               for (TerrainEdits.Delta d : to) {
                  TerrainEdits.Delta old = left.remove(d.pos());
                  if (!d.equals(old)) {
                     if (old==null) {
                        if(!SiteApproval.natural(TerrainEdits.AIR,d.before()))return false;
                     } else if (!old.after().equals(d.after()) || !SiteApproval.natural(old.before(),d.before())) {
                        return false;
                     }
                  }
               }

               Iterator var13 = left.values().iterator();

               TerrainEdits.Delta old;
               do {
                  if (!var13.hasNext()) {
                     continue label89;
                  }

                  old = (TerrainEdits.Delta)var13.next();
               } while (SiteApproval.natural(old.before(),TerrainEdits.AIR));

               return false;
            }

            return false;
         }
      }

      return true;
   }

   private TerrainResurvey() {
   }
}
