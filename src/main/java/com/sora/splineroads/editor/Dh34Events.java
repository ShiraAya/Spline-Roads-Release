package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.DhApi.Delayed;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingEngine;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.sora.splineroads.editor.client.CityEditor;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL33C;

final class Dh34Events extends DhApiBeforeGenericRenderSetupEvent {
   private static final float[] SAMPLE_X = new float[]{0.125F, -0.125F, 0.625F, 0.375F, -0.625F, -0.875F, 0.375F, 0.875F};
   private static final float[] SAMPLE_Y = new float[]{-0.375F, 0.375F, 0.125F, -0.625F, 0.625F, -0.125F, -0.875F, 0.875F};
   private final boolean jitterFirstSample = "3.4.1".equals(DhApi.getModVersion());
   private boolean failed;
   private String lastStatus;

   static void install() {
      if (DhApi.getApiMajorVersion() == 7 && DhApi.getApiMinorVersion() == 3 && DhApi.getApiPatchVersion() == 0) {
         final Dh34Events handler = new Dh34Events();
         DhApi.events.bind(DhApiBeforeGenericRenderSetupEvent.class, handler);
         DhApi.events.bind(DhApiBeforeRenderSetupEvent.class, new DhApiBeforeRenderSetupEvent() {
            private boolean installed;

            public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
               if (!this.installed) {
                  this.installed = true;
                  DhApi.events.bind(DhApiBeforeRenderPassEvent.class, new DhApiBeforeRenderPassEvent() {
                     public void beforeRender(DhApiEventParam<DhApiRenderParam> pass) {
                        handler.render((DhApiRenderParam)pass.value, true);
                     }
                  });
               }
            }
         });
         LogUtils.getLogger().info("SR bound DH {} public rendering events (API 7.3.0)", DhApi.getModVersion());
      } else {
         LogUtils.getLogger()
            .warn(
               "SR DH 3.4 adapter needs API 7.3.0, found {}.{}.{}",
               new Object[]{DhApi.getApiMajorVersion(), DhApi.getApiMinorVersion(), DhApi.getApiPatchVersion()}
            );
      }
   }

   public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
      this.render((DhApiRenderParam)event.value, false);
   }

   private void render(DhApiRenderParam p, boolean terrainEvent) {
      if (!this.failed && !Dh34RoadPass.usedThisFrame()) {
         try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null
               || mc.player == null
               || p.renderPass == EDhApiRenderPass.TRANSPARENT
               || p.clientLevelWrapper == null
               || p.clientLevelWrapper.getWrappedMcObject() != mc.level) {
               return;
            }

            IDhApiRenderProxy proxy = Delayed.renderProxy;
            if (proxy == null
               || proxy.getRenderingEngine() != EDhApiRenderingEngine.OPEN_GL
               || p.renderDefinition == null
               || p.renderDefinition.getRenderApi() != EDhApiRenderingApi.OPEN_GL) {
               this.status("requires OpenGL");
               return;
            }

            if (CityEditor.shaderPackActive()) {
               if (terrainEvent && p.renderPass == EDhApiRenderPass.OPAQUE) {
                  if (GL33C.glGetInteger(36006) != 0
                     && GL33C.glGetInteger(34853) != 0
                     && attachment(36096) > 0
                     && OculusFarRoads.begin(GL33C.glGetInteger(35725), Math.max(0.0F, p.nearClipPlane))) {
                     try {
                        this.status("active on the Oculus DH terrain target");
                        Dh34RoadPass.draw(p.dhMvmProjMatrix.getValuesAsArray(), p.nearClipPlane, p.farClipPlane, false, 0.0F, 0.0F, 0.0F, true);
                     } finally {
                        OculusFarRoads.end();
                     }

                     return;
                  }

                  if (this.lastStatus == null) {
                     this.status("waiting for an opaque Oculus DH terrain program");
                  }

                  return;
               }

               return;
            }

            if (!p.renderDefinition.isNativeRenderer()) {
               return;
            }

            if (terrainEvent && (Boolean)Delayed.configs.graphics().genericRendering().renderingEnabled().getValue()) {
               return;
            }

            DhApiResult<Integer> depth = proxy.getDhDepthTextureGlId();
            DhApiResult<Integer> color = proxy.getDhColorTextureGlId();
            if (!depth.success
               || !color.success
               || GL33C.glGetInteger(36006) == 0
               || GL33C.glGetInteger(34853) != 36064
               || attachment(36096) != (Integer)depth.payload
               || attachment(36064) != (Integer)color.payload) {
               this.status("waiting for DH's color and depth attachments");
               return;
            }

            int curvature = (Integer)Delayed.configs.graphics().earthCurvatureRatio().getValue();
            float radius = Math.abs(curvature) > 1 ? 6371000.0F / curvature : 0.0F;
            int terrain = GL33C.glGetInteger(35725);
            int phase = terrain == 0 ? -1 : GL33C.glGetUniformLocation(terrain, "uFrameMod8");
            if (phase < 0) {
               this.status("waiting for DH's terrain sampling state");
               return;
            }

            float sample = GL33C.glGetUniformf(terrain, phase);
            float jitterX = 0.0F;
            float jitterY = 0.0F;
            if (sample != -1.0F && (sample != 0.0F || this.jitterFirstSample)) {
               int i = (int)sample;
               int width = GL33C.glGetUniformLocation(terrain, "uViewWidth");
               int height = GL33C.glGetUniformLocation(terrain, "uViewHeight");
               if (i != sample || i < 0 || i >= SAMPLE_X.length || width < 0 || height < 0) {
                  this.status("waiting for a recognized DH terrain sample");
                  return;
               }

               float w = GL33C.glGetUniformf(terrain, width);
               float h = GL33C.glGetUniformf(terrain, height);
               if (!(w > 0.0F) || !(h > 0.0F)) {
                  return;
               }

               jitterX = SAMPLE_X[i] / w;
               jitterY = SAMPLE_Y[i] / h;
            }

            this.status("active on the DH terrain target");
            Dh34RoadPass.draw(
               p.dhMvmProjMatrix.getValuesAsArray(),
               p.nearClipPlane,
               p.farClipPlane,
               p.renderDefinition.getDepthDirection() == EDhApiDepthDirection.REVERSE_Z,
               radius,
               jitterX,
               jitterY,
               false
            );
         } catch (LinkageError | RuntimeException var22) {
            this.failed = true;
            LogUtils.getLogger().warn("Disabling the SR DH 3.4 road pass after a render error", var22);
         }
      }
   }

   private static int attachment(int attachment) {
      return GL33C.glGetFramebufferAttachmentParameteri(36009, attachment, 36048) != 5890
         ? -1
         : GL33C.glGetFramebufferAttachmentParameteri(36009, attachment, 36049);
   }

   private void status(String message) {
      if (!message.equals(this.lastStatus)) {
         LogUtils.getLogger().info("SR DH 3.4 road pass {}", message);
      }

      this.lastStatus = message;
   }
}
