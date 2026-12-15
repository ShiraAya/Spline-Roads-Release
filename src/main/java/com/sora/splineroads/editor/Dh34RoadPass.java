package com.sora.splineroads.editor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import static org.lwjgl.opengl.GL33C.*;

/** SR owns the geometry, program and buffer lifetimes. DH owns the world projection and target. */
final class Dh34RoadPass {
    private static final Map<UUID, Dh34Mesh> meshes = new HashMap<>();
    private static ClientLevel drawn, previous;
    private static int program, transform, offset, nearRadius, brightness, curvature, jitter;
    private static final String VERTEX = """
            #version 150
            in vec3 position;
            in vec4 tint;
            uniform mat4 transform;
            uniform vec3 offset;
            uniform vec2 curvature;
            uniform vec2 jitter;
            out vec3 eye;
            out vec3 color;
            void main() {
                eye = position + offset;
                color = tint.rgb;
                vec3 projected = eye;
                if (curvature.x != 0.0) {
                    float radius = curvature.x + curvature.y + eye.y;
                    float phi = length(eye.xz) / radius;
                    if (abs(phi) > 0.000001) {
                        float halfSine = sin(phi * 0.5);
                        projected.y -= 2.0 * radius * halfSine * halfSine;
                        projected.xz *= sin(phi) / phi;
                    }
                }
                gl_Position = transform * vec4(projected, 1.0);
                gl_Position.xy += jitter * gl_Position.w;
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            in vec3 eye;
            in vec3 color;
            uniform float nearRadius;
            uniform float brightness;
            out vec4 result;
            void main() {
                if (dot(eye,eye) < nearRadius*nearRadius) discard;
                result = vec4(color * brightness, 1.0);
            }
            """;

    static void beginFrame() { previous = drawn; drawn = null; }
    static boolean usedThisFrame() { return drawn != null; }
    static boolean active() {
        var level = Minecraft.getInstance().level;
        return level != null && (drawn == level || previous == level);
    }
    static void changed(UUID id) {
        var old = meshes.remove(id);
        if (old != null) old.close();
    }
    static void reset() {
        meshes.values().forEach(Dh34Mesh::close); meshes.clear();
        if (program != 0) glDeleteProgram(program);
        program = 0; previous = drawn = null;
    }

    static void draw(float[] matrix, float near, float far, boolean reverseDepth, float earthRadius, float jitterX, float jitterY) {
        var mc = Minecraft.getInstance();
        drawn = mc.level;
        RoadMapSampling.count("dh34Passes");
        ClientRoadMaps.distantView((int)Math.ceil(far/16));
        var scene = RoadMapSampling.current;
        if (scene == null || scene.level != mc.level || scene.meshes.isEmpty()) return;
        var eye = mc.gameRenderer.getMainCamera().getPosition();
        var frustum = new FrustumIntersection(new Matrix4f().set(matrix).transpose().translateLocal(jitterX, jitterY, 0));
        int oldProgram = glGetInteger(GL_CURRENT_PROGRAM), oldVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int oldBuffer = glGetInteger(GL_ARRAY_BUFFER_BINDING), oldFunc = glGetInteger(GL_DEPTH_FUNC);
        boolean cull = glIsEnabled(GL_CULL_FACE), blend = glIsEnabledi(GL_BLEND, 0), depth = glIsEnabled(GL_DEPTH_TEST);
        boolean write = glGetBoolean(GL_DEPTH_WRITEMASK);
        try {
            if (program == 0) createProgram();
            glUseProgram(program);
            glDisable(GL_CULL_FACE); glDisablei(GL_BLEND, 0); glEnable(GL_DEPTH_TEST);
            glDepthMask(true); glDepthFunc(reverseDepth ? GL_GEQUAL : GL_LEQUAL);
            glUniform2f(jitter, jitterX, jitterY);
            glUniformMatrix4fv(transform, true, matrix);
            glUniform1f(nearRadius, Math.max(0, near));
            glUniform2f(curvature, earthRadius, (float)eye.y);
            glUniform1f(brightness, 1 - .035f * mc.level.getSkyDarken());
            int uploads = 0;
            for (var entry : scene.meshes.entrySet()) {
                var m = entry.getValue();
                if (m.faces.isEmpty() || earthRadius == 0 && !frustum.testAab((float)(m.minX-eye.x), (float)(m.minY-eye.y), (float)(m.minZ-eye.z),
                        (float)(m.maxX-eye.x), (float)(m.maxY-eye.y+.055), (float)(m.maxZ-eye.z))) continue;
                var buffer = meshes.get(entry.getKey());
                if (buffer == null) {
                    if (uploads >= 2) continue;
                    buffer = new Dh34Mesh(m); meshes.put(entry.getKey(), buffer); uploads++;
                }
                glUniform3f(offset, (float)(buffer.x-eye.x), (float)(buffer.y-eye.y), (float)(buffer.z-eye.z));
                buffer.draw();
            }
        } finally {
            glDepthMask(write); glDepthFunc(oldFunc);
            if (cull) glEnable(GL_CULL_FACE);
            if (blend) glEnablei(GL_BLEND, 0);
            if (!depth) glDisable(GL_DEPTH_TEST);
            glBindVertexArray(oldVao); glBindBuffer(GL_ARRAY_BUFFER, oldBuffer); glUseProgram(oldProgram);
        }
    }

    private static int compile(int type, String source) {
        int id = glCreateShader(type);
        glShaderSource(id, source); glCompileShader(id);
        if (glGetShaderi(id, GL_COMPILE_STATUS) != GL_FALSE) return id;
        String error = glGetShaderInfoLog(id); glDeleteShader(id);
        throw new IllegalStateException(error);
    }

    private static void createProgram() {
        int id = glCreateProgram(), vs = 0, fs = 0;
        try {
            vs = compile(GL_VERTEX_SHADER, VERTEX); fs = compile(GL_FRAGMENT_SHADER, FRAGMENT);
            glAttachShader(id, vs); glAttachShader(id, fs);
            glBindAttribLocation(id, 0, "position"); glBindAttribLocation(id, 1, "tint");
            glBindFragDataLocation(id, 0, "result"); glLinkProgram(id);
            if (glGetProgrami(id, GL_LINK_STATUS) == GL_FALSE) throw new IllegalStateException(glGetProgramInfoLog(id));
            transform = glGetUniformLocation(id, "transform"); offset = glGetUniformLocation(id, "offset");
            nearRadius = glGetUniformLocation(id, "nearRadius"); brightness = glGetUniformLocation(id, "brightness");
            curvature = glGetUniformLocation(id, "curvature");
            jitter = glGetUniformLocation(id, "jitter");
            program = id;
        } finally {
            if (vs != 0) glDeleteShader(vs);
            if (fs != 0) glDeleteShader(fs);
            if (program == 0) glDeleteProgram(id);
        }
    }
}
