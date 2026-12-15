package com.sora.splineroads.graph;

/** Independent contract at either end of a freeform ramp. */
public enum TerminalKind {
    LANE_TAPER("主线渐变接入"), RAMP_FORK("匝道分叉 / 汇合"),
    SURFACE_JUNCTION("地面平交"), FREE_NODE("自由端 / 节点续接");
    public final String label;
    TerminalKind(String label) { this.label=label; }
}
