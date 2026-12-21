package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.lwjgl.opengl.GL33C;

public final class OculusFarRoads {
   private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
   private static final Pattern INITIALIZE = Pattern.compile("\\b_vert_init\\s*\\(\\s*\\)\\s*;");
   private static final Pattern[] INPUTS = new Pattern[]{
      Pattern.compile("\\bvec3\\s+_vert_position\\s*;"),
      Pattern.compile("\\bvec3\\s+_vert_normal\\s*;"),
      Pattern.compile("\\bvec4\\s+_vert_color\\s*;"),
      Pattern.compile("\\bvec2\\s+_vert_tex_light_coord\\s*;"),
      Pattern.compile("\\bint\\s+dhMaterialId\\s*;"),
      Pattern.compile("\\bvec3\\s*(?:irisNormals\\s*\\[\\s*6\\s*\\]|\\[\\s*6\\s*\\]\\s*irisNormals\\b)"),
      Pattern.compile("\\bvec3\\s+modelOffset\\s*;"),
      Pattern.compile("\\bvec4\\s+iris_color\\s*;")
   };
   private static int cachedProgram = -1;
   private static int position;
   private static int tint;
   private static int near;
   private static int offset;
   private static int vao;

   public static String[] inputs(
      boolean shadow, boolean translucent, String vertex, String tessControl, String tessEvaluation, String geometry, String fragment
   ) {
      if (!shadow && !translucent && DhVersion.supported() && Boolean.parseBoolean(System.getProperty("splineroads.dhRoads", "true"))) {
         cachedProgram = -1;
         if (vertex != null && fragment != null && tessControl == null && tessEvaluation == null && geometry == null) {
            Matcher vs = MAIN.matcher(vertex);
            Matcher fs = MAIN.matcher(fragment);
            Matcher init = INITIALIZE.matcher(vertex);
            if (vs.find() && fs.find() && init.find(vs.end()) && !vertex.contains("srRoad") && !fragment.contains("srRoad")) {
               for (Pattern input : INPUTS) {
                  if (!input.matcher(vertex).find()) {
                     return new String[]{vertex, fragment};
                  }
               }

               if (RoadMapSampling.MEASURE) {
                  LogUtils.getLogger().info("SR extended opaque Oculus DH terrain inputs");
               }

               String attributes = "in vec3 srRoadPosition;\nuniform vec3 srRoadOffset;\nuniform float srRoadRange;\nout vec3 srRoadEye;\n";
               String decode = "if (srRoadRange > 0.0) {\n    vec3 eye = srRoadPosition + srRoadOffset;\n    _vert_position = eye - modelOffset;\n    _vert_color = vec4(iris_color.rgb, 1.0);\n    int face = int(iris_color.a * 255.0 + 0.5);\n    _vert_normal = irisNormals[face < 6 ? face : 1];\n    _vert_tex_light_coord = vec2(0.03125, 0.96875);\n    dhMaterialId = 0;\n    srRoadEye = eye;\n} else {\n    _vert_init();\n    srRoadEye = vec3(0.0);\n}\n";
               String clip = "if (srRoadRange > 0.0 && length(srRoadEye) < srRoadRange - 1.0) discard;\n";
               return new String[]{
                  vertex.substring(0, vs.start()) + attributes + vertex.substring(vs.start(), init.start()) + decode + vertex.substring(init.end()),
                  fragment.substring(0, fs.start())
                     + "in vec3 srRoadEye;\nuniform float srRoadRange;\n"
                     + fragment.substring(fs.start(), fs.end())
                     + "\n"
                     + clip
                     + fragment.substring(fs.end())
               };
            } else {
               return new String[]{vertex, fragment};
            }
         } else {
            return new String[]{vertex, fragment};
         }
      } else {
         return new String[]{vertex, fragment};
      }
   }

   static boolean begin(int program, float nearRadius) {
      if (program != cachedProgram) {
         if (vao != 0) {
            GL33C.glDeleteVertexArrays(vao);
            vao = 0;
         }

         cachedProgram = program;
         near = program == 0 ? -1 : GL33C.glGetUniformLocation(program, "srRoadRange");
         if (near >= 0) {
            offset = GL33C.glGetUniformLocation(program, "srRoadOffset");
            position = GL33C.glGetAttribLocation(program, "srRoadPosition");
            tint = GL33C.glGetAttribLocation(program, "iris_color");
            if (offset < 0 || position < 0 || tint < 0) {
               near = -1;
            }

            if (near >= 0 && RoadMapSampling.MEASURE) {
               LogUtils.getLogger()
                  .info(
                     "SR pack terrain program {} uses framebuffer {}, draw buffers {} {} {}",
                     new Object[]{program, GL33C.glGetInteger(36006), GL33C.glGetInteger(34853), GL33C.glGetInteger(34854), GL33C.glGetInteger(34855)}
                  );
            }
         }
      }

      if (near < 0) {
         return false;
      } else {
         if (vao == 0) {
            vao = GL33C.glGenVertexArrays();
         }

         GL33C.glUniform1f(near, nearRadius + 1.0F);
         return true;
      }
   }

   static void draw(int vbo, int vertices, float x, float y, float z) {
      GL33C.glBindVertexArray(vao);
      GL33C.glBindBuffer(34962, vbo);
      GL33C.glEnableVertexAttribArray(position);
      GL33C.glVertexAttribPointer(position, 3, 5126, false, 16, 0L);
      GL33C.glEnableVertexAttribArray(tint);
      GL33C.glVertexAttribPointer(tint, 4, 5121, true, 16, 12L);
      GL33C.glUniform3f(offset, x, y, z);
      GL33C.glDrawArrays(4, 0, vertices);
      RoadMapSampling.count("lodPackDraws");
   }

   static void end() {
      GL33C.glUniform1f(near, 0.0F);
   }

   static void reset() {
      if (vao != 0) {
         GL33C.glDeleteVertexArrays(vao);
      }

      vao = 0;
      cachedProgram = -1;
   }

   private OculusFarRoads() {
   }
}
