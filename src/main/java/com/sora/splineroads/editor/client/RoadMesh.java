package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.MeshData.DrawState;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer.Usage;
import com.mojang.blaze3d.vertex.VertexFormatElement.Type;
import com.sora.splineroads.editor.ClientRoadMaps;
import com.sora.splineroads.editor.DhVersion;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadRibbon;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;

final class RoadMesh implements MultiBufferSource, AutoCloseable {
   private final RoadRibbon path;
   private final JunctionSurface mouth;
   private final List<?> boundary;
   private final List<?> fixtures;
   private final List<?> crossings;
   private final boolean selected;
   private final boolean paint;
   private final long stamp;
   private final Point3 origin;
   final Matrix4f local;
   private static final ThreadLocal<Deque<RoadMesh.LocalBuilder>> freeBuilders = ThreadLocal.withInitial(ConcurrentLinkedDeque::new);
   private final Map<RenderType, RoadMesh.LocalBuilder> builders = new LinkedHashMap<>();
   private final Map<RenderType, VertexBuffer> uploaded = new LinkedHashMap<>();
   private final Map<RenderType, RoadMesh.LocalBuilder> fixturePaintBuilders = new LinkedHashMap<>();
   private final Map<RenderType, VertexBuffer> fixturePaintBuffers = new LinkedHashMap<>();
   private static final RoadMesh.Draw[] NO_DRAWS = new RoadMesh.Draw[0];
   private RoadMesh.Draw[] submissions = NO_DRAWS;
   private final Matrix4f submissionTransform = new Matrix4f();
   private boolean transformInUse;
   private final boolean recordLighting;
   private final List<RoadMesh.LightBuffer> lightBuffers = new ArrayList<>();
   private boolean relightSupported = true;
   private static final int UPLOAD_VERTICES = 8192;
   private final List<RoadMesh.PreparedUpload> preparedUploads = new ArrayList<>();
   private final List<RoadMesh.Draw> streamedDraws = new ArrayList<>();
   private int uploadCursor;
   private boolean background;
   private boolean sealed;
   private BooleanSupplier cancelled = () -> false;
   static long geometryUploads;
   static long geometryUploadBytes;
   static long lightUploads;
   static long lightUploadBytes;
   static long streamedVertices;
   static long largestStreamUploadBytes;
   static long drawCalls;
   static long modelViewUploads;
   private static final boolean HAS_DH = DhVersion.supported();
   private static final Matrix3f WORLD_AXES = new Matrix3f();
   private static final String[] SAMPLER_NAMES = new String[]{
      "Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5", "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11"
   };
   private static final BooleanSupplier shaderPack = shaderPackProbe();
   private static final Map<RenderType, ResourceLocation> cutoutTextures = new IdentityHashMap<>();
   private static final ThreadLocal<Map<ResourceLocation, RenderType>> backgroundTypes = new ThreadLocal<>();
   static boolean terrainPavement;
   private static final Map<ShaderInstance, Integer> diffuseUnits = new WeakHashMap<>();
   private static final Map<AbstractTexture, Integer> filteredTextures = new IdentityHashMap<>();
   static final RenderType tollStructure = RenderType.entityCutout(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"));
   static final RenderType signBody = RenderType.entitySolid(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"));
   private static final RenderType signSteel = RenderType.entitySolid(ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/iron_block.png"));
   static final RenderType signMetal = new RenderType(
      "splineroads_sign_metal", signSteel.format(), signSteel.mode(), signSteel.bufferSize(), signSteel.affectsCrumbling(), false, () -> {
         signSteel.setupRenderState();
         RenderSystem.enablePolygonOffset();
         RenderSystem.polygonOffset(0.0F, 2.0F);
      }, () -> {
         RenderSystem.polygonOffset(0.0F, 0.0F);
         RenderSystem.disablePolygonOffset();
         signSteel.clearRenderState();
      }
   ) {};
   static final RenderType signPlate = RenderType.text(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"));
   static final RenderType tollBoard = new RenderType(
      "splineroads_toll_board", signPlate.format(), signPlate.mode(), signPlate.bufferSize(), signPlate.affectsCrumbling(), false, () -> {
         signPlate.setupRenderState();
         RenderSystem.enablePolygonOffset();
         RenderSystem.polygonOffset(0.0F, 2.0F);
      }, () -> {
         RenderSystem.polygonOffset(0.0F, 0.0F);
         RenderSystem.disablePolygonOffset();
         signPlate.clearRenderState();
      }
   ) {};
   static final RenderType signInk = new RenderType(
      "splineroads_sign_ink", signPlate.format(), signPlate.mode(), signPlate.bufferSize(), signPlate.affectsCrumbling(), false, () -> {
         signPlate.setupRenderState();
         RenderSystem.disablePolygonOffset();
         RenderSystem.enableCull();
      }, () -> signPlate.clearRenderState()
   ) {};
   static final RenderType signalLenses = RenderType.beaconBeam(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"), false);
   static final RenderType emissive = RenderType.eyes(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"));
   static final RenderType markings = RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath("splineroads", "textures/road/white.png"), false);

   RoadMesh(RoadRibbon path, JunctionSurface mouth, List<?> boundary, List<?> fixtures, List<?> crossings, boolean selected, boolean paint, long stamp) {
      this.path = path;
      this.mouth = mouth;
      this.boundary = boundary;
      this.fixtures = fixtures;
      this.crossings = crossings;
      this.selected = selected;
      this.paint = paint;
      this.stamp = stamp;
      this.origin = path.stations().get(0).center();
      this.recordLighting = false;
      this.local = new Matrix4f();
   }

   RoadMesh(Point3 origin) {
      this.path = null;
      this.mouth = null;
      this.boundary = this.fixtures = this.crossings = List.of();
      this.selected = this.paint = false;
      this.stamp = 0L;
      this.origin = origin;
      this.local = new Matrix4f();
      this.recordLighting = true;
   }

   static RoadMesh background(Point3 origin, BooleanSupplier cancelled) {
      RoadMesh mesh = new RoadMesh(origin);
      mesh.background = true;
      mesh.cancelled = cancelled;
      return mesh;
   }

   boolean matches(RoadRibbon p, JunctionSurface m, List<?> b, List<?> f, List<?> c, boolean sel, boolean ink, long light) {
      return p == this.path
         && m == this.mouth
         && b == this.boundary
         && f == this.fixtures
         && c == this.crossings
         && sel == this.selected
         && ink == this.paint
         && light == this.stamp;
   }

   static VertexConsumer vertex(VertexConsumer v, Matrix4f m, Point3 p, double lift) {
      return vertex(v, m, p, lift, 0L, -1);
   }

   static VertexConsumer litVertex(VertexConsumer v, Matrix4f m, Point3 p, double lift, double lightLift, int skyCap) {
      return vertex(v, m, p, lift, PavementLighting.position(p.x(), p.y() + lightLift, p.z(), 0.0, 0.0, 0.0), skyCap);
   }

   static VertexConsumer litVertex(VertexConsumer v, Matrix4f m, Point3 p, Point3 sample) {
      return vertex(v, m, p, 0.0, PavementLighting.position(sample.x(), sample.y(), sample.z(), 0.0, 0.0, 0.0), 15);
   }

   private static VertexConsumer vertex(VertexConsumer v, Matrix4f m, Point3 p, double lift, long lightPosition, int skyCap) {
      if (v instanceof RoadMesh.LocalBuilder b) {
         b.prepareVertex();
         if (b.recordLighting) {
            b.light(lightPosition, skyCap);
         }

         if (b.markings != null) {
            b.markings.vertex(p, lift);
         }

         return v.addVertex((float)(p.x() - b.origin.x()), (float)(p.y() + lift - b.origin.y()), (float)(p.z() - b.origin.z()));
      } else {
         return v.addVertex(m, (float)p.x(), (float)(p.y() + lift), (float)p.z());
      }
   }

   public VertexConsumer getBuffer(RenderType type) {
      return (VertexConsumer)this.builders.computeIfAbsent(type, key -> this.builder(key, HAS_DH && key == paintMaterial()));
   }

   VertexConsumer fixtureMarkings(RenderType type) {
      return !HAS_DH ? this.getBuffer(type) : (VertexConsumer)this.fixturePaintBuilders.computeIfAbsent(type, key -> this.builder(key, true));
   }

   static boolean partitionsPaint(VertexConsumer consumer) {
      return consumer instanceof RoadMesh.LocalBuilder b && b.markings != null && !b.markings.terrain;
   }

   private RoadMesh.LocalBuilder builder(RenderType key, boolean markings) {
      RoadMesh.LocalBuilder builder = freeBuilders.get().pollFirst();
      if (builder == null) {
         builder = new RoadMesh.LocalBuilder();
         builder.pool = freeBuilders.get();
      }

      boolean terrain = HAS_DH && this.recordLighting && terrain() && (key == PavementMaterial.terrain || key instanceof Mtr3Bed);
      builder.origin = this.origin;
      builder.markings = !markings && !terrain ? null : new GroundMarkingBuffer.Layout(terrain);
      builder.lightVertices = 0;
      builder.recordLighting = this.recordLighting;
      builder.owner = this;
      builder.type = key;
      builder.chunkVertices = 0;
      builder.begin(key.mode(), key.format());
      return builder;
   }

   private void finishChunk(RoadMesh.LocalBuilder builder) {
      if (this.cancelled.getAsBoolean()) {
         throw new CancellationException();
      } else {
         MeshData data = builder.endOrDiscardIfEmpty();
         if (data != null) {
            RoadMesh.LightBuffer lighting = null;

            try {
               lighting = RoadMesh.LightBuffer.capture(data.drawState(), data.vertexBuffer(), builder);
               if (lighting == null && RoadMesh.LightBuffer.hasSamples(builder)) {
                  throw new IllegalStateException("后台路面格式缺少光照属性");
               } else {
                  this.preparedUploads.add(new RoadMesh.PreparedUpload(builder.type, data, lighting));
               }
            } catch (RuntimeException var5) {
               data.close();
               if (lighting != null) {
                  lighting.close();
               }

               throw var5;
            }
         }
      }
   }

   void seal() {
      if (this.background && !this.sealed) {
         for (RoadMesh.LocalBuilder builder : this.builders.values()) {
            this.finishChunk(builder);
         }

         for (RoadMesh.LocalBuilder builder : this.fixturePaintBuilders.values()) {
            this.finishChunk(builder);
         }

         this.sealed = true;
      } else {
         throw new IllegalStateException("Road mesh ownership");
      }
   }

   boolean uploadComplete() {
      return this.sealed && this.uploadCursor >= this.preparedUploads.size();
   }

   boolean advanceUpload(ClientLevel level, PavementLighting.Samples samples, long deadline) {
      if (!this.sealed) {
         throw new IllegalStateException("Road mesh not sealed");
      } else if (this.uploadCursor >= this.preparedUploads.size()) {
         if (!this.builders.isEmpty() || !this.fixturePaintBuilders.isEmpty()) {
            this.recycleBuilders();
         }

         return true;
      } else {
         int read = 0;
         int visited = 0;
         int uploaded = 0;
         MutableBlockPos cursor = new MutableBlockPos();

         while (this.uploadCursor < this.preparedUploads.size()) {
            RoadMesh.PreparedUpload part;
            for (part = this.preparedUploads.get(this.uploadCursor); !part.sampled && read < 512 && (visited == 0 || System.nanoTime() < deadline); visited++) {
               if (!part.positions.hasNext()) {
                  part.sampled = true;
                  break;
               }

               long position = part.positions.nextLong();
               int light = samples.known(position);
               if (light < 0) {
                  light = PavementLighting.readWorld(level, cursor, position);
                  samples.record(position, light);
                  read++;
               }

               part.lighting.patchValue(position, light);
            }

            if (!part.sampled && !part.positions.hasNext()) {
               part.sampled = true;
            }

            if (part.sampled && (visited <= 0 && uploaded <= 0 || System.nanoTime() < deadline)) {
               VertexBuffer vbo = new VertexBuffer(Usage.STATIC);
               boolean uploadedPart = false;

               try {
                  DrawState state = part.data.drawState();
                  geometryUploads++;
                  geometryUploadBytes = geometryUploadBytes + (state.vertexCount()*state.format().getVertexSize());
                  largestStreamUploadBytes = Math.max(largestStreamUploadBytes, (long)(state.vertexCount()*state.format().getVertexSize()));
                  streamedVertices = streamedVertices + state.vertexCount();
                  vbo.bind();
                  part.consumed = true;
                  vbo.upload(part.data);
                  if (part.lighting != null) {
                     part.lighting.attach(vbo);
                     this.lightBuffers.add(part.lighting);
                  }

                  this.streamedDraws.add(new RoadMesh.Draw(part.type, vbo, this.submissionTransform));
                  uploadedPart = true;
                  this.uploadCursor++;
                  uploaded++;
               } finally {
                  VertexBuffer.unbind();
                  if (!uploadedPart) {
                     vbo.close();
                  }
               }

               if (this.uploadCursor == this.preparedUploads.size()) {
                  this.submissions = this.streamedDraws.toArray(NO_DRAWS);
                  this.recycleBuilders();
                  return true;
               }

               if (read < 512 && System.nanoTime() < deadline) {
                  continue;
               }

               return false;
            }

            return false;
         }

         return false;
      }
   }

   void upload() {
      try {
         for (Entry<RenderType, RoadMesh.LocalBuilder> entry : this.builders.entrySet()) {
            VertexBuffer vbo = this.upload(entry.getValue());
            if (vbo != null) {
               this.uploaded.put(entry.getKey(), vbo);
            }
         }

         for (Entry<RenderType, RoadMesh.LocalBuilder> entryx : this.fixturePaintBuilders.entrySet()) {
            VertexBuffer vbo = this.upload(entryx.getValue());
            if (vbo != null) {
               this.fixturePaintBuffers.put(entryx.getKey(), vbo);
            }
         }

         ArrayList<RoadMesh.Draw> commands = new ArrayList<>(this.uploaded.size() + this.fixturePaintBuffers.size());
         this.uploaded.forEach((type, buffer) -> commands.add(new RoadMesh.Draw(type, buffer, this.submissionTransform)));
         this.fixturePaintBuffers.forEach((type, buffer) -> commands.add(new RoadMesh.Draw(type, buffer, this.submissionTransform)));
         this.submissions = commands.toArray(NO_DRAWS);
      } finally {
         VertexBuffer.unbind();
         this.recycleBuilders();
      }
   }

   private VertexBuffer upload(RoadMesh.LocalBuilder builder) {
      MeshData data = builder.endOrDiscardIfEmpty();
      if (data == null) {
         return null;
      } else {
         VertexBuffer vbo = (VertexBuffer)(builder.markings == null ? new VertexBuffer(Usage.STATIC) : new GroundMarkingBuffer(builder.markings));
         RoadMesh.LightBuffer lighting = null;
         boolean consumed = false;

         try {
            DrawState state = data.drawState();
            lighting = RoadMesh.LightBuffer.capture(state, data.vertexBuffer(), builder);
            if (lighting == null && RoadMesh.LightBuffer.hasSamples(builder)) {
               this.relightSupported = false;
            }

            geometryUploads++;
            geometryUploadBytes = geometryUploadBytes + (state.vertexCount()*state.format().getVertexSize());
            vbo.bind();
            consumed = true;
            vbo.upload(data);
            if (lighting != null) {
               lighting.attach(vbo);
               this.lightBuffers.add(lighting);
            }

            return vbo;
         } catch (RuntimeException var7) {
            if (!consumed) {
               data.close();
            }

            if (lighting != null) {
               lighting.close();
            }

            vbo.close();
            throw var7;
         }
      }
   }

   boolean relight(Map<Long, Integer> changed) {
      if (changed.isEmpty()) {
         return true;
      } else if (!this.relightSupported) {
         return false;
      } else {
         for (RoadMesh.LightBuffer lighting : this.lightBuffers) {
            lighting.update(changed);
         }

         return true;
      }
   }

   private void recycleBuilders() {
      this.fixturePaintBuilders.values().forEach(RoadMesh::recycle);
      this.fixturePaintBuilders.clear();
      this.builders.values().forEach(RoadMesh::recycle);
      this.builders.clear();
   }

   private static void recycle(RoadMesh.LocalBuilder builder) {
      if (builder.building()) {
         MeshData unfinished = builder.endOrDiscardIfEmpty();
         if (unfinished != null) {
            unfinished.close();
         }
      }

      builder.discard();
      builder.origin = null;
      builder.markings = null;
      builder.lightVertices = 0;
      builder.owner = null;
      builder.type = null;
      builder.pool.addLast(builder);
   }

   void queue(RoadMesh.Batches batches, Matrix4f matrix, Vec3 camera) {
      if (this.submissions.length != 0) {
         boolean reuse = !this.transformInUse;
         Matrix4f pose = reuse ? this.submissionTransform : new Matrix4f();
         if (reuse) {
            batches.leased.add(this);
            this.transformInUse = true;
         }

         pose.set(matrix).translate((float)(this.origin.x() - camera.x), (float)(this.origin.y() - camera.y), (float)(this.origin.z() - camera.z));
         int radius = HAS_DH && ClientRoadMaps.farRoadsActive() ? Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 : 0;
         int handoff = radius > 0 && terrain() && !(Minecraft.getInstance().screen instanceof EditorScreen) ? ClientRoadMaps.packHandoff() : 0;

         for (RoadMesh.Draw draw : this.submissions) {
            if (!(draw.buffer instanceof GroundMarkingBuffer ink && !ink.visible(camera.x, camera.y, camera.z, radius, handoff))) {
               batches.add(reuse ? draw : new RoadMesh.Draw(draw.type, draw.buffer, pose));
            }
         }
      }
   }

   private static void setupShader(ShaderInstance shader, Matrix4f projection, Matrix3f worldFromView) {
      for (int i = 0; i < SAMPLER_NAMES.length; i++) {
         shader.setSampler(SAMPLER_NAMES[i], RenderSystem.getShaderTexture(i));
      }

      if (shader.PROJECTION_MATRIX != null) {
         shader.PROJECTION_MATRIX.set(projection);
      }

      var inverseRotation=shader.getUniform("IViewRotMat");
      if (inverseRotation != null) {
         inverseRotation.set(WORLD_AXES);
      }

      if (shader.COLOR_MODULATOR != null) {
         shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
      }

      if (shader.GLINT_ALPHA != null) {
         shader.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
      }

      if (shader.FOG_START != null) {
         shader.FOG_START.set(RenderSystem.getShaderFogStart());
      }

      if (shader.FOG_END != null) {
         shader.FOG_END.set(RenderSystem.getShaderFogEnd());
      }

      if (shader.FOG_COLOR != null) {
         shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
      }

      if (shader.FOG_SHAPE != null) {
         shader.FOG_SHAPE.set(FogShape.SPHERE.getIndex());
      }

      if (shader.TEXTURE_MATRIX != null) {
         shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
      }

      if (shader.GAME_TIME != null) {
         shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
      }

      if (shader.SCREEN_SIZE != null) {
         Window window = Minecraft.getInstance().getWindow();
         shader.SCREEN_SIZE.set((float)window.getWidth(), (float)window.getHeight());
      }

      RenderSystem.setupShaderLights(shader);

      for (Uniform light : new Uniform[]{shader.LIGHT0_DIRECTION, shader.LIGHT1_DIRECTION}) {
         if (light != null) {
            FloatBuffer values = light.getFloatBuffer();
            light.set(worldFromView.transform(new Vector3f(values.get(0), values.get(1), values.get(2))));
         }
      }

      shader.apply();
   }

   private static BooleanSupplier shaderPackProbe() {
      for (String name : List.of("net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi")) {
         try {
            Class<?> type = Class.forName(name);
            Object instance = type.getMethod("getInstance").invoke(null);
            Method active = type.getMethod("isShaderPackInUse");
            return () -> {
               try {
                  return (Boolean)active.invoke(instance);
               } catch (ReflectiveOperationException var3x) {
                  return false;
               }
            };
         } catch (LinkageError | ReflectiveOperationException var5) {
         }
      }

      return () -> false;
   }

   static boolean shaderPackActive() {
      return shaderPack.getAsBoolean();
   }

   static boolean supportsBackground() {
      return !terrainPavement && !HAS_DH;
   }

   static boolean backgroundDrawing() {
      return backgroundTypes.get() != null;
   }

   static void backgroundTypes(Map<ResourceLocation, RenderType> types) {
      if (types == null) {
         backgroundTypes.remove();
      } else {
         backgroundTypes.set(types);
      }
   }

   static boolean terrain() {
      return !backgroundDrawing() && terrainPavement;
   }

   static RenderType paintMaterial() {
      return terrain() ? PavementMaterial.paint : markings;
   }

   static RenderType cutout(ResourceLocation texture) {
      Map<ResourceLocation, RenderType> types = backgroundTypes.get();
      if (types != null) {
         RenderType type = types.get(texture);
         if (type == null) {
            throw new IllegalStateException("未捕获的道路材质: " + texture);
         } else {
            return type;
         }
      } else if (texture.equals(PavementMaterial.ASPHALT)) {
         return terrain() ? PavementMaterial.terrain : PavementMaterial.vanilla;
      } else {
         RenderType type = RenderType.entityCutoutNoCull(texture);
         cutoutTextures.putIfAbsent(type, texture);
         return type;
      }
   }

   // MTR 3 draws its rails as textured strips 0.065625 m above the
   // surveyed path. The normal road slope bias grows with camera distance
   // and can pull a railbed over those strips. Keep the existing vertices,
   // material and lighting, with only a constant terrain depth bias.
   static final class Mtr3Bed extends RenderType {
      private static final Map<RenderType, Mtr3Bed> layers = new java.util.concurrent.ConcurrentHashMap<>();
      static RenderType layer(RenderType base) {
         return layers.computeIfAbsent(base, Mtr3Bed::new);
      }

      private Mtr3Bed(RenderType base) {
         super("splineroads_mtr3_bed", base.format(), base.mode(), base.bufferSize(), base.affectsCrumbling(), false,
            () -> {
               base.setupRenderState();
               RenderSystem.polygonOffset(0.0F, -1.0F);
            }, () -> {
               RenderSystem.polygonOffset(-1.0F, -8.0F);
               base.clearRenderState();
            });
      }
   }

   private static void drawBuffers(ShaderInstance shader, List<RoadMesh.Draw> draws) {
      Matrix4f previous = null;

      for (RoadMesh.Draw d : draws) {
         if (shader.MODEL_VIEW_MATRIX != null && previous != d.transform) {
            shader.MODEL_VIEW_MATRIX.set(d.transform);
            shader.MODEL_VIEW_MATRIX.upload();
            modelViewUploads++;
         }

         previous = d.transform;
         d.buffer.bind();
         d.buffer.draw();
         drawCalls++;
      }
   }

   private static void drawMaterial(RenderType type, List<RoadMesh.Draw> draws, Matrix4f projection, Matrix3f inverse) {
      type.setupRenderState();

      try {
         ShaderInstance shader = RenderSystem.getShader();
         if (shader.getClass() == ShaderInstance.class) {
            setupShader(shader, projection, inverse);

            try {
               drawBuffers(shader, draws);
               return;
            } finally {
               shader.clear();
            }
         }

         for (RoadMesh.Draw d : draws) {
            d.buffer.bind();
            d.buffer.drawWithShader(d.transform, projection, shader);
            drawCalls++;
         }
      } finally {
         VertexBuffer.unbind();
         type.clearRenderState();
      }
   }

   private static int diffuseUnit(ShaderInstance shader) {
      return diffuseUnits.computeIfAbsent(shader, s -> {
         int location = GL20.glGetUniformLocation(s.getId(), "Sampler0");
         return location < 0 ? -1 : GL20.glGetUniformi(s.getId(), location);
      });
   }

   static void clearTextureFilters() {
      filteredTextures.clear();
      PavementMaterial.reset();
   }

   private static void bindCutout(AbstractTexture texture) {
      int id = texture.getId();
      if (filteredTextures.getOrDefault(texture, -1) != id || texture.blur || texture.mipmap) {
         texture.setFilter(false, false);
         filteredTextures.put(texture, id);
      }

      GlStateManager._bindTexture(id);
   }

   static void draw(RoadMesh.Batches queued, Matrix4f projection, Matrix4f view) {
      Map<RenderType, List<RoadMesh.Draw>> batches = queued.materials;
      if (!batches.isEmpty()) {
         Matrix3f inverse = new Matrix3f(view).transpose();
         RenderType first = null;

         for (Entry<RenderType, List<RoadMesh.Draw>> entry : batches.entrySet()) {
            if (cutoutTextures.containsKey(entry.getKey()) && first == null) {
               first = entry.getKey();
            }
         }

         for (Entry<RenderType, List<RoadMesh.Draw>> entryx : batches.entrySet()) {
            if (!cutoutTextures.containsKey(entryx.getKey())
               && entryx.getKey() != paintMaterial()
               && entryx.getKey() != emissive
               && entryx.getKey() != signBody
               && entryx.getKey() != tollBoard
               && entryx.getKey() != signMetal
               && entryx.getKey() != signPlate
               && entryx.getKey() != signInk
               && entryx.getKey() != signalLenses) {
               boolean station = entryx.getKey() == tollStructure;
               if (station) {
                  RenderSystem.polygonOffset(0.0F, 0.0F);
               }

               try {
                  drawMaterial(entryx.getKey(), entryx.getValue(), projection, inverse);
               } finally {
                  if (station) {
                     RenderSystem.polygonOffset(-1.0F, -8.0F);
                  }
               }
            }
         }

         if (first != null) {
            first.setupRenderState();
            ShaderInstance shader = RenderSystem.getShader();
            int unit = -1;

            try {
               if (shader.getClass() == ShaderInstance.class) {
                  setupShader(shader, projection, inverse);

                  try {
                     unit = diffuseUnit(shader);
                     if (unit >= 0) {
                        int old = GlStateManager._getActiveTexture();

                        try {
                           GlStateManager._activeTexture(33984 + unit);
                           TextureManager textures = Minecraft.getInstance().getTextureManager();

                           for (Entry<RenderType, List<RoadMesh.Draw>> entryxx : batches.entrySet()) {
                              ResourceLocation key = cutoutTextures.get(entryxx.getKey());
                              if (key != null) {
                                 bindCutout(textures.getTexture(key));
                                 drawBuffers(shader, entryxx.getValue());
                              }
                           }
                        } finally {
                           GlStateManager._activeTexture(old);
                        }
                     }
                  } finally {
                     shader.clear();
                  }
               }
            } finally {
               VertexBuffer.unbind();
               first.clearRenderState();
            }

            if (unit < 0) {
               for (Entry<RenderType, List<RoadMesh.Draw>> entryxxx : batches.entrySet()) {
                  if (cutoutTextures.containsKey(entryxxx.getKey())) {
                     drawMaterial(entryxxx.getKey(), entryxxx.getValue(), projection, inverse);
                  }
               }
            }
         }

         for (Entry<RenderType, List<RoadMesh.Draw>> entryxxxx : batches.entrySet()) {
            if (entryxxxx.getKey() == paintMaterial() || entryxxxx.getKey() == emissive) {
               boolean paint = entryxxxx.getKey() == paintMaterial();
               if (paint) {
                  RenderSystem.enablePolygonOffset();
                  RenderSystem.polygonOffset(-2.0F, -16.0F);
               }

               try {
                  drawMaterial(entryxxxx.getKey(), entryxxxx.getValue(), projection, inverse);
               } finally {
                  if (paint) {
                     RenderSystem.polygonOffset(-1.0F, -8.0F);
                  }
               }
            }
         }

         RenderSystem.disablePolygonOffset();

         for (RenderType material : List.of(signMetal, signBody, tollBoard, signPlate, signInk, signalLenses)) {
            List<RoadMesh.Draw> signage = batches.get(material);
            if (signage != null) {
               drawMaterial(material, signage, projection, inverse);
            }
         }
      }
   }

   @Override
   public void close() {
      this.submissions = NO_DRAWS;

      for (RoadMesh.PreparedUpload part : this.preparedUploads) {
         if (!part.consumed) {
            part.data.close();
            part.consumed = true;
         }

         if (part.lighting != null) {
            part.lighting.close();
         }
      }

      this.preparedUploads.clear();
      this.streamedDraws.forEach(draw -> draw.buffer().close());
      this.streamedDraws.clear();
      this.recycleBuilders();
      this.lightBuffers.forEach(RoadMesh.LightBuffer::close);
      this.lightBuffers.clear();
      this.uploaded.values().forEach(VertexBuffer::close);
      this.uploaded.clear();
      this.fixturePaintBuffers.values().forEach(VertexBuffer::close);
      this.fixturePaintBuffers.clear();
   }

   static final class Batches implements AutoCloseable {
      private static final Deque<RoadMesh.Batches> available = new ArrayDeque<>();
      private final Map<RenderType, List<RoadMesh.Draw>> materials = new LinkedHashMap<>();
      private final List<List<RoadMesh.Draw>> lists = new ArrayList<>();
      private final List<RoadMesh> leased = new ArrayList<>();

      static RoadMesh.Batches open() {
         RoadMesh.Batches previous = available.pollFirst();
         return previous == null ? new RoadMesh.Batches() : previous;
      }

      private void add(RoadMesh.Draw draw) {
         List<RoadMesh.Draw> bucket = this.materials.get(draw.type);
         if (bucket == null) {
            int index = this.materials.size();
            if (index == this.lists.size()) {
               this.lists.add(new ArrayList<>());
            }

            bucket = this.lists.get(index);
            this.materials.put(draw.type, bucket);
         }

         bucket.add(draw);
      }

      @Override
      public void close() {
         for (int i = 0; i < this.materials.size(); i++) {
            this.lists.get(i).clear();
         }

         this.materials.clear();

         for (int i = 0; i < this.leased.size(); i++) {
            this.leased.get(i).transformInUse = false;
         }

         this.leased.clear();
         available.addFirst(this);
      }
   }

   private record Draw(RenderType type, VertexBuffer buffer, Matrix4f transform) {
   }

   private static final class LightBuffer implements AutoCloseable {
      final VertexFormatElement element;
      final int attribute;
      final ByteBuffer values;
      final Long2IntOpenHashMap heads;
      final int[] next;
      final byte[] skyCaps;
      int buffer;
      boolean closed;

      LightBuffer(VertexFormatElement element, int attribute, ByteBuffer values, Long2IntOpenHashMap heads, int[] next, byte[] skyCaps) {
         this.element = element;
         this.attribute = attribute;
         this.values = values;
         this.heads = heads;
         this.next = next;
         this.skyCaps = skyCaps;
      }

      static boolean hasSamples(RoadMesh.LocalBuilder builder) {
         for (int i = 0; i < builder.lightVertices; i++) {
            if (builder.skyCaps[i] >= 0) {
               return true;
            }
         }

         return false;
      }

      static RoadMesh.LightBuffer capture(DrawState state, ByteBuffer original, RoadMesh.LocalBuilder builder) {
         if (!hasSamples(builder)) {
            return null;
         } else if (builder.lightVertices == state.vertexCount()) {
            VertexFormat format = state.format();
            int attribute = -1;
            int offset = -1;

            for (int i = 0; i < format.getElements().size(); i++) {
               VertexFormatElement e = (VertexFormatElement)format.getElements().get(i);
               if (e.usage() == com.mojang.blaze3d.vertex.VertexFormatElement.Usage.UV && e.index() == 2) {
                  attribute = i;
                  offset = format.getOffset(e);
                  break;
               }
            }

            if (attribute < 0) {
               return null;
            } else {
               VertexFormatElement element = (VertexFormatElement)format.getElements().get(attribute);
               if (element.type() == Type.SHORT && element.count() == 2 && element.byteSize() == 4) {
                  int stride = format.getVertexSize();
                  int count = state.vertexCount();
                  if (offset >= 0 && offset + 4 <= stride && original.remaining() >= (long)count * stride) {
                     ByteBuffer values = MemoryUtil.memAlloc(Math.multiplyExact(count, 4)).order(ByteOrder.nativeOrder());
                     ByteBuffer source = original.duplicate().order(ByteOrder.nativeOrder());
                     int base = source.position();
                     Long2IntOpenHashMap heads = new Long2IntOpenHashMap();
                     heads.defaultReturnValue(-1);
                     int[] next = new int[count];
                     byte[] caps = Arrays.copyOf(builder.skyCaps, count);

                     try {
                        for (int ix = 0; ix < count; ix++) {
                           values.putInt(ix * 4, source.getInt(base + ix * stride + offset));
                           if (caps[ix] >= 0) {
                              next[ix] = heads.put(builder.lightPositions[ix], ix);
                           }
                        }

                        return new RoadMesh.LightBuffer(element, attribute, values, heads, next, caps);
                     } catch (RuntimeException var16) {
                        MemoryUtil.memFree(values);
                        throw var16;
                     }
                  } else {
                     return null;
                  }
               } else {
                  return null;
               }
            }
         } else {
            return null;
         }
      }

      void attach(VertexBuffer owner) {
         int previous = GL11.glGetInteger(34964);
         this.buffer = GL15.glGenBuffers();

         try {
            owner.bind();
            GlStateManager._glBindBuffer(34962, this.buffer);
            GL15.glBufferData(34962, this.values, 35048);
            this.element.setupBufferState(this.attribute, 0L, 4);
         } finally {
            GlStateManager._glBindBuffer(34962, previous);
         }
      }

      long patch(Map<Long, Integer> changed) {
         int first = Integer.MAX_VALUE;
         int last = -1;

         for (Entry<Long, Integer> entry : changed.entrySet()) {
            for (int vertex = this.heads.get(entry.getKey().longValue()); vertex >= 0; vertex = this.next[vertex]) {
               int cap = this.skyCaps[vertex];
               int packed = LightTexture.pack(LightTexture.block(entry.getValue()), Math.min(cap, LightTexture.sky(entry.getValue())));
               int at = vertex * 4;
               if (this.values.getInt(at) != packed) {
                  this.values.putInt(at, packed);
                  first = Math.min(first, at);
                  last = Math.max(last, at + 4);
               }
            }
         }

         return last < 0 ? -1L : (long)first << 32 | last & 4294967295L;
      }

      void patchValue(long position, int light) {
         for (int vertex = this.heads.get(position); vertex >= 0; vertex = this.next[vertex]) {
            this.values.putInt(vertex * 4, LightTexture.pack(LightTexture.block(light), Math.min(this.skyCaps[vertex], LightTexture.sky(light))));
         }
      }

      void update(Map<Long, Integer> changed) {
         long span = this.patch(changed);
         if (span >= 0L) {
            int first = (int)(span >>> 32);
            int last = (int)span;
            int previous = GL11.glGetInteger(34964);

            try {
               GlStateManager._glBindBuffer(34962, this.buffer);
               ByteBuffer range = this.values.duplicate().order(ByteOrder.nativeOrder());
               range.position(first);
               range.limit(last);
               GL15.glBufferSubData(34962, first, range);
               RoadMesh.lightUploadBytes += last - first;
               RoadMesh.lightUploads++;
            } finally {
               GlStateManager._glBindBuffer(34962, previous);
            }
         }
      }

      @Override
      public void close() {
         if (!this.closed) {
            this.closed = true;
            if (this.buffer != 0) {
               GlStateManager._glDeleteBuffers(this.buffer);
               this.buffer = 0;
            }

            MemoryUtil.memFree(this.values);
         }
      }
   }

   private static final class LocalBuilder implements VertexConsumer {
      Point3 origin;
      GroundMarkingBuffer.Layout markings;
      RoadMesh owner;
      RenderType type;
      int chunkVertices;
      Deque<RoadMesh.LocalBuilder> pool;
      long[] lightPositions = new long[256];
      byte[] skyCaps = new byte[256];
      int lightVertices;
      boolean recordLighting;

      private final ByteBufferBuilder storage=new ByteBufferBuilder(4096);
      private BufferBuilder output;
      void begin(com.mojang.blaze3d.vertex.VertexFormat.Mode mode, VertexFormat format) {
         output=new BufferBuilder(storage,mode,format);
      }
      boolean building(){return output!=null;}
      MeshData endOrDiscardIfEmpty(){
         var data=output.build();
         output=null;
         return data;
      }
      void discard(){storage.discard();}
      void prepareVertex(){
         // 1.21 completes the previous vertex when the next one begins. Split
         // before recording the next lighting sample so both counts agree.
         if(owner!=null && owner.background && chunkVertices>=8192){
            owner.finishChunk(this);
            begin(type.mode(),type.format());
            lightVertices=0;
            chunkVertices=0;
         }
      }
      @Override public VertexConsumer addVertex(float x,float y,float z){
         prepareVertex();
         output.addVertex(x,y,z);
         chunkVertices++;
         return this;
      }
      @Override public VertexConsumer setColor(int r,int g,int b,int a){output.setColor(r,g,b,a);return this;}
      @Override public VertexConsumer setUv(float u,float v){output.setUv(u,v);return this;}
      @Override public VertexConsumer setUv1(int u,int v){output.setUv1(u,v);return this;}
      @Override public VertexConsumer setUv2(int u,int v){output.setUv2(u,v);return this;}
      @Override public VertexConsumer setNormal(float x,float y,float z){output.setNormal(x,y,z);return this;}

      void light(long position, int skyCap) {
         if (this.lightVertices == this.lightPositions.length) {
            this.lightPositions = Arrays.copyOf(this.lightPositions, this.lightVertices * 2);
            this.skyCaps = Arrays.copyOf(this.skyCaps, this.lightVertices * 2);
         }

         this.lightPositions[this.lightVertices] = position;
         this.skyCaps[this.lightVertices++] = (byte)skyCap;
      }

   }

   private static final class PreparedUpload {
      final RenderType type;
      final MeshData data;
      final RoadMesh.LightBuffer lighting;
      final LongIterator positions;
      boolean sampled;
      boolean consumed;

      PreparedUpload(RenderType type, MeshData data, RoadMesh.LightBuffer lighting) {
         this.type = type;
         this.data = data;
         this.lighting = lighting;
         this.positions = lighting == null ? null : lighting.heads.keySet().iterator();
         this.sampled = this.positions == null;
      }
   }
}
