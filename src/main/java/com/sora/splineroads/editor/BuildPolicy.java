package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

/** One policy for all SR tools and dimensions of this save. Stored separately
 * so opening an existing world doesn't rewrite a road or its undo history. */
final class BuildPolicy extends SavedData {
    private boolean enabled;
    // Server thread only. In-flight surveys must not survive off/on/off.
    private static long revision;
    static long revision() { return revision; }
    private static BuildPolicy read(CompoundTag nbt) {
        var policy = new BuildPolicy();
        policy.enabled = nbt.getBoolean("ForceBuild");
        return policy;
    }
    @Override public CompoundTag save(CompoundTag data, net.minecraft.core.HolderLookup.Provider registries) {
        data.putBoolean("ForceBuild", enabled);
        return data;
    }
    private static BuildPolicy in(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(BuildPolicy::new, (data, registries) -> read(data)), "splineroads_build_policy");
    }
    static void load(MinecraftServer server) {
        ForceBuild.synchronize(in(server).enabled);
    }
    private static boolean manages(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }
    static void sync(ServerPlayer player, boolean refresh) {
        var reply = EditorNetwork.message("forcePolicy");
        reply.putBoolean("Enabled", ForceBuild.enabled());
        reply.putBoolean("Manage", manages(player));
        reply.putBoolean("Refresh", refresh);
        EditorNetwork.tell(player, reply);
    }
    static boolean change(ServerPlayer player, CompoundTag data) {
        if (!manages(player)) throw new IllegalArgumentException("只有世界所有者或服务器管理员可切换全局强制建造");
        if (!data.contains("Enabled", 1)) throw new IllegalArgumentException("缺少强制建造设置");
        boolean next = data.getBoolean("Enabled");
        if (next == ForceBuild.enabled()) {
            sync(player, false);
            return false;
        }
        var policy = in(player.server);
        policy.enabled = next;
        policy.setDirty();
        revision++;
        ForceBuild.synchronize(next);
        for (ServerPlayer other : player.server.getPlayerList().getPlayers()) sync(other, true);
        return true;
    }
}
