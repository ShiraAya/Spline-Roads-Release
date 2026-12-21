package com.sora.splineroads.editor;

import com.sora.splineroads.editor.LatestPreviewWork.Ticket;
import com.sora.splineroads.editor.client.CityEditor;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;

public final class EditorNetwork {
   private static final LatestPreviewWork PREVIEWS = new LatestPreviewWork();
   private static final String VERSION = "3.1.0-neo-1";
   static final int COMMAND_LIMIT = 262144;

   public static void register(RegisterPayloadHandlersEvent event) {
      var channel = event.registrar(VERSION).executesOn(HandlerThread.NETWORK);
      channel.playToServer(Command.TYPE, StreamCodec.of(
         (b, m) -> b.writeNbt(m.data()), b -> new Command(read(b, COMMAND_LIMIT))), EditorNetwork::command);
      channel.playToClient(Reply.TYPE, StreamCodec.of(
         (b, m) -> b.writeNbt(m.data()), b -> new Reply(read(b, 1000000))), EditorNetwork::reply);
   }

   private static CompoundTag read(FriendlyByteBuf buf, int limit) {
      if (buf.readableBytes() > limit) {
         throw new IllegalArgumentException("单个路网消息过大");
      } else {
         CompoundTag data = buf.readNbt();
         if (data == null) {
            throw new IllegalArgumentException("缺少路网消息");
         } else {
            return data;
         }
      }
   }

   private static void command(EditorNetwork.Command command, IPayloadContext ctx) {
      ServerPlayer sender = (ServerPlayer)ctx.player();
      CompoundTag input = command.data();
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
      ctx.enqueueWork(() -> {
         ServerPlayer p = (ServerPlayer)ctx.player();
         if (p != null) {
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

   private static void reply(EditorNetwork.Reply reply, IPayloadContext ctx) {
      ctx.enqueueWork(() -> CityEditor.receive(reply.data()));
   }

   public static CompoundTag message(String action) {
      CompoundTag t = new CompoundTag();
      t.putString("Action", action);
      return t;
   }

   public static void send(CompoundTag t) {
      PacketDistributor.sendToServer(new EditorNetwork.Command(t.copy()));
   }

   public static void tell(ServerPlayer player, CompoundTag t) {
      if (t.getBoolean("CustomPending")) return;
      t = t.copy();
      t.putString("Dimension", player.level().dimension().location().toString());
      PreviewTransfer.send(t, packet -> PacketDistributor.sendToPlayer(player, new EditorNetwork.Reply(packet.copy())));
   }

   private EditorNetwork() {
   }

   private record Command(CompoundTag data) implements CustomPacketPayload {
      static final Type<Command> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("splineroads","editor_command"));
      @Override public Type<Command> type() { return TYPE; }
   }

   private record Reply(CompoundTag data) implements CustomPacketPayload {
      static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("splineroads","editor_reply"));
      @Override public Type<Reply> type() { return TYPE; }
   }
}
