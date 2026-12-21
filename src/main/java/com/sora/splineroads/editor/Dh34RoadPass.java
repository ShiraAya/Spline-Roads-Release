package com.sora.splineroads.editor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL33C;

final class Dh34RoadPass {
   private static final Map<UUID, Dh34Mesh> meshes = new HashMap<>();
   private static ClientLevel drawn;
   private static ClientLevel previous;
   private static int packNear;
   private static int previousPackNear;
   private static int program;
   private static int transform;
   private static int offset;
   private static int nearRadius;
   private static int brightness;
   private static int curvature;
   private static int jitter;
   private static final String VERTEX = "#version 150\nin vec3 position;\nin vec4 tint;\nuniform mat4 transform;\nuniform vec3 offset;\nuniform vec2 curvature;\nuniform vec2 jitter;\nout vec3 eye;\nout vec3 color;\nvoid main() {\n    eye = position + offset;\n    color = tint.rgb;\n    vec3 projected = eye;\n    if (curvature.x != 0.0) {\n        float radius = curvature.x + curvature.y + eye.y;\n        float phi = length(eye.xz) / radius;\n        if (abs(phi) > 0.000001) {\n            float halfSine = sin(phi * 0.5);\n            projected.y -= 2.0 * radius * halfSine * halfSine;\n            projected.xz *= sin(phi) / phi;\n        }\n    }\n    gl_Position = transform * vec4(projected, 1.0);\n    gl_Position.xy += jitter * gl_Position.w;\n}\n";
   private static final String FRAGMENT = "#version 150\nin vec3 eye;\nin vec3 color;\nuniform float nearRadius;\nuniform float brightness;\nout vec4 result;\nvoid main() {\n    if (dot(eye,eye) < nearRadius*nearRadius) discard;\n    result = vec4(color * brightness, 1.0);\n}\n";

   static void beginFrame() {
      previous = drawn;
      drawn = null;
      previousPackNear = packNear;
      packNear = 0;
   }

   static int packHandoff() {
      ClientLevel level = Minecraft.getInstance().level;
      RoadMapSampling.Scene scene = RoadMapSampling.current;
      if (level == null || scene == null || scene.level != level || !scene.ready) {
         return 0;
      } else if (drawn != null) {
         return drawn == level ? packNear : 0;
      } else {
         return previous == level ? previousPackNear : 0;
      }
   }

   static boolean usedThisFrame() {
      return drawn != null;
   }

   static boolean active() {
      ClientLevel level = Minecraft.getInstance().level;
      return level != null && (drawn == level || previous == level);
   }

   static void changed(UUID id) {
      packNear = previousPackNear = 0;
      Dh34Mesh old = meshes.remove(id);
      if (old != null) {
         old.close();
      }
   }

   static void reset() {
      meshes.values().forEach(Dh34Mesh::close);
      meshes.clear();
      OculusFarRoads.reset();
      if (program != 0) {
         GL33C.glDeleteProgram(program);
      }

      program = 0;
      previous = drawn = null;
      packNear = previousPackNear = 0;
   }

   static void draw(float[] matrix, float near, float far, boolean reverseDepth, float earthRadius, float jitterX, float jitterY, boolean pack) {
      Minecraft mc = Minecraft.getInstance();
      drawn = mc.level;
      RoadMapSampling.count("dh34Passes");
      ClientRoadMaps.distantView((int)Math.ceil(far / 16.0F));
      RoadMapSampling.Scene scene = RoadMapSampling.current;
      if (scene != null && scene.level == mc.level && !scene.meshes.isEmpty()) {
         Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
         FrustumIntersection frustum = new FrustumIntersection(new Matrix4f().set(matrix).transpose().translateLocal(jitterX, jitterY, 0.0F));
         int oldProgram = GL33C.glGetInteger(35725);
         int oldVao = GL33C.glGetInteger(34229);
         int oldBuffer = GL33C.glGetInteger(34964);
         int oldFunc = GL33C.glGetInteger(2932);
         boolean cull = GL33C.glIsEnabled(2884);
         boolean blend = GL33C.glIsEnabledi(3042, 0);
         boolean depth = GL33C.glIsEnabled(2929);
         boolean write = GL33C.glGetBoolean(2930);

         try {
            GL33C.glDisable(2884);
            if (!pack) {
               if (program == 0) {
                  createProgram();
               }

               GL33C.glUseProgram(program);
               GL33C.glDisablei(3042, 0);
               GL33C.glEnable(2929);
               GL33C.glDepthMask(true);
               GL33C.glDepthFunc(reverseDepth ? 518 : 515);
               GL33C.glUniform2f(jitter, jitterX, jitterY);
               GL33C.glUniformMatrix4fv(transform, true, matrix);
               GL33C.glUniform1f(nearRadius, Math.max(0.0F, near));
               GL33C.glUniform2f(curvature, earthRadius, (float)eye.y);
               GL33C.glUniform1f(brightness, 1.0F - 0.035F * mc.level.getSkyDarken());
            }

            int uploads = 0;
            boolean complete = scene.ready;
            boolean rendered = false;

            for (Entry<UUID, CartographicMesh> entry : scene.meshes.entrySet()) {
               CartographicMesh m = entry.getValue();
               if (!m.faces.isEmpty()
                  && (
                     earthRadius != 0.0F
                        || frustum.testAab(
                           (float)(m.minX - eye.x),
                           (float)(m.minY - eye.y),
                           (float)(m.minZ - eye.z),
                           (float)(m.maxX - eye.x),
                           (float)(m.maxY - eye.y + 0.065),
                           (float)(m.maxZ - eye.z)
                        )
                  )) {
                  Dh34Mesh buffer = meshes.get(entry.getKey());
                  if (buffer == null) {
                     if (uploads >= 2) {
                        complete = false;
                        continue;
                     }

                     buffer = new Dh34Mesh(m);
                     meshes.put(entry.getKey(), buffer);
                     uploads++;
                  }

                  if (!buffer.empty()) {
                     rendered = true;
                     float x = (float)(buffer.x - eye.x);
                     float y = (float)(buffer.y - eye.y);
                     float z = (float)(buffer.z - eye.z);
                     if (pack) {
                        buffer.drawPack(x, y, z);
                     } else {
                        GL33C.glUniform3f(offset, x, y, z);
                        buffer.draw();
                     }
                  }
               }
            }

            if (pack && rendered && complete) {
               packNear = Math.max(1, (int)Math.ceil(near));
            }
         } finally {
            if (cull) {
               GL33C.glEnable(2884);
            }

            if (!pack) {
               GL33C.glDepthMask(write);
               GL33C.glDepthFunc(oldFunc);
               if (blend) {
                  GL33C.glEnablei(3042, 0);
               }

               if (!depth) {
                  GL33C.glDisable(2929);
               }

               GL33C.glUseProgram(oldProgram);
            }

            GL33C.glBindVertexArray(oldVao);
            GL33C.glBindBuffer(34962, oldBuffer);
         }
      }
   }

   private static int compile(int type, String source) {
      int id = GL33C.glCreateShader(type);
      GL33C.glShaderSource(id, source);
      GL33C.glCompileShader(id);
      if (GL33C.glGetShaderi(id, 35713) != 0) {
         return id;
      } else {
         String error = GL33C.glGetShaderInfoLog(id);
         GL33C.glDeleteShader(id);
         throw new IllegalStateException(error);
      }
   }

   private static void createProgram() {
      int id = GL33C.glCreateProgram();
      int vs = 0;
      int fs = 0;

      try {
         vs = compile(
            35633,
            "#version 150\nin vec3 position;\nin vec4 tint;\nuniform mat4 transform;\nuniform vec3 offset;\nuniform vec2 curvature;\nuniform vec2 jitter;\nout vec3 eye;\nout vec3 color;\nvoid main() {\n    eye = position + offset;\n    color = tint.rgb;\n    vec3 projected = eye;\n    if (curvature.x != 0.0) {\n        float radius = curvature.x + curvature.y + eye.y;\n        float phi = length(eye.xz) / radius;\n        if (abs(phi) > 0.000001) {\n            float halfSine = sin(phi * 0.5);\n            projected.y -= 2.0 * radius * halfSine * halfSine;\n            projected.xz *= sin(phi) / phi;\n        }\n    }\n    gl_Position = transform * vec4(projected, 1.0);\n    gl_Position.xy += jitter * gl_Position.w;\n}\n"
         );
         fs = compile(
            35632,
            "#version 150\nin vec3 eye;\nin vec3 color;\nuniform float nearRadius;\nuniform float brightness;\nout vec4 result;\nvoid main() {\n    if (dot(eye,eye) < nearRadius*nearRadius) discard;\n    result = vec4(color * brightness, 1.0);\n}\n"
         );
         GL33C.glAttachShader(id, vs);
         GL33C.glAttachShader(id, fs);
         GL33C.glBindAttribLocation(id, 0, "position");
         GL33C.glBindAttribLocation(id, 1, "tint");
         GL33C.glBindFragDataLocation(id, 0, "result");
         GL33C.glLinkProgram(id);
         if (GL33C.glGetProgrami(id, 35714) == 0) {
            throw new IllegalStateException(GL33C.glGetProgramInfoLog(id));
         }

         transform = GL33C.glGetUniformLocation(id, "transform");
         offset = GL33C.glGetUniformLocation(id, "offset");
         nearRadius = GL33C.glGetUniformLocation(id, "nearRadius");
         brightness = GL33C.glGetUniformLocation(id, "brightness");
         curvature = GL33C.glGetUniformLocation(id, "curvature");
         jitter = GL33C.glGetUniformLocation(id, "jitter");
         program = id;
      } finally {
         if (vs != 0) {
            GL33C.glDeleteShader(vs);
         }

         if (fs != 0) {
            GL33C.glDeleteShader(fs);
         }

         if (program == 0) {
            GL33C.glDeleteProgram(id);
         }
      }
   }
}
