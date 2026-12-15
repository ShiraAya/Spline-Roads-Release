package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingEngine;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiRenderPass;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.sora.splineroads.editor.client.CityEditor;
import net.minecraft.client.Minecraft;
import static org.lwjgl.opengl.GL33C.*;

final class Dh34Events extends DhApiBeforeGenericRenderSetupEvent {
    // Native 3.4.0 and 3.4.1 supply the sample phase on the bound terrain program.
    // Offsets are clip-space numerators (one unit is half a framebuffer pixel).
    private static final float[] SAMPLE_X = {.125f, -.125f, .625f, .375f, -.625f, -.875f, .375f, .875f};
    private static final float[] SAMPLE_Y = {-.375f, .375f, .125f, -.625f, .625f, -.125f, -.875f, .875f};
    // 3.4.0 applies jitter only for phase > 0. The 3.4.1 shader includes phase zero.
    private final boolean jitterFirstSample = "3.4.1".equals(DhApi.getModVersion());
    private boolean failed;
    private String lastStatus;

    static void install() {
        if (DhApi.getApiMajorVersion() != 7 || DhApi.getApiMinorVersion() != 3 || DhApi.getApiPatchVersion() != 0) {
            LogUtils.getLogger().warn("SR DH 3.4 adapter needs API 7.3.0, found {}.{}.{}",
                    DhApi.getApiMajorVersion(), DhApi.getApiMinorVersion(), DhApi.getApiPatchVersion());
            return;
        }
        var handler = new Dh34Events();
        DhApi.events.bind(DhApiBeforeGenericRenderSetupEvent.class, handler);
        // With generic objects switched off there is no generic stage. Use the public terrain
        // event in that configuration, with the same once-per-frame and attachment checks.
        DhApi.events.bind(DhApiBeforeRenderPassEvent.class, new DhApiBeforeRenderPassEvent() {
            @Override public void beforeRender(DhApiEventParam<DhApiRenderParam> event) {
                if (!DhApi.Delayed.configs.graphics().genericRendering().renderingEnabled().getValue()) handler.beforeSetup(event);
            }
        });
        LogUtils.getLogger().info("SR bound DH {} public rendering events (API 7.3.0)", DhApi.getModVersion());
    }

    @Override public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
        if (failed || Dh34RoadPass.usedThisFrame()) return;
        try {
            var p = event.value;
            var mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null || p.renderPass == EDhApiRenderPass.TRANSPARENT
                    || p.clientLevelWrapper == null || p.clientLevelWrapper.getWrappedMcObject() != mc.level) return;
            var proxy = DhApi.Delayed.renderProxy;
            if (proxy == null || proxy.getRenderingEngine() != EDhApiRenderingEngine.OPEN_GL
                    || p.renderDefinition == null || p.renderDefinition.getRenderApi() != EDhApiRenderingApi.OPEN_GL
                    || !p.renderDefinition.isNativeRenderer() || CityEditor.shaderPackActive()) {
                status("requires the native OpenGL renderer with shaders off");
                return;
            }
            var depth = proxy.getDhDepthTextureGlId();
            var color = proxy.getDhColorTextureGlId();
            // The event supplies a time, not ownership of arbitrary GL state. Only draw into DH's
            // actual terrain target. Avoid guessing attachments when render definitions change.
            if (!depth.success || !color.success || glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == 0
                    || glGetInteger(GL_DRAW_BUFFER0) != GL_COLOR_ATTACHMENT0
                    || attachment(GL_DEPTH_ATTACHMENT) != depth.payload
                    || attachment(GL_COLOR_ATTACHMENT0) != color.payload) {
                status("waiting for DH's color and depth attachments");
                return;
            }
            int curvature = DhApi.Delayed.configs.graphics().earthCurvatureRatio().getValue();
            float radius = Math.abs(curvature) > 1 ? 6_371_000f / curvature : 0;
            int terrain = glGetInteger(GL_CURRENT_PROGRAM);
            int phase = terrain == 0 ? -1 : glGetUniformLocation(terrain, "uFrameMod8");
            if (phase < 0) {
                status("waiting for DH's terrain sampling state");
                return;
            }
            float sample = glGetUniformf(terrain, phase);
            float jitterX = 0, jitterY = 0;
            if (sample != -1 && (sample != 0 || jitterFirstSample)) {
                int i = (int)sample;
                int width = glGetUniformLocation(terrain, "uViewWidth");
                int height = glGetUniformLocation(terrain, "uViewHeight");
                if (i != sample || i < 0 || i >= SAMPLE_X.length || width < 0 || height < 0) {
                    status("waiting for a recognized DH terrain sample");
                    return;
                }
                float w = glGetUniformf(terrain, width), h = glGetUniformf(terrain, height);
                if (!(w > 0 && h > 0)) return;
                jitterX = SAMPLE_X[i] / w;
                jitterY = SAMPLE_Y[i] / h;
            }
            status("active on the DH terrain target");
            Dh34RoadPass.draw(p.dhMvmProjMatrix.getValuesAsArray(), p.nearClipPlane, p.farClipPlane,
                    p.renderDefinition.getDepthDirection() == EDhApiDepthDirection.REVERSE_Z, radius, jitterX, jitterY);
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            LogUtils.getLogger().warn("Disabling the SR DH 3.4 road pass after a render error", error);
        }
    }

    private static int attachment(int attachment) {
        if (glGetFramebufferAttachmentParameteri(GL_DRAW_FRAMEBUFFER, attachment, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL_TEXTURE) return -1;
        return glGetFramebufferAttachmentParameteri(GL_DRAW_FRAMEBUFFER, attachment, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
    }

    private void status(String message) {
        if (!message.equals(lastStatus)) LogUtils.getLogger().info("SR DH 3.4 road pass {}", message);
        lastStatus = message;
    }
}
