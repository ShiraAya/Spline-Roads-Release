package com.sora.splineroads.graph;
public enum ElevationMode {
    AUTO("自动高程"), LOCKED_Y("锁定标高"), RELATIVE("相对基准");
    public final String label;
    ElevationMode(String label) { this.label=label; }
}
