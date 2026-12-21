package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadGraph;
import java.io.ByteArrayOutputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.TickEvent.Phase;
import net.minecraftforge.event.TickEvent.PlayerTickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

@EventBusSubscriber(modid = "splineroads")
public final class RoadMapNetwork {
   private static final String HELLO = "roadMapHello";
   private static final String WANT = "roadMapWant";
   private static final int SLICE = 98304;
   private static final Map<UUID, RoadMapNetwork.View> views = new HashMap<>();
   private static final Map<ServerLevel, RoadMapNetwork.Manifest> manifests = new WeakHashMap<>();
   private static final Set<String> UNORDERED = Set.of(
      "StartTurns", "EndTurns", "StartFurniture", "EndFurniture", "Markings", "DividerRanges", "Mounts", "LeftLanes"
   );

   private static void canonical(DataOutput out, String key, Tag tag) throws IOException {
      out.writeByte(tag.getId());
      if (tag instanceof CompoundTag compound) {
         TreeSet<String> keys = new TreeSet<>(compound.getAllKeys());
         out.writeInt(keys.size());

         for (String name : keys) {
            out.writeUTF(name);
            canonical(out, name, compound.get(name));
         }
      } else if (tag instanceof ListTag list) {
         out.writeInt(list.size());
         if (UNORDERED.contains(key)) {
            ArrayList<byte[]> values = new ArrayList<>(list.size());

            for (Tag item : list) {
               ByteArrayOutputStream bytes = new ByteArrayOutputStream();
               canonical(new DataOutputStream(bytes), "", item);
               values.add(bytes.toByteArray());
            }

            values.sort(Arrays::compareUnsigned);

            for (byte[] bytes : values) {
               out.write(bytes);
            }
         } else {
            for (Tag item : list) {
               canonical(out, "", item);
            }
         }
      } else {
         tag.write(out);
      }
   }

   private static long fingerprint(GraphStorage store, UUID id) {
      SpatialRoads.Geometry g = store.spatial.get(id);
      RoadMapNetwork.Fingerprint cached = store.mapContent.get(id);
      if (cached != null && cached.source() == g) {
         return cached.value();
      } else {
         try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            try (DataOutputStream out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
               canonical(out, "", GraphStorage.writeSegment(g.segment()));
            }

            long var12 = ByteBuffer.wrap(digest.digest()).getLong();
            store.mapContent.put(id, new RoadMapNetwork.Fingerprint(g, var12));
            return var12;
         } catch (IOException var10) {
            throw new UncheckedIOException(var10);
         } catch (NoSuchAlgorithmException var11) {
            throw new IllegalStateException(var11);
         }
      }
   }

   static long geometryStamp(GraphStorage graph, UUID id) {
      TreeSet<UUID> neighbors = new TreeSet<>();

      for (long key : graph.spatial.get(id).chunks()) {
         neighbors.addAll(graph.spatial.in(key));
      }

      long hash = -3750763034362895579L;
      RoadGraph.Segment segment = graph.spatial.get(id).segment();
      if (segment.start().oneSide() || segment.end().oneSide()) {
         hash = mix(hash, 76224198169669L);
      }

      RoadGraph.Edge edge = segment.edge();
      if (!edge.crossings().isEmpty() && edge.rail().sources().isEmpty()) {
         hash = mix(hash, 1L);
      }

      for (UUID peer : neighbors) {
         hash = mix(hash, peer.getMostSignificantBits());
         hash = mix(hash, peer.getLeastSignificantBits());
         hash = mix(hash, graph.graph.versionOf(peer));
         hash = mix(hash, fingerprint(graph, peer));
      }

      return hash;
   }

   static long mix(long hash, long n) {
      return (hash ^ n) * 1099511628211L;
   }

   static boolean handle(ServerPlayer p, CompoundTag tag) {
      String action = tag.getString("Action");
      if (!"roadMapHello".equals(action)) {
         if (!"roadMapWant".equals(action)) {
            return false;
         } else {
            RoadMapNetwork.View view = views.get(p.getUUID());
            if (view != null && view.level == p.serverLevel()) {
               ListTag list = tag.getList("Roads", 11);

               for (int i = 0; i < Math.min(list.size(), 128); i++) {
                  int[] value = list.getIntArray(i);
                  if (value.length == 4) {
                     UUID id = UUIDUtil.uuidFromIntArray(value);
                     if (view.offered.containsKey(id)) {
                        view.wanted.add(id);
                     }
                  }
               }

               return true;
            } else {
               return true;
            }
         }
      } else {
         RoadMapNetwork.View v = views.get(p.getUUID());
         int radius = Math.max(16, Math.min(2048, tag.getInt("Radius")));
         if (v == null || v.level != p.serverLevel()) {
            views.put(p.getUUID(), new RoadMapNetwork.View(p.serverLevel(), radius));
         } else if (v.radius != radius) {
            v.radius = radius;
            v.revision = -1L;
         }

         return true;
      }
   }

   private static void manifest(ServerPlayer p, RoadMapNetwork.View view, GraphStorage store, RoadMapNetwork.Manifest cache) {
      ChunkPos pos = p.chunkPosition();
      ChunkPos old = view.center;
      if (view.revision != cache.revision || old == null || Math.max(Math.abs(old.x - pos.x), Math.abs(old.z - pos.z)) >= 4) {
         HashMap<UUID, Long> next = new HashMap<>();
         ArrayList<CompoundTag> delta = new ArrayList<>();

         for (Entry<UUID, Long> entry : cache.stamps.entrySet()) {
            SpatialRoads.Geometry g = store.spatial.get(entry.getKey());
            boolean inside = false;

            for (long key : g.chunks()) {
               if (Math.abs((int)key - pos.x) <= view.radius && Math.abs((int)(key >> 32) - pos.z) <= view.radius) {
                  inside = true;
                  break;
               }
            }

            if (inside) {
               next.put(entry.getKey(), entry.getValue());
               if (!entry.getValue().equals(view.offered.get(entry.getKey()))) {
                  CompoundTag t = new CompoundTag();
                  t.putUUID("Id", entry.getKey());
                  t.putLong("Stamp", entry.getValue());
                  delta.add(t);
               }
            }
         }

         for (UUID id : view.offered.keySet()) {
            if (!next.containsKey(id)) {
               CompoundTag t = new CompoundTag();
               t.putUUID("Id", id);
               delta.add(t);
            }
         }

         if (old == null || !delta.isEmpty()) {
            for (int start = 0; start < Math.max(1, delta.size()); start += 512) {
               CompoundTag msg = EditorNetwork.message("roadMapIndex");
               msg.putUUID("World", store.mapIdentity());
               ListTag list = new ListTag();
               list.addAll(delta.subList(start, Math.min(start + 512, delta.size())));
               msg.put("Roads", list);
               EditorNetwork.tell(p, msg);
            }
         }

         view.offered = next;
         view.wanted.retainAll(next.keySet());
         view.center = pos;
         view.revision = cache.revision;
      }
   }

   @SubscribeEvent
   public static void tick(PlayerTickEvent e) {
      if (e.phase == Phase.END && e.player instanceof ServerPlayer p) {
         RoadMapNetwork.View view = views.get(p.getUUID());
         if (view != null && view.level == p.serverLevel()) {
            GraphStorage store = GraphStorage.in(view.level);
            RoadMapNetwork.Manifest cache = manifests.computeIfAbsent(view.level, k -> new RoadMapNetwork.Manifest());
            if (p.tickCount % 20 == 0 || view.center == null) {
               cache.update(store);
               manifest(p, view, store, cache);
            }

            if (view.outgoing != null && !Objects.equals(view.stamp, view.offered.get(view.owner))) {
               view.outgoing = null;
            }

            if (view.outgoing == null && !view.wanted.isEmpty()) {
               Iterator<UUID> it = view.wanted.iterator();
               view.owner = it.next();
               it.remove();
               Long stamp = view.offered.get(view.owner);
               if (stamp == null || store.spatial.get(view.owner) == null) {
                  return;
               }

               try {
                  view.outgoing = cache.payload(store, view.owner, stamp);
                  view.offset = 0;
                  view.stamp = stamp;
               } catch (IOException var8) {
                  throw new UncheckedIOException(var8);
               }
            }

            if (view.outgoing != null) {
               int end = Math.min(view.offset + 98304, view.outgoing.length);
               CompoundTag t = EditorNetwork.message("roadMapMesh");
               t.putUUID("Id", view.owner);
               t.putLong("Stamp", view.stamp);
               t.putInt("Offset", view.offset);
               t.putBoolean("End", end == view.outgoing.length);
               t.putByteArray("Bytes", Arrays.copyOfRange(view.outgoing, view.offset, end));
               EditorNetwork.tell(p, t);
               view.offset = end;
               if (end == view.outgoing.length) {
                  view.outgoing = null;
               }
            }
         }
      }
   }

   @SubscribeEvent
   public static void logout(PlayerLoggedOutEvent e) {
      views.remove(e.getEntity().getUUID());
   }

   @SubscribeEvent
   public static void stop(ServerStoppingEvent e) {
      views.clear();
      manifests.clear();
   }

   private RoadMapNetwork() {
   }

   record Fingerprint(SpatialRoads.Geometry source, long value) {
   }

   private static final class Manifest {
      long revision = -1L;
      final Map<UUID, Long> stamps = new HashMap<>();
      final LinkedHashMap<UUID, RoadMapNetwork.Payload> encoded = new LinkedHashMap<>(32, 0.75F, true);
      int bytes;

      void update(GraphStorage graph) {
         if (this.revision != graph.graph.revision()) {
            this.stamps.clear();
            Set<UUID> roads = graph.spatial.mapRoadIds();
            graph.mapContent.keySet().retainAll(roads);

            for (UUID id : roads) {
               this.stamps.put(id, RoadMapNetwork.geometryStamp(graph, id));
            }

            this.revision = graph.graph.revision();
         }
      }

      byte[] payload(GraphStorage store, UUID id, long stamp) throws IOException {
         RoadMapNetwork.Payload previous = this.encoded.get(id);
         if (previous != null && previous.stamp == stamp) {
            return previous.bytes;
         } else {
            byte[] bytes = CartographicMesh.capture(store.spatial, id).encode();
            if (previous != null) {
               this.bytes = this.bytes - previous.bytes.length;
            }

            this.encoded.put(id, new RoadMapNetwork.Payload(stamp, bytes));
            this.bytes += bytes.length;

            while (this.bytes > 25165824 && !this.encoded.isEmpty()) {
               Iterator<RoadMapNetwork.Payload> it = this.encoded.values().iterator();
               this.bytes = this.bytes - it.next().bytes.length;
               it.remove();
            }

            return bytes;
         }
      }
   }

   private record Payload(long stamp, byte[] bytes) {
   }

   private static final class View {
      final ServerLevel level;
      int radius;
      Map<UUID, Long> offered = Map.of();
      final Set<UUID> wanted = new LinkedHashSet<>();
      ChunkPos center;
      long revision = -1L;
      byte[] outgoing;
      UUID owner;
      long stamp;
      int offset;

      View(ServerLevel level, int radius) {
         this.level = level;
         this.radius = radius;
      }
   }
}
