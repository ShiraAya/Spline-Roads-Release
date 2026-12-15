package com.sora.splineroads.editor;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/** Stream one standard gzip member while the server serializes the next part of a checkpoint. */
final class CheckpointCompression extends OutputStream {
    private static final int BLOCK_SIZE = 256 * 1024;
    private static final int WINDOW_SIZE = 32 * 1024;
    private static final int MAX_PENDING = 2;
    private static final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_PENDING), task -> {
                Thread worker = new Thread(task, "SplineRoads-checkpoint-compression");
                worker.setDaemon(true);
                return worker;
            }, new ThreadPoolExecutor.CallerRunsPolicy());
    static { workers.allowCoreThreadTimeOut(true); }

    private final OutputStream destination;
    private final CRC32 checksum = new CRC32();
    private final ArrayDeque<Future<byte[]>> pending = new ArrayDeque<>();
    private byte[] block = new byte[BLOCK_SIZE];
    private byte[] dictionary;
    private int used;
    private long length;

    private CheckpointCompression(OutputStream destination) { this.destination = destination; }

    static void write(CompoundTag root, Path path) throws IOException {
        if (Runtime.getRuntime().availableProcessors() < 3) {
            NbtIo.writeCompressed(root, path.toFile());
            return;
        }
        try (var output = new BufferedOutputStream(Files.newOutputStream(path), 64 * 1024)) {
            write(root, output);
        }
    }

    static void write(CompoundTag root, OutputStream output) throws IOException {
        var encoder = new CheckpointCompression(output);
        try {
            NbtIo.write(root, new DataOutputStream(encoder));
            encoder.finish();
        } finally {
            for (var part : encoder.pending) part.cancel(false);
        }
    }

    @Override public void write(int value) throws IOException {
        if (used == block.length) submit(false);
        block[used++] = (byte)value;
    }

    @Override public void write(byte[] bytes, int from, int count) throws IOException {
        while (count > 0) {
            if (used == block.length) submit(false);
            int n = Math.min(count, block.length - used);
            System.arraycopy(bytes, from, block, used, n);
            used += n;
            from += n;
            count -= n;
        }
    }

    private void submit(boolean last) throws IOException {
        if (dictionary == null) {
            destination.write(new byte[]{31, (byte)139, 8, 0, 0, 0, 0, 0, 0, (byte)255});
        }
        if (pending.size() == MAX_PENDING) writeOldest();
        byte[] input = block, history = dictionary;
        int count = used;
        checksum.update(input, 0, count);
        length += count;
        pending.addLast(workers.submit(() -> compress(input, count, history, last)));
        if (!last) {
            dictionary = Arrays.copyOfRange(input, count - WINDOW_SIZE, count);
            block = new byte[BLOCK_SIZE];
            used = 0;
        }
    }

    private static byte[] compress(byte[] input, int count, byte[] history, boolean last) {
        var deflater = new Deflater(Deflater.BEST_SPEED, true);
        try {
            if (history != null) deflater.setDictionary(history);
            deflater.setInput(input, 0, count);
            if (last) deflater.finish();
            var encoded = new ByteArrayOutputStream(16 * 1024);
            byte[] buffer = new byte[32 * 1024];
            while (true) {
                // Nonfinal blocks end on a byte boundary. The next worker uses the last 32 KiB
                // of uncompressed input as its sliding window, just like a single zlib stream.
                int n = last ? deflater.deflate(buffer)
                        : deflater.deflate(buffer, 0, buffer.length, Deflater.SYNC_FLUSH);
                encoded.write(buffer, 0, n);
                if (last ? deflater.finished() : deflater.needsInput() && n < buffer.length) break;
            }
            return encoded.toByteArray();
        } finally { deflater.end(); }
    }

    private void writeOldest() throws IOException {
        try { destination.write(pending.removeFirst().get()); }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while compressing road checkpoint", ex);
        } catch (ExecutionException ex) { throw new IOException("Could not compress road checkpoint", ex.getCause()); }
    }

    private static final class SmallCheckpointGzip extends GZIPOutputStream {
        SmallCheckpointGzip(OutputStream destination) throws IOException {
            super(destination, 8192);
            def.setLevel(Deflater.BEST_SPEED);
        }
    }

    private void finish() throws IOException {
        if (dictionary == null) {
            try (var gzip = new SmallCheckpointGzip(destination)) { gzip.write(block, 0, used); }
            return;
        }
        submit(true);
        while (!pending.isEmpty()) writeOldest();
        writeLittleEndian(checksum.getValue());
        writeLittleEndian(length);
    }

    private void writeLittleEndian(long value) throws IOException {
        for (int shift = 0; shift < 32; shift += 8) destination.write((int)(value >>> shift) & 255);
    }
}
