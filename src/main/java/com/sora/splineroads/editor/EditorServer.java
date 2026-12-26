package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.mojang.logging.LogUtils;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.AdvanceSigns;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.BridgeDesign;
import com.sora.splineroads.graph.BridgePiers;
import com.sora.splineroads.graph.CircularRoute;
import com.sora.splineroads.graph.ClassicTurnPaint;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.DrawnAccess;
import com.sora.splineroads.graph.FacilityTransform;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.InlineStation;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.InterchangeSigns;
import com.sora.splineroads.graph.LaneExitCrossing;
import com.sora.splineroads.graph.LaneJunctions;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.ParallelRoadGeometry;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailBeds;
import com.sora.splineroads.graph.RailFittings;
import com.sora.splineroads.graph.RampGround;
import com.sora.splineroads.graph.RampOptions;
import com.sora.splineroads.graph.RampRouting;
import com.sora.splineroads.graph.RampSections;
import com.sora.splineroads.graph.RoadCurve;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.Roundabouts;
import com.sora.splineroads.graph.SlipTurns;
import com.sora.splineroads.graph.StreetLights;
import com.sora.splineroads.graph.ThroughRoute;
import com.sora.splineroads.graph.TollStation;
import com.sora.splineroads.graph.TrafficSignals;
import com.sora.splineroads.rail.RailSelection;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.event.TickEvent.LevelTickEvent;
import net.minecraftforge.event.TickEvent.Phase;
import net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent;
import net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.minecraftforge.event.level.ChunkDataEvent.Save;
import net.minecraftforge.event.level.ChunkWatchEvent.UnWatch;
import net.minecraftforge.event.level.ChunkWatchEvent.Watch;
import net.minecraftforge.event.level.LevelEvent.Unload;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

@EventBusSubscriber(modid = "splineroads")
public final class EditorServer {
   private static final Map<UUID, EditorServer.Candidate> plans = new HashMap<>();
   private static final Map<UUID, EditorServer.Batch> batches = new HashMap<>();
   private static final Map<UUID, EditorServer.RailDraft> rails = new HashMap<>();
   private static final Map<UUID, Set<Long>> watches = new HashMap<>();

   public static void handle(ServerPlayer player, CompoundTag t) {
      if ("useTollGate".equals(t.getString("Action"))) {
         if (t.hasUUID("Target")) {
            TollGates.use(player, t.getUUID("Target"));
         }
      } else if ("useStreetDecor".equals(t.getString("Action"))) {
         if (t.hasUUID("Target")) {
            StreetDecorInteraction.use(player, t.getUUID("Target"));
         }
      } else if (!RoadMapNetwork.handle(player, t)) {
         ServerLevel level = player.serverLevel();
         CompoundTag response = EditorNetwork.message("status");
         response.putLong("Request", t.getLong("Request"));
         if (Set.of("customList", "customSave").contains(t.getString("Action"))) {
            response.putString("Action", "customCatalog");
         }

         if (SignTextEdits.action(t.getString("Action"))) {
            response.putBoolean("SignTextReply", true);
         }

         if (t.getString("Action").equals("openSignText")) {
            response.putBoolean("SignTextOpening", true);
         }

         try {
            if ("surfaceDecor".equals(t.getString("Action"))) {
               response.putBoolean("SurfaceDecorReply", true);
               if (player.mayBuild() && !player.isSpectator()) {
                  SurfaceDecorations.command(player, t, response);
                  EditorNetwork.tell(player, response);
                  return;
               }

               throw new IllegalArgumentException("需要建造权限");
            }

            if (!player.isCreative() || !player.mayBuild()) {
               throw new IllegalArgumentException("需要创造模式建造权限");
            }

            if ("setForceBuild".equals(t.getString("Action"))) {
               if (BuildPolicy.change(player, t)) {
                  plans.clear();
                  batches.clear();
                  EditorNetwork.clearPreviews();
               }
               return;
            }
            t.remove("RampDraft");
            t.remove("SurveyChunks");
            t.remove("SurveySavedTurn");
            if (t.getString("Action").equals("cameraView")) {
               Set<Long> normal = watches.getOrDefault(player.getUUID(), Set.of());
               if (t.getBoolean("Close")) {
                  EditorChunkView.close(player, normal);
               } else {
                  EditorChunkView.update(
                     player,
                     new ChunkPos(t.getLong("Center")),
                     t.contains("Radius") ? t.getInt("Radius") : player.server.getPlayerList().getViewDistance(),
                     normal,
                     t.hasUUID("ViewRequest") ? t.getUUID("ViewRequest") : null
                  );
               }

               return;
            }

            if ("customCatalog".equals(response.getString("Action"))) {
               CustomBuildings.command(player, t, response);
               EditorNetwork.tell(player, response);
               return;
            }

            GraphStorage store = GraphStorage.in(level);
            if (VegetationRemoval.installing(level) && !"cancel".equals(t.getString("Action"))) {
               throw new IllegalArgumentException("正在清除或恢复植被，请稍候");
            }
            if (store.metro.installing() && !"cancel".equals(t.getString("Action"))) {
               throw new IllegalArgumentException("正在写入地铁工程，请稍候");
            }

            String var26 = t.getString("Action");
            switch (var26) {
               case "metro_sites":
                  store.metro.sites(player, t);
                  return;
               case "metro_rename":
                  store.metro.rename(player, store, t);
                  return;
               case "metro_preview":
                  store.metro.preview(player, t);
                  return;
               case "metro_commit":
                  store.metro.commit(player, store, t);
                  return;
               case "zonePreview":
                  StreetZone.preview(player, store, t);
                  return;
               case "zoneCommit":
                  StreetZone.commit(player, store, t);
                  return;
               case "zoneCancel":
                  store.zones.cancel(player);
                  return;
               case "parkingArea":
                  ParkingArea.build(player, store, t);
                  return;
               case "cancelParking":
                  store.parking.cancel(player);
                  return;
               case "clearVegetation":
                  VegetationRemoval.start(player, store, t);
                  return;
               case "plantArea":
                  int count = AreaPlanting.plant(player, store, t);
                  response.putBoolean("Planted", true);
                  response.putString("Text", "已种植 " + count + " 棵树，可整批撤销");
                  break;
               case "streetDecor":
                  StreetDecorStore.command(player, t, response);
                  break;
               case "openSignText":
               case "saveSignText":
               case "cancelSignText":
                  SignTextEdits.command(player, store, t, response);
                  break;
               case "draftJob":
                  response.putBoolean("DraftJobReply", true);
                  if (t.hasUUID("JobId") && Set.of("startDraft", "list", "page", "build").contains(t.getString("Op"))) {
                     response.putBoolean("PageOnly", t.getString("Op").equals("page"));
                     ConstructionJobs.Job job = store.jobs.command(player, store, t, response);
                     if (t.getString("Op").equals("list")) {
                        previewDrawingJob(response, store, job);
                     }

                     if (t.getBoolean("SlipPreview")
                        && t.getString("Op").equals("list")
                        && job != null
                        && !job.paused
                        && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.editRequest != null
                        && Set.of("slip", "turn", "restoreSlip").contains(job.editRequest.getString("Op"))
                        && job.steps.size() == 1) {
                        previewLaneMesh(response, store, job.steps.get(0));
                     }

                     if (t.getBoolean("RingPreview") && t.getString("Op").equals("list")
                        && job != null && !job.paused && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.editRequest != null && job.editRequest.getString("Op").equals("roundabout")) {
                        previewLaneMesh(response, store, job.previewChange());
                     }

                     if (t.getBoolean("NodePreview")
                        && t.getString("Op").equals("list")
                        && job != null
                        && !job.paused
                        && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.editRequest != null
                        && job.editRequest.getString("Op").equals("nodeBatch")) {
                        previewLaneMesh(response, store, job.previewChange());
                     }

                     if (t.getBoolean("DrawnAccessPreview")
                        && t.getString("Op").equals("list")
                        && job != null
                        && !job.paused
                        && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.editRequest != null
                        && job.editRequest.getString("Op").equals("drawnAccess")) {
                        previewLaneMesh(response, store, job.previewChange());
                     }

                     if (t.getBoolean("TollPreview")
                        && t.getString("Op").equals("list")
                        && job != null
                        && !job.paused
                        && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.editRequest != null
                        && Set.of("inlineToll", "refitToll").contains(job.editRequest.getString("Op"))) {
                        previewToll(response, store, job.previewChange());
                     }

                     if (t.getBoolean("FreeRampPreview")
                        && t.getString("Op").equals("list")
                        && job != null
                        && !job.paused
                        && job.phase == ConstructionJobs.Phase.REVIEW
                        && job.freeRampEdit()) {
                        EditHistory.Change changex = job.previewChange();
                        previewLaneMesh(response, store, changex);
                        ListTag previews = new ListTag();

                        for (RoadGraph.Segment segment : changex.after()) {
                           previews.add(GraphStorage.writeSegment(segment));
                        }

                        response.put("PreviewSegments", previews);
                        ListTag removed = new ListTag();

                        for (RoadGraph.Segment old : changex.before()) {
                           CompoundTag row = new CompoundTag();
                           row.putUUID("Id", old.edge().id());
                           removed.add(row);
                        }

                        response.put("Removal", removed);
                     }
                     break;
                  }

                  throw new IllegalArgumentException("无效的草稿任务操作");
               case "job":
                  response.putBoolean("JobReply", true);
                  store.jobs.command(player, store, t, response);
                  break;
               case "batchPrepare":
                  LatestPreviewWork.check();
                  plans.remove(player.getUUID());
                  batches.remove(player.getUUID());
                  if (t.getString("Op").equals("freeRamp")) {
                     store.jobs.discardOtherFreeRampPreviews(player, store, t.hasUUID("DraftId") ? t.getUUID("DraftId") : null);
                  }

                  if (t.getString("Op").equals("nodeBatch") && !t.hasUUID("DraftId")) {
                     throw new IllegalArgumentException("节点批次缺少预览标识");
                  }

                  if (t.hasUUID("Inspection")) {
                     store.jobs.acceptInspection(player, store, t.getUUID("Inspection"), response);
                  } else if (!t.hasUUID("DraftId") || !store.jobs.reuseDraft(player, store, t, response)) {
                     EditHistory.Change proposed;
                     try {
                        proposed = changes(player, store, t);
                     } catch (BuildWorkload.NeedsChunks var20) {
                        if (!surveysTurn(t)) {
                           throw var20;
                        }

                        response.putString("QueueReason", "需要载入转弯车道的地形");
                        store.jobs.enqueueSlipSurvey(player, store, t, response);
                        break;
                     }

                     LatestPreviewWork.check();
                     if (t.getString("Op").equals("copy")) {
                        NewRampPolicy.requireCopy(proposed.after());
                     }

                     if (Set.of("inlineToll", "refitToll").contains(t.getString("Op"))) {
                        previewToll(response, store, proposed);
                     }

                     boolean assembly = Stream.concat(proposed.before().stream(), proposed.after().stream()).anyMatch(sx -> sx.edge().interchange() != null);
                     if ((t.getString("Op").equals("railWire") || assembly && Set.of("roadName", "speedLimit").contains(t.getString("Op")))
                        && proposed.before().equals(proposed.after())) {
                        throw new IllegalArgumentException("所选道路已使用此设置");
                     }

                     if ("gantry".equals(t.getString("Op")) && proposed.before().equals(proposed.after())) {
                        throw new IllegalArgumentException("标牌未发生变化");
                     }
                     boolean fixtures = FixtureEdits.onlyFixtures(proposed);
                     boolean classicRules = t.getString("Op").equals("turn")
                        && proposed.after().stream().anyMatch(sx -> sx.edge().form() != null && sx.edge().form().kind() == RoadForm.Kind.CLASSIC_TURN);
                     boolean deferredEdit = !fixtures
                        && (
                           classicRules
                              || assembly
                              || Set.of(
                                    "inlineToll",
                                    "refitToll",
                                    "structure",
                                    "bridgeDesign",
                                    "roundabout",
                                    "slip",
                                    "restoreSlip",
                                    "drawnAccess",
                                    "interchange",
                                    "freeRamp"
                                 )
                                 .contains(t.getString("Op"))
                        );
                     if (t.contains("InterchangePairs")) {
                        response.put("InterchangePairs", t.getList("InterchangePairs", 10).copy());
                     }

                     if (t.contains("RingImpact")) {
                        response.put("RingImpact", t.getList("RingImpact", 10).copy());
                     }

                     if (t.getString("Op").equals("interchange") && t.getBoolean("LayoutPreview")) {
                        response.put("DesignCenter", t.getCompound("DesignCenter"));
                        response.putDouble("DesignAngle", t.getDouble("DesignAngle"));
                        if (t.getBoolean("Place")) {
                           InterchangeLayout.Style templateStyle = InterchangeLayout.Style.valueOf(t.getString("Style"));
                           InterchangeOptions.writeRoads(response, templateStyle, InterchangeOptions.readRoads(t, templateStyle));
                           response.putString("TemplateStyle", t.getString("Style"));
                           response.putBoolean("TemplateMirror", t.getBoolean("Mirror"));
                           response.putBoolean("TemplateToll", t.getBoolean("TrumpetToll"));
                           response.putInt(
                              "TemplateLoops",
                              t.contains("LoopMask") ? t.getInt("LoopMask") : InterchangeLayout.Style.valueOf(t.getString("Style")).defaultLoops()
                           );
                        }

                        if (t.contains("FittedPorts")) {
                           response.put("FittedPorts", t.get("FittedPorts"));

                           for (RoadGraph.Segment segment : proposed.after()) {
                              CompoundTag row = EditorNetwork.message("status");
                              row.putLong("Request", t.getLong("Request"));
                              row.put("FittedRoad", GraphStorage.writeSegment(segment));
                              EditorNetwork.tell(player, row);
                           }

                           for (Tag context : t.getList("DiamondContext", 10)) {
                              CompoundTag row = EditorNetwork.message("status");
                              row.putLong("Request", t.getLong("Request"));
                              row.put("FittedRoad", context.copy());
                              EditorNetwork.tell(player, row);
                           }
                        }

                        ListTag approaches = new ListTag();

                        for (RoadGraph.Segment segment : proposed.after()) {
                           if (!t.contains("FittedPorts") && segment.edge().interchange() == null) {
                              approaches.add(GraphStorage.writeSegment(segment));
                           }
                        }

                        response.put("Approaches", approaches);
                        store.jobs.inspect(player, store, proposed, t, response);
                        response.putString("Text", "正在预检 " + proposed.after().size() + " 段，将调整 " + proposed.before().size() + " 个既有路段");
                     } else {
                        EditHistory.Change changex;
                        List<SpatialRoads.Geometry> geometry;
                        if (fixtures) {
                           changex = FixtureEdits.preserveTerrain(store, proposed);
                           geometry = FixtureEdits.geometry(store, changex);
                           FixtureEdits.validate(player, store, changex, geometry);
                           if (t.getString("Op").equals("streetLight")) {
                              changex = LampEdits.lighting(player, store, changex);
                           }
                        } else if (InterchangeAttributes.only(proposed)) {
                           changex = FixtureEdits.preserveTerrain(store, proposed);
                           geometry = InterchangeAttributes.geometry(store, changex);
                           deferredEdit = false;
                        } else if (t.getString("Op").equals("dividerPaint")) {
                           changex = proposed;
                           geometry = LaneMarkingEdit.geometry(store, proposed);
                           deferredEdit = false;
                        } else {
                           try {
                              if (deferredEdit
                                 && (
                                    t.getString("Op").equals("freeRamp")
                                       || assembly
                                       || t.getString("Op").equals("drawnAccess")
                                       || t.getBoolean("ManualQueue")
                                       || proposed.after().stream().anyMatch(sx -> store.workload.missing(level, SpatialRoads.Geometry.of(sx)))
                                       || proposed.before().stream().anyMatch(sx -> store.workload.missing(level, store.spatial.get(sx.edge().id())))
                                 )) {
                                 store.jobs.enqueueEdit(player, store, proposed, t, response);
                                 break;
                              }

                              changex = planStructures(level, store, proposed);
                              LatestPreviewWork.check();
                              if (Set.of("move", "copy", "node", "handle", "nodeBatch").contains(t.getString("Op"))) {
                                 store.spatial.checkEditedDepartures(changex);
                              }

                              geometry = validateChange(player, store, changex);
                              LatestPreviewWork.check();
                              changex = preparePreviewTerrain(player, store, changex, geometry);
                              LatestPreviewWork.check();
                           } catch (TerrainEdits.BudgetExceeded | BuildWorkload.NeedsChunks | Footprint.BudgetExceeded var21) {
                              if (!deferredEdit) {
                                 throw var21;
                              }

                              store.jobs.enqueueEdit(player, store, proposed, t, response);
                              break;
                           }
                        }

                        if (!deferredEdit || !store.workload.queueWrites(level, changex.deltas().size())) {
                           EditorServer.Batch batch = new EditorServer.Batch(
                              UUID.randomUUID(),
                              store.graph.revision(),
                              level,
                              changex,
                              geometry,
                              fixtures ? Map.of() : ContinuousCollision.snapshot(level, geometry),
                              t.getString("Op")
                           );
                           TerrainEdits.preview(response, changex.deltas(), 0);
                           batches.put(player.getUUID(), batch);
                           response.putUUID("BatchToken", batch.token());
                           if (deferredEdit || Set.of("freeRamp", "reverseTraffic").contains(t.getString("Op"))) {
                              previewLaneMesh(response, store, changex);
                           }

                           if (t.getString("Op").equals("freeRamp")) {
                              response.putBoolean("FreeRamp", true);
                              response.put("FreeRampDraft", t.getCompound("FreeRampDraft").copy());
                              response.put("FreeRampWarnings", t.getList("FreeRampWarnings", 8).copy());
                              ListTag removed = new ListTag();

                              for (RoadGraph.Segment old : changex.before()) {
                                 CompoundTag row = new CompoundTag();
                                 row.putUUID("Id", old.edge().id());
                                 removed.add(row);
                              }

                              response.put("Removal", removed);
                           }

                           if ((
                                 !classicRules && !Set.of("slip", "restoreSlip", "drawnAccess").contains(t.getString("Op"))
                                    || !response.contains("LanePreviewRoads")
                              )
                              && (
                                 classicRules
                                    || Set.of(
                                          "railWire",
                                          "gantry",
                                          "paint",
                                          "dividerPaint",
                                          "handle",
                                          "node",
                                          "nodeBatch",
                                          "move",
                                          "profile",
                                          "structure",
                                          "taper",
                                          "signal",
                                          "inlineToll",
                                          "refitToll",
                                          "roundabout",
                                          "slip",
                                          "restoreSlip",
                                          "drawnAccess",
                                          "interchange",
                                          "freeRamp",
                                          "reverseTraffic"
                                       )
                                       .contains(t.getString("Op"))
                              )) {
                              ListTag previews = new ListTag();

                              for (SpatialRoads.Geometry g : geometry) {
                                 previews.add(GraphStorage.writeSegment(g.presented()));
                              }

                              response.put("PreviewSegments", previews);
                           }

                           if (t.getString("Op").equals("taper")) {
                              response.putDouble("TaperLength", LaneMergeEdit.addedLength(changex));
                           }

                           response.putString("Text", "影响 " + changex.before().size() + " 个已有路段，提交 " + changex.after().size() + " 个路段");
                           if (fixtures) {
                              response.putString("Text", t.getString("Op").equals("streetLight") ? "路灯预览已就绪 · 确认后同步灯具与光源" : "设施预览已就绪 · 确认后更新位置与文字");
                           }

                           if (t.getString("Op").equals("railWire")) {
                              response.putString("Text", t.getBoolean("Wire") ? "添加接触网预览" : "移除接触网预览");
                           }

                           if (t.getString("Op").equals("delete")) {
                              ListTag ids = new ListTag();

                              for (RoadGraph.Segment s : changex.before()) {
                                 CompoundTag row = new CompoundTag();
                                 row.putUUID("Id", s.edge().id());
                                 ids.add(row);
                              }

                              response.put("Removal", ids);
                              response.putString("Text", "拆除预览 · " + ids.size() + " 段（含依赖）");
                           }

                           if (Set.of("move", "node", "nodeBatch").contains(t.getString("Op"))
                              && changex.after().stream().anyMatch(sx -> sx.start().socket() != null || sx.end().socket() != null)) {
                              response.putBoolean("MovedSockets", true);
                              previewLaneMesh(response, store, changex);
                              response.putString("Text", "平移预览 · 匝道接头局部调整");
                           }
                        } else if (t.getString("Op").equals("freeRamp")) {
                           store.jobs.enqueuePreparedFreeRamp(player, store, changex, geometry, t, response);
                           previewLaneMesh(response, store, changex);
                           ListTag previews = new ListTag();

                           for (SpatialRoads.Geometry g : geometry) {
                              previews.add(GraphStorage.writeSegment(g.presented()));
                           }

                           response.put("PreviewSegments", previews);
                           ListTag removed = new ListTag();

                           for (RoadGraph.Segment old : changex.before()) {
                              CompoundTag row = new CompoundTag();
                              row.putUUID("Id", old.edge().id());
                              removed.add(row);
                           }

                           response.put("Removal", removed);
                        } else {
                           store.jobs.enqueueEdit(player, store, proposed, t, response);
                        }
                     }
                  }
                  break;
               case "batchCommit":
                  EditorServer.Batch batch = batches.get(player.getUUID());
                  if (batch != null && batch.level() == level && batch.token().equals(t.getUUID("Token"))) {
                     batches.remove(player.getUUID());
                     if (batch.operation().equals("copy")) {
                        NewRampPolicy.requireCopy(batch.change().after());
                     }

                     EditHistory.Change reviewed=recheck(player, store, batch.change(), batch.after(), batch.terrainSnapshot());
                     applyChange(player, store, batch.revision(), reviewed, batch.after());
                     store.history.record(player.getUUID(), reviewed);
                     checkpoint(player, reviewed);
                     response.putBoolean("BatchDone", true);
                     response.putString("Text", "变更已保存");
                     break;
                  }

                  throw new IllegalArgumentException("操作预览已被替换或取消，请重新预览");
               case "railPrepare":
                  plans.remove(player.getUUID());
                  batches.remove(player.getUUID());
                  ArrayList<RailSelection.Pair> pairs = new ArrayList<>();
                  long[] data = t.getLongArray("TrackPairs");
                  if (data.length == 0) {
                     data = new long[]{t.getLong("From"), t.getLong("To")};
                  }

                  if (data.length % 2 == 0 && data.length <= 16) {
                     int[] axes = t.getIntArray("CreateAxes");
                     if (axes.length != 0 && axes.length != data.length / 2) {
                        throw new IllegalArgumentException("轨道方向数量有误");
                     }

                     for (int i = 0; i < data.length; i += 2) {
                        BlockPos from = BlockPos.of(data[i]);
                        BlockPos to = BlockPos.of(data[i + 1]);
                        if (player.distanceToSqr(from.getCenter()) > 4194304.0 || player.distanceToSqr(to.getCenter()) > 4194304.0) {
                           throw new IllegalArgumentException("铁路选择超出编辑范围");
                        }

                        pairs.add(new RailSelection.Pair(from, to, axes.length == 0 ? 0 : axes[i / 2]));
                     }

                     EditorServer.RailDraft draft = new EditorServer.RailDraft(
                        UUID.randomUUID(), List.copyOf(pairs), GraphStorage.fittings(t.getCompound("Fittings")), t.getDouble("BedWidth")
                     );
                     rails.put(player.getUUID(), draft);
                     double height = t.getDouble("Clearance");
                     readRail(
                        player,
                        draft,
                        response,
                        beds -> {
                           ArrayList<RoadGraph.Segment> segments = new ArrayList<>();
                           ListTag preview = new ListTag();

                           for (RailBeds.Bed bed : beds) {
                              RoadGraph.RailPath path = bed.path();
                              List<Point3> points = path.points();
                              RoadGraph.Node a = new RoadGraph.Node(UUID.randomUUID(), points.get(0));
                              RoadGraph.Node bx = new RoadGraph.Node(UUID.randomUUID(), points.get(points.size() - 1));
                              boolean embankment = t.getBoolean("Embankment");
                              RoadGraph.Structure structure = t.contains("Structure")
                                 ? RoadGraph.Structure.valueOf(t.getString("Structure"))
                                 : RoadGraph.Structure.AUTO;
                              if (embankment && structure != RoadGraph.Structure.AUTO && structure != RoadGraph.Structure.GROUND) {
                                 throw new IllegalArgumentException("梯形路堤需要地面结构");
                              }

                              CrossSection profile = RailBeds.profile(bed.width(), embankment);
                              Point3 out = RailSelection.curveHandle(level, draft.pairs(), path, true);
                              Point3 in = RailSelection.curveHandle(level, draft.pairs(), path, false);
                              RoadGraph.Edge edgex = new RoadGraph.Edge(
                                 UUID.randomUUID(),
                                 player.getUUID(),
                                 a.id(),
                                 bx.id(),
                                 out,
                                 in,
                                 profile,
                                 height,
                                 embankment ? RoadGraph.Structure.GROUND : structure,
                                 path,
                                 embankment ? BoundaryMesh.Policy.EMBANKMENT : GraphStorage.policy(t.getCompound("LeftBoundary")),
                                 embankment ? BoundaryMesh.Policy.EMBANKMENT : GraphStorage.policy(t.getCompound("RightBoundary")),
                                 !t.contains("TerrainWork") || t.getBoolean("TerrainWork")
                              );
                              segments.add(new RoadGraph.Segment(a, bx, edgex));
                           }

                           UUID id = UUID.randomUUID();
                           EditHistory.Change base = planStructures(level, store, new EditHistory.Change(id, List.of(), segments));
                           List<SpatialRoads.Geometry> geometry = validateChange(player, store, base);

                           for (RoadGraph.Segment sx : base.after()) {
                              preview.add(GraphStorage.writeSegment(sx));
                           }

                           EditHistory.Change changex = TerrainEdits.prepare(player, store, base, geometry);
                           EditorServer.Candidate cx = new EditorServer.Candidate(
                              id,
                              level,
                              store.graph.revision(),
                              geometry.get(0),
                              changex,
                              geometry,
                              ContinuousCollision.snapshot(level, geometry),
                              segments.get(0).end(),
                              List.of()
                           );
                           TerrainEdits.preview(response, cx.change().deltas(), 0);
                           plans.put(player.getUUID(), cx);
                           response.putUUID("Token", cx.token());
                           response.put("RailPreviews", preview);
                           response.putString("Text", draft.pairs().size() + " 股实轨 · " + beds.size() + " 座路基");
                        }
                     );
                     return;
                  }

                  throw new IllegalArgumentException("请选择 1–8 对轨道端点");
               case "prepare":
                  rails.remove(player.getUUID());
                  RailSelection.cancel(player.getUUID());
                  plans.remove(player.getUUID());
                  batches.remove(player.getUUID());
                  CrossSection selectedProfile = inputProfile(t);
                  if (store.jobs.reuseDraft(player, store, t, response)) {
                     break;
                  }

                  RoadCurve curve = new RoadCurve(point(player, t, "Start"), point(player, t, "Out"), point(player, t, "In"), point(player, t, "End"));
                  RoadGraph.Node a = RoadAccess.endpoint(store, curve.start(), selectedProfile);
                  RoadGraph.Node b = RoadAccess.endpoint(store, curve.end(), selectedProfile);
                  if (t.hasUUID("From")) {
                     RoadGraph.Node known = store.graph.node(t.getUUID("From"));
                     if (known == null || !known.position().equals(a.position())) {
                        throw new IllegalArgumentException("吸附节点已变化");
                     }

                     a = known;
                  }

                  if (t.hasUUID("To")) {
                     RoadGraph.Node known = store.graph.node(t.getUUID("To"));
                     if (known == null || !known.position().equals(b.position())) {
                        throw new IllegalArgumentException("吸附终点已变化");
                     }

                     b = known;
                  }

                  RoadGraph.Edge edge = new RoadGraph.Edge(
                     UUID.randomUUID(),
                     player.getUUID(),
                     a.id(),
                     b.id(),
                     curve.out(),
                     curve.in(),
                     selectedProfile,
                     t.getDouble("Clearance"),
                     RoadGraph.Structure.valueOf(t.getString("Structure")),
                     RoadGraph.RailPath.NONE,
                     GraphStorage.policy(t.getCompound("LeftBoundary")),
                     GraphStorage.policy(t.getCompound("RightBoundary")),
                     !t.contains("TerrainWork") || t.getBoolean("TerrainWork")
                  );
                  RoadGraph.Segment authored = new RoadGraph.Segment(a, b, edge);
                  if (edge.profile().roadClass() == CrossSection.RoadClass.RAMP) {
                     prepareRoute(player, store, rampRoute(player, store, authored, t), t, response);
                  } else if (t.contains("Toll")) {
                     prepareRoute(player, store, TollStation.plan(authored, GraphStorage.toll(t.getCompound("Toll"))), t, response);
                  } else {
                     if (t.contains("ParallelRoad")
                        || t.contains("ArcThrough")
                        || t.contains("Via")
                        || (edge.structure() == RoadGraph.Structure.ELEVATED || edge.structure().tunnel())
                           && !edge.profile().bridge().equals(BridgeDesign.Settings.DEFAULT)) {
                        List<RoadGraph.Segment> fitted = BridgeDesign.prepare(pathSegments(player, authored, t));
                        if ((!t.hasUUID("From") || !(fitted.get(0).start().position().distance(a.position()) > 0.001))
                           && (!t.hasUUID("To") || !(fitted.get(fitted.size() - 1).end().position().distance(b.position()) > 0.001))) {
                           prepareRoute(player, store, fitted, t, response);
                           break;
                        }

                        throw new IllegalArgumentException("接坡延长会移动已吸附端点，请改为仅延长自由端");
                     }

                     prepareRoad(player, store, authored, t, response);
                  }
                  break;
               case "commit":
                  EditorServer.Candidate candidate = takeCandidate(player, t.getUUID("Token"));
                  SpatialRoads.Geometry geometry = candidate.geometry();
                  if (!geometry.segment().edge().rail().sources().isEmpty()) {
                     EditorServer.RailDraft selection = rails.get(player.getUUID());
                     if (selection == null) {
                        throw new IllegalArgumentException("请重新选轨");
                     }

                     readRail(
                        player,
                        selection,
                        response,
                        beds -> {
                           List<RailBeds.Bed> prepared = candidate.after()
                              .stream()
                              .filter(gx -> !gx.segment().edge().rail().sources().isEmpty())
                              .map(gx -> new RailBeds.Bed(gx.segment().edge().rail(), gx.segment().edge().profile().width()))
                              .toList();
                           if (!beds.equals(prepared)) {
                              throw new IllegalArgumentException("轨道在预览后发生变化");
                           } else {
                              finish(player, candidate, store, response);
                              rails.remove(player.getUUID());
                           }
                        }
                     );
                     return;
                  }

                  finish(player, candidate, store, response);
                  break;
               case "undo":
               case "redo":
                  store.zones.checkIdle(player);
                  store.parking.checkIdle(player);
                  boolean undo = t.getString("Action").equals("undo");
                  if (!store.jobs.historyBusy(player, store, undo, response) && (!undo || !store.jobs.undoUnfinished(player, store, response))) {
                     EditHistory.Change change = store.history.pending(player.getUUID(), undo);
                     try (var policy = ForceBuild.scope(change.forced())) {
                        if (store.metro.history(player, store, change.id(), undo, t.getLong("Request"))) {
                           return;
                        }

                        if (store.zones.history(player, change.id(), undo, t.getLong("Request"))) {
                           return;
                        }

                        if (store.parking.history(player, change.id(), undo, t.getLong("Request"))) {
                           return;
                        }

                        if (change.decoration() != null) {
                           SurfaceDecorations.replay(player, store, change, undo);
                           response.putString("Text", (undo ? "已撤销" : "已重做") + (change.decoration().custom() ? "自定义设施" : "贴面装饰"));
                        } else if (AreaPlanting.isBlockEdit(change)) {
                           if (VegetationRemoval.replay(player, change, undo, t.getLong("Request"))) return;
                           String label = ParkingArea.checkHistory(level, change, undo);
                           AreaPlanting.apply(player, store, change, label);
                           store.history.applied(player.getUUID(), undo);
                           store.parking.legacyApplied(change.id(), undo);
                           checkpoint(player, change);
                           response.putString("Text", (undo ? "已撤销" : "已重做") + label);
                        } else if (change.before().isEmpty() && change.after().isEmpty()) {
                           store.jobs.replay(player, store, change.id(), undo, response);
                        } else {
                           try {
                              applyRoadHistory(player, store, change, undo);
                              response.putString("Text", undo ? "已撤销" : "已重做");
                           } catch (BuildWorkload.NeedsChunks var19) {
                              store.jobs.awaitHistoryChunks(player, change, undo, t.getLong("Request"), var19.chunk);
                              response.putString("Text", undo ? "正在载入撤销所需区块" : "正在载入重做所需区块");
                           }
                        }
                     }
                  }
                  break;
               case "terrainPage":
                  EditorServer.Candidate c = plans.get(player.getUUID());
                  EditorServer.Batch currentBatch = batches.get(player.getUUID());
                  UUID token = t.getUUID("Token");
                  EditHistory.Change change = c != null && c.token().equals(token) ? c.change() : (currentBatch != null && currentBatch.token().equals(token) ? currentBatch.change() : null);
                  if (change == null) {
                     throw new IllegalArgumentException("方块差量预览已失效");
                  }

                  TerrainEdits.preview(response, change.deltas(), t.getInt("Page"));
                  response.putBoolean("PageOnly", true);
                  break;
               case "cancel":
                  if (t.hasUUID("NodeDraft")) {
                     store.jobs.discardNodePreview(player, store, t.getUUID("NodeDraft"));
                  }

                  if (t.hasUUID("FreeRampDraftId")) {
                     store.jobs.discardFreeRampPreview(player, store, t.getUUID("FreeRampDraftId"));
                  }

                  store.metro.cancel(player);
                  store.jobs.dropInspection(player);
                  plans.remove(player.getUUID());
                  batches.remove(player.getUUID());
                  rails.remove(player.getUUID());
                  RailSelection.cancel(player.getUUID());
                  return;
               default:
                  throw new IllegalArgumentException("未知的编辑操作");
            }
         } catch (IllegalStateException | IllegalArgumentException var22) {
            response.putBoolean("Error", true);
            if (var22 instanceof LaneExitCrossing.Conflict conflict) {
               response.put("ConflictAt", GraphStorage.point(conflict.at));
            }

            if (var22 instanceof RoadEnvelope.Conflict conflict) {
               response.put("ConflictAt", GraphStorage.point(conflict.at));
               response.putBoolean("SurfaceConflict", true);
            }

            response.putString("Text", Objects.toString(var22.getMessage(), "操作无效"));
            if (var22 instanceof MetroSurvey.Conflict conflict) {
               conflict.write(response);
            }
         }

         LatestPreviewWork.check();
         EditorNetwork.tell(player, response);
      }
   }

   private static EditHistory.Change preparePreviewTerrain(
      ServerPlayer player, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> geometry
   ) {
      TerrainEdits.Preparation planning = new TerrainEdits.Preparation(player, store, change, geometry, pos -> TerrainEdits.State.at(player.serverLevel(), pos));

      do {
         LatestPreviewWork.check();
      } while (!planning.advance());

      return planning.result();
   }

   static EditorServer.Candidate takeCandidate(ServerPlayer p, UUID token) {
      EditorServer.Candidate c = plans.get(p.getUUID());
      if (c != null && c.level() == p.serverLevel() && c.token().equals(token)) {
         plans.remove(p.getUUID());
         return c;
      } else {
         throw new IllegalArgumentException("预览已被替换或取消，请重新确认");
      }
   }

   static void prepareRoad(ServerPlayer p, GraphStorage store, RoadGraph.Segment road, CompoundTag input, CompoundTag reply) {
      ServerLevel level = p.serverLevel();
      BuildWorkload load = store.workload;
      String reason = "地形勘测量超过本刻预算";
      if (!load.queueBeforeMesh(level, road)) {
         try {
            long start = System.nanoTime();
            SpatialRoads.Geometry geometry = SpatialRoads.Geometry.of(road);
            if (!load.missing(level, geometry)) {
               EditorServer.Candidate c = candidate(
                  p, store, geometry, pick(store, input, "StartPick"), pick(store, input, "EndPick"), input.getBoolean("OneSideContact")
               );
               load.planned(geometry, System.nanoTime() - start);
               List<TerrainEdits.Delta> edits = c.change().deltas();
               if (!load.queueWrites(level, edits.size())) {
                  TerrainEdits.preview(reply, edits, 0);
                  plans.put(p.getUUID(), c);
                  reply.putUUID("Token", c.token());
                  previewSupports(reply, c.after());
                  previewJunctions(reply, c.junctions());
                  reply.putString("Text", c.junctions().isEmpty() ? "预览已就绪" : "平交预览 · " + c.junctions().size() + " 个路口");
                  previewSockets(reply, c.change().after(), road.start().id(), road.end().id());
                  previewLaneMesh(reply, store, c.change());
                  return;
               }

               reason = "需分批写入地形方块";
            } else {
               reason = "需要载入沿线区块";
            }
         } catch (TerrainEdits.BudgetExceeded | BuildWorkload.NeedsChunks | Footprint.BudgetExceeded var13) {
            reason = var13 instanceof BuildWorkload.NeedsChunks ? "需要载入沿线区块" : "地形修改需要分段规划";
         }
      }

      reply.putString("QueueReason", reason);
      store.jobs.enqueueDraft(p, store, List.of(road), input, reply);
   }

   static EditHistory.Change planStructures(ServerLevel level, GraphStorage store, EditHistory.Change change) {
      return planStructures(level, store, change, Map.of());
   }

   static EditHistory.Change planStructures(ServerLevel level, GraphStorage store, EditHistory.Change change, Map<Long, List<RoadEnvelope.Deck>> reserved) {
      return planStructures(level, store, change, reserved, p0 -> RoadCollisionBlocks.terrain(level, p0));
   }

   static EditHistory.Change planStructures(
      ServerLevel level, GraphStorage store, EditHistory.Change change, Map<Long, List<RoadEnvelope.Deck>> reserved, Function<BlockPos, BlockState> blocks
   ) {
      return planStructures(level, store, change, reserved, blocks, List.of());
   }

   static EditHistory.Change planStructures(
      ServerLevel level,
      GraphStorage store,
      EditHistory.Change change,
      Map<Long, List<RoadEnvelope.Deck>> reserved,
      Function<BlockPos, BlockState> blocks,
      Collection<RoadGraph.Segment> lightingRoute
   ) {
      return planStructures(level, store, change, reserved, blocks, lightingRoute, List.of());
   }

   static EditHistory.Change planStructures(
      ServerLevel level,
      GraphStorage store,
      EditHistory.Change change,
      Map<Long, List<RoadEnvelope.Deck>> reserved,
      Function<BlockPos, BlockState> blocks,
      Collection<RoadGraph.Segment> lightingRoute,
      Collection<RoadGraph.Segment> pendingRemoval
   ) {
      LatestPreviewWork.check();
      change = transferDependencies(store, change);
      EditHistory.Change excavated = ExcavationSurvey.plan(level, store, change);
      LatestPreviewWork.check();
      EditHistory.Change supported = BridgeFoundations.plan(level, store, excavated, reserved, blocks, lightingRoute);
      LatestPreviewWork.check();
      EditHistory.Change crossings = CyclePassagePlanner.plan(store, RailCrossingPlanner.plan(level, store, supported), lightingRoute, pendingRemoval);
      LatestPreviewWork.check();
      EditHistory.Change lit = StreetLighting.plan(level, store, crossings, reserved, blocks, lightingRoute);
      return PierPriority.plan(level, store, lit, reserved, blocks);
   }

   static EditHistory.Change transferDependencies(GraphStorage store, EditHistory.Change change) {
      ArrayList<RoadGraph.Segment> changed = new ArrayList<>(change.before());
      changed.addAll(change.after());
      Set<UUID> hosts = store.spatial.transferDependents(changed);
      if (hosts.isEmpty()) {
         return change;
      } else {
         LinkedHashMap<UUID, RoadGraph.Segment> before = new LinkedHashMap<>();
         LinkedHashMap<UUID, RoadGraph.Segment> after = new LinkedHashMap<>();

         for (RoadGraph.Segment road : change.before()) {
            before.put(road.edge().id(), road);
         }

         for (RoadGraph.Segment road : change.after()) {
            after.put(road.edge().id(), road);
         }

         for (UUID id : hosts) {
            if (!before.containsKey(id)) {
               RoadGraph.Segment host = store.graph.segment(id);
               if (host != null) {
                  before.put(id, host);
                  after.putIfAbsent(id, host);
               }
            }
         }

         if (before.size() == change.before().size()) {
            return change;
         } else if (before.size() <= 1024 && after.size() <= 1024) {
            return new EditHistory.Change(
               change.id(), List.copyOf(before.values()), List.copyOf(after.values()), change.previous(), change.next(), change.shared()
            );
         } else {
            throw new IllegalArgumentException("内侧匝道与相连主路超过一次修改预算，请分段修改");
         }
      }
   }

   static CrossSection inputProfile(CompoundTag tag) {
      CrossSection profile = rampSection(tag, GraphStorage.readProfile(tag));
      if (profile.roadClass() == CrossSection.RoadClass.TURN_LANE) {
         throw new IllegalArgumentException("请选择普通道路或高速道路断面");
      } else {
         for (CrossSection.Band band : profile.bands()) {
            if (!band.material().equals("splineroads:road/asphalt")) {
               ResourceLocation key = ResourceLocation.tryParse(band.material());
               if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) {
                  throw new IllegalArgumentException("目标世界缺少横截面材质：" + band.material());
               }
            }
         }

         return profile;
      }
   }

   static CrossSection rampSection(CompoundTag input, CrossSection requested) {
      if (requested.roadClass() != CrossSection.RoadClass.RAMP
         && !input.contains("RampExit")
         && !input.contains("RampEntry")
         && !input.contains("RampConnection")) {
         return requested;
      } else {
         if (input.getString("Action").equals("prepare") || input.getString("Op").equals("new")) {
            NewRampPolicy.require(requested);
         }

         RampOptions options = rampOptions(input);
         CrossSection selected = options.section(requested);
         if (!options.allowsCustomSection()) {
            if (!selected.equals(requested)) {
               input.remove("RampPlanCurves");
               input.remove("RampGeneratedVia");
            }

            for (String key : List.of(
               "Profile",
               "ProfileVersion",
               "RoadName",
               "RoadClass",
               "SpeedLimit",
               "BridgeDesign",
               "WalkLamps",
               "LampSide",
               "LampSpacing",
               "MedianConversion",
               "Bands",
               "DashedCenter",
               "Markings"
            )) {
               input.remove(key);
            }

            GraphStorage.writeProfile(input, selected);
         }

         return selected;
      }
   }

   static void normalizeRampSectionRequest(CompoundTag input) {
      if (input != null && input.contains("Bands")) {
         rampSection(input, GraphStorage.readProfile(input));
      }
   }

   static void requireRampSection(List<RoadGraph.Segment> roads, CompoundTag input) {
      if (!rampOptions(input).allowsCustomSection()) {
         for (RoadGraph.Segment road : roads) {
            if (road.edge().profile().roadClass() == CrossSection.RoadClass.RAMP && !road.edge().profile().equals(RampOptions.standardSection())) {
               throw new IllegalArgumentException("当前汇出和汇入方式固定使用单车道无应急带匝道，请重新预览");
            }
         }
      }
   }

   static CrossSection editedSection(RoadGraph.Edge installed, CrossSection requested) {
      RampOptions options = installed.rampOptions();
      return options != null && !options.allowsCustomSection() ? installed.profile() : requested.withRoadName(installed.profile().roadName());
   }

   static List<RoadGraph.Segment> pathSegments(ServerPlayer p, RoadGraph.Segment road, CompoundTag input) {
      Point3 a = road.start().position();
      Point3 b = road.end().position();
      if (input.hasUUID("ParallelRoad")) {
         GraphStorage store = GraphStorage.in(p.serverLevel());
         List<RoadGraph.Segment> reference = ParallelRoadGeometry.alignment(
            store.graph.edges().stream().map(e -> store.graph.segment(e.id())).toList(), input.getUUID("ParallelRoad")
         );
         HashMap<UUID, Long> versions = new HashMap<>();

         for (Tag value : input.getList("ParallelReferences", 10)) {
            CompoundTag row = (CompoundTag)value;
            versions.put(row.getUUID("Id"), row.getLong("Version"));
         }

         if (versions.size() != reference.size()) {
            throw new IllegalArgumentException("平行参考道路已变化，请重新选择");
         } else {
            for (RoadGraph.Segment segment : reference) {
               if (!versions.containsKey(segment.edge().id()) || versions.get(segment.edge().id()) != store.graph.versionOf(segment.edge().id())) {
                  throw new IllegalArgumentException("平行参考道路已变化，请重新选择");
               }
            }

            double distance = input.getDouble("ParallelDistance");
            int side = input.getInt("ParallelSide");
            if (!Double.isFinite(distance) || distance < 0.0 || Math.abs(side) != 1) {
               throw new IllegalArgumentException("平行距离参数无效");
            } else if (input.contains("ParallelFrom") != input.contains("ParallelTo")) {
               throw new IllegalArgumentException("平行起终点参数不完整");
            } else {
               List<RoadCurve> curves = input.contains("ParallelFrom")
                  ? ParallelRoadGeometry.curves(
                     ParallelRoadGeometry.sources(reference),
                     new ParallelRoadGeometry.Range(
                        input.getDouble("ParallelFrom"), input.getDouble("ParallelTo"), distance * side, input.getDouble("ParallelY")
                     )
                  )
                  : ParallelRoadGeometry.curves(reference, distance, side, input.getDouble("ParallelY"));

               for (RoadCurve curve : curves) {
                  for (Point3 point : List.of(curve.start(), curve.out(), curve.in(), curve.end())) {
                     checkPoint(p, point);
                  }
               }

               if (!(curves.get(0).start().distance(a) > 0.02) && !(curves.get(curves.size() - 1).end().distance(b) > 0.02)) {
                  return CircularRoute.segments(road, curves);
               } else {
                  throw new IllegalArgumentException("平行预览端点已变化，请重新放置");
               }
            }
         }
      } else if (input.contains("ArcThrough")) {
         return CircularRoute.segments(road, CircularRoute.through(a, point(p, input, "ArcThrough"), b));
      } else if (!input.contains("Via")) {
         return List.of(road);
      } else if (input.get("Via") instanceof ListTag points && points.size() <= 254 && (points.isEmpty() || points.getElementType() == 10)) {
         ArrayList<Point3> through = new ArrayList<>();

         for (int i = 0; i < points.size(); i++) {
            CompoundTag tag = points.getCompound(i);
            Point3 location = GraphStorage.point(tag);
            checkPoint(p, location);
            through.add(location);
         }

         return CircularRoute.segments(road, ThroughRoute.curves(a, through, b));
      } else {
         throw new IllegalArgumentException("曲线经过点数据无效");
      }
   }

   static List<RoadGraph.Segment> rampRoute(ServerPlayer p, GraphStorage store, RoadGraph.Segment road, CompoundTag input) {
      NewRampPolicy.require(road.edge().profile());
      CrossSection section = rampSection(input, road.edge().profile());
      if (!section.equals(road.edge().profile())) {
         road = new RoadGraph.Segment(road.start(), road.end(), road.edge().withProfile(section));
      }

      LaneJunctions.Choice a = pick(store, input, "StartPick");
      LaneJunctions.Choice b = pick(store, input, "EndPick");
      NewRampPolicy.requirePicks(store.graph, a, b);
      if ((a != null || b != null)
         && (input.getBoolean("FreeRampPort") || a != null && b != null)
         && (a == null || a.side() == 0)
         && (b == null || b.side() == 0)) {
         LaneJunctions.Target from = a == null ? null : LaneJunctions.find(road.start(), List.of(store.graph.segment(a.road())), a);
         LaneJunctions.Target to = b == null ? null : LaneJunctions.find(road.end(), List.of(store.graph.segment(b.road())), b);
         RampOptions options = rampOptions(input);
         options.validate(from, to);
         road = new RoadGraph.Segment(road.start(), road.end(), road.edge().withRampOptions(options));
         road = RampSections.moveEndpoints(road, from, to, options);
         ServerLevel level = p.serverLevel();
         LinkedHashSet<Long> chunks = new LinkedHashSet<>();
         HashMap<Long, Integer> groundCache = new HashMap<>();
         boolean[] waitingForGround = new boolean[]{false};
         ArrayList<Point3> via = new ArrayList<>();
         ListTag points = input.getList("Via", 10);
         if (points.size() > 254) {
            throw new IllegalArgumentException("匝道经过点过多");
         } else {
            for (Tag item : points) {
               Point3 at = GraphStorage.point((CompoundTag)item);
               checkPoint(p, at);
               via.add(at);
            }

            LinkedHashMap<UUID, RoadGraph.Segment> rampHosts = new LinkedHashMap<>();

            for (LaneJunctions.Target target : new LaneJunctions.Target[]{from, to}) {
               if (target != null) {
                  for (UUID id : store.spatial.authoredRoad(target.host().edge().id())) {
                     RoadGraph.Segment host = store.graph.segment(id);
                     if (host != null) {
                        rampHosts.put(id, host);
                     }
                  }
               }
            }

            Map<UUID, List<RoadEnvelope.Deck>> hostFittings = rampHostFittings(rampHosts.values(), store.spatial);
            RampGround hostGround = new RampGround(rampHosts.values().stream().flatMap(host -> store.spatial.get(host.edge().id()).decks().stream()).toList());
            RoadGraph.Edge surveyedEdge = road.edge();
            RampRouting.ClearanceSurvey survey = (pointx, r, base) -> {
               ArrayList<RampRouting.Obstacle> obstacles = new ArrayList<>();

               for (SpatialRoads.Geometry g : store.spatial.query(pointx.x() - r, pointx.z() - r, pointx.x() + r, pointx.z() + r)) {
                  UUID alignment = g.segment().edge().alignment();
                  rampObstacles(obstacles, g.decks(), pointx, r, surveyedEdge.clearance(), alignment, "道路");
                  rampObstacles(obstacles, hostFittings.getOrDefault(g.segment().edge().id(), g.fittings()), pointx, r, surveyedEdge.clearance(), null, "道路设施");
               }

               double terrain = Double.NEGATIVE_INFINITY;
               RampGround.Sample localGround = hostGround.at(pointx, r, base);

               for (int x = (int)Math.floor(pointx.x() - r); x <= Math.floor(pointx.x() + r); x++) {
                  for (int z = (int)Math.floor(pointx.z() - r); z <= Math.floor(pointx.z() + r); z++) {
                     long chunk = ChunkPos.asLong(x >> 4, z >> 4);
                     chunks.add(chunk);
                     long key = ChunkPos.asLong(x, z);
                     Integer ground = groundCache.get(key);
                     if (ground == null) {
                        if (!level.hasChunk(x >> 4, z >> 4)) {
                           waitingForGround[0] = true;
                           ground = Integer.MIN_VALUE;
                        } else {
                           ground = rampGround(level, x, z);
                        }

                        groundCache.put(key, ground);
                     }

                     if (ground != Integer.MIN_VALUE) {
                        terrain = Math.max(terrain, localGround.floor(x, z, ground.intValue()));
                     }
                  }
               }

               boolean excavatable = surveyedEdge.structure() == RoadGraph.Structure.AUTO || surveyedEdge.structure().excavated();
               return new RampRouting.Clearance(
                  level.getMinBuildHeight() + 0.35 + 0.01,
                  level.getMaxBuildHeight() - surveyedEdge.clearance() - 0.01,
                  terrain,
                  excavatable,
                  List.copyOf(obstacles)
               );
            };
            List<RoadCurve> edited = rampPlan(p, input);
            RampRouting.Routed routed = edited.isEmpty()
               ? RampRouting.fitClearance(road, from, to, via, options, survey, rampHosts.values())
               : RampRouting.fitEditedClearance(road, from, to, via, edited, options, survey, rampHosts.values());
            List<RoadGraph.Segment> fitted = routed.segments();
            ListTag generated = new ListTag();

            for (Point3 point : routed.generatedVia()) {
               generated.add(GraphStorage.point(point));
            }

            input.put("RampGeneratedVia", generated);
            input.remove("RampDraft");
            input.remove("SurveyChunks");
            if (waitingForGround[0]) {
               input.put("RampDraft", GraphStorage.writeSegment(road));
               input.putLongArray("SurveyChunks", chunks.stream().mapToLong(Long::longValue).toArray());
            }

            return fitted;
         }
      } else {
         throw new IllegalArgumentException("请选择机动车道；延伸匝道至少一端须有车道接点");
      }
   }

   static Map<UUID, List<RoadEnvelope.Deck>> rampHostFittings(Collection<RoadGraph.Segment> hosts, SpatialRoads spatial) {
      HashMap<UUID, List<RoadEnvelope.Deck>> result = new HashMap<>();

      for (RoadGraph.Segment road : hosts) {
         SpatialRoads.Geometry host = spatial.get(road.edge().id());
         if (host != null) {
            HashSet<RoadFixtures.Part> lamps = new HashSet<>();

            for (StreetLights.Site site : host.segment().edge().streetLights()) {
               lamps.addAll(site.parts());
            }

            if (!lamps.isEmpty()) {
               HashSet<RoadEnvelope.Deck> removable = new HashSet<>();

               for (RoadFixtures.Part part : lamps) {
                  removable.addAll(part.collision());
               }

               result.put(road.edge().id(), host.fittings().stream().filter(face -> !removable.contains(face)).toList());
            }
         }
      }

      return Map.copyOf(result);
   }

   private static List<RoadCurve> rampPlan(ServerPlayer player, CompoundTag input) {
      if (!input.contains("RampPlanCurves")) {
         return List.of();
      } else if (input.get("RampPlanCurves") instanceof ListTag values && !values.isEmpty() && values.size() <= 1024 && values.getElementType() == 10) {
         ArrayList<RoadCurve> result = new ArrayList<>();

         for (Tag item : values) {
            CompoundTag value = (CompoundTag)item;

            for (String key : List.of("Start", "Out", "In", "End")) {
               if (!value.contains(key, 10)) {
                  throw new IllegalArgumentException("匝道编辑曲线缺少端点或切线");
               }
            }

            result.add(new RoadCurve(point(player, value, "Start"), point(player, value, "Out"), point(player, value, "In"), point(player, value, "End")));
         }

         return List.copyOf(result);
      } else {
         throw new IllegalArgumentException("匝道编辑曲线数据无效");
      }
   }

   private static int rampGround(ServerLevel level, int x, int z) {
      Types map = Types.MOTION_BLOCKING_NO_LEAVES;
      int top = level.getHeight(map, x, z);

      for (MutableBlockPos pos = new MutableBlockPos(); top > level.getMinBuildHeight(); top--) {
         BlockState state = level.getBlockState(pos.set(x, top - 1, z));
         if (!RoadCollisionBlocks.isDeck(state) && map.isOpaque().test(state)) {
            break;
         }
      }

      return top;
   }

   private static void rampObstacles(
      List<RampRouting.Obstacle> out, List<RoadEnvelope.Deck> faces, Point3 p, double radius, double clearance, UUID pavement, String label
   ) {
      for (RoadEnvelope.Deck deck : faces) {
         double[] h = deck.heights(p.x() - radius, p.z() - radius, p.x() + radius, p.z() + radius);
         if (h != null) {
            out.add(new RampRouting.Obstacle(h[0] - deck.thickness() - clearance - 0.25, h[1] + deck.clearance() + 0.35 + 0.25, pavement, label, deck));
         }
      }
   }

   static void prepareRoute(ServerPlayer p, GraphStorage store, List<RoadGraph.Segment> roads, CompoundTag input, CompoundTag reply) {
      normalizeRampSectionRequest(input);
      requireRampSection(roads, input);
      roads = store.spatial.continueMarkings(roads);
      LaneJunctions.Choice from = routePick(store, input, "StartPick");
      LaneJunctions.Choice to = routePick(store, input, "EndPick");
      roads = gradeLaneRoute(store, roads, from, to);
      store.spatial.checkContacts(roads, from, to);
      if (roads.get(0).edge().profile().roadClass() == CrossSection.RoadClass.RAMP) {
         previewRamp(reply, roads, input);
      }

      for (RoadGraph.Segment s : roads) {
         for (Point3 pt : List.of(s.start().position(), s.end().position(), s.edge().out(), s.edge().in())) {
            checkPoint(p, pt);
         }
      }

      ServerLevel level = p.serverLevel();
      BuildWorkload load = store.workload;
      if (!input.contains("RampDraft") && !input.getBoolean("ManualQueue") && !roads.stream().anyMatch(s -> load.queueBeforeMesh(level, s))) {
         try {
            List<SpatialRoads.Geometry> inputs = roads.stream().map(SpatialRoads.Geometry::of).toList();
            if (inputs.stream().anyMatch(g -> load.missing(level, g))) {
               reply.putString("QueueReason", "需要载入沿线区块");
               store.jobs.enqueueDraft(p, store, roads, input, reply);
               return;
            }

            GraphStorage local = roads.get(0).edge().profile().roadClass() == CrossSection.RoadClass.RAMP && !rampOptions(input).equals(RampOptions.DEFAULT)
               ? store.planningCopy()
               : store.planningArea(inputs);
            LinkedHashSet<UUID> touched = new LinkedHashSet<>();
            HashSet<UUID> newNodes = new HashSet<>();
            RoadGraph.Node last = roads.get(roads.size() - 1).end();

            for (SpatialRoads.Geometry g : inputs) {
               HashSet<UUID> ids = new HashSet<>();

               for (long key : g.chunks()) {
                  ids.addAll(local.spatial.in(key));
               }

               List<RoadGraph.Segment> neighbors = rampNeighborhood(
                  local, ids, g == inputs.get(0) ? from : null, g == inputs.get(inputs.size() - 1) ? to : null, rampOptions(input)
               );
               RoadJunctions.Layout layout = RoadJunctions.connect(
                  g.segment(),
                  neighbors,
                  g == inputs.get(0),
                  g == inputs.get(inputs.size() - 1),
                  from,
                  to,
                  input.getBoolean("OneSideContact"),
                  rampOptions(input),
                  roads
               );
               EditHistory.Change unit = new EditHistory.Change(UUID.randomUUID(), layout.before(), layout.after());
               authorize(p, local, unit);
               local.graph.replace(local.graph.revision(), unit.before(), unit.after(), p.getUUID(), administrator(p));

               for (RoadGraph.Segment old : unit.before()) {
                  touched.add(old.edge().id());
                  local.spatial.remove(old.edge().id());
               }

               for (RoadGraph.Segment s : unit.after()) {
                  touched.add(s.edge().id());
                  local.spatial.install(s);
               }

               for (RoadGraph.Node n : layout.junctions()) {
                  newNodes.add(n.id());
               }

               last = layout.end();
            }

            List<RoadGraph.Segment> before = touched.stream().map(store.graph::segment).filter(Objects::nonNull).toList();
            List<RoadGraph.Segment> after = touched.stream().map(local.graph::segment).filter(Objects::nonNull).toList();
            UUID token = UUID.randomUUID();
            EditHistory.Change base = planStructures(level, store, new EditHistory.Change(token, before, after));
            List<SpatialRoads.Geometry> geometry = validateChange(p, store, base);
            EditHistory.Change change = TerrainEdits.prepare(p, store, base, geometry);
            List<TerrainEdits.Delta> edits = change.deltas();
            if (load.queueWrites(level, edits.size())) {
               reply.putString("QueueReason", "需分批写入地形方块");
               store.jobs.enqueueDraft(p, store, roads, input, reply);
               return;
            }

            List<RoadJunctions.Hub> hubs = local.spatial.hubs().stream().filter(h -> newNodes.contains(h.node().id())).toList();
            EditorServer.Candidate accepted = new EditorServer.Candidate(
               token, level, store.graph.revision(), inputs.get(0), change, geometry, ContinuousCollision.snapshot(level, geometry), last, hubs
            );
            plans.put(p.getUUID(), accepted);
            reply.putUUID("Token", token);
            TerrainEdits.preview(reply, edits, 0);
            previewJunctions(reply, hubs);
            previewSupports(reply, geometry);
            reply.putString("Text", input.contains("Toll") ? "收费站预览已就绪" : (hubs.isEmpty() ? "预览已就绪 · 1 条道路" : "平交预览 · " + hubs.size() + " 个路口"));
            previewSockets(reply, after, roads.get(0).start().id(), roads.get(roads.size() - 1).end().id());
            previewLaneMesh(reply, store, change);
         } catch (TerrainEdits.BudgetExceeded | BuildWorkload.NeedsChunks | Footprint.BudgetExceeded var23) {
            reply.putString("QueueReason", var23 instanceof BuildWorkload.NeedsChunks ? "需要载入沿线区块" : "地形修改需要分段规划");
            store.jobs.enqueueDraft(p, store, roads, input, reply);
         }
      } else {
         reply.putString("QueueReason", input.contains("RampDraft") ? "匝道需要勘测路线" : (input.getBoolean("ManualQueue") ? "已选后台施工" : "地形勘测量超过本刻预算"));
         store.jobs.enqueueDraft(p, store, roads, input, reply);
      }
   }

   static boolean rebuildsTurn(CompoundTag request) {
      return "turn".equals(request.getString("Op"))
         && request.contains("Turns", 9)
         && request.getList("Turns", 10).isEmpty()
         && !request.getBoolean("Auto")
         && !request.contains("OneSide");
   }

   static boolean surveysTurn(CompoundTag request) {
      return "slip".equals(request.getString("Op")) || rebuildsTurn(request) || request.getBoolean("SurveySavedTurn");
   }

   static SlipTurns.Ground slipTerrain(ServerLevel level, boolean leftTraffic) {
      return (x, z, y) -> {
         BlockPos point = BlockPos.containing(x, y, z);

         for (int i = 0; i <= 1; i++) {
            BlockPos p = point.below(i);
            if (!level.hasChunkAt(p)) {
               throw new BuildWorkload.NeedsChunks(p);
            }

            BlockState state = RoadCollisionBlocks.terrain(level, p);
            double highest = Double.NaN;

            for (AABB box : state.getCollisionShape(level, p).toAabbs()) {
               if (x - p.getX() >= box.minX
                  && x - p.getX() <= box.maxX
                  && z - p.getZ() >= box.minZ
                  && z - p.getZ() <= box.maxZ
                  && p.getY() + box.minY <= y + 1.0E-7) {
                  highest = Double.isNaN(highest) ? p.getY() + box.maxY : Math.max(highest, p.getY() + box.maxY);
               }
            }

            if (Double.isFinite(highest)) {
               return Math.min(highest, y);
            }
         }

         return Double.NaN;
      };
   }

   private static EditHistory.Change nodeChanges(ServerPlayer player, GraphStorage store, CompoundTag input) {
      List<NodeEditDraft.Edit> edits = NodeEditDraft.read(input.getList("NodeEdits", 10));
      ArrayList<RoadGraph.Segment> before = new ArrayList<>();
      ArrayList<RoadGraph.Segment> after = new ArrayList<>();
      HashSet<UUID> included = new HashSet<>();
      HashMap<UUID, Point3> positions = new HashMap<>();
      HashSet<UUID> moved = new HashSet<>();

      for (NodeEditDraft.Edit edit : edits) {
         RoadGraph.Segment road = store.graph.segment(edit.id());
         if (road != null && store.graph.versionOf(edit.id()) == edit.version()) {
            requireOwner(player, road);
            checkArea(player, store.spatial.get(edit.id()), road.edge().interchange() == null);

            for (Point3 p : List.of(edit.start(), edit.end(), edit.out(), edit.in())) {
               checkPoint(player, p);
            }

            RoadGraph.Edge e = road.edge();
            if (e.freeRamp() != null) {
               throw new IllegalArgumentException("请在自由匝道编辑中拖动途径点，已为此匝道保留完整草稿");
            }

            if (e.toll() == null && e.rail().sources().isEmpty()) {
               boolean endpoints = !edit.start().equals(road.start().position()) || !edit.end().equals(road.end().position());
               if (e.interchange() == null || !endpoints && e.profile().roadClass() == CrossSection.RoadClass.RAMP) {
                  RoadGraph.Segment next = NodeEditDraft.apply(road, edit);
                  included.add(edit.id());
                  before.add(road);
                  after.add(next);

                  for (RoadGraph.Node n : List.of(next.start(), next.end())) {
                     Point3 previous = positions.putIfAbsent(n.id(), n.position());
                     if (previous != null && !previous.equals(n.position())) {
                        throw new IllegalArgumentException("同一节点在批次中出现了不同坐标");
                     }

                     if (!n.position().equals(store.graph.node(n.id()).position())) {
                        moved.add(n.id());
                     }
                  }
                  continue;
               }

               throw new IllegalArgumentException("模板立交仅支持局部匝道曲线柄修改，节点需整体平移");
            }

            throw new IllegalArgumentException("收费站与铁路几何需要通过对应工程修改");
         }

         throw new IllegalArgumentException("节点批次中的道路已变化，请取消后重新选择");
      }

      for (UUID id : moved) {
         if (!included.containsAll(store.spatial.incident(id))) {
            throw new IllegalArgumentException("节点连接的道路未全部加载，请加载后重新拖动");
         }
      }

      EditHistory.Change change = new EditHistory.Change(UUID.randomUUID(), before, after);
      return LaneHostEdit.follow(store, change);
   }

   static EditHistory.Change changes(ServerPlayer player, GraphStorage store, CompoundTag t) {
      if (t.getString("Op").equals("freeRamp")) {
         return FreeRampPlanner.request(player, store, t);
      } else if (t.getString("Op").equals("dividerPaint")) {
         return LaneMarkingEdit.plan(player, store, t);
      } else if (t.getString("Op").equals("nodeBatch")) {
         return nodeChanges(player, store, t);
      } else {
         ListTag selected = t.getList("Selected", 10).copy();
         EditHistory.Change authored = FreeRampPlanner.authoredEdit(player, store, t, selected);
         if (authored != null) {
            return authored;
         } else if (t.getString("Op").equals("reverseTraffic")) {
            return TrafficDirectionEdit.plan(player, store, selected);
         } else if (t.getString("Op").equals("drawnAccess")) {
            RoadGraph.Segment main = store.graph.segment(t.getUUID("Host"));
            RoadGraph.Segment target = store.graph.segment(t.getUUID("Target"));
            UUID node = t.getUUID("Endpoint");
            if (main == null
               || target == null
               || main.edge().alignment().equals(target.edge().alignment())
               || main.edge().id().equals(target.edge().id())
               || store.graph.versionOf(main.edge().id()) != t.getLong("HostVersion")
               || store.graph.versionOf(target.edge().id()) != t.getLong("TargetVersion")) {
               throw new IllegalArgumentException("所选道路已变更，请重新选点");
            } else if (store.spatial.incident(node).size() == 1 && store.spatial.incident(node).contains(target.edge().id())) {
               requireOwner(player, target);
               List<RoadGraph.Segment> before = store.spatial.authoredRoad(main.edge().id()).stream().map(store.graph::segment).toList();

               for (RoadGraph.Segment road : before) {
                  requireOwner(player, road);
                  checkArea(player, store.spatial.get(road.edge().id()), false);
               }

               RoadCurve curve = new RoadCurve(point(player, t, "Start"), point(player, t, "Out"), point(player, t, "In"), point(player, t, "End"));
               RoadGraph.Node a = new RoadGraph.Node(UUID.randomUUID(), curve.start());
               RoadGraph.Node b = new RoadGraph.Node(UUID.randomUUID(), curve.end());
               if (t.hasUUID("From")) {
                  RoadGraph.Node known = store.graph.node(t.getUUID("From"));
                  if (known == null || !known.position().equals(a.position())) {
                     throw new IllegalArgumentException("吸附起点已变化");
                  }

                  a = known;
               }

               if (t.hasUUID("To")) {
                  RoadGraph.Node known = store.graph.node(t.getUUID("To"));
                  if (known == null || !known.position().equals(b.position())) {
                     throw new IllegalArgumentException("吸附终点已变化");
                  }

                  b = known;
               }

               if (!a.id().equals(node) && !b.id().equals(node)) {
                  throw new IllegalArgumentException("绘制道路须吸附高架或地道端点");
               } else {
                  RoadGraph.Edge edge = new RoadGraph.Edge(
                     UUID.randomUUID(),
                     player.getUUID(),
                     a.id(),
                     b.id(),
                     curve.out(),
                     curve.in(),
                     inputProfile(t),
                     t.getDouble("Clearance"),
                     RoadGraph.Structure.valueOf(t.getString("Structure")),
                     RoadGraph.RailPath.NONE,
                     GraphStorage.policy(t.getCompound("LeftBoundary")),
                     GraphStorage.policy(t.getCompound("RightBoundary")),
                     !t.contains("TerrainWork") || t.getBoolean("TerrainWork")
                  );
                  NewRampPolicy.requireAccess(store.graph, edge.profile(), t);
                  List<RoadGraph.Segment> drawn = pathSegments(player, new RoadGraph.Segment(a, b, edge), t);
                  return new EditHistory.Change(
                     UUID.randomUUID(),
                     before,
                     DrawnAccess.plan(
                        before,
                        main,
                        t.getDouble("Station"),
                        target,
                        node,
                        drawn,
                        player.getUUID(),
                        t.contains("GroundFlow") ? CrossSection.Flow.valueOf(t.getString("GroundFlow")) : CrossSection.Flow.NONE
                     )
                  );
               }
            } else {
               throw new IllegalArgumentException("请选择只连接一条道路的高架或地道端点");
            }
         } else if (t.getString("Op").equals("interchange")) {
            return InterchangeEditor.request(player, store, t);
         } else if (t.getString("Op").equals("roundabout")) {
            if (!t.hasUUID("Ring")) {
               Point3 center = GraphStorage.point(t.getCompound("Center"));
               checkPoint(player, center);
               List<RoadGraph.Segment> roads = Roundabouts.create(
                  player.getUUID(),
                  center,
                  t.getDouble("Radius"),
                  t.getInt("Lanes"),
                  t.getBoolean("LeftTraffic"),
                  t.getBoolean("OuterRail"),
                  RoadGraph.Structure.valueOf(t.getString("Structure")),
                  t.getDouble("Clearance"),
                  t.getBoolean("Planted")
               );
               return new EditHistory.Change(UUID.randomUUID(), List.of(), roads);
            } else {
               Set<UUID> ids = store.spatial.alignment(t.getUUID("Ring"));
               LinkedHashMap<UUID, RoadGraph.Segment> old = new LinkedHashMap<>();

               for (Tag item : selected) {
                  CompoundTag row = (CompoundTag)item;
                  UUID id = row.getUUID("Id");
                  RoadGraph.Segment s = store.graph.segment(id);
                  if (s == null || !ids.contains(id) || store.graph.versionOf(id) != row.getLong("Version")) {
                     throw new IllegalArgumentException("环岛已变化，请重新选择");
                  }

                  requireOwner(player, s);
                  checkArea(player, store.spatial.get(id), false);
                  old.put(id, s);
               }

               if (!old.keySet().equals(ids)) {
                  throw new IllegalArgumentException("请选中完整的环道");
               } else {
                  List<RoadGraph.Segment> before = List.copyOf(old.values());
                  boolean planted = t.contains("Planted") ? t.getBoolean("Planted") : Roundabouts.planted(before.get(0).edge().profile());
                  List<RoadGraph.Segment> ring = Roundabouts.refit(before, t.getDouble("Radius"), t.getInt("Lanes"), t.getBoolean("OuterRail"), planted);
                  HashMap<UUID, RoadGraph.Node> moved = new HashMap<>();
                  TreeSet<UUID> approaches = new TreeSet<>();

                  for (RoadGraph.Segment part : ring) {
                     RoadGraph.Node node = part.start();
                     if (!(node.position().distance(store.graph.node(node.id()).position()) < 1.0E-7)) {
                        moved.put(node.id(), node);
                        approaches.addAll(store.spatial.incident(node.id()));
                     }
                  }

                  approaches.removeAll(ids);
                  ArrayList<RoadGraph.Segment> after = new ArrayList<>(ring);

                  for (UUID id : approaches) {
                     RoadGraph.Segment road = store.graph.segment(id);
                     ArrayList<RoadGraph.Segment> pieces = new ArrayList<>(List.of(road));

                     for (boolean start : List.of(true, false)) {
                        RoadGraph.Node target = moved.get(start ? road.start().id() : road.end().id());
                        if (target != null) {
                           int i = start ? 0 : pieces.size() - 1;
                           pieces.addAll(i, RoadJunctions.moveRingApproach(pieces.remove(i), start, target));
                        }
                     }

                     old.put(id, road);
                     after.addAll(pieces);
                  }

                  EditHistory.Change change = LaneHostEdit.follow(store, new EditHistory.Change(UUID.randomUUID(), List.copyOf(old.values()), after));
                  ListTag impact = new ListTag();

                  for (RoadGraph.Segment affected : change.before()) {
                     requireOwner(player, affected);
                     checkArea(player, store.spatial.get(affected.edge().id()), false);
                     if (!ids.contains(affected.edge().id())) {
                        CompoundTag row = new CompoundTag();
                        row.putUUID("Id", affected.edge().id());
                        impact.add(row);
                     }
                  }

                  t.put("RingImpact", impact);
                  return change;
               }
            }
         } else if (!selected.isEmpty() && selected.size() <= 1024) {
            List<RoadGraph.Segment> before = new ArrayList<>();
            List<RoadGraph.Segment> after = new ArrayList<>();
            Map<UUID, RoadGraph.Node> copied = new HashMap<>();
            Map<UUID, UUID> copiedTapers = new HashMap<>();
            Map<UUID, UUID> copiedGroups = new HashMap<>();
            Map<UUID, UUID> copiedPorts = new HashMap<>();
            Map<UUID, UUID> copiedAlignments = new HashMap<>();
            String op = t.getString("Op");
            if (op.equals("junctionFixture") || op.equals("rampSign") || op.equals("streetLight")) {
               return FixtureEdits.change(player, store, selected, t);
            } else if (op.equals("interchangeSigns")) {
               return refreshInterchangeSigns(player, store, selected);
            } else if (!op.equals("slip") && !op.equals("restoreSlip")) {
               if (op.equals("deleteTurn")) {
                  if (selected.size() != 1) {
                     throw new IllegalArgumentException("请选择一个立交转向");
                  } else {
                     CompoundTag row = selected.getCompound(0);
                     RoadGraph.Segment road = store.graph.segment(row.getUUID("Id"));
                     if (road != null
                        && road.edge().interchange() != null
                        && road.edge().profile().roadClass() == CrossSection.RoadClass.RAMP
                        && store.graph.versionOf(road.edge().id()) == row.getLong("Version")) {
                        List<RoadGraph.Segment> turn = store.spatial
                           .alignment(road.edge().alignment())
                           .stream()
                           .map(store.graph::segment)
                           .filter(s -> InterchangeLayout.same(s.edge(), road.edge()))
                           .toList();
                        List<RoadGraph.Segment> remove = LaneHostEdit.dependentRemoval(store, turn);

                        for (RoadGraph.Segment item : remove) {
                           requireOwner(player, item);
                        }

                        return new EditHistory.Change(UUID.randomUUID(), remove, List.of());
                     } else {
                        throw new IllegalArgumentException("立交匝道已改变");
                     }
                  }
               } else {
                  boolean interchangeProperty = (op.equals("speedLimit") || op.equals("roadName")) && InterchangeAttributes.includeSections(store, selected);
                  if (Set.of("move", "copy", "delete").contains(op)) {
                     HashSet<UUID> original = new HashSet<>();

                     for (Tag item : selected) {
                        original.add(((CompoundTag)item).getUUID("Id"));
                     }

                     HashSet<UUID> forms = new HashSet<>();

                     for (UUID id : original) {
                        RoadGraph.Segment road = store.graph.segment(id);
                        if (road != null && road.edge().form() != null) {
                           forms.add(road.edge().form().group());
                        }
                     }

                     if (op.equals("delete") && original.size() == 1) {
                        RoadGraph.Segment selectedRoad = store.graph.segment(original.iterator().next());
                        if (selectedRoad != null && selectedRoad.edge().form() != null && selectedRoad.edge().form().kind() == RoadForm.Kind.ACCESS_LINK) {
                           ArrayList<RoadGraph.Segment> old = new ArrayList<>();
                           ArrayList<RoadGraph.Segment> restored = new ArrayList<>();

                           for (RoadGraph.Edge e : store.graph.edges()) {
                              if (e.form() != null && forms.contains(e.form().group())) {
                                 RoadGraph.Segment road = store.graph.segment(e.id());
                                 requireOwner(player, road);
                                 old.add(road);
                                 if (e.form().kind() == RoadForm.Kind.ACCESS_HOST) {
                                    restored.add(
                                       new RoadGraph.Segment(
                                          road.start(),
                                          road.end(),
                                          e.withForm(null).withProfile(DrawnAccess.baseProfile(e.profile())).withStreetLights(List.of())
                                       )
                                    );
                                 }
                              }
                           }

                           return new EditHistory.Change(UUID.randomUUID(), old, restored);
                        }
                     }

                     HashSet<UUID> stationIds = new HashSet<>();
                     if (!forms.isEmpty()) {
                        for (RoadGraph.Edge ex : store.graph.edges()) {
                           if (ex.form() != null && forms.contains(ex.form().group())) {
                              stationIds.add(ex.id());
                           }
                        }
                     }

                     for (UUID idx : original) {
                        RoadGraph.Segment segment = store.graph.segment(idx);
                        if (segment != null && (segment.edge().toll() != null || segment.edge().freeRamp() != null)) {
                           stationIds.addAll(store.spatial.alignment(segment.edge().alignment()));
                        }
                     }

                     HashSet<UUID> groups = new HashSet<>();

                     for (UUID idxx : original) {
                        RoadGraph.Segment s = store.graph.segment(idxx);
                        if (s != null && s.edge().interchange() != null) {
                           groups.add(s.edge().interchange().group());
                        }
                     }

                     if (!groups.isEmpty()) {
                        for (RoadGraph.Edge edge : store.graph.edges()) {
                           if (edge.interchange() != null && groups.contains(edge.interchange().group())) {
                              stationIds.add(edge.id());
                           }
                        }
                     }

                     stationIds.removeAll(original);

                     for (UUID idxxx : stationIds) {
                        CompoundTag row = new CompoundTag();
                        row.putUUID("Id", idxxx);
                        row.putLong("Version", store.graph.versionOf(idxxx));
                        selected.add(row);
                     }

                     if (selected.size() > 1024) {
                        throw new IllegalArgumentException("站区所含路段超出一次操作预算");
                     }
                  }

                  if (op.equals("move")) {
                     LinkedHashSet<UUID> ids = new LinkedHashSet<>();

                     for (Tag item : selected) {
                        ids.add(((CompoundTag)item).getUUID("Id"));
                     }

                     for (UUID idxxx : LaneHostEdit.hostPieces(store, ids)) {
                        if (!ids.contains(idxxx)) {
                           CompoundTag item = new CompoundTag();
                           item.putUUID("Id", idxxx);
                           item.putLong("Version", store.graph.versionOf(idxxx));
                           selected.add(item);
                        }
                     }

                     if (selected.size() > 1024) {
                        throw new IllegalArgumentException("联动路段超出本次批量操作预算");
                     }
                  }

                  RoadGraph.Node signalNode = null;

                  for (Tag entry : selected) {
                     CompoundTag item = (CompoundTag)entry;
                     UUID idxxxx = item.getUUID("Id");
                     RoadGraph.Segment s = store.graph.segment(idxxxx);
                     if (s == null || store.graph.versionOf(idxxxx) != item.getLong("Version")) {
                        throw new IllegalArgumentException("选中路段已变化，请重新选择");
                     }

                     requireOwner(player, s);
                     boolean refreshAutomaticStructure = s.edge().interchange() != null
                        && op.equals("structure")
                        && s.edge().structure() == RoadGraph.Structure.AUTO
                        && t.getString("Structure").equals("AUTO");
                     if (s.edge().interchange() != null
                        && !refreshAutomaticStructure
                        && (!s.edge().interchange().junctionApproach() || !op.equals("turn") && !op.equals("signal"))
                        && (!op.equals("handle") || s.edge().profile().roadClass() != CrossSection.RoadClass.RAMP)
                        && !Set.of("move", "copy", "delete", "gantry", "speedLimit", "roadName", "bakeDeck").contains(op)) {
                        throw new IllegalArgumentException("模板立交可整体平移、复制或拆除，也可重新应用自动结构");
                     }

                     checkArea(
                        player,
                        store.spatial.get(idxxxx),
                        s.edge().interchange() == null && !op.equals("inlineToll") && !op.equals("refitToll") && !op.equals("gantry")
                     );
                     if (op.equals("bakeDeck")) {
                        before.add(s);
                        after.add(s);
                     } else {
                        if (s.edge().toll() != null && Set.of("handle", "node", "split", "profile", "taper").contains(op)) {
                           throw new IllegalArgumentException("收费站几何由站区接口和通道参数确定，请选择整站操作");
                        }

                        if (op.equals("refitToll")) {
                           if (selected.size() == 1 && s.edge().toll() != null) {
                              List<RoadGraph.Segment> group = store.spatial
                                 .alignment(s.edge().alignment())
                                 .stream()
                                 .map(store.graph::segment)
                                 .filter(vx -> vx.edge().toll() != null)
                                 .toList();

                              for (RoadGraph.Segment piece : group) {
                                 requireOwner(player, piece);
                                 checkArea(player, store.spatial.get(piece.edge().id()), false);
                              }

                              List<RoadGraph.Segment> next = TollStation.refit(
                                 group, GraphStorage.toll(t.getCompound("Toll")), node -> store.spatial.incident(node).size() > 1
                              );
                              return new EditHistory.Change(UUID.randomUUID(), group, next);
                           }

                           throw new IllegalArgumentException("请选择一座已建收费站");
                        }

                        if (op.equals("inlineToll")) {
                           if (selected.size() != 1) {
                              throw new IllegalArgumentException("请选择一条既有道路");
                           }

                           InlineStation.Corridor corridor = InlineStation.corridor(
                              store.spatial.alignment(s.edge().alignment()).stream().map(store.graph::segment).toList(),
                              idxxxx,
                              node -> store.spatial.incident(node).size()
                           );
                           InlineStation.Placement next = InlineStation.insert(
                              corridor, corridor.selectedOffset() + t.getDouble("Station"), GraphStorage.toll(t.getCompound("Toll"))
                           );

                           for (RoadGraph.Segment piece : next.before()) {
                              requireOwner(player, piece);
                              checkArea(player, store.spatial.get(piece.edge().id()), false);
                           }

                           return new EditHistory.Change(UUID.randomUUID(), next.before(), next.after());
                        }

                        if (op.equals("taper")) {
                           if (selected.size() != 1) {
                              throw new IllegalArgumentException("请选择一条主路");
                           }

                           return FreeRampPlanner.follow(store.graph, LaneMergeEdit.change(player.serverLevel(), store, s, t));
                        }

                        if (!op.equals("copy")) {
                           before.add(s);
                        }

                        if (!op.equals("delete")) {
                           if (op.equals("railStyle")) {
                              RoadGraph.Edge edgex = s.edge();
                              if (edgex.rail().sources().isEmpty()) {
                                 throw new IllegalArgumentException("请选择已建铁路路基");
                              }

                              boolean embankment = !edgex.profile().id().equals("rail_embankment");
                              if (!RailBeds.groundStyleAllowed(edgex)) {
                                 throw new IllegalArgumentException("仅地面铁路路基可切换梯形样式");
                              }

                              CrossSection style = RailBeds.restyle(edgex.profile(), embankment);
                              BoundaryMesh.Policy policy = embankment ? BoundaryMesh.Policy.EMBANKMENT : BoundaryMesh.Policy.AUTO;
                              RoadGraph.Edge updated = new RoadGraph.Edge(
                                    edgex.id(),
                                    edgex.owner(),
                                    edgex.start(),
                                    edgex.end(),
                                    edgex.out(),
                                    edgex.in(),
                                    style,
                                    edgex.clearance(),
                                    RoadGraph.Structure.GROUND,
                                    edgex.rail(),
                                    policy,
                                    policy,
                                    edgex.terrainWork(),
                                    edgex.startPort(),
                                    edgex.endPort(),
                                    edgex.paintPhase(),
                                    edgex.gantries(),
                                    BridgePiers.Layout.UNPLANNED,
                                    RoadCut.Layout.NONE,
                                    edgex.tapers(),
                                    edgex.alignment(),
                                    edgex.toll(),
                                    edgex.streetLights(),
                                    edgex.crossings(),
                                    edgex.cycleSpans(),
                                    edgex.interchange(),
                                    edgex.form(),
                                    edgex.rampOptions()
                                 )
                                 .withFreeRamp(edgex.freeRamp());
                              after.add(new RoadGraph.Segment(s.start(), s.end(), updated));
                           } else if (op.equals("railWire")) {
                              RoadGraph.Edge edgexx = s.edge();
                              RailFittings fittings = edgexx.rail().fittings().withCatenary(t.getBoolean("Wire"));
                              after.add(new RoadGraph.Segment(s.start(), s.end(), edgexx.withRailFittings(fittings)));
                           } else if (interchangeProperty) {
                              if (!s.edge().rail().sources().isEmpty()) {
                                 throw new IllegalArgumentException("请分别选择公路或铁路路基");
                              }

                              RoadGraph.Edge edgexx = s.edge();
                              CrossSection profile = edgexx.profile();
                              if (op.equals("speedLimit") && !t.contains("SpeedLimit", 3)) {
                                 throw new IllegalArgumentException("请输入路段限速");
                              }

                              profile = op.equals("speedLimit")
                                 ? profile.withSpeedLimit(t.getInt("SpeedLimit"))
                                 : profile.withRoadName(t.getString("RoadName"));
                              after.add(new RoadGraph.Segment(s.start(), s.end(), edgexx.withProfile(profile)));
                           } else if (op.equals("railFence")) {
                              after.add(new RoadGraph.Segment(s.start(), s.end(), s.edge().withRailFence(RailFittings.Fence.valueOf(t.getString("Fence")))));
                           } else {
                              if (s.edge().freeRamp() != null && Set.of("node", "handle").contains(op)) {
                                 throw new IllegalArgumentException("请通过编辑匝道调整途径点与端头");
                              }

                              if (!s.edge().rail().sources().isEmpty() && !op.equals("boundary") && !op.equals("structure")) {
                                 throw new IllegalArgumentException("铁路几何需通过实轨重新生成");
                              }

                              RoadGraph.Node a = s.start();
                              RoadGraph.Node b = s.end();
                              RoadGraph.Edge e = s.edge();
                              Point3 out = e.out();
                              Point3 in = e.in();
                              CrossSection profile = e.profile();
                              double clearance = e.clearance();
                              UUID newId = idxxxx;
                              BoundaryMesh.Policy left = e.leftBoundary();
                              BoundaryMesh.Policy right = e.rightBoundary();
                              boolean terrainWork = e.terrainWork();
                              UUID startPort = e.startPort();
                              UUID endPort = e.endPort();
                              double paintPhase = e.paintPhase();
                              List<Gantries.Gantry> gantries = e.gantries();
                              RoadGraph.Structure structure = e.structure();

                              BridgePiers.Layout supports = switch (op) {
                                 case "move", "copy", "node", "handle", "elevation", "profile", "structure", "bridgeDesign" -> BridgePiers.Layout.UNPLANNED;
                                 default -> e.supports();
                              };

                              RoadCut.Layout excavation = switch (op) {
                                 case "move", "copy", "node", "handle", "elevation", "profile", "structure", "bridgeDesign" -> RoadCut.Layout.NONE;
                                 default -> e.excavation();
                              };
                              List<LaneTapers.Span> tapers = e.tapers();
                              switch (op) {
                                 case "structure":
                                    if (e.toll() != null && !refreshAutomaticStructure) {
                                       throw new IllegalArgumentException("站区跨多个关联路段，当前不支持单独切换其中一段的结构");
                                    }

                                    structure = RoadGraph.Structure.valueOf(t.getString("Structure"));
                                    break;
                                 case "bridgeDesign":
                                    if (e.toll() != null || !e.rail().sources().isEmpty()) {
                                       throw new IllegalArgumentException("请选择普通道路或高速主线设置公路桥梁");
                                    }

                                    profile = profile.withBridge(inputProfile(t).bridge());
                                    RoadGraph.Structure requested = RoadGraph.Structure.valueOf(t.getString("Structure"));
                                    if (requested != RoadGraph.Structure.ELEVATED
                                       && requested != RoadGraph.Structure.TUNNEL
                                       && requested != RoadGraph.Structure.ARCH_TUNNEL) {
                                       throw new IllegalArgumentException("请选择公路桥或公路隧道");
                                    }

                                    structure = requested;
                                    break;
                                 case "elevation":
                                    if (!t.contains("Elevation", 6) || !Double.isFinite(t.getDouble("Elevation"))) {
                                       throw new IllegalArgumentException("请输入有效标高");
                                    }

                                    double y = t.getDouble("Elevation");
                                    if (e.toll() != null) {
                                       throw new IllegalArgumentException("请通过站区设计调整收费站标高");
                                    }

                                    a = a.moved(new Point3(a.position().x(), y, a.position().z()));
                                    b = b.moved(new Point3(b.position().x(), y, b.position().z()));
                                    out = new Point3(out.x(), y, out.z());
                                    in = new Point3(in.x(), y, in.z());
                                    gantries = gantries.stream().map(g -> g.translate(new Point3(0.0, y - g.anchor().y(), 0.0), false)).toList();
                                    break;
                                 case "roadName":
                                    profile = profile.withRoadName(t.getString("RoadName"));
                                    break;
                                 case "speedLimit":
                                    if (!t.contains("SpeedLimit", 3)) {
                                       throw new IllegalArgumentException("请输入路段限速");
                                    }

                                    profile = profile.withSpeedLimit(t.getInt("SpeedLimit"));
                                    break;
                                 case "profile":
                                    profile = editedSection(e, inputProfile(t));
                                    break;
                                 case "gantry":
                                    if (selected.size() != 1) {
                                       throw new IllegalArgumentException("请先选择一条道路");
                                    }

                                    ArrayList<Gantries.Gantry> items = new ArrayList<>(gantries);
                                    UUID idToEdit = t.hasUUID("FixtureId") ? t.getUUID("FixtureId") : null;
                                    Gantries.Gantry prior = gantries.stream().filter(g -> g.id().equals(idToEdit)).findFirst().orElse(null);
                                    if (idToEdit != null && prior == null) {
                                       throw new IllegalArgumentException("所选龙门架已变化");
                                    }

                                    items.remove(prior);
                                    if (!t.getBoolean("Remove")) {
                                       RoadRibbon path = s.ribbon();
                                       double station = t.getDouble("Station");
                                       if (!Double.isFinite(station) || station < 0.0 || station > path.length()) {
                                          throw new IllegalArgumentException("锚点里程超出路段");
                                       }

                                       Gantries.Kind kind = Gantries.Kind.valueOf(t.getString("Kind"));
                                       if (!kind.available()) {
                                          throw new IllegalArgumentException("该标牌已移除");
                                       }

                                       Point3 anchor = prior != null && Math.abs(Gantries.project(path, prior.anchor()) - station) < 0.001
                                          ? prior.anchor()
                                          : path.station(station).center();
                                       Gantries.Gantry fixture = new Gantries.Gantry(
                                          idToEdit == null ? UUID.randomUUID() : idToEdit,
                                          anchor,
                                          t.getDouble("Height"),
                                          Gantries.Kind.valueOf(t.getString("Kind")),
                                          t.getBoolean("Reverse"),
                                          t.getString("MainText"),
                                          t.getString("SubText"),
                                          t.getDouble("Visible"),
                                          t.contains("Lanes") ? GraphStorage.lanePanels(t) : (prior == null ? Map.of() : prior.lanes())
                                       );
                                       fixture = fixture.withAdvance(
                                          t.contains("Advance")
                                             ? GraphStorage.gantryOptions(t.getCompound("Advance"))
                                             : (prior == null ? AdvanceSigns.Options.DEFAULT : prior.advance())
                                       );
                                       fixture = fixture.withPose(
                                          t.contains("Pose")
                                             ? GraphStorage.facilityPose(t.getCompound("Pose"))
                                             : (prior == null ? FacilityTransform.Pose.IDENTITY : prior.pose())
                                       );
                                       fixture = Gantries.visibility(
                                          fixture, t.contains("Hidden") ? t.getBoolean("Hidden") : prior != null && Gantries.hidden(prior)
                                       );
                                       items.add(
                                          prior == null ? items.size() : gantries.indexOf(prior),
                                          fixture.withLegends(
                                             t.contains("Legends") ? GraphStorage.guideLegends(t) : (prior == null ? Map.of() : prior.legends())
                                          )
                                       );
                                    }

                                    // Placing or editing a sign must leave the complete host edge intact.
                                    // Preserve lights, crossings and cycle spans for FixtureEdits validation.
                                    after.add(new RoadGraph.Segment(a, b, e.withGantries(List.copyOf(items))));
                                    continue;
                                 case "boundary":
                                    boolean isLeft = t.getBoolean("Left");
                                    terrainWork = t.getBoolean("TerrainWork");
                                    BoundaryMesh.Policy previous = isLeft ? left : right;
                                    BoundaryMesh.Policy value = GraphStorage.policy(t.getCompound("Rule"));
                                    BoundaryMesh.Policy policy = t.contains("FromMeters")
                                       ? previous.paint(t.getDouble("FromMeters"), t.getDouble("ToMeters"), value)
                                       : new BoundaryMesh.Policy(value.mode(), value.reach(), value.height(), value.material(), previous.ranges());
                                    if (isLeft) {
                                       left = policy;
                                    } else {
                                       right = policy;
                                    }
                                    break;
                                 case "signal":
                                    UUID target = t.getUUID("Node");
                                    RoadGraph.Node old = store.graph.node(target);
                                    RoadJunctions.Hub hub = store.spatial
                                       .hubs()
                                       .stream()
                                       .filter(h -> h.node().id().equals(target))
                                       .findFirst()
                                       .orElseThrow(() -> new IllegalArgumentException("路口已改变"));
                                    if (!hub.cuts().containsKey(idxxxx) || hub.cuts().size() != selected.size()) {
                                       throw new IllegalArgumentException("请选择路口的全部接入道路");
                                    }

                                    if (signalNode != null) {
                                       if (a.id().equals(target)) {
                                          a = signalNode;
                                       } else {
                                          b = signalNode;
                                       }
                                    } else {
                                       RoadGraph.Node changed = SignalPlacement.fit(store.spatial, hub, GraphStorage.signals(t.getCompound("Signal")), true);
                                       signalNode = changed;
                                       if (a.id().equals(target)) {
                                          a = changed;
                                       } else {
                                          b = changed;
                                       }
                                    }
                                    break;
                                 case "turn":
                                    UUID targetxx = t.getUUID("Node");
                                    RoadGraph.Node oldxx = store.graph.node(targetxx);
                                    if (oldxx != null && (a.id().equals(targetxx) || b.id().equals(targetxx))) {
                                       RoadJunctions.Hub hubx = store.spatial
                                          .hubs()
                                          .stream()
                                          .filter(vx -> vx.node().id().equals(targetxx))
                                          .findFirst()
                                          .orElseThrow(() -> new IllegalArgumentException("路口已改变"));
                                       HashMap<RoadGraph.TurnKey, Boolean> rules = new HashMap<>(oldxx.rules());
                                       boolean oneSide = t.contains("OneSide") ? t.getBoolean("OneSide") : oldxx.oneSide();
                                       if (!t.contains("OneSide")
                                          || hubx.cuts().size() == selected.size()
                                             && (
                                                !oneSide
                                                   || RoadJunctions.sideBranch(
                                                         hubx.cuts()
                                                            .keySet()
                                                            .stream()
                                                            .map(store.graph::segment)
                                                            .map(s0 -> RoadJunctions.Arm.at(s0, oldxx))
                                                            .toList()
                                                      )
                                                      != null
                                             )) {
                                          if (t.getBoolean("Auto")) {
                                             rules.clear();
                                          } else if (!t.contains("OneSide")) {
                                             ArrayList<CompoundTag> rows = new ArrayList<>();
                                             if (t.contains("Turns")) {
                                                for (Tag valuex : t.getList("Turns", 10)) {
                                                   rows.add((CompoundTag)valuex);
                                                }
                                             } else {
                                                CompoundTag row = t.getCompound("Turn").copy();
                                                row.putBoolean("Enabled", t.getBoolean("Enabled"));
                                                rows.add(row);
                                             }

                                             HashMap<RoadGraph.TurnKey, Boolean> options = new HashMap<>();

                                             for (RoadJunctions.Turn option : hubx.options()) {
                                                options.put(option.key(), option.automatic());
                                             }

                                             if (rows.size() > options.size()) {
                                                throw new IllegalArgumentException("车道连接数量超出路口范围");
                                             }

                                             for (CompoundTag row : rows) {
                                                RoadGraph.TurnKey key = GraphStorage.turn(row);
                                                Boolean automatic = options.get(key);
                                                if (automatic == null) {
                                                   throw new IllegalArgumentException("车道连接已改变");
                                                }

                                                if (row.getBoolean("Enabled") == automatic) {
                                                   rules.remove(key);
                                                } else {
                                                   rules.put(key, row.getBoolean("Enabled"));
                                                }
                                             }
                                          }

                                          RoadGraph.Node node = new RoadGraph.Node(
                                             targetxx,
                                             oldxx.position(),
                                             rules,
                                             oldxx.socket(),
                                             oldxx.signals(),
                                             oldxx.curveCut(),
                                             oneSide,
                                             oneSide ? oldxx.mainPort() : null,
                                             oldxx.furniture()
                                          );
                                          if (a.id().equals(targetxx)) {
                                             a = node;
                                          } else {
                                             b = node;
                                          }

                                          after.add(new RoadGraph.Segment(a, b, e));
                                          continue;
                                       }

                                       throw new IllegalArgumentException("单边路口需要一条双向主路及同侧的一条支路");
                                    }

                                    throw new IllegalArgumentException("请选择路口的所有接入道路");
                                 case "copy":
                                 case "move":
                                    Point3 offset = GraphStorage.point(t.getCompound("Offset"));
                                    boolean duplicate = op.equals("copy");
                                    a = translate(a, offset, copied, duplicate);
                                    b = translate(b, offset, copied, duplicate);
                                    gantries = gantries.stream().map(g -> g.translate(offset, duplicate)).toList();
                                    out = shift(out, offset);
                                    in = shift(in, offset);
                                    if (duplicate) {
                                       newId = UUID.randomUUID();
                                       startPort = RoadGraph.Edge.port(newId, true);
                                       endPort = RoadGraph.Edge.port(newId, false);
                                       copiedPorts.put(e.startPort(), startPort);
                                       copiedPorts.put(e.endPort(), endPort);
                                    }
                                    break;
                                 case "handle":
                                    if (selected.size() != 1) {
                                       throw new IllegalArgumentException("请选择一条道路的曲线柄");
                                    }

                                    Point3 next = point(player, t, "Position");
                                    if (t.getBoolean("Outgoing")) {
                                       out = next;
                                    } else {
                                       in = next;
                                    }
                                    break;
                                 case "node":
                                    UUID targetx = t.getUUID("Node");
                                    Point3 destination = point(player, t, "Position");
                                    RoadGraph.Node oldx = store.graph.node(targetx);
                                    if (oldx == null || !a.id().equals(targetx) && !b.id().equals(targetx)) {
                                       throw new IllegalArgumentException("节点不属于选中路段");
                                    }

                                    Point3 prev = oldx.position();
                                    Point3 offsetx = new Point3(destination.x() - prev.x(), destination.y() - prev.y(), destination.z() - prev.z());
                                    if (a.id().equals(targetx)) {
                                       a = a.moved(destination);
                                       out = shift(out, offsetx);
                                    }

                                    if (b.id().equals(targetx)) {
                                       b = b.moved(destination);
                                       in = shift(in, offsetx);
                                    }
                                    break;
                                 case "split":
                                    double f = t.getDouble("Fraction");
                                    if (!Double.isFinite(f) || f <= 0.0 || f >= 1.0) {
                                       throw new IllegalArgumentException("分割位置应位于路段内部");
                                    }

                                    if (e.form() != null) {
                                       after.addAll(RoadJunctions.splitAt(s, f));
                                       continue;
                                    }

                                    Point3 p = a.position().mix(out, f);
                                    Point3 q = out.mix(in, f);
                                    Point3 r = in.mix(b.position(), f);
                                    Point3 u = p.mix(q, f);
                                    Point3 v = q.mix(r, f);
                                    RoadGraph.Node mid = new RoadGraph.Node(UUID.randomUUID(), u.mix(v, f));
                                    List<RoadRibbon.Station> first = RoadRibbon.of(new RoadCurve(a.position(), p, u, mid.position())).stations();
                                    double meters = first.get(first.size() - 1).length();
                                    RoadRibbon original = s.ribbon();
                                    after.add(
                                       new RoadGraph.Segment(
                                          a,
                                          mid,
                                          new RoadGraph.Edge(
                                                idxxxx,
                                                e.owner(),
                                                a.id(),
                                                mid.id(),
                                                p,
                                                u,
                                                profile,
                                                clearance,
                                                e.structure(),
                                                RoadGraph.RailPath.NONE,
                                                left.within(0.0, meters),
                                                right.within(0.0, meters),
                                                terrainWork,
                                                startPort,
                                                UUID.randomUUID(),
                                                paintPhase,
                                                Gantries.within(gantries, original, 0.0, meters, false),
                                                supports.within(0.0, meters, false),
                                                excavation.within(0.0, meters),
                                                LaneTapers.within(tapers, 0.0, meters),
                                                e.alignment()
                                             )
                                             .withRampOptions(e.rampOptions())
                                             .withFreeRamp(e.freeRamp())
                                       )
                                    );
                                    tapers = LaneTapers.within(tapers, meters, Double.POSITIVE_INFINITY);
                                    excavation = excavation.within(meters, Double.POSITIVE_INFINITY);
                                    supports = supports.within(meters, Double.POSITIVE_INFINITY, true);
                                    gantries = Gantries.within(gantries, original, meters, Double.POSITIVE_INFINITY, true);
                                    paintPhase += meters;
                                    left = left.within(meters, Double.POSITIVE_INFINITY);
                                    right = right.within(meters, Double.POSITIVE_INFINITY);
                                    a = mid;
                                    out = v;
                                    in = r;
                                    newId = UUID.randomUUID();
                                    startPort = RoadGraph.Edge.port(newId, true);
                                    break;
                                 default:
                                    throw new IllegalArgumentException("未知的批量操作");
                              }

                              if (!tapers.isEmpty() && (op.equals("node") || op.equals("handle"))) {
                                 tapers = LaneTapers.reproject(tapers, s.ribbon(), RoadRibbon.of(new RoadCurve(a.position(), out, in, b.position())));
                              }

                              if (op.equals("copy")) {
                                 tapers = tapers.stream()
                                    .map(
                                       vx -> new LaneTapers.Span(
                                          copiedTapers.computeIfAbsent(vx.id(), ignored -> UUID.randomUUID()),
                                          vx.lane(),
                                          vx.receiver(),
                                          vx.from(),
                                          vx.to(),
                                          vx.begin(),
                                          vx.end(),
                                          vx.closedAt(),
                                          vx.reopenAt(),
                                          vx.painted(),
                                          vx.outerBegin(),
                                          vx.outerEnd()
                                       )
                                    )
                                    .toList();
                              }

                              UUID alignment = op.equals("copy") ? copiedAlignments.computeIfAbsent(e.alignment(), k -> UUID.randomUUID()) : e.alignment();
                              after.add(
                                 new RoadGraph.Segment(
                                    a,
                                    b,
                                    new RoadGraph.Edge(
                                          newId,
                                          op.equals("copy") ? player.getUUID() : e.owner(),
                                          a.id(),
                                          b.id(),
                                          out,
                                          in,
                                          profile,
                                          clearance,
                                          structure,
                                          e.rail(),
                                          left,
                                          right,
                                          terrainWork,
                                          startPort,
                                          endPort,
                                          paintPhase,
                                          gantries,
                                          supports,
                                          excavation,
                                          tapers,
                                          alignment
                                       )
                                       .withRampOptions(e.rampOptions())
                                       .withFreeRamp(e.freeRamp())
                                       .withToll(e.toll())
                                       .withInterchange(
                                          e.interchange() == null
                                             ? null
                                             : (
                                                op.equals("handle")
                                                   ? e.interchange().bend(s, out, in)
                                                   : (
                                                      op.equals("copy")
                                                         ? e.interchange()
                                                            .copy(copiedGroups.computeIfAbsent(e.interchange().group(), keyx -> UUID.randomUUID()))
                                                         : e.interchange()
                                                   )
                                             )
                                       )
                                       .withForm(
                                          e.form() == null
                                             ? null
                                             : (
                                                op.equals("copy")
                                                   ? e.form().withGroup(copiedGroups.computeIfAbsent(e.form().group(), keyx -> UUID.randomUUID()))
                                                   : e.form()
                                             )
                                       )
                                 )
                              );
                           }
                        }
                     }
                  }

                  if (op.equals("turn") && !after.isEmpty()) {
                     RoadForm form = after.get(0).edge().form();
                     UUID targetxx = t.getUUID("Node");
                     if (form != null && form.kind() == RoadForm.Kind.CLASSIC_ARM && store.spatial.incident(targetxx).stream().allMatch(idxxxxx -> {
                        RoadForm other = store.graph.segment(idxxxxx).edge().form();
                        return other != null && other.kind() == RoadForm.Kind.CLASSIC_ARM && other.group().equals(form.group());
                     })) {
                        RoadGraph.Segment first = after.get(0);
                        RoadGraph.Node changed = first.start().id().equals(targetxx) ? first.start() : first.end();
                        List<RoadGraph.Segment> group = store.graph
                           .edges()
                           .stream()
                           .filter(edgexx -> edgexx.form() != null && edgexx.form().group().equals(form.group()))
                           .map(edgexx -> store.graph.segment(edgexx.id()))
                           .toList();

                        for (RoadGraph.Segment road : group) {
                           requireOwner(player, road);
                           checkArea(player, store.spatial.get(road.edge().id()), false);
                        }

                        t.putBoolean("SurveySavedTurn", true);
                        boolean left = group.stream()
                           .anyMatch(section -> section.edge().form().kind() == RoadForm.Kind.CLASSIC_TURN && section.edge().profile().id().endsWith("_left"));
                        return SignalPlacement.refit(
                           store.spatial,
                           changed,
                           group,
                           ClassicTurnPaint.rebuild(
                              changed,
                              group,
                              slipTerrain(player.serverLevel(), left),
                              idxxxxx -> store.spatial.incident(idxxxxx).stream().map(store.graph::segment).toList()
                           )
                        );
                     }
                  }

                  if (op.equals("bridgeDesign")) {
                     HashSet<UUID> ids = new HashSet<>();
                     HashMap<UUID, RoadGraph.Segment> starts = new HashMap<>();
                     HashSet<UUID> ends = new HashSet<>();

                     for (RoadGraph.Segment segment : after) {
                        ids.add(segment.edge().id());
                        ends.add(segment.end().id());
                        if (starts.put(segment.start().id(), segment) != null) {
                           throw new IllegalArgumentException("请逐座选择连续、无分叉的桥梁");
                        }
                     }

                     ArrayList<RoadGraph.Segment> ordered = new ArrayList<>();
                     RoadGraph.Segment first = after.stream()
                        .filter(sx -> !ends.contains(sx.start().id()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("请选择有起终点的桥梁"));

                     for (RoadGraph.Segment sx = first; sx != null && ordered.size() <= after.size(); sx = starts.get(sx.end().id())) {
                        ordered.add(sx);
                     }

                     if (ordered.size() != after.size()) {
                        throw new IllegalArgumentException("请选择一条连续的桥梁轴线");
                     }

                     after = new ArrayList<>(BridgeDesign.prepareEdit(ordered, store.graph));

                     for (RoadGraph.Segment road : after) {
                        for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                           RoadGraph.Node oldxx = store.graph.node(node.id());
                           if (oldxx != null
                              && oldxx.position().distance(node.position()) > 0.001
                              && store.spatial.incident(node.id()).stream().anyMatch(keyx -> !ids.contains(keyx))) {
                              throw new IllegalArgumentException("桥梁抬升将移动选区外道路的连接点");
                           }
                        }
                     }
                  }

                  if (op.equals("copy")) {
                     LaneHostEdit.copiedTopology(store, copied, copiedPorts, after);
                  }

                  if (op.equals("delete")) {
                     before = LaneHostEdit.dependentRemoval(store, before);
                     if (before.size() > 1024) {
                        throw new IllegalArgumentException("拆除范围超过批量预算，请先拆除依赖匝道");
                     }
                  }

                  if (op.equals("elevation")) {
                     LinkedHashMap<UUID, RoadGraph.Node> moved = new LinkedHashMap<>();
                     HashSet<UUID> edited = new HashSet<>();

                     for (RoadGraph.Segment road : after) {
                        edited.add(road.edge().id());

                        for (RoadGraph.Node nodex : List.of(road.start(), road.end())) {
                           if (!nodex.position().equals(store.graph.node(nodex.id()).position())) {
                              moved.put(nodex.id(), nodex);
                           }
                        }
                     }

                     LinkedHashSet<UUID> neighbors = new LinkedHashSet<>();

                     for (UUID idxxxxx : moved.keySet()) {
                        neighbors.addAll(store.spatial.incident(idxxxxx));
                     }

                     neighbors.removeAll(edited);

                     for (UUID idxxxxx : neighbors) {
                        RoadGraph.Segment oldxx = store.graph.segment(idxxxxx);
                        requireOwner(player, oldxx);
                        RoadGraph.Edge exx = oldxx.edge();
                        if (exx.toll() != null || exx.interchange() != null || !exx.rail().sources().isEmpty()) {
                           throw new IllegalArgumentException("相连站区或轨道需连同工程修改标高");
                        }

                        RoadGraph.Node ax = moved.getOrDefault(oldxx.start().id(), oldxx.start());
                        RoadGraph.Node bx = moved.getOrDefault(oldxx.end().id(), oldxx.end());
                        Point3 out = exx.out().add(ax.position().sub(oldxx.start().position()));
                        Point3 in = exx.in().add(bx.position().sub(oldxx.end().position()));
                        RoadGraph.Edge edgexx = new RoadGraph.Edge(
                              exx.id(),
                              exx.owner(),
                              ax.id(),
                              bx.id(),
                              out,
                              in,
                              exx.profile(),
                              exx.clearance(),
                              exx.structure(),
                              exx.rail(),
                              exx.leftBoundary(),
                              exx.rightBoundary(),
                              exx.terrainWork(),
                              exx.startPort(),
                              exx.endPort(),
                              exx.paintPhase(),
                              exx.gantries(),
                              BridgePiers.Layout.UNPLANNED,
                              RoadCut.Layout.NONE,
                              exx.tapers(),
                              exx.alignment()
                           )
                           .withRampOptions(exx.rampOptions())
                           .withFreeRamp(exx.freeRamp())
                           .withCrossings(exx.crossings());
                        before.add(oldxx);
                        after.add(new RoadGraph.Segment(ax, bx, edgexx));
                     }
                  }

                  EditHistory.Change change = op.equals("delete")
                     ? FreeRampPlanner.remove(store.graph, before)
                     : new EditHistory.Change(UUID.randomUUID(), before, after);
                  return Set.of("move", "node", "handle", "elevation", "profile", "structure", "bridgeDesign").contains(op)
                     ? LaneHostEdit.follow(store, change)
                     : change;
               }
            } else if (t.hasUUID("Node") && (!op.equals("slip") || t.hasUUID("Main"))) {
               RoadGraph.Node center = store.graph.node(t.getUUID("Node"));
               if (center == null) {
                  throw new IllegalArgumentException("路口已变化");
               } else {
                  Set<UUID> ids = store.spatial.incident(center.id());
                  LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();

                  for (Tag itemx : selected) {
                     CompoundTag row = (CompoundTag)itemx;
                     UUID idxxxxx = row.getUUID("Id");
                     RoadGraph.Segment road = store.graph.segment(idxxxxx);
                     if (road == null || store.graph.versionOf(idxxxxx) != row.getLong("Version")) {
                        throw new IllegalArgumentException("路段已被修改，请重新预览");
                     }

                     requireOwner(player, road);
                     checkArea(player, store.spatial.get(idxxxxx), false);
                     roads.put(idxxxxx, road);
                  }

                  if (!roads.keySet().equals(ids)) {
                     throw new IllegalArgumentException("路口的连接已变化，请重新选择");
                  } else {
                     List<RoadGraph.Segment> originals = List.copyOf(roads.values());
                     if (op.equals("restoreSlip")) {
                        RoadForm fx = originals.get(0).edge().form();
                        if (fx != null
                           && !originals.stream()
                              .anyMatch(
                                 sx -> sx.edge().form() == null
                                    || sx.edge().form().kind() != RoadForm.Kind.CLASSIC_ARM
                                    || !sx.edge().form().group().equals(fx.group())
                              )) {
                           List<RoadGraph.Segment> group = store.graph
                              .edges()
                              .stream()
                              .filter(exx -> exx.form() != null && exx.form().group().equals(fx.group()))
                              .map(exx -> store.graph.segment(exx.id()))
                              .toList();
                           Set<UUID> members = group.stream().map(sx -> sx.edge().id()).collect(Collectors.toSet());

                           for (RoadGraph.Segment sx : group) {
                              requireOwner(player, sx);
                              checkArea(player, store.spatial.get(sx.edge().id()), false);
                              if (sx.edge().form().kind() == RoadForm.Kind.CLASSIC_TURN) {
                                 for (RoadGraph.Node end : List.of(sx.start(), sx.end())) {
                                    if (!members.containsAll(store.spatial.incident(end.id())) || !members.containsAll(store.spatial.attachedAt(end.id()))) {
                                       throw new IllegalArgumentException("独立转向车道还有其他接路，请先断开该接路");
                                    }
                                 }
                              }
                           }

                           return SignalPlacement.refit(store.spatial, center, group, ClassicTurnPaint.restore(center, group));
                        } else {
                           throw new IllegalArgumentException("请选择同一独立转向路口");
                        }
                     } else {
                        RoadJunctions.Hub hubx = store.spatial.hub(center.id());
                        if (hubx != null && t.hasUUID("ToArm")) {
                           SlipTurns.Choice choice = new SlipTurns.Choice(t.getUUID("Main"), t.getUUID("ToArm"), "");
                           LinkedHashMap<UUID, RoadGraph.Segment> hosts = new LinkedHashMap<>();
                           Optional<UUID> group = originals.stream()
                              .map(rx -> rx.edge().form())
                              .filter(Objects::nonNull)
                              .filter(RoadForm::classic)
                              .map(RoadForm::group)
                              .findFirst();
                           List<RoadGraph.Segment> previous = group.stream()
                              .flatMap(
                                 g -> store.graph
                                    .edges()
                                    .stream()
                                    .filter(exx -> exx.form() != null && exx.form().kind() == RoadForm.Kind.CLASSIC_TURN && exx.form().group().equals(g))
                              )
                              .map(exx -> store.graph.segment(exx.id()))
                              .toList();
                           List<RoadGraph.Segment> result = SlipTurns.plan(
                              hubx,
                              originals,
                              choice,
                              t.getBoolean("LeftTraffic"),
                              player.getUUID(),
                              nodexx -> store.spatial.incident(nodexx).stream().map(store.graph::segment).toList(),
                              hosts,
                              slipTerrain(player.serverLevel(), t.getBoolean("LeftTraffic")),
                              previous
                           );

                           for (RoadGraph.Segment host : hosts.values()) {
                              requireOwner(player, host);
                              roads.put(host.edge().id(), host);
                           }

                           return SignalPlacement.refit(store.spatial, center, List.copyOf(roads.values()), result);
                        } else {
                           throw new IllegalArgumentException("路口或所选转弯已变化");
                        }
                     }
                  }
               }
            } else {
               throw new IllegalArgumentException("请选择主路与现有平交路口");
            }
         } else {
            throw new IllegalArgumentException("请选择资源预算内的路段");
         }
      }
   }

   private static Point3 shift(Point3 p, Point3 d) {
      return new Point3(p.x() + d.x(), p.y() + d.y(), p.z() + d.z());
   }

   private static RoadGraph.Node translate(RoadGraph.Node node, Point3 offset, Map<UUID, RoadGraph.Node> copied, boolean duplicate) {
      return copied.computeIfAbsent(
         node.id(),
         id -> new RoadGraph.Node(
            duplicate ? UUID.randomUUID() : id,
            shift(node.position(), offset),
            duplicate ? Map.of() : node.rules(),
            duplicate ? null : node.socket(),
            duplicate ? TrafficSignals.NONE : node.signals(),
            node.curveCut(),
            node.oneSide(),
            node.mainPort(),
            duplicate ? Map.of() : node.furniture()
         )
      );
   }

   static boolean administrator(ServerPlayer p) {
      return p.serverLevel().getServer().getPlayerList().isOp(p.getGameProfile());
   }

   private static EditHistory.Change refreshInterchangeSigns(ServerPlayer player, GraphStorage store, ListTag selected) {
      LinkedHashSet<UUID> groups = new LinkedHashSet<>();
      HashSet<UUID> selectedIds = new HashSet<>();

      for (Tag entry : selected) {
         CompoundTag item = (CompoundTag)entry;
         UUID id = item.getUUID("Id");
         RoadGraph.Segment road = store.graph.segment(id);
         if (road == null || !item.contains("Version", 4) || store.graph.versionOf(id) != item.getLong("Version") || !selectedIds.add(id)) {
            throw new IllegalArgumentException("选中路段已变化，请重新选择");
         }

         requireOwner(player, road);
         if (road.edge().interchange() == null) {
            throw new IllegalArgumentException("请选择自动立交中的路段来更新出口牌");
         }

         groups.add(road.edge().interchange().group());
      }

      ArrayList<RoadGraph.Segment> before = new ArrayList<>();
      ArrayList<RoadGraph.Segment> after = new ArrayList<>();

      for (UUID group : groups) {
         List<RoadGraph.Segment> roads = store.graph
            .edges()
            .stream()
            .filter(e -> e.interchange() != null && e.interchange().group().equals(group))
            .map(e -> store.graph.segment(e.id()))
            .sorted(Comparator.comparingInt(s -> s.edge().interchange().order()))
            .toList();
         if (before.size() + roads.size() > 1024) {
            throw new IllegalArgumentException("立交所含路段超出一次操作预算");
         }

         for (RoadGraph.Segment roadx : roads) {
            requireOwner(player, roadx);
            checkArea(player, store.spatial.get(roadx.edge().id()), false);
         }

         before.addAll(roads);
         after.addAll(InterchangeSigns.decorate(new InterchangeLayout.Plan(roads, List.of())).roads());
      }

      if (before.equals(after)) {
         throw new IllegalArgumentException("所选立交的出口牌已是当前布局");
      } else {
         return new EditHistory.Change(UUID.randomUUID(), List.copyOf(before), List.copyOf(after));
      }
   }

   static void requireOwner(ServerPlayer p, RoadGraph.Segment road) {
      if (!road.edge().owner().equals(p.getUUID()) && !administrator(p)) {
         throw new IllegalArgumentException("只有道路所有者或服务器管理员可修改此路段");
      }
   }

   private static void authorize(ServerPlayer p, GraphStorage store, EditHistory.Change change) {
      if (!administrator(p)) {
         HashSet<UUID> oldPorts = new HashSet<>();

         for (RoadGraph.Segment s : change.before()) {
            requireOwner(p, s);
            oldPorts.add(s.edge().startPort());
            oldPorts.add(s.edge().endPort());
         }

         for (RoadGraph.Segment s : change.after()) {
            requireOwner(p, s);

            for (RoadGraph.Node n : List.of(s.start(), s.end())) {
               if (n.socket() != null) {
                  for (UUID host : store.spatial.incident(n.socket().hostNode())) {
                     RoadGraph.Segment segment = store.graph.segment(host);
                     if (LaneJunctions.attached(n, segment)) {
                        requireOwner(p, segment);
                     }
                  }
               }
            }

            if (!oldPorts.contains(s.edge().startPort())) {
               for (UUID id : store.spatial.incident(s.start().id())) {
                  requireOwner(p, store.graph.segment(id));
               }
            }

            if (!oldPorts.contains(s.edge().endPort())) {
               for (UUID id : store.spatial.incident(s.end().id())) {
                  requireOwner(p, store.graph.segment(id));
               }
            }
         }
      }
   }

   static List<SpatialRoads.Geometry> validateChange(ServerPlayer p, GraphStorage store, EditHistory.Change change) {
      return validateChange(p, store, change, null);
   }

   static List<SpatialRoads.Geometry> validateChange(ServerPlayer p, GraphStorage store, EditHistory.Change change, SpatialRoads.Report report) {
      EditorServer.ChangeValidation validation = new EditorServer.ChangeValidation(p, store, change, report);

      while (!validation.advance()) {
      }

      return validation.result();
   }

   private static void validateLaneSockets(GraphStorage store, EditHistory.Change change, Set<UUID> excluding) {
      HashMap<UUID, RoadGraph.Node> endpoints = new HashMap<>();
      HashMap<UUID, List<RoadGraph.Segment>> newArms = new HashMap<>();

      for (RoadGraph.Segment road : change.after()) {
         for (RoadGraph.Node node : List.of(road.start(), road.end())) {
            newArms.computeIfAbsent(node.id(), k -> new ArrayList<>()).add(road);
            if (node.socket() != null) {
               endpoints.put(node.id(), node);
            }
         }
      }

      for (RoadGraph.Segment old : change.before()) {
         for (RoadGraph.Node nodex : List.of(old.start(), old.end())) {
            for (UUID id : store.spatial.attachedAt(nodex.id())) {
               if (!excluding.contains(id)) {
                  RoadGraph.Segment retained = store.graph.segment(id);

                  for (RoadGraph.Node n : List.of(retained.start(), retained.end())) {
                     if (n.socket() != null) {
                        endpoints.put(n.id(), n);
                     }
                  }
               }
            }
         }
      }

      for (RoadGraph.Node endpoint : endpoints.values()) {
         UUID idx = endpoint.socket().hostNode();
         ArrayList<RoadGraph.Segment> arms = new ArrayList<>(newArms.getOrDefault(idx, List.of()));

         for (UUID existing : store.spatial.incident(idx)) {
            if (!excluding.contains(existing)) {
               arms.add(store.graph.segment(existing));
            }
         }

         if (arms.stream().noneMatch(s -> LaneJunctions.sitsOnLane(endpoint, s))) {
            throw new IllegalArgumentException(
               String.format(
                  Locale.ROOT, "接入口（%.2f, %.2f, %.2f）已离开目标车道，请重新吸附此端点或一并调整接入处", endpoint.position().x(), endpoint.position().y(), endpoint.position().z()
               )
            );
         }
      }
   }

   static void applyRoadHistory(ServerPlayer player, GraphStorage store, EditHistory.Change change, boolean undo) {
      try (var policy = ForceBuild.scope(change.forced())) {
         replayRoad(player, store, change, undo);
      }
   }

   private static void replayRoad(ServerPlayer player, GraphStorage store, EditHistory.Change change, boolean undo) {
      boolean markings = LaneMarkingEdit.onlyMarkings(change);
      boolean textOnly = SignTextEdits.onlyText(change);
      boolean fixtures = FixtureEdits.onlyFixtures(change);
      boolean attributes = InterchangeAttributes.only(change);
      List<SpatialRoads.Geometry> geometry = attributes
         ? InterchangeAttributes.geometry(store, change)
         : (
            textOnly
               ? SignTextEdits.geometry(store, change)
               : (
                  fixtures
                     ? FixtureEdits.geometry(store, change)
                     : (markings ? LaneMarkingEdit.geometry(store, change) : validateChange(player, store, change))
               )
         );
      if (fixtures && !textOnly) {
         FixtureEdits.validateHistory(player, store, change, geometry);
      }

      if (!markings && !textOnly && !fixtures && !attributes) {
         var replay = new TerrainEdits.Preparation(player, store, change, geometry, pos -> TerrainEdits.State.at(player.serverLevel(), pos));
         do {
            while (!replay.advance()) {}
         } while (replay.retryHistoricalFootings());
         EditHistory.Change evaluated = replay.result();
         if (!evaluated.previous().equals(change.previous()) || !evaluated.next().equals(change.next()) || !evaluated.shared().equals(change.shared())) {
            throw new IllegalStateException("历史操作的地形条件已改变，请查看当前位置");
         }
      }

      applyChange(player, store, store.graph.revision(), change, geometry);
      store.history.applied(player.getUUID(), undo);
      checkpoint(player, change);
   }

   static void checkpoint(ServerPlayer p, EditHistory.Change change) {
      if (Files.exists(TerrainJournal.file(p.serverLevel()))) {
         TerrainJournal.queueCheckpoint(p.serverLevel());
      }
   }

   static void applyChange(ServerPlayer p, GraphStorage store, long expected, EditHistory.Change change, List<SpatialRoads.Geometry> after) {
      applyChange(p, store, expected, change, after, null);
   }

   static void applyChange(
      ServerPlayer p, GraphStorage store, long expected, EditHistory.Change change, List<SpatialRoads.Geometry> after, BakedRoadDecks.Prepared baked
   ) {
      applyChange(p, store, expected, change, after, baked, false);
   }

   static void applyChange(
      ServerPlayer p,
      GraphStorage store,
      long expected,
      EditHistory.Change change,
      List<SpatialRoads.Geometry> after,
      BakedRoadDecks.Prepared baked,
      boolean interchange
   ) {
      authorize(p, store, change);
      List<SpatialRoads.Geometry> removed = change.before().stream().map(s -> store.spatial.get(s.edge().id())).toList();
      HashMap<UUID, Set<Long>> previousTracking = new HashMap<>();
      boolean textOnly = SignTextEdits.onlyText(change) || InterchangeAttributes.only(change);
      boolean fixtures = FixtureEdits.onlyFixtures(change);

      for (SpatialRoads.Geometry old : removed) {
         checkArea(p, old, !textOnly && !fixtures);
         previousTracking.put(old.segment().edge().id(), store.spatial.trackingChunks(old));
      }

      if (store.graph.revision() != expected) {
         throw new IllegalStateException("路网版本已变化，请刷新预览");
      } else {
         List<TerrainEdits.Delta> edits = change.deltas();
         boolean markings = LaneMarkingEdit.onlyMarkings(change) || textOnly || fixtures;
         if (!markings) {
            BridgeFoundations.verify(p.serverLevel(), change, after);
         }

         TerrainEdits.verify(p, edits);
         if (!TerrainEdits.subset(store.terrain, change.before()).equals(change.previous())) {
            throw new IllegalStateException("地形所有权已变化");
         } else {
            if (!markings) {
               edits = baked == null ? BakedRoadDecks.plan(p, store, change, removed, after) : baked.verify(p, store, change);
            }

            long writeStart = System.nanoTime();
            UUID transaction = TerrainJournal.begin(p.serverLevel(), edits, interchange);
            boolean wrote = false;

            try {
               TerrainEdits.write(p.serverLevel(), edits);
               wrote = true;
               store.graph.replace(expected, change.before(), change.after(), p.getUUID(), administrator(p));
            } catch (RuntimeException var19) {
               if (wrote) {
                  TerrainEdits.write(p.serverLevel(), edits.stream().map(TerrainEdits.Delta::reversed).toList());
               }

               if (transaction != null) {
                  TerrainJournal.recover(p.serverLevel(), store);
               }

               throw var19;
            }

            store.workload.wrote(edits.size(), System.nanoTime() - writeStart);
            if (transaction != null) {
               store.lastTerrainTransaction = transaction;
            }

            publishIndex(p, store, change, after, removed, previousTracking, fixtures);
         }
      }
   }

   static void installEstate(
      ServerPlayer p, GraphStorage store, long revision, EditHistory.Change change, List<SpatialRoads.Geometry> after, StreetZone.Lot lot, boolean undo
   ) {
      authorize(p, store, change);
      List<SpatialRoads.Geometry> removed = change.before().stream().map(s -> store.spatial.get(s.edge().id())).toList();
      HashMap<UUID, Set<Long>> tracking = new HashMap<>();

      for (SpatialRoads.Geometry old : removed) {
         tracking.put(old.segment().edge().id(), store.spatial.trackingChunks(old));
      }

      store.graph.replace(revision, change.before(), change.after(), p.getUUID(), administrator(p));
      EstateRoads.parking(store.parking, p.getUUID(), lot, undo);
      publishIndex(p, store, change, after, removed, tracking, false);
   }

   static void installMetroBeds(ServerPlayer p, GraphStorage store, long revision, EditHistory.Change change, List<SpatialRoads.Geometry> after) {
      authorize(p, store, change);
      List<SpatialRoads.Geometry> removed = change.before().stream().map(s -> store.spatial.get(s.edge().id())).toList();
      HashMap<UUID, Set<Long>> tracking = new HashMap<>();

      for (SpatialRoads.Geometry old : removed) {
         tracking.put(old.segment().edge().id(), store.spatial.trackingChunks(old));
      }

      store.graph.replace(revision, change.before(), change.after(), p.getUUID(), administrator(p));
      publishIndex(p, store, change, after, removed, tracking, false);
   }

   private static void publishIndex(
      ServerPlayer p,
      GraphStorage store,
      EditHistory.Change change,
      List<SpatialRoads.Geometry> after,
      List<SpatialRoads.Geometry> removed,
      Map<UUID, Set<Long>> previousTracking,
      boolean fixtures
   ) {
      for (RoadGraph.Segment s : change.before()) {
         store.terrain.remove(s.edge().id());
      }

      store.terrain.putAll(change.next().entries());
      if (fixtures) {
         for (SpatialRoads.Geometry g : after) {
            store.spatial.replaceFixtures(g);
         }
      } else {
         store.spatial.replaceGeometry(removed.stream().map(g -> g.segment().edge().id()).toList(), after);
      }

      List<SpatialRoads.Geometry> changedSigns = fixtures ? List.of() : store.spatial.refreshGuides();
      ContinuousCollision.prepareVehicles(p.serverLevel(), true);
      LinkedHashSet<UUID> publishIds = new LinkedHashSet<>();

      for (SpatialRoads.Geometry g : after) {
         publishIds.add(g.segment().edge().id());
      }

      for (SpatialRoads.Geometry g : changedSigns) {
         publishIds.add(g.segment().edge().id());
      }

      store.setDirty();
      if (fixtures) {
         for (SpatialRoads.Geometry g : after) {
            publishReplacement(p.serverLevel(), g, previousTracking.get(g.segment().edge().id()), store.spatial.trackingChunks(g));
         }
      } else {
         for (SpatialRoads.Geometry old : removed) {
            publish(p.serverLevel(), old, false, previousTracking.get(old.segment().edge().id()));
         }

         for (UUID id : publishIds) {
            SpatialRoads.Geometry current = store.spatial.get(id);
            publish(p.serverLevel(), current, true, store.spatial.trackingChunks(current));
         }
      }
   }

   private static void readRail(ServerPlayer p, EditorServer.RailDraft selection, CompoundTag response, Consumer<List<RailBeds.Bed>> use) {
      ServerLevel level = p.serverLevel();
      UUID id = p.getUUID();
      long policyRevision = BuildPolicy.revision();
      RailSelection.readAll(id, level, selection.pairs()).whenComplete((paths, error) -> level.getServer().execute(() -> {
         if (rails.get(id) == selection && !p.isRemoved() && p.serverLevel() == level) {
            try {
               if (!p.isCreative() || !p.mayBuild()) {
                  throw new IllegalArgumentException("创造模式权限发生变化");
               }

               if (error != null) {
                  throw new IllegalArgumentException(Objects.toString(error.getMessage(), "读取轨道超时"));
               }

               // A rail reply may reach the server after a policy broadcast.
               // This also catches an off/on/off change during a remote read.
               if (policyRevision != BuildPolicy.revision()) {
                  throw new IllegalArgumentException("建造模式已改变，请重新预览铁路路基");
               }
               use.accept(RailBeds.arrange((List<RoadGraph.RailPath>)paths, selection.fittings(), selection.width()));
            } catch (IllegalStateException | IllegalArgumentException var9) {
               response.putBoolean("Error", true);
               response.putString("Text", var9.getMessage());
            }

            EditorNetwork.tell(p, response);
         }
      }));
   }

   static void previewDrawingJob(CompoundTag reply, GraphStorage store, ConstructionJobs.Job job) {
      if (job != null
         && !job.paused
         && job.editRequest == null
         && !job.twoEndedRamp()
         && (job.phase == ConstructionJobs.Phase.PLAN || job.phase == ConstructionJobs.Phase.REVIEW)) {
         Object source = job.terrainPlan != null ? job.terrainPlan.change : job.layout;
         if (job.drawingPreview == null
            || job.drawingPreviewSteps != job.steps.size()
            || job.drawingPreviewSource != source
            || job.drawingPreviewRevision != store.graph.revision()) {
            EditHistory.Change change = job.drawingPreviewChange();
            CompoundTag snapshot = new CompoundTag();
            snapshot.putBoolean("DrawingPreview", true);
            snapshot.putUUID("DrawingPreviewId", UUID.randomUUID());
            HashSet<UUID> removed = new HashSet<>();
            ListTag removal = new ListTag();

            for (RoadGraph.Segment old : change.before()) {
               removed.add(old.edge().id());
               CompoundTag item = new CompoundTag();
               item.putUUID("Id", old.edge().id());
               removal.add(item);
            }

            snapshot.put("Removal", removal);
            LinkedHashMap<UUID, RoadGraph.Node> nodes = new LinkedHashMap<>();
            HashMap<UUID, LinkedHashMap<UUID, RoadGraph.Segment>> arms = new HashMap<>();

            for (RoadGraph.Segment road : change.after()) {
               for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                  nodes.put(node.id(), node);
                  arms.computeIfAbsent(node.id(), keyx -> new LinkedHashMap<>()).put(road.edge().id(), road);
               }
            }

            ArrayList<RoadJunctions.Hub> hubs = new ArrayList<>();

            for (RoadGraph.Node node : nodes.values()) {
               LinkedHashMap<UUID, RoadGraph.Segment> local = arms.get(node.id());

               for (UUID id : store.spatial.incident(node.id())) {
                  if (!removed.contains(id)) {
                     local.putIfAbsent(id, store.graph.segment(id));
                  }
               }

               if (local.size() >= 3) {
                  RoadJunctions.Hub hub = RoadJunctions.hub(node, local.values());
                  if (hub != null) {
                     hubs.add(hub);
                  }
               }
            }

            previewJunctions(snapshot, hubs);
            previewLaneMesh(snapshot, store, change);
            job.drawingPreview = snapshot;
            job.drawingPreviewSteps = job.steps.size();
            job.drawingPreviewSource = source;
            job.drawingPreviewRevision = store.graph.revision();
         }

         for (String key : job.drawingPreview.getAllKeys()) {
            reply.put(key, job.drawingPreview.get(key).copy());
         }
      }
   }

   private static void previewSupports(CompoundTag reply, List<SpatialRoads.Geometry> geometry) {
      ListTag tag = new ListTag();
      int count = 0;

      for (SpatialRoads.Geometry g : geometry) {
         if (g.segment().edge().supports().resolved()) {
            tag.addAll(GraphStorage.writeSegment(g.segment()).getList("BridgePiers", 10));
            count++;
         }
      }

      if (count > 0) {
         reply.put("BridgePiers", tag);
      }

      ListTag cuts = new ListTag();

      for (SpatialRoads.Geometry gx : geometry) {
         if (gx.segment().edge().excavation().resolved()) {
            cuts.add(GraphStorage.writeSegment(gx.segment()));
         }
      }

      if (!cuts.isEmpty()) {
         reply.put("CutPreviews", cuts);
      }
   }

   private static void previewJunctions(CompoundTag reply, List<RoadJunctions.Hub> hubs) {
      ListTag list = new ListTag();
      int count = 0;

      for (RoadJunctions.Hub hub : hubs) {
         CompoundTag node = GraphStorage.point(hub.node().position());
         ListTag turns = new ListTag();

         for (RoadJunctions.Turn t : hub.turns()) {
            if (++count > 200) {
               throw new IllegalArgumentException("路口预览超出单条消息预算");
            }

            CompoundTag tag = new CompoundTag();
            tag.put("From", GraphStorage.point(t.a()));
            tag.put("To", GraphStorage.point(t.b()));
            tag.putString("Move", t.movement());
            turns.add(tag);
         }

         node.put("Turns", turns);
         list.add(node);
      }

      reply.put("Crossings", list);
   }

   static void previewSockets(CompoundTag reply, List<RoadGraph.Segment> after, UUID start, UUID end) {
      ListTag items = new ListTag();
      HashSet<UUID> seen = new HashSet<>();

      for (RoadGraph.Segment s : after) {
         for (RoadGraph.Node n : List.of(s.start(), s.end())) {
            if (n.socket() != null && seen.add(n.id()) && (n.id().equals(start) || n.id().equals(end))) {
               CompoundTag item = GraphStorage.point(n.position());
               String lane = n.socket().lane().startsWith("sr_ramp_") ? "新增外侧车道" : n.socket().lane();
               String text = (n.id().equals(start) ? "汇出" : "汇入") + " · " + lane;
               item.putString("Label", text);
               item.putUUID("Host", n.socket().hostNode());
               items.add(item);
            }
         }
      }

      if (!items.isEmpty()) {
         reply.put("LaneSockets", items);
         reply.putString(
            "Text", "车道连接预览 · " + items.getCompound(0).getString("Label") + (items.size() > 1 ? " / " + items.getCompound(1).getString("Label") : "")
         );
      }
   }

   static void previewToll(CompoundTag reply, GraphStorage store, EditHistory.Change change) {
      reply.putBoolean("TollPreview", true);
      previewLaneMesh(reply, store, change);
      ListTag removal = new ListTag();

      for (RoadGraph.Segment old : change.before()) {
         CompoundTag row = new CompoundTag();
         row.putUUID("Id", old.edge().id());
         removal.add(row);
      }

      reply.put("Removal", removal);
   }

   private static void previewLaneMesh(CompoundTag reply, GraphStorage store, EditHistory.Change change) {
      if (reply.getBoolean("DrawingPreview")
         || !reply.getList("Crossings", 10).isEmpty()
         || reply.contains("LaneSockets")
         || reply.getBoolean("MovedSockets")
         || !change.after()
            .stream()
            .noneMatch(
               sx -> sx.edge().toll() != null
                  || !sx.edge().cycleSpans().isEmpty()
                  || !sx.edge().crossings().isEmpty()
                  || !sx.edge().profile().bridge().equals(BridgeDesign.Settings.DEFAULT)
                  || sx.edge().profile().lighting().side() != StreetLights.Side.OFF
                  || sx.edge().profile().medianConversion() != CrossSection.MedianConversion.OFF
                  || Roundabouts.ring(sx.edge().profile())
                  || !sx.edge().supports().spans().isEmpty()
                  || sx.edge().excavation().resolved()
                  || sx.edge().profile().roadClass() != CrossSection.RoadClass.ORDINARY
                  || sx.edge()
                     .profile()
                     .bands()
                     .stream()
                     .anyMatch(
                        b -> b.tactile()
                           || b.planting() != CrossSection.Planting.NONE
                           || b.kind() == CrossSection.Kind.PLANTING
                           || b.kind() == CrossSection.Kind.BARRIER
                           || b.kind() == CrossSection.Kind.NOISE_WALL
                     )
            )) {
         LinkedHashMap<UUID, RoadGraph.Segment> roads = new LinkedHashMap<>();
         Set<UUID> removed = change.before().stream().map(sx -> sx.edge().id()).collect(Collectors.toSet());

         for (RoadGraph.Segment s : change.after()) {
            roads.put(s.edge().id(), s);
         }

         for (RoadGraph.Segment s : change.after()) {
            for (RoadGraph.Node n : List.of(s.start(), s.end())) {
               if (n.socket() != null) {
                  for (UUID id : store.spatial.incident(n.socket().hostNode())) {
                     if (!removed.contains(id)) {
                        roads.putIfAbsent(id, store.graph.segment(id));
                     }
                  }
               }
            }
         }

         if (!reply.getList("Crossings", 10).isEmpty()) {
            for (RoadGraph.Segment s : change.after()) {
               for (RoadGraph.Node nx : List.of(s.start(), s.end())) {
                  for (UUID idx : store.spatial.incident(nx.id())) {
                     if (!removed.contains(idx)) {
                        roads.putIfAbsent(idx, store.graph.segment(idx));
                     }
                  }
               }
            }
         }

         ListTag mesh = new ListTag();

         for (RoadGraph.Segment s : roads.values()) {
            mesh.add(GraphStorage.writeSegment(s));
         }

         reply.put("LanePreviewRoads", mesh);
         HashSet<UUID> adjacent = new HashSet<>();

         for (RoadGraph.Segment s : roads.values()) {
            for (RoadGraph.Node nx : List.of(s.start(), s.end())) {
               adjacent.addAll(store.spatial.incident(nx.id()));
            }
         }

         adjacent.removeAll(removed);
         adjacent.removeAll(roads.keySet());
         ListTag context = new ListTag();

         for (UUID idxx : adjacent) {
            context.add(GraphStorage.writeSegment(store.graph.segment(idxx)));
         }

         reply.put("LanePreviewContext", context);
      }
   }

   static RampOptions rampOptions(CompoundTag input) {
      if (input == null) {
         return RampOptions.DEFAULT;
      } else {
         try {
            return new RampOptions(
               input.contains("RampExit") ? RampOptions.Exit.valueOf(input.getString("RampExit")) : RampOptions.Exit.DIRECT,
               input.contains("RampEntry") ? RampOptions.Entry.valueOf(input.getString("RampEntry")) : RampOptions.Entry.DIRECT,
               input.contains("RampConnection") ? RampOptions.Connection.valueOf(input.getString("RampConnection")) : RampOptions.Connection.DIRECTIONAL
            );
         } catch (IllegalArgumentException var2) {
            throw new IllegalArgumentException("匝道连接方式无效");
         }
      }
   }

   static LaneJunctions.Choice routePick(GraphStorage store, CompoundTag input, String key) {
      LaneJunctions.Choice choice = pick(store, input, key);
      return choice == null
         ? null
         : RampSections.choice(
            choice, store.graph.segment(choice.road()), rampOptions(input), key.equals("StartPick"), rampSection(input, GraphStorage.readProfile(input))
         );
   }

   static List<RoadGraph.Segment> gradeLaneRoute(GraphStorage store, List<RoadGraph.Segment> route, LaneJunctions.Choice from, LaneJunctions.Choice to) {
      ArrayList<RoadGraph.Segment> selected = new ArrayList<>();

      for (LaneJunctions.Choice pick : new LaneJunctions.Choice[]{from, to}) {
         if (pick != null) {
            RoadGraph.Segment road = store.graph.segment(pick.road());
            if (road != null && !selected.contains(road)) {
               selected.add(road);
            }
         }
      }

      return RoadJunctions.gradeLaneRoute(route, selected, from, to);
   }

   static List<RoadGraph.Segment> rampNeighborhood(
      GraphStorage store, Set<UUID> nearby, LaneJunctions.Choice from, LaneJunctions.Choice to, RampOptions options
   ) {
      LinkedHashSet<UUID> ids = new LinkedHashSet<>(nearby);
      if (options.exit() != RampOptions.Exit.DIRECT || options.entry() != RampOptions.Entry.DIRECT) {
         for (LaneJunctions.Choice pick : new LaneJunctions.Choice[]{from, to}) {
            if (pick != null) {
               RoadGraph.Segment seed = store.graph.segment(pick.road());
               if (seed != null) {
                  ids.addAll(store.spatial.authoredRoad(seed.edge().id()));
               } else {
                  for (RoadGraph.Edge edge : store.graph.edges()) {
                     if (edge.alignment().equals(pick.alignment())) {
                        ids.add(edge.id());
                     }
                  }
               }
            }
         }
      }

      return ids.stream().map(store.graph::segment).filter(Objects::nonNull).toList();
   }

   static void previewRamp(CompoundTag reply, List<RoadGraph.Segment> route, CompoundTag input) {
      ListTag curves = new ListTag();

      for (RoadGraph.Segment road : route) {
         RoadCurve c = road.curve();
         CompoundTag t = new CompoundTag();
         t.put("Start", GraphStorage.point(c.start()));
         t.put("Out", GraphStorage.point(c.out()));
         t.put("In", GraphStorage.point(c.in()));
         t.put("End", GraphStorage.point(c.end()));
         curves.add(t);
      }

      reply.put("RampCurves", curves);
      reply.putBoolean("RampPreview", true);
      if (input != null && input.contains("RampGeneratedVia")) {
         reply.put("RampGeneratedVia", input.get("RampGeneratedVia").copy());
      }
   }

   static LaneJunctions.Choice pick(GraphStorage store, CompoundTag input, String key) {
      LaneJunctions.Choice value = GraphStorage.choice(input, key);
      if (value == null) {
         return null;
      } else {
         RoadGraph.Segment road = store.graph.segment(value.road());
         if (road != null && store.graph.versionOf(value.road()) == value.revision()) {
            return new LaneJunctions.Choice(value.road(), value.lane(), value.side(), value.revision(), road.edge().alignment());
         } else {
            throw new IllegalArgumentException("吸附的道路已改变，请重新点选");
         }
      }
   }

   static EditorServer.Candidate candidate(ServerPlayer player, GraphStorage store, SpatialRoads.Geometry g) {
      return candidate(player, store, g, null, null, false);
   }

   static EditorServer.Candidate candidate(
      ServerPlayer player, GraphStorage store, SpatialRoads.Geometry g, LaneJunctions.Choice from, LaneJunctions.Choice to, boolean singleSide
   ) {
      store.spatial.checkContacts(List.of(g.segment()), from, to);
      ServerLevel level = player.serverLevel();
      UUID id = UUID.randomUUID();
      HashSet<UUID> nearby = new HashSet<>();

      for (long chunk : g.chunks()) {
         nearby.addAll(store.spatial.in(chunk));
      }

      RoadJunctions.Layout layout = RoadJunctions.connect(
         g.segment(), nearby.stream().map(key -> store.graph.segment(key)).toList(), true, true, from, to, singleSide
      );

      for (RoadGraph.Segment old : layout.before()) {
         requireOwner(player, old);
      }

      EditHistory.Change base = planStructures(level, store, new EditHistory.Change(id, layout.before(), layout.after()));
      List<SpatialRoads.Geometry> after;
      if (base.after().size() == 1 && base.after().get(0) == g.segment()) {
         authorize(player, store, base);
         store.spatial.validate(g);
         after = List.of(g);
      } else {
         after = validateChange(player, store, base);
      }

      EditHistory.Change change = TerrainEdits.prepare(player, store, base, after);
      ArrayList<RoadJunctions.Hub> hubs = new ArrayList<>();

      for (RoadGraph.Node n : layout.junctions()) {
         LinkedHashMap<UUID, RoadGraph.Segment> arms = new LinkedHashMap<>();

         for (UUID key : nearby) {
            RoadGraph.Segment s = store.graph.segment(key);
            if ((s.start().id().equals(n.id()) || s.end().id().equals(n.id())) && !layout.before().contains(s)) {
               arms.put(key, s);
            }
         }

         for (RoadGraph.Segment s : layout.after()) {
            if (s.start().id().equals(n.id()) || s.end().id().equals(n.id())) {
               arms.put(s.edge().id(), s);
            }
         }

         RoadJunctions.Hub hub = RoadJunctions.hub(n, arms.values());
         if (hub != null) {
            hubs.add(hub);
         }
      }

      return new EditorServer.Candidate(
         id, level, store.graph.revision(), g, change, after, ContinuousCollision.snapshot(level, after), layout.end(), List.copyOf(hubs)
      );
   }

   private static EditHistory.Change recheck(
      ServerPlayer player, GraphStorage store, EditHistory.Change change, List<SpatialRoads.Geometry> geometry, Map<Long, Long> snapshot
   ) {
      if (InterchangeAttributes.only(change)) {
         for (SpatialRoads.Geometry g : geometry) {
            checkArea(player, g, false);
         }
      } else if (FixtureEdits.onlyFixtures(change)) {
         FixtureEdits.validate(player, store, change, geometry);
      } else {
         for (SpatialRoads.Geometry g : geometry) {
            checkArea(player, g);
         }

         if (!LaneMarkingEdit.onlyMarkings(change) && !ContinuousCollision.current(player.serverLevel(), snapshot)) {
            ExcavationSurvey.verify(player.serverLevel(), store, change);
            BridgeFoundations.verifyExposure(player.serverLevel(), change, geometry);
            EditHistory.Change updated = TerrainEdits.prepare(player, store, change, geometry);
            if (!updated.next().equals(change.next()) || !updated.shared().equals(change.shared()) || !updated.previous().equals(change.previous())) {
               if(!TerrainResurvey.refreshable(change,updated))throw TerrainResurvey.changed(change,updated);
               return updated;
            }
         }
      }
      return change;
   }

   static void finish(ServerPlayer player, EditorServer.Candidate c, GraphStorage store, CompoundTag response) {
      if (c.geometry().segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP) {
         NewRampPolicy.requireRoads(c.change().before());
         NewRampPolicy.requireRoads(c.change().after());
      }

      EditHistory.Change reviewed=recheck(player, store, c.change(), c.after(), c.terrainSnapshot());
      applyChange(player, store, c.revision(), reviewed, c.after());
      store.history.record(player.getUUID(), reviewed);
      checkpoint(player, reviewed);
      response.put("End", GraphStorage.point(c.end().position()));
      response.putUUID("EndId", c.end().id());
      response.putString("Text", "道路已建成");
   }

   private static Point3 point(ServerPlayer player, CompoundTag t, String key) {
      Point3 p = GraphStorage.point(t.getCompound(key));
      checkPoint(player, p);
      return p;
   }

   static void checkPoint(ServerPlayer player, Point3 p) {
      if (Math.abs(p.x()) > 2.9999984E7
         || Math.abs(p.z()) > 2.9999984E7
         || p.y() < player.level().getMinBuildHeight()
         || p.y() >= player.level().getMaxBuildHeight()
         || !player.level().getWorldBorder().isWithinBounds(BlockPos.containing(p.x(), p.y(), p.z()))) {
         throw new IllegalArgumentException("坐标超出世界范围");
      }
   }

   static void checkArea(ServerPlayer player, SpatialRoads.Geometry g) {
      checkArea(player, g, true);
   }

   private static void checkArea(ServerPlayer player, SpatialRoads.Geometry g, boolean loaded) {
      ServerLevel level = player.serverLevel();
      int y = (int)Math.floor(g.segment().start().position().y()) - 1;

      for (Footprint.Cell c : g.cells()) {
         BlockPos pos = new BlockPos(c.x(), y, c.z());
         if (!level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(player, pos)) {
            throw new IllegalArgumentException("影响范围包含受保护位置或超出世界边界");
         }

         if (loaded && !level.hasChunkAt(pos)) {
            throw new BuildWorkload.NeedsChunks(pos);
         }
      }
   }

   static void checkGround(ServerPlayer player, SpatialRoads.Geometry g) {
      checkArea(player, g);
      ServerLevel level = player.serverLevel();
      RoadGraph.Segment s = g.segment();
      double y = s.start().position().y();
      boolean flat = Math.rint(y) == y && s.end().position().y() == y && s.edge().out().y() == y && s.edge().in().y() == y;
      if (flat && s.edge().structure() != RoadGraph.Structure.ELEVATED && s.edge().rail().sources().isEmpty()) {
         double clearance = s.edge().clearance();
         if (y + clearance > level.getMaxBuildHeight()) {
            throw new IllegalArgumentException("净空超出世界高度");
         } else {
            for (Footprint.Cell c : g.cells()) {
               BlockPos p = new BlockPos(c.x(), (int)y - 1, c.z());
               if (s.edge().structure() == RoadGraph.Structure.GROUND
                  && !ForceBuild.enabled() && !Block.isShapeFullBlock(RoadCollisionBlocks.terrain(level, p).getCollisionShape(level, p))) {
                  throw new IllegalArgumentException("此处缺少完整地面承载：" + p.toShortString());
               }

               for (int h = 1; h <= Math.ceil(clearance); h++) {
                  BlockPos pos = p.above(h);
                  VoxelShape shape = RoadCollisionBlocks.terrain(level, pos).getCollisionShape(level, pos);
                  if (!shape.isEmpty() && h - 1 + shape.min(Axis.Y) < clearance && !ForceBuild.enabled()) {
                     throw new IllegalArgumentException("地形净空不足：" + pos.toShortString());
                  }
               }
            }
         }
      } else {
         checkDeckTerrain(player, g);
      }
   }

   private static void checkDeckTerrain(ServerPlayer player, SpatialRoads.Geometry g) {
      ServerLevel level = player.serverLevel();
      double clearance = g.segment().edge().clearance();

      for (Footprint.Cell cell : g.cells()) {
         for (RoadEnvelope.Deck face : g.decks()) {
            double[] range = face.heights(cell.x(), cell.z(), cell.x() + 1, cell.z() + 1);
            if (range != null) {
               if (range[1] + clearance > level.getMaxBuildHeight() || range[0] < level.getMinBuildHeight()) {
                  throw new IllegalArgumentException("道路通行空间超出世界高度");
               }

               for (int y = (int)Math.floor(range[0]); y < (int)Math.ceil(range[1] + clearance); y++) {
                  BlockPos pos = new BlockPos(cell.x(), y, cell.z());
                  if (g.segment().edge().rail().sources().isEmpty() && g.segment().edge().crossings().isEmpty()
                     || !RailSelection.preserve(RoadCollisionBlocks.terrain(level, pos).getBlock())) {
                     VoxelShape shape = RoadCollisionBlocks.terrain(level, pos).getCollisionShape(level, pos);

                     for (AABB bounds : shape.toAabbs()) {
                        AABB box = bounds.move(pos);
                        double[] h = face.heights(box.minX, box.minZ, box.maxX, box.maxZ);
                        if (h != null && box.maxY > h[0] + 1.0E-7 && box.minY < h[1] + clearance - 1.0E-7 && !ForceBuild.enabled()) {
                           throw new IllegalArgumentException("道路或通行净空与方块相交：" + pos.toShortString());
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static void change(ServerPlayer player, SpatialRoads.Geometry g, boolean add) {
      CompoundTag t = EditorNetwork.message(add ? "surface" : "remove");
      if (add) {
         t.put("Segment", GraphStorage.writeSegment(g.presented()));
         t.putLong("Version", GraphStorage.in(player.serverLevel()).graph.versionOf(g.segment().edge().id()));
      } else {
         t.putUUID("Id", g.segment().edge().id());
      }

      EditorNetwork.tell(player, t);
   }

   private static void publish(ServerLevel level, SpatialRoads.Geometry g, boolean add, Set<Long> chunks) {
      for (ServerPlayer player : level.players()) {
         if (!Collections.disjoint(watches.getOrDefault(player.getUUID(), Set.of()), chunks) || EditorChunkView.watches(player.getUUID(), chunks)) {
            change(player, g, add);
         }
      }
   }

   private static void publishReplacement(ServerLevel level, SpatialRoads.Geometry geometry, Set<Long> before, Set<Long> after) {
      for (ServerPlayer player : level.players()) {
         Set<Long> watched = watches.getOrDefault(player.getUUID(), Set.of());
         boolean now = !Collections.disjoint(watched, after) || EditorChunkView.watches(player.getUUID(), after);
         boolean old = !Collections.disjoint(watched, before) || EditorChunkView.watches(player.getUUID(), before);
         if (now) {
            change(player, geometry, true);
         } else if (old) {
            change(player, geometry, false);
         }
      }
   }

   @SubscribeEvent
   public static void tickLevel(LevelTickEvent event) {
      if (event.level instanceof ServerLevel level) {
         GraphStorage store = GraphStorage.in(level);
         if (event.phase == Phase.END) {
            ContinuousCollision.prepareVehicles(level);

            for (ServerPlayer p : level.players()) {
               EditorChunkView.tick(p, watches.getOrDefault(p.getUUID(), Set.of()));
            }

            if (!store.zones.installing() && !store.metro.installing()) {
               VegetationRemoval.tick(level, store);
            }
            if (!VegetationRemoval.installing(level) && !store.zones.installing()) {
               store.metro.tick(level, store);
            }

            if (!VegetationRemoval.installing(level) && !store.metro.installing()) {
               if (!store.zones.installing()) {
                  store.jobs.tick(level, store);
                  store.parking.tick(level, store);
               }

               StreetZone.tick(level, store);
               store.zones.tick(level, store);
            }

            StreetDecorStore.server(level).tickGates(level);
            store.gates.tick(level, store);
            store.access.tick(level, store);
            if (store.history.retentionChanged || store.jobs.retentionChanged) {
               HistoryRetention.trimWorld(level.getServer());
            }
         }
      }
   }

   static boolean watching(ServerPlayer player, long chunk) {
      return watches.getOrDefault(player.getUUID(), Set.of()).contains(chunk) || EditorChunkView.watches(player.getUUID(), chunk);
   }

   static void cameraAdded(ServerPlayer p, long key, Set<Long> normal, Set<Long> extra) {
      if (!normal.contains(key)) {
         StreetDecorStore.tracking(p, key, true);
      }

      SpatialRoads index = GraphStorage.in(p.serverLevel()).spatial;

      for (UUID id : index.in(key)) {
         if (Collections.disjoint(normal, index.trackingChunks(index.get(id)))
            && index.trackingChunks(index.get(id)).stream().noneMatch(k -> k != key && extra.contains(k))) {
            change(p, index.get(id), true);
         }
      }
   }

   static void cameraRemoved(ServerPlayer p, long key, Set<Long> normal, Set<Long> extra) {
      if (!normal.contains(key)) {
         StreetDecorStore.tracking(p, key, false);
      }

      SpatialRoads index = GraphStorage.in(p.serverLevel()).spatial;

      for (UUID id : index.in(key)) {
         if (Collections.disjoint(normal, index.trackingChunks(index.get(id))) && Collections.disjoint(extra, index.trackingChunks(index.get(id)))) {
            change(p, index.get(id), false);
         }
      }
   }

   @SubscribeEvent
   public static void watch(Watch event) {
      ServerPlayer p = event.getPlayer();
      Set<Long> set = watches.computeIfAbsent(p.getUUID(), idx -> new HashSet<>());
      long chunk = event.getPos().toLong();
      SpatialRoads index = GraphStorage.in(event.getLevel()).spatial;

      for (UUID id : index.in(chunk)) {
         if (Collections.disjoint(set, index.trackingChunks(index.get(id)))) {
            change(p, index.get(id), true);
         }
      }

      set.add(chunk);
      if (!EditorChunkView.watches(p.getUUID(), chunk)) {
         StreetDecorStore.tracking(p, chunk, true);
      }
   }

   @SubscribeEvent
   public static void unwatch(UnWatch event) {
      ServerPlayer p = event.getPlayer();
      Set<Long> set = watches.get(p.getUUID());
      if (set != null) {
         long chunk = event.getPos().toLong();
         set.remove(chunk);
         if (!EditorChunkView.watches(p.getUUID(), chunk)) {
            StreetDecorStore.tracking(p, chunk, false);
         }

         SpatialRoads index = GraphStorage.in(event.getLevel()).spatial;

         for (UUID id : index.in(chunk)) {
            if (Collections.disjoint(set, index.trackingChunks(index.get(id))) && !EditorChunkView.watches(p.getUUID(), index.trackingChunks(index.get(id)))) {
               change(p, index.get(id), false);
            }
         }
      }
   }

   private static void forget(UUID id) {
      EditorNetwork.forgetPreviews(id);
      SignTextEdits.forget(id);
      EditorChunkView.forget(id);
      plans.remove(id);
      batches.remove(id);
      watches.remove(id);
      rails.remove(id);
      RailSelection.cancel(id);
   }

   @SubscribeEvent
   public static void startPolicy(net.minecraftforge.event.server.ServerStartedEvent event) {
      BuildPolicy.load(event.getServer());
   }

   @SubscribeEvent
   public static void joinPolicy(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) BuildPolicy.sync(player, false);
   }

   @SubscribeEvent
   public static void policyPermissions(net.minecraftforge.event.entity.player.PermissionsChangedEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) {
         // Forge fires before the permission update. Re-read the effective
         // authority on the next server task, including cancelled updates.
         var server = player.server;
         server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> {
            if (server.getPlayerList().getPlayer(player.getUUID()) == player) BuildPolicy.sync(player, false);
         }));
      }
   }

   @SubscribeEvent
   public static void logout(PlayerLoggedOutEvent e) {
      forget(e.getEntity().getUUID());
   }

   @SubscribeEvent
   public static void dimension(PlayerChangedDimensionEvent e) {
      forget(e.getEntity().getUUID());
      if (e.getEntity() instanceof ServerPlayer player) BuildPolicy.sync(player, false);
   }

   @SubscribeEvent
   public static void saveChunk(Save event) {
      TerrainJournal.markSnapshot(event);
   }

   @SubscribeEvent
   public static void unloadLevel(Unload event) {
      if (event.getLevel() instanceof ServerLevel level) {
         VegetationRemoval.forget(level);
         TerrainJournal.forget(level);
      }
   }

   @SubscribeEvent
   public static void stopping(ServerStoppingEvent e) {
      for (ServerLevel level : e.getServer().getAllLevels()) {
         try {
            TerrainJournal.finishQueued(level);
         } catch (IllegalStateException var4) {
            LogUtils.getLogger().error("Retaining road journal for recovery on next world load", var4);
         }
      }
   }

   @SubscribeEvent
   public static void stop(ServerStoppedEvent e) {
      ForceBuild.synchronize(false);
      CustomBuildings.stop();
      EditorNetwork.clearPreviews();
      SignTextEdits.clear();
      EditorChunkView.clear();
      plans.clear();
      batches.clear();
      watches.clear();

      for (UUID id : rails.keySet()) {
         RailSelection.cancel(id);
      }

      rails.clear();
   }

   private EditorServer() {
   }

   private record Batch(
      UUID token,
      long revision,
      ServerLevel level,
      EditHistory.Change change,
      List<SpatialRoads.Geometry> after,
      Map<Long, Long> terrainSnapshot,
      String operation
   ) {
   }

   record Candidate(
      UUID token,
      ServerLevel level,
      long revision,
      SpatialRoads.Geometry geometry,
      EditHistory.Change change,
      List<SpatialRoads.Geometry> after,
      Map<Long, Long> terrainSnapshot,
      RoadGraph.Node end,
      List<RoadJunctions.Hub> junctions
   ) {
   }

   static final class ChangeValidation {
      final ServerPlayer player;
      final GraphStorage store;
      final EditHistory.Change change;
      final long revision;
      private final Set<UUID> excluding = new HashSet<>();
      private final Set<UUID> transferAlignments = new HashSet<>();
      private final List<SpatialRoads.Geometry> geometry = new ArrayList<>();
      private final Map<UUID, List<SpatialRoads.Geometry>> joins = new HashMap<>();
      private final Map<UUID, List<SpatialRoads.Geometry>> attached = new HashMap<>();
      private final SpatialRoads inside = new SpatialRoads();
      private final SpatialRoads.Report reporter;
      private final SpatialRoads.Neighbors near;
      private final Function<SpatialRoads.Geometry, List<RoadEnvelope.Deck>> pavement;
      private SpatialRoads.ValidationSession session;
      private List<SpatialRoads.Geometry> ready;
      private int phase;
      private int index;
      private int progress;
      private boolean mouthChanged;

      ChangeValidation(ServerPlayer player, final GraphStorage store, EditHistory.Change change, SpatialRoads.Report report) {
         this.player = player;
         this.store = store;
         this.change = change;
         this.revision = store.graph.revision();
         this.reporter = report == null ? SpatialRoads.REJECT : report;
         EditorServer.authorize(player, store, change);

         for (RoadGraph.Segment old : change.before()) {
            if (!old.equals(store.graph.segment(old.edge().id()))) {
               throw new IllegalArgumentException("路段已被修改");
            }

            EditorServer.checkArea(player, store.spatial.get(old.edge().id()));
            this.excluding.add(old.edge().id());
         }

         EditorServer.validateLaneSockets(store, change, this.excluding);
         this.near = new SpatialRoads.Neighbors() {
            @Override
            public List<SpatialRoads.Geometry> at(UUID node) {
               ArrayList<SpatialRoads.Geometry> peers = new ArrayList<>(ChangeValidation.this.joins.getOrDefault(node, List.of()));

               for (UUID id : store.spatial.incident(node)) {
                  if (!ChangeValidation.this.excluding.contains(id)) {
                     peers.add(store.spatial.get(id));
                  }
               }

               return peers;
            }

            @Override
            public List<SpatialRoads.Geometry> attached(UUID node) {
               ArrayList<SpatialRoads.Geometry> peers = new ArrayList<>(ChangeValidation.this.attached.getOrDefault(node, List.of()));

               for (UUID id : store.spatial.attachedAt(node)) {
                  if (!ChangeValidation.this.excluding.contains(id)) {
                     peers.add(store.spatial.get(id));
                  }
               }

               return peers;
            }

            @Override
            public boolean transfers(UUID alignment) {
               return ChangeValidation.this.transferAlignments.contains(alignment) || store.spatial.hasLaneTransfers(alignment);
            }
         };
         this.pavement = new Function<SpatialRoads.Geometry, List<RoadEnvelope.Deck>>() {
            SpatialRoads projected;

            public List<RoadEnvelope.Deck> apply(SpatialRoads.Geometry g) {
               if (this.projected == null) {
                  this.projected = store.spatial.planningCopy();
                  this.projected.replaceGeometry(ChangeValidation.this.excluding, ChangeValidation.this.geometry);
               }

               return this.projected.solid(g.segment().edge().id());
            }
         };
      }

      int progress() {
         return this.progress;
      }

      private void indexGeometry() {
         this.joins.clear();
         this.attached.clear();

         for (SpatialRoads.Geometry g : this.geometry) {
            for (RoadGraph.Node n : List.of(g.segment().start(), g.segment().end())) {
               this.joins.computeIfAbsent(n.id(), k -> new ArrayList<>()).add(g);
               if (n.socket() != null) {
                  this.attached.computeIfAbsent(n.socket().hostNode(), k -> new ArrayList<>()).add(g);
               }
            }
         }
      }

      boolean advance() {
         LatestPreviewWork.check();
         if (this.store.graph.revision() != this.revision) {
            throw new IllegalStateException("路网在净空校验期间已变化，请重新预览");
         } else if (this.ready != null) {
            return true;
         } else if (this.phase != 0) {
            if (this.phase == 1) {
               if (this.index < this.geometry.size()) {
                  SpatialRoads.Geometry source = this.geometry.get(this.index);
                  SpatialRoads.Geometry shaped = SpatialRoads.mouthGeometry(source, this.near);
                  if (shaped != source) {
                     this.geometry.set(this.index, shaped);
                     this.mouthChanged = true;
                  }

                  this.index++;
                  this.progress++;
                  return false;
               } else {
                  if (this.mouthChanged) {
                     this.indexGeometry();
                  }

                  this.session = new SpatialRoads.ValidationSession(this.near, this.geometry);
                  this.phase = 2;
                  this.index = 0;
                  this.progress++;
                  return false;
               }
            } else {
               if (this.index < this.geometry.size()) {
                  SpatialRoads.Geometry g = this.geometry.get(this.index);
                  this.store.spatial.validate(g, this.excluding, this.reporter, this.pavement, this.session);
                  this.inside.validate(g, Set.of(), this.reporter, this.pavement, this.session);
                  EditorServer.checkArea(this.player, g);
                  this.inside.addForValidation(g);
                  this.index++;
                  this.progress++;
                  if (this.index < this.geometry.size()) {
                     return false;
                  }
               }

               this.ready = List.copyOf(this.geometry);
               return true;
            }
         } else if (this.index < this.change.after().size()) {
            RoadGraph.Segment s = this.change.after().get(this.index);

            for (Point3 point : List.of(s.start().position(), s.end().position(), s.edge().out(), s.edge().in())) {
               EditorServer.checkPoint(this.player, point);
            }

            this.geometry.add(SpatialRoads.Geometry.of(s, this.store.spatial.guided(s)));
            this.index++;
            this.progress++;
            return false;
         } else {
            this.indexGeometry();

            for (Entry<UUID, List<SpatialRoads.Geometry>> entry : this.attached.entrySet()) {
               for (SpatialRoads.Geometry branch : entry.getValue()) {
                  for (RoadGraph.Node socket : List.of(branch.segment().start(), branch.segment().end())) {
                     if (socket.socket() != null && socket.socket().hostNode().equals(entry.getKey())) {
                        for (SpatialRoads.Geometry host : this.near.at(entry.getKey())) {
                           RoadGraph.Segment road = host.segment();
                           if (LaneJunctions.attached(socket, road)) {
                              LaneTapers.Lane lane = LaneTapers.lanes(road.edge().profile())
                                 .stream()
                                 .filter(l -> l.id().equals(socket.socket().lane()))
                                 .findFirst()
                                 .orElse(null);
                              if (lane != null
                                 && (
                                    branch.segment().edge().ordinaryGradeConnection()
                                       || !RampOptions.outer(new LaneJunctions.Target(road, lane, road.start().id().equals(entry.getKey()) ? 0.0 : 1.0, 0.0, 0))
                                 )) {
                                 this.transferAlignments.add(road.edge().alignment());
                              }
                           }
                        }
                     }
                  }
               }
            }

            this.phase = 1;
            this.index = 0;
            this.progress++;
            return false;
         }
      }

      List<SpatialRoads.Geometry> result() {
         if (this.ready == null) {
            throw new IllegalStateException("道路净空校验尚未完成");
         } else {
            return this.ready;
         }
      }
   }

   private record RailDraft(UUID sequence, List<RailSelection.Pair> pairs, RailFittings fittings, double width) {
   }
}
