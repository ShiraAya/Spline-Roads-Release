package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;

/** No DH types here. Both the optional client renderer and the legacy hook enter through this gate. */
public enum DhVersion {
    ABSENT, LEGACY, CURRENT, UNKNOWN;

    private static final DhVersion SELECTED = select();

    private static DhVersion select() {
        var dh = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("distanthorizons");
        if (dh.isEmpty()) return ABSENT;
        String version = dh.get().getMetadata().getVersion().getFriendlyString();
        var route = switch (version) {
            case "3.3.0", "3.3.2", "3.3.3" -> LEGACY;
            case "3.4.0", "3.4.1" -> CURRENT;
            default -> UNKNOWN;
        };
        if (route == UNKNOWN) LogUtils.getLogger().warn("SR has no road adapter for DH {}. Using ordinary road rendering.", version);
        else LogUtils.getLogger().info("SR selected {} road adapter for DH {}", route, version);
        return route;
    }

    public static DhVersion selected() { return SELECTED; }
    public static boolean legacy() { return SELECTED == LEGACY; }
    public static boolean supported() { return legacy() || SELECTED == CURRENT; }
}
