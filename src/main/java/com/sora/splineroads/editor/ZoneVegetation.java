package com.sora.splineroads.editor;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IntSummaryStatistics;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.BambooSaplingBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DeadBushBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.HangingRootsBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MushroomBlock;
import net.minecraft.world.level.block.PinkPetalsBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TallGrassBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

final class ZoneVegetation {
   private final Function<BlockPos, BlockState> read;
   private final Map<BlockPos, Boolean> timber = new HashMap<>();
   private ServerLevel source;
   private Set<BlockPos> authored;

   ZoneVegetation(ServerLevel level) {
      this((Function<BlockPos, BlockState>)(p -> !level.isOutsideBuildHeight(p) && level.hasChunkAt(p) ? level.getBlockState(p) : null));
      this.source = level;
   }

   ZoneVegetation(Function<BlockPos, BlockState> read) {
      this.read = read;
   }

   static ZoneVegetation forLevel(Level level) {
      return forSurvey(level, level::getBlockState);
   }

   static ZoneVegetation forSurvey(Level level, Function<BlockPos, BlockState> sample) {
      ZoneVegetation plants = new ZoneVegetation(
         (Function<BlockPos, BlockState>)(p -> !level.isOutsideBuildHeight(p) && level.getWorldBorder().isWithinBounds(p) && level.hasChunkAt(p)
            ? sample.apply(p)
            : null)
      );
      if (level instanceof ServerLevel world) {
         plants.source = world;
      }

      return plants;
   }

   boolean planted(BlockPos pos) {
      if (this.source == null) {
         return false;
      } else {
         if (this.authored == null) {
            this.authored = GraphStorage.stored(this.source).history.plantedStems();
         }

         return this.authored.contains(pos);
      }
   }

   Set<BlockPos> clearTree(BlockPos cut) {
      return this.clearTrees(List.of(cut));
   }

   Set<BlockPos> clearTrees(Collection<BlockPos> cuts) {
      HashSet<BlockPos> examined = new HashSet<>();
      LinkedHashSet<BlockPos> stems = new LinkedHashSet<>();

      for (BlockPos pos : cuts) {
         selectStems(pos, cuts, examined, stems);
      }

      if (stems.isEmpty()) {
         return Set.of();
      } else {
         HashMap<BlockPos, Integer> nearest = new HashMap<>();
         HashMap<BlockPos, Integer> other = new HashMap<>();
         ArrayDeque<BlockPos> front = new ArrayDeque<>(stems);
         ArrayDeque<BlockPos> rivals = new ArrayDeque<>();
         Direction[] dirs = Direction.values();

         while (!front.isEmpty()) {
            BlockPos p = front.remove();
            int d = nearest.getOrDefault(p, 0);
            BlockState parent = this.read.apply(p);

            for (Direction dir : dirs) {
               BlockPos q = p.relative(dir);
               if (!stems.contains(q) && !nearest.containsKey(q)) {
                  BlockState s = this.read.apply(q);
                  if (d > 0 && (s == null || s.is(BlockTags.LOGS) || log(s))) {
                     if (other.putIfAbsent(p, 1) == null) {
                        rivals.add(p);
                     }
                  } else if (d < 12 && s != null && leaf(s) && sameCanopy(parent, s)) {
                     nearest.put(q, d + 1);
                     front.add(q);
                  }
               }
            }
         }

         while (!rivals.isEmpty()) {
            BlockPos p = rivals.remove();
            int d = other.get(p);
            if (d < 6) {
               for (Direction dirx : dirs) {
                  BlockPos q = p.relative(dirx);
                  if (nearest.containsKey(q) && other.putIfAbsent(q, d + 1) == null) {
                     rivals.add(q);
                  }
               }
            }
         }

         LinkedHashSet<BlockPos> result = new LinkedHashSet<>(stems);
         nearest.forEach((p, dx) -> {
            if (dx <= 6 && dx < other.getOrDefault(p, 7)) {
               result.add(p);
            }
         });
         return result;
      }
   }

   // Also used by the explicit polygon tool. Yield between trunk clusters
   // without changing the road/lot rules or splitting shared branches.
   void selectStems(BlockPos pos, Collection<BlockPos> cuts, Set<BlockPos> examined, Set<BlockPos> stems) {
      if (examined.contains(pos)) return;
      BlockState root = this.read.apply(pos);
      if (root != null && log(root) && !root.hasBlockEntity() && root.getFluidState().isEmpty()) {
         LinkedHashSet<BlockPos> cluster = new LinkedHashSet<>();
         boolean complete = this.collect(pos.immutable(), root.getBlock(), cluster);
         examined.addAll(cluster);
         if (complete) this.severed(cluster, cuts, stems);
      }
   }

   private void severed(Set<BlockPos> logs, Collection<BlockPos> cuts, Set<BlockPos> stems) {
      int low = logs.stream().mapToInt(Vec3i::getY).min().orElseThrow();
      LinkedHashSet<BlockPos> roots = new LinkedHashSet<>();

      for (BlockPos p : logs) {
         if (!logs.contains(p.below())) {
            BlockState base = this.read.apply(p.below());
            if (p.getY() == low || base != null && !base.isAir() && !leaf(base) && !log(base) && !plant(base)) {
               roots.add(p);
            }
         }
      }

      BlockState timber = this.read.apply(roots.iterator().next());
      boolean giant = timber.is(Blocks.DARK_OAK_LOG) || timber.is(Blocks.SPRUCE_LOG) || timber.is(Blocks.JUNGLE_LOG);
      LinkedHashSet<BlockPos> cut = new LinkedHashSet<>();
      LinkedHashSet<BlockPos> saved = new LinkedHashSet<>();

      while (!roots.isEmpty()) {
         BlockPos px = Collections.min(roots);
         List<BlockPos> group = List.of(px);
         if (giant) {
            List<BlockPos> square = List.of(px, px.east(), px.south(), px.east().south());
            if (roots.containsAll(square) && square.stream().allMatch(qx -> logs.contains(qx.above()))) {
               group = square;
            }
         }

         roots.removeAll(group);
         LinkedHashSet<BlockPos> columns = new LinkedHashSet<>();

         for (BlockPos q : group) {
            for (BlockPos at = q; logs.contains(at); at = at.above()) {
               columns.add(at);
            }
         }

         boolean fell = !Collections.disjoint(columns, cuts) && columns.stream().noneMatch(this::planted);
         (fell ? cut : saved).addAll(columns);
      }

      if (!cut.isEmpty()) {
         if (saved.isEmpty()) {
            cut.addAll(logs);
         } else {
            ArrayDeque<BlockPos> visit = new ArrayDeque<>(saved);
            visit.addAll(cut);

            while (!visit.isEmpty()) {
               BlockPos px = visit.remove();

               for (int dy = -1; dy <= 1; dy++) {
                  for (int dx = -1; dx <= 1; dx++) {
                     for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = px.offset(dx, dy, dz);
                        if (logs.contains(q) && !cut.contains(q) && !saved.contains(q)) {
                           (saved.contains(px) ? saved : cut).add(q);
                           visit.add(q);
                        }
                     }
                  }
               }
            }
         }

         if (cut.stream().noneMatch(this::planted) && this.naturalStem(cut)) {
            stems.addAll(cut);
         }
      }
   }

   static boolean sameCanopy(BlockState from, BlockState leaf) {
      if (from.is(leaf.getBlock())) {
         return true;
      } else if (!leaf.is(Blocks.AZALEA_LEAVES) && !leaf.is(Blocks.FLOWERING_AZALEA_LEAVES)) {
         String wood = name(from);
         return wood.endsWith("_log") && name(leaf).equals(wood.substring(0, wood.length() - 4) + "_leaves");
      } else {
         return from.is(Blocks.OAK_LOG) || from.is(Blocks.AZALEA_LEAVES) || from.is(Blocks.FLOWERING_AZALEA_LEAVES);
      }
   }

   static boolean removable(ServerLevel level, BlockPos p, BlockState state) {
      return new ZoneVegetation(level).removable(p, state);
   }

   boolean removable(BlockPos p, BlockState state) {
      if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) {
         return false;
      } else if (leaf(state) || plant(state)) {
         return true;
      } else if (!log(state)) {
         return false;
      } else {
         Boolean known = this.timber.get(p);
         if (known != null) {
            return known;
         } else {
            HashSet<BlockPos> connected = new HashSet<>();
            boolean natural = this.tree(p.immutable(), state.getBlock(), connected);

            for (BlockPos at : connected) {
               this.timber.put(at, natural);
            }

            return natural;
         }
      }
   }

   int clearanceTop(BlockPos floor, int first, int top, int limit) {
      boolean stem = false;

      for (int y = top; y >= first; y--) {
         BlockPos p = floor.atY(y);
         BlockState s = this.read.apply(p);
         if (s == null || s.isAir()) {
            return top;
         }

         if (!leaf(s)) {
            stem = log(s) && this.removable(p, s);
            break;
         }
      }

      if (!stem) {
         return top;
      } else {
         while (top + 1 < limit) {
            BlockPos px = floor.atY(top + 1);
            BlockState sx = this.read.apply(px);
            if (sx == null || sx.isAir() || !leaf(sx) && (!log(sx) || !this.removable(px, sx))) {
               break;
            }

            top++;
         }

         return top;
      }
   }

   private static boolean plant(BlockState state) {
      Block b = state.getBlock();
      return !(b instanceof CropBlock) && !(b instanceof PitcherCropBlock) && !(b instanceof FlowerPotBlock) && !state.is(BlockTags.CROPS)
         ? b instanceof FlowerBlock
            || b instanceof TallGrassBlock
            || b instanceof DoublePlantBlock
            || b instanceof DeadBushBlock
            || b instanceof SaplingBlock
            || b instanceof MushroomBlock
            || b instanceof PinkPetalsBlock
            || b instanceof AzaleaBlock
            || b instanceof VineBlock
            || b instanceof BambooStalkBlock
            || b instanceof BambooSaplingBlock
            || b instanceof SugarCaneBlock
            || b instanceof CactusBlock
            || b instanceof HangingRootsBlock
            || b instanceof SweetBerryBushBlock
            || state.is(Blocks.MOSS_CARPET)
            || state.is(Blocks.SPORE_BLOSSOM)
            || state.is(BlockTags.FLOWERS)
            || state.is(BlockTags.SAPLINGS)
         : false;
   }

   static boolean leaf(BlockState s) {
      return (s.getBlock() instanceof LeavesBlock || s.is(BlockTags.LEAVES))
         && s.hasProperty(LeavesBlock.PERSISTENT)
         && !(Boolean)s.getValue(LeavesBlock.PERSISTENT)
         && !s.hasBlockEntity()
         && s.getFluidState().isEmpty();
   }

   private static String name(BlockState s) {
      return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
   }

   static boolean log(BlockState s) {
      if (!(s.getBlock() instanceof RotatedPillarBlock) && !s.is(BlockTags.LOGS)) {
         return false;
      } else {
         String name = name(s);
         return !name.startsWith("stripped_") && !name.endsWith("_wood") && (s.is(BlockTags.OVERWORLD_NATURAL_LOGS) || name.endsWith("_log"));
      }
   }

   private static boolean structure(BlockState s) {
      Block b = s.getBlock();
      if (s.isAir()) {
         return false;
      } else if (!s.hasBlockEntity()
         && !s.is(BlockTags.PLANKS)
         && !(b instanceof StairBlock)
         && !(b instanceof SlabBlock)
         && !(b instanceof FenceBlock)
         && !(b instanceof WallBlock)
         && !(b instanceof DoorBlock)
         && !(b instanceof TrapDoorBlock)
         && !(b instanceof LadderBlock)
         && !(b instanceof TorchBlock)
         && !(b instanceof LanternBlock)) {
         String name = name(s);
         return name.endsWith("_planks") || name.startsWith("stripped_") || name.endsWith("_wood");
      } else {
         return true;
      }
   }

   private boolean tree(BlockPos start, Block wood, Set<BlockPos> seen) {
      return this.collect(start, wood, seen) && this.naturalStem(seen);
   }

   private boolean collect(BlockPos start, Block wood, Set<BlockPos> seen) {
      ArrayDeque<BlockPos> todo = new ArrayDeque<>();
      todo.add(start);
      seen.add(start);

      while (!todo.isEmpty()) {
         BlockPos p = todo.remove();

         for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
               for (int dz = -1; dz <= 1; dz++) {
                  if (dy != 0 || dx != 0 || dz != 0) {
                     BlockPos q = p.offset(dx, dy, dz);
                     if (!seen.contains(q)) {
                        BlockState s = this.read.apply(q);
                        if (s != null && s.is(wood)) {
                           if (s.hasBlockEntity() || !s.getFluidState().isEmpty() || Boolean.FALSE.equals(this.timber.get(q))) {
                              return false;
                           }

                           if (seen.size() >= 512) {
                              return false;
                           }

                           seen.add(q);
                           todo.add(q);
                        }
                     }
                  }
               }
            }
         }
      }

      return true;
   }

   private boolean naturalStem(Set<BlockPos> seen) {
      IntSummaryStatistics heights = seen.stream().mapToInt(Vec3i::getY).summaryStatistics();
      int bottom = heights.getMin();
      int top = heights.getMax();
      if (top == bottom) {
         return false;
      } else {
         int x0 = Integer.MAX_VALUE;
         int x1 = Integer.MIN_VALUE;
         int z0 = x0;
         int z1 = x1;
         boolean crown = false;
         HashSet<BlockPos> leaves = new HashSet<>();

         for (BlockPos p : seen) {
            if (p.getY() == bottom) {
               x0 = Math.min(x0, p.getX());
               x1 = Math.max(x1, p.getX());
               z0 = Math.min(z0, p.getZ());
               z1 = Math.max(z1, p.getZ());
               BlockState root = this.read.apply(p);
               if (root == null || root.hasProperty(RotatedPillarBlock.AXIS) && root.getValue(RotatedPillarBlock.AXIS) != Axis.Y) {
                  return false;
               }
            }

            for (Direction dir : Direction.values()) {
               if (dir != Direction.DOWN || p.getY() != bottom) {
                  BlockPos q = p.relative(dir);
                  if (!seen.contains(q)) {
                     BlockState s = this.read.apply(q);
                     if (s != null) {
                        if (structure(s)) {
                           return false;
                        }

                        if (p.getY() >= bottom + (top - bottom) / 2 && leaf(s)) {
                           leaves.add(q);
                           if (dir == Direction.UP) {
                              crown = true;
                           }
                        }
                     }
                  }
               }
            }
         }

         if (x1 - x0 <= 1 && z1 - z0 <= 1 && crown && leaves.size() >= 3) {
            return true;
         } else if (leaves.size() >= 3 && top - bottom >= 2) {
            for (BlockPos p : seen) {
               if (this.planted(p)) {
                  return false;
               }

               if (!seen.contains(p.below())) {
                  BlockState ground = this.read.apply(p.below());
                  if (ground == null) {
                     return false;
                  }

                  if (!ground.isAir() && !leaf(ground) && !plant(ground)) {
                     if (!ground.is(BlockTags.DIRT) && !ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT) && !ground.is(Blocks.MOSS_BLOCK)) {
                        return false;
                     }

                     BlockPos apex = p;

                     while (true) {
                        BlockState log = this.read.apply(apex);
                        if (log == null || log.hasProperty(RotatedPillarBlock.AXIS) && log.getValue(RotatedPillarBlock.AXIS) != Axis.Y) {
                           return false;
                        }

                        if (!seen.contains(apex.above())) {
                           if (apex.getY() >= p.getY() + 2 && this.foliage(apex, 4)) {
                              break;
                           }

                           return false;
                        }

                        apex = apex.above();
                     }
                  } else if (p.getY() < bottom + 2 || !this.foliage(p, 1)) {
                     return false;
                  }
               }
            }

            return true;
         } else {
            return false;
         }
      }
   }

   private boolean foliage(BlockPos tip, int needed) {
      BlockState wood = this.read.apply(tip);

      for (int dy = 0; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
               BlockState s = this.read.apply(tip.offset(dx, dy, dz));
               if (s != null && leaf(s) && sameCanopy(wood, s)) {
                  if (--needed == 0) {
                     return true;
                  }
               }
            }
         }
      }

      return false;
   }
}
