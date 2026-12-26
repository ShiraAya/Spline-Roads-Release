package com.sora.splineroads.editor;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

/** Common callbacks only. Physical clients install their own world handlers. */
public final class FabricEvents {
    private static volatile MinecraftServer current;
    static MinecraftServer server() { return current; }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> current = server);
        ServerLifecycleEvents.SERVER_STARTED.register(BuildPolicy::load);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> BuildPolicy.sync(handler.player, false));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> BuildPolicy.forget(handler.player));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            EditorServer.stopping(server);
            RoadMapNetwork.stop();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            EditorServer.stop();
            BuildPolicy.clear();
            current = null;
        });
        ServerWorldEvents.UNLOAD.register((server, level) -> {
            EditorServer.unloadLevel(level);
            LegacyDhTiles.unload(level);
            ContinuousCollision.levelUnloaded(level);
        });
        ServerChunkEvents.CHUNK_LOAD.register(LegacyDhTiles::load);
        ServerChunkEvents.CHUNK_LOAD.register(ContinuousCollision::changedChunk);
        ServerChunkEvents.CHUNK_UNLOAD.register(ContinuousCollision::changedChunk);
        ServerEntityEvents.ENTITY_LOAD.register(ContinuousCollision::vehicleJoined);
        ServerEntityEvents.ENTITY_UNLOAD.register(ContinuousCollision::vehicleLeft);
        ServerTickEvents.START_WORLD_TICK.register(level -> EditorServer.tickLevel(level, false));
        ServerTickEvents.END_WORLD_TICK.register(level -> {
            EditorServer.tickLevel(level, true);
            LegacyDhTiles.tick(level);
            for (var player : level.players()) RoadMapNetwork.tick(player);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            CustomBuildings.captureTick();
            if (server.getTickCount() % 10 == 0)
                for (var player : server.getPlayerList().getPlayers()) BuildPolicy.refreshPermissions(player);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            EditorServer.forget(handler.player.getUUID());
            RoadMapNetwork.logout(handler.player);
        });
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, from, to) ->
            RoadMapNetwork.logout(player));
    }

    private FabricEvents() {}
}
