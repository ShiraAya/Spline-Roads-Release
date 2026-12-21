package com.sora.splineroads.editor;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

public final class HubForecourt {
   public static final int FRONT = 8;
   static final int HALF = 3;
   private static final int PAD_START = -12;
   private static final int STALL_START = 2;
   private static final int RETURN = 7;
   private static final ParkingLayout.Size STALL = new ParkingLayout.Size(5, 3, 6);

   private HubForecourt() {
   }

   public static boolean present(StreetZone.Lot lot) {
      return lot.link() != null && lot.link().frontage() && HubBuildings.isHub(lot.variant());
   }

   private static int columns(int variant) {
      return switch (HubBuildings.size(variant)) {
         case 1 -> 9;
         case 2 -> 11;
         default -> 17;
      };
   }

   private static int pairs(int variant) {
      return HubBuildings.size(variant) == 1 ? 1 : 2;
   }

   public static int count(int variant) {
      return 4 * pairs(variant) * columns(variant);
   }

   private static int pad(int variant) {
      return 2 + pairs(variant) * (2 * STALL.length() + STALL.aisle());
   }

   private static int end(int variant) {
      return 4 + columns(variant) * STALL.width() - 1;
   }

   public static int width(int variant) {
      return HubBuildings.width(variant) + 2 * (pad(variant) + 7);
   }

   public static List<HubForecourt.Court> courts(StreetZone.Lot lot) {
      if (!present(lot)) {
         return List.of();
      } else {
         int c = lot.width() / 2;
         int v = lot.variant();
         ParkingLayout.Direction orientation = lot.facing().getStepX() != 0 ? ParkingLayout.Direction.X : ParkingLayout.Direction.Z;
         ArrayList<HubForecourt.Court> sites = new ArrayList<>(2);

         for (int side = -1; side <= 1; side += 2) {
            BlockPos a = lot.pos(c + side * (c + 1), 0, -12);
            BlockPos b = lot.pos(c + side * (c + pad(v) + 7), 0, end(v) + 7);
            ParkingLayout.Bounds outer = ParkingLayout.Bounds.of(a.getX(), a.getZ(), b.getX(), b.getZ());
            BlockPos p = lot.pos(c + side * (c + 1), 0, 2);
            BlockPos q = lot.pos(c + side * (c + pad(v)), 0, end(v));
            sites.add(new HubForecourt.Court(outer, ParkingLayout.plan(p.getX(), p.getZ(), q.getX(), q.getZ(), STALL, orientation)));
         }

         return List.copyOf(sites);
      }
   }

   public static List<ParkingLayout> parking(StreetZone.Lot lot) {
      return courts(lot).stream().map(HubForecourt.Court::stalls).toList();
   }

   static List<BlockPos> path(BlockPos door, Direction facing, int variant) {
      int c = HubBuildings.width(variant) / 2;
      int outer = width(variant) / 2;
      Direction right = facing.getClockWise();
      ArrayList<BlockPos> tiles = new ArrayList<>();

      for (int v = -12; v <= end(variant) + 7; v++) {
         for (int x = -outer; x <= outer; x++) {
            if (Math.abs(x) > c || v < 0 && v > -5) {
               tiles.add(door.below().relative(right, x).relative(facing, -v));
            }
         }
      }

      return List.copyOf(tiles);
   }

   static void pave(StreetZone.Lot lot, Map<BlockPos, BlockState> blocks) {
      if (BuiltInRegistries.BLOCK.containsKey(ResourceLocation.tryParse("splineroads:parking_floor"))) {
         BlockState road = HandPaving.floor(ParkingFloor.Finish.ASPHALT);
         int apron = lot.width() / 2;

         for (BlockPos p : lot.path()) {
            int x = Math.abs((p.getX() - lot.door().getX()) * lot.facing().getStepZ() - (p.getZ() - lot.door().getZ()) * lot.facing().getStepX());
            if (x > apron) {
               blocks.put(p, road);
            }
         }

         for (int side = -1; side <= 1; side += 2) {
            for (int x = 13; x <= apron - 3; x++) {
               int rows = Math.min(3, Math.min(x - 12, apron - 2 - x));

               for (int i = 0; i < rows; i++) {
                  ParkingFloor.Mark mark = i == rows - 1 ? ParkingFloor.Mark.of(null, lot.facing().getOpposite()) : ParkingFloor.Mark.ZONE;
                  blocks.put(lot.pos(apron + x * side, -1, -4 + i), (BlockState)road.setValue(ParkingFloor.MARK, mark));
               }
            }
         }

         EstateRoads.paintParking(lot, blocks);
      }
   }

   public record Court(ParkingLayout.Bounds paving, ParkingLayout stalls) {
   }
}
