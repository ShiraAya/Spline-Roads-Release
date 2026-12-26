package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.MetroBridge;
import com.sora.splineroads.rail.RailSelection;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Keep both MTR client class hierarchies out of the common picker. */
final class MtrRailPick {
    private MtrRailPick(){}
    static List<BlockPos> openSidings(){
        if(!MetroBridge.available())return List.of();
        return MetroBridge.mtr3()?Mtr3RailPick.openSidings():Mtr4RailPick.openSidings();
    }
    static RailSelection.Hit track(Vec3 eye,Vec3 direction){
        if(!MetroBridge.available())return null;
        return MetroBridge.mtr3()?Mtr3RailPick.track(eye,direction):Mtr4RailPick.track(eye,direction);
    }
}
