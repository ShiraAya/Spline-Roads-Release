package com.sora.splineroads.editor;

import com.sora.splineroads.editor.LatestPreviewWork.Ticket;
import com.sora.splineroads.editor.client.CityEditor;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.NetworkEvent.Context;
import net.minecraftforge.network.simple.SimpleChannel;

public final class EditorNetwork {
   private static final LatestPreviewWork PREVIEWS = new LatestPreviewWork();
   private static final String VERSION = "3-dev-33";
   static final int COMMAND_LIMIT = 262144;
   private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
      new ResourceLocation("splineroads", "editor"), () -> "3-dev-33", "3-dev-33"::equals, "3-dev-33"::equals
   );

   public static void register() {
      CHANNEL.registerMessage(
         0,
         EditorNetwork.Command.class,
         (m, b) -> b.writeNbt(m.data()),
         b -> new EditorNetwork.Command(read(b, 262144)),
         EditorNetwork::command,
         Optional.of(NetworkDirection.PLAY_TO_SERVER)
      );
      CHANNEL.registerMessage(
         1,
         EditorNetwork.Reply.class,
         (m, b) -> b.writeNbt(m.data()),
         b -> new EditorNetwork.Reply(read(b, 1000000)),
         EditorNetwork::reply,
         Optional.of(NetworkDirection.PLAY_TO_CLIENT)
      );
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

   private static void command(EditorNetwork.Command command, Supplier<Context> source) {
      Context ctx = source.get();
      ServerPlayer sender = ctx.getSender();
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
         ServerPlayer p = ctx.getSender();
         if (p != null) {
            if (ticket == null) {
               EditorServer.handle(p, input);
            } else {
               PREVIEWS.run(ticket, () -> EditorServer.handle(p, input));
            }
         }
      });
      ctx.setPacketHandled(true);
   }

   static void forgetPreviews(UUID owner) {
      PREVIEWS.cancel(owner, null);
   }

   static void clearPreviews() {
      PREVIEWS.clear();
   }

   private static void reply(EditorNetwork.Reply reply, Supplier<Context> source) {
      Context ctx = source.get();
      ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CityEditor.receive(reply.data())));
      ctx.setPacketHandled(true);
   }

   public static CompoundTag message(String action) {
      CompoundTag t = new CompoundTag();
      t.putString("Action", action);
      return t;
   }

   public static void send(CompoundTag t) {
      CHANNEL.sendToServer(new EditorNetwork.Command(t));
   }

   public static void tell(ServerPlayer player, CompoundTag t) {
      if (t.getBoolean("CustomPending")) return;
      t = t.copy();
      t.putString("Dimension", player.level().dimension().location().toString());
      PreviewTransfer.send(t, packet -> CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new EditorNetwork.Reply(packet)));
   }

   private EditorNetwork() {
   }

   private record Command(CompoundTag data) {
   }

   private record Reply(CompoundTag data) {
   }
}
