package com.sora.splineroads.editor;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

final class HubRails {
   private HubRails() {
   }

   static CompletableFuture<Void> survey(ServerLevel level, StreetZone.Lot lot, UUID id) {
      MetroPlan plan = HubBuildings.rails(lot);
      return plan.markers() ? CompletableFuture.completedFuture(null) : MetroBridge.apply(level, id, plan, false, true, new HubRails.Volume(lot));
   }

   static CompletableFuture<Void> apply(ServerLevel level, ZoneJobs.Page page, boolean undo, boolean check) {
      MetroPage rails = page.rails();
      return rails.plan().markers()
         ? CompletableFuture.completedFuture(null)
         : MetroBridge.apply(level, rails.id(), rails.plan(), undo, check, new HubRails.Volume(page.lot()));
   }

   static boolean ready(CompletableFuture<Void> future) {
      if (!future.isDone()) {
         return false;
      } else {
         try {
            future.join();
            return true;
         } catch (CompletionException var2) {
            throw new IllegalArgumentException(Objects.toString(var2.getCause().getMessage(), "MTR 站台轨道校验失败"), var2);
         }
      }
   }

   static ZoneJobs.Page journal(StreetZone.Lot lot, List<TerrainEdits.Delta> changes, EditHistory.Change roads, UUID project, MetroPlan plan, boolean undo) {
      return journal(lot, changes, roads, project, plan, undo, false);
   }

   static ZoneJobs.Page journal(StreetZone.Lot lot, List<TerrainEdits.Delta> changes, EditHistory.Change roads, UUID project, MetroPlan plan, boolean undo, boolean forced) {
      List<TerrainEdits.Delta> forward = changes;
      if (undo) {
         ArrayList<TerrainEdits.Delta> original = new ArrayList<>(changes.size());

         for (int i = changes.size() - 1; i >= 0; i--) {
            original.add(changes.get(i).reversed());
         }

         forward = original;
      }

      MetroPage receipt = MetroPage.create(project, plan, forward);
      MetroPage.Ready ready = receipt.prepare(null, undo, forced);
      return new ZoneJobs.Page(lot, ready.changes(), ready.journal(), roads, receipt);
   }

   static final class Volume extends AbstractSet<BlockPos> {
      final BlockPos lo;
      final BlockPos hi;

      Volume(StreetZone.Lot lot) {
         BlockPos a = lot.pos(0, -1, 0);
         BlockPos b = lot.pos(lot.width() - 1, HubBuildings.height(lot.variant()) - 1, lot.depth() - 1);
         this.lo = new BlockPos(Math.min(a.getX(), b.getX()), a.getY(), Math.min(a.getZ(), b.getZ()));
         this.hi = new BlockPos(Math.max(a.getX(), b.getX()), b.getY(), Math.max(a.getZ(), b.getZ()));
      }

      @Override
      public int size() {
         return (this.hi.getX() - this.lo.getX() + 1) * (this.hi.getY() - this.lo.getY() + 1) * (this.hi.getZ() - this.lo.getZ() + 1);
      }

      @Override
      public boolean contains(Object o) {
         return o instanceof BlockPos p
            && this.lo.getX() <= p.getX()
            && p.getX() <= this.hi.getX()
            && this.lo.getY() <= p.getY()
            && p.getY() <= this.hi.getY()
            && this.lo.getZ() <= p.getZ()
            && p.getZ() <= this.hi.getZ();
      }

      @Override
      public Iterator<BlockPos> iterator() {
         return BlockPos.betweenClosedStream(this.lo, this.hi).<BlockPos>map(BlockPos::immutable).iterator();
      }
   }
}
