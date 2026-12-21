package com.sora.splineroads.editor;

import java.io.*;
import java.util.Arrays;
import java.util.function.Consumer;
import net.minecraft.nbt.*;

/** Large editor previews cross the NeoForge payload channel in bounded, ordered packets. */
public final class PreviewTransfer {
    private static final int PART = 240 * 1024;
    private static final int MAX = 32 * 1024 * 1024;
    private byte[] data;
    private int received;

    static void send(CompoundTag reply, Consumer<CompoundTag> deliver) {
        boolean catalog="customCatalog".equals(reply.getString("Action"));
        if (!(catalog || reply.contains("ZoneLots") || reply.contains("LanePreviewRoads") || reply.contains("PreviewSegments"))) {
            deliver.accept(reply);
            return;
        }
        int estimate = reply.sizeInBytes();
        if (estimate < PART) {
            deliver.accept(reply);
            return;
        }
        var request = reply.getLong("Request");
        var dimension = reply.getString("Dimension");
        if (estimate > MAX) {
            var error = envelope(request, dimension);
            error.putBoolean("Error", true);
            if(catalog)error.putString("Action","customCatalog");
            if (reply.getBoolean("DraftJobReply")) error.putBoolean("DraftJobReply", true);
            error.putString("Text", catalog?"建筑库过大，请联系管理员":"道路预览过大，请缩小本次编辑范围");
            deliver.accept(error);
            return;
        }
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(reply, out);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        var payload = bytes.toByteArray();
        for (int offset = 0; offset < payload.length; offset += PART) {
            var part = envelope(request, dimension);
            if(catalog)part.putString("Action","customCatalog");
            part.putInt("Offset", offset);
            part.putInt("Length", payload.length);
            part.putByteArray("PreviewPart", Arrays.copyOfRange(payload, offset, Math.min(offset + PART, payload.length)));
            deliver.accept(part);
        }
    }

    private static CompoundTag envelope(long request, String dimension) {
        var packet = new CompoundTag();
        packet.putString("Action", "status");
        packet.putLong("Request", request);
        packet.putString("Dimension", dimension);
        return packet;
    }

    public void reset() {
        data = null;
        received = 0;
    }

    /** The enclosing screen already filters by world and by the active request. */
    public CompoundTag receive(CompoundTag part) {
        int total = part.getInt("Length"), offset = part.getInt("Offset");
        var bytes = part.getByteArray("PreviewPart");
        if (total <= 0 || total > MAX || offset < 0 || offset > total || bytes.length == 0
                || bytes.length > PART || bytes.length > total - offset) throw invalid();
        if (offset == 0) {
            data = new byte[total];
            received = 0;
        }
        if (data == null || data.length != total || received != offset) throw invalid();
        System.arraycopy(bytes, 0, data, offset, bytes.length);
        received += bytes.length;
        if (received < total) return null;
        try (var input = new DataInputStream(new ByteArrayInputStream(data))) {
            var result = NbtIo.read(input, NbtAccounter.create(MAX));
            if (input.available() != 0 || !("customCatalog".equals(part.getString("Action"))?"customCatalog":"status").equals(result.getString("Action")) || result.contains("PreviewPart")
                    || !result.getString("Dimension").equals(part.getString("Dimension"))
                    || result.getLong("Request") != part.getLong("Request")) throw invalid();
            return result;
        } catch (IOException | RuntimeException ex) {
            throw invalid();
        } finally {
            reset();
        }
    }

    private IllegalArgumentException invalid() {
        reset();
        return new IllegalArgumentException("未收到完整的道路预览，请重新选择方向");
    }
}
