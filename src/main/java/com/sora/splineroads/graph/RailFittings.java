package com.sora.splineroads.graph;

import java.util.Objects;

/** Per-bed authoring parameters. Distances are in blocks/metres. */
public record RailFittings(boolean leftFence,boolean rightFence,boolean catenary,double spacing,double wireHeight,boolean poleLeft,Fence fence){
    public enum Fence { CONCRETE,MESH }
    public static final RailFittings DEFAULT=new RailFittings(true,true,false,24,6.5,false,Fence.CONCRETE);
    public RailFittings withCatenary(boolean enabled){
        return new RailFittings(leftFence,rightFence,enabled,spacing,wireHeight,poleLeft,fence);
    }
    public RailFittings{
        Objects.requireNonNull(fence);
        if(!Double.isFinite(spacing)||spacing<8||spacing>64||!Double.isFinite(wireHeight)||wireHeight<6.1||wireHeight>12)throw new IllegalArgumentException("接触网间距须为 8–64 m，高度须为 6.1–12 m");
    }
}
