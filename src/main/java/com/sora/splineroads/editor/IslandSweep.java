package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.Roundabouts;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Collect vegetation independently of the collision triangles. Runs as part
 * of the same sliced column plan and writes only into its undoable journal. */
final class IslandSweep {
   private final RoadGraph.Edge edge;
   private final TerrainEdits.View view;
   private final int ground, top;
   final ZoneVegetation vegetation;

   static IslandSweep forRoad(RoadGraph.Segment road, ServerLevel level, TerrainEdits.View view) {
      Point3 center = Roundabouts.apex(road);
      return center == null ? null : new IslandSweep(road.edge(), center.y(), level, view);
   }

   private IslandSweep(RoadGraph.Edge edge, double y, ServerLevel level, TerrainEdits.View view) {
      this.edge = edge;
      this.view = view;
      ground = (int)Math.floor(y);
      top = Math.min(level.getMaxBuildHeight(), ground + 3);
      // Include SR-planted stems. ZoneVegetation assigns crowns to severed
      // trunks; unattached player wood does not count as a natural tree.
      vegetation = new ZoneVegetation(p -> !level.isOutsideBuildHeight(p)
            && level.getWorldBorder().isWithinBounds(p) && level.hasChunkAt(p)
            ? view.at(p).block() : null);
   }

   void sweep(Cell cell, Map<BlockPos, TerrainEdits.Delta> changes) {
      for (int y = ground; y < top; y++) {
         BlockPos p = new BlockPos(cell.x(), y, cell.z());
         var state = view.at(p);
         if (state.block().isAir()) break;
         if (vegetation.removable(p, state.block())) {
            TerrainEdits.add(edge, changes, p, state, TerrainEdits.AIR);
            if (ZoneVegetation.log(state.block())) break; // ColumnPlan.finish handles the whole tree
         } else if (y > ground) break;
      }
   }
}
