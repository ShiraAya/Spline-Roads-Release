package com.sora.splineroads.graph;
public enum TaperMode {
    AUXILIARY("增道"), LANE_DROP("借道");
    public final String label;
    TaperMode(String label) { this.label=label; }
}
