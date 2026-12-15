package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL33C.*;

/** One immutable buffer per received revision, in local coordinates to retain sub-block precision. */
final class Dh34Mesh {
    final double x, y, z;
    private int vao, vbo, vertices;

    Dh34Mesh(CartographicMesh mesh) {
        x = mesh.minX; y = mesh.minY; z = mesh.minZ;
        for (var f : mesh.faces) {
            if (visible(f)) vertices += f.triangle().thickness() >= .05 ? 24 : 3;
        }
        if (vertices == 0) return;
        var bytes = MemoryUtil.memAlloc(Math.multiplyExact(vertices, 16));
        try {
            for (var f : mesh.faces) {
                if (!visible(f)) continue;
                var d = f.triangle();
                var a = d.a(); var b = d.b(); var c = d.c();
                double top = switch (f.material()) {case ASPHALT, PAVING -> .055; default -> .018;};
                int color = f.color();
                vertex(bytes, a, top, color, 1); vertex(bytes, b, top, color, 1); vertex(bytes, c, top, color, 1);
                if (d.thickness() < .05) continue;
                double bottom = top - d.thickness();
                vertex(bytes, c, bottom, color, .66); vertex(bytes, b, bottom, color, .66); vertex(bytes, a, bottom, color, .66);
                side(bytes, a, b, top, bottom, color);
                side(bytes, b, c, top, bottom, color);
                side(bytes, c, a, top, bottom, color);
            }
            bytes.flip();
            vao = glGenVertexArrays(); vbo = glGenBuffers();
            glBindVertexArray(vao); glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, bytes, GL_STATIC_DRAW);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 16, 0L);
            glVertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 16, 12L);
            glEnableVertexAttribArray(0); glEnableVertexAttribArray(1);
        } catch (RuntimeException ex) {
            close(); throw ex;
        } finally {
            MemoryUtil.memFree(bytes);
        }
    }

    private static boolean visible(CartographicMesh.Face f) { return f.color() != 0 && !f.groundMarking(); }

    private void side(ByteBuffer out, Point3 a, Point3 b, double top, double bottom, int color) {
        double shade = Math.abs(b.x()-a.x()) > Math.abs(b.z()-a.z()) ? .80 : .88;
        vertex(out, a, top, color, shade); vertex(out, b, top, color, shade); vertex(out, b, bottom, color, shade);
        vertex(out, a, top, color, shade); vertex(out, b, bottom, color, shade); vertex(out, a, bottom, color, shade);
    }

    private void vertex(ByteBuffer out, Point3 p, double lift, int color, double shade) {
        out.putFloat((float)(p.x()-x)).putFloat((float)(p.y()-y+lift)).putFloat((float)(p.z()-z));
        out.put((byte)((color>>16 & 255)*shade)).put((byte)((color>>8 & 255)*shade)).put((byte)((color & 255)*shade)).put((byte)255);
    }

    void draw() {
        if (vertices == 0) return;
        glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES, 0, vertices);
        RoadMapSampling.count("dh34RoadDraws");
    }

    void close() {
        if (vbo != 0) glDeleteBuffers(vbo);
        if (vao != 0) glDeleteVertexArrays(vao);
    }
}
