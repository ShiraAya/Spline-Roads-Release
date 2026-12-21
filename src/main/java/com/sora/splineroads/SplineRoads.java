package com.sora.splineroads;

import com.sora.splineroads.editor.EditorNetwork;
import net.neoforged.fml.common.Mod;

@Mod(SplineRoads.ID)
public final class SplineRoads {
    public static final String ID = "splineroads";
    public SplineRoads(net.neoforged.bus.api.IEventBus bus) {
        RoadCollisionBlocks.register(bus);HandPaving.register(bus);SplineTools.register(bus);
        com.sora.splineroads.editor.StreetSeat.register(bus);
        com.sora.splineroads.editor.models.FacilityCatalog.reload();
        bus.addListener(EditorNetwork::register);
    }
}
