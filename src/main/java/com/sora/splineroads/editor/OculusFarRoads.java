package com.sora.splineroads.editor;

import java.util.regex.Pattern;
import static org.lwjgl.opengl.GL33C.*;

/** Feed fractional road vertices to the pack's own DH terrain program and its active render targets. */
public final class OculusFarRoads {
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");
    private static final Pattern INITIALIZE = Pattern.compile("\\b_vert_init\\s*\\(\\s*\\)\\s*;");
    private static final Pattern[] INPUTS = {
            Pattern.compile("\\bvec3\\s+_vert_position\\s*;"), Pattern.compile("\\bvec3\\s+_vert_normal\\s*;"),
            Pattern.compile("\\bvec4\\s+_vert_color\\s*;"), Pattern.compile("\\bvec2\\s+_vert_tex_light_coord\\s*;"),
            Pattern.compile("\\bint\\s+dhMaterialId\\s*;"), Pattern.compile("\\bvec3\\s*(?:irisNormals\\s*\\[\\s*6\\s*\\]|\\[\\s*6\\s*\\]\\s*irisNormals\\b)"),
            Pattern.compile("\\bvec3\\s+modelOffset\\s*;"), Pattern.compile("\\bvec4\\s+iris_color\\s*;")
    };
    private static int cachedProgram = -1, position, tint, near, offset, vao;

    /** Oculus already lowered the terrain input contract before it constructs IrisLodRenderProgram. */
    public static String[] inputs(String vertex, String tessControl, String tessEvaluation, String geometry, String fragment) {
        // Multi-stage pipelines have their own varying interfaces.
        if (DhVersion.selected() != DhVersion.LEGACY || vertex == null || fragment == null || tessControl != null || tessEvaluation != null || geometry != null)
            return new String[]{vertex, fragment};
        var vs = MAIN.matcher(vertex);
        var fs = MAIN.matcher(fragment);
        var init = INITIALIZE.matcher(vertex);
        if (!vs.find() || !fs.find() || !init.find(vs.end()) || vertex.contains("srRoad") || fragment.contains("srRoad"))
            return new String[]{vertex, fragment};
        for (var input : INPUTS) if (!input.matcher(vertex).find()) return new String[]{vertex, fragment};
        cachedProgram = -1; // A pack reload can reuse an OpenGL program name with new locations.
        String attributes = """
                in vec3 srRoadPosition;
                uniform vec3 srRoadOffset;
                uniform float srRoadRange;
                out vec3 srRoadEye;
                """;
        String decode = """
                if (srRoadRange > 0.0) {
                    vec3 eye = srRoadPosition + srRoadOffset;
                    _vert_position = eye - modelOffset;
                    _vert_color = vec4(iris_color.rgb, 1.0);
                    int face = int(iris_color.a * 255.0 + 0.5);
                    _vert_normal = irisNormals[face < 6 ? face : 1];
                    _vert_tex_light_coord = vec2(0.03125, 0.96875);
                    dhMaterialId = 0;
                    srRoadEye = eye;
                } else {
                    _vert_init();
                    srRoadEye = vec3(0.0);
                }
                """;
        String clip = """
                if (srRoadRange > 0.0 && length(srRoadEye) < srRoadRange - 1.0) discard;
                """;
        return new String[]{
                vertex.substring(0, vs.start()) + attributes + vertex.substring(vs.start(), init.start())
                        + decode + vertex.substring(init.end()),
                fragment.substring(0, fs.start()) + "in vec3 srRoadEye;\nuniform float srRoadRange;\n"
                        + fragment.substring(fs.start(), fs.end()) + "\n" + clip + fragment.substring(fs.end())
        };
    }

    static boolean begin(int program, float nearRadius) {
        if (program != cachedProgram) {
            cachedProgram = program;
            near = program == 0 ? -1 : glGetUniformLocation(program, "srRoadRange");
            if (near >= 0) {
                offset = glGetUniformLocation(program, "srRoadOffset");
                position = glGetAttribLocation(program, "srRoadPosition");
                tint = glGetAttribLocation(program, "iris_color");
                if (offset < 0 || position < 0 || tint < 0) near = -1;
                if (near >= 0 && RoadMapSampling.MEASURE)
                    com.mojang.logging.LogUtils.getLogger().info("SR pack terrain program {} uses framebuffer {}, draw buffers {} {} {}",
                            program, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING), glGetInteger(GL_DRAW_BUFFER0),
                            glGetInteger(GL_DRAW_BUFFER1), glGetInteger(GL_DRAW_BUFFER2));
            }
        }
        if (near < 0) return false;
        if (vao == 0) vao = glGenVertexArrays();
        glUniform1f(near, nearRadius + 1.0f);
        return true;
    }

    static void draw(int vbo, int vertices, float x, float y, float z) {
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glEnableVertexAttribArray(position);
        glVertexAttribPointer(position, 3, GL_FLOAT, false, 16, 0L);
        glEnableVertexAttribArray(tint);
        glVertexAttribPointer(tint, 4, GL_UNSIGNED_BYTE, true, 16, 12L);
        glUniform3f(offset, x, y, z);
        glDrawArrays(GL_TRIANGLES, 0, vertices);
        RoadMapSampling.count("lodPackDraws");
    }

    static void end() { glUniform1f(near, 0.0f); }
    static void reset() {
        if (vao != 0) glDeleteVertexArrays(vao);
        vao = 0;
        cachedProgram = -1;
    }

    private OculusFarRoads() {}
}
