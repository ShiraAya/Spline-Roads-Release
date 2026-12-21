package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent.ClientTickEvent;
import net.minecraftforge.event.TickEvent.Phase;
import net.minecraftforge.event.TickEvent.RenderTickEvent;
import net.minecraftforge.event.level.LevelEvent.Unload;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

@EventBusSubscriber(modid = "splineroads", value = Dist.CLIENT)
public final class ClientRoadMaps {
   private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "SR cartography cache");
      t.setDaemon(true);
      return t;
   });
   private static ClientLevel level;
   private static int radius;
   private static int frameRadius;
   private static ClientRoadMaps.Session session;

   private static boolean xaero() {
      ModList mods = ModList.get();
      return mods.isLoaded("xaeroworldmap") || mods.isLoaded("xaerominimap");
   }

   static void distantView(int chunks) {
      frameRadius = Math.max(frameRadius, Math.max(16, Math.min(2048, chunks)));
   }

   public static boolean receive(CompoundTag t) {
      String op = t.getString("Action");
      if (!op.equals("roadMapIndex") && !op.equals("roadMapMesh")) {
         return false;
      } else if (level != Minecraft.getInstance().level) {
         return true;
      } else {
         if (op.equals("roadMapIndex")) {
            UUID id = t.getUUID("World");
            if (session == null || !session.world.equals(id)) {
               if (session != null) {
                  session.scene.save();
               }

               session = new ClientRoadMaps.Session(id);
            }

            session.index(t.getList("Roads", 10));
         } else if (session != null) {
            session.mesh(t);
         }

         return true;
      }
   }

   @SubscribeEvent
   public static void frame(RenderTickEvent event) {
      if (event.phase == Phase.START) {
         if (DhVersion.selected() == DhVersion.CURRENT) {
            Dh34RoadPass.beginFrame();
         } else if (DhVersion.selected() == DhVersion.LEGACY) {
            FarRoadRenderer.beginFrame();
         }
      }
   }

   @SubscribeEvent
   public static void tick(ClientTickEvent event) {
      if (event.phase == Phase.END) {
         Minecraft mc = Minecraft.getInstance();
         if (mc.level != level) {
            reset();
            level = mc.level;
         }

         if (level != null && mc.player != null && mc.getConnection() != null) {
            int range = Math.max(xaero() ? Math.max(16, (Integer)mc.options.renderDistance().get() + 4) : 0, frameRadius);
            if (range > radius) {
               radius = range;
               CompoundTag t = EditorNetwork.message("roadMapHello");
               t.putInt("Radius", radius);
               EditorNetwork.send(t);
            }

            if (session != null) {
               session.tick();
            }
         }
      }
   }

   @SubscribeEvent
   public static void unload(Unload e) {
      if (e.getLevel() instanceof ClientLevel departing) {
         Minecraft.getInstance().execute(() -> {
            if (level == departing) {
               reset();
               level = null;
            }
         });
      }
   }

   private static void reset() {
      RoadMapSampling.current = null;
      if (session != null) {
         session.scene.save();
      }

      session = null;
      radius = 0;
      frameRadius = 0;
      if (DhVersion.selected() == DhVersion.CURRENT) {
         Dh34RoadPass.reset();
      } else if (DhVersion.selected() == DhVersion.LEGACY) {
         FarRoadRenderer.reset();
      }
   }

   private static void changed(UUID id) {
      if (DhVersion.selected() == DhVersion.CURRENT) {
         Dh34RoadPass.changed(id);
      } else if (DhVersion.selected() == DhVersion.LEGACY) {
         FarRoadRenderer.changed(id);
      }
   }

   public static int packHandoff() {
      return DhVersion.selected() == DhVersion.CURRENT ? Dh34RoadPass.packHandoff() : 0;
   }

   public static boolean farRoadsActive() {
      return switch (DhVersion.selected()) {
         case CURRENT -> Dh34RoadPass.active();
         case LEGACY -> FarRoadRenderer.active();
         default -> false;
      };
   }

   private ClientRoadMaps() {
   }

   private static final class Session {
      final UUID world;
      final RoadMapSampling.Scene scene;
      final Map<UUID, Long> wanted = new HashMap<>();
      final Map<UUID, ByteArrayOutputStream> transfers = new HashMap<>();
      final Set<UUID> requests = new LinkedHashSet<>();
      final Set<UUID> outstanding = new HashSet<>();

      Session(UUID world) {
         this.world = world;
         Path path = Minecraft.getInstance().gameDirectory.toPath().resolve("splineroads-cache/v6").resolve(world.toString());
         this.scene = new RoadMapSampling.Scene(ClientRoadMaps.level, path);
         RoadMapSampling.current = this.scene;
      }

      Path file(UUID id) {
         return this.scene.dir.resolve(id + ".mesh");
      }

      boolean valid(UUID id, long stamp) {
         return ClientRoadMaps.session == this && Objects.equals(this.wanted.get(id), stamp);
      }

      void complete(UUID id, long stamp, CartographicMesh mesh) {
         if (this.valid(id, stamp)) {
            this.scene.change(id, stamp, mesh);
            this.outstanding.remove(id);
            ClientRoadMaps.changed(id);
         }
      }

      void read(UUID id, long stamp) {
         this.wanted.put(id, stamp);
         this.outstanding.add(id);
         this.scene.ready = false;
         Path path = this.file(id);
         ClientRoadMaps.IO.execute(() -> {
            CartographicMesh mesh = null;

            try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
               if (in.readLong() == stamp) {
                  int n = in.readInt();
                  if (n > 0 && n <= 67108864) {
                     byte[] payload = in.readNBytes(n);
                     if (payload.length == n) {
                        mesh = CartographicMesh.decode(payload);
                     }
                  }
               }
            } catch (IOException var11) {
            }

            CartographicMesh cached = mesh;
            Minecraft.getInstance().execute(() -> {
               if (this.valid(id, stamp)) {
                  if (cached == null) {
                     this.requests.add(id);
                  } else {
                     RoadMapSampling.count("meshDiskHit");
                     this.complete(id, stamp, cached);
                  }
               }
            });
         });
      }

      void index(ListTag entries) {
         for (int i = 0; i < entries.size(); i++) {
            CompoundTag t = entries.getCompound(i);
            UUID id = t.getUUID("Id");
            if (t.contains("Stamp")) {
               long stamp = t.getLong("Stamp");
               if (!Objects.equals(this.wanted.get(id), stamp)) {
                  this.read(id, stamp);
               }
            } else {
               this.wanted.remove(id);
               this.outstanding.remove(id);
               this.requests.remove(id);
               this.transfers.remove(id);
               this.scene.change(id, 0L, null);
               ClientRoadMaps.changed(id);
            }
         }
      }

      void mesh(CompoundTag t) {
         UUID id = t.getUUID("Id");
         long stamp = t.getLong("Stamp");
         if (this.valid(id, stamp)) {
            int offset = t.getInt("Offset");
            if (offset == 0) {
               this.transfers.put(id, new ByteArrayOutputStream());
            }

            ByteArrayOutputStream buf = this.transfers.get(id);
            if (buf != null && buf.size() == offset) {
               byte[] bytes = t.getByteArray("Bytes");
               if ((long)buf.size() + bytes.length > 67108864L) {
                  this.transfers.remove(id);
               } else {
                  buf.writeBytes(bytes);
                  if (t.getBoolean("End")) {
                     this.transfers.remove(id);
                     byte[] payload = buf.toByteArray();
                     Path path = this.file(id);
                     ClientRoadMaps.IO.execute(() -> {
                        try {
                           CartographicMesh decoded = CartographicMesh.decode(payload);

                           try {
                              RoadMapSampling.atomic(path, out -> {
                                 out.writeLong(stamp);
                                 out.writeInt(payload.length);
                                 out.write(payload);
                              });
                           } catch (IOException var8x) {
                           }

                           Minecraft.getInstance().execute(() -> {
                              if (this.valid(id, stamp)) {
                                 RoadMapSampling.count("meshNetwork");
                                 this.complete(id, stamp, decoded);
                              }
                           });
                        } catch (IOException var9x) {
                           LogUtils.getLogger().warn("Could not decode road map geometry {}", id, var9x);
                        }
                     });
                  }
               }
            }
         }
      }

      void tick() {
         if (!this.requests.isEmpty()) {
            ListTag list = new ListTag();
            Iterator<UUID> it = this.requests.iterator();

            while (it.hasNext() && list.size() < 128) {
               UUID id = it.next();
               it.remove();
               if (this.wanted.containsKey(id)) {
                  list.add(NbtUtils.createUUID(id));
               }
            }

            CompoundTag t = EditorNetwork.message("roadMapWant");
            t.put("Roads", list);
            EditorNetwork.send(t);
         }

         if (this.outstanding.isEmpty()) {
            this.scene.publish();
            this.scene.reconciled();
         }

         if (ClientRoadMaps.level.getGameTime() % 200L == 0L && this.scene.modified.get()) {
            this.scene.save();
         }
      }
   }
}
