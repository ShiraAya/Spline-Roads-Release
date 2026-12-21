package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import net.fabricmc.fabric.api.resource.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

public final class FabricClient implements ClientModInitializer {
    @Override public void onInitializeClient() {
        EditorNetwork.registerClient();
        KeyBindingHelper.registerKeyBinding(CityEditor.OPEN);
        EntityRendererRegistry.register(StreetSeat.TYPE.get(),NoopRenderer::new);
        CoreShaderRegistrationCallback.EVENT.register(PavementMaterial::registerShader);
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public ResourceLocation getFabricId() { return ResourceLocation.fromNamespaceAndPath("splineroads","meshes"); }
            @Override public void onResourceManagerReload(ResourceManager resources) {
                Minecraft.getInstance().execute(CityEditor::clearMeshes);
            }
        });
        RoadAsphaltModel.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> DhClientSetup.setup());
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            EditorBodyGuard.tick();
            // Vanilla and SR both default to P. Fabric may deliver a shared key
            // only to the vanilla mapping. Check the live bindings so rebinding
            // either action restores independent shortcuts.
            var social = mc.options.keySocialInteractions;
            if (mc.screen == null && mc.getOverlay() == null && mc.player != null
                && mc.player.mayBuild() && !mc.player.isSpectator() && !CityEditor.OPEN.isUnbound()
                && KeyBindingHelper.getBoundKeyOf(social).equals(KeyBindingHelper.getBoundKeyOf(CityEditor.OPEN))) {
                while (social.consumeClick()) sharedEditorClick = true;
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            CityEditor.tick();
            ClientRoadMaps.tick();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,mc) -> SignTextScreen.logout());
        ClientChunkEvents.CHUNK_LOAD.register(ContinuousCollision::changedChunk);
        ClientChunkEvents.CHUNK_UNLOAD.register(ContinuousCollision::changedChunk);
        ClientEntityEvents.ENTITY_LOAD.register(ContinuousCollision::vehicleJoined);
        ClientEntityEvents.ENTITY_UNLOAD.register(ContinuousCollision::vehicleLeft);
        WorldRenderEvents.START.register(ctx -> {
            ClientRoadMaps.frame();
            EditorTerrainView.beforeTerrain(Minecraft.getInstance(),ctx.camera());
        });
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> CityEditor.draw(ctx,false));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> CityEditor.draw(ctx,true));
    }

    private static boolean sharedEditorClick;

    static boolean consumeEditorClick() {
        if (!sharedEditorClick) return CityEditor.OPEN.consumeClick();
        sharedEditorClick = false;
        return true;
    }

    public static boolean interceptUse() { return SignTextScreen.use() || StreetDecorUseInput.use(); }
}
