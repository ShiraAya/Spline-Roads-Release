package com.sora.splineroads.editor;

import com.sora.splineroads.editor.LatestPreviewWork.Ticket;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

public final class EditorNetwork {
   private static final LatestPreviewWork PREVIEWS = new LatestPreviewWork();
   static final int COMMAND_LIMIT = 262144;
   private record Fragment(int offset,boolean last,byte[] bytes) implements CustomPacketPayload {
      static final Type<Fragment> ID = new Type<>(ResourceLocation.fromNamespaceAndPath("splineroads","editor_command_v33"));
      static final StreamCodec<RegistryFriendlyByteBuf,Fragment> CODEC = StreamCodec.of((b,p) -> {
         b.writeVarInt(p.offset);
         b.writeBoolean(p.last);
         b.writeByteArray(p.bytes);
      }, b -> new Fragment(b.readVarInt(), b.readBoolean(), b.readByteArray(SLICE)));
      public Type<Fragment> type() { return ID; }
   }
   private record Reply(CompoundTag data) implements CustomPacketPayload {
      static final Type<Reply> ID = new Type<>(ResourceLocation.fromNamespaceAndPath("splineroads","editor_reply_v33"));
      static final StreamCodec<RegistryFriendlyByteBuf,Reply> CODEC = StreamCodec.of(
         (b,p) -> b.writeNbt(p.data), b -> new Reply(java.util.Objects.requireNonNull(b.readNbt())));
      public Type<Reply> type() { return ID; }
   }

   private static final int SLICE = 30000;
   private static final java.util.Map<UUID, java.io.ByteArrayOutputStream> partial = new java.util.HashMap<>();

   public static void register() {
      PayloadTypeRegistry.playC2S().register(Fragment.ID, Fragment.CODEC);
      PayloadTypeRegistry.playS2C().register(Reply.ID, Reply.CODEC);
      ServerPlayConnectionEvents.DISCONNECT.register((listener,server) -> partial.remove(listener.player.getUUID()));
      ServerPlayNetworking.registerGlobalReceiver(Fragment.ID, (packet,context) -> {
         var player = context.player();
         UUID id = player.getUUID();
         var data = partial.computeIfAbsent(id, key -> new java.io.ByteArrayOutputStream());
         int size = packet.bytes.length;
         if (packet.offset != data.size() || size == 0 || size + data.size() > COMMAND_LIMIT || (!packet.last && size != SLICE)) {
            partial.remove(id);
            return;
         }
         data.writeBytes(packet.bytes);
         if (packet.last) {
            partial.remove(id);
            var buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.wrappedBuffer(data.toByteArray()));
            try {
               var tag = buf.readNbt();
               if (tag != null && !buf.isReadable()) command(player,tag);
            } catch (RuntimeException ex) {
               player.connection.disconnect(net.minecraft.network.chat.Component.literal("Invalid road command"));
            } finally {
               buf.release();
            }
         }
      });
   }

   public static void registerClient() {
      ClientPlayNetworking.registerGlobalReceiver(Reply.ID, (packet,context) ->
         com.sora.splineroads.editor.client.CityEditor.receive(packet.data));
   }

   public static void send(CompoundTag tag) {
      var data = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
      try {
         data.writeNbt(tag);
         if (data.readableBytes() > COMMAND_LIMIT) throw new IllegalArgumentException("单个路网消息过大");
         while (data.isReadable()) {
            int offset = data.readerIndex();
            var bytes = new byte[Math.min(SLICE,data.readableBytes())];
            data.readBytes(bytes);
            ClientPlayNetworking.send(new Fragment(offset, !data.isReadable(), bytes));
         }
      } finally {
         data.release();
      }
   }

   private static void reply(ServerPlayer player, CompoundTag packet) {
      ServerPlayNetworking.send(player, new Reply(packet));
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
