package com.sora.splineroads.editor;

import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class EditorNetwork {
    private static final LatestPreviewWork PREVIEWS=new LatestPreviewWork();
    private static final String VERSION = "3-dev-28";
    // 1024 bounded cubic spans plus 254 authored controls and the selected section.
    static final int COMMAND_LIMIT=262_144;
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation("splineroads", "editor"), () -> VERSION, VERSION::equals, VERSION::equals);
    private record Command(CompoundTag data) {}
    private record Reply(CompoundTag data) {}

    public static void register() {
        CHANNEL.registerMessage(0, Command.class, (m,b) -> b.writeNbt(m.data()), b -> new Command(read(b,COMMAND_LIMIT)),
            EditorNetwork::command, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Reply.class, (m,b) -> b.writeNbt(m.data()), b -> new Reply(read(b,1_000_000)),
            EditorNetwork::reply, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    private static CompoundTag read(FriendlyByteBuf buf,int limit) {
        if (buf.readableBytes() > limit) throw new IllegalArgumentException("单个路网消息过大");
        var data = buf.readNbt();
        if (data == null) throw new IllegalArgumentException("缺少路网消息");
        return data;
    }
    private static void command(Command command, Supplier<NetworkEvent.Context> source) {
        var ctx = source.get();
        var sender=ctx.getSender();var input=command.data();LatestPreviewWork.Ticket preview=null;
        if(sender!=null){
            String action=input.getString("Action");var owner=sender.getUUID();
            boolean readOnly=action.equals("cameraView")||action.equals("terrainPage")
                    ||(action.equals("draftJob")||action.equals("job"))&&java.util.Set.of("list","page").contains(input.getString("Op"));
            if(action.equals("batchPrepare")&&input.getString("Op").equals("freeRamp"))
                preview=PREVIEWS.offer(owner,input.hasUUID("DraftId")?input.getUUID("DraftId"):null);
            else if(action.equals("cancel"))PREVIEWS.cancel(owner,input.hasUUID("FreeRampDraftId")?input.getUUID("FreeRampDraftId"):null);
            else if(!readOnly)PREVIEWS.seal(owner);
        }
        var ticket=preview;
        ctx.enqueueWork(() -> {
            var p = ctx.getSender();
            if(p!=null){
                if(ticket==null)EditorServer.handle(p,input);
                else PREVIEWS.run(ticket,()->EditorServer.handle(p,input));
            }
        });
        ctx.setPacketHandled(true);
    }
    static void forgetPreviews(java.util.UUID owner){PREVIEWS.cancel(owner,null);}
    static void clearPreviews(){PREVIEWS.clear();}
    private static void reply(Reply reply, Supplier<NetworkEvent.Context> source) {
        var ctx = source.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
            () -> () -> com.sora.splineroads.editor.client.CityEditor.receive(reply.data())));
        ctx.setPacketHandled(true);
    }
    public static CompoundTag message(String action) {
        var t = new CompoundTag();
        t.putString("Action",action);
        return t;
    }
    public static void send(CompoundTag t) { CHANNEL.sendToServer(new Command(t)); }
    public static void tell(ServerPlayer player, CompoundTag t) {
        t = t.copy();
        t.putString("Dimension", player.level().dimension().location().toString());
        PreviewTransfer.send(t, packet -> CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Reply(packet)));
    }
    private EditorNetwork() {}
}
