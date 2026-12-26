package com.sora.splineroads.editor.client;

import net.caffeinemc.mods.sodium.api.vertex.attributes.CommonVertexAttribute;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatDescription;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** Optional client adapter. The writer owns the native storage only for the
 * duration of push. Read the position immediately and never keep its address. */
final class PackedSignBounds extends SignTextLayout.Bounds implements VertexBufferWriter {
    // Keep the call site and its descriptor free of optional API types.
    // This Embeddium release explicitly falls back to vanilla vertices
    // when tryOf has no writer. Its native glyph scratch buffer and the
    // subsequent unpack are unnecessary for a measurement-only consumer.
    // Other builds keep the full writer contract (Rubidium requires it).
    private static final boolean SCALAR_GLYPHS = scalarGlyphs();
    private static boolean scalarGlyphs() {
        var mods = net.minecraftforge.fml.ModList.get();
        var embeddium = mods == null ? null : mods.getModContainerById("embeddium").orElse(null);
        return embeddium != null && "0.3.31+mc1.20.1".equals(embeddium.getModInfo().getVersion().toString());
    }
    static SignTextLayout.Bounds create() {
        return SCALAR_GLYPHS ? new SignTextLayout.Bounds() : new PackedSignBounds();
    }

    @Override public boolean isFullWriter() { return true; }

    @Override public void push(MemoryStack stack, long vertices, int count, VertexFormatDescription format) {
        if (count == 0) return;
        var position = CommonVertexAttribute.POSITION;
        if (count < 0 || vertices == MemoryUtil.NULL || !format.containsElement(position))
            throw new IllegalArgumentException("缺少路牌文字顶点坐标");
        int step = format.stride();
        int offset = format.getElementOffset(position);
        if (offset < 0 || step < 3 * Float.BYTES || offset > step - 3 * Float.BYTES)
            throw new IllegalArgumentException("路牌文字顶点坐标格式无效");
        long address = vertices + offset;
        for (int i = 0; i < count; i++, address += step) {
            vertex(MemoryUtil.memGetFloat(address), MemoryUtil.memGetFloat(address + Float.BYTES), 0);
        }
    }
}
