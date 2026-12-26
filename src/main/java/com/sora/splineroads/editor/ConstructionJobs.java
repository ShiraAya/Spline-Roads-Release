package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.BridgeDesign;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.CycleUnderpass;
import com.sora.splineroads.graph.DiamondLayout;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.InterchangeSigns;
import com.sora.splineroads.graph.LaneJunctions;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RampOptions;
import com.sora.splineroads.graph.RoadCurve;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.TollStation;
import com.sora.splineroads.graph.TrafficSignals;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.border.WorldBorder;

final class ConstructionJobs {
   static final TicketType<UUID> TICKET = TicketType.create("splineroads_construction", UUID::compareTo);
   boolean retentionChanged;
   private final Map<UUID, ConstructionJobs.Job> jobs = new LinkedHashMap<>();
   private int turn;
   private int inspectionTurn;
   private ConstructionJobs.Job checkpointJob;
   private final Map<UUID, ConstructionJobs.HistoryLoad> historyLoads = new LinkedHashMap<>();
   private final Map<UUID, ConstructionJobs.Inspection> inspections = new LinkedHashMap<>();

   void collectHistory(Map<UUID, Long> all) {
      for (ConstructionJobs.Job job : this.jobs.values()) {
         if (job.finished()) {
            all.merge(job.historyId(), job.finishedAt, Math::max);
         }
      }
   }

   boolean retainHistory(Set<UUID> ids) {
      return this.jobs.values().removeIf(job -> job.finished() && !ids.contains(job.historyId()));
   }

   private void completed(ConstructionJobs.Job job) {
      if (job.finished()) {
         job.undoBySection = false;
         job.terrainSnapshots.clear();
         job.finishedAt = HistoryRetention.nextTime();
         this.retentionChanged = true;
      }
   }

   void awaitHistoryChunks(ServerPlayer p, EditHistory.Change change, boolean undo, long request, long missing) {
      ServerLevel level = p.serverLevel();
      if (!BuildWorkload.intersectsBorder(level.getWorldBorder(), missing)) {
         throw new IllegalArgumentException("历史操作所需区块超出世界边界");
      } else {
         ConstructionJobs.HistoryLoad pending = this.historyLoads.get(p.getUUID());
         if (pending == null || !pending.change.equals(change.id()) || pending.undo != undo) {
            Set<Long> keys = chunks(level.getWorldBorder(), change.before(), change.after());
            if (pending != null) {
               pending.release(level);
            }

            pending = new ConstructionJobs.HistoryLoad(change.id(), undo, keys);
            this.historyLoads.put(p.getUUID(), pending);
         }

         pending.needed.add(missing);
         pending.request = request;
         pending.expires = level.getGameTime() + 1200L;
      }
   }

   private void loadHistory(ServerLevel level, GraphStorage store) {
      Iterator<Entry<UUID, ConstructionJobs.HistoryLoad>> it = this.historyLoads.entrySet().iterator();

      while (it.hasNext()) {
         Entry<UUID, ConstructionJobs.HistoryLoad> entry = it.next();
         ConstructionJobs.HistoryLoad pending = entry.getValue();
         ServerPlayer p = level.getServer().getPlayerList().getPlayer(entry.getKey());
         if (p != null && p.serverLevel() == level) {
            CompoundTag reply = EditorNetwork.message("status");
            reply.putLong("Request", pending.request);

            try {
               if (!p.isCreative() || !p.mayBuild()) {
                  throw new IllegalArgumentException("建造权限已改变");
               }

               EditHistory.Change change = store.history.pending(p.getUUID(), pending.undo);
               if (!change.id().equals(pending.change)) {
                  throw new IllegalArgumentException("历史记录已改变，请重新操作");
               }

               if (level.getGameTime() > pending.expires) {
                  throw new IllegalStateException("区块载入超时，请重试");
               }

               int requested = 0;
               boolean ready = true;

               for (long key : pending.needed) {
                  ChunkPos pos = new ChunkPos(key);
                  if (pending.held.add(key)) {
                     level.getChunkSource().addRegionTicket(TICKET, pos, 0, pending.ticket);
                  }

                  if (level.getChunkSource().getChunkNow(pos.x, pos.z) == null) {
                     ready = false;
                     if (++requested >= 2) {
                        break;
                     }
                  }
               }

               if (!ready) {
                  continue;
               }

               EditorServer.applyRoadHistory(p, store, change, pending.undo);
               reply.putString("Text", pending.undo ? "已撤销" : "已重做");
            } catch (BuildWorkload.NeedsChunks var15) {
               if (BuildWorkload.intersectsBorder(level.getWorldBorder(), var15.chunk) && pending.needed.add(var15.chunk)) {
                  continue;
               }

               reply.putBoolean("Error", true);
               reply.putString("Text", "无法载入历史操作所需区块");
            } catch (IllegalStateException | IllegalArgumentException var16) {
               reply.putBoolean("Error", true);
               reply.putString("Text", Objects.toString(var16.getMessage(), "历史操作中断"));
            }

            pending.release(level);
            it.remove();
            EditorNetwork.tell(p, reply);
         } else {
            pending.release(level);
            it.remove();
         }
      }
   }

   void discardNodePreview(ServerPlayer player, GraphStorage store, UUID draft) {
      this.discardPreview(player, store, draft, "nodeBatch");
   }

   void discardFreeRampPreview(ServerPlayer player, GraphStorage store, UUID draft) {
      this.discardPreview(player, store, draft, "freeRamp");
   }

   void discardOtherFreeRampPreviews(ServerPlayer player, GraphStorage store, UUID draft) {
      boolean removed = false;
      Iterator<ConstructionJobs.Job> it = this.jobs.values().iterator();

      while (it.hasNext()) {
         ConstructionJobs.Job job = it.next();
         if (job.owner.equals(player.getUUID())
            && job.freeRampEdit()
            && job.applied == 0
            && (job.phase == ConstructionJobs.Phase.PLAN || job.phase == ConstructionJobs.Phase.REVIEW)
            && !Objects.equals(job.draft, draft)) {
            job.release(player.serverLevel());
            job.forgetPlanning();
            it.remove();
            removed = true;
         }
      }

      if (removed) {
         store.setDirty();
      }
   }

   private void discardPreview(ServerPlayer player, GraphStorage store, UUID draft, String operation) {
      boolean removed = false;
      Iterator<ConstructionJobs.Job> it = this.jobs.values().iterator();

      while (it.hasNext()) {
         ConstructionJobs.Job job = it.next();
         if (job.owner.equals(player.getUUID())
            && draft.equals(job.draft)
            && job.editRequest != null
            && job.editRequest.getString("Op").equals(operation)
            && job.applied == 0
            && (job.phase == ConstructionJobs.Phase.PLAN || job.phase == ConstructionJobs.Phase.REVIEW)) {
            job.release(player.serverLevel());
            job.forgetPlanning();
            it.remove();
            removed = true;
         }
      }

      if (removed) {
         store.setDirty();
      }
   }

   void dropInspection(ServerPlayer player) {
      ConstructionJobs.Inspection old = this.inspections.remove(player.getUUID());
      if (old != null) {
         old.job.release(player.serverLevel());
      }
   }

   void inspect(ServerPlayer p, GraphStorage store, EditHistory.Change change, CompoundTag request, CompoundTag reply) {
      this.dropInspection(p);
      List<RoadGraph.Segment> parts = ConstructionOrder.hostOrder(change.before());
      Collections.reverse(parts);
      parts.addAll(ConstructionOrder.hostOrder(change.after()));
      ConstructionJobs.Job j = new ConstructionJobs.Job(UUID.randomUUID(), p.getUUID(), parts, store.graph.revision());
      j.editRequest = request.copy();
      j.keepSurvey = "interchange".equals(request.getString("Op"))
         && change.after().stream().anyMatch(segment -> TrafficSignals.slowPath(segment.edge().profile()));
      j.removalCount = change.before().size();
      this.inspections.put(j.owner, new ConstructionJobs.Inspection(j, request.getLong("Request")));
      reply.putUUID("Inspection", j.id);
   }

   void acceptInspection(ServerPlayer player, GraphStorage store, UUID id, CompoundTag reply) {
      ConstructionJobs.Inspection scan = this.inspections.get(player.getUUID());
      if (scan != null
         && scan.job.id.equals(id)
         && scan.job.forced == ForceBuild.enabled()
         && scan.conflicts == 0
         && scan.job.phase == ConstructionJobs.Phase.REVIEW
         && scan.job.revision == store.graph.revision()) {
         ConstructionJobs.Job job = scan.job;
         job.requireCreationAllowed(store.graph);
         job.buildWhenReady(true);
         job.phase = ConstructionJobs.Phase.BUILD;
         job.inspectedInterchange = job.sections.stream().anyMatch(part -> part.edge().interchange() != null);
         this.inspections.remove(job.owner);
         this.jobs.put(job.id, job);
         store.setDirty();
         reply.putBoolean("Queued", true);
         reply.putBoolean("StartRequested", job.buildWhenClear);
         reply.putBoolean("JobReply", true);
         describe(job, reply, false, 0);
      } else {
         throw new IllegalArgumentException("预检已失效，请重新预览立交");
      }
   }

   private void inspectTick(ServerLevel level, GraphStorage store) {
      if (!this.inspections.isEmpty()) {
         MinecraftServer server = level.getServer();
         boolean spare = this.inspections.size() == 1
            && server.getPlayerCount() == 1
            && server.getAverageTickTimeNanos() / 1_000_000.0 < 30.0F
            && this.jobs.values().stream().noneMatch(ConstructionJobs.Job::active);
         long until = System.nanoTime() + (spare ? 10000000 : 4000000);
         ArrayList<ConstructionJobs.Inspection> scans = new ArrayList<>(this.inspections.values());
         int first = Math.floorMod(this.inspectionTurn++, scans.size());

         for (int i = 0; i < scans.size(); i++) {
            ConstructionJobs.Inspection scan = scans.get((first + i) % scans.size());
            ConstructionJobs.Job j = scan.job;
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(j.owner);
            if (p != null && p.serverLevel() == level && p.isCreative() && p.mayBuild()) {
               if (j.revision != store.graph.revision()) {
                  CompoundTag msg = EditorNetwork.message("status");
                  msg.putLong("Request", scan.request);
                  msg.putBoolean("InspectionUpdate", true);
                  msg.putBoolean("InspectionInvalid", true);
                  msg.putString("Text", "路网已变化，请重新预览");
                  EditorNetwork.tell(p, msg);
                  j.release(level);
                  this.inspections.remove(j.owner);
               } else {
                  if (j.phase == ConstructionJobs.Phase.REVIEW && (scan.conflicts != 0 || level.getGameTime() > j.surveyUntil)) {
                     j.dropSurvey(level);
                  }

                  if (j.phase != ConstructionJobs.Phase.REVIEW && System.nanoTime() < until) {
                     while (true) {
                        ConstructionJobs.Progress prior = j.progress();
                        inspectSection(level, store, p, scan, until);
                        if (j.phase != ConstructionJobs.Phase.PLAN || j.paused || j.progress().equals(prior) || System.nanoTime() >= until) {
                           break;
                        }
                     }
                  }
               }
            } else {
               j.release(level);
               this.inspections.remove(j.owner);
            }
         }
      }
   }

   private static void inspectSection(ServerLevel level, GraphStorage store, ServerPlayer p, ConstructionJobs.Inspection scan, long until) {
      ConstructionJobs.Job j = scan.job;
      int beforeSteps = j.steps.size();
      int index = j.nextSectionIndex();

      record Finding(RoadEnvelope.Violation violation, String label) {
      }


      record Patch(UUID object, int x, int y, int z) {
      }

      LinkedHashMap<Patch, Finding> findings = new LinkedHashMap<>();
      j.inspectionReport = (objectx, v, label) -> {
         Point3 atx = v.at();
         Patch key = new Patch(objectx, (int)Math.floor(atx.x() / 4.0), (int)Math.floor(atx.y()), (int)Math.floor(atx.z() / 4.0));
         Finding old = findings.get(key);
         if (old == null || v.available() < old.violation().available()) {
            findings.put(key, new Finding(v, label));
         }
      };
      j.inspectedGeometry = null;

      ConstructionJobs.Progress prior;
      try {
         do {
            prior = j.progress();
            advance(level, store, p, j);
         } while (
            !j.paused && j.phase == ConstructionJobs.Phase.PLAN && j.steps.size() == beforeSteps && !j.progress().equals(prior) && System.nanoTime() < until
         );
      } finally {
         j.inspectionReport = null;
      }

      CompoundTag var21 = EditorNetwork.message("status");
      if (j.paused) {
         RoadGraph.Segment s = j.sections.get(index);
         Point3 at = j.issue == null ? s.ribbon().station(s.ribbon().length() / 2.0).center() : j.issue;
         var21.put("IssueAt", GraphStorage.point(at));
         var21.putString("Reason", j.message);
         j.issue = null;
         scan.conflicts++;
         if (j.inspectedGeometry != null && j.shadow != null) {
            project(p, j, j.inspectedGeometry);
         }

         j.finishSection();
         j.steps.add(new EditHistory.Change(UUID.randomUUID(), List.of(), List.of()));
         j.paused = false;
         if (j.steps.size() == j.sections.size()) {
            j.phase = ConstructionJobs.Phase.REVIEW;
            j.forgetPlanning();
         }
      }

      j.inspectedGeometry = null;
      if (!findings.isEmpty()) {
         ListTag batch = new ListTag();

         for (Entry<Patch, Finding> entry : findings.entrySet()) {
            Finding finding = entry.getValue();
            UUID object = entry.getKey().object();
            Point3 atx = finding.violation().at();
            CompoundTag item = GraphStorage.point(atx);
            item.putUUID("Road", j.sections.get(index).edge().id());
            item.putUUID("Other", object);
            item.putDouble("Available", finding.violation().available());
            item.putDouble("Required", finding.violation().required());
            item.putString("Reason", "路段 " + (index + 1) + " · " + finding.label() + object.toString().substring(0, 8) + " · " + finding.violation().message());
            batch.add(item);
            if (batch.size() == 64) {
               CompoundTag packet = EditorNetwork.message("status");
               packet.putLong("Request", scan.request);
               packet.putBoolean("InspectionUpdate", true);
               packet.put("Issues", batch);
               EditorNetwork.tell(p, packet);
               batch = new ListTag();
            }
         }

         if (!batch.isEmpty()) {
            var21.put("Issues", batch);
         }

         scan.conflicts = scan.conflicts + findings.size();
      }

      boolean progress = j.steps.size() != beforeSteps || level.getGameTime() % 20L == 0L;
      if (!findings.isEmpty() || var21.contains("IssueAt") || j.phase == ConstructionJobs.Phase.REVIEW || progress) {
         var21.putLong("Request", scan.request);
         var21.putBoolean("InspectionUpdate", true);
         var21.putBoolean("InspectionComplete", j.phase == ConstructionJobs.Phase.REVIEW);
         var21.putBoolean("Clear", j.phase == ConstructionJobs.Phase.REVIEW && scan.conflicts == 0);
         var21.putString(
            "Text",
            j.phase == ConstructionJobs.Phase.REVIEW
               ? "预检完成 · " + j.sections.size() + " 段，" + scan.conflicts + " 处冲突 · 替换 " + j.deltas().stream().filter(TerrainEdits::needsReview).count() + " 个方块"
               : "正在预检 "
                  + j.steps.size()
                  + "/"
                  + j.sections.size()
                  + " 段"
                  + (j.needed == null ? "" : " · 载入区块 " + j.readyChunks + "/" + j.needed.size())
                  + (scan.conflicts == 0 ? "" : " · " + scan.conflicts + " 处冲突")
         );
         EditorNetwork.tell(p, var21);
      }
   }

   private static CompoundTag draftSignature(CompoundTag input) {
      CompoundTag signature = input.copy();

      for (String key : List.of("Request", "ManualQueue", "RampDraft", "SurveyChunks", "SurveySavedTurn", "FreeRampWarnings")) {
         signature.remove(key);
      }

      if (signature.contains("FreeRampDraft")) {
         signature.getCompound("FreeRampDraft").remove("SurfaceFrames");
      }

      return signature;
   }

   private static boolean sameDraft(CompoundTag input, CompoundTag previous) {
      if (previous == null) {
         return false;
      } else {
         CompoundTag a = draftSignature(input);
         CompoundTag b = draftSignature(previous);
         a.remove("RampGeneratedVia");
         b.remove("RampGeneratedVia");
         return a.equals(b);
      }
   }

   boolean reuseDraft(ServerPlayer p, GraphStorage store, CompoundTag input, CompoundTag reply) {
      EditorServer.normalizeRampSectionRequest(input);
      if (!input.hasUUID("DraftId")) {
         return false;
      } else {
         UUID draft = input.getUUID("DraftId");
         Iterator<ConstructionJobs.Job> it = this.jobs.values().iterator();

         while (it.hasNext()) {
            ConstructionJobs.Job old = it.next();
            if (old.owner.equals(p.getUUID()) && draft.equals(old.draft)) {
               boolean preview = old.phase == ConstructionJobs.Phase.PLAN || old.phase == ConstructionJobs.Phase.REVIEW;
               if (preview || old.phase == ConstructionJobs.Phase.BUILD) {
                  if (!preview || old.revision == store.graph.revision()) {
                     CompoundTag previous = old.editRequest == null ? old.draftRequest : draftSignature(old.editRequest);
                     if ((!preview || old.forced == ForceBuild.enabled()) && sameDraft(input, previous) && (!preview || !old.paused || old.editRequest == null || !EditorServer.surveysTurn(old.editRequest))) {
                        boolean start = old.phase == ConstructionJobs.Phase.BUILD || !old.freeRampEdit() && input.getBoolean("ManualQueue");
                        old.requireCreationAllowed(store.graph);
                        if (preview && old.freeRampEdit()) {
                           old.previewTicket = LatestPreviewWork.currentTicket();
                        }

                        if (old.buildWhenClear != start) {
                           old.buildWhenReady(start);
                           if (start && old.phase == ConstructionJobs.Phase.REVIEW && old.deltas().stream().noneMatch(TerrainEdits::needsReview)) {
                              old.phase = ConstructionJobs.Phase.BUILD;
                           }

                           store.setDirty();
                        }

                        reply.putBoolean("Queued", true);
                        reply.putBoolean("StartRequested", start);
                        reply.putBoolean("JobReply", true);
                        describe(old, reply, false, 0);
                        if (old.tollPreview != null) {
                           EditorServer.previewToll(reply, store, old.phase == ConstructionJobs.Phase.REVIEW ? old.previewChange() : old.tollPreview);
                        }

                        if (old.draftRequest != null && old.draftRequest.contains("Toll")) {
                           EditorServer.previewDrawingJob(reply, store, old);
                        }

                        return true;
                     }

                     if (preview) {
                        old.release(p.serverLevel());
                        it.remove();
                        store.setDirty();
                     }
                  } else {
                     old.release(p.serverLevel());
                     old.forgetPlanning();
                     it.remove();
                     store.setDirty();
                  }
               }
            }
         }

         return false;
      }
   }

   ConstructionJobs.Job enqueueDraft(ServerPlayer p, GraphStorage store, List<RoadGraph.Segment> roads, CompoundTag input, CompoundTag reply) {
      EditorServer.normalizeRampSectionRequest(input);
      EditorServer.requireRampSection(roads, input);
      LaneJunctions.Choice from = EditorServer.routePick(store, input, "StartPick");
      LaneJunctions.Choice to = EditorServer.routePick(store, input, "EndPick");
      roads = EditorServer.gradeLaneRoute(store, roads, from, to);
      store.spatial.checkContacts(roads, from, to);
      if (this.reuseDraft(p, store, input, reply)) {
         ConstructionJobs.Job reused = this.jobs.get(reply.getUUID("JobId"));
         EditorServer.previewDrawingJob(reply, store, reused);
         return reused;
      } else {
         UUID draft = input.hasUUID("DraftId") ? input.getUUID("DraftId") : null;
         List<RoadGraph.Segment> parts = sections(store.spatial, store.spatial.continueMarkings(roads));
         ConstructionJobs.Job job = new ConstructionJobs.Job(UUID.randomUUID(), p.getUUID(), parts, store.graph.revision());
         job.draft = draft;
         job.queueReason = reply.getString("QueueReason");
         job.draftRequest = draftSignature(input);
         job.buildWhenReady(input.getBoolean("ManualQueue"));
         job.startPick = from;
         job.endPick = to;
         job.singleSide = input.getBoolean("OneSideContact");
         job.survey(input);
         this.jobs.put(job.id, job);
         store.setDirty();
         reply.putBoolean("Queued", true);
         reply.putBoolean("StartRequested", job.buildWhenClear);
         reply.putBoolean("JobReply", true);
         describe(job, reply, false, 0);
         EditorServer.previewDrawingJob(reply, store, job);
         return job;
      }
   }

   ConstructionJobs.Job enqueueEdit(ServerPlayer player, GraphStorage store, EditHistory.Change change, CompoundTag request, CompoundTag reply) {
      return this.enqueueEdit(player, store, change, change.before().isEmpty() ? change.after().get(0) : change.before().get(0), request, reply);
   }

   ConstructionJobs.Job enqueuePreparedFreeRamp(
      ServerPlayer player, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> geometry, CompoundTag request, CompoundTag reply
   ) {
      ConstructionJobs.Job job = this.enqueueEdit(player, store, change, request, reply);
      if (job.freeRampEdit() && job.phase == ConstructionJobs.Phase.PLAN && job.steps.isEmpty()) {
         job.steps.add(change);
         job.editBase = null;
         job.phase = ConstructionJobs.Phase.REVIEW;
         job.terrainSnapshots
            .put(
               change.id(),
               new ConstructionJobs.PlannedTerrain(store.graph.revision(), ContinuousCollision.snapshot(player.serverLevel(), geometry), geometry, null)
            );
         job.forgetPlanning();
         describe(job, reply, false, 0);
         store.setDirty();
         return job;
      } else {
         return job;
      }
   }

   void enqueueSlipSurvey(ServerPlayer player, GraphStorage store, CompoundTag request, CompoundTag reply) {
      ListTag selected = request.getList("Selected", 10);
      RoadGraph.Segment seed = request.hasUUID("Main")
         ? store.graph.segment(request.getUUID("Main"))
         : (selected.isEmpty() ? null : store.graph.segment(selected.getCompound(0).getUUID("Id")));
      if (seed == null) {
         throw new IllegalArgumentException("路口已变化，请重新选择");
      } else {
         this.enqueueEdit(player, store, null, seed, request, reply);
      }
   }

   private ConstructionJobs.Job enqueueEdit(
      ServerPlayer player, GraphStorage store, EditHistory.Change change, RoadGraph.Segment seed, CompoundTag request, CompoundTag reply
   ) {
      CompoundTag edit = request.copy();
      edit.remove("Request");
      edit.remove("ManualQueue");
      UUID draft = edit.hasUUID("DraftId") ? edit.getUUID("DraftId") : null;

      for (ConstructionJobs.Job existing : this.jobs.values()) {
         if (existing.owner.equals(player.getUUID())
            && edit.equals(existing.editRequest)
            && (existing.phase != ConstructionJobs.Phase.PLAN && existing.phase != ConstructionJobs.Phase.REVIEW
               || existing.forced == ForceBuild.enabled())
            && (existing.active() || existing.phase == ConstructionJobs.Phase.REVIEW)) {
            if (existing.freeRampEdit()
               && existing.applied == 0
               && (existing.phase == ConstructionJobs.Phase.PLAN || existing.phase == ConstructionJobs.Phase.REVIEW)) {
               existing.previewTicket = LatestPreviewWork.currentTicket();
            }

            if (request.getBoolean("ManualQueue") && !existing.freeRampEdit()) {
               existing.buildWhenReady(true);
               if (existing.phase == ConstructionJobs.Phase.REVIEW && existing.deltas().stream().noneMatch(TerrainEdits::needsReview)) {
                  existing.phase = ConstructionJobs.Phase.BUILD;
               }

               store.setDirty();
            }

            reply.putBoolean("Queued", true);
            reply.putBoolean("JobReply", true);
            reply.putBoolean("StartRequested", existing.buildWhenClear);
            describe(existing, reply, false, 0);
            return existing;
         }
      }

      ConstructionJobs.Job job = new ConstructionJobs.Job(UUID.randomUUID(), player.getUUID(), List.of(seed), store.graph.revision());
      String op = request.getString("Op");
      if (op.equals("drawnAccess") || op.equals("freeRamp")) {
         job.editSectionLength = 64.0;
      }

      if (op.equals("freeRamp")) {
         job.previewTicket = LatestPreviewWork.currentTicket();
      }

      if (change != null && op.equals("freeRamp")) {
         job.editBase = editWorkSections(change, job.editSectionLength, store.graph);
      }

      if (change != null
         && !op.equals("freeRamp")
         && (
            op.equals("interchange")
               || !op.equals("handle") && Stream.concat(change.before().stream(), change.after().stream()).anyMatch(s -> s.edge().interchange() != null)
         )) {
         List<RoadGraph.Segment> removal = ConstructionOrder.hostOrder(change.before());
         Collections.reverse(removal);
         job.sections.clear();
         job.sections.addAll(removal);
         job.removalCount = job.sections.size();
         job.sections.addAll(ConstructionOrder.hostOrder(change.after()));
      }

      if (change != null && Set.of("inlineToll", "refitToll").contains(op)) {
         job.tollPreview = change;
      }

      job.buildWhenReady(request.getBoolean("ManualQueue") && !op.equals("freeRamp"));
      job.draft = draft;
      job.editRequest = edit;
      this.jobs.put(job.id, job);
      store.setDirty();
      reply.putBoolean("Queued", true);
      reply.putBoolean("StartRequested", job.buildWhenClear);
      reply.putBoolean("JobReply", true);
      describe(job, reply, false, 0);
      return job;
   }

   static EditHistory.Change editWorkSections(EditHistory.Change change, double maximum) {
      return editWorkSections(change, maximum, null);
   }

   private static EditHistory.Change editWorkSections(EditHistory.Change change, double maximum, RoadGraph context) {
      if (!(maximum > 0.0)) {
         return change;
      } else {
         ArrayList<RoadGraph.Segment> parts = new ArrayList<>();

         for (RoadGraph.Segment road : change.after()) {
            parts.addAll(RoadJunctions.workSections(road, maximum, true));
            if (parts.size() > 8192) {
               throw new IllegalArgumentException("超过单个施工任务的区段预算");
            }
         }

         if (parts.stream().noneMatch(r -> r.edge().gantries().stream().anyMatch(g -> g.kind() == Gantries.Kind.FORK))) {
            return new EditHistory.Change(change.id(), change.before(), parts);
         } else {
            LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();
            HashSet<UUID> removed = new HashSet<>();

            for (RoadGraph.Segment old : change.before()) {
               removed.add(old.edge().id());
            }

            if (context != null) {
               for (RoadGraph.Edge edge : context.edges()) {
                  if (!removed.contains(edge.id())) {
                     roads.put(edge.id(), context.segment(edge.id()));
                  }
               }
            }

            for (RoadGraph.Segment part : parts) {
               roads.put(part.edge().id(), part);
            }

            return new EditHistory.Change(change.id(), change.before(), InterchangeSigns.conformFreeRampPavement(parts, roads.values()));
         }
      }
   }

   private static List<RoadGraph.Segment> splitSection(SpatialRoads index, RoadGraph.Segment road, double limit) {
      RoadRibbon path = road.ribbon();
      if (path.length() <= limit) {
         return List.of(road);
      } else {
         List<RoadRibbon.Station> rows = path.stations();
         LinkedHashMap<UUID, RoadGraph.Segment> peers = new LinkedHashMap<>();
         double margin = 0.01 + (road.edge().profile().roadClass() == CrossSection.RoadClass.ORDINARY ? road.edge().profile().width() / 2.0 : 0.0);

         for (int i = 1; i < rows.size(); i++) {
            Point3 a = rows.get(i - 1).center();
            Point3 b = rows.get(i).center();

            for (SpatialRoads.Geometry g : index.query(
               Math.min(a.x(), b.x()) - margin, Math.min(a.z(), b.z()) - margin, Math.max(a.x(), b.x()) + margin, Math.max(a.z(), b.z()) + margin
            )) {
               peers.put(g.segment().edge().id(), g.segment());
            }
         }

         return RoadJunctions.workSections(road, limit, true, peers.values());
      }
   }

   private static List<RoadGraph.Segment> sections(SpatialRoads index, List<RoadGraph.Segment> roads) {
      ArrayList<RoadGraph.Segment> parts = new ArrayList<>();

      for (RoadGraph.Segment s : roads) {
         parts.addAll(splitSection(index, s, 64.0));
         if (parts.size() > 8192) {
            throw new IllegalArgumentException("超过单个任务的区段预算");
         }
      }

      return parts;
   }

   ConstructionJobs.Job command(ServerPlayer p, GraphStorage store, CompoundTag t, CompoundTag reply) {
      String group = t.getString("Group");
      List<ConstructionJobs.Job> owned = this.matching(p, group);
      ConstructionJobs.Job j = t.hasUUID("JobId") ? this.jobs.get(t.getUUID("JobId")) : (owned.isEmpty() ? null : owned.get(owned.size() - 1));
      if (j != null && !j.owner.equals(p.getUUID())) {
         throw new IllegalArgumentException("没有操作此任务的权限");
      } else {
         String op = t.getString("Op");
         if (op.equals("new")) {
            CrossSection profile = EditorServer.inputProfile(t);
            RoadGraph.Node a = RoadAccess.endpoint(store, point(p, t, "Start"), profile);
            RoadGraph.Node b = RoadAccess.endpoint(store, point(p, t, "End"), profile);
            RoadCurve curve = new RoadCurve(a.position(), point(p, t, "Out"), point(p, t, "In"), b.position());
            RoadGraph.Edge edge = new RoadGraph.Edge(
               UUID.randomUUID(),
               p.getUUID(),
               a.id(),
               b.id(),
               curve.out(),
               curve.in(),
               profile,
               t.getDouble("Clearance"),
               RoadGraph.Structure.valueOf(t.getString("Structure")),
               RoadGraph.RailPath.NONE,
               GraphStorage.policy(t.getCompound("LeftBoundary")),
               GraphStorage.policy(t.getCompound("RightBoundary")),
               t.getBoolean("TerrainWork")
            );
            RoadGraph.Segment proposed = new RoadGraph.Segment(a, b, edge);
            List<RoadGraph.Segment> roads = edge.profile().roadClass() == CrossSection.RoadClass.RAMP
               ? EditorServer.rampRoute(p, store, proposed, t)
               : (t.contains("Toll") ? TollStation.plan(proposed, GraphStorage.toll(t.getCompound("Toll"))) : EditorServer.pathSegments(p, proposed, t));
            LaneJunctions.Choice from = EditorServer.routePick(store, t, "StartPick");
            LaneJunctions.Choice to = EditorServer.routePick(store, t, "EndPick");
            roads = EditorServer.gradeLaneRoute(store, roads, from, to);
            store.spatial.checkContacts(roads, from, to);
            j = new ConstructionJobs.Job(UUID.randomUUID(), p.getUUID(), sections(store.spatial, store.spatial.continueMarkings(roads)), store.graph.revision());
            j.buildWhenReady(true);
            j.draftRequest = draftSignature(t);
            j.startPick = from;
            j.endPick = to;
            j.singleSide = t.getBoolean("OneSideContact");
            j.survey(t);
            this.jobs.put(j.id, j);
            store.setDirty();
         } else if (!op.equals("list")) {
            if (j == null) {
               throw new IllegalArgumentException("未找到施工任务");
            }

            // A visible old survey can still be reached by its job ID. Check
            // here as well as at draft lookup, before the first world write.
            // In-progress construction, cancellation and history keep their policy.
            if (j.applied == 0 && (op.equals("reviewAgain") || op.equals("startDraft") || op.equals("build")
                  || op.equals("resume") && j.phase == ConstructionJobs.Phase.PLAN && !j.buildWhenClear)
                  && j.forced != ForceBuild.enabled()) {
               throw new IllegalArgumentException("建造模式已改变，请重新预览");
            }

            switch (op) {
               case "pause":
                  if (j.active()) {
                     j.paused = true;
                     j.lastTickNanos = 0L;
                     j.release(p.serverLevel());
                  }
                  break;
               case "resume":
                  if (j.active()) {
                     if (j.phase == ConstructionJobs.Phase.PLAN && j.revision != store.graph.revision()) {
                        restart(j, store);
                     }

                     j.paused = false;
                     j.message = "";
                     j.transientRetries = 0;
                  }
                  break;
               case "reviewAgain":
                  if (j.applied != 0) {
                     throw new IllegalArgumentException("请先回滚已施工区段");
                  }

                  if (j.historyRecorded) {
                     store.history.forget(j.owner, j.id);
                     j.historyRecorded = false;
                  }

                  j.release(p.serverLevel());
                  restart(j, store);
                  break;
               case "startDraft":
                  j.requireCreationAllowed(store.graph);
                  if (j.draft == null && (j.editRequest == null || !EditorServer.surveysTurn(j.editRequest))) {
                     throw new IllegalArgumentException("找不到预览草稿");
                  }

                  if (j.editRequest == null && j.rampSurvey == null) {
                     EditorServer.requireRampSection(j.sections, j.draftRequest);
                  }

                  j.buildWhenReady(true);
                  if (j.phase == ConstructionJobs.Phase.REVIEW && j.deltas().stream().noneMatch(TerrainEdits::needsReview)) {
                     j.phase = ConstructionJobs.Phase.BUILD;
                  }
                  break;
               case "build":
                  if (j.phase != ConstructionJobs.Phase.REVIEW) {
                     throw new IllegalArgumentException("完整规划尚未完成");
                  }

                  j.requireCreationAllowed(store.graph);
                  if (j.editRequest == null) {
                     EditorServer.requireRampSection(j.sections, j.draftRequest);
                  }

                  j.buildWhenReady(true);
                  j.phase = ConstructionJobs.Phase.BUILD;
                  j.paused = false;
                  j.message = "";
                  break;
               case "cancel":
                  if (j.phase != ConstructionJobs.Phase.ROLLBACK) {
                     j.retainedBlocks.clear();
                  }

                  if (j.historyRecorded) {
                     store.history.forget(j.owner, j.id);
                     j.historyRecorded = false;
                  }

                  j.release(p.serverLevel());
                  j.forgetPlanning();
                  j.phase = j.applied == 0 ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.ROLLBACK;
                  this.completed(j);
                  j.paused = false;
                  j.message = "";
                  j.transientRetries = 0;
                  break;
               case "speed":
                  j.speed = ConstructionJobs.Speed.valueOf(t.getString("Speed"));
                  break;
               case "page":
                  if (j.phase == ConstructionJobs.Phase.PLAN) {
                     throw new IllegalArgumentException("差量尚未生成");
                  }
                  break;
               default:
                  throw new IllegalArgumentException("未知施工任务操作");
            }

            store.setDirty();
         }

         List<ConstructionJobs.Job> owners = this.matching(p, op.equals("new") ? "" : group);
         reply.putDouble("Mspt", p.serverLevel().getServer().getAverageTickTimeNanos() / 1_000_000.0);
         int index = j == null ? 0 : owners.indexOf(j);
         reply.putInt("Index", index);
         reply.putInt("Jobs", owners.size());
         if (index > 0) {
            reply.putUUID("Prev", owners.get(index - 1).id);
         }

         if (index + 1 < owners.size()) {
            reply.putUUID("Next", owners.get(index + 1).id);
         }

         if (j != null) {
            describe(j, reply, t.getBoolean("Details") || op.equals("page"), t.getInt("Page"));
         }

         return j;
      }
   }

   static ConstructionJobs.Job latestUnfinished(Collection<ConstructionJobs.Job> jobs, UUID owner, long completedOrder) {
      return jobs.stream()
         .filter(j -> j.owner.equals(owner) && !j.finished() && !j.historyRecorded && j.historyOrder > 0L && j.historyOrder > completedOrder)
         .max(Comparator.comparingLong(j -> j.historyOrder))
         .orElse(null);
   }

   boolean newerUnfinished(UUID player, long order) {
      return latestUnfinished(this.jobs.values(), player, order) != null;
   }

   boolean undoUnfinished(ServerPlayer player, GraphStorage store, CompoundTag reply) {
      ConstructionJobs.Job job = latestUnfinished(this.jobs.values(), player.getUUID(), store.history.latestUndoOrder(player.getUUID()));
      if (job == null) {
         return false;
      } else {
         job.release(player.serverLevel());
         job.forgetPlanning();
         job.paused = false;
         job.message = "";
         job.transientRetries = 0;
         if (job.phase != ConstructionJobs.Phase.ROLLBACK) {
            job.retainedBlocks.clear();
         }

         job.phase = job.applied == 0 ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.ROLLBACK;
         this.completed(job);
         store.setDirty();
         reply.putBoolean("Queued", job.applied > 0);
         reply.putBoolean("JobReply", true);
         describe(job, reply, false, 0);
         reply.putString("Text", job.applied == 0 ? "已取消最后一次建造" : "正在撤销最后一次建造的已完成区段");
         return true;
      }
   }

   boolean historyBusy(ServerPlayer player, GraphStorage store, boolean undo, CompoundTag reply) {
      ConstructionJobs.Job job = this.jobs
         .values()
         .stream()
         .filter(
            j -> j.owner.equals(player.getUUID())
               && (
                  j.phase == ConstructionJobs.Phase.ROLLBACK && j.applied > 0
                     || j.phase == ConstructionJobs.Phase.BUILD && j.historyRecorded && j.applied < j.steps.size()
               )
         )
         .max(Comparator.comparingLong(j -> j.historyOrder))
         .orElse(null);
      if (job == null) {
         return false;
      } else if (job.paused && undo && store.history.latestUndoOrder(player.getUUID()) > job.historyOrder) {
         return false;
      } else {
         boolean reverse = undo != (job.phase == ConstructionJobs.Phase.ROLLBACK);
         if (!reverse && !job.paused) {
            reply.putString("Text", job.phase == ConstructionJobs.Phase.ROLLBACK ? "正在撤销已建区段，请等待完成" : "正在重做已建区段，请等待完成");
         } else {
            job.release(player.serverLevel());
            job.forgetPlanning();
            job.terrainSnapshots.clear();
            if (reverse) {
               job.retainedBlocks.clear();
               if (job.historyRecorded && !store.history.move(job.owner, job.id, undo)) {
                  job.historyRecorded = false;
               }
            }

            job.phase = undo
               ? (job.applied == 0 ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.ROLLBACK)
               : (job.applied == job.steps.size() ? ConstructionJobs.Phase.DONE : ConstructionJobs.Phase.BUILD);
            job.paused = false;
            job.message = "";
            job.transientRetries = 0;
            if (job.phase == ConstructionJobs.Phase.DONE) {
               recordCompletedHistory(store, job);
            }

            this.completed(job);
            store.setDirty();
            reply.putBoolean("Queued", job.active());
            reply.putBoolean("JobReply", true);
            describe(job, reply, false, 0);
            reply.putString("Text", undo ? "正在撤销已完成区段" : "正在重做剩余区段");
         }

         return true;
      }
   }

   void replay(ServerPlayer player, GraphStorage store, UUID id, boolean undo, CompoundTag reply) {
      ConstructionJobs.Job j = this.jobs.get(id);
      if (j != null && j.owner.equals(player.getUUID()) && j.historyRecorded) {
         j.release(player.serverLevel());
         j.forgetPlanning();
         j.retainedBlocks.clear();
         j.phase = undo
            ? (j.applied == 0 ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.ROLLBACK)
            : (j.applied == j.steps.size() ? ConstructionJobs.Phase.DONE : ConstructionJobs.Phase.BUILD);
         this.completed(j);
         j.message = "";
         j.paused = false;
         j.transientRetries = 0;
         store.history.applied(j.owner, undo);
         store.setDirty();
         reply.putBoolean("Queued", true);
         reply.putBoolean("JobReply", true);
         describe(j, reply, false, 0);
      } else {
         throw new IllegalStateException("找不到这次施工的完整记录");
      }
   }

   private List<ConstructionJobs.Job> matching(ServerPlayer p, String group) {
      return this.jobs.values().stream().filter(j -> j.owner.equals(p.getUUID())).filter(j -> {
         return switch (group) {
            case "queue" -> j.forced == ForceBuild.enabled() && (j.phase == ConstructionJobs.Phase.PLAN || j.phase == ConstructionJobs.Phase.REVIEW);
            case "history" -> j.phase == ConstructionJobs.Phase.DONE || j.phase == ConstructionJobs.Phase.CANCELLED || !j.message.isEmpty();
            default -> true;
         };
      }).toList();
   }

   private static Point3 point(ServerPlayer p, CompoundTag t, String key) {
      Point3 v = GraphStorage.point(t.getCompound(key));
      ServerLevel l = p.serverLevel();
      BlockPos pos = BlockPos.containing(v.x(), v.y(), v.z());
      if (!(Math.abs(v.x()) > 2.9999984E7) && !(Math.abs(v.z()) > 2.9999984E7) && !l.isOutsideBuildHeight(pos) && l.getWorldBorder().isWithinBounds(pos)) {
         return v;
      } else {
         throw new IllegalArgumentException("任务坐标超出世界范围");
      }
   }

   static void describe(ConstructionJobs.Job j, CompoundTag r, boolean details, int page) {
      if (j.freeRampEdit()) {
         r.putBoolean("FreeRamp", true);
         r.put("FreeRampDraft", j.editRequest.getCompound("FreeRampDraft").copy());
         r.put("FreeRampWarnings", j.editRequest.getList("FreeRampWarnings", 8).copy());
         if (j.draft != null) {
            r.putUUID("DraftId", j.draft);
         }

         r.putString(
            "WorkStage",
            j.bakedPlan != null
               ? "准备路面碰撞"
               : (
                  j.phase != ConstructionJobs.Phase.PLAN
                     ? (
                        j.phase == ConstructionJobs.Phase.REVIEW
                           ? "校验完成"
                           : (j.phase == ConstructionJobs.Phase.BUILD ? "正在建造" : (j.phase == ConstructionJobs.Phase.DONE ? "建造完成" : j.phase.name()))
                     )
                     : (
                        j.terrainPlan != null
                           ? "准备地形"
                           : (j.validation != null ? "校验连接与净空" : (j.needed != null && j.readyChunks < j.needed.size() ? "载入地形区块" : "规划主线接入与结构"))
                     )
               )
         );
         if (j.validation != null) {
            r.putInt("ValidationProgress", j.validation.progress());
         }

         if (j.terrainPlan != null) {
            r.putInt("TerrainProgress", j.terrainPlan.progress());
         }

         if (j.bakedPlan != null) {
            r.putInt("BakedProgress", j.bakedPlan.progress());
         }
      }

      if (j.editRequest != null && j.editRequest.contains("RingImpact")) {
         r.put("RingImpact", j.editRequest.getList("RingImpact", 10).copy());
      }

      if (!j.queueReason.isEmpty()) {
         r.putString("QueueReason", j.queueReason);
      }

      r.putUUID("JobId", j.id);
      r.putString("Phase", j.phase.name());
      r.putBoolean("Paused", j.paused);
      r.putString("ErrorText", j.message);
      r.putInt("RetainedBlocks", j.retainedBlocks.size());
      r.putInt("Total", j.sections.size());
      r.putInt("Planned", j.steps.size());
      r.putInt("Built", j.applied);
      if (j.terrainPlan != null) {
         r.putInt("PlannedUnits", j.terrainPlan.planned());
         r.putInt("TotalUnits", j.terrainPlan.total());
      }

      r.putInt("Chunks", j.visited.size());
      r.putInt("Tickets", j.held.size());
      r.putLong("Writes", j.writes);
      r.putLong("Elapsed", j.elapsedMillis);
      r.putLongArray("Timing", j.nanos);
      r.putString("Speed", j.speed.name());
      r.putInt("ValidationReuses", j.validationReuses);
      r.putInt("BakedReuses", j.bakedReuses);
      r.putLong("BakedWorkNanos", j.bakedWorkNanos + (j.bakedPlan == null ? 0L : j.bakedPlan.workNanos()));
      r.put("Start", GraphStorage.point(j.sections.get(0).start().position()));
      r.put("End", GraphStorage.point(j.sections.get(j.sections.size() - 1).end().position()));
      if (!j.freeRampEdit() && j.sections.get(0).edge().profile().roadClass() == CrossSection.RoadClass.RAMP) {
         EditorServer.previewRamp(r, j.sections, j.draftRequest);
         if (j.phase != ConstructionJobs.Phase.PLAN && !j.steps.isEmpty()) {
            ListTag mesh = new ListTag();

            for (RoadGraph.Segment road : j.previewChange().after()) {
               mesh.add(GraphStorage.writeSegment(road));
            }

            r.put("LanePreviewRoads", mesh);
            r.put("LanePreviewContext", new ListTag());
         }
      }

      if (j.phase != ConstructionJobs.Phase.PLAN) {
         r.putInt("Count", j.deltas().size());
         if (!j.steps.isEmpty()) {
            ArrayList<RoadGraph.Segment> ends = j.twoEndedRamp() ? new ArrayList<>(j.previewChange().after()) : new ArrayList<>(j.steps.get(0).after());
            if (!j.twoEndedRamp() && j.steps.size() > 1) {
               ends.addAll(j.steps.get(j.steps.size() - 1).after());
            }

            EditorServer.previewSockets(r, ends, j.sections.get(0).start().id(), j.sections.get(j.sections.size() - 1).end().id());
         }

         if (details) {
            TerrainEdits.preview(r, j.deltas(), page);
         }
      }
   }

   private static List<RoadGraph.Segment> repartitionDraft(ConstructionJobs.Job j, GraphStorage store) {
      CompoundTag request = j.draftRequest;
      if (j.applied == 0
         && j.editRequest == null
         && j.rampSurvey == null
         && request != null
         && j.sections.size() >= 2
         && !request.contains("Via")
         && !request.contains("ArcThrough")
         && !request.contains("Toll")) {
         for (String key : List.of("Start", "End", "Out", "In", "LeftBoundary", "RightBoundary")) {
            if (!request.contains(key, 10)) {
               return j.sections;
            }
         }

         RoadGraph.Segment first = j.sections.get(0);
         RoadGraph.Segment last = j.sections.get(j.sections.size() - 1);
         RoadGraph.Edge e = first.edge();
         RoadGraph.Node a = first.start();
         RoadGraph.Node b = last.end();
         if (e.profile().roadClass() == CrossSection.RoadClass.ORDINARY
            && e.profile().bridge().equals(BridgeDesign.Settings.DEFAULT)
            && a.position().equals(GraphStorage.point(request.getCompound("Start")))
            && b.position().equals(GraphStorage.point(request.getCompound("End")))) {
            RoadGraph.Node previous = a;

            for (RoadGraph.Segment part : j.sections) {
               RoadGraph.Edge edge = part.edge();
               if (!part.start().equals(previous)
                  || part != first && !previous.curveCut()
                  || edge.form() != null
                  || edge.interchange() != null
                  || edge.toll() != null
                  || !edge.rail().sources().isEmpty()
                  || !edge.alignment().equals(e.alignment())
                  || !edge.gantries().isEmpty()
                  || !edge.tapers().isEmpty()
                  || edge.supports().resolved()
                  || edge.excavation().resolved()
                  || !edge.streetLights().isEmpty()
                  || !edge.crossings().isEmpty()
                  || !edge.cycleSpans().isEmpty()) {
                  return j.sections;
               }

               previous = part.end();
            }

            RoadGraph.Edge full = new RoadGraph.Edge(
                  e.id(),
                  e.owner(),
                  a.id(),
                  b.id(),
                  GraphStorage.point(request.getCompound("Out")),
                  GraphStorage.point(request.getCompound("In")),
                  e.profile(),
                  e.clearance(),
                  e.structure(),
                  e.rail(),
                  GraphStorage.policy(request.getCompound("LeftBoundary")),
                  GraphStorage.policy(request.getCompound("RightBoundary")),
                  e.terrainWork(),
                  e.startPort(),
                  last.edge().endPort(),
                  e.paintPhase(),
                  List.of(),
                  e.supports(),
                  e.excavation(),
                  List.of(),
                  e.alignment()
               )
               .withRampOptions(e.rampOptions())
               .withFreeRamp(e.freeRamp());
            return splitSection(store.spatial, new RoadGraph.Segment(a, b, full), 64.0);
         } else {
            return j.sections;
         }
      } else {
         return j.sections;
      }
   }

   private static void restart(ConstructionJobs.Job j, GraphStorage store) {
      List<RoadGraph.Segment> fresh = repartitionDraft(j, store);
      if (fresh != j.sections) {
         j.sections.clear();
         j.sections.addAll(fresh);
      }

      if (j.bakedPlan != null) {
         j.bakedWorkNanos = j.bakedWorkNanos + j.bakedPlan.workNanos();
         j.bakedPlan.close();
         j.bakedPlan = null;
      }

      j.forgetPlanning();
      j.terrainPlan = null;
      j.validation = null;
      j.terrainSnapshots.clear();
      j.steps.clear();
      j.planOrder = null;
      j.changes = null;
      j.revision = store.graph.revision();
      j.phase = ConstructionJobs.Phase.PLAN;
      j.paused = false;
      j.message = "";
      j.transientRetries = 0;
   }

   void tick(ServerLevel level, GraphStorage store) {
      if (!TerrainJournal.advanceCheckpoint(level)) {
         if (TerrainJournal.checkpointFailed(level)) {
            for (ConstructionJobs.Job job : this.jobs.values()) {
               if ((job.active() || job == this.checkpointJob) && !job.paused) {
                  job.paused = true;
                  job.message = "区块存盘失败，已保留恢复日志；请检查磁盘后重新载入存档";
                  job.release(level);
                  store.setDirty();
               }
            }
         }

         if (!TerrainJournal.checkpointFailed(level) && this.checkpointJob != null && this.checkpointJob.phase == ConstructionJobs.Phase.BUILD) {
            ConstructionJobs.Job jobx = this.checkpointJob;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(jobx.owner);
            if (player != null && player.serverLevel() == level && player.isCreative() && player.mayBuild()) {
               jobx.requestInspectedChunks(level, store, jobx.applied, requestBudget(level, jobx));
            } else {
               jobx.clearNextTickets(level);
            }
         }
      } else {
         this.checkpointJob = null;
         this.loadHistory(level, store);
         this.inspectTick(level, store);
         boolean retired = false;
         Iterator<ConstructionJobs.Job> it = this.jobs.values().iterator();

         while (it.hasNext()) {
            ConstructionJobs.Job jobx = it.next();
            if (jobx.obsoletePreview()) {
               jobx.release(level);
               jobx.forgetPlanning();
               it.remove();
               retired = true;
            }
         }

         if (retired) {
            store.setDirty();
         }

         if (!this.jobs.isEmpty()) {
            List<ConstructionJobs.Job> active = this.jobs.values().stream().filter(jx -> jx.active() && !jx.paused).toList();
            if (!active.isEmpty()) {
               long deadline = System.nanoTime() + 8000000L;
               int first = Math.floorMod(this.turn++, active.size());

               for (int i = 0; i < active.size() && System.nanoTime() < deadline; i++) {
                  ConstructionJobs.Job j = active.get((first + i) % active.size());
                  ServerPlayer p = level.getServer().getPlayerList().getPlayer(j.owner);
                  if (p != null && p.serverLevel() == level && p.isCreative() && p.mayBuild()) {
                     advanceWithin(level, store, p, j, deadline);
                  } else {
                     j.paused = true;
                     j.lastTickNanos = 0L;
                     j.message = "建造者离开或建造权限已改变";
                     j.release(level);
                     store.setDirty();
                  }
               }
            }
         }
      }
   }

   static void advanceWithin(ServerLevel level, GraphStorage store, ServerPlayer p, ConstructionJobs.Job j, long deadline) {
      long limit = Math.min(deadline, System.nanoTime() + j.speed.millis * 1000000L);

      ConstructionJobs.Progress prior;
      do {
         prior = j.progress();
         advance(level, store, p, j);
      } while (j.active() && !j.paused && !j.progress().equals(prior) && System.nanoTime() < limit);
   }

   private static int requestBudget(ServerLevel level, ConstructionJobs.Job job) {
      return level.getServer().getAverageTickTimeNanos() / 1_000_000.0 > 50.0F ? 1 : job.speed.requests;
   }

   static void advance(ServerLevel level, GraphStorage store, ServerPlayer p, ConstructionJobs.Job j) {
      if (j.freeRampEdit() && j.applied == 0 && j.phase == ConstructionJobs.Phase.PLAN && j.previewTicket != null) {
         if (!LatestPreviewWork.execute(j.previewTicket, () -> advanceCurrent(level, store, p, j))) {
            j.release(level);
            j.forgetPlanning();
            j.phase = ConstructionJobs.Phase.CANCELLED;
            store.jobs.jobs.remove(j.id);
            store.setDirty();
         }
      } else {
         advanceCurrent(level, store, p, j);
      }
   }

   private static void advanceCurrent(ServerLevel level, GraphStorage store, ServerPlayer p, ConstructionJobs.Job j) {
      try (var policy = ForceBuild.scope(j.forced)) {
         advanceAuthorized(level, store, p, j);
      }
   }

   private static void advanceAuthorized(ServerLevel level, GraphStorage store, ServerPlayer p, ConstructionJobs.Job j) {
      if (TerrainJournal.advanceCheckpoint(level) && !j.paused && j.active()) {
         if (p.getUUID().equals(j.owner) && p.serverLevel() == level && p.isCreative() && p.mayBuild()) {
            long start = System.nanoTime();
            ConstructionJobs.Phase phase = j.phase;
            if (j.lastTickNanos != 0L) {
               j.elapsedMillis = j.elapsedMillis + (start - j.lastTickNanos) / 1000000L;
            }

            j.lastTickNanos = start;

            try {
               try {
                  if (j.editRequest == null
                     && j.rampSurvey == null
                     && !j.historyRecorded
                     && (phase == ConstructionJobs.Phase.PLAN || phase == ConstructionJobs.Phase.BUILD)) {
                     EditorServer.requireRampSection(j.sections, j.draftRequest);
                  }

                  if (phase == ConstructionJobs.Phase.PLAN) {
                     if (j.revision != store.graph.revision()) {
                        if (j.editRequest != null || j.startPick != null || j.endPick != null) {
                           throw new IllegalStateException("所选路网已变化，请重新预览");
                        }

                        j.release(level);
                        restart(j, store);
                     }

                     if (j.shadow == null && (j.editRequest == null || j.stagedEdit())) {
                        if (!j.stagedEdit()) {
                           store.spatial.checkContacts(j.sections, j.startPick, j.endPick);
                        }

                        for (LaneJunctions.Choice choice : new LaneJunctions.Choice[]{j.startPick, j.endPick}) {
                           if (choice != null && store.graph.versionOf(choice.road()) != choice.revision()) {
                              throw new IllegalArgumentException("吸附的道路已改变，请重新点选");
                           }
                        }

                        j.shadow = store.planningCopy();
                        if (j.inspectingTemplate()) {
                           j.shadow.spatial.beginTemplatePreview();
                           j.shadow.inspectionGeometry = CycleUnderpass.PlanningGeometry.forInspection();
                        }

                        for (EditHistory.Change step : j.steps) {
                           project(p, j, step);
                        }
                     }
                  }

                  if (InterchangeConstruction.applies(j)) {
                     if (j.interchange == null) {
                        j.interchange = new InterchangeConstruction(level, store, j);
                     }

                     if (j.interchange.advance(level, store, p, j)) {
                        j.transientRetries = 0;
                        j.applied = phase == ConstructionJobs.Phase.BUILD ? j.steps.size() : 0;
                        j.phase = phase == ConstructionJobs.Phase.BUILD ? ConstructionJobs.Phase.DONE : ConstructionJobs.Phase.CANCELLED;
                        recordCompletedHistory(store, j);
                        store.jobs.completed(j);
                        if (!j.retainedBlocks.isEmpty()) {
                           j.message = "已保留 " + j.retainedBlocks.size() + " 处外部修改";
                        }

                        store.setDirty();
                        TerrainJournal.queueCheckpoint(level, store);
                        store.jobs.checkpointJob = j;
                        j.release(level);
                        return;
                     }

                     return;
                  }

                  boolean resolveEdit = phase == ConstructionJobs.Phase.PLAN && !j.stagedEdit() && j.editRequest != null;
                  if (j.needed == null) {
                     if (resolveEdit) {
                        j.needed = new TreeSet<>();

                        for (RoadGraph.Segment seed : j.sections) {
                           SpatialRoads.Geometry known = store.spatial.get(seed.edge().id());
                           if (known != null) {
                              for (long key : known.chunks()) {
                                 if (BuildWorkload.intersectsBorder(level.getWorldBorder(), key)) {
                                    j.needed.add(key);
                                 }
                              }
                           }
                        }

                        for (Tag item : j.editRequest.getList("Selected", 10)) {
                           SpatialRoads.Geometry arm = store.spatial.get(((CompoundTag)item).getUUID("Id"));
                           if (arm != null) {
                              for (long keyx : arm.chunks()) {
                                 if (BuildWorkload.intersectsBorder(level.getWorldBorder(), keyx)) {
                                    j.needed.add(keyx);
                                 }
                              }
                           }
                        }

                        if (j.editBase != null) {
                           j.needed.addAll(chunks(level.getWorldBorder(), j.editBase.before(), j.editBase.after()));
                        }
                     } else if (phase == ConstructionJobs.Phase.PLAN && j.rampSurvey != null) {
                        j.needed = new TreeSet<>();

                        for (long keyxx : j.rampSurvey.getLongArray("SurveyChunks")) {
                           j.needed.add(keyxx);
                        }
                     } else if (phase == ConstructionJobs.Phase.PLAN && j.stagedEdit()) {
                        int i = j.steps.size();
                        RoadGraph.Segment piece = j.sections.get(i);
                        boolean remove = i < j.removalCount;
                        j.editBase = new EditHistory.Change(UUID.randomUUID(), remove ? List.of(piece) : List.of(), remove ? List.of() : List.of(piece));
                        j.needed = (Set<Long>)(j.inspectingTemplate()
                           ? new TreeSet<>(j.inspectionArea(level, piece))
                           : chunks(level.getWorldBorder(), j.editBase.before(), j.editBase.after()));
                     } else if (phase == ConstructionJobs.Phase.PLAN) {
                        int index = j.nextSectionIndex();
                        RoadGraph.Segment road = j.sections.get(index);
                        SpatialRoads.Geometry g = SpatialRoads.Geometry.of(road);
                        HashSet<UUID> nearby = new HashSet<>();

                        for (long keyxx : g.chunks()) {
                           nearby.addAll(j.shadow.spatial.in(keyxx));
                        }

                        RampOptions options = EditorServer.rampOptions(j.draftRequest);
                        List<RoadGraph.Segment> neighbors = EditorServer.rampNeighborhood(
                           j.shadow, nearby, index == 0 ? j.startPick : null, index + 1 == j.sections.size() ? j.endPick : null, options
                        );
                        j.layout = RoadJunctions.connect(
                           road, neighbors, index == 0, index + 1 == j.sections.size(), j.startPick, j.endPick, j.singleSide, options, j.sections
                        );
                        j.needed = chunks(level.getWorldBorder(), j.layout.before(), j.layout.after());
                     } else {
                        EditHistory.Change step = j.steps.get(phase == ConstructionJobs.Phase.BUILD ? j.applied : j.applied - 1);
                        ConstructionJobs.PlannedTerrain cached = phase == ConstructionJobs.Phase.BUILD ? j.terrainSnapshots.get(step.id()) : null;
                        j.needed = cached != null && cached.graphRevision() == store.graph.revision()
                           ? preparedChunks(level.getWorldBorder(), store, step, cached.geometry())
                           : chunks(level.getWorldBorder(), step.before(), step.after());
                        if (cached != null && cached.graphRevision() == store.graph.revision()) {
                           for (long keyxx : cached.chunks().keySet()) {
                              if (BuildWorkload.intersectsBorder(level.getWorldBorder(), keyxx)) {
                                 j.needed.add(keyxx);
                              }
                           }
                        }
                     }
                  }

                  j.adoptInspectedChunks(level);
                  int requestBudget = j.inspectingTemplate() ? 16 : requestBudget(level, j);

                  for (long keyxxx : j.needed) {
                     if (!j.held.contains(keyxxx)) {
                        ChunkPos pos = new ChunkPos(keyxxx);
                        level.getChunkSource().addRegionTicket(TICKET, pos, 0, j.id);
                        j.held.add(keyxxx);
                        if (level.getChunkSource().getChunkNow(pos.x, pos.z) == null) {
                           if (--requestBudget == 0) {
                              break;
                           }
                        }
                     }
                  }

                  j.readyChunks = 0;

                  for (long keyxxxx : j.needed) {
                     if (level.getChunkSource().getChunkNow(ChunkPos.getX(keyxxxx), ChunkPos.getZ(keyxxxx)) != null) {
                        j.readyChunks++;
                     }
                  }

                  if (j.held.size() == j.needed.size()) {
                     j.requestInspectedChunks(level, store, j.cursor() + 1, requestBudget);
                  }

                  if (j.held.size() != j.needed.size() || j.readyChunks != j.needed.size()) {
                     return;
                  }

                  j.visited.addAll(j.needed);
                  if (resolveEdit && j.editBase == null) {
                     j.editBase = EditorServer.changes(p, store, j.editRequest);
                     if (!EditorServer.surveysTurn(j.editRequest)) {
                        j.editBase = editWorkSections(j.editBase, j.editSectionLength, store.graph);
                     }

                     if (j.needed.addAll(chunks(level.getWorldBorder(), j.editBase.before(), j.editBase.after()))) {
                        return;
                     }
                  }

                  if (phase == ConstructionJobs.Phase.PLAN && j.rampSurvey != null) {
                     CompoundTag input = j.rampSurvey.copy();
                     RoadGraph.Segment source = GraphStorage.readSegment(input.getCompound("RampDraft"));
                     List<RoadGraph.Segment> fitted = EditorServer.rampRoute(p, store, source, input);
                     if (input.contains("RampDraft")) {
                        for (long keyxxxxx : input.getLongArray("SurveyChunks")) {
                           j.needed.add(keyxxxxx);
                        }

                        j.rampSurvey = input.copy();
                        j.rampSurvey.putLongArray("SurveyChunks", j.needed.stream().mapToLong(Long::longValue).toArray());
                        store.setDirty();
                        return;
                     }

                     if (j.draftRequest != null) {
                        EditorServer.normalizeRampSectionRequest(j.draftRequest);
                        EditorServer.rampSection(j.draftRequest, fitted.get(0).edge().profile());
                        j.startPick = EditorServer.routePick(store, j.draftRequest, "StartPick");
                        j.endPick = EditorServer.routePick(store, j.draftRequest, "EndPick");
                     }

                     store.spatial.checkContacts(fitted, j.startPick, j.endPick);
                     List<RoadGraph.Segment> route = sections(store.spatial, store.spatial.continueMarkings(fitted));
                     j.sections.clear();
                     j.sections.addAll(route);
                     j.planOrder = null;
                     if (j.draftRequest != null && input.contains("RampGeneratedVia")) {
                        j.draftRequest.put("RampGeneratedVia", input.get("RampGeneratedVia").copy());
                     }

                     j.rampSurvey = null;
                     j.release(level);
                     store.setDirty();
                     return;
                  }

                  if (phase == ConstructionJobs.Phase.PLAN) {
                     GraphStorage view = j.shadow != null ? j.shadow : store;
                     if (j.terrainPlan == null) {
                        if (j.validation == null) {
                           EditHistory.Change base = EditorServer.planStructures(
                              level,
                              view,
                              j.editRequest == null ? new EditHistory.Change(UUID.randomUUID(), j.layout.before(), j.layout.after()) : j.editBase,
                              j.clearance(),
                              pos -> {
                                 TerrainEdits.State priorx = j.projected.get(pos);
                                 return priorx == null ? RoadCollisionBlocks.terrain(level, pos) : priorx.block();
                              },
                              j.stagedEdit()
                                 ? j.sections.subList(j.removalCount, j.sections.size())
                                 : (j.editRequest == null ? j.sections : j.editBase.after()),
                              j.stagedEdit() ? j.sections.subList(Math.min(j.steps.size(), j.removalCount), j.removalCount) : List.of()
                           );
                           j.validation = new EditorServer.ChangeValidation(
                              p,
                              view,
                              base,
                              j.inspectionReport == null ? null : (object, violation, label) -> j.inspectionReport.problem(object, violation, label)
                           );
                           return;
                        }

                        if (!j.validation.advance()) {
                           return;
                        }

                        j.terrainPlan = new TerrainEdits.Preparation(p, view, j.validation.change, j.validation.result(), pos -> {
                           TerrainEdits.State value = j.projected.get(pos);
                           return value == null ? TerrainEdits.State.at(level, pos) : value;
                        }, j.editRequest == null ? j.sections : (j.stagedEdit() ? j.sections.subList(j.removalCount, j.sections.size()) : List.of()));
                     }

                     if (j.inspectionReport != null) {
                        j.inspectedGeometry = j.terrainPlan.change;
                     }

                     if (!j.terrainPlan.watch().advance()) {
                        return;
                     }

                     EditHistory.Change full = j.terrainPlan.result();
                     BakedRoadDecks.Prepared baked = null;
                     HashMap<Long, Long> snapshot = new HashMap<>(j.terrainPlan.terrainSnapshot);
                     if (j.freeRampEdit()) {
                        if (!ContinuousCollision.current(level, snapshot) && !j.terrainPlan.current()) {
                           throw new BakedRoadDecks.Stale();
                        }

                        if (j.bakedPlan == null) {
                           j.bakedPlan = new BakedRoadDecks.Preparation(
                              p, view, full, full.before().stream().map(roadx -> view.spatial.get(roadx.edge().id())).toList(), j.terrainPlan.geometry
                           );
                        }

                        if (!j.bakedPlan.tracking(j.terrainPlan).advance()) {
                           return;
                        }

                        baked = j.bakedPlan.result();
                        baked.terrainSnapshot().forEach(snapshot::putIfAbsent);
                        if (!ContinuousCollision.current(level, snapshot) && !j.terrainPlan.current()) {
                           throw new BakedRoadDecks.Stale();
                        }
                     }

                     if (j.terrainPlan.geometry.size() == 1) {
                        store.workload.planned(j.terrainPlan.geometry.get(0), j.sectionNanos + System.nanoTime() - start);
                     }

                     j.terrainSnapshots
                        .put(full.id(), new ConstructionJobs.PlannedTerrain(j.terrainPlan.graphRevision, snapshot, j.terrainPlan.geometry, baked));
                     if (j.stagedEdit()
                        && j.editRequest != null
                        && "interchange".equals(j.editRequest.getString("Op"))
                        && j.steps.size() + 1 == j.sections.size()) {
                        full = InterchangeFoundations.finish(p, store, j, full);
                     }

                     j.inspectedGeometry = null;
                     if (j.shadow != null) {
                        project(p, j, full);
                     }

                     j.retainSurvey(level);
                     j.finishSection();
                     j.steps.add(full);
                     j.changes = null;
                     j.transientRetries = 0;
                     if (j.steps.size() == j.sections.size()) {
                        j.phase = j.buildWhenClear && j.deltas().stream().noneMatch(TerrainEdits::needsReview)
                           ? ConstructionJobs.Phase.BUILD
                           : ConstructionJobs.Phase.REVIEW;
                        j.forgetPlanning();
                     }
                  } else {
                     boolean forward = phase == ConstructionJobs.Phase.BUILD;
                     EditHistory.Change step = forward ? j.steps.get(j.applied) : j.steps.get(j.applied - 1).reverse();
                     boolean removing = !forward && step.after().isEmpty() && step.next().entries().isEmpty();
                     BakedRoadDecks.Prepared bakedx = null;
                     boolean reused = false;
                     if (j.terrainPlan != null && j.terrainPlan.graphRevision != store.graph.revision()
                        || j.validation != null && j.validation.revision != store.graph.revision()) {
                        if (j.bakedPlan != null) {
                           j.bakedWorkNanos = j.bakedWorkNanos + j.bakedPlan.workNanos();
                           j.bakedPlan.close();
                           j.bakedPlan = null;
                        }

                        j.terrainPlan = null;
                        j.validation = null;
                        j.preparedGeometryReuse = false;
                     }

                     List<SpatialRoads.Geometry> geometry;
                     if (j.terrainPlan == null) {
                        ConstructionJobs.PlannedTerrain snapshotx = forward ? j.terrainSnapshots.get(step.id()) : null;
                        boolean reuse = snapshotx != null
                           && snapshotx.graphRevision() == store.graph.revision()
                           && ContinuousCollision.current(level, snapshotx.chunks());
                        if (reuse) {
                           reused = true;
                           bakedx = snapshotx.baked();
                           geometry = snapshotx.geometry();

                           for (SpatialRoads.Geometry g : geometry) {
                              EditorServer.checkArea(p, g);
                           }
                        } else {
                           if (snapshotx != null && snapshotx.graphRevision() == store.graph.revision()) {
                              geometry = snapshotx.geometry();

                              for (SpatialRoads.Geometry g : geometry) {
                                 EditorServer.checkArea(p, g);
                              }

                              j.preparedGeometryReuse = true;
                           } else {
                              if (j.validation == null) {
                                 j.validation = new EditorServer.ChangeValidation(p, store, step, null);
                              }

                              if (!j.validation.advance()) {
                                 return;
                              }

                              geometry = j.validation.result();
                           }

                           if (removing) {
                              step = TerrainEdits.removalReplay(p, store, step);
                           } else {
                              if (forward) {
                                 ExcavationSurvey.verify(level, store, step);
                              }

                              j.terrainPlan = new TerrainEdits.Preparation(
                                 p,
                                 store,
                                 step,
                                 geometry,
                                 pos -> TerrainEdits.State.at(level, pos),
                                 !forward
                                    ? List.of()
                                    : (
                                       j.editRequest == null
                                          ? j.sections
                                          : (j.stagedEdit() ? j.sections.subList(j.removalCount, j.sections.size()) : List.of())
                                    )
                              );
                           }
                        }
                     } else {
                        geometry = j.terrainPlan.geometry;
                     }

                     if (j.terrainPlan != null) {
                        if (!j.terrainPlan.watch().advance()) {
                           return;
                        }

                        if (!j.terrainPlan.current()) {
                           throw new BakedRoadDecks.Stale();
                        }

                        EditHistory.Change observed = j.terrainPlan.result();
                        if (!observed.previous().equals(step.previous()) || !observed.next().equals(step.next()) || !observed.shared().equals(step.shared())) {
                           if ((!forward || j.historyRecorded) && j.terrainPlan.retryHistoricalFootings()) return;
                           if (!TerrainResurvey.compatible(store, j, step, observed)) {
                              throw TerrainResurvey.changed(step,observed);
                           }

                           step = observed;
                        }
                     }

                     if (j.freeRampEdit() && bakedx == null) {
                        if (j.bakedPlan == null) {
                           j.bakedPlan = new BakedRoadDecks.Preparation(
                              p, store, step, step.before().stream().map(roadx -> store.spatial.get(roadx.edge().id())).toList(), geometry
                           );
                        }

                        if (!j.bakedPlan.tracking(j.terrainPlan).advance()) {
                           return;
                        }

                        bakedx = j.bakedPlan.result().refreshed(p,j.terrainPlan);
                     }

                     boolean interchange = forward && (j.inspectedInterchange || step.after().stream().anyMatch(roadx -> roadx.edge().interchange() != null));
                     if (forward && j.applied == 0) {
                        j.requireCreationAllowed(store.graph);
                     }

                     EditorServer.applyChange(p, store, store.graph.revision(), step, geometry, bakedx, interchange);
                     if (forward && step != j.steps.get(j.applied)) {
                        EditHistory.Change prior = j.steps.set(j.applied, step);
                        j.changes = null;
                        HashSet<UUID> changed = new HashSet<>(prior.next().entries().keySet());
                        changed.addAll(step.next().entries().keySet());

                        for (int k = j.applied + 1; k < j.steps.size(); k++) {
                           EditHistory.Change future = j.steps.get(k);
                           if (!Collections.disjoint(changed, future.previous().entries().keySet())
                              || !Collections.disjoint(changed, future.shared().entries().keySet())) {
                              j.terrainSnapshots.remove(future.id());
                           }
                        }
                     }

                     if (reused || j.preparedGeometryReuse) {
                        j.validationReuses++;
                     }

                     if (reused && bakedx != null && j.bakedPlan == null) {
                        j.bakedReuses++;
                     }

                     j.terrainSnapshots.remove(step.id());
                     j.applied += forward ? 1 : -1;
                     j.writes = j.writes + step.deltas().size();
                     j.transientRetries = 0;
                     j.retainedBlocks.addAll(step.retained());
                     if (j.applied == j.steps.size()) {
                        j.phase = ConstructionJobs.Phase.DONE;
                        recordCompletedHistory(store, j);
                     }

                     if (j.applied == 0) {
                        j.phase = ConstructionJobs.Phase.CANCELLED;
                     }

                     store.jobs.completed(j);
                     if (j.finished() && !j.retainedBlocks.isEmpty()) {
                        j.message = "已保留 " + j.retainedBlocks.size() + " 处外部修改";
                     }

                     store.setDirty();
                     TerrainJournal.queueCheckpoint(level, interchange ? store : null);
                     store.jobs.checkpointJob = j.inspectedInterchange && j.phase == ConstructionJobs.Phase.BUILD ? j : null;
                  }

                  if (phase == ConstructionJobs.Phase.PLAN && j.phase == ConstructionJobs.Phase.REVIEW && !j.surveyed.isEmpty()) {
                     j.clearNextTickets(level);
                     j.releaseCurrent(level);
                  } else if (!j.inspectingTemplate() && (!j.inspectedInterchange || j.phase != ConstructionJobs.Phase.BUILD)) {
                     j.release(level);
                  } else {
                     j.releaseCurrent(level);
                  }

                  store.setDirty();
               } catch (BuildWorkload.NeedsChunks var28) {
                  if (j.needed != null && BuildWorkload.intersectsBorder(level.getWorldBorder(), var28.chunk)) {
                     j.needed.add(var28.chunk);
                     if (j.interchange != null) {
                        j.interchange.missing();
                        return;
                     }
                  } else {
                     j.paused = true;
                     j.message = "地形采样越过世界边界";
                     j.release(level);
                     store.setDirty();
                  }

                  return;
               } catch (BakedRoadDecks.Stale var29) {
                  if (phase == ConstructionJobs.Phase.BUILD && j.applied < j.steps.size()) {
                     j.terrainSnapshots.remove(j.steps.get(j.applied).id());
                  }

                  j.release(level);
                  j.message = "";
                  if (++j.transientRetries >= 5) {
                     j.paused = true;
                     j.message = "地形连续变化，已暂停本步骤；可重试或撤销已完成区段";
                  }

                  store.setDirty();
               } catch (TerrainEdits.BudgetExceeded | Footprint.BudgetExceeded var30) {
                  if (phase == ConstructionJobs.Phase.PLAN) {
                     int index = j.nextSectionIndex();
                     RoadGraph.Segment road = j.sections.get(index);
                     double length = road.ribbon().length();
                     if (j.stagedEdit()) {
                        if (index >= j.removalCount && length > 0.5 && j.sections.size() < 8192) {
                           List<RoadGraph.Segment> smaller = RoadJunctions.workSections(road, length / 2.0, true);
                           if (smaller.size() > 1 && j.sections.size() + smaller.size() - 1 <= 8192) {
                              j.replaceSection(index, smaller);
                              j.reserved = null;
                           } else {
                              j.paused = true;
                              j.message = var30.getMessage();
                           }
                        } else {
                           j.paused = true;
                           j.message = var30.getMessage();
                        }
                     } else if (j.editRequest == null || j.editSectionLength != 0.0 && !(j.editSectionLength > 1.0)) {
                        if (j.editRequest == null && length > 0.5 && j.sections.size() < 8192) {
                           List<RoadGraph.Segment> smaller = splitSection(j.shadow == null ? store.spatial : j.shadow.spatial, road, length / 2.0);
                           if (smaller.size() > 1) {
                              j.replaceSection(index, smaller);
                           } else {
                              j.paused = true;
                              j.message = var30.getMessage();
                           }
                        } else {
                           j.paused = true;
                           j.message = var30.getMessage();
                        }
                     } else {
                        j.editSectionLength = j.editSectionLength == 0.0 ? 32.0 : j.editSectionLength / 2.0;
                     }
                  } else {
                     j.paused = true;
                     j.message = var30.getMessage();
                  }

                  j.release(level);
                  store.setDirty();
               } catch (IllegalStateException | IllegalArgumentException var31) {
                  if (var31 instanceof RoadEnvelope.Conflict conflict) {
                     j.issue = conflict.at;
                  }

                  j.paused = true;
                  j.message = Objects.toString(var31.getMessage(), "施工中断");
                  j.release(level);
                  store.setDirty();
               }
            } finally {
               long nanos = System.nanoTime() - start;
               j.nanos[phase.ordinal()] += nanos;
               if (phase == ConstructionJobs.Phase.PLAN && j.needed != null) {
                  j.sectionNanos += nanos;
               }

               if (!j.active() || j.paused) {
                  j.elapsedMillis += nanos / 1000000L;
                  j.lastTickNanos = 0L;
               }
            }
         } else {
            throw new IllegalArgumentException("任务建造权限已改变");
         }
      }
   }

   static Set<Long> preparedChunks(WorldBorder border, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> after) {
      TreeSet<Long> keys = new TreeSet<>();
      MutableBlockPos pos = new MutableBlockPos();
      ArrayList<SpatialRoads.Geometry> geometry = new ArrayList<>(after);

      for (RoadGraph.Segment road : change.before()) {
         SpatialRoads.Geometry known = store.spatial.get(road.edge().id());
         geometry.add(known == null ? SpatialRoads.Geometry.of(road) : known);
      }

      for (SpatialRoads.Geometry g : geometry) {
         for (Footprint.Cell cell : g.cells()) {
            if (!border.isWithinBounds(pos.set(cell.x(), 0, cell.z()))) {
               throw new IllegalArgumentException("道路占用范围超出世界边界");
            }
         }

         for (long key : g.chunks()) {
            if (BuildWorkload.intersectsBorder(border, key)) {
               keys.add(key);
            }
         }
      }

      return keys;
   }

   static Set<Long> chunks(WorldBorder border, List<RoadGraph.Segment> before, List<RoadGraph.Segment> after) {
      TreeSet<Long> keys = new TreeSet<>();
      MutableBlockPos pos = new MutableBlockPos();

      for (List<RoadGraph.Segment> roads : List.of(before, after)) {
         for (RoadGraph.Segment road : roads) {
            SpatialRoads.Geometry geometry = SpatialRoads.Geometry.of(road);

            for (Footprint.Cell cell : geometry.cells()) {
               if (!border.isWithinBounds(pos.set(cell.x(), 0, cell.z()))) {
                  throw new IllegalArgumentException("道路占用范围超出世界边界");
               }
            }

            for (long key : geometry.chunks()) {
               if (BuildWorkload.intersectsBorder(border, key)) {
                  keys.add(key);
               }
            }
         }
      }

      return keys;
   }

   private static void project(ServerPlayer p, ConstructionJobs.Job j, EditHistory.Change step) {
      GraphStorage s = j.shadow;
      s.graph.replace(s.graph.revision(), step.before(), step.after(), j.owner, EditorServer.administrator(p));
      List<UUID> removed = step.before().stream().map(r -> r.edge().id()).toList();
      ConstructionJobs.PlannedTerrain prepared = j.terrainSnapshots.get(step.id());
      if (prepared != null) {
         s.spatial.replaceGeometry(removed, prepared.geometry());
      } else {
         s.spatial.applyAll(removed, step.after());
      }

      for (RoadGraph.Segment r : step.before()) {
         s.terrain.remove(r.edge().id());
      }

      s.terrain.putAll(step.next().entries());

      for (TerrainEdits.Delta d : step.deltas()) {
         j.projected.put(d.pos(), d.after());
      }
   }

   static void recordCompletedHistory(GraphStorage store, ConstructionJobs.Job job) {
      if (job.phase == ConstructionJobs.Phase.DONE && job.applied == job.steps.size() && !job.steps.isEmpty() && !job.historyRecorded) {
         job.buildWhenReady(true);
         store.history.record(job.owner, new EditHistory.Change(job.id, List.of(), List.of()), job.historyOrder);
         job.historyRecorded = true;
      }
   }

   ListTag save() {
      ListTag list = new ListTag();

      for (ConstructionJobs.Job j : this.jobs.values()) {
         CompoundTag t = new CompoundTag();
         t.putUUID("Id", j.id);
         t.putUUID("Owner", j.owner);
         t.putString("Phase", j.phase.name());
         t.putBoolean("Paused", j.paused);
         t.putString("QueueReason", j.queueReason);
         t.putString("Message", j.message);
         t.putString("Speed", j.speed.name());
         t.putInt("Applied", j.applied);
         t.putLong("Revision", j.revision);
         t.putLong("Elapsed", j.elapsedMillis);
         t.putLong("Writes", j.writes);
         t.putInt("TransientRetries", j.transientRetries);
         if (!j.retainedBlocks.isEmpty()) {
            t.putLongArray("RetainedBlocks", j.retainedBlocks.stream().mapToLong(BlockPos::asLong).toArray());
         }

         t.putLongArray("Timing", j.nanos);
         t.putLongArray("Visited", j.visited.stream().mapToLong(Long::longValue).toArray());
         if (j.rampSurvey != null) {
            t.put("RampSurvey", j.rampSurvey.copy());
         }

         t.putBoolean("BuildWhenClear", j.buildWhenClear);
         if (j.stagedEdit()) {
            t.putInt("RemovalCount", j.removalCount);
         }

         if (j.forced) t.putBoolean("Forced", true);
         t.putBoolean("HistoryRecorded", j.historyRecorded);
         t.putLong("HistoryOrder", j.historyOrder);
         if (j.finished()) {
            t.putLong("FinishedAt", j.finishedAt);
         }

         if (j.draftRequest != null) {
            t.put("DraftRequest", j.draftRequest.copy());
         }

         if (j.singleSide) {
            t.putBoolean("OneSideContact", true);
         }

         if (j.editRequest != null) {
            t.put("EditRequest", j.editRequest.copy());
            t.putDouble("EditSectionLength", j.editSectionLength);
         }

         if (j.draft != null) {
            t.putUUID("DraftId", j.draft);
         }

         if (j.startPick != null) {
            t.put("StartPick", GraphStorage.choice(j.startPick));
         }

         if (j.endPick != null) {
            t.put("EndPick", GraphStorage.choice(j.endPick));
         }

         if (j.planOrder != null) {
            t.put("PlanOrder", j.planOrderTag());
         }

         ListTag sections = new ListTag();

         for (RoadGraph.Segment r : j.sections) {
            sections.add(GraphStorage.writeSegment(r));
         }

         t.put("Sections", sections);
         t.put("Steps", EditHistory.saveSteps(j.steps));
         list.add(t);
      }

      return list;
   }

   boolean read(ListTag list) {
      ArrayList<Integer> archived = new ArrayList<>();

      for (int i = 0; i < list.size(); i++) {
         String phase = list.getCompound(i).getString("Phase");
         if (phase.equals("DONE") || phase.equals("CANCELLED")) {
            archived.add(i);
         }
      }

      archived.sort(Comparator.comparingLong(ix -> finishedAt(list.getCompound(ix), ix - list.size())));
      HashSet<Integer> expired = new HashSet<>(archived.subList(0, Math.max(0, archived.size() - 50)));

      for (int ix = 0; ix < list.size(); ix++) {
         if (!expired.contains(ix)) {
            CompoundTag t = list.getCompound(ix);
            List<RoadGraph.Segment> sections = t.getList("Sections", 10).stream().map(v -> GraphStorage.readSegment((CompoundTag)v)).toList();
            ConstructionJobs.Job j = new ConstructionJobs.Job(t.getUUID("Id"), t.getUUID("Owner"), sections, t.getLong("Revision"));
            j.buildWhenClear = t.getBoolean("BuildWhenClear");
            j.phase = ConstructionJobs.Phase.valueOf(t.getString("Phase"));
            j.speed = ConstructionJobs.Speed.valueOf(t.getString("Speed"));
            if (t.contains("RampSurvey")) {
               j.rampSurvey = t.getCompound("RampSurvey").copy();
            }

            if (t.contains("RemovalCount")) {
               j.removalCount = t.getInt("RemovalCount");
            }

            j.forced = t.getBoolean("Forced");
            j.historyRecorded = t.getBoolean("HistoryRecorded");
            j.historyOrder = t.getLong("HistoryOrder");
            HistoryRetention.observe(j.historyOrder);
            j.finishedAt = finishedAt(t, ix - list.size());
            HistoryRetention.observe(j.finishedAt);
            if (t.contains("EditRequest")) {
               j.editRequest = t.getCompound("EditRequest").copy();
               j.editSectionLength = t.getDouble("EditSectionLength");
            }

            if (t.hasUUID("DraftId")) {
               j.draft = t.getUUID("DraftId");
            }

            if (t.contains("DraftRequest")) {
               j.draftRequest = t.getCompound("DraftRequest").copy();
            }

            j.singleSide = t.getBoolean("OneSideContact");
            j.startPick = GraphStorage.choice(t, "StartPick");
            j.endPick = GraphStorage.choice(t, "EndPick");
            j.queueReason = t.getString("QueueReason");
            j.paused = t.getBoolean("Paused");
            j.message = t.getString("Message");
            j.applied = t.getInt("Applied");
            j.elapsedMillis = t.getLong("Elapsed");
            j.writes = t.getLong("Writes");
            j.transientRetries = t.getInt("TransientRetries");

            for (long at : t.getLongArray("RetainedBlocks")) {
               j.retainedBlocks.add(BlockPos.of(at));
            }

            for (long c : t.getLongArray("Visited")) {
               j.visited.add(c);
            }

            long[] times = t.getLongArray("Timing");
            System.arraycopy(times, 0, j.nanos, 0, Math.min(times.length, j.nanos.length));
            EditHistory.readSteps(t.getList("Steps", 10), j.steps);
            if (t.contains("PlanOrder")) {
               j.readPlanOrder(t.getList("PlanOrder", 10));
            }

            this.jobs.put(j.id, j);
         }
      }

      return !expired.isEmpty();
   }

   private static long finishedAt(CompoundTag job, long legacyOrder) {
      return job.contains("FinishedAt") ? job.getLong("FinishedAt") : legacyOrder;
   }

   private static final class HistoryLoad {
      final UUID ticket = UUID.randomUUID();
      final UUID change;
      final boolean undo;
      final Set<Long> needed;
      final Set<Long> held = new HashSet<>();
      long request;
      long expires;

      HistoryLoad(UUID change, boolean undo, Set<Long> needed) {
         this.change = change;
         this.undo = undo;
         this.needed = needed;
      }

      void release(ServerLevel level) {
         for (long key : this.held) {
            level.getChunkSource().removeRegionTicket(ConstructionJobs.TICKET, new ChunkPos(key), 0, this.ticket);
         }
      }
   }

   private static final class Inspection {
      final ConstructionJobs.Job job;
      final long request;
      int conflicts;

      Inspection(ConstructionJobs.Job job, long request) {
         this.job = job;
         this.request = request;
      }
   }

   static final class Job {
      boolean forced = ForceBuild.enabled();
      final UUID id;
      final UUID owner;
      final List<RoadGraph.Segment> sections;
      ArrayDeque<ConstructionJobs.PlanSection> planOrder;
      UUID draft;
      Point3 issue;
      LatestPreviewWork.Ticket previewTicket;
      CompoundTag editRequest;
      CompoundTag rampSurvey;
      CompoundTag draftRequest;
      int removalCount = -1;
      Map<Long, List<RoadEnvelope.Deck>> reserved;
      Object drawingPreviewSource;
      int drawingPreviewSteps = -1;
      long drawingPreviewRevision = -1L;
      CompoundTag drawingPreview;
      EditHistory.Change editBase;
      EditHistory.Change tollPreview;
      double editSectionLength;
      TerrainEdits.Preparation terrainPlan;
      EditorServer.ChangeValidation validation;
      boolean preparedGeometryReuse;
      BakedRoadDecks.Preparation bakedPlan;
      InterchangeConstruction interchange;
      boolean undoBySection;
      final Map<UUID, ConstructionJobs.PlannedTerrain> terrainSnapshots = new HashMap<>();
      LaneJunctions.Choice startPick;
      LaneJunctions.Choice endPick;
      boolean singleSide;
      final List<EditHistory.Change> steps = new ArrayList<>();
      final Set<Long> held = new LinkedHashSet<>();
      final Set<Long> visited = new HashSet<>();
      final long[] nanos = new long[ConstructionJobs.Phase.values().length];
      boolean buildWhenClear;
      boolean inspectedInterchange;
      private static final TicketType<UUID> NEXT_SECTION = TicketType.create("splineroads_next_section", UUID::compareTo);
      private static final int MAX_NEXT_CHUNKS = 64;
      private static final int LOOKAHEAD_SECTIONS = 3;
      final Set<Long> nextTickets = new LinkedHashSet<>();
      private final Set<Long> nextWindow = new LinkedHashSet<>();
      private final Map<UUID, Set<Long>> inspectionChunks = new HashMap<>();
      private int nextTicketStep = -1;
      private long nextTicketRevision = -1L;
      long historyOrder;
      ConstructionJobs.Phase phase = ConstructionJobs.Phase.PLAN;
      ConstructionJobs.Speed speed = ConstructionJobs.Speed.BALANCED;
      boolean paused;
      boolean historyRecorded;
      SpatialRoads.Report inspectionReport;
      EditHistory.Change inspectedGeometry;
      String message = "";
      String queueReason = "";
      long revision;
      long elapsedMillis;
      long writes;
      long lastTickNanos;
      long sectionNanos;
      long bakedWorkNanos;
      int applied;
      int validationReuses;
      int bakedReuses;
      int transientRetries;
      int readyChunks;
      final Set<BlockPos> retainedBlocks = new HashSet<>();
      GraphStorage shadow;
      final Map<BlockPos, TerrainEdits.State> projected = new HashMap<>();
      List<TerrainEdits.Delta> changes;
      Set<Long> needed;
      RoadJunctions.Layout layout;
      long finishedAt;
      private static final TicketType<UUID> SURVEY = TicketType.create("splineroads_interchange_survey", UUID::compareTo, 1200);
      private final Set<Long> surveyed = new HashSet<>();
      private long surveyUntil;
      private boolean keepSurvey;

      void survey(CompoundTag input) {
         if (input.contains("RampDraft")) {
            this.rampSurvey = new CompoundTag();

            for (String key : List.of(
               "RampDraft",
               "SurveyChunks",
               "StartPick",
               "EndPick",
               "FreeRampPort",
               "RampExit",
               "RampEntry",
               "RampConnection",
               "RampGeneratedVia",
               "RampPlanCurves"
            )) {
               if (input.contains(key)) {
                  this.rampSurvey.put(key, input.get(key).copy());
               }
            }

            if (input.contains("Via")) {
               this.rampSurvey.put("Via", input.get("Via").copy());
            }
         }
      }

      Map<Long, List<RoadEnvelope.Deck>> clearance() {
         if (!this.stagedEdit()) {
            return Map.of();
         } else if (this.reserved != null) {
            return this.reserved;
         } else {
            this.reserved = new HashMap<>();

            for (RoadGraph.Segment s : this.sections.subList(this.removalCount, this.sections.size())) {
               for (RoadEnvelope.Deck face : reservedDecks(s)) {
                  int x0 = (int)Math.floor(Math.min(face.a().x(), Math.min(face.b().x(), face.c().x()))) >> 4;
                  int x1 = (int)Math.floor(Math.max(face.a().x(), Math.max(face.b().x(), face.c().x()))) >> 4;
                  int z0 = (int)Math.floor(Math.min(face.a().z(), Math.min(face.b().z(), face.c().z()))) >> 4;
                  int z1 = (int)Math.floor(Math.max(face.a().z(), Math.max(face.b().z(), face.c().z()))) >> 4;

                  for (int x = x0; x <= x1; x++) {
                     for (int z = z0; z <= z1; z++) {
                        this.reserved.computeIfAbsent(ChunkPos.asLong(x, z), k -> new ArrayList<>()).add(face);
                     }
                  }
               }
            }

            return this.reserved;
         }
      }

      private static List<RoadEnvelope.Deck> reservedDecks(RoadGraph.Segment road) {
         RoadGraph.Edge edge = road.edge();
         RoadRibbon path = road.ribbon();
         RoadForm form = edge.form();
         InterchangeLayout.Piece piece = edge.interchange();
         return form == null
               || form.kind() != RoadForm.Kind.ACCESS_HOST
               || piece == null
               || (!DiamondLayout.matches(piece.style()) || !piece.name().equals("主路 2")) && !TrafficSignals.slowPath(edge.profile())
            ? RoadEnvelope.decks(path, edge.profile(), edge.clearance())
            : edge.surfaceForm().decks(road.start().position(), edge.clearance(), path, edge.profile());
      }

      boolean stagedEdit() {
         return this.removalCount >= 0;
      }

      EditHistory.Change previewChange() {
         LinkedHashMap<UUID, RoadGraph.Segment> before = new LinkedHashMap<>();
         LinkedHashMap<UUID, RoadGraph.Segment> after = new LinkedHashMap<>();

         for (EditHistory.Change step : this.steps) {
            for (RoadGraph.Segment road : step.before()) {
               if (after.remove(road.edge().id()) == null) {
                  before.putIfAbsent(road.edge().id(), road);
               }
            }

            for (RoadGraph.Segment roadx : step.after()) {
               after.put(roadx.edge().id(), roadx);
            }
         }

         return new EditHistory.Change(this.id, List.copyOf(before.values()), List.copyOf(after.values()));
      }

      EditHistory.Change drawingPreviewChange() {
         LinkedHashMap<UUID, RoadGraph.Segment> before = new LinkedHashMap<>();
         LinkedHashMap<UUID, RoadGraph.Segment> after = new LinkedHashMap<>();
         ArrayList<EditHistory.Change> changes = new ArrayList<>(this.steps);
         boolean current = this.phase == ConstructionJobs.Phase.PLAN && (this.terrainPlan != null || this.layout != null);
         if (current) {
            changes.add(this.terrainPlan != null ? this.terrainPlan.change : new EditHistory.Change(this.id, this.layout.before(), this.layout.after()));
         }

         for (EditHistory.Change change : changes) {
            for (RoadGraph.Segment road : change.before()) {
               if (after.remove(road.edge().id()) == null) {
                  before.putIfAbsent(road.edge().id(), road);
               }
            }

            for (RoadGraph.Segment roadx : change.after()) {
               after.put(roadx.edge().id(), roadx);
            }
         }

         for (int index = this.steps.size() + (current ? 1 : 0); index < this.sections.size(); index++) {
            RoadGraph.Segment roadx = this.sections.get(index);
            after.putIfAbsent(roadx.edge().id(), roadx);
         }

         return new EditHistory.Change(this.id, List.copyOf(before.values()), List.copyOf(after.values()));
      }

      boolean inspectingTemplate() {
         return this.phase == ConstructionJobs.Phase.PLAN && this.inspectionReport != null && this.stagedEdit();
      }

      Set<Long> inspectionArea(ServerLevel level, RoadGraph.Segment road) {
         return this.inspectionChunks.computeIfAbsent(road.edge().id(), id -> ConstructionJobs.chunks(level.getWorldBorder(), List.of(), List.of(road)));
      }

      private void clearNextTickets(ServerLevel level) {
         for (long key : this.nextTickets) {
            level.getChunkSource().removeRegionTicket(NEXT_SECTION, new ChunkPos(key), 0, this.id);
         }

         this.inspectionChunks.clear();
         this.nextTickets.clear();
         this.nextWindow.clear();
         this.nextTicketStep = -1;
         this.nextTicketRevision = -1L;
      }

      void requestInspectedChunks(ServerLevel level, GraphStorage store, int index, int coldBudget) {
         boolean surveying = this.inspectingTemplate();
         if (surveying || this.inspectedInterchange && this.phase == ConstructionJobs.Phase.BUILD) {
            int count = surveying ? this.sections.size() : this.steps.size();
            if (!this.paused && index < count && coldBudget > 0) {
               long revision = store.graph.revision();
               ServerChunkCache chunks = level.getChunkSource();
               if (this.nextTicketStep != index || this.nextTicketRevision != revision) {
                  this.nextWindow.clear();

                  for (int i = index; i < Math.min(count, index + 3) && this.nextWindow.size() < 64; i++) {
                     Set<Long> keys;
                     if (surveying) {
                        try {
                           keys = this.inspectionArea(level, this.sections.get(i));
                        } catch (IllegalArgumentException var15) {
                           break;
                        }
                     } else {
                        ConstructionJobs.PlannedTerrain snapshot = this.terrainSnapshots.get(this.steps.get(i).id());
                        if (snapshot == null || snapshot.graphRevision() != revision + i - this.applied) {
                           break;
                        }

                        keys = snapshot.chunks().keySet();
                     }

                     for (long key : keys) {
                        if (BuildWorkload.intersectsBorder(level.getWorldBorder(), key)) {
                           this.nextWindow.add(key);
                        }

                        if (this.nextWindow.size() == 64) {
                           break;
                        }
                     }
                  }

                  Iterator<Long> it = this.nextTickets.iterator();

                  while (it.hasNext()) {
                     long key = it.next();
                     if (!this.nextWindow.contains(key)) {
                        chunks.removeRegionTicket(NEXT_SECTION, new ChunkPos(key), 0, this.id);
                        it.remove();
                     }
                  }

                  this.nextTicketStep = index;
                  this.nextTicketRevision = revision;
               }

               for (long key : this.nextWindow) {
                  if (this.nextTickets.add(key)) {
                     ChunkPos pos = new ChunkPos(key);
                     chunks.addRegionTicket(NEXT_SECTION, pos, 0, this.id);
                     if (chunks.getChunkNow(pos.x, pos.z) == null) {
                        if (--coldBudget == 0) {
                           break;
                        }
                     }
                  }
               }
            }
         }
      }

      void adoptInspectedChunks(ServerLevel level) {
         if (this.phase == ConstructionJobs.Phase.BUILD || this.inspectingTemplate()) {
            for (long key : this.nextTickets) {
               if (this.needed.contains(key) && this.held.add(key)) {
                  level.getChunkSource().addRegionTicket(ConstructionJobs.TICKET, new ChunkPos(key), 0, this.id);
               }
            }
         }
      }

      void buildWhenReady(boolean value) {
         this.buildWhenClear = value;
         if (value && this.historyOrder == 0L) {
            this.historyOrder = HistoryRetention.nextTime();
         }
      }

      Job(UUID id, UUID owner, List<RoadGraph.Segment> sections, long revision) {
         this.id = id;
         this.owner = owner;
         this.sections = new ArrayList<>(sections);
         this.revision = revision;
      }

      boolean twoEndedRamp() {
         return this.editRequest == null
            && !this.stagedEdit()
            && !this.sections.isEmpty()
            && this.sections.get(0).edge().profile().roadClass() == CrossSection.RoadClass.RAMP;
      }

      boolean freeRampEdit() {
         return this.editRequest != null && this.editRequest.getString("Op").equals("freeRamp");
      }

      void requireCreationAllowed(RoadGraph graph) {
         if (this.applied == 0 && !this.historyRecorded) {
            if (this.twoEndedRamp()) {
               NewRampPolicy.requireRoads(this.sections);
               NewRampPolicy.requirePicks(graph, this.startPick, this.endPick);

               for (EditHistory.Change step : this.steps) {
                  NewRampPolicy.requireRoads(step.before());
               }
            } else if (this.editRequest != null) {
               String var6 = this.editRequest.getString("Op");
               switch (var6) {
                  case "interchange":
                     NewRampPolicy.requireInterchange(this.editRequest, this.sections);
                     break;
                  case "freeRamp":
                     NewRampPolicy.requireDraft(graph, FreeRampCodec.read(this.editRequest.getCompound("FreeRampDraft")));
                     break;
                  case "drawnAccess":
                     NewRampPolicy.requireAccess(graph, GraphStorage.readProfile(this.editRequest), this.editRequest);
                     break;
                  case "copy":
                     NewRampPolicy.requireCopy(this.sections);

                     for (EditHistory.Change step : this.steps) {
                        NewRampPolicy.requireCopy(step.after());
                     }
               }
            }
         }
      }

      boolean obsoletePreview() {
         return this.freeRampEdit()
            && this.applied == 0
            && (this.phase == ConstructionJobs.Phase.PLAN || this.phase == ConstructionJobs.Phase.REVIEW)
            && this.previewTicket != null
            && !this.previewTicket.current();
      }

      int nextSectionIndex() {
         if (!this.twoEndedRamp()) {
            return this.steps.size();
         } else {
            if (this.planOrder == null) {
               this.planOrder = new ArrayDeque<>();
               int left = this.steps.size();
               int right = this.sections.size() - 1;

               for (boolean forward = this.steps.isEmpty(); left <= right; forward = !forward) {
                  int index = forward ? left++ : right--;
                  this.planOrder.addLast(new ConstructionJobs.PlanSection(this.sections.get(index).edge().id(), forward));
               }
            }

            if (this.planOrder.isEmpty()) {
               throw new IllegalStateException("匝道施工分段顺序已完成");
            } else {
               UUID id = this.planOrder.getFirst().road();

               for (int i = 0; i < this.sections.size(); i++) {
                  if (this.sections.get(i).edge().id().equals(id)) {
                     return i;
                  }
               }

               throw new IllegalStateException("匝道施工分段顺序与路线不一致");
            }
         }
      }

      void finishSection() {
         if (this.twoEndedRamp()) {
            this.nextSectionIndex();
            this.planOrder.removeFirst();
         }
      }

      void replaceSection(int index, List<RoadGraph.Segment> smaller) {
         if (this.twoEndedRamp()) {
            if (this.nextSectionIndex() != index) {
               throw new IllegalStateException("不能替换非当前匝道施工段");
            }

            ConstructionJobs.PlanSection old = this.planOrder.removeFirst();
            ArrayList<ConstructionJobs.PlanSection> replacement = new ArrayList<>();

            for (RoadGraph.Segment road : smaller) {
               replacement.add(new ConstructionJobs.PlanSection(road.edge().id(), old.forward()));
            }

            if (!old.forward()) {
               Collections.reverse(replacement);
            }

            ArrayList<ConstructionJobs.PlanSection> tail = new ArrayList<>(this.planOrder);
            this.planOrder.clear();
            this.planOrder.addAll(replacement);
            this.planOrder.addAll(tail);
         }

         this.sections.remove(index);
         this.sections.addAll(index, smaller);
      }

      ListTag planOrderTag() {
         ListTag tag = new ListTag();
         if (this.planOrder != null) {
            for (ConstructionJobs.PlanSection part : this.planOrder) {
               CompoundTag item = new CompoundTag();
               item.putUUID("Road", part.road());
               item.putBoolean("Forward", part.forward());
               tag.add(item);
            }
         }

         return tag;
      }

      void readPlanOrder(ListTag saved) {
         this.planOrder = new ArrayDeque<>();
         HashSet<UUID> known = new HashSet<>();

         for (RoadGraph.Segment road : this.sections) {
            known.add(road.edge().id());
         }

         HashSet<UUID> seen = new HashSet<>();

         for (Tag raw : saved) {
            CompoundTag tag = (CompoundTag)raw;
            UUID id = tag.getUUID("Road");
            if (!known.contains(id) || !seen.add(id)) {
               throw new IllegalArgumentException("保存的匝道施工分段顺序无效");
            }

            this.planOrder.addLast(new ConstructionJobs.PlanSection(id, tag.getBoolean("Forward")));
         }

         if (this.planOrder.size() + this.steps.size() != this.sections.size()) {
            throw new IllegalArgumentException("保存的匝道施工分段数量不一致");
         }
      }

      boolean finished() {
         return this.phase == ConstructionJobs.Phase.DONE || this.phase == ConstructionJobs.Phase.CANCELLED;
      }

      UUID historyId() {
         return this.id;
      }

      boolean active() {
         return this.phase == ConstructionJobs.Phase.PLAN || this.phase == ConstructionJobs.Phase.BUILD || this.phase == ConstructionJobs.Phase.ROLLBACK;
      }

      int cursor() {
         return this.phase == ConstructionJobs.Phase.PLAN ? this.steps.size() : this.applied;
      }

      ConstructionJobs.Progress progress() {
         return new ConstructionJobs.Progress(
            this.phase,
            this.cursor(),
            this.terrainPlan == null ? -1 : this.terrainPlan.progress(),
            this.validation == null ? -1 : this.validation.progress(),
            this.bakedPlan == null ? -1 : this.bakedPlan.progress()
         );
      }

      void retainSurvey(ServerLevel level) {
         if (this.keepSurvey && this.inspectingTemplate()) {
            for (long key : this.held) {
               if (this.surveyed.size() >= 2048) {
                  break;
               }

               if (this.surveyed.add(key)) {
                  level.getChunkSource().addRegionTicket(SURVEY, new ChunkPos(key), 0, this.id);
               }
            }

            this.surveyUntil = level.getGameTime() + 200L;
         }
      }

      void dropSurvey(ServerLevel level) {
         for (long key : this.surveyed) {
            level.getChunkSource().removeRegionTicket(SURVEY, new ChunkPos(key), 0, this.id);
         }

         this.surveyed.clear();
      }

      void release(ServerLevel level) {
         this.dropSurvey(level);
         this.clearNextTickets(level);
         this.releaseCurrent(level);
      }

      void releaseCurrent(ServerLevel level) {
         if (this.interchange != null) {
            this.interchange.close();
            this.interchange = null;
         }

         if (this.bakedPlan != null) {
            this.bakedWorkNanos = this.bakedWorkNanos + this.bakedPlan.workNanos();
            this.bakedPlan.close();
         }

         this.bakedPlan = null;

         for (long key : this.held) {
            level.getChunkSource().removeRegionTicket(ConstructionJobs.TICKET, new ChunkPos(key), 0, this.id);
         }

         this.held.clear();
         this.needed = null;
         this.readyChunks = 0;
         this.layout = null;
         this.editBase = null;
         this.terrainPlan = null;
         this.validation = null;
         this.preparedGeometryReuse = false;
         this.sectionNanos = 0L;
      }

      void forgetPlanning() {
         this.shadow = null;
         this.reserved = null;
         this.projected.clear();
      }

      List<TerrainEdits.Delta> deltas() {
         if (this.changes == null) {
            TreeMap<BlockPos, TerrainEdits.Delta> merged = new TreeMap<>();

            for (EditHistory.Change step : this.steps) {
               for (TerrainEdits.Delta d : step.deltas()) {
                  TerrainEdits.Delta first = merged.get(d.pos());
                  TerrainEdits.Delta combined = first == null ? d : new TerrainEdits.Delta(d.pos(), first.before(), d.after());
                  if (combined.before().equals(combined.after())) {
                     merged.remove(d.pos());
                  } else {
                     merged.put(d.pos(), combined);
                  }
               }
            }

            this.changes = List.copyOf(merged.values());
         }

         return this.changes;
      }
   }

   static enum Phase {
      PLAN,
      REVIEW,
      BUILD,
      ROLLBACK,
      DONE,
      CANCELLED;
   }

   private record PlanSection(UUID road, boolean forward) {
   }

   record PlannedTerrain(long graphRevision, Map<Long, Long> chunks, List<SpatialRoads.Geometry> geometry, BakedRoadDecks.Prepared baked) {
      PlannedTerrain(long graphRevision, Map<Long, Long> chunks, List<SpatialRoads.Geometry> geometry, BakedRoadDecks.Prepared baked) {
         chunks = Map.copyOf(chunks);
         geometry = List.copyOf(geometry);
         this.graphRevision = graphRevision;
         this.chunks = chunks;
         this.geometry = geometry;
         this.baked = baked;
      }
   }

   private record Progress(ConstructionJobs.Phase phase, int section, int terrain, int validation, int baked) {
   }

   static enum Speed {
      SMOOTH(1, 2),
      BALANCED(2, 4),
      FAST(4, 8);

      final int requests;
      final int millis;

      private Speed(int requests, int millis) {
         this.requests = requests;
         this.millis = millis;
      }
   }
}
