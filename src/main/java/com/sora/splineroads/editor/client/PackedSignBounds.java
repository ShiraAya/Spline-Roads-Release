package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteOrder;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;

/** Measure the same position-first glyph quads that vanilla and accelerated
 * font renderers emit. The mesh and its backing memory live only for this call. */
final class PackedSignBounds {
    private PackedSignBounds() {}

    static SignTextLayout.Bounds measure(Font font, FormattedCharSequence glyphs) {
        var bounds = new SignTextLayout.Bounds();
        var format = DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP;
        try (var storage = new ByteBufferBuilder(4096)) {
            var sink = new BufferBuilder(storage, VertexFormat.Mode.QUADS, format);
            font.drawInBatch(glyphs, 0, 0, -1, false, new Matrix4f(), type -> sink, Font.DisplayMode.NORMAL, 0, 0);
            try (var mesh = sink.build()) {
                if (mesh != null) {
                    var vertices = mesh.vertexBuffer().order(ByteOrder.nativeOrder());
                    int stride = format.getVertexSize();
                    for (int i = 0; i < mesh.drawState().vertexCount(); i++) {
                        int offset = i * stride;
                        bounds.addVertex(vertices.getFloat(offset), vertices.getFloat(offset + Float.BYTES), 0);
                    }
                }
            }
        }
        return bounds;
    }
}
