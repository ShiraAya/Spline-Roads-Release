package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.TunnelRoofContact;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

final class WorldBoundary {
   static WorldBoundary.Mesh compute(Level level, SpatialRoads.Geometry g, List<RoadEnvelope.Deck> neighbors, long stamp) {
      return compute(
         level,
         g.ribbon(),
         g.segment().edge().profile(),
         g.segment().edge().structure(),
         g.segment().edge().leftBoundary(),
         g.segment().edge().rightBoundary(),
         neighbors,
         stamp,
         g.segment().edge().excavation(),
         g.fixtures(),
         List.of(),
         g.segment().edge().interchange()
      );
   }

   static WorldBoundary.Mesh compute(
      Level level,
      RoadRibbon ribbon,
      CrossSection profile,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      List<RoadEnvelope.Deck> neighbors,
      long stamp,
      RoadCut.Layout lining
   ) {
      return compute(level, ribbon, profile, structure, left, right, neighbors, stamp, lining, List.of(), List.of(), null);
   }

   static WorldBoundary.Mesh compute(
      Level level,
      RoadRibbon ribbon,
      CrossSection profile,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      List<RoadEnvelope.Deck> neighbors,
      long stamp,
      RoadCut.Layout lining,
      List<RoadFixtures.Part> fixtures,
      List<TunnelRoofContact.Shell> roofNeighbors,
      InterchangeLayout.Piece piece
   ) {
      return compute(level, ribbon, profile, structure, left, right, neighbors, stamp, lining, fixtures, roofNeighbors, piece, false, false);
   }

   static WorldBoundary.Mesh compute(
      Level level,
      RoadRibbon ribbon,
      CrossSection profile,
      RoadGraph.Structure structure,
      BoundaryMesh.Policy left,
      BoundaryMesh.Policy right,
      List<RoadEnvelope.Deck> neighbors,
      long stamp,
      RoadCut.Layout lining,
      List<RoadFixtures.Part> fixtures,
      List<TunnelRoofContact.Shell> roofNeighbors,
      InterchangeLayout.Piece piece,
      boolean openStart,
      boolean openEnd
   ) {
      HashMap<WorldBoundary.Column, Optional<BoundaryMesh.Ground>> terrain = new HashMap<>();
      ArrayList<WorldBoundary.Observation> observations = level != null && level.isClientSide ? new ArrayList<>() : null;
      CrossSection.Band outsideLeft = profile.bands().get(0);
      CrossSection.Band outsideRight = profile.bands().get(profile.bands().size() - 1);
      boolean direct = piece != null
         && piece.style().supportsSlowRoads(true)
         && profile.roadClass() == CrossSection.RoadClass.RAMP
         && ribbon.stations().stream().anyMatch(s -> s.widening() != null && !s.widening().lateral().isEmpty());
      BoundaryMesh.Terrain survey = (x, z, y, limit) -> terrain.computeIfAbsent(
            new WorldBoundary.Column(x, z, (int)Math.ceil(y - limit), (int)Math.floor(y + limit), Math.round(y * 256.0)), k -> {
               BoundaryMesh.Ground result = ground(level, k, y);
               if (observations != null) {
                  observations.add(new WorldBoundary.Soil(k, y, result));
               }

               return Optional.ofNullable(result);
            }
         )
         .orElse(null);
      boolean roadWalls = false;
      if (!lining.spans().isEmpty()) {
         for (RoadFixtures.Part part : fixtures) {
            if (part.lining() != null && part.lining().roadWall()) {
               roadWalls = true;
               break;
            }
         }
      }
      ArrayList<BoundaryMesh.Face> faces = new ArrayList<>(
         BoundaryMesh.generate(
            ribbon,
            profile.width(),
            structure,
            left,
            right,
            survey,
            neighbors,
            outsideLeft.height(),
            outsideRight.height(),
            lining,
            outsideLeft.kind() == CrossSection.Kind.WALK,
            outsideRight.kind() == CrossSection.Kind.WALK,
            direct || piece != null && piece.diamondRamp(),
            roadWalls ? outsideLeft.material() : null,
            roadWalls ? outsideRight.material() : null
         )
      );
      if (openStart || openEnd) {
         for (boolean start : new boolean[]{true, false}) {
            if (start ? openStart : openEnd) {
               double at = start ? 0.0 : ribbon.length();
               if (left.at(at).mode() == BoundaryMesh.Mode.AUTO && right.at(at).mode() == BoundaryMesh.Mode.AUTO
                     && (!roadWalls || left.at(at).reach() > 0 && right.at(at).reach() > 0)) {
                  faces.addAll(BoundaryMesh.exposedEnd(ribbon, profile.width(), start, lining, survey, neighbors));
               }
            }
         }
      }

      if (roadWalls) {
         BoundaryMesh.wallEnds(faces, ribbon, profile.width(), fixtures, left, right, survey, neighbors, openStart, openEnd);
      }

      HashMap<WorldBoundary.CoverColumn, Optional<TunnelRoofContact.Cover>> covers = new HashMap<>();
      if (lining.spans().stream().anyMatch(RoadCut.Span::roof) || structure.tunnel()) {
         faces.addAll(
            TunnelRoofContact.generate(
               new TunnelRoofContact.Shell(fixtures, profile.width()),
               (x, z, low, high) -> covers.computeIfAbsent(new WorldBoundary.CoverColumn(x, z, (int)Math.ceil(high - 1.0E-7)), k -> {
                  TunnelRoofContact.Cover result = cover(level, k);
                  if (observations != null) {
                     observations.add(new WorldBoundary.Roof(k, result));
                  }

                  return Optional.ofNullable(result);
               }).orElse(null),
               roofNeighbors
            )
         );
      }

      ArrayList<RoadEnvelope.Deck> collision = new ArrayList<>(faces.size());
      HashMap<Footprint.Cell, List<RoadEnvelope.Deck>> cells = new HashMap<>();

      for (BoundaryMesh.Face f : faces) {
         RoadEnvelope.Deck deck = new RoadEnvelope.Deck(f.a(), f.b(), f.c(), 0.0, 0, 0.0);
         collision.add(deck);
         cells.computeIfAbsent(new Footprint.Cell(f.cellX(), f.cellZ()), k -> new ArrayList<>()).add(deck);
      }

      HashMap<Footprint.Cell, WorldBoundary.Heights> surveyed = new HashMap<>();
      HashSet<Long> chunks = new HashSet<>();

      for (WorldBoundary.Column column : terrain.keySet()) {
         surveyed.merge(new Footprint.Cell(column.x(), column.z()), new WorldBoundary.Heights(column.min() - 1, column.max()), WorldBoundary.Heights::union);
         chunks.add(ChunkPos.asLong(column.x() >> 4, column.z() >> 4));
      }

      for (WorldBoundary.CoverColumn column : covers.keySet()) {
         surveyed.merge(new Footprint.Cell(column.x(), column.z()), new WorldBoundary.Heights(column.y(), column.y()), WorldBoundary.Heights::union);
         chunks.add(ChunkPos.asLong(column.x() >> 4, column.z() >> 4));
      }

      return new WorldBoundary.Mesh(
         stamp, List.copyOf(faces), List.copyOf(collision), cells, surveyed, Set.copyOf(chunks), observations == null ? null : List.copyOf(observations)
      );
   }

   private static TunnelRoofContact.Cover cover(Level level, WorldBoundary.CoverColumn column) {
      BlockPos at = new BlockPos(column.x(), column.y(), column.z());
      if (column.y() >= level.getMinBuildHeight()
         && column.y() < level.getMaxBuildHeight()
         && level.getWorldBorder().isWithinBounds(at)
         && level.hasChunkAt(at)) {
         BlockState state = level.getBlockState(at);
         return !RoadCollisionBlocks.isDeck(state)
               && !state.is(BlockTags.LEAVES)
               && state.getFluidState().isEmpty()
               && Block.isShapeFullBlock(state.getCollisionShape(level, at))
            ? new TunnelRoofContact.Cover(column.y(), BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
            : null;
      } else {
         return null;
      }
   }

   private static BoundaryMesh.Ground ground(Level level, WorldBoundary.Column column, double near) {
      MutableBlockPos pos = new MutableBlockPos(column.x, column.min, column.z);
      if (level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)) {
         LevelChunk chunk = level.isClientSide ? level.getChunkSource().getChunkNow(column.x >> 4, column.z >> 4) : null;
         int min = Math.max(level.getMinBuildHeight() + 1, column.min);
         int max = Math.min(level.getMaxBuildHeight(), column.max);
         int upper = Math.max(min, Math.min(max + 1, (int)Math.ceil(near)));
         int lower = upper - 1;
         MutableBlockPos above = new MutableBlockPos(column.x, 0, column.z);
         boolean buried = true;
         BlockState highest = null;

         while (lower >= min || upper <= max) {
            int top = upper > max || lower >= min && !(upper - near <= near - lower) ? lower-- : upper++;
            pos.setY(top - 1);
            BlockState state = chunk == null ? level.getBlockState(pos) : chunk.getBlockState(pos);
            if (!RoadCollisionBlocks.isDeck(state) && state.getFluidState().isEmpty() && Block.isShapeFullBlock(state.getCollisionShape(level, pos))) {
               if (top == max) {
                  highest = state;
               }

               above.setY(top);
               BlockState cover = chunk != null && top != level.getMaxBuildHeight() ? chunk.getBlockState(above) : level.getBlockState(above);
               if (cover.getFluidState().isEmpty() && (RoadCollisionBlocks.isDeck(cover) || cover.getCollisionShape(level, above).isEmpty())) {
                  return new BoundaryMesh.Ground(top, BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
               }
            } else {
               buried = false;
            }
         }

         return buried && highest != null ? new BoundaryMesh.Ground(max + 1, BuiltInRegistries.BLOCK.getKey(highest.getBlock()).toString()) : null;
      } else {
         return null;
      }
   }

   private WorldBoundary() {
   }

   private record Column(int x, int z, int min, int max, long heightKey) {
   }

   private record CoverColumn(int x, int z, int y) {
   }

   record Heights(int bottom, int top) {
      WorldBoundary.Heights union(WorldBoundary.Heights other) {
         return new WorldBoundary.Heights(Math.min(this.bottom, other.bottom), Math.max(this.top, other.top));
      }
   }

   record Mesh(
      long stamp,
      List<BoundaryMesh.Face> faces,
      List<RoadEnvelope.Deck> collision,
      Map<Footprint.Cell, List<RoadEnvelope.Deck>> cells,
      Map<Footprint.Cell, WorldBoundary.Heights> surveyed,
      Set<Long> surveyedChunks,
      List<WorldBoundary.Observation> observations
   ) {
      Mesh(
         long stamp,
         List<BoundaryMesh.Face> faces,
         List<RoadEnvelope.Deck> collision,
         Map<Footprint.Cell, List<RoadEnvelope.Deck>> cells,
         Map<Footprint.Cell, WorldBoundary.Heights> surveyed,
         Set<Long> surveyedChunks
      ) {
         this(stamp, faces, collision, cells, surveyed, surveyedChunks, null);
      }

      boolean unchanged(Level level) {
         if (this.observations != null && level != null && level.isClientSide) {
            for (WorldBoundary.Observation observation : this.observations) {
               if (!observation.unchanged(level)) {
                  return false;
               }
            }

            return true;
         } else {
            return false;
         }
      }
   }

   private interface Observation {
      boolean unchanged(Level var1);
   }

   private record Roof(WorldBoundary.CoverColumn column, TunnelRoofContact.Cover value) implements WorldBoundary.Observation {
      @Override
      public boolean unchanged(Level level) {
         return Objects.equals(this.value, WorldBoundary.cover(level, this.column));
      }
   }

   private record Soil(WorldBoundary.Column column, double near, BoundaryMesh.Ground value) implements WorldBoundary.Observation {
      @Override
      public boolean unchanged(Level level) {
         return Objects.equals(this.value, WorldBoundary.ground(level, this.column, this.near));
      }
   }
}
