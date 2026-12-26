package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** Optional client adapter. The writer owns the native storage only for the
 * duration of push. Read the position immediately and never keep its address. */
final class PackedSignBounds extends SignTextLayout.Bounds implements VertexBufferWriter {
    static SignTextLayout.Bounds create() { return new PackedSignBounds(); }

    // Sodium 0.6 and 0.8 use different names for the same data contract.
    public void push(MemoryStack stack, long vertices, int count, VertexFormat format) {
        sodium$push(stack, vertices, count, format);
    }
    @Override public void sodium$push(MemoryStack stack, long vertices, int count, VertexFormat format) {
        if (count == 0) return;
        var position = VertexFormatElement.POSITION;
        if (count < 0 || vertices == MemoryUtil.NULL || !format.contains(position))
            throw new IllegalArgumentException("缺少路牌文字顶点坐标");
        int step = format.getVertexSize();
        int offset = format.getOffset(position);
        if (offset < 0 || step < 3 * Float.BYTES || offset > step - 3 * Float.BYTES)
            throw new IllegalArgumentException("路牌文字顶点坐标格式无效");
        long address = vertices + offset;
        for (int i = 0; i < count; i++, address += step) {
            addVertex(MemoryUtil.memGetFloat(address), MemoryUtil.memGetFloat(address + Float.BYTES), 0);
        }
    }
}
