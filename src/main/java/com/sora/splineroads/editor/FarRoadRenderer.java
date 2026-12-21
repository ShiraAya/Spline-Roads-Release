package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

public final class FarRoadRenderer {
   private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("splineroads.dhRoads", "true"));
   private static final Map<UUID, FarRoadRenderer.Buffer> buffers = new HashMap<>();
   private static final List<FarRoadRenderer.Buffer> visible = new ArrayList<>();
   private static ClientLevel passLevel;
   private static ClientLevel previousPass;
   private static int program;
   private static int matrixUniform;
   private static int offsetUniform;
   private static int luminanceUniform;
   private static int nearUniform;
   private static int jitterUniform;
   private static int curveUniform;
   private static final float[] SAMPLE_X = new float[]{0.0F, -0.125F, 0.625F, 0.375F, -0.625F, -0.875F, 0.375F, 0.875F};
   private static final float[] SAMPLE_Y = new float[]{0.0F, 0.375F, 0.125F, -0.625F, 0.625F, -0.125F, -0.875F, 0.875F};
   private static int terrainProgram = -1;
   private static int phaseLocation;
   private static int widthLocation;
   private static int heightLocation;
   private static int curveLocation;
   private static final String VERTEX = "#version 150\nin vec3 position;\nin vec4 tint;\nuniform mat4 viewProjection;\nuniform vec3 offset;\nuniform vec2 clipSample;\nuniform vec2 curvature;\nout vec4 color;\nout vec3 eye;\nvoid main(){\n  eye=position+offset;\n  vec3 projected=eye;\n  if(abs(curvature.x)>1.0){\n    float radius=curvature.x+curvature.y+eye.y;\n    float phi=length(eye.xz)/radius;\n    if(abs(phi)>0.000001){projected.y+=(cos(phi)-1.0)*radius;projected.xz*=sin(phi)/phi;}\n  }\n  gl_Position=viewProjection*vec4(projected,1.0);\n  gl_Position.xy+=clipSample*gl_Position.w;\n  color=tint;\n}\n";
   private static final String FRAGMENT = "#version 150\nin vec4 color;\nin vec3 eye;\nuniform float brightness;\nuniform float nearRadius;\nout vec4 fragColor;\nvoid main(){\n  if(dot(eye,eye)<nearRadius*nearRadius)discard;\n  fragColor=vec4(color.rgb*brightness,1.0);\n}\n";

   static void beginFrame() {
      previousPass = passLevel;
      passLevel = null;
   }

   public static boolean active() {
      ClientLevel level = Minecraft.getInstance().level;
      return level != null && (passLevel == level || previousPass == level);
   }

   private static int shader(int type, String source) {
      int id = GL33C.glCreateShader(type);
      GL33C.glShaderSource(id, source);
      GL33C.glCompileShader(id);
      if (GL33C.glGetShaderi(id, 35713) == 0) {
         throw new IllegalStateException(GL33C.glGetShaderInfoLog(id));
      } else {
         return id;
      }
   }

   private static void init() {
      if (program == 0) {
         int v = shader(
            35633,
            "#version 150\nin vec3 position;\nin vec4 tint;\nuniform mat4 viewProjection;\nuniform vec3 offset;\nuniform vec2 clipSample;\nuniform vec2 curvature;\nout vec4 color;\nout vec3 eye;\nvoid main(){\n  eye=position+offset;\n  vec3 projected=eye;\n  if(abs(curvature.x)>1.0){\n    float radius=curvature.x+curvature.y+eye.y;\n    float phi=length(eye.xz)/radius;\n    if(abs(phi)>0.000001){projected.y+=(cos(phi)-1.0)*radius;projected.xz*=sin(phi)/phi;}\n  }\n  gl_Position=viewProjection*vec4(projected,1.0);\n  gl_Position.xy+=clipSample*gl_Position.w;\n  color=tint;\n}\n"
         );
         int f = shader(
            35632,
            "#version 150\nin vec4 color;\nin vec3 eye;\nuniform float brightness;\nuniform float nearRadius;\nout vec4 fragColor;\nvoid main(){\n  if(dot(eye,eye)<nearRadius*nearRadius)discard;\n  fragColor=vec4(color.rgb*brightness,1.0);\n}\n"
         );
         program = GL33C.glCreateProgram();
         GL33C.glAttachShader(program, v);
         GL33C.glAttachShader(program, f);
         GL33C.glBindAttribLocation(program, 0, "position");
         GL33C.glBindAttribLocation(program, 1, "tint");
         GL33C.glBindFragDataLocation(program, 0, "fragColor");
         GL33C.glLinkProgram(program);
         GL33C.glDeleteShader(v);
         GL33C.glDeleteShader(f);
         if (GL33C.glGetProgrami(program, 35714) == 0) {
            throw new IllegalStateException(GL33C.glGetProgramInfoLog(program));
         } else {
            matrixUniform = GL33C.glGetUniformLocation(program, "viewProjection");
            offsetUniform = GL33C.glGetUniformLocation(program, "offset");
            jitterUniform = GL33C.glGetUniformLocation(program, "clipSample");
            curveUniform = GL33C.glGetUniformLocation(program, "curvature");
            nearUniform = GL33C.glGetUniformLocation(program, "nearRadius");
            luminanceUniform = GL33C.glGetUniformLocation(program, "brightness");
         }
      }
   }

   private static void matchTerrain(int bound, double cameraY) {
      if (bound != terrainProgram) {
         terrainProgram = bound;
         phaseLocation = bound == 0 ? -1 : GL33C.glGetUniformLocation(bound, "uFrameMod8");
         widthLocation = bound == 0 ? -1 : GL33C.glGetUniformLocation(bound, "uViewWidth");
         heightLocation = bound == 0 ? -1 : GL33C.glGetUniformLocation(bound, "uViewHeight");
         curveLocation = bound == 0 ? -1 : GL33C.glGetUniformLocation(bound, "uEarthRadius");
      }

      int phase = phaseLocation < 0 ? -1 : (int)GL33C.glGetUniformf(bound, phaseLocation);
      if (phase > 0 && phase < 8 && widthLocation >= 0 && heightLocation >= 0) {
         GL33C.glUniform2f(
            jitterUniform,
            SAMPLE_X[phase] / Math.max(1.0F, GL33C.glGetUniformf(bound, widthLocation)),
            SAMPLE_Y[phase] / Math.max(1.0F, GL33C.glGetUniformf(bound, heightLocation))
         );
      } else {
         GL33C.glUniform2f(jitterUniform, 0.0F, 0.0F);
      }

      GL33C.glUniform2f(curveUniform, curveLocation < 0 ? 0.0F : GL33C.glGetUniformf(bound, curveLocation), (float)cameraY);
   }

   public static void draw(float[] values, float farPlane, float nearPlane, double cameraX, double cameraY, double cameraZ) {
      if (ENABLED) {
         Minecraft mc = Minecraft.getInstance();
         if (mc.level != null && mc.player != null) {
            passLevel = mc.level;
            ClientRoadMaps.distantView((int)Math.ceil(farPlane / 16.0F));
            RoadMapSampling.Scene scene = RoadMapSampling.current;
            if (scene != null && scene.level == mc.level && !scene.meshes.isEmpty()) {
               Vec3 camera = new Vec3(cameraX, cameraY, cameraZ);
               Matrix4f vp = new Matrix4f().set(values).transpose();
               FrustumIntersection frustum = new FrustumIntersection(vp);
               float near = Math.max(0.0F, nearPlane);
               visible.clear();

               for (Entry<UUID, CartographicMesh> entry : scene.meshes.entrySet()) {
                  CartographicMesh m = entry.getValue();
                  double x = Math.max(Math.abs(m.minX - camera.x), Math.abs(m.maxX - camera.x));
                  double y = Math.max(Math.abs(m.minY - camera.y), Math.abs(m.maxY - camera.y + 0.065));
                  double z = Math.max(Math.abs(m.minZ - camera.z), Math.abs(m.maxZ - camera.z));
                  if (!m.faces.isEmpty()
                     && !(x * x + y * y + z * z < near * near)
                     && frustum.testAab(
                        (float)(m.minX - camera.x),
                        (float)(m.minY - camera.y),
                        (float)(m.minZ - camera.z),
                        (float)(m.maxX - camera.x),
                        (float)(m.maxY - camera.y + 0.065),
                        (float)(m.maxZ - camera.z)
                     )) {
                     visible.add(buffers.computeIfAbsent(entry.getKey(), k -> new FarRoadRenderer.Buffer(m)));
                  }
               }

               if (!visible.isEmpty()) {
                  int previousProgram = GL33C.glGetInteger(35725);
                  int previousVao = GL33C.glGetInteger(34229);
                  int previousBuffer = GL33C.glGetInteger(34964);
                  boolean cull = GL33C.glIsEnabled(2884);
                  boolean blend = GL33C.glIsEnabledi(3042, 0);
                  boolean depth = GL33C.glIsEnabled(2929);
                  boolean write = GL33C.glGetBoolean(2930);
                  boolean pack = OculusFarRoads.begin(previousProgram, near);

                  try {
                     GL33C.glDisable(2884);
                     if (!pack) {
                        GL33C.glDisablei(3042, 0);
                        GL33C.glEnable(2929);
                        GL33C.glDepthMask(true);
                        init();
                        GL33C.glUseProgram(program);
                        matchTerrain(previousProgram, cameraY);
                        GL33C.glUniformMatrix4fv(matrixUniform, true, values);
                        GL33C.glUniform1f(luminanceUniform, 1.0F - 0.035F * mc.level.getSkyDarken());
                        GL33C.glUniform1f(nearUniform, near);
                     }

                     int uploads = 0;

                     for (FarRoadRenderer.Buffer buffer : visible) {
                        if (buffer.vao == 0) {
                           if (uploads >= 2) {
                              continue;
                           }

                           buffer.upload();
                           uploads++;
                        }

                        if (buffer.vao != 0) {
                           float x = (float)(buffer.origin.x() - camera.x);
                           float y = (float)(buffer.origin.y() - camera.y);
                           float z = (float)(buffer.origin.z() - camera.z);
                           if (pack) {
                              OculusFarRoads.draw(buffer.vbo, buffer.vertices, x, y, z);
                           } else {
                              GL33C.glUniform3f(offsetUniform, x, y, z);
                              GL33C.glBindVertexArray(buffer.vao);
                              GL33C.glDrawArrays(4, 0, buffer.vertices);
                           }

                           RoadMapSampling.count("lodRoadDraws");
                        }
                     }
                  } finally {
                     if (pack) {
                        OculusFarRoads.end();
                     }

                     if (cull) {
                        GL33C.glEnable(2884);
                     }

                     if (!pack) {
                        if (blend) {
                           GL33C.glEnablei(3042, 0);
                        }

                        if (!depth) {
                           GL33C.glDisable(2929);
                        }

                        GL33C.glDepthMask(write);
                        GL33C.glUseProgram(previousProgram);
                     }

                     GL33C.glBindVertexArray(previousVao);
                     GL33C.glBindBuffer(34962, previousBuffer);
                  }
               }
            }
         }
      }
   }

   static void changed(UUID id) {
      FarRoadRenderer.Buffer old = buffers.remove(id);
      if (old != null) {
         old.close();
      }
   }

   static void reset() {
      for (FarRoadRenderer.Buffer b : buffers.values()) {
         b.close();
      }

      buffers.clear();
      visible.clear();
      terrainProgram = -1;
      passLevel = null;
      previousPass = null;
      OculusFarRoads.reset();
      if (program != 0) {
         GL33C.glDeleteProgram(program);
         program = 0;
         RoadMapSampling.count("lodProgramsReleased");
      }
   }

   private FarRoadRenderer() {
   }

   private static final class Buffer {
      final Point3 origin;
      final CartographicMesh mesh;
      int vao;
      int vbo;
      int vertices;

      Buffer(CartographicMesh mesh) {
         this.mesh = mesh;
         this.origin = mesh.faces.get(0).triangle().a();
      }

      void vertex(ByteBuffer out, Point3 p, double lift, int rgb, double shade, int face) {
         out.putFloat((float)(p.x() - this.origin.x())).putFloat((float)(p.y() + lift - this.origin.y())).putFloat((float)(p.z() - this.origin.z()));
         out.put((byte)((rgb >> 16 & 0xFF) * shade)).put((byte)((rgb >> 8 & 0xFF) * shade)).put((byte)((rgb & 0xFF) * shade)).put((byte)face);
      }

      void upload() {
         if (!this.mesh.faces.isEmpty()) {
            ByteBuffer data = MemoryUtil.memAlloc(Math.multiplyExact(this.mesh.faces.size(), 384));

            try {
               for (CartographicMesh.Face f : this.mesh.faces) {
                  if (f.color() != 0 && !f.groundMarking()) {
                     RoadEnvelope.Deck d = f.triangle();
                     Point3 a = d.a();
                     Point3 b = d.b();
                     Point3 c = d.c();
                     double bias = f.lodLift();
                     double ux = b.x() - a.x();
                     double uy = b.y() - a.y();
                     double uz = b.z() - a.z();
                     double vx = c.x() - a.x();
                     double vy = c.y() - a.y();
                     double vz = c.z() - a.z();
                     double nx = uy * vz - uz * vy;
                     double ny = uz * vx - ux * vz;
                     double nz = ux * vy - uy * vx;
                     int face = ny < 0.0 ? direction(-nx, -ny, -nz) : direction(nx, ny, nz);
                     int color = f.color();
                     this.vertex(data, a, bias, color, 1.0, face);
                     this.vertex(data, b, bias, color, 1.0, face);
                     this.vertex(data, c, bias, color, 1.0, face);
                     double bottom = bias - d.thickness();
                     if (!(d.thickness() < 0.05)) {
                        this.vertex(data, c, bottom, color, 0.68, face ^ 1);
                        this.vertex(data, b, bottom, color, 0.68, face ^ 1);
                        this.vertex(data, a, bottom, color, 0.68, face ^ 1);
                        this.side(data, a, b, c, bias, bottom, color);
                        this.side(data, b, c, a, bias, bottom, color);
                        this.side(data, c, a, b, bias, bottom, color);
                     }
                  }
               }

               data.flip();
               this.vertices = data.remaining() / 16;
               this.vao = GL33C.glGenVertexArrays();
               this.vbo = GL33C.glGenBuffers();
               GL33C.glBindVertexArray(this.vao);
               GL33C.glBindBuffer(34962, this.vbo);
               GL33C.glBufferData(34962, data, 35044);
               GL33C.glEnableVertexAttribArray(0);
               GL33C.glVertexAttribPointer(0, 3, 5126, false, 16, 0L);
               GL33C.glEnableVertexAttribArray(1);
               GL33C.glVertexAttribPointer(1, 4, 5121, true, 16, 12L);
               RoadMapSampling.count("lodBuffersUploaded");
            } finally {
               MemoryUtil.memFree(data);
            }
         }
      }

      private static int direction(double x, double y, double z) {
         if (Math.abs(y) >= Math.max(Math.abs(x), Math.abs(z))) {
            return y < 0.0 ? 0 : 1;
         } else if (Math.abs(z) >= Math.abs(x)) {
            return z < 0.0 ? 2 : 3;
         } else {
            return x < 0.0 ? 4 : 5;
         }
      }

      void side(ByteBuffer out, Point3 a, Point3 b, Point3 inside, double high, double low, int color) {
         double x = b.z() - a.z();
         double z = a.x() - b.x();
         double inward = x * (inside.x() - a.x()) + z * (inside.z() - a.z());
         int face = inward > 0.0 ? direction(-x, 0.0, -z) : direction(x, 0.0, z);
         double shade = Math.abs(z) > Math.abs(x) ? 0.8 : 0.88;
         this.vertex(out, a, high, color, shade, face);
         this.vertex(out, b, high, color, shade, face);
         this.vertex(out, b, low, color, shade, face);
         this.vertex(out, a, high, color, shade, face);
         this.vertex(out, b, low, color, shade, face);
         this.vertex(out, a, low, color, shade, face);
      }

      void close() {
         if (this.vao != 0) {
            GL33C.glDeleteVertexArrays(this.vao);
            RoadMapSampling.count("lodBuffersReleased");
         }

         if (this.vbo != 0) {
            GL33C.glDeleteBuffers(this.vbo);
         }
      }
   }
}
