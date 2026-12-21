package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.Long2LongMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.LongToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.phys.Vec3;

final class PavementLighting {
   private static final long[] positions = new long[256];
   private static final int[] lights = new int[256];
   private static final Long2LongOpenHashMap previewChunks = new Long2LongOpenHashMap();
   private static final Long2IntOpenHashMap previewUsers = new Long2IntOpenHashMap();
   private static final Long2LongOpenHashMap worldChunks = new Long2LongOpenHashMap();
   private static final Long2IntOpenHashMap worldUsers = new Long2IntOpenHashMap();
   private static long previewRevision;
   private static long worldRevision;
   private static double shiftX;
   private static double shiftY;
   private static double shiftZ;
   private static PavementLighting.Samples recording;
   private static long lastSkyChunk = Long.MIN_VALUE;
   private static boolean openRoadChunk;

   static void capture(PavementLighting.Samples samples) {
      recording = samples;
      shiftX = shiftY = shiftZ = 0.0;
      beginFrame();
   }

   static void preview(PavementLighting.Samples samples, Vec3 shift) {
      capture(samples);
      shiftX = shift.x;
      shiftY = shift.y;
      shiftZ = shift.z;
   }

   static void previewChunkChanged(int x, int z) {
      long key = ChunkPos.asLong(x, z);
      if (previewChunks.containsKey(key)) {
         previewChunks.put(key, ++previewRevision);
      }
   }

   static void worldChunkChanged(int x, int z) {
      long key = ChunkPos.asLong(x, z);
      if (worldChunks.containsKey(key)) {
         worldChunks.put(key, ++worldRevision);
      }
   }

   static void clearPreviews() {
      previewChunks.clear();
      previewUsers.clear();
      previewRevision++;
   }

   static void beginFrame() {
      lastSkyChunk = Long.MIN_VALUE;
      Arrays.fill(lights, -1);
   }

   static int sample(ClientLevel level, double x, double y, double z) {
      long key = position(x, y, z, shiftX, shiftY, shiftZ);
      int bx = BlockPos.getX(key);
      int by = BlockPos.getY(key);
      int bz = BlockPos.getZ(key);
      int slot = (bz & 15) << 4 | bx & 15;
      if (lights[slot] >= 0 && positions[slot] == key) {
         return lights[slot];
      } else {
         int light = read(level, new BlockPos(bx, by, bz), recording != null && recording.preview);
         if (recording != null) {
            recording.record(key, light);
         }

         positions[slot] = key;
         lights[slot] = light;
         return light;
      }
   }

   static int sample(double x, double y, double z) {
      return RoadMesh.backgroundDrawing() ? 0 : sample(Minecraft.getInstance().level, x, y, z);
   }

   static int readWorld(ClientLevel level, long position) {
      return read(level, BlockPos.of(position), false);
   }

   static int readWorld(ClientLevel level, MutableBlockPos cursor, long position) {
      return read(level, cursor.set(position), false);
   }

   static long position(double x, double y, double z, double dx, double dy, double dz) {
      return BlockPos.asLong(Mth.floor(x + dx), Mth.floor(y + dy), Mth.floor(z + dz));
   }

   static boolean relightSlot(int index, int cursor, int count) {
      return count <= 2 || Math.floorMod(index - cursor, count) < 2;
   }

   static int previewValue(int packed, boolean skyDimension, boolean loaded, boolean openSky) {
      return !skyDimension || LightTexture.sky(packed) != 0 || loaded && !openSky ? packed : LightTexture.pack(LightTexture.block(packed), 15);
   }

   private static int read(ClientLevel level, BlockPos pos, boolean preview) {
      int packed = LevelRenderer.getLightColor(level, pos);
      if (LightTexture.sky(packed) == 0 && level.dimensionType().hasSkyLight()) {
         if (!preview) {
            if (level.getLightEngine().lightOnInSection(SectionPos.of(pos))) {
               return packed;
            }

            long key = ChunkPos.asLong(pos);
            if (key != lastSkyChunk) {
               openRoadChunk = ContinuousCollision.openRoadChunk(level, key);
               lastSkyChunk = key;
            }

            if (!openRoadChunk) {
               return packed;
            }
         }

         LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
         boolean exposed = chunk != null && pos.getY() > chunk.getHeight(Types.MOTION_BLOCKING, pos.getX() & 15, pos.getZ() & 15);
         return previewValue(packed, true, chunk != null, exposed);
      } else {
         return packed;
      }
   }

   private PavementLighting() {
   }

   static final class Samples {
      private final Long2ObjectOpenHashMap<Long2IntOpenHashMap> values = new Long2ObjectOpenHashMap();
      private final Long2LongOpenHashMap chunks = new Long2LongOpenHashMap();
      private int size;
      private long refreshingChunk;
      private long refreshingRevision;
      private ObjectIterator<it.unimi.dsi.fastutil.longs.Long2IntMap.Entry> refreshing;
      private final ArrayDeque<Long> refreshQueue = new ArrayDeque<>();
      final boolean preview;

      Samples() {
         this(false);
      }

      Samples(boolean preview) {
         this.preview = preview;
      }

      private Long2LongOpenHashMap revisions() {
         return this.preview ? PavementLighting.previewChunks : PavementLighting.worldChunks;
      }

      private Long2IntOpenHashMap users() {
         return this.preview ? PavementLighting.previewUsers : PavementLighting.worldUsers;
      }

      private static long chunk(long position) {
         return ChunkPos.asLong(BlockPos.getX(position) >> 4, BlockPos.getZ(position) >> 4);
      }

      void record(long position, int light) {
         long key = chunk(position);
         Long2IntOpenHashMap local = (Long2IntOpenHashMap)this.values.get(key);
         if (local == null) {
            local = new Long2IntOpenHashMap();
            this.values.put(key, local);
         }

         if (!local.containsKey(position)) {
            if (this.refreshing != null && this.refreshingChunk == key) {
               this.refreshing = null;
               this.refreshQueue.addLast(key);
            }

            this.size++;
         }

         local.put(position, light);
         if (!this.chunks.containsKey(key)) {
            this.users().addTo(key, 1);
            Long2LongOpenHashMap revisions = this.revisions();
            if (!revisions.containsKey(key)) {
               revisions.put(key, this.preview ? PavementLighting.previewRevision : PavementLighting.worldRevision);
            }

            this.chunks.put(key, revisions.get(key));
         }
      }

      int size() {
         return this.size;
      }

      int known(long position) {
         Long2IntOpenHashMap local = (Long2IntOpenHashMap)this.values.get(chunk(position));
         return local == null ? -1 : local.getOrDefault(position, -1);
      }

      boolean contains(long position) {
         Long2IntOpenHashMap local = (Long2IntOpenHashMap)this.values.get(chunk(position));
         return local != null && local.containsKey(position);
      }

      int value(long position) {
         Long2IntOpenHashMap local = (Long2IntOpenHashMap)this.values.get(chunk(position));
         return local == null ? 0 : local.get(position);
      }

      void close() {
         this.refreshing = null;
         this.refreshQueue.clear();
         Long2IntOpenHashMap users = this.users();
         Long2LongOpenHashMap revisions = this.revisions();
         LongIterator it = this.chunks.keySet().iterator();

         while (it.hasNext()) {
            long key = it.nextLong();
            int remaining = users.get(key) - 1;
            if (remaining <= 0) {
               users.remove(key);
               revisions.remove(key);
            } else {
               users.put(key, remaining);
            }
         }

         this.chunks.clear();
         this.values.clear();
         this.size = 0;
      }

      boolean dirty() {
         Long2LongOpenHashMap revisions = this.revisions();
         ObjectIterator<Entry> it = this.chunks.long2LongEntrySet().fastIterator();

         while (it.hasNext()) {
            Entry e = (Entry)it.next();
            if (e.getLongValue() != revisions.get(e.getLongKey())) {
               return true;
            }
         }

         return false;
      }

      boolean unchanged(ClientLevel level) {
         MutableBlockPos pos = new MutableBlockPos();
         return this.unchangedChangedChunks(key -> {
            pos.set(key);
            return PavementLighting.read(level, pos, this.preview);
         });
      }

      boolean unchangedChangedChunks(LongToIntFunction readLight) {
         Long2LongOpenHashMap revisions = this.revisions();
         ObjectIterator<Entry> pending = this.chunks.long2LongEntrySet().fastIterator();

         while (pending.hasNext()) {
            Entry observed = (Entry)pending.next();
            long key = observed.getLongKey();
            if (observed.getLongValue() != revisions.get(key)) {
               ObjectIterator<it.unimi.dsi.fastutil.longs.Long2IntMap.Entry> it = ((Long2IntOpenHashMap)this.values.get(key)).long2IntEntrySet().fastIterator();

               while (it.hasNext()) {
                  it.unimi.dsi.fastutil.longs.Long2IntMap.Entry entry = (it.unimi.dsi.fastutil.longs.Long2IntMap.Entry)it.next();
                  if (readLight.applyAsInt(entry.getLongKey()) != entry.getIntValue()) {
                     return false;
                  }
               }

               observed.setValue(revisions.get(key));
            }
         }

         return true;
      }

      Map<Long, Integer> refresh(ClientLevel level) {
         MutableBlockPos pos = new MutableBlockPos();
         return this.refreshChangedChunks(key -> {
            pos.set(key);
            return PavementLighting.read(level, pos, this.preview);
         });
      }

      PavementLighting.Samples.Refresh refresh(ClientLevel level, long deadline, int maximumReads) {
         MutableBlockPos pos = new MutableBlockPos();
         return this.refreshBounded(key -> {
            pos.set(key);
            return PavementLighting.read(level, pos, this.preview);
         }, deadline, maximumReads, System::nanoTime);
      }

      PavementLighting.Samples.Refresh refreshBounded(LongToIntFunction readLight, long deadline, int maximumReads, LongSupplier clock) {
         LinkedHashMap<Long, Integer> changed = new LinkedHashMap<>();
         int reads = 0;

         while (reads < maximumReads && (reads == 0 || clock.getAsLong() < deadline)) {
            if (this.refreshing == null) {
               Long2LongOpenHashMap revisions = this.revisions();
               if (this.refreshQueue.isEmpty()) {
                  ObjectIterator<Entry> pending = this.chunks.long2LongEntrySet().fastIterator();

                  while (pending.hasNext()) {
                     Entry entry = (Entry)pending.next();
                     long key = entry.getLongKey();
                     if (entry.getLongValue() != revisions.get(key)) {
                        this.refreshQueue.addLast(key);
                     }
                  }
               }

               if (this.refreshQueue.isEmpty()) {
                  return new PavementLighting.Samples.Refresh((Map<Long, Integer>)(changed.isEmpty() ? Map.of() : changed), true);
               }

               while (!this.refreshQueue.isEmpty()) {
                  long key = this.refreshQueue.removeFirst();
                  if (this.chunks.get(key) != revisions.get(key)) {
                     this.refreshingChunk = key;
                     this.refreshingRevision = revisions.get(key);
                     this.refreshing = ((Long2IntOpenHashMap)this.values.get(key)).long2IntEntrySet().fastIterator();
                     break;
                  }
               }

               if (this.refreshing == null) {
                  continue;
               }
            }

            while (this.refreshing.hasNext() && reads < maximumReads && (reads == 0 || clock.getAsLong() < deadline)) {
               it.unimi.dsi.fastutil.longs.Long2IntMap.Entry entry = (it.unimi.dsi.fastutil.longs.Long2IntMap.Entry)this.refreshing.next();
               int light = readLight.applyAsInt(entry.getLongKey());
               reads++;
               if (light != entry.getIntValue()) {
                  entry.setValue(light);
                  changed.put(entry.getLongKey(), light);
               }
            }

            if (!this.refreshing.hasNext()) {
               this.chunks.put(this.refreshingChunk, this.refreshingRevision);
               this.refreshing = null;
            }
         }

         return new PavementLighting.Samples.Refresh((Map<Long, Integer>)(changed.isEmpty() ? Map.of() : changed), this.refreshing == null && !this.dirty());
      }

      Map<Long, Integer> resample(ClientLevel level) {
         MutableBlockPos pos = new MutableBlockPos();
         return this.refreshChunks(key -> PavementLighting.read(level, pos.set(key), this.preview), true);
      }

      Map<Long, Integer> refreshChangedChunks(LongToIntFunction readLight) {
         return this.refreshChunks(readLight, false);
      }

      private Map<Long, Integer> refreshChunks(LongToIntFunction readLight, boolean all) {
         LinkedHashMap<Long, Integer> changed = new LinkedHashMap<>();
         Long2LongOpenHashMap revisions = this.revisions();
         ObjectIterator<Entry> pending = this.chunks.long2LongEntrySet().fastIterator();

         while (pending.hasNext()) {
            Entry observed = (Entry)pending.next();
            long key = observed.getLongKey();
            if (all || observed.getLongValue() != revisions.get(key)) {
               ObjectIterator<it.unimi.dsi.fastutil.longs.Long2IntMap.Entry> it = ((Long2IntOpenHashMap)this.values.get(key)).long2IntEntrySet().fastIterator();

               while (it.hasNext()) {
                  it.unimi.dsi.fastutil.longs.Long2IntMap.Entry entry = (it.unimi.dsi.fastutil.longs.Long2IntMap.Entry)it.next();
                  int light = readLight.applyAsInt(entry.getLongKey());
                  if (light != entry.getIntValue()) {
                     entry.setValue(light);
                     changed.put(entry.getLongKey(), light);
                  }
               }

               observed.setValue(revisions.get(key));
            }
         }

         return (Map<Long, Integer>)(changed.isEmpty() ? Map.of() : changed);
      }

      boolean unchanged(LongToIntFunction readLight) {
         java.util.Iterator<?> revisions = this.values.values().iterator();

         while (revisions.hasNext()) {
            Long2IntOpenHashMap local = (Long2IntOpenHashMap)revisions.next();
            ObjectIterator<it.unimi.dsi.fastutil.longs.Long2IntMap.Entry> it = local.long2IntEntrySet().fastIterator();

            while (it.hasNext()) {
               it.unimi.dsi.fastutil.longs.Long2IntMap.Entry entry = (it.unimi.dsi.fastutil.longs.Long2IntMap.Entry)it.next();
               if (readLight.applyAsInt(entry.getLongKey()) != entry.getIntValue()) {
                  return false;
               }
            }
         }

         Long2LongOpenHashMap revisionsx = this.revisions();
         ObjectIterator<Entry> changed = this.chunks.long2LongEntrySet().fastIterator();

         while (changed.hasNext()) {
            Entry e = (Entry)changed.next();
            e.setValue(revisionsx.get(e.getLongKey()));
         }

         return true;
      }

      record Refresh(Map<Long, Integer> changed, boolean complete) {
      }
   }
}
