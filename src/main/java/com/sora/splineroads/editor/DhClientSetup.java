package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;

public final class DhClientSetup {
    public static void setup() {
        if (DhVersion.selected() != DhVersion.CURRENT || !Boolean.parseBoolean(System.getProperty("splineroads.dhRoads", "true"))) return;
        {
            try {
                Dh34Events.install();
            } catch (LinkageError | RuntimeException failure) {
                LogUtils.getLogger().warn("Could not bind SR's DH 3.4 road pass. Using ordinary road rendering.", failure);
            }
        }
    }
}
