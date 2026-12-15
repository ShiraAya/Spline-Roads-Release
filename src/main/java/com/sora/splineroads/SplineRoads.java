package com.sora.splineroads;

import com.sora.splineroads.editor.EditorNetwork;
import net.minecraftforge.fml.common.Mod;

@Mod(SplineRoads.ID)
public final class SplineRoads {
    public static final String ID = "splineroads";
    public SplineRoads() {
        var bus=net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus();
        RoadCollisionBlocks.register(bus);HandPaving.register(bus);SplineTools.register(bus);
        com.sora.splineroads.editor.StreetSeat.register(bus);
        com.sora.splineroads.editor.models.FacilityCatalog.reload();
        EditorNetwork.register();
    }
}
