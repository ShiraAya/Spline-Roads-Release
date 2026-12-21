package com.sora.splineroads;

import com.sora.splineroads.editor.*;
import java.util.function.Supplier;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;

public final class SplineRoads implements ModInitializer {
    public static final String ID = "splineroads";

    public static <T, V extends T> Supplier<V> add(Registry<T> registry, String key, Supplier<V> factory) {
        V value = Registry.register(registry, ResourceLocation.fromNamespaceAndPath(ID, key), factory.get());
        return () -> value;
    }

    @Override public void onInitialize() {
        RoadCollisionBlocks.register();
        HandPaving.register();
        SplineTools.register();
        StreetSeat.register();
        com.sora.splineroads.editor.models.FacilityCatalog.reload();
        EditorNetwork.register();
        FabricEvents.register();
    }
}
