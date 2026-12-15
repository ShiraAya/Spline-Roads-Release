package com.sora.splineroads.editor;

import com.sora.splineroads.editor.client.*;

/** Correctness checks for the movement hot paths. Actual frame measurements use PerformanceClientSmoke. */
public final class Fix17PerformanceVerification {
    public static void main(String[] args) {
        int checks = 0;
        checks += Fix17RenderInvalidationVerification.run();
        checks += ClientSnapshotVerification.run();
        checks += InterchangeReturnVerification.run();
        checks += LaneTransferVerification.run();
        checks += Fix17LightingInvalidationVerification.run();
        checks += Fix17ExposureInvalidationVerification.run();
        checks += Fix17VertexLightVerification.run();
        checks += Fix17RegionBuildBudgetVerification.run();
        checks += Fix17FixtureEmissionVerification.run();
        checks += TerrainCollisionVerification.run();
        checks += CollisionRasterVerification.run();
        checks += RenderReuseVerification.run();
        checks += PreviewLightingVerification.run();
        checks += DecorBatchVerification.run();
        checks += StaticVisibilityVerification.run();
        checks += DynamicRenderVerification.run();
        System.out.println("Fix17 performance correctness: " + checks + " checks passed; CPU checks do not measure FPS");
    }
    private Fix17PerformanceVerification() {}
}
