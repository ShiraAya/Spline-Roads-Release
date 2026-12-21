package com.sora.splineroads.editor;

import com.sora.splineroads.editor.LatestPreviewWork.Ticket;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

public final class EditorNetwork {
   private static final LatestPreviewWork PREVIEWS = new LatestPreviewWork();
   static final int COMMAND_LIMIT = 262144;
   private static final int SLICE = 30000;
   private static final ResourceLocation ID = new ResourceLocation("splineroads", "editor_v33");
   private static final java.util.Map<UUID, FriendlyByteBuf> partial = new java.util.concurrent.ConcurrentHashMap<>();

   public static void register() {
      ServerPlayConnectionEvents.DISCONNECT.register((listener,server) -> discard(listener.player.getUUID()));
      ServerPlayNetworking.registerGlobalReceiver(ID, (server,player,listener,buf,reply) -> {
         UUID id = player.getUUID();
         int offset = buf.readVarInt();
         boolean last = buf.readBoolean();
         FriendlyByteBuf data = partial.remove(id);
         try {
            if (data == null) data = PacketByteBufs.create();
            int size = buf.readableBytes();
            if (offset != data.writerIndex() || size <= 0 || size > SLICE || offset + size > COMMAND_LIMIT || (!last && size != SLICE))
               throw new IllegalArgumentException("Invalid road command fragment");
            data.writeBytes(buf);
            if (last) command(player, read(data, COMMAND_LIMIT));
            else {
               partial.put(id, data);
               data = null;
            }
         } finally {
            if (data != null) data.release();
         }
      });
   }

   private static void discard(UUID id) {
      var buf = partial.remove(id);
      if (buf != null) buf.release();
   }

   public static void registerClient() {
      ClientPlayNetworking.registerGlobalReceiver(ID, (client,listener,buf,reply) -> {
         var tag = read(buf, 1000000);
         client.execute(() -> {
            if (client.getConnection() == listener) com.sora.splineroads.editor.client.CityEditor.receive(tag);
         });
      });
   }

   private static CompoundTag read(FriendlyByteBuf buf, int limit) {
      if (buf.readableBytes() > limit) throw new IllegalArgumentException("单个路网消息过大");
      CompoundTag data = buf.readNbt();
      if (data == null || buf.isReadable()) throw new IllegalArgumentException("路网消息格式错误");
      return data;
   }

   public static void send(CompoundTag tag) {
      var data = PacketByteBufs.create();
      try {
         data.writeNbt(tag);
         if (data.readableBytes() > COMMAND_LIMIT) throw new IllegalArgumentException("单个路网消息过大");
         while (data.isReadable()) {
            var buf = PacketByteBufs.create();
            buf.writeVarInt(data.readerIndex());
            buf.writeBoolean(data.readableBytes() <= SLICE);
            buf.writeBytes(data, Math.min(SLICE, data.readableBytes()));
            ClientPlayNetworking.send(ID, buf);
         }
      } finally {
         data.release();
      }
   }

   private static void reply(ServerPlayer player, CompoundTag packet) {
      var data = PacketByteBufs.create();
      data.writeNbt(packet);
      ServerPlayNetworking.send(player, ID, data);
   }

   private static void command(ServerPlayer sender, CompoundTag input) {
      Ticket preview = null;
      if (sender != null) {
         String action = input.getString("Action");
         UUID owner = sender.getUUID();
         boolean readOnly = action.equals("cameraView")
            || action.equals("terrainPage")
            || (action.equals("draftJob") || action.equals("job")) && Set.of("list", "page").contains(input.getString("Op"));
         if (action.equals("batchPrepare") && input.getString("Op").equals("freeRamp")) {
            preview = PREVIEWS.offer(owner, input.hasUUID("DraftId") ? input.getUUID("DraftId") : null);
         } else if (action.equals("cancel")) {
            PREVIEWS.cancel(owner, input.hasUUID("FreeRampDraftId") ? input.getUUID("FreeRampDraftId") : null);
         } else if (!readOnly) {
            PREVIEWS.seal(owner);
         }
      }

      Ticket ticket = preview;
      sender.getServer().execute(() -> {
         ServerPlayer p = sender;
         if (!p.hasDisconnected()) {
            if (ticket == null) {
               EditorServer.handle(p, input);
            } else {
               PREVIEWS.run(ticket, () -> EditorServer.handle(p, input));
            }
         }
      });
   }

   static void forgetPreviews(UUID owner) {
      PREVIEWS.cancel(owner, null);
   }

   static void clearPreviews() {
      PREVIEWS.clear();
   }

   public static CompoundTag message(String action) {
      CompoundTag t = new CompoundTag();
      t.putString("Action", action);
      return t;
   }

   public static void tell(ServerPlayer player, CompoundTag t) {
      if (t.getBoolean("CustomPending")) return;
      t = t.copy();
      t.putString("Dimension", player.level().dimension().location().toString());
      PreviewTransfer.send(t, packet -> reply(player, packet));
   }

   private EditorNetwork() {
   }

}
