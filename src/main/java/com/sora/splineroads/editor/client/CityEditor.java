package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.ForceBuild;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import com.sora.splineroads.editor.ClientRoadMaps;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.RoadAccess;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.editor.StreetDecorStore;
import com.sora.splineroads.editor.TollGates;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.BridgeDesign;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.CycleUnderpass;
import com.sora.splineroads.graph.FacilityTransform;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.JunctionFaces;
import com.sora.splineroads.graph.JunctionFurniture;
import com.sora.splineroads.graph.JunctionMarkings;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.LaneTransfers;
import com.sora.splineroads.graph.PlantingPavement;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailCrossings;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.SlowCrossings;
import com.sora.splineroads.graph.StreetLights;
import com.sora.splineroads.graph.TollFurniture;
import com.sora.splineroads.graph.TollStation;
import com.sora.splineroads.graph.TrafficSignals;
import com.sora.splineroads.graph.TunnelRoofContact;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongToIntFunction;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Font.DisplayMode;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.FogRenderer.FogMode;
import net.minecraft.client.renderer.MultiBufferSource.BufferSource;

import net.minecraft.client.renderer.RenderType.CompositeState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage;
import net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles;
import net.neoforged.neoforge.client.event.ViewportEvent.RenderFog;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.EventBusSubscriber.Bus;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

@EventBusSubscriber(modid = "splineroads", value = Dist.CLIENT)
public final class CityEditor {
   static final KeyMapping OPEN = new KeyMapping("key.splineroads.editor", 80, "key.categories.splineroads");
   private static final ResourceLocation ASPHALT = ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/asphalt.png");
   static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png");
   private static final ThreadLocal<Map<CityEditor.MaterialKey, CityEditor.Appearance>> backgroundAppearances = new ThreadLocal<>();
   private static final List<?> NO_PREVIEW_BOUNDARY = List.of();
   private static Map<Long, CityEditor.Region> regions = Map.of();
   private static List<CityEditor.Region> nearbyInterchanges = List.of();
   private static StaticVisibilityIndex<CityEditor.Region> regionVisibility = new StaticVisibilityIndex<>();
   private static final List<CityEditor.Region> visibleWorldRegions = new ArrayList<>();
   private static final List<CityEditor.Region> pendingWorldRegions = new ArrayList<>();
   private static final Set<CityEditor.Region> buildingRegions = Collections.newSetFromMap(new IdentityHashMap<>());
   private static final RegionBuildBudget worldBuildBudget = new RegionBuildBudget();
   private static long worldBuildFrame;
   static int visibleRegionCount;
   static int pendingRegionBuilds;
   static int pendingColdRegionBuilds;
   static int regionBuildsThisFrame;
   static long oldestPendingRegionFrames;
   static long regionBuildNanos;
   private static Set<CityEditor.Surface> dynamicSurfaces = Set.of();
   private static boolean checkRemovedHubs;
   private static final Map<UUID, CityEditor.HubMesh> hubMeshes = new HashMap<>();
   private static final StaticVisibilityIndex<CityEditor.HubMesh> hubVisibility = new StaticVisibilityIndex<>();
   private static Map<UUID, CityEditor.Surface> visible = Map.of();
   private static RoadStream roadStream = new RoadStream();
   private static final Deque<Iterator<CityEditor.Surface>> retiredSurfaces = new ArrayDeque<>();
   private static final Deque<Iterator<CityEditor.Region>> retiredRegions = new ArrayDeque<>();
   private static final Deque<Iterator<CityEditor.Region>> replacedRegions = new ArrayDeque<>();
   private static final Deque<RegionWork> retiredWorks = new ArrayDeque<>();
   static long streamMainNanos;
   static long streamMainMaxNanos;
   static long streamWorkerNanos;
   static long streamPublishedRoads;
   static long streamPublishedBatches;
   static long streamCancelled;
   static long boundaryCaptureNanos;
   static long boundaryCaptureMaxNanos;
   static long regionWorkerNanos;
   static long regionUploadNanos;
   static long regionUploadMaxNanos;
   static int streamPending;
   private static Object lastLevel;
   private static int previewRelightCursor;
   private static boolean meshesUseShaderPack;
   static long drawPrepareNanos;
   static long drawSubmitNanos;
   private static BufferSource previewBatches;
   private static final SignTextLayout signLayouts = new SignTextLayout();
   private static final SignTextLayout junctionLayouts = new SignTextLayout();
   private static final TickPositionLightCache signLighting = new TickPositionLightCache();
   private static final MutableBlockPos signLightPosition = new MutableBlockPos();
   private static final LongToIntFunction readSignLight = position -> {
      signLightPosition.set(position);
      return LevelRenderer.getLightColor(Minecraft.getInstance().level, signLightPosition);
   };
   private static final Matrix4f signPose = new Matrix4f();
   private static final Function<String, SignTextLayout.Label> prepareSign = CityEditor::prepareSign;
   private static final Function<String, SignTextLayout.Label> prepareJunction = text -> SignTextLayout.measure(
      EditorStyle.font(), EditorStyle.styled(text).getVisualOrderText()
   );
   private static final Map<RoadFixtures.Surface, ResourceLocation> MATERIALS = materials();
   private static final FixtureQuad.VertexSink FIXTURE_VERTEX = CityEditor::fixtureVertex;
   private static final Map<String, RoadFixtures.Surface> SAVED_FIXTURES = savedFixtures();

   public static boolean shaderPackActive() {
      return RoadMesh.shaderPackActive();
   }

   static void backgroundAppearances(Map<CityEditor.MaterialKey, CityEditor.Appearance> values) {
      if (values == null) {
         backgroundAppearances.remove();
      } else {
         backgroundAppearances.set(values);
      }
   }

   static CityEditor.RenderRoad captureRoad(CityEditor.Surface surface, ClientLevel level) {
      long started = System.nanoTime();
      List<BoundaryMesh.Face> boundary = ContinuousCollision.boundary(level, surface.segment().edge().id());
      long elapsed = System.nanoTime() - started;
      boundaryCaptureNanos += elapsed;
      boundaryCaptureMaxNanos = Math.max(boundaryCaptureMaxNanos, elapsed);
      return new CityEditor.RenderRoad(surface.streamedRoad(), boundary);
   }

   static List<CityEditor.MaterialKey> materialKeys(List<CityEditor.RenderRoad> roads, BooleanSupplier cancelled) {
      LinkedHashSet<CityEditor.MaterialKey> result = new LinkedHashSet<>();

      for (CityEditor.RenderRoad input : roads) {
         if (cancelled.getAsBoolean()) {
            throw new CancellationException();
         }

         SpatialRoads.ClientRoad road = input.road();
         RoadGraph.Segment segment = road.segment();
         RoadGraph.Edge edge = segment.edge();
         RoadForm form = edge.surfaceForm();
         HashSet<String> materials = new HashSet<>();
         if (form == null || !form.classic() && form.faces().isEmpty()) {
            if (road.surface() != null) {
               for (JunctionFaces.Quad quad : road.surface().quads()) {
                  if (quad.layer() != JunctionFaces.Layer.PAINT && !quad.material().isEmpty() && materials.add(quad.material())) {
                     result.add(new CityEditor.MaterialKey(quad.material(), quad.a()));
                  }
               }
            } else {
               RoadRibbon path = road.path();
               CrossSection profile = edge.profile();
               List<RoadRibbon.Station> stations = renderStations(path, profile, edge.excavation().spans().stream().anyMatch(RoadCut.Span::roof));

               for (PlantingPavement cut : road.paving()) {
                  if (materials.add(cut.paving())) {
                     result.add(new CityEditor.MaterialKey(cut.paving(), stations.get(0).center()));
                  }
               }

               double from = -profile.width() / 2.0;

               for (CrossSection.Band band : profile.bands()) {
                  double at = from + band.width() / 2.0;
                  from += band.width();

                  for (int i = 1; i < stations.size(); i++) {
                     String id = path.surfaceMaterial(band, (stations.get(i - 1).length() + stations.get(i).length()) / 2.0, at);
                     if (materials.add(id)) {
                        result.add(new CityEditor.MaterialKey(id, stations.get(0).center()));
                     }
                  }
               }
            }
         } else {
            for (RoadForm.Face face : form.faces()) {
               if (!RoadPaint.savedPaint(face)) {
                  String id = RoadForm.displayMaterial(face);
                  if (id.isEmpty()) {
                     id = face.layer() == RoadForm.Layer.DECK ? "splineroads:road/asphalt" : "minecraft:smooth_stone";
                  }

                  if (materials.add(id)) {
                     result.add(new CityEditor.MaterialKey(id, segment.start().position()));
                  }
               }
            }
         }

         materials.clear();

         for (BoundaryMesh.Face facex : input.boundary()) {
            if (materials.add(facex.material())) {
               result.add(new CityEditor.MaterialKey(facex.material(), facex.a()));
            }
         }
      }

      return List.copyOf(result);
   }

   static CityEditor.Appearance resolveMaterial(CityEditor.MaterialKey key) {
      return appearance(key.material(), key.position());
   }

   static Map<ResourceLocation, RenderType> materialTypes(Collection<CityEditor.Appearance> materials) {
      CityEditor.RenderMaterials.initialize();
      HashMap<ResourceLocation, RenderType> result = new HashMap<>();
      result.put(ASPHALT, RoadMesh.cutout(ASPHALT));
      result.put(WHITE, RoadMesh.cutout(WHITE));

      for (ResourceLocation texture : MATERIALS.values()) {
         result.put(texture, RoadMesh.cutout(texture));
      }

      for (CityEditor.Appearance material : materials) {
         result.put(material.texture(), RoadMesh.cutout(material.texture()));
      }

      return Map.copyOf(result);
   }

   static void emitRoad(CityEditor.RenderRoad input, RoadMesh surface, RoadMesh paint) {
      SpatialRoads.ClientRoad road = input.road();
      CityEditor.Surface s = new CityEditor.Surface(road.segment(), road.full(), 0L);
      s.prepared(road);
      JunctionSurface mouth = road.surface() == null ? null : new JunctionSurface(road.surface());
      if (surface != null) {
         staticGeometry(surface.local, surface, s, road.path(), mouth, false, false, List.of(), road.crossings(), input.boundary(), road.fixtures(), 16316660);
      }

      if (paint != null) {
         drawRoadDetail(paint.local, paint, s, mouth, road.paint(), road.path());
      }
   }

   private static void queueWorldRegions(ClientLevel level, long epoch, double pixelScale, Frustum frustum, Matrix4f view, Vec3 eye, RoadMesh.Batches draws) {
      worldBuildBudget.begin();
      visibleWorldRegions.clear();
      pendingWorldRegions.clear();
      regionVisibility.visit(regions.values(), regionx -> regionx.bounds, frustum::isVisible, regionx -> {
         visibleWorldRegions.add(regionx);
         return 0;
      });

      for (CityEditor.Region region : visibleWorldRegions) {
         region.viewDistanceSquared = region.bounds.distanceToSqr(eye);
         region.lastVisibleFrame = worldBuildFrame;
         region.drawPaint = region.viewDistanceSquared * pixelScale <= region.resolution * region.resolution;
         if (region.epoch != epoch || region.needsBuild()) {
            if (region.buildQueuedAt == 0L) {
               region.buildQueuedAt = worldBuildFrame;
            }

            pendingWorldRegions.add(region);
         }
      }

      boolean drainFirst = worldBuildFrame % 8L != 0L;
      pendingWorldRegions.sort(
         (a, b) -> {
            if (drainFirst) {
               boolean left = a.work != null && a.work.ownsUploadSlot();
               boolean right = b.work != null && b.work.ownsUploadSlot();
               if (left != right) {
                  return left ? -1 : 1;
               }
            }

            return RegionBuildBudget.compare(
               worldBuildFrame, a.buildQueuedAt, a.buildAttemptFrame, a.viewDistanceSquared, b.buildQueuedAt, b.buildAttemptFrame, b.viewDistanceSquared
            );
         }
      );

      for (CityEditor.Region regionx : pendingWorldRegions) {
         if ((regionx.work == null || !regionx.work.interchange || !regionx.needsBuild() || regionx.work.readyToResume()) && !worldBuildBudget.advance(() -> {
            regionx.buildAttemptFrame = worldBuildFrame;
            regionx.prepare(level, epoch, regionx.drawPaint, worldBuildFrame, worldBuildBudget.deadline());
            if (regionx.needsBuild()) {
               regionx.build(level, worldBuildBudget.deadline());
            }
         })) {
            break;
         }
      }

      boolean progress = true;

      while (progress && System.nanoTime() < worldBuildBudget.deadline()) {
         progress = false;

         for (CityEditor.Region regionxx : pendingWorldRegions) {
            if (regionxx.work != null && regionxx.buildAttemptFrame == worldBuildFrame && regionxx.needsBuild() && regionxx.work.readyToResume()) {
               if (!worldBuildBudget.admit()) {
                  break;
               }

               regionxx.build(level, worldBuildBudget.deadline());
               progress = true;
            }
         }
      }

      warmSubscribedInterchange(level, epoch, pixelScale, eye);
      visibleRegionCount = visibleWorldRegions.size();
      pendingColdRegionBuilds = 0;
      pendingRegionBuilds = 0;
      oldestPendingRegionFrames = 0L;
      regionBuildsThisFrame = worldBuildBudget.builds();
      regionBuildNanos = worldBuildBudget.elapsed();

      for (CityEditor.Region regionxxx : visibleWorldRegions) {
         if (regionxxx.needsBuild() || regionxxx.epoch != epoch) {
            pendingRegionBuilds++;
            if (regionxxx.mesh == null) {
               pendingColdRegionBuilds++;
            }

            oldestPendingRegionFrames = Math.max(oldestPendingRegionFrames, worldBuildFrame - regionxxx.buildQueuedAt);
         }

         regionxxx.draw(view, eye, draws);
      }
   }

   private static void warmSubscribedInterchange(ClientLevel level, long epoch, double pixelScale, Vec3 eye) {
      long deadline = worldBuildBudget.deadline();
      if (!nearbyInterchanges.isEmpty() && System.nanoTime() < deadline && RoadMesh.supportsBackground()) {
         double range = 16.0 * Minecraft.getInstance().options.getEffectiveRenderDistance();
         CityEditor.Region next = null;
         double best = range * range;

         for (CityEditor.Region candidate : nearbyInterchanges) {
            if (System.nanoTime() >= deadline) {
               return;
            }

            if (candidate.lastVisibleFrame != worldBuildFrame && candidate.mesh == null) {
               double distance = candidate.bounds.distanceToSqr(eye);
               if (!(distance > range * range)) {
                  if (candidate.work != null) {
                     next = candidate;
                     best = distance;
                     break;
                  }

                  if (distance <= best) {
                     next = candidate;
                     best = distance;
                  }
               }
            }
         }

         if (next != null) {
            next.lastWarmFrame = worldBuildFrame;
            if (next.work == null || next.work.readyToResume()) {
               if (System.nanoTime() + 1000000L < deadline && worldBuildBudget.admit()) {
                  next.prepare(level, epoch, best * pixelScale <= next.resolution * next.resolution, worldBuildFrame, deadline);

                  while (next.needsBuild() && System.nanoTime() < deadline) {
                     next.build(level, deadline);
                     if (next.work == null || !next.work.readyToResume() || !worldBuildBudget.admit()) {
                        break;
                     }
                  }
               }
            }
         }
      }
   }

   static long regionKey(CityEditor.Surface s) {
      Point3 p = s.segment().start().position();
      return ChunkPos.asLong(Mth.floor(p.x()) >> 6, Mth.floor(p.z()) >> 6);
   }

   private static void clearHubs() {
      for (CityEditor.HubMesh h : hubMeshes.values()) {
         h.close();
      }

      hubMeshes.clear();
      hubVisibility.clear();
      checkRemovedHubs = true;
   }

   private static void updateHubs(Level level) {
      if (checkRemovedHubs) {
         hubMeshes.entrySet().removeIf(entry -> {
            if (ContinuousCollision.hub(level, entry.getKey()) == entry.getValue().hub) {
               return false;
            } else {
               entry.getValue().close();
               return true;
            }
         });

         for (RoadJunctions.Hub hub : ContinuousCollision.hubs(level)) {
            hubMeshes.computeIfAbsent(hub.node().id(), key -> new CityEditor.HubMesh(hub));
         }

         hubVisibility.invalidate();
         checkRemovedHubs = false;
      }
   }

   private static void drainRetired(long deadline) {
      int count = 0;

      while (!replacedRegions.isEmpty() && (count == 0 || System.nanoTime() < deadline)) {
         Iterator<CityEditor.Region> batch = replacedRegions.peek();
         if (!batch.hasNext()) {
            replacedRegions.remove();
         } else {
            CityEditor.Region replacement = batch.next();
            CityEditor.Region previous = replacement.previous;

            for (CityEditor.Surface surface : replacement.members.values()) {
               surface.region = replacement;
            }

            while (previous != null && previous.mesh == null) {
               CityEditor.Region older = previous.previous;
               previous.previous = null;
               previous.close();
               previous = older;
            }

            replacement.previous = previous;
            if (previous != null) {
               previous.cancelWork();
            }

            count++;
         }
      }

      while (!retiredSurfaces.isEmpty() && (count == 0 || System.nanoTime() < deadline)) {
         Iterator<CityEditor.Surface> batch = retiredSurfaces.peek();
         if (!batch.hasNext()) {
            retiredSurfaces.remove();
         } else {
            release(batch.next());
            count++;
         }
      }

      while (!retiredRegions.isEmpty() && (count == 0 || System.nanoTime() < deadline)) {
         Iterator<CityEditor.Region> batch = retiredRegions.peek();
         if (!batch.hasNext()) {
            retiredRegions.remove();
         } else {
            batch.next().close();
            count++;
         }
      }

      for (int pending = retiredWorks.size(); pending-- > 0 && !retiredWorks.isEmpty() && (count == 0 || System.nanoTime() < deadline); count++) {
         RegionWork work = retiredWorks.remove();
         if (!work.release()) {
            retiredWorks.add(work);
         }
      }
   }

   private static void pollStream() {
      long started = System.nanoTime();
      if (Minecraft.getInstance().level == null) {
         drainRetired(started + 1000000L);
      } else {
         RoadStream.Snapshot ready = roadStream.poll();
         if (ready != null) {
            ContinuousCollision.clientSnapshot(Minecraft.getInstance().level, ready.index());
            visible = ready.surfaces();
            regions = ready.regions();
            nearbyInterchanges = ready.interchanges();
            dynamicSurfaces = ready.dynamic();
            regionVisibility = ready.visibility();
            checkRemovedHubs = true;
            if (!ready.retiredSurfaces().isEmpty()) {
               retiredSurfaces.add(ready.retiredSurfaces().iterator());
            }

            if (!ready.retiredRegions().isEmpty()) {
               retiredRegions.add(ready.retiredRegions().iterator());
            }

            if (!ready.replacements().isEmpty()) {
               replacedRegions.add(ready.replacements().iterator());
            }

            streamPublishedBatches++;
            streamPublishedRoads = streamPublishedRoads + ready.updates();
         }

         drainRetired(started + 1000000L);
         streamPending = roadStream.pending();
         streamWorkerNanos = roadStream.workerNanos;
         streamCancelled = roadStream.cancelledBatches;
         regionWorkerNanos = RegionWork.workerNanos();
         long elapsed = System.nanoTime() - started;
         streamMainNanos += elapsed;
         streamMainMaxNanos = Math.max(streamMainMaxNanos, elapsed);
      }
   }

   static Collection<CityEditor.Surface> surfaces() {
      return visible.values();
   }

   static CityEditor.Surface surface(UUID id) {
      return visible.get(id);
   }

   private static void updateLevel() {
      ClientLevel level = Minecraft.getInstance().level;
      if (level != lastLevel) {
         if (level == null && !Minecraft.getInstance().hasSingleplayerServer()) {
            ForceBuild.synchronize(false);
            managesPolicy = false;
         }
         CustomBuildingPanel.leaveWorld();
         MetroPanel.leaveWorld();
         RoadAsphaltModel.resetFinishes();
         roadStream.close();
         roadStream = new RoadStream();
         clearMeshes();
         regions = Map.of();
         nearbyInterchanges = List.of();
         regionVisibility = new StaticVisibilityIndex<>();
         dynamicSurfaces = Set.of();
         visible = Map.of();
         drainRetired(Long.MAX_VALUE);
         visibleWorldRegions.clear();
         pendingWorldRegions.clear();
         worldBuildFrame = 0L;
         regionBuildsThisFrame = 0;
         pendingColdRegionBuilds = 0;
         pendingRegionBuilds = 0;
         visibleRegionCount = 0;
         regionBuildNanos = 0L;
         oldestPendingRegionFrames = 0L;
         lastLevel = level;
      }
   }

   public static void lightPacket(int chunkX, int chunkZ) {
      ClientLevel level = Minecraft.getInstance().level;
      if (level != null) {
         ContinuousCollision.clientLight(level.getChunkSource(), SectionPos.of(chunkX, 0, chunkZ));
      }
   }

   public static void previewLightChanged(int chunkX, int chunkZ) {
      PavementLighting.previewChunkChanged(chunkX, chunkZ);
      PavementLighting.worldChunkChanged(chunkX, chunkZ);
   }

   public static void chunkAvailabilityChanged(int chunkX, int chunkZ) {
      previewLightChanged(chunkX, chunkZ);
      PavementExposure.chunkChanged(chunkX, chunkZ);
   }

   static boolean managesPolicy;

   public static void receive(CompoundTag t) {
      Minecraft mc = Minecraft.getInstance();
      updateLevel();
      if (mc.level != null && mc.level.dimension().location().toString().equals(t.getString("Dimension"))) {
         if (!SignTextScreen.receive(t)) {
            if (!ClientRoadMaps.receive(t)) {
               String var2 = t.getString("Action");
               switch (var2) {
                  case "forcePolicy":
                     // The integrated server owns the shared policy. A delayed
                     // client packet must never change the authoritative value.
                     if (!mc.hasSingleplayerServer()) ForceBuild.synchronize(t.getBoolean("Enabled"));
                     managesPolicy = t.getBoolean("Manage");
                     if (mc.screen instanceof EditorScreen screen) screen.policyChanged(t.getBoolean("Refresh"));
                     break;
                  case "customCatalog":
                     CustomBuildingPanel.receive(t);
                     break;
                  case "roadAccess":
                     RoadAccess.receive(mc.level, t);
                     if (t.getBoolean("Last")) {
                        RoadAsphaltModel.syncFinishes(mc);
                     }
                     break;
                  case "tollGate":
                     TollGates.receive(mc.level, t);
                     break;
                  case "cameraChunksSent":
                     if (mc.screen instanceof EditorScreen screen && t.hasUUID("ViewRequest")) {
                        screen.cameraChunksSent(t.getUUID("ViewRequest"), t.getLong("Center"), t.getInt("Radius"));
                     }
                     break;
                  case "decorSync":
                     StreetDecorStore decor = StreetDecorStore.client(mc.level);
                     decor.receive(t);
                     UUID id = t.hasUUID("Remove") ? t.getUUID("Remove") : t.getCompound("Object").getUUID("Id");
                     StreetDecorRender.removed(id);
                     if (mc.screen instanceof EditorScreen screen) {
                        screen.selectedDecor.sync(id, decor.get(id));
                     }
                     break;
                  case "surface":
                     roadStream.surface(t.getCompound("Segment"), t.getLong("Version"));
                     break;
                  case "remove":
                     roadStream.remove(t.getUUID("Id"));
                     break;
                  case "status":
                     if (t.getBoolean("MetroBuilt")) {
                        MetroPanel.finished(t.getLong("Request"), mc.screen instanceof EditorScreen open ? open.metroPanel : null);
                     }

                     if (t.getBoolean("SurfaceDecorReply")) {
                        if (mc.screen instanceof SurfaceBlockScreen ui) {
                           ui.tool.receive(t);
                        } else if (mc.screen instanceof EditorScreen ui) {
                           ui.blockTool.receive(t);
                        }
                     } else if (mc.screen instanceof EditorScreen screen) {
                        screen.receive(t);
                     }
               }
            }
         }
      }
   }

   static RoadGraph.Node near(Point3 at) {
      RoadGraph.Node best = null;
      double distance = 1.5;

      for (CityEditor.Surface surface : visible.values()) {
         RoadGraph.Segment s = surface.segment();

         for (RoadGraph.Node node : List.of(s.start(), s.end())) {
            double d = node.position().distance(at);
            if (d < distance) {
               distance = d;
               best = node;
            }
         }
      }

      return best;
   }

   @SubscribeEvent
   public static void tick(ClientTickEvent.Post e) {
      Minecraft mc = Minecraft.getInstance();
      EditorTerrainView.releaseIfClosed(mc);
      updateLevel();
      pollStream();
      if (mc.level != null) {
         ContinuousCollision.prepareVehicles(mc.level);
      }
   }

   // NeoForge queues a click for every matching binding. The vanilla social menu
   // also defaults to P and consumes its click during Minecraft.tick().
   @SubscribeEvent
   public static void openEditor(ClientTickEvent.Pre event) {
      Minecraft mc = Minecraft.getInstance();
      while (OPEN.consumeClick()) {
         if (mc.screen != null || mc.player == null || !mc.player.mayBuild() || mc.player.isSpectator()) {
            continue;
         }
         KeyMapping social = mc.options.keySocialInteractions;
         if (OPEN.getKey().equals(social.getKey()) && OPEN.getKeyModifier() == social.getKeyModifier()) {
            while (social.consumeClick()) {
               // Only discard the duplicate when the editor handles this binding.
            }
         }
         mc.setScreen(mc.player.isCreative() ? new EditorScreen(mc) : new SurfaceBlockScreen());
      }
   }

   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void cameraPose(ComputeCameraAngles event) {
      if (Minecraft.getInstance().screen instanceof EditorScreen editor) {
         editor.opticalPose(event);
      }
   }

   @SubscribeEvent
   public static void editorFog(RenderFog event) {
      Minecraft mc = Minecraft.getInstance();
      if (mc.screen instanceof EditorScreen editor
         && event.getMode() == FogMode.FOG_TERRAIN
         && event.getType() == FogType.NONE
         && !(event.getFarPlaneDistance() < mc.gameRenderer.getRenderDistance() * 0.9F)) {
         float distance = editor.viewingDistance();
         Camera camera = event.getCamera();
         ClientLevel level = mc.level;
         if (level != null && camera.getPosition().y - level.getMinBuildHeight() > event.getNearPlaneDistance() / 1.1F) {
            BlockPos pos = camera.getBlockPosition();
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null) {
               int surface = chunk.getHeight(Types.WORLD_SURFACE, pos.getX() & 15, pos.getZ() & 15) + 1;
               if (surface > level.getMinBuildHeight()) {
                  distance = Math.max(distance, (float)(camera.getPosition().y - surface));
               }
            }
         }

         float shift = distance * 1.1F - event.getNearPlaneDistance();
         if (!(shift <= 0.0F)) {
            event.setNearPlaneDistance(event.getNearPlaneDistance() + shift);
            event.setFarPlaneDistance(event.getFarPlaneDistance() + shift);
            event.setCanceled(true);
         }
      }
   }

   @SubscribeEvent
   public static void draw(RenderLevelStageEvent e) {
      Minecraft mc = Minecraft.getInstance();
      Stage stage = e.getStage();
      if (stage == Stage.AFTER_SKY) {
         EditorTerrainView.beforeTerrain(mc, e.getCamera());
      }

      if (stage == Stage.AFTER_BLOCK_ENTITIES || stage == Stage.AFTER_TRANSLUCENT_BLOCKS) {
         boolean shaderPack = RoadMesh.shaderPackActive();
         RoadMesh.terrainPavement = shaderPack;
         if (stage == (mc.screen instanceof EditorScreen && !shaderPack ? Stage.AFTER_TRANSLUCENT_BLOCKS : Stage.AFTER_BLOCK_ENTITIES)) {
            long drawStarted = System.nanoTime();
            drawSubmitNanos = 0L;
            drawPrepareNanos = 0L;
            PavementExposure.beginFrame();
            PavementLighting.beginFrame();
            updateLevel();
            pollStream();
            if (meshesUseShaderPack != shaderPack) {
               meshesUseShaderPack = shaderPack;
               clearMeshes();
            }

            if (mc.level != null) {
               // 1.21 supplies the view matrix separately. Use it once for both
               // cached VBOs and immediate geometry, irrespective of render stage.
               mc.renderBuffers().bufferSource().endBatch();
               var modelView = RenderSystem.getModelViewStack();
               modelView.pushMatrix();
               try {
                  modelView.identity();
                  RenderSystem.applyModelViewMatrix();
                  drawRoads(e, mc, drawStarted);
               } finally {
                  modelView.popMatrix();
                  RenderSystem.applyModelViewMatrix();
               }
            }
         }
      }
   }

   private static void drawRoads(RenderLevelStageEvent e, Minecraft mc, long drawStarted) {
               PoseStack stack = new PoseStack();
               Vec3 camera = e.getCamera().getPosition();
               Matrix4f view = new Matrix4f(e.getModelViewMatrix());
               stack.mulPose(view);
               stack.translate(-camera.x, -camera.y, -camera.z);
               Matrix4f matrix = stack.last().pose();
               BufferSource buffers = mc.renderBuffers().bufferSource();
               EditorScreen editing = mc.screen instanceof EditorScreen ui ? ui : null;
               boolean drewDynamic = false;

               try (RoadMesh.Batches draws = RoadMesh.Batches.open()) {
                  double pixelScale = Math.pow(
                     2.0 * Math.tan(Math.toRadians(((Integer)mc.options.fov().get()).intValue() / 2.0)) / Math.max(1, mc.getWindow().getHeight()), 2.0
                  );
                  long epoch = ContinuousCollision.renderEpoch(mc.level);
                  boolean batchStatic = editing == null || editing.batchStaticRoads();
                  worldBuildFrame++;
                  Predicate<UUID> changed = batchStatic ? null : editing::individualRoad;
                  if (batchStatic) {
                     queueWorldRegions(mc.level, epoch, pixelScale, e.getFrustum(), view, camera, draws);
                  } else {
                     for (CityEditor.Region region : regions.values()) {
                        region.batched = region.canBatch(changed);
                        if (region.batched && e.getFrustum().isVisible(region.bounds)) {
                           region.queue(
                              mc.level, epoch, region.bounds.distanceToSqr(camera) * pixelScale <= region.resolution * region.resolution, view, camera, draws
                           );
                        }
                     }
                  }

                  for (CityEditor.Region regionx : List.copyOf(buildingRegions)) {
                     if (regionx.lastVisibleFrame != worldBuildFrame && regionx.lastWarmFrame != worldBuildFrame || !regionx.needsBuild()) {
                        regionx.cancelWork();
                     }
                  }

                  for (CityEditor.Surface original : batchStatic ? dynamicSurfaces : visible.values()) {
                     CityEditor.Region originalRegion = regions.get(regionKey(original));
                     if (!batchStatic && (originalRegion == null || !originalRegion.batched)) {
                        UUID id = original.segment().edge().id();
                        CityEditor.Surface s = editing == null ? original : editing.staged.getOrDefault(id, original);
                        if ((
                              editing == null
                                 || !editing.lanePreviewRoads.containsKey(id) && !editing.replacedByInterchange(id) && !editing.replacedByRoadPreview(id)
                           )
                           && (editing == null || !editing.hideLayer(id))
                           && e.getFrustum().isVisible(s.bounds)) {
                           boolean selected = editing != null && editing.selected(id);
                           boolean showPaint = s.bounds.distanceToSqr(camera) * pixelScale <= s.paintResolution * s.paintResolution;
                           if (s != original || s.mesh == null || s.checkedEpoch != epoch || s.checkedPaint != showPaint || s.checkedSelected != selected) {
                              boolean sameFootprint = s == original || editing != null && editing.previewingMarkings();
                              RoadRibbon clipped = sameFootprint ? ContinuousCollision.ribbon(mc.level, id) : null;
                              RoadRibbon path = clipped == null ? s.ribbon() : clipped;
                              List<RoadPaint.Strip> paint = !showPaint ? List.of() : s.markings(path);
                              JunctionSurface mouth = s == original
                                 ? s.liveMouth(mc.level, id, path)
                                 : s.mouth(
                                    path,
                                    ContinuousCollision.laneMasks(mc.level, id),
                                    ContinuousCollision.mouthPaint(mc.level, id),
                                    ContinuousCollision.goreMasks(mc.level, id)
                                 );
                              List<SlowCrossings.Mark> crossings = ContinuousCollision.slowCrossings(mc.level, id);
                              List<BoundaryMesh.Face> boundary = sameFootprint ? ContinuousCollision.boundary(mc.level, id) : List.of();
                              List<RoadFixtures.Part> fixtures = !sameFootprint && editing != null && editing.stagedFixtures.containsKey(id)
                                 ? editing.stagedFixtures.get(id)
                                 : ContinuousCollision.fixtures(mc.level, id);
                              if (s != original) {
                                 staticGeometry(matrix, buffers, s, path, mouth, selected, showPaint, paint, crossings, boundary, fixtures, 5424592);
                              } else {
                                 long stamp = ContinuousCollision.renderStamp(mc.level, id);
                                 if (s.mesh == null || !s.mesh.matches(path, mouth, boundary, fixtures, crossings, selected, showPaint, stamp)) {
                                    release(s);
                                    s.mesh = new RoadMesh(path, mouth, boundary, fixtures, crossings, selected, showPaint, stamp);

                                    try {
                                       staticGeometry(s.mesh.local, s.mesh, s, path, mouth, selected, showPaint, paint, crossings, boundary, fixtures, 16316660);
                                       s.mesh.upload();
                                    } catch (RuntimeException var92) {
                                       release(s);
                                       throw var92;
                                    }
                                 }

                                 s.checkedEpoch = epoch;
                                 s.checkedPaint = showPaint;
                                 s.checkedSelected = selected;
                              }
                           }

                           if (s == original) {
                              s.mesh.queue(draws, view, camera);
                           }

                           for (Gantries.Inscription sign : s.signs) {
                              drawSign(view, buffers, sign, camera);
                           }

                           if (s == original) {
                              for (SignalMesh.Installed head : s.signalMeshes) {
                                 head.queue(e.getFrustum(), view, camera, mc.level.getGameTime(), draws);
                              }
                           } else {
                              for (TrafficSignals.Head head : s.signals) {
                                 SignalMesh.draw(buffers, matrix, head, mc.level.getGameTime());
                              }
                           }
                        }
                     } else if ((!original.signs.isEmpty() || !original.signals.isEmpty()) && e.getFrustum().isVisible(original.bounds)) {
                        for (Gantries.Inscription sign : original.signs) {
                           drewDynamic |= drawSign(view, buffers, sign, camera);
                        }

                        for (SignalMesh.Installed head : original.signalMeshes) {
                           head.queue(e.getFrustum(), view, camera, mc.level.getGameTime(), draws);
                        }
                     }
                  }

                  updateHubs(mc.level);
                  drewDynamic |= hubVisibility.visit(
                        hubMeshes.values(),
                        cached -> cached.bounds,
                        e.getFrustum()::isVisible,
                        cached -> {
                           RoadJunctions.Hub hubx = cached.hub;
                           if (editing == null
                              || !hubx.cuts().keySet().stream().allMatch(editing::hideLayer)
                                 && !hubx.cuts().keySet().stream().anyMatch(idx -> editing.replacedByInterchange(idx) || editing.replacedByRoadPreview(idx))) {
                              if (editing != null
                                 && editing.lanePreviewIndex != null
                                 && editing.lanePreviewIndex.hubs().stream().anyMatch(h -> h.node().id().equals(hubx.node().id()))) {
                                 return 0;
                              } else {
                                 int labels = 0;

                                 for (Gantries.Inscription label : hubx.labels()) {
                                    if (drawSign(view, buffers, label, camera)) {
                                       labels++;
                                    }
                                 }

                                 if (cached.mesh == null || cached.epoch != epoch) {
                                    long stamp = 0L;

                                    for (UUID arm : hubx.cuts().keySet()) {
                                       stamp = Math.max(stamp, ContinuousCollision.renderStamp(mc.level, arm));
                                    }

                                    if (cached.mesh == null || cached.stamp != stamp) {
                                       if (cached.mesh == null || !cached.refresh(mc.level)) {
                                          cached.rebuild();
                                       }

                                       cached.stamp = stamp;
                                    }

                                    cached.epoch = epoch;
                                 }

                                 cached.mesh.queue(draws, view, camera);
                                 return labels;
                              }
                           } else {
                              return 0;
                           }
                        }
                     )
                     > 0;
                  if (editing != null && editing.interchangePreviewIndex != null) {
                     Vec3 shift = editing.templateShift;
                     boolean shifted = shift.lengthSqr() != 0.0;
                     Vec3 previewCamera = shifted ? camera.subtract(shift) : camera;
                     int previewCount = editing.interchangePreview.size();
                     int cursor = previewCount == 0 ? 0 : Math.floorMod(previewRelightCursor, previewCount);
                     int index = 0;
                     long detailDeadline = System.nanoTime() + 4000000L;
                     int detailed = 0;
                     previewRelightCursor = previewCount == 0 ? 0 : (cursor + 2) % previewCount;

                     for (CityEditor.Surface piece : editing.interchangePreview) {
                        int slot = index++;
                        boolean relightSlot = PavementLighting.relightSlot(slot, cursor, previewCount);
                        if (e.getFrustum().isVisible(shifted ? piece.bounds.move(shift) : piece.bounds)) {
                           if (piece.mesh != null
                              && relightSlot
                              && piece.previewLighting != null
                              && (!shift.equals(piece.previewLightingShift) || piece.previewLighting.dirty() && !piece.previewLighting.unchanged(mc.level))) {
                              release(piece);
                           }

                           boolean finishDetail = detailed == 0 || System.nanoTime() < detailDeadline;
                           if (piece.mesh == null || !piece.previewComplete && finishDetail) {
                              if (piece.mesh != null) {
                                 release(piece);
                              }

                              CityEditor.PreviewGeometry geometry = piece.interchangeGeometry(editing.interchangePreviewIndex);
                              piece.mesh = new RoadMesh(
                                 geometry.ribbon(), geometry.mouth(), List.of(), geometry.fixtures(), geometry.crossings(), true, true, epoch
                              );
                              piece.previewLighting = new PavementLighting.Samples(true);
                              piece.previewLightingShift = shift;
                              PavementLighting.preview(piece.previewLighting, shift);

                              try {
                                 if (finishDetail) {
                                    staticGeometry(
                                       piece.mesh.local,
                                       piece.mesh,
                                       piece,
                                       geometry.ribbon(),
                                       geometry.mouth(),
                                       true,
                                       true,
                                       geometry.paint(),
                                       geometry.crossings(),
                                       List.of(),
                                       geometry.fixtures(),
                                       5424592
                                    );
                                 } else {
                                    pavementGeometry(
                                       piece.mesh.local,
                                       piece.mesh,
                                       piece,
                                       geometry.ribbon(),
                                       geometry.mouth(),
                                       true,
                                       true,
                                       geometry.paint(),
                                       geometry.crossings(),
                                       5424592
                                    );
                                 }

                                 for (RoadJunctions.Hub hub : editing.interchangePreviewHubs.getOrDefault(piece.segment().edge().id(), List.of())) {
                                    drawHub(piece.mesh.local, piece.mesh, hub);
                                 }

                                 piece.mesh.upload();
                                 piece.previewComplete = finishDetail;
                                 if (finishDetail) {
                                    detailed++;
                                 }
                              } catch (RuntimeException var94) {
                                 release(piece);
                                 throw var94;
                              } finally {
                                 PavementLighting.capture(null);
                              }
                           }

                           piece.mesh.queue(draws, view, previewCamera);

                           for (Gantries.Inscription sign : piece.signs) {
                              drewDynamic |= drawSign(view, buffers, sign, previewCamera);
                           }

                           for (RoadJunctions.Hub hub : editing.interchangePreviewHubs.getOrDefault(piece.segment().edge().id(), List.of())) {
                              for (Gantries.Inscription sign : hub.labels()) {
                                 drewDynamic |= drawSign(view, buffers, sign, previewCamera);
                              }
                           }
                        }
                     }
                  }

                  RenderSystem.enablePolygonOffset();
                  RenderSystem.polygonOffset(-1.0F, -8.0F);
                  StreetDecorRender.queue(mc.level, e.getFrustum(), view, camera, draws);
                  drawPrepareNanos = System.nanoTime() - drawStarted;
                  long submitStarted = System.nanoTime();

                  try {
                     RoadMesh.draw(draws, e.getProjectionMatrix(), view);
                  } finally {
                     drawSubmitNanos = System.nanoTime() - submitStarted;
                     RenderSystem.polygonOffset(0.0F, 0.0F);
                     RenderSystem.disablePolygonOffset();
                  }
               }

               SurfaceBlockTool tool = editing != null && editing.blockMode()
                  ? editing.blockTool
                  : (mc.screen instanceof SurfaceBlockScreen panel ? panel.tool : null);
               drewDynamic |= StreetDecorRender.drawBlocks(mc.level, e.getFrustum(), stack, buffers, tool);
               if (editing != null) {
                  GantryPanel.Preview gantry = editing.gantryPreview();
                  if (gantry != null) {
                     renderFixtures(matrix, buffers, gantry.parts());

                     for (Gantries.Face face : gantry.symbols()) {
                        signFace(buffers.getBuffer(RoadMesh.signInk), matrix, face.a(), face.b(), face.c(), face.c(), face.color());
                     }

                     for (Gantries.Inscription sign : gantry.signs()) {
                        drawSign(view, buffers, sign, camera);
                     }
                  }
               }

               if (editing != null || drewDynamic) {
                  buffers.endBatch();
               }

               if (editing != null && (editing.draft != null || editing.lanePreviewIndex != null)) {
                  VertexConsumer overlay = buffers.getBuffer(CityEditor.LayerOverlay.OCCLUDED_PREVIEW);
                  if (editing.lanePreviewIndex == null) {
                     if (editing.tollDraft.isEmpty()) {
                        previewRibbon(overlay, matrix, editing.draft, editing.draftProfile());
                     } else {
                        for (EditorScreen.TollDraft road : editing.tollDraft) {
                           previewRibbon(overlay, matrix, road.ribbon(), road.profile());
                        }
                     }
                  } else {
                     for (CityEditor.Surface surface : editing.lanePreviewRoads.values()) {
                        if (e.getFrustum().isVisible(surface.bounds)) {
                           previewSurface(overlay, matrix, surface, editing.lanePreviewIndex);
                        }
                     }
                  }

                  for (CityEditor.Surface surfacex : editing.extraRailPreviews) {
                     if (e.getFrustum().isVisible(surfacex.bounds)) {
                        previewRibbon(overlay, matrix, surfacex.ribbon(), surfacex.segment().edge().profile());
                     }
                  }

                  buffers.endBatch(CityEditor.LayerOverlay.OCCLUDED_PREVIEW);
               }

               int renderedPreviewRoads = 0;
               if (mc.screen instanceof EditorScreen screen && (screen.draft != null || screen.lanePreviewIndex != null)) {
                  if (screen.lanePreviewIndex == null) {
                     if (screen.tollDraft.isEmpty()) {
                        render(matrix, buffers, screen.draft, screen.draftProfile(), true, screen.draftMarkings());
                     } else {
                        for (EditorScreen.TollDraft s : screen.tollDraft) {
                           render(matrix, buffers, s.ribbon(), s.profile(), true, s.ink());
                        }
                     }
                  } else {
                     try (RoadMesh.Batches previews = RoadMesh.Batches.open()) {
                        for (CityEditor.Surface s : screen.lanePreviewRoads.values()) {
                           if (e.getFrustum().isVisible(s.bounds)) {
                              UUID id = s.segment().edge().id();
                              RoadRibbon path = screen.lanePreviewIndex.ribbon(id);
                              JunctionSurface mouth = s.mouth(
                                 path, screen.lanePreviewIndex.laneMasks(id), screen.lanePreviewIndex.mouthPaint(id), screen.lanePreviewIndex.goreMasks(id)
                              );
                              boolean ramp = s.segment().start().socket() != null || s.segment().end().socket() != null;
                              List<SlowCrossings.Mark> crossings = screen.lanePreviewIndex.slowCrossings(id);
                              List<RoadFixtures.Part> fixtures = screen.lanePreviewIndex.fixtures(id);
                              boolean batch = s.serverPreview && RoadMesh.supportsBackground() && screen.lanePreviewRoads.size() <= 24;
                              if (batch && beforePreviewFog(s.bounds, camera)) {
                                 List<RoadPaint.Strip> ink = s.markings(path);
                                 if (s.mesh != null
                                    && (
                                       !s.mesh.matches(path, mouth, NO_PREVIEW_BOUNDARY, fixtures, crossings, ramp, true, 0L)
                                          || s.previewInk != ink
                                          || s.previewMasks != s.nativeMasks
                                          || s.previewLighting.dirty() && !s.previewLighting.unchanged(mc.level)
                                    )) {
                                    release(s);
                                 }

                                 if (s.mesh == null) {
                                    s.mesh = new RoadMesh(path, mouth, NO_PREVIEW_BOUNDARY, fixtures, crossings, ramp, true, 0L);
                                    s.previewInk = ink;
                                    s.previewMasks = s.nativeMasks;
                                    s.previewLighting = new PavementLighting.Samples();
                                    PavementLighting.capture(s.previewLighting);

                                    try {
                                       laneGeometry(s.mesh.local, s.mesh, s, path, mouth, ramp, crossings, fixtures);
                                       s.mesh.upload();
                                    } catch (RuntimeException var89) {
                                       release(s);
                                       throw var89;
                                    } finally {
                                       PavementLighting.capture(null);
                                    }
                                 }

                                 s.mesh.queue(previews, view, camera);
                              } else if (batch) {
                                 BufferSource grouped = previewBuffers();
                                 if (s.fogPreview == null) s.fogPreview = new LanePreviewCache();
                                 if (!s.fogPreview.use(mc.level, matrix, path, mouth, ramp,
                                         s.markings(path), s.nativeMasks, crossings, fixtures, s.speedSymbols,
                                         previewTypes, out -> laneGeometry(matrix, out, s, path, mouth, ramp, crossings, fixtures))) {
                                    try {
                                       laneGeometry(matrix, grouped, s, path, mouth, ramp, crossings, fixtures);
                                    } finally {
                                       grouped.endBatch();
                                    }
                                 }
                              } else {
                                 laneGeometry(matrix, buffers, s, path, mouth, ramp, crossings, fixtures);
                              }

                              renderedPreviewRoads++;

                              for (Gantries.Inscription sign : s.signs) {
                                 drawSign(view, buffers, sign, camera);
                              }

                              for (TrafficSignals.Head head : s.signals) {
                                 SignalMesh.draw(buffers, matrix, head, mc.level.getGameTime());
                              }
                           }
                        }

                        RoadMesh.draw(previews, e.getProjectionMatrix(), view);
                     }
                  }

                  if (screen.lanePreviewIndex != null) {
                     for (RoadJunctions.Hub hub : screen.lanePreviewIndex.hubs()) {
                        drawHub(matrix, buffers, hub);
                     }
                  }

                  for (CityEditor.Surface extra : screen.extraRailPreviews) {
                     render(matrix, buffers, extra.ribbon(), extra.segment().edge().profile(), true, extra.markings(extra.ribbon()));
                  }

                  renderFixtures(matrix, buffers, screen.railPreviewParts);
               }

               if (editing != null || drewDynamic) {
                  buffers.endBatch();
               }

               if (editing != null) {
                  editing.noteRoadPreviewRendered(renderedPreviewRoads);
               }

               if (editing != null) {
                  VertexConsumer ghost = buffers.getBuffer(CityEditor.LayerOverlay.GHOST);
                  ghostParts(ghost, matrix, editing.decorGhost());

                  for (RoadJunctions.Hub hub : ContinuousCollision.hubs(mc.level)) {
                     for (JunctionFurniture.Sign sign : hub.furniture()) {
                        if (sign.edit().hidden()
                           && editing.eligible(sign.road())
                           && camera.distanceToSqr(sign.foot().x(), sign.foot().y(), sign.foot().z()) <= 260100.0) {
                           ghostSign(ghost, matrix, sign);
                        }
                     }
                  }

                  for (CityEditor.Surface surfacexx : visible.values()) {
                     if (editing.eligible(surfacexx.segment().edge().id())) {
                        for (Gantries.Gantry signx : surfacexx.segment().edge().gantries()) {
                           if (Gantries.hidden(signx)
                              && camera.distanceToSqr(
                                    Gantries.foot(signx, surfacexx.ribbon()).x(),
                                    Gantries.foot(signx, surfacexx.ribbon()).y(),
                                    Gantries.foot(signx, surfacexx.ribbon()).z()
                                 )
                                 <= 260100.0) {
                              ghostParts(
                                 ghost,
                                 matrix,
                                 Gantries.frameParts(
                                    Gantries.visibility(signx, false),
                                    surfacexx.ribbon(),
                                    surfacexx.segment().edge().profile(),
                                    surfacexx.segment().edge().structure() == RoadGraph.Structure.ELEVATED
                                 )
                              );
                           }
                        }
                     }
                  }

                  GantryPicking.Hit hit = editing.fixturePanel.hit;
                  Point3 shift = editing.fixturePanel.shift;
                  if (editing.editingFixture() && hit != null) {
                     Point3 foot = hit.foot();
                     Matrix4f ghostMatrix = new Matrix4f(matrix)
                        .translate((float)(shift.x() + foot.x()), (float)(shift.y() + foot.y()), (float)(shift.z() + foot.z()))
                        .rotateY((float)(-Math.toRadians(editing.fixturePanel.rotation * 15)))
                        .translate((float)(-foot.x()), (float)(-foot.y()), (float)(-foot.z()));
                     if (hit.lamp() != null) {
                        ghostParts(ghost, ghostMatrix, hit.lamp().parts());
                     } else if (hit.head() != null) {
                        SignalMesh.ghost(ghost, ghostMatrix, hit.head());
                     } else if (hit.sign() != null) {
                        ghostSign(ghost, ghostMatrix, hit.sign());
                     } else {
                        ghostParts(
                           ghost,
                           ghostMatrix,
                           Gantries.frameParts(
                              Gantries.visibility(hit.gantryValue(), false),
                              hit.road().ribbon(),
                              hit.road().segment().edge().profile(),
                              hit.road().segment().edge().structure() == RoadGraph.Structure.ELEVATED
                           )
                        );
                     }
                  }

                  buffers.endBatch(CityEditor.LayerOverlay.GHOST);
               }

               MetroPreview metroMesh = editing != null && editing.metro() ? editing.metroScene.view() : null;
               if (metroMesh != null) {
                  metroMesh.draw(buffers.getBuffer(CityEditor.LayerOverlay.TYPE), matrix, e.getFrustum());
                  buffers.endBatch(CityEditor.LayerOverlay.TYPE);
               }

               if (editing != null && editing.zoning() && editing.zonePanel.model() != null) {
                  editing.zonePanel.model().draw(buffers.getBuffer(CityEditor.LayerOverlay.TYPE), matrix, e.getFrustum());
                  buffers.endBatch(CityEditor.LayerOverlay.TYPE);
               }

               if (editing != null && editing.parking() && editing.parkingPanel.selected()) {
                  editing.parkingPanel.preview(buffers.getBuffer(CityEditor.LayerOverlay.TYPE), matrix);
                  buffers.endBatch(CityEditor.LayerOverlay.TYPE);
               }

               if (editing != null && (editing.xray || !editing.removalPreview.isEmpty())) {
                  VertexConsumer overlay = buffers.getBuffer(CityEditor.LayerOverlay.TYPE);

                  for (CityEditor.Surface sx : visible.values()) {
                     UUID id = sx.segment().edge().id();
                     if (!editing.replacedByRoadPreview(id)) {
                        boolean removing = editing.removalPreview.contains(id);
                        if ((removing || editing.xray && editing.eligible(id)) && e.getFrustum().isVisible(sx.bounds)) {
                           RoadRibbon ribbon = ContinuousCollision.ribbon(mc.level, id);
                           if (ribbon == null) {
                              ribbon = sx.ribbon();
                           }

                           List<RoadRibbon.Station> stations = ribbon.stations();
                           double left = -sx.segment().edge().profile().width() / 2.0;
                           boolean selectedx = editing.selected(id);

                           for (CrossSection.Band band : sx.segment().edge().profile().bands()) {
                              double right = left + band.width();

                              for (int i = 1; i < stations.size(); i++) {
                                 RoadRibbon.Station a = stations.get(i - 1);
                                 RoadRibbon.Station b = stations.get(i);

                                 for (Point3 p : List.of(
                                    ribbon.band(a, (left + right) / 2.0).at(left),
                                    ribbon.band(b, (left + right) / 2.0).at(left),
                                    ribbon.band(b, (left + right) / 2.0).at(right),
                                    ribbon.band(a, (left + right) / 2.0).at(right)
                                 )) {
                                    overlay.addVertex(matrix, (float)p.x(), (float)(p.y() + band.height()), (float)p.z())
                                       .setColor(
                                          removing ? 236 : (selectedx ? 45 : 110),
                                          removing ? 76 : (selectedx ? 224 : 157),
                                          removing ? 73 : (selectedx ? 236 : 182),
                                          removing ? 165 : (selectedx ? 155 : 65)
                                       );
                                 }
                              }

                              left = right;
                           }
                        }
                     }
                  }

                  buffers.endBatch(CityEditor.LayerOverlay.TYPE);
               }

   }

   private static boolean beforePreviewFog(AABB box, Vec3 camera) {
      double radius = RenderSystem.getShaderFogStart();
      double x = Math.max(Math.abs(box.minX - camera.x), Math.abs(box.maxX - camera.x));
      double y = Math.max(Math.abs(box.minY - camera.y), Math.abs(box.maxY - camera.y));
      double z = Math.max(Math.abs(box.minZ - camera.z), Math.abs(box.maxZ - camera.z));
      return radius > 0.0 && x * x + y * y + z * z < radius * radius;
   }

   private static List<RenderType> previewTypes;

   private static BufferSource previewBuffers() {
      if (previewBatches == null) {
         LinkedHashMap<RenderType, ByteBufferBuilder> fixed = new LinkedHashMap<>();
         Consumer<RenderType> add = t -> fixed.computeIfAbsent(t, k -> new ByteBufferBuilder(4096));
         add.accept(PavementMaterial.vanilla);

         for (ResourceLocation texture : MATERIALS.values()) {
            add.accept(RoadMesh.cutout(texture));
         }

         add.accept(RoadMesh.cutout(WHITE));
         add.accept(RoadMesh.paintMaterial());
         previewTypes = List.copyOf(fixed.keySet());
         previewBatches = MultiBufferSource.immediateWithBuffers(fixed, new ByteBufferBuilder(4096));
      }

      return previewBatches;
   }

   private static void laneGeometry(
      Matrix4f matrix,
      MultiBufferSource buffers,
      CityEditor.Surface s,
      RoadRibbon path,
      JunctionSurface mouth,
      boolean ramp,
      List<SlowCrossings.Mark> crossings,
      List<RoadFixtures.Part> fixtures
   ) {
      RoadForm form = s.segment().edge().surfaceForm();
      if (form == null || !form.classic() && form.faces().isEmpty()) {
         if (mouth == null) {
            render(matrix, buffers, path, s.segment().edge().profile(), ramp, s.markings(path));
         } else {
            drawMouth(matrix, buffers, mouth, ramp, true);
         }
      } else {
         renderForm(matrix, buffers, s, ramp);
      }

      drawCrossings(matrix, buffers, crossings);
      drawGuides(matrix, buffers, s, 16316660);
      renderFixtures(matrix, buffers, fixtures);

      for (Gantries.Face face : s.speedSymbols) {
         signFace(buffers.getBuffer(RoadMesh.signInk), matrix, face.a(), face.b(), face.c(), face.c(), face.color());
      }
   }

   private static void previewSurface(VertexConsumer overlay, Matrix4f matrix, CityEditor.Surface surface, SpatialRoads index) {
      RoadGraph.Segment road = surface.segment();
      RoadForm form = road.edge().surfaceForm();
      if (form != null && (form.classic() || !form.faces().isEmpty())) {
         Point3 origin = road.start().position();
         surface.nativeMasks = index.laneMasks(road.edge().id());

         for (RoadForm.Face face : surface.nativeFaces()) {
            if (face.layer() == RoadForm.Layer.DECK || face.layer() == RoadForm.Layer.WALK) {
               previewQuad(overlay, matrix, origin.add(face.a()), origin.add(face.b()), origin.add(face.c()), origin.add(face.c()), 0.025);
            }
         }
      } else {
         UUID id = road.edge().id();
         RoadRibbon path = index.ribbon(id);
         JunctionSurface mouth = surface.mouth(path, index.laneMasks(id), index.mouthPaint(id), index.goreMasks(id));
         if (mouth == null) {
            previewRibbon(overlay, matrix, path, road.edge().profile());
         } else {
            for (JunctionFaces.Quad facex : mouth.quads) {
               if (facex.layer() == JunctionFaces.Layer.BAND) {
                  previewQuad(overlay, matrix, facex.a(), facex.b(), facex.c(), facex.d(), facex.lift() + 0.025);
               }
            }
         }
      }
   }

   private static void previewRibbon(VertexConsumer overlay, Matrix4f matrix, RoadRibbon ribbon, CrossSection profile) {
      if (ribbon != null) {
         double left = -profile.width() / 2.0;
         List<RoadRibbon.Station> stations = ribbon.stations();

         for (CrossSection.Band band : profile.bands()) {
            double right = left + band.width();
            double middle = (left + right) / 2.0;

            for (int i = 1; i < stations.size(); i++) {
               RoadRibbon.Station a = ribbon.band(stations.get(i - 1), middle);
               RoadRibbon.Station b = ribbon.band(stations.get(i), middle);
               previewQuad(overlay, matrix, a.at(left), b.at(left), b.at(right), a.at(right), band.height() + 0.025);
            }

            left = right;
         }
      }
   }

   private static void previewQuad(VertexConsumer overlay, Matrix4f matrix, Point3 a, Point3 b, Point3 c, Point3 d, double lift) {
      previewVertex(overlay, matrix, a, lift);
      previewVertex(overlay, matrix, b, lift);
      previewVertex(overlay, matrix, c, lift);
      previewVertex(overlay, matrix, d, lift);
   }

   private static void previewVertex(VertexConsumer overlay, Matrix4f matrix, Point3 p, double lift) {
      overlay.addVertex(matrix, (float)p.x(), (float)(p.y() + lift), (float)p.z()).setColor(42, 172, 255, 150);
   }

   static void release(CityEditor.Surface s) {
      if (s != null) {
         if (s.fogPreview != null) {
            s.fogPreview.close();
            s.fogPreview=null;
         }
         if (s.mesh != null) {
            s.mesh.close();
            s.mesh = null;
         }

         s.previewComplete = false;
         s.previewInk = null;
         s.previewMasks = null;
         if (s.previewLighting != null) {
            s.previewLighting.close();
            s.previewLighting = null;
         }

         for (SignalMesh.Installed head : s.signalMeshes) {
            head.close();
         }
      }
   }

   static void clearMeshes() {
      StreetDecorRender.clear();
      RoadMesh.clearTextureFilters();
      signLayouts.clear();
      junctionLayouts.clear();
      signLighting.clear();
      PavementLighting.clearPreviews();

      for (CityEditor.Surface s : visible.values()) {
         release(s);
      }

      for (CityEditor.Region region : regions.values()) {
         region.close();
      }

      clearHubs();
      if (Minecraft.getInstance().screen instanceof EditorScreen ui) {
         ui.interchangePreview.forEach(CityEditor::release);

         for (CityEditor.Surface s : ui.lanePreviewRoads.values()) {
            if (s.serverPreview) {
               release(s);
            }
         }
      }
   }

   private static void staticGeometry(
      Matrix4f matrix,
      MultiBufferSource buffers,
      CityEditor.Surface s,
      RoadRibbon path,
      JunctionSurface mouth,
      boolean selected,
      boolean showPaint,
      List<RoadPaint.Strip> paint,
      List<SlowCrossings.Mark> crossings,
      List<BoundaryMesh.Face> boundary,
      List<RoadFixtures.Part> fixtures,
      int guideColor
   ) {
      pavementGeometry(matrix, buffers, s, path, mouth, selected, showPaint, paint, crossings, guideColor);
      renderBoundary(matrix, buffers, boundary);
      renderFixtures(matrix, buffers, fixtures, !selected && buffers instanceof RoadMesh);

      for (Gantries.Face face : s.speedSymbols) {
         signFace(buffers.getBuffer(RoadMesh.signInk), matrix, face.a(), face.b(), face.c(), face.c(), face.color());
      }
   }

   private static void pavementGeometry(
      Matrix4f matrix,
      MultiBufferSource buffers,
      CityEditor.Surface s,
      RoadRibbon path,
      JunctionSurface mouth,
      boolean selected,
      boolean showPaint,
      List<RoadPaint.Strip> paint,
      List<SlowCrossings.Mark> crossings,
      int guideColor
   ) {
      RoadForm form = s.segment().edge().surfaceForm();
      if (form == null || !form.classic() && form.faces().isEmpty()) {
         if (mouth == null) {
            render(
               matrix,
               buffers,
               path,
               s.segment().edge().profile(),
               selected,
               List.of(),
               s.segment().edge().excavation().spans().stream().anyMatch(RoadCut.Span::roof),
               s.streamed == null ? List.of() : s.streamed.paving()
            );
         } else {
            drawMouth(matrix, buffers, mouth, selected, false);
         }
      } else {
         renderForm(matrix, buffers, s, selected);
      }

      if (showPaint) {
         drawRoadDetail(matrix, buffers, s, mouth, paint, path);
      }

      drawCrossings(matrix, buffers, crossings);
      drawGuides(matrix, buffers, s, guideColor);
   }

   private static void drawRoadDetail(
      Matrix4f matrix, MultiBufferSource buffers, CityEditor.Surface s, JunctionSurface mouth, List<RoadPaint.Strip> strips, RoadRibbon path
   ) {
      RoadForm form = s.segment().edge().surfaceForm();
      if (!strips.isEmpty() && (form == null || !form.classic() && form.faces().isEmpty())) {
         if (mouth != null) {
            drawMouthMarkings(matrix, buffers, mouth);
         } else if (s.segment().edge().profile().bands().stream().anyMatch(b -> b.kind() == CrossSection.Kind.MOTOR || b.kind() == CrossSection.Kind.BUS)) {
            drawStrips(matrix, buffers, strips);
         }
      }

      if (s.approaches != null && !s.approaches.windows().isEmpty()) {
         VertexConsumer ink = buffers.getBuffer(RoadMesh.paintMaterial());

         for (JunctionMarkings.Patch q : JunctionMarkings.railApproachArrows(s.segment(), path, s.approaches)) {
            topFace(ink, matrix, q.a(), q.b(), q.c(), q.d(), 0.036, 15593186);
         }
      }
   }

   private static void renderForm(Matrix4f matrix, MultiBufferSource buffers, CityEditor.Surface surface, boolean selected) {
      RoadGraph.Segment s = surface.segment();
      Point3 origin = s.start().position();
      HashMap<String, CityEditor.Appearance> materials = new HashMap<>();
      RoadForm form = s.edge().surfaceForm();
      List<RoadForm.Face> faces = surface.nativeFaces();

      for (int i = 0; i < faces.size(); i++) {
         RoadForm.Face f = faces.get(i);
         if (f.layer() != RoadForm.Layer.BUS_PAVEMENT) {
            boolean paint = f.layer() == RoadForm.Layer.PAINT;
            // The access host saves JunctionFaces as pairs of triangles.
            // A vertical curb uses a real wall basis just like render() on
            // ordinary sections. X/Z projection collapses its height to zero.
            // Rejoin the original corners before generating material UVs.
            if (form.kind()==RoadForm.Kind.ACCESS_HOST && f.layer()==RoadForm.Layer.WALL
               && f.material().equals("minecraft:smooth_stone") && f.solidDepth()==0
               && Math.abs((f.b().x()-f.a().x())*(f.c().z()-f.a().z())-
                           (f.c().x()-f.a().x())*(f.b().z()-f.a().z()))<1.0E-10
               && (Math.abs(f.b().y()-f.a().y())>1.0E-7 || Math.abs(f.c().y()-f.a().y())>1.0E-7)) {
               i=drawFormFixture(buffers.getBuffer(RenderMaterials.STONE_WALL),matrix,
                  origin.add(new Point3(0,0.008,0)),faces,i,selected?5424592:f.color(),false);
               continue;
            }
            if (f.layer() == RoadForm.Layer.WALL
               && (f.material().isEmpty() || RoadForm.displayMaterial(f).equals("minecraft:smooth_stone"))
               && SlabTexture.downward(f.a(), f.b(), f.c(), f.c())) {
               Point3 lift = origin.add(new Point3(0.0, 0.008, 0.0));
               slabFace(
                  buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE))),
                  matrix,
                  lift.add(f.a()),
                  lift.add(f.b()),
                  lift.add(f.c()),
                  lift.add(f.c()),
                  selected ? 5424592 : f.color()
               );
            } else {
               RoadFixtures.Surface fixture = savedFixture(f);
               if (fixture != null) {
                  VertexConsumer v = buffers.getBuffer(fixtureMaterial(fixture));
                  i = drawFormFixture(
                     v,
                     matrix,
                     origin,
                     faces,
                     i,
                     selected ? 5424592 : f.color(),
                     fixture == RoadFixtures.Surface.LAMP || fixture == RoadFixtures.Surface.TOLL_BEACON
                  );
               } else if ((f.material().isEmpty() || RoadPaint.savedPaint(f))
                  && (f.layer() != RoadForm.Layer.WALK || form.groundMarking(f))
                  && (!form.classic() || f.layer() != RoadForm.Layer.DECK)) {
                  RenderType var10000;
                  if (paint) {
                     var10000 = RoadMesh.paintMaterial();
                  } else {
                     var10000 = RoadMesh.cutout(switch (f.layer()) {
                        case DECK -> ASPHALT;
                        case SOIL -> (ResourceLocation)MATERIALS.get(RoadFixtures.Surface.SOIL);
                        case LEAVES -> (ResourceLocation)MATERIALS.get(RoadFixtures.Surface.LEAVES);
                        case METAL -> (ResourceLocation)MATERIALS.get(RoadFixtures.Surface.METAL);
                        default -> (ResourceLocation)MATERIALS.get(RoadFixtures.Surface.CONCRETE);
                     });
                  }

                  RenderType type = var10000;
                  VertexConsumer v;
                  VertexConsumer var25 = v = !paint && s.edge().surfaceForm().groundMarking(f) && buffers instanceof RoadMesh road
                     ? road.fixtureMarkings(type)
                     : buffers.getBuffer(type);
                  double lift = paint ? 0.036 : 0.008;
                  int color = selected && !paint ? 5424592 : f.color();
                  if (!paint && RoadMesh.partitionsPaint(v)) {
                     GroundMarkingBuffer.split(f.a(), f.b(), f.c(), f.c(), (a, b, cx, d) -> {
                        formTriangle(v, matrix, origin, new RoadForm.Face(a, b, cx, f.color(), f.layer()), lift, color);
                        if (!cx.equals(d)) {
                           formTriangle(v, matrix, origin, new RoadForm.Face(a, cx, d, f.color(), f.layer()), lift, color);
                        }
                     });
                  } else {
                     formTriangle(v, matrix, origin, f, lift, color);
                  }
               } else {
                  String id = RoadForm.displayMaterial(f);
                  if (id.isEmpty()) {
                     id = f.layer() == RoadForm.Layer.DECK ? "splineroads:road/asphalt" : "minecraft:smooth_stone";
                  }

                  CityEditor.Appearance material = materials.computeIfAbsent(id, key -> appearance(key, origin));
                  VertexConsumer v = buffers.getBuffer(PavementMaterial.band(material.texture()));
                  Point3 c = origin.add(f.c());
                  bandFace(
                     v,
                     matrix,
                     origin.add(f.a()),
                     origin.add(f.b()),
                     c,
                     c,
                     f.layer() == RoadForm.Layer.CYCLE_PAVEMENT ? 0.016 : 0.008,
                     selected ? 5424592 : material.color(),
                     material
                  );
               }
            }
         }
      }
   }

   private static int drawFormFixture(VertexConsumer v, Matrix4f matrix, Point3 origin, List<RoadForm.Face> faces, int i, int color, boolean luminous) {
      RoadForm.Face f = faces.get(i);
      Point3 a = f.a();
      Point3 b = f.b();
      Point3 c = f.c();
      Point3 d = c;
      if (i + 1 < faces.size()) {
         RoadForm.Face next = faces.get(i + 1);
         if (a.equals(next.a())
            && f.layer() == next.layer()
            && f.color() == next.color()
            && f.material().equals(next.material())
            && f.solidDepth() == next.solidDepth()) {
            if (c.equals(next.b())) {
               d = next.c();
               i++;
            } else if (b.equals(next.c())) {
               d = c;
               c = b;
               b = next.b();
               i++;
            }
         }
      }

      fixtureFace(v, matrix, origin.add(a), origin.add(b), origin.add(c), origin.add(d), color, luminous);
      return i;
   }

   private static void formTriangle(VertexConsumer v, Matrix4f matrix, Point3 origin, RoadForm.Face f, double lift, int color) {
      if (f.layer() == RoadForm.Layer.WALL) {
         if (!verticalFormWall(v, matrix, origin, f, lift, color)) {
            Point3 raised = origin.add(new Point3(0.0, lift, 0.0));
            Point3 a = raised.add(f.a());
            Point3 b = raised.add(f.b());
            Point3 c = raised.add(f.c());
            fixtureFace(v, matrix, a, b, c, c, color, false, new double[]{a.x(), a.z(), b.x(), b.z(), c.x(), c.z(), c.x(), c.z()});
         }
      } else {
         if (f.layer() != RoadForm.Layer.PAINT && f.layer() != RoadForm.Layer.DECK && f.layer() != RoadForm.Layer.WALK) {
            for (Point3 p : List.of(f.a(), f.b(), f.c(), f.c())) {
               point(v, matrix, origin.add(p), lift, color);
            }
         } else {
            Point3 c = origin.add(f.c());
            roadFace(v, matrix, origin.add(f.a()), origin.add(f.b()), c, c, lift, color, f.layer() == RoadForm.Layer.DECK ? 0.25 : 1.0);
         }
      }
   }

   private static boolean verticalFormWall(VertexConsumer v, Matrix4f m, Point3 origin, RoadForm.Face face, double lift, int color) {
      Point3 ab = face.b().sub(face.a());
      Point3 ac = face.c().sub(face.a());
      Vector3d normal = new Vector3d(ab.x(), ab.y(), ab.z()).cross(ac.x(), ac.y(), ac.z());
      double horizontal = Math.hypot(normal.x, normal.z);
      if (!(horizontal < 1.0E-8) && !(Math.abs(normal.y) >= horizontal)) {
         normal.normalize();
         Vector3f viewNormal = m.transformDirection((float)normal.x, (float)normal.y, (float)normal.z, new Vector3f()).normalize();
         boolean alongX = Math.abs(normal.z) >= Math.abs(normal.x);

         for (Point3 local : List.of(face.a(), face.b(), face.c(), face.c())) {
            Point3 p = origin.add(local);
            int light = PavementLighting.sample(p.x(), p.y() + lift, p.z());
            RoadMesh.litVertex(v, m, p, lift, lift, 15)
               .setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
               .setUv((float)(alongX ? p.x() : p.z()), (float)(-p.y()))
               .setOverlay(OverlayTexture.NO_OVERLAY)
               .setLight(light)
               .setNormal(viewNormal.x, viewNormal.y, viewNormal.z);
         }

         return true;
      } else {
         return false;
      }
   }

   private static void render(Matrix4f m, MultiBufferSource buffers, RoadRibbon ribbon, CrossSection profile, boolean preview, List<RoadPaint.Strip> markings) {
      render(m, buffers, ribbon, profile, preview, markings, false, List.of());
   }

   private static List<RoadRibbon.Station> renderStations(RoadRibbon ribbon, CrossSection profile, boolean roofed) {
      List<RoadRibbon.Station> stations = ribbon.stations();
      double step = !roofed && profile.lighting().side() == StreetLights.Side.OFF && !profile.lighting().sidewalk() ? 32.0 : 3.0;
      boolean subdivide = false;

      for (int i = 1; i < stations.size(); i++) {
         if (stations.get(i).length() - stations.get(i - 1).length() > step) {
            subdivide = true;
            break;
         }
      }

      if (!subdivide) {
         return stations;
      } else {
         ArrayList<RoadRibbon.Station> sampled = new ArrayList<>();
         sampled.add(stations.get(0));

         for (int ix = 1; ix < stations.size(); ix++) {
            double from = stations.get(ix - 1).length();
            double to = stations.get(ix).length();
            int count = (int)Math.ceil((to - from) / step);

            for (int j = 1; j < count; j++) {
               sampled.add(ribbon.station(from + (to - from) * j / count));
            }

            sampled.add(stations.get(ix));
         }

         return sampled;
      }
   }

   private static void render(
      Matrix4f m,
      MultiBufferSource buffers,
      RoadRibbon ribbon,
      CrossSection profile,
      boolean preview,
      List<RoadPaint.Strip> markings,
      boolean roofed,
      List<PlantingPavement> paving
   ) {
      double width = profile.width();
      double start = -width / 2.0;
      List<RoadRibbon.Station> stations = renderStations(ribbon, profile, roofed);
      Point3 materialOrigin = stations.get(0).center();
      HashMap<String, CityEditor.Appearance> materials = new HashMap<>();

      for (CrossSection.Band band : profile.bands()) {
         double end = start + band.width();
         double center = (start + end) / 2.0;
         double lift = band.height() + (band.kind() == CrossSection.Kind.RAILBED ? 0.003 : 0.008);
         PlantingPavement.Emit draw = (p, q, r, t, id) -> {
            CityEditor.Appearance app = materials.computeIfAbsent(id, key -> appearance(key, materialOrigin));
            VertexConsumer road = buffers.getBuffer(PavementMaterial.band(app.texture()));
            bandFace(road, m, p, q, r, t, lift, preview ? 5424592 : app.color(), app);
         };

         for (int i = 1; i < stations.size(); i++) {
            RoadRibbon.Station a = stations.get(i - 1);
            RoadRibbon.Station b = stations.get(i);
            String id = ribbon.surfaceMaterial(band, (a.length() + b.length()) / 2.0, center);
            a = ribbon.band(a, center);
            b = ribbon.band(b, center);
            if (!paving.isEmpty() && band.kind() == CrossSection.Kind.PLANTING && !ribbon.dividerOpening((a.length() + b.length()) / 2.0, center, 0.0)) {
               PlantingPavement.emit(paving, band.id(), a.length(), b.length(), a.at(start), a.at(end), b.at(end), b.at(start), id, draw);
            } else {
               draw.face(a.at(start), a.at(end), b.at(end), b.at(start), id);
            }
         }

         start = end;
      }

      VertexConsumer wall = buffers.getBuffer(CityEditor.RenderMaterials.STONE_WALL);

      for (int ix = 1; ix < stations.size(); ix++) {
         double offset = -width / 2.0;

         for (int k = 0; k < profile.bands().size(); k++) {
            CrossSection.Band band = profile.bands().get(k);
            double next = offset + band.width();
            double top = band.height() + 0.008;
            RoadRibbon.Station rawA = stations.get(ix - 1);
            RoadRibbon.Station rawB = stations.get(ix);
            RoadRibbon.Station a = ribbon.band(rawA, (offset + next) / 2.0);
            RoadRibbon.Station b = ribbon.band(rawB, (offset + next) / 2.0);
            double bottomA = RoadEnvelope.bandBottom(band, rawA, a) + 0.008;
            double bottomB = RoadEnvelope.bandBottom(band, rawB, b) + 0.008;
            if (k == 0) {
               side(wall, m, b.at(offset), a.at(offset), bottomB, bottomA, top);
            }

            if (k + 1 == profile.bands().size()) {
               side(wall, m, a.at(next), b.at(next), bottomA, bottomB, top);
            } else {
               CrossSection.Band neighbor = profile.bands().get(k + 1);
               double mid = next + neighbor.width() / 2.0;
               double outside = neighbor.height() + 0.008;
               Point3 a1 = ribbon.band(stations.get(ix - 1), mid).at(next).add(new Point3(0.0, outside, 0.0));
               Point3 b1 = ribbon.band(stations.get(ix), mid).at(next).add(new Point3(0.0, outside, 0.0));
               Point3 a2 = a.at(next).add(new Point3(0.0, top, 0.0));
               Point3 b2 = b.at(next).add(new Point3(0.0, top, 0.0));
               if (Math.abs(a1.y() - a2.y()) > 1.0E-7 || Math.abs(b1.y() - b2.y()) > 1.0E-7) {
                  fixtureFace(wall, m, a1, b1, b2, a2, 11119017);
               }
            }

            Point3 downA = new Point3(0.0, bottomA, 0.0);
            Point3 downB = new Point3(0.0, bottomB, 0.0);
            slabFace(wall, m, a.at(offset).add(downA), b.at(offset).add(downB), b.at(next).add(downB), a.at(next).add(downA), 8882055);
            if (ix == 1 && ribbon.branchSideAtStart() == 0) {
               side(wall, m, a.at(offset), a.at(next), bottomA, bottomA, top);
            }

            if (ix == stations.size() - 1 && ribbon.branchSideAtEnd() == 0) {
               side(wall, m, b.at(next), b.at(offset), bottomB, bottomB, top);
            }

            offset = next;
         }
      }

      if (!profile.bands().stream().noneMatch(bx -> bx.kind() == CrossSection.Kind.MOTOR || bx.kind() == CrossSection.Kind.BUS)) {
         drawStrips(m, buffers, markings);
      }
   }

   private static void drawStrips(Matrix4f m, MultiBufferSource buffers, List<RoadPaint.Strip> markings) {
      if (!markings.isEmpty()) {
         VertexConsumer paint = buffers.getBuffer(RoadMesh.paintMaterial());

         for (RoadPaint.Strip s : markings) {
            topFace(paint, m, s.a().at(s.left()), s.a().at(s.right()), s.b().at(s.right()), s.b().at(s.left()), s.lift(), s.color());
         }
      }
   }

   private static void drawCrossings(Matrix4f m, MultiBufferSource buffers, List<SlowCrossings.Mark> marks) {
      if (!marks.isEmpty()) {
         VertexConsumer ink = buffers.getBuffer(RoadMesh.paintMaterial());

         for (SlowCrossings.Mark mark : marks) {
            topFace(ink, m, mark.a(), mark.b(), mark.c(), mark.c(), 0.0, 16250603);
         }
      }
   }

   private static void ghostSign(VertexConsumer v, Matrix4f m, JunctionFurniture.Sign sign) {
      for (Gantries.Face f : sign.faces()) {
         for (Point3 point : List.of(f.a(), f.b(), f.c(), f.c())) {
            v.addVertex(m, (float)point.x(), (float)point.y(), (float)point.z()).setColor(128, 211, 255, 72);
         }
      }

      for (RoadFixtures.Part part : sign.parts()) {
         if (part.visible()) {
            ghostParts(v, m, List.of(part));
         }
      }
   }

   private static void ghostParts(VertexConsumer v, Matrix4f matrix, List<RoadFixtures.Part> parts) {
      for (RoadFixtures.Part part : parts) {
         List<Point3> low = part.bottom();
         List<Point3> high = part.top();
         ghostFace(v, matrix, low);
         ghostFace(v, matrix, high);

         for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            ghostFace(v, matrix, List.of(low.get(i), low.get(j), high.get(j), high.get(i)));
         }
      }
   }

   private static void ghostFace(VertexConsumer v, Matrix4f m, List<Point3> points) {
      for (Point3 p : points) {
         v.addVertex(m, (float)p.x(), (float)p.y(), (float)p.z()).setColor(128, 211, 255, 95);
      }
   }

   private static void drawHub(Matrix4f matrix, MultiBufferSource buffers, RoadJunctions.Hub hub) {
      drawHub(matrix, buffers, hub, null);
   }

   private static void drawHub(Matrix4f matrix, MultiBufferSource buffers, RoadJunctions.Hub hub, Map<CityEditor.MaterialKey, CityEditor.Appearance> resolved) {
      renderFixtures(matrix, buffers, hub.boards());
      VertexConsumer panel = buffers.getBuffer(RoadMesh.signBody);

      for (Gantries.Face f : hub.signs()) {
         if (!f.plate()) {
            fixtureFace(panel, matrix, f.a(), f.b(), f.c(), f.c(), f.color());
         } else {
            VertexConsumer ink = buffers.getBuffer(RoadMesh.signPlate);
            int color = f.color();

            for (Point3 p : List.of(f.a(), f.b(), f.c(), f.c())) {
               int light = PavementLighting.sample(p.x(), p.y(), p.z());
               RoadMesh.litVertex(ink, matrix, p, 0.0, 0.0, 15)
                  .setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
                  .setUv(0.5F, 0.5F)
                  .setLight(light);
            }

            panel = buffers.getBuffer(RoadMesh.signBody);
         }
      }

      drawHubPavement(matrix, buffers, hub, 14474460, resolved);
   }

   private static void drawHubPavement(
      Matrix4f matrix, MultiBufferSource buffers, RoadJunctions.Hub hub, int pavement, Map<CityEditor.MaterialKey, CityEditor.Appearance> resolved
   ) {
      VertexConsumer v = buffers.getBuffer(RoadMesh.cutout(ASPHALT));

      for (RoadEnvelope.Deck face : hub.deck()) {
         if (face.strip() != -2) {
            roadFace(v, matrix, face.a(), face.b(), face.c(), face.c(), 0.008, pavement, 0.25);
         }
      }

      VertexConsumer ink = buffers.getBuffer(RoadMesh.paintMaterial());
      HashMap<String, CityEditor.Appearance> appearances = new HashMap<>();

      for (JunctionMarkings.Patch q : hub.paint()) {
         if (q.kind() == JunctionMarkings.Kind.WALK_WALL) {
            Point3 lift = new Point3(0.0, 0.008, 0.0);
            fixtureFace(
               buffers.getBuffer(CityEditor.RenderMaterials.STONE_WALL), matrix, q.a().add(lift), q.b().add(lift), q.c().add(lift), q.d().add(lift), 11119017
            );
            ink = buffers.getBuffer(RoadMesh.paintMaterial());
         } else {
            boolean divider = q.kind() == JunctionMarkings.Kind.DIVIDER || q.kind() == JunctionMarkings.Kind.GREEN_DIVIDER;
            if (!divider && q.kind() != JunctionMarkings.Kind.WALK && q.kind() != JunctionMarkings.Kind.CURB) {
               int color = switch (q.kind()) {
                  case TACTILE -> 14792777;
                  case TACTILE_RIDGE -> 15188835;
                  default -> 15593186;
               };

               double lift = switch (q.kind()) {
                  case TACTILE -> 0.017;
                  case TACTILE_RIDGE -> 0.037;
                  default -> 0.024;
               };
               topFace(ink, matrix, q.a(), q.b(), q.c(), q.d(), lift, color);
            } else {
               if (!divider && q.kind() != JunctionMarkings.Kind.WALK) {
                  fixtureFace(buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE))), matrix, q.a(), q.b(), q.c(), q.d(), 12040119);
               } else {
                  CityEditor.Appearance surface = appearances.computeIfAbsent(q.material(), id -> {
                     CityEditor.Appearance value = appearance(id, q.a());
                     if (resolved != null) {
                        resolved.put(new CityEditor.MaterialKey(id, q.a()), value);
                     }

                     return value;
                  });
                  VertexConsumer stone = buffers.getBuffer(PavementMaterial.band(surface.texture()));
                  bandFace(stone, matrix, q.a(), q.b(), q.c(), q.d(), divider ? 0.016 : 0.008, divider ? surface.color() : 16777215, surface);
               }

               ink = buffers.getBuffer(RoadMesh.paintMaterial());
            }
         }
      }
   }

   private static void drawGuides(Matrix4f matrix, MultiBufferSource buffers, CityEditor.Surface s, int color) {
      if (!s.taperGuides.isEmpty()) {
         VertexConsumer lines = buffers.getBuffer(RoadMesh.paintMaterial());

         for (List<Point3> guide : s.taperGuides) {
            for (int i = 1; i < guide.size(); i++) {
               Point3 a = guide.get(i - 1);
               Point3 b = guide.get(i);
               double dx = b.x() - a.x();
               double dz = b.z() - a.z();
               double len = Math.hypot(dx, dz);
               if (!(len < 1.0E-8)) {
                  double ox = -dz / len * 0.075;
                  double oz = dx / len * 0.075;
                  topFace(
                     lines,
                     matrix,
                     RoadFixtures.offset(a, ox, 0.0, oz),
                     RoadFixtures.offset(b, ox, 0.0, oz),
                     RoadFixtures.offset(b, -ox, 0.0, -oz),
                     RoadFixtures.offset(a, -ox, 0.0, -oz),
                     0.018,
                     color
                  );
               }
            }
         }
      }
   }

   private static void drawMouth(Matrix4f matrix, MultiBufferSource buffers, JunctionSurface mesh, boolean selected, boolean paint) {
      HashMap<String, CityEditor.Appearance> appearances = new HashMap<>();

      for (JunctionFaces.Quad q : mesh.quads) {
         if (q.layer() != JunctionFaces.Layer.PAINT) {
            CityEditor.Appearance material = appearances.computeIfAbsent(
               q.material(), key -> key.isEmpty() ? new CityEditor.Appearance(WHITE, 16777215) : appearance(key, q.a())
            );
            VertexConsumer v = buffers.getBuffer(
               q.layer() == JunctionFaces.Layer.BAND ? PavementMaterial.band(material.texture()) : RoadMesh.cutout(material.texture())
            );
            int color = q.layer() == JunctionFaces.Layer.BAND ? (selected ? 5424592 : material.color()) : q.color();
            if (q.layer() == JunctionFaces.Layer.WALL) {
               Point3 lift = new Point3(0.0, q.lift(), 0.0);
               Point3 a = q.a().add(lift);
               Point3 b = q.b().add(lift);
               Point3 c = q.c().add(lift);
               Point3 d = q.d().add(lift);
               if (SlabTexture.downward(a, b, c, d)) {
                  slabFace(v, matrix, a, b, c, d, color);
               } else {
                  fixtureFace(v, matrix, a, b, c, d, color);
               }
            } else {
               bandFace(v, matrix, q.a(), q.b(), q.c(), q.d(), q.lift(), color, material);
            }
         }
      }

      if (paint) {
         drawMouthMarkings(matrix, buffers, mesh);
      }
   }

   private static void drawMouthMarkings(Matrix4f matrix, MultiBufferSource buffers, JunctionSurface mesh) {
      VertexConsumer ink = buffers.getBuffer(RoadMesh.paintMaterial());

      for (JunctionFaces.Quad q : mesh.quads) {
         if (q.layer() == JunctionFaces.Layer.PAINT) {
            topFace(ink, matrix, q.a(), q.b(), q.c(), q.d(), q.lift(), q.color());
         }
      }
   }

   private static SignTextLayout.Label prepareSign(String text) {
      Font font = EditorStyle.font();
      FormattedCharSequence glyphs = EditorStyle.styled(text).getVisualOrderText();
      return new SignTextLayout.Label(glyphs, font.width(glyphs), 9);
   }

   private static boolean drawSign(Matrix4f view, MultiBufferSource buffers, Gantries.Inscription sign, Vec3 camera) {
      if (!SignTextLayout.inRange(sign, camera)) {
         return false;
      } else {
         Minecraft mc = Minecraft.getInstance();
         Font font = EditorStyle.font();
         SignTextLayout.Label label = sign.fitInk() ? junctionLayouts.get(sign.text(), font, prepareJunction) : signLayouts.get(sign.text(), font, prepareSign);
         int w = label.width();
         if (w <= 0) {
            return false;
         } else {
            float scale = (float)Math.min(
               sign.width() / (sign.fitInk() ? label.inkWidth() : w), sign.height() / (sign.fitInk() ? label.inkHeight() : label.lineHeight())
            );
            Point3 p = sign.center();
            Matrix4f pose = SignTextLayout.pose(signPose, view, sign, camera, scale);
            if (!SignTextLayout.frontFacing(pose)) {
               return false;
            } else {
               font.drawInBatch(
                  label.glyphs(),
                  sign.fitInk() ? label.x() : -w / 2.0F,
                  sign.fitInk() ? label.y() : -label.lineHeight() / 2.0F,
                  0xFF000000 | sign.color(),
                  false,
                  pose,
                  buffers,
                  DisplayMode.NORMAL,
                  0,
                  signLighting.get(mc.level, mc.level.getGameTime(), signLightPosition.set(p.x(), p.y(), p.z()).asLong(), readSignLight)
               );
               return true;
            }
         }
      }
   }

   private static Map<RoadFixtures.Surface, ResourceLocation> materials() {
      EnumMap<RoadFixtures.Surface, ResourceLocation> result = new EnumMap<>(RoadFixtures.Surface.class);

      for (RoadFixtures.Surface surface : RoadFixtures.Surface.values()) {
         String name = switch (surface) {
            case PAINT, ROAD_MARKING, SIGN_BOARD, ROAD_PAVEMENT -> "";
            case METAL, SIGN_METAL -> "iron_block";
            case CONCRETE, PIER -> "smooth_stone";
            case SOIL -> "dirt";
            case LEAVES -> "oak_leaves";
            case GLASS -> "";
            case LAMP, TOLL_BEACON, TOLL_STRUCTURE -> "";
            default -> surface.name().toLowerCase(Locale.ROOT);
         };
         if (!name.isEmpty()) {
            result.put(surface, ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/" + name + ".png"));
         }
      }

      result.put(RoadFixtures.Surface.PAINT, WHITE);
      result.put(RoadFixtures.Surface.SIGN_BOARD, WHITE);
      result.put(RoadFixtures.Surface.ROAD_MARKING, WHITE);
      result.put(RoadFixtures.Surface.ROAD_PAVEMENT, ASPHALT);
      result.put(RoadFixtures.Surface.LAMP, WHITE);
      result.put(RoadFixtures.Surface.TOLL_BEACON, WHITE);
      result.put(RoadFixtures.Surface.TOLL_STRUCTURE, WHITE);
      result.put(RoadFixtures.Surface.GLASS, ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/sr_glass.png"));
      return Map.copyOf(result);
   }

   private static void signFace(VertexConsumer v, Matrix4f matrix, Point3 a, Point3 b, Point3 c, Point3 d, int color) {
      for (Point3 p : List.of(a, b, c, d)) {
         int light = PavementLighting.sample(p.x(), p.y(), p.z());
         RoadMesh.litVertex(v, matrix, p, 0.0, 0.0, 15).setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255).setUv(0.5F, 0.5F).setLight(light);
      }
   }

   private static void fixtureFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, int color) {
      fixtureFace(v, m, a, b, c, d, color, false);
   }

   private static void slabFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, int color) {
      fixtureFace(v, m, a, b, c, d, color, false, SlabTexture.coordinates(a, b, c, d));
   }

   private static void fixtureFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, int color, boolean luminous) {
      if (RoadMesh.partitionsPaint(v)) {
         GroundMarkingBuffer.split(a, b, c, d, (p, q, r, s) -> fixtureFace(v, m, p, q, r, s, color, luminous, null));
      } else {
         fixtureFace(v, m, a, b, c, d, color, luminous, null);
      }
   }

   private static void fixtureFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, int color, boolean luminous, double[] uv) {
      FixtureQuad.emit(v, m, a, b, c, d, color, luminous, uv, FIXTURE_VERTEX);
   }

   private static void fixtureVertex(
      VertexConsumer v, Matrix4f matrix, Point3 point, int color, boolean luminous, float u, float textureV, float normalX, float normalY, float normalZ
   ) {
      int light = luminous ? 15728880 : PavementLighting.sample(point.x(), point.y(), point.z());
      (luminous ? RoadMesh.vertex(v, matrix, point, 0.0) : RoadMesh.litVertex(v, matrix, point, 0.0, 0.0, 15))
         .setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
         .setUv(u, textureV)
         .setOverlay(OverlayTexture.NO_OVERLAY)
         .setLight(light)
         .setNormal(normalX, normalY, normalZ);
   }

   private static void liningFace(VertexConsumer v, Matrix4f matrix, RoadFixtures.Part part, List<Point3> base, List<Point3> top, int... vertices) {
      RoadFixtures.Lining run = part.lining();
      Point3[] points = new Point3[4];
      double[] uv = new double[8];
      boolean horizontal = vertices[0] / 4 == vertices[2] / 4;
      boolean endCap = !horizontal && run.along(vertices[0] % 4) == run.along(vertices[1] % 4);

      for (int i = 0; i < 4; i++) {
         int n = vertices[i];
         int corner = n % 4;
         Point3 p = (n < 4 ? base : top).get(corner);
         points[i] = p;
         uv[i * 2] = endCap ? run.across(corner) : run.along(corner) - Math.floor(run.from());
         uv[i * 2 + 1] = horizontal ? run.across(corner) : -p.y();
      }

      fixtureFace(v, matrix, points[0], points[1], points[2], points[3], part.color(), part.surface() == RoadFixtures.Surface.LAMP, uv);
   }

   private static RenderType fixtureMaterial(RoadFixtures.Surface surface) {
      return switch (surface) {
         case SIGN_BOARD -> RoadMesh.tollBoard;
         default -> RoadMesh.cutout(MATERIALS.get(surface));
         case SIGN_METAL -> RoadMesh.signMetal;
         case LAMP -> RoadMesh.emissive;
         case TOLL_BEACON -> RoadMesh.signalLenses;
         case TOLL_STRUCTURE -> RoadMesh.tollStructure;
      };
   }

   static void renderFixtures(Matrix4f m, MultiBufferSource buffers, List<RoadFixtures.Part> fixtures) {
      renderFixtures(m, buffers, fixtures, false);
   }

   private static void renderFixtures(Matrix4f m, MultiBufferSource buffers, List<RoadFixtures.Part> fixtures, boolean baked) {
      if (!fixtures.isEmpty()) {
         byte[] hidden = baked ? FixtureEndCaps.hidden(fixtures) : null;

         for (int partIndex = 0; partIndex < fixtures.size(); partIndex++) {
            RoadFixtures.Part part = fixtures.get(partIndex);
            if (part.visible()) {
               RenderType type = fixtureMaterial(part.surface());
               VertexConsumer v = part.surface() == RoadFixtures.Surface.ROAD_MARKING && buffers instanceof RoadMesh road
                  ? road.fixtureMarkings(type)
                  : buffers.getBuffer(type);
               List<Point3> a = part.bottom();
               List<Point3> b = part.top(a);
               boolean luminous = part.surface() == RoadFixtures.Surface.LAMP || part.surface() == RoadFixtures.Surface.TOLL_BEACON;
               int color = part.color();
               if (part.surface() == RoadFixtures.Surface.PIER) {
                  PierMesh.emit(v, m, fixtures, partIndex, a, b, FIXTURE_VERTEX);
               } else if (part.surface() == RoadFixtures.Surface.ROAD_MARKING) {
                  fixtureFace(v, m, b.get(0), b.get(1), b.get(2), b.get(3), color, false);
               } else if (part.surface() == RoadFixtures.Surface.ROAD_PAVEMENT) {
                  roadFace(v, m, b.get(0), b.get(1), b.get(2), b.get(3), 0.008, 14474460, 0.25);
                  VertexConsumer wall = buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE)));
                  slabFace(wall, m, a.get(3), a.get(2), a.get(1), a.get(0), 8882055);

                  for (int i = 0; i < 4; i++) {
                     int k = (i + 1) % 4;
                     fixtureFace(wall, m, a.get(i), a.get(k), b.get(k), b.get(i), 11119017, false);
                  }
               } else if (part.surface() == RoadFixtures.Surface.SIGN_BOARD) {
                  signFace(v, m, b.get(0), b.get(1), b.get(2), b.get(3), color);
                  signFace(v, m, a.get(3), a.get(2), a.get(1), a.get(0), color);

                  for (int i = 0; i < 4; i++) {
                     int k = (i + 1) % 4;
                     signFace(v, m, a.get(i), a.get(k), b.get(k), b.get(i), color);
                  }
               } else if (part.lining() != null) {
                  if (luminous) {
                     liningFace(v, m, part, a, b, 3, 2, 1, 0);
                  } else {
                     liningFace(v, m, part, a, b, 4, 5, 6, 7);
                     liningFace(v, m, part, a, b, 3, 2, 1, 0);

                     for (int i = 0; i < 4; i++) {
                        if ((i != 0 || part.lining().startCap()) && (i != 2 || part.lining().endCap())) {
                           int k = (i + 1) % 4;
                           liningFace(v, m, part, a, b, i, k, k + 4, i + 4);
                        }
                     }
                  }
               } else {
                  fixtureFace(v, m, b.get(0), b.get(1), b.get(2), b.get(3), color, luminous);
                  fixtureFace(v, m, a.get(3), a.get(2), a.get(1), a.get(0), color, luminous);

                  for (int ix = 0; ix < 4; ix++) {
                     if (hidden == null || (hidden[partIndex] & 1 << ix) == 0) {
                        int k = (ix + 1) % 4;
                        fixtureFace(v, m, a.get(ix), a.get(k), b.get(k), b.get(ix), color, luminous);
                     }
                  }
               }
            }
         }
      }
   }

   private static Map<String, RoadFixtures.Surface> savedFixtures() {
      HashMap<String, RoadFixtures.Surface> result = new HashMap<>();

      for (RoadFixtures.Surface surface : RoadFixtures.Surface.values()) {
         result.put(surface.formMaterial, surface);
         if (surface.name().endsWith("_LOG") || surface.name().endsWith("_LEAVES")) {
            result.put("minecraft:" + surface.name().toLowerCase(Locale.ROOT), surface);
         }
      }

      return Map.copyOf(result);
   }

   private static RoadFixtures.Surface savedFixture(RoadForm.Face face) {
      return switch (face.layer()) {
         case SOIL, LEAVES, METAL, WALL -> {
            if (!face.material().isEmpty()) {
               yield SAVED_FIXTURES.get(face.material());
            } else {
               switch (face.layer()) {
                  case SOIL:
                     yield RoadFixtures.Surface.SOIL;
                  case LEAVES:
                     yield RoadFixtures.Surface.LEAVES;
                  case METAL:
                     yield RoadFixtures.Surface.METAL;
                  default:
                     yield null;
               }
            }
         }
         default -> null;
      };
   }

   private static CityEditor.Appearance appearance(String material, Point3 where) {
      Map<CityEditor.MaterialKey, CityEditor.Appearance> captured = backgroundAppearances.get();
      if (captured != null) {
         CityEditor.Appearance value = captured.get(new CityEditor.MaterialKey(material, where));
         if (value == null) {
            throw new IllegalStateException("未捕获的道路材质位置: " + material + " @ " + where);
         } else {
            return value;
         }
      } else {
         if (material.equals("splineroads:surface/central_divider_wall")) {
            material = "minecraft:smooth_stone";
         }

         if (!material.equals("splineroads:road/asphalt") && !material.equals("splineroads:road/bus_asphalt")) {
            Minecraft mc = Minecraft.getInstance();
            ResourceLocation key = ResourceLocation.tryParse(material);
            DefaultedRegistry<Block> registry = BuiltInRegistries.BLOCK;
            if (key != null && registry.containsKey(key)) {
               BlockState state = ((Block)registry.get(key)).defaultBlockState();
               BakedModel model = mc.getBlockRenderer().getBlockModel(state);
               List<BakedQuad> quads = model.getQuads(state, Direction.UP, RandomSource.create(0L));
               BakedQuad quad = quads.isEmpty() ? null : quads.get(0);
               TextureAtlasSprite sprite = quad == null ? model.getParticleIcon() : quad.getSprite();
               ResourceLocation id = sprite.contents().name();
               int color = quad != null && quad.isTinted()
                  ? mc.getBlockColors().getColor(state, mc.level, BlockPos.containing(where.x(), where.y(), where.z()), quad.getTintIndex())
                  : 16777215;
               return new CityEditor.Appearance(ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png"), color, sprite);
            } else {
               return new CityEditor.Appearance(ASPHALT, 16777215);
            }
         } else {
            return new CityEditor.Appearance(ASPHALT, 14474460);
         }
      }
   }

   private static void renderBoundary(Matrix4f m, MultiBufferSource buffers, List<BoundaryMesh.Face> faces) {
      if (!faces.isEmpty()) {
         HashMap<String, CityEditor.Appearance> materials = new HashMap<>();

         for (BoundaryMesh.Face f : faces) {
            CityEditor.Appearance appearance = materials.computeIfAbsent(f.material(), id -> appearance(id, f.a()));
            VertexConsumer v = buffers.getBuffer(RoadMesh.cutout(appearance.texture()));
            if (f.endCap()) {
               Point3 a = f.a();
               Point3 b = f.b();
               Point3 c = f.c();
               double nx = (b.y() - a.y()) * (c.z() - a.z()) - (b.z() - a.z()) * (c.y() - a.y());
               double nz = (b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x());
               boolean alongZ = Math.abs(nx) > Math.abs(nz);
               double au = alongZ ? a.z() - f.cellZ() : a.x() - f.cellX();
               double bu = alongZ ? b.z() - f.cellZ() : b.x() - f.cellX();
               double cu = alongZ ? c.z() - f.cellZ() : c.x() - f.cellX();
               double[] uv = new double[]{au, -a.y(), bu, -b.y(), cu, -c.y(), cu, -c.y()};
               if (f.side() == 0) {
                  Point3 at = TunnelRoofContact.exposedSample(f);
                  int light = PavementLighting.sample(at.x(), at.y(), at.z());
                  FixtureQuad.emit(
                     v,
                     m,
                     a,
                     b,
                     c,
                     c,
                     appearance.color(),
                     false,
                     uv,
                     (consumer, matrix, point, color, luminous, u, t, x, y, z) -> RoadMesh.litVertex(consumer, matrix, point, at)
                        .setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
                        .setUv(u, t)
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light)
                        .setNormal(x, y, z)
                  );
               } else {
                  fixtureFace(v, m, a, b, c, c, appearance.color(), false, uv);
               }
            } else if (appearance.texture().equals(ASPHALT)) {
               roadFace(v, m, f.a(), f.b(), f.c(), f.c(), 0.004, appearance.color(), 0.25);
            } else {
               topFace(v, m, f.a(), f.b(), f.c(), f.c(), 0.004, appearance.color(), f.cellX(), f.cellZ());
            }
         }
      }
   }

   private static void side(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, double bottomA, double bottomB, double top) {
      fixtureFace(
         v,
         m,
         a.add(new Point3(0.0, bottomA, 0.0)),
         b.add(new Point3(0.0, bottomB, 0.0)),
         b.add(new Point3(0.0, top, 0.0)),
         a.add(new Point3(0.0, top, 0.0)),
         11119017
      );
   }

   private static void topFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color) {
      roadFace(v, m, a, b, c, d, lift, color, 1.0);
   }

   private static void bandFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color, CityEditor.Appearance material) {
      if (RoadMesh.terrain() && material.sprite() != null) {
         PavementExposure.partition(a, b, c, d, 1, (p, q, r, s, covered) -> rawTop(v, m, p, q, r, s, lift, color, 0, 0, 1.0, covered, material.sprite()));
      } else {
         roadFace(v, m, a, b, c, d, lift, color, material.texture().equals(ASPHALT) ? 0.25 : 1.0);
      }
   }

   private static void roadFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color, double uvScale) {
      if (RoadMesh.partitionsPaint(v)) {
         GroundMarkingBuffer.split(a, b, c, d, (p, q, r, s) -> roadFacePart(v, m, p, q, r, s, lift, color, uvScale));
      } else {
         roadFacePart(v, m, a, b, c, d, lift, color, uvScale);
      }
   }

   private static void roadFacePart(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color, double uvScale) {
      if (!RoadMesh.terrain()) {
         rawTop(v, m, a, b, c, d, lift, color, 0, 0, uvScale, false);
      } else {
         PavementExposure.partition(a, b, c, d, uvScale == 0.25 ? 4 : 0, (p, q, r, s, covered) -> rawTop(v, m, p, q, r, s, lift, color, 0, 0, uvScale, covered));
      }
   }

   private static void topFace(VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color, int tileX, int tileZ) {
      rawTop(v, m, a, b, c, d, lift, color, tileX, tileZ, 1.0, false);
   }

   private static void rawTop(
      VertexConsumer v, Matrix4f m, Point3 a, Point3 b, Point3 c, Point3 d, double lift, int color, int tileX, int tileZ, double scale, boolean covered
   ) {
      TextureAtlasSprite sprite = RoadMesh.terrain() && scale == 0.25 ? PavementMaterial.sprite() : null;
      rawTop(v, m, a, b, c, d, lift, color, tileX, tileZ, scale, covered, sprite);
   }

   private static void rawTop(
      VertexConsumer v,
      Matrix4f m,
      Point3 a,
      Point3 b,
      Point3 c,
      Point3 d,
      double lift,
      int color,
      int tileX,
      int tileZ,
      double scale,
      boolean covered,
      TextureAtlasSprite sprite
   ) {
      double normalY = (c.z() - a.z()) * (d.x() - b.x()) - (c.x() - a.x()) * (d.z() - b.z());
      if (normalY < 0.0) {
         if (c.equals(d)) {
            Point3 originalB = b;
            b = c;
            c = originalB;
            d = originalB;
         } else {
            Point3 originalB = b;
            b = d;
            d = originalB;
         }
      }

      double scaleU = scale;
      double scaleV = scale;
      double originU = 0.0;
      double originV = 0.0;
      if (sprite != null) {
         int repeat = (int)Math.round(1.0 / scale);
         tileX = repeat * (int)Math.floor((a.x() + b.x() + c.x() + d.x()) / (4 * repeat));
         tileZ = repeat * (int)Math.floor((a.z() + b.z() + c.z() + d.z()) / (4 * repeat));
         originU = sprite.getU0();
         originV = sprite.getV0();
         scaleU = scale * (sprite.getU1() - originU);
         scaleV = scale * (sprite.getV1() - originV);
      }

      point(v, m, a, lift, color, originU + (a.x() - tileX) * scaleU, originV + (a.z() - tileZ) * scaleV, covered);
      point(v, m, b, lift, color, originU + (b.x() - tileX) * scaleU, originV + (b.z() - tileZ) * scaleV, covered);
      point(v, m, c, lift, color, originU + (c.x() - tileX) * scaleU, originV + (c.z() - tileZ) * scaleV, covered);
      point(v, m, d, lift, color, originU + (d.x() - tileX) * scaleU, originV + (d.z() - tileZ) * scaleV, covered);
   }

   private static void point(VertexConsumer v, Matrix4f m, Point3 p, double lift, int color) {
      point(v, m, p, lift, color, p.x(), p.z());
   }

   private static void point(VertexConsumer v, Matrix4f m, Point3 p, double lift, int color, double u, double t) {
      point(v, m, p, lift, color, u, t, false);
   }

   private static void point(VertexConsumer v, Matrix4f m, Point3 p, double lift, int color, double u, double t, boolean covered) {
      int light = PavementLighting.sample(p.x(), p.y() + lift + 0.025, p.z());
      if (covered) {
         light = LightTexture.pack(LightTexture.block(light), Math.min(12, LightTexture.sky(light)));
      }

      RoadMesh.litVertex(v, m, p, lift, lift + 0.025, covered ? 12 : 15)
         .setColor(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF, 255)
         .setUv((float)u, (float)t)
         .setOverlay(OverlayTexture.NO_OVERLAY)
         .setLight(light)
         .setNormal(m.m10(), m.m11(), m.m12());
   }

   private CityEditor() {
   }

   record Appearance(ResourceLocation texture, int color, TextureAtlasSprite sprite) {
      Appearance(ResourceLocation texture, int color) {
         this(texture, color, null);
      }
   }

   private static final class HubMesh {
      final RoadJunctions.Hub hub;
      final AABB bounds;
      RoadMesh mesh;
      long stamp;
      long epoch;
      PavementLighting.Samples samples;
      Map<CityEditor.MaterialKey, CityEditor.Appearance> materials;

      HubMesh(RoadJunctions.Hub hub) {
         this.hub = hub;
         Point3 pos = hub.node().position();
         double radius = 0.0;

         for (Entry<UUID, Double> arm : hub.cuts().entrySet()) {
            CityEditor.Surface s = CityEditor.surface(arm.getKey());
            radius = Math.max(radius, arm.getValue() + (s == null ? 0.0 : s.segment().edge().profile().width()));
         }

         AABB box = new AABB(pos.x(), pos.y(), pos.z(), pos.x(), pos.y(), pos.z()).inflate(radius + 35.0);

         for (JunctionFurniture.Sign sign : hub.furniture()) {
            Point3 foot = sign.foot();
            box = box.minmax(new AABB(foot.x() - 5.0, foot.y() - 1.0, foot.z() - 5.0, foot.x() + 5.0, foot.y() + 9.0, foot.z() + 5.0));
         }

         this.bounds = box;
      }

      boolean refresh(ClientLevel level) {
         if (this.samples != null && RoadMesh.supportsBackground()) {
            for (Entry<CityEditor.MaterialKey, CityEditor.Appearance> entry : this.materials.entrySet()) {
               if (!entry.getValue().equals(CityEditor.resolveMaterial(entry.getKey()))) {
                  return false;
               }
            }

            return this.mesh.relight(this.samples.resample(level));
         } else {
            return false;
         }
      }

      void rebuild() {
         this.close();
         this.mesh = new RoadMesh(this.hub.node().position());
         if (RoadMesh.supportsBackground()) {
            this.samples = new PavementLighting.Samples();
            this.materials = new HashMap<>();
            PavementLighting.capture(this.samples);
         }

         try {
            CityEditor.drawHub(this.mesh.local, this.mesh, this.hub, this.materials);
            this.mesh.upload();
         } catch (RuntimeException var5) {
            this.close();
            throw var5;
         } finally {
            PavementLighting.capture(null);
         }
      }

      void close() {
         if (this.mesh != null) {
            this.mesh.close();
            this.mesh = null;
         }

         if (this.samples != null) {
            this.samples.close();
            this.samples = null;
         }

         this.materials = null;
      }
   }

   @EventBusSubscriber(modid = "splineroads", value = Dist.CLIENT, bus = Bus.MOD)
   public static final class Keys {
      @SubscribeEvent
      public static void shaders(RegisterShadersEvent event) throws IOException {
         PavementMaterial.registerShader(event);
      }

      @SubscribeEvent
      public static void reload(RegisterClientReloadListenersEvent e) {
         e.registerReloadListener((ResourceManagerReloadListener)resources -> Minecraft.getInstance().execute(CityEditor::clearMeshes));
      }

      @SubscribeEvent
      public static void keys(RegisterKeyMappingsEvent e) {
         e.register(CityEditor.OPEN);
      }
   }

   private static final class LayerOverlay extends RenderStateShard {
      static final RenderType TYPE = RenderType.create(
         "splineroads_layer_overlay",
         DefaultVertexFormat.POSITION_COLOR,
         Mode.QUADS,
         32768,
         false,
         true,
         CompositeState.builder()
            .setShaderState(POSITION_COLOR_SHADER)
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
            .setDepthTestState(NO_DEPTH_TEST)
            .setCullState(NO_CULL)
            .setWriteMaskState(COLOR_WRITE)
            .createCompositeState(false)
      );
      static final RenderType GHOST = RenderType.create(
         "splineroads_fixture_ghost",
         DefaultVertexFormat.POSITION_COLOR,
         Mode.QUADS,
         32768,
         false,
         true,
         CompositeState.builder()
            .setShaderState(POSITION_COLOR_SHADER)
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
            .setCullState(NO_CULL)
            .setWriteMaskState(COLOR_WRITE)
            .createCompositeState(false)
      );
      static final RenderType OCCLUDED_PREVIEW = RenderType.create(
         "splineroads_occluded_preview",
         DefaultVertexFormat.POSITION_COLOR,
         Mode.QUADS,
         32768,
         false,
         true,
         CompositeState.builder()
            .setShaderState(POSITION_COLOR_SHADER)
            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
            .setDepthTestState(new DepthTestStateShard(">", 516))
            .setCullState(NO_CULL)
            .setWriteMaskState(COLOR_WRITE)
            .createCompositeState(false)
      );

      private LayerOverlay() {
         super("splineroads_layers", () -> {}, () -> {});
      }
   }

   record MaterialKey(String material, Point3 position) {
   }

   record PreviewGeometry(
      RoadRibbon ribbon, JunctionSurface mouth, List<RoadPaint.Strip> paint, List<SlowCrossings.Mark> crossings, List<RoadFixtures.Part> fixtures
   ) {
   }

   static final class Region {
      final Map<UUID, CityEditor.Surface> members;
      CityEditor.Region previous;
      RegionWork work;
      AABB bounds;
      RoadMesh mesh;
      RoadMesh markings;
      long epoch;
      long stamp;
      long geometryStamp;
      PavementLighting.Samples lighting;
      PavementLighting.Samples paintLighting;
      PavementExposure.Samples exposure;
      double resolution = Double.POSITIVE_INFINITY;
      boolean batched;
      boolean refreshPending;
      boolean drawPaint;
      long buildQueuedAt;
      long buildAttemptFrame;
      long lastVisibleFrame;
      long lastWarmFrame;
      double viewDistanceSquared;

      Region() {
         this.members = new LinkedHashMap<>();
      }

      Region(Map<UUID, CityEditor.Surface> values) {
         this.members = Map.copyOf(values);

         for (CityEditor.Surface surface : this.members.values()) {
            this.bounds = this.bounds == null ? surface.bounds : this.bounds.minmax(surface.bounds);
            this.resolution = Math.min(this.resolution, surface.paintResolution);
         }
      }

      boolean canBatch(Predicate<UUID> changed) {
         if (changed == null) {
            return true;
         } else {
            for (UUID id : this.members.keySet()) {
               if (changed.test(id)) {
                  return false;
               }
            }

            return true;
         }
      }

      void close() {
         this.cancelWork();
         if (this.mesh != null) {
            this.mesh.close();
            this.mesh = null;
         }

         if (this.markings != null) {
            this.markings.close();
            this.markings = null;
         }

         if (this.lighting != null) {
            this.lighting.close();
         }

         this.lighting = null;
         if (this.paintLighting != null) {
            this.paintLighting.close();
         }

         this.paintLighting = null;
         if (this.exposure != null) {
            this.exposure.close();
         }

         this.exposure = null;
         this.refreshPending = false;
         this.buildQueuedAt = this.buildAttemptFrame = 0L;
         if (this.previous != null) {
            CityEditor.retiredRegions.add(List.of(this.previous).iterator());
            this.previous = null;
         }
      }

      void cancelWork() {
         CityEditor.buildingRegions.remove(this);
         if (this.work != null) {
            this.work.cancel();
            CityEditor.retiredWorks.add(this.work);
            this.work = null;
         }
      }

      void update() {
         long waiting = this.buildQueuedAt;
         long attempted = this.buildAttemptFrame;
         this.close();
         this.buildQueuedAt = this.members.isEmpty() ? 0L : waiting;
         this.buildAttemptFrame = this.members.isEmpty() ? 0L : attempted;
         this.bounds = null;
         this.resolution = Double.POSITIVE_INFINITY;

         for (CityEditor.Surface s : this.members.values()) {
            this.bounds = this.bounds == null ? s.bounds : this.bounds.minmax(s.bounds);
            this.resolution = Math.min(this.resolution, s.paintResolution);
         }

         CityEditor.regionVisibility.invalidate();
      }

      void queue(ClientLevel level, long current, boolean includePaint, Matrix4f view, Vec3 eye, RoadMesh.Batches draws) {
         long deadline = System.nanoTime() + 2000000L;
         this.lastVisibleFrame = CityEditor.worldBuildFrame;
         this.prepare(level, current, includePaint, CityEditor.worldBuildFrame, deadline);
         if (this.needsBuild()) {
            this.build(level, deadline);
         }

         this.draw(view, eye, draws);
      }

      void prepare(ClientLevel level, long current, boolean includePaint, long frame, long deadline) {
         this.drawPaint = includePaint;
         if (this.epoch != current || this.mesh == null && this.work == null) {
            long latest = 0L;

            for (UUID id : this.members.keySet()) {
               latest = Math.max(latest, ContinuousCollision.renderStamp(level, id));
            }

            if (this.mesh == null || latest != this.stamp) {
               long geometry = 0L;

               for (UUID id : this.members.keySet()) {
                  geometry = Math.max(geometry, ContinuousCollision.renderGeometryStamp(level, id));
               }

               if (this.mesh != null && (geometry != this.geometryStamp || this.exposure != null && !this.exposure.unchanged(level))) {
                  this.refreshPending = true;
               }

               if (this.work != null && this.work.revision != geometry) {
                  this.cancelWork();
               }

               this.geometryStamp = geometry;
               this.stamp = latest;
            }

            boolean complete = true;
            if (this.mesh != null && !this.refreshPending) {
               PavementLighting.Samples.Refresh refreshed = this.lighting.refresh(level, deadline, 256);
               Map<Long, Integer> changed = refreshed.changed();
               complete = refreshed.complete();
               if (!changed.isEmpty()
                  && (!this.mesh.relight(changed) || this.markings != null && this.paintLighting == null && !this.markings.relight(changed))) {
                  this.refreshPending = true;
               }

               if (this.paintLighting != null && System.nanoTime() < deadline) {
                  PavementLighting.Samples.Refresh painted = this.paintLighting.refresh(level, deadline, 256);
                  Map<Long, Integer> paintChanges = painted.changed();
                  complete &= painted.complete();
                  if (!paintChanges.isEmpty() && this.markings != null && !this.markings.relight(paintChanges)) {
                     this.refreshPending = true;
                  }
               } else if (this.paintLighting != null && this.paintLighting.dirty()) {
                  complete = false;
               }
            }

            if (complete || this.refreshPending) {
               this.epoch = current;
            }
         }

         if (!this.needsBuild() && this.epoch == current) {
            this.buildQueuedAt = 0L;
         } else if (this.buildQueuedAt == 0L) {
            this.buildQueuedAt = Math.max(1L, frame);
         }
      }

      boolean needsBuild() {
         return this.mesh == null || this.refreshPending || this.drawPaint && this.markings == null;
      }

      void build(ClientLevel level) {
         this.build(level, System.nanoTime() + 2000000L);
      }

      void build(ClientLevel level, long deadline) {
         boolean surfaceNeeded = this.mesh == null || this.refreshPending;
         boolean markingsNeeded = surfaceNeeded ? this.drawPaint || this.markings != null : this.drawPaint && this.markings == null;
         if (RoadMesh.supportsBackground() && (this.work != null || this.members.values().stream().allMatch(surface -> surface.streamedRoad() != null))) {
            if (this.work == null) {
               this.work = new RegionWork(this.members.values(), this.geometryStamp, surfaceNeeded, markingsNeeded, this.lighting);
               CityEditor.buildingRegions.add(this);
            }

            if (this.work.advance(level, deadline)) {
               RegionWork.Built replacement = this.work.take();
               if (this.work.surfaceNeeded) {
                  if (this.mesh != null) {
                     this.mesh.close();
                  }

                  if (this.lighting != null) {
                     this.lighting.close();
                  }

                  if (this.exposure != null) {
                     this.exposure.close();
                  }

                  if (this.paintLighting != null) {
                     this.paintLighting.close();
                  }

                  this.paintLighting = null;
                  this.mesh = replacement.surface();
                  this.lighting = this.work.lighting;
                  this.exposure = this.work.exposure;
               }

               if (this.work.paintNeeded) {
                  if (this.markings != null) {
                     this.markings.close();
                  }

                  this.markings = replacement.paint();
                  if (!this.work.surfaceNeeded) {
                     if (this.paintLighting != null) {
                        this.paintLighting.close();
                     }

                     this.paintLighting = this.work.lighting;
                  }
               }

               this.work = null;
               CityEditor.buildingRegions.remove(this);
               this.refreshPending = false;
               this.buildQueuedAt = 0L;
               this.epoch = this.stamp = Long.MIN_VALUE;
               if (this.previous != null) {
                  CityEditor.retiredRegions.add(List.of(this.previous).iterator());
                  this.previous = null;
               }
            }
         } else {
            this.buildImmediate(level, surfaceNeeded, markingsNeeded);
         }
      }

      private void buildImmediate(ClientLevel level, boolean surfaceNeeded, boolean markingsNeeded) {
         if (surfaceNeeded || markingsNeeded) {
            Point3 origin = this.members.values().iterator().next().ribbon().stations().get(0).center();
            RoadMesh nextMesh = surfaceNeeded ? new RoadMesh(origin) : this.mesh;
            RoadMesh nextMarkings = markingsNeeded ? new RoadMesh(origin) : this.markings;
            PavementLighting.Samples nextLighting = surfaceNeeded ? new PavementLighting.Samples() : this.lighting;
            PavementExposure.Samples nextExposure = surfaceNeeded ? new PavementExposure.Samples() : this.exposure;
            PavementLighting.capture(nextLighting);
            PavementExposure.capture(nextExposure);

            try {
               for (Entry<UUID, CityEditor.Surface> entry : this.members.entrySet()) {
                  UUID id = entry.getKey();
                  CityEditor.Surface s = entry.getValue();
                  RoadRibbon path = ContinuousCollision.ribbon(level, id);
                  if (path != null) {
                     JunctionSurface mouth = s.liveMouth(level, id, path);
                     if (surfaceNeeded) {
                        CityEditor.staticGeometry(
                           nextMesh.local,
                           nextMesh,
                           s,
                           path,
                           mouth,
                           false,
                           false,
                           List.of(),
                           ContinuousCollision.slowCrossings(level, id),
                           ContinuousCollision.boundary(level, id),
                           ContinuousCollision.fixtures(level, id),
                           16316660
                        );
                     }

                     if (markingsNeeded) {
                        CityEditor.drawRoadDetail(nextMarkings.local, nextMarkings, s, mouth, s.markings(path), path);
                     }
                  }
               }

               if (surfaceNeeded) {
                  nextMesh.upload();
               }

               if (markingsNeeded) {
                  nextMarkings.upload();
               }
            } catch (RuntimeException var18) {
               if (surfaceNeeded) {
                  nextMesh.close();
                  nextLighting.close();
                  nextExposure.close();
               }

               if (markingsNeeded) {
                  nextMarkings.close();
               }

               throw var18;
            } finally {
               PavementLighting.capture(null);
               PavementExposure.capture(null);
            }

            if (surfaceNeeded) {
               if (this.mesh != null) {
                  this.mesh.close();
               }

               if (this.lighting != null) {
                  this.lighting.close();
               }

               if (this.exposure != null) {
                  this.exposure.close();
               }

               if (this.paintLighting != null) {
                  this.paintLighting.close();
               }

               this.paintLighting = null;
               this.mesh = nextMesh;
               this.lighting = nextLighting;
               this.exposure = nextExposure;
            }

            if (markingsNeeded) {
               if (this.markings != null) {
                  this.markings.close();
               }

               this.markings = nextMarkings;
            }
         }

         this.refreshPending = false;
         this.buildQueuedAt = 0L;
         if (this.previous != null) {
            CityEditor.retiredRegions.add(List.of(this.previous).iterator());
            this.previous = null;
         }
      }

      void draw(Matrix4f view, Vec3 eye, RoadMesh.Batches draws) {
         if (this.mesh == null && this.previous != null) {
            CityEditor.Region ready = this.previous;

            while (ready.mesh == null && ready.previous != null) {
               ready = ready.previous;
            }

            if (ready.mesh != null) {
               ready.mesh.queue(draws, view, eye);
            }

            if (this.drawPaint && ready.markings != null) {
               ready.markings.queue(draws, view, eye);
            }
         } else {
            if (this.mesh != null) {
               this.mesh.queue(draws, view, eye);
            }

            if (this.drawPaint && this.markings != null) {
               this.markings.queue(draws, view, eye);
            }
         }
      }
   }

   private static final class RenderMaterials {
      static final RenderType STONE_WALL = RenderType.entitySolid(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/smooth_stone.png"));

      static void initialize() {
      }
   }

   record RenderRoad(SpatialRoads.ClientRoad road, List<BoundaryMesh.Face> boundary) {
   }

   static final class Surface {
      private final RoadGraph.Segment segment;
      private final RoadRibbon ribbon;
      private final long version;
      final AABB bounds;
      RoadMesh mesh;
      long checkedEpoch;
      boolean checkedSelected;
      boolean checkedPaint;
      boolean previewComplete;
      boolean serverPreview;
      LanePreviewCache fogPreview;
      List<RoadPaint.Strip> previewInk;
      Map<Integer, List<RoadEnvelope.Deck>> previewMasks;
      PavementLighting.Samples previewLighting;
      Vec3 previewLightingShift = Vec3.ZERO;
      CityEditor.Region region;
      final List<TrafficSignals.Head> signals;
      List<SignalMesh.Installed> signalMeshes = List.of();
      final List<Gantries.Inscription> signs;
      final List<Gantries.Face> speedSymbols;
      final double paintResolution;
      final double minRoadY;
      final double maxRoadY;
      final List<List<Point3>> taperGuides;
      private RoadRibbon painted;
      private RailCrossings.Approaches approaches;
      private long approachStamp = Long.MIN_VALUE;
      private List<RoadPaint.Strip> markings = List.of();
      private RoadRibbon mouthRibbon;
      private Map<Integer, List<RoadEnvelope.Deck>> mouthMasks;
      private List<RoadEnvelope.Deck> opening;
      private List<RoadEnvelope.Deck> goreMasks;
      private JunctionSurface mouth;
      private List<RoadPaint.Strip> mouthMarkings;
      private List<RoadFixtures.Part> previewParts;
      private SpatialRoads.ClientRoad streamed;
      private Map<Integer, List<RoadEnvelope.Deck>> nativeMasks = Map.of();
      private Map<Integer, List<RoadEnvelope.Deck>> nativeFacesSource;
      private List<RoadForm.Face> nativeFaces;
      private SpatialRoads interchangeIndex;
      private CityEditor.PreviewGeometry interchangeGeometry;
      private JunctionFaces preparedFaces;
      private JunctionSurface preparedMouth;

      SpatialRoads.ClientRoad streamedRoad() {
         return this.streamed;
      }

      void prepared(SpatialRoads.ClientRoad road) {
         this.streamed = road;
         this.painted = road.path();
         this.markings = road.paint();
         this.approaches = road.approaches();
         this.nativeMasks = road.lanes();
         this.preparedFaces = road.surface();
         this.preparedMouth = this.preparedFaces == null ? null : new JunctionSurface(this.preparedFaces);
         if (!this.signals.isEmpty()) {
            this.signalMeshes = this.signals.stream().map(SignalMesh.Installed::new).toList();
         }
      }

      List<RoadFixtures.Part> previewParts() {
         if (this.previewParts == null) {
            this.previewParts = RoadFixtures.generate(this.segment, this.ribbon);
         }

         return this.previewParts;
      }

      CityEditor.PreviewGeometry interchangeGeometry(SpatialRoads index) {
         if (this.interchangeIndex != index) {
            UUID id = this.segment.edge().id();
            RoadRibbon path = index.ribbon(id);
            List<RoadPaint.Strip> paint = RoadPaint.strips(this.segment, this.ribbon, path);
            Map<Integer, List<RoadEnvelope.Deck>> masks = index.laneMasks(id);
            List<RoadEnvelope.Deck> open = index.mouthPaint(id);
            List<RoadEnvelope.Deck> closed = index.goreMasks(id);
            this.nativeMasks = masks;
            JunctionSurface mouth = masks.isEmpty() && open.isEmpty() && closed.isEmpty()
               ? null
               : new JunctionSurface(path, this.segment.edge().profile(), paint, masks, open, closed);
            this.interchangeGeometry = new CityEditor.PreviewGeometry(path, mouth, paint, index.slowCrossings(id), index.fixtures(id));
            this.interchangeIndex = index;
         }

         return this.interchangeGeometry;
      }

      JunctionSurface liveMouth(Level level, UUID id, RoadRibbon path) {
         this.nativeMasks = ContinuousCollision.laneMasks(level, id);
         if (!ContinuousCollision.derivedClient(level, id)) {
            return this.mouth(
               path, ContinuousCollision.laneMasks(level, id), ContinuousCollision.mouthPaint(level, id), ContinuousCollision.goreMasks(level, id)
            );
         } else {
            JunctionFaces ready = ContinuousCollision.preparedSurface(level, id);
            if (ready == null) {
               return null;
            } else {
               if (this.preparedFaces != ready) {
                  this.preparedFaces = ready;
                  this.preparedMouth = new JunctionSurface(ready);
               }

               return this.preparedMouth;
            }
         }
      }

      JunctionSurface mouth(RoadRibbon path, Map<Integer, List<RoadEnvelope.Deck>> masks, List<RoadEnvelope.Deck> open, List<RoadEnvelope.Deck> closed) {
         this.nativeMasks = masks;
         if (masks.isEmpty() && open.isEmpty() && closed.isEmpty()) {
            return null;
         } else {
            List<RoadPaint.Strip> ink = this.markings(path);
            if (this.mouthRibbon != path || this.mouthMasks != masks || this.opening != open || this.goreMasks != closed || this.mouthMarkings != ink) {
               this.mouth = new JunctionSurface(path, this.segment.edge().profile(), ink, masks, open, closed);
               this.mouthMarkings = ink;
               this.mouthRibbon = path;
               this.mouthMasks = masks;
               this.opening = open;
               this.goreMasks = closed;
            }

            return this.mouth;
         }
      }

      List<RoadForm.Face> nativeFaces() {
         if (this.nativeFacesSource != this.nativeMasks) {
            RoadForm form = this.segment.edge().surfaceForm();
            this.nativeFaces = LaneTransfers.formFaces(
               form, this.segment.start().position(), this.nativeMasks.values().stream().flatMap(Collection::stream).toList()
            );
            this.nativeFacesSource = this.nativeMasks;
         }

         return this.nativeFaces;
      }

      Surface(RoadGraph.Segment segment, RoadRibbon ribbon, long version) {
         this.segment = segment;
         this.ribbon = ribbon;
         this.version = version;
         this.signals = TrafficSignals.heads(segment, ribbon);
         RoadGraph.Edge e = segment.edge();
         ArrayList<Gantries.Inscription> labels = new ArrayList<>(TollFurniture.build(segment, ribbon).signs());
         ArrayList<Gantries.Face> symbols = new ArrayList<>();

         for (Gantries.Gantry g : e.gantries()) {
            labels.addAll(Gantries.inscriptions(g, ribbon, e.profile()));
            symbols.addAll(Gantries.symbols(g, ribbon, e.profile()));
         }

         this.signs = List.copyOf(labels);
         this.speedSymbols = List.copyOf(symbols);
         Point3 p = ribbon.stations().get(0).center();
         AABB box = new AABB(p.x(), p.y(), p.z(), p.x(), p.y(), p.z());

         for (RoadRibbon.Station s : ribbon.stations()) {
            Point3 q = s.center();
            box = box.minmax(new AABB(q.x(), q.y(), q.z(), q.x(), q.y(), q.z()));
         }

         this.minRoadY = box.minY
            - e.cycleSpans().stream().mapToDouble(CycleUnderpass.Span::drop).max().orElse(0.0)
            + e.profile().bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0.0);
         this.maxRoadY = box.maxY + e.profile().bands().stream().mapToDouble(CrossSection.Band::height).max().orElse(0.0);
         double horizontal = e.profile().width() * ribbon.stations().stream().mapToDouble(RoadRibbon.Station::widthScale).max().orElse(1.0) / 2.0
            + Math.max(2.0, Math.max(e.leftBoundary().maximumReach(), e.rightBoundary().maximumReach()))
            + 1.0;
         double vertical = e.profile().bands().stream().mapToDouble(b -> Math.abs(b.height())).max().orElse(0.0)
            + Math.max(e.leftBoundary().maximumHeight(), e.rightBoundary().maximumHeight())
            + 2.0;
         if (e.profile().bands().stream().anyMatch(b -> b.planting() != CrossSection.Planting.NONE)) {
            vertical = Math.max(vertical, 13.0);
            horizontal = Math.max(horizontal, e.profile().width() / 2.0 + 5.0);
         }

         if (e.structure() == RoadGraph.Structure.ELEVATED && e.profile().bridge().type() != BridgeDesign.Type.STANDARD) {
            vertical = Math.max(vertical, Math.max(32.0, e.profile().bridge().span() * 0.22 + 4.0));
            horizontal += 5.0;
         }

         for (CycleUnderpass.Span span : e.cycleSpans()) {
            vertical = Math.max(vertical, span.drop() + 2.0);
         }

         if (!e.streetLights().isEmpty()) {
            vertical = Math.max(vertical, 10.0);
         }

         if (!e.rail().sources().isEmpty()) {
            vertical = Math.max(vertical, e.rail().fittings().wireHeight() + 1.0);
         }

         for (Gantries.Gantry g : e.gantries()) {
            vertical = Math.max(vertical, g.clearance() + 4.0);
            if (g.post() != null) {
               for (Gantries.PadFace face : g.post().pavement()) {
                  for (Point3 p0 : List.of(face.a(), face.b(), face.c())) {
                     Point3 p1 = FacilityTransform.around(g.anchor().add(p0), g.anchor(), g.pose().rotation(), g.pose().offset());
                     box = box.minmax(new AABB(p1.x(), p1.y() - 0.35, p1.z(), p1.x(), p1.y(), p1.z()));
                  }
               }
            }

            if (!g.pose().equals(FacilityTransform.Pose.IDENTITY) || !g.kind().available() && g.post() != null) {
               Point3 foot = Gantries.foot(g, ribbon);
               double reach = Math.max(e.profile().width() / 2.0 + 3.0, g.routes().size() * 2.4);
               box = box.minmax(new AABB(foot.x() - reach, foot.y(), foot.z() - reach, foot.x() + reach, foot.y() + g.clearance() + 5.0, foot.z() + reach));
            }
         }

         if (e.toll() != null) {
            vertical = Math.max(vertical, e.toll().config().height() + 3.0);
            horizontal = Math.max(horizontal, e.toll().config().section(TollStation.Zone.CORE).width() / 2.0 + 3.0);
         }

         for (TrafficSignals.Head head : this.signals) {
            Point3 p0 = head.origin();
            Point3 foot = head.pole().a();
            box = box.minmax(new AABB(p0.x(), p0.y() + 2.0, p0.z(), foot.x(), foot.y(), foot.z()));
         }

         AABB envelope = box.inflate(horizontal, vertical, horizontal);

         for (StreetLights.Site lamp : e.streetLights()) {
            envelope = envelope.minmax(GantryPicking.lampBounds(lamp));
         }

         // The green sector belongs to this arc but extends to the centre.
         // Include the apex in both per-road and merged region frustum checks.
         if (com.sora.splineroads.graph.Roundabouts.planted(e.profile())) {
            Point3 apex = com.sora.splineroads.graph.Roundabouts.apex(segment);
            if (apex != null) {
               envelope = envelope.minmax(new AABB(apex.x(), apex.y(), apex.z(), apex.x(), apex.y() + 0.75, apex.z()).inflate(0.05));
            }
         }
         this.bounds = e.surfaceForm() == null ? envelope : formedBounds(envelope, segment, ribbon);
         this.paintResolution = 2.0 * e.profile().markings().values().stream().mapToDouble(RoadPaint.Style::width).reduce(0.15, Math::max);
         this.taperGuides = e.tapers().stream().map(t -> LaneTapers.guide(ribbon, e.profile(), t)).filter(t -> !t.isEmpty()).toList();
      }

      private static AABB formedBounds(AABB envelope, RoadGraph.Segment segment, RoadRibbon ribbon) {
         CityEditor.Surface.FormExtent extent = new CityEditor.Surface.FormExtent(envelope);
         Point3 origin = segment.start().position();

         for (RoadForm.Face face : segment.edge().surfaceForm().faces()) {
            extent.includeFacePoint(origin, face.a());
            extent.includeFacePoint(origin, face.b());
            extent.includeFacePoint(origin, face.c());
         }

         double half = segment.edge().profile().width() / 2.0;

         for (RoadRibbon.Station station : ribbon.stations()) {
            Point3 left = station.at(-half);
            Point3 right = station.at(half);
            extent.include(left.x(), left.y(), left.z());
            extent.include(right.x(), right.y(), right.z());
         }

         return new AABB(extent.minX, extent.minY, extent.minZ, extent.maxX, extent.maxY + 0.036, extent.maxZ);
      }

      RoadGraph.Segment segment() {
         return this.segment;
      }

      RoadRibbon ribbon() {
         return this.ribbon;
      }

      long version() {
         return this.version;
      }

      List<RoadPaint.Strip> markings(RoadRibbon clipped) {
         if (this.streamed != null && this.streamed.path() == clipped) {
            return this.streamed.paint();
         } else {
            ClientLevel level = Minecraft.getInstance().level;
            boolean installed = level != null && CityEditor.visible.get(this.segment.edge().id()) == this;
            long stamp = installed ? ContinuousCollision.railApproachVersion(level, this.segment.edge().alignment()) : 0L;
            if (this.painted != clipped || this.approachStamp != stamp) {
               this.painted = clipped;
               this.approachStamp = stamp;
               this.approaches = installed && stamp != 0L
                  ? ContinuousCollision.railApproaches(level, this.segment, clipped)
                  : RailCrossings.Approaches.local(this.segment, clipped);
               this.markings = RoadPaint.strips(this.segment, this.ribbon, clipped, this.approaches.windows());
            }

            return this.markings;
         }
      }

      private static final class FormExtent {
         double minX;
         double minY;
         double minZ;
         double maxX;
         double maxY;
         double maxZ;

         FormExtent(AABB box) {
            this.minX = box.minX;
            this.minY = box.minY;
            this.minZ = box.minZ;
            this.maxX = box.maxX;
            this.maxY = box.maxY;
            this.maxZ = box.maxZ;
         }

         void includeFacePoint(Point3 origin, Point3 local) {
            this.include(origin.x() + local.x(), origin.y() + local.y(), origin.z() + local.z());
         }

         void include(double x, double y, double z) {
            this.minX = Math.min(this.minX, x);
            this.minY = Math.min(this.minY, y);
            this.minZ = Math.min(this.minZ, z);
            this.maxX = Math.max(this.maxX, x);
            this.maxY = Math.max(this.maxY, y);
            this.maxZ = Math.max(this.maxZ, z);
         }
      }
   }
}
