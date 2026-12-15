package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;

/** Public reproduction entry point for the fix16 user-reported interactions. */
public final class Fix16RampVerification {
    public static int run(){
        int checks=0;
        checks+=com.sora.splineroads.editor.client.Fix16RampControlStateVerification.run();
        checks+=Fix16RampSectionRuleVerification.run();
        checks+=Fix16RampMetadataVerification.run();
        checks+=Fix16ControlDeletionVerification.run();
        checks+=Fix16InsertedHandleVerification.run();
        checks+=Fix16AuthoredProfileVerification.run();
        checks+=Fix16RampGroundVerification.run();
        checks+=Fix16GroundFillSupportVerification.run();
        checks+=Fix16PlanGeometryVerification.run(false);
        checks+=Fix16MouthOwnershipVerification.run();
        checks+=Fix16SlowMouthVerification.run();
        checks+=Fix16MouthSurfaceVerification.run();
        checks+=Fix16MouthRefreshVerification.run();
        checks+=Fix16MouthPartitionVerification.run();
        checks+=Fix16CycleMouthPartitionVerification.run();
        checks+=Fix16MouthMaskIndexVerification.run();
        checks+=Fix16GeometryBatchVerification.run();
        checks+=Fix16RampPaintVerification.run("");
        checks+=Fix16MixedClearanceVerification.run();
        checks+=Fix16RampInteractionVerification.run(false);
        checks+=Fix16HostFixtureVerification.run();
        System.out.println("Fix16 ramp verification: "+checks+" checks passed");
        return checks;
    }
    public static void main(String[] args){run();}
    private Fix16RampVerification(){}
}
