package com.sora.splineroads.editor.client;

import com.sora.splineroads.rail.RailSelection;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;

/** Create indexes loaded curve owners because a Bezier need not occupy a real block at the cursor. */
final class CreateRailPick {
    @SuppressWarnings("unchecked")
    static RailSelection.Hit track(ClientLevel level,Vec3 eye,Vec3 ray,double reach){
        Set<BlockPos> owners=Set.of();
        try{
            var field=Class.forName("com.simibubi.create.content.trains.track.TrackBlockOutline").getField("TRACKS_WITH_TURNS");
            var attached=field.get(null);
            var turns=(Map<BlockPos,?>)attached.getClass().getMethod("get",LevelAccessor.class).invoke(attached,level);
            if(turns!=null)owners=turns.keySet();
        }catch(ReflectiveOperationException|LinkageError|ClassCastException unsupported){
            // Other Create releases can still supply the actual track entities.
        }
        return RailSelection.createHit(level,eye,ray,reach,owners);
    }
    private CreateRailPick(){}
}
