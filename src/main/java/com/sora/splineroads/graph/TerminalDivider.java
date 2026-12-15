package com.sora.splineroads.graph;

/** The new central separator chosen when an incoming lane creates opposite traffic. */
public enum TerminalDivider {
    DOUBLE_YELLOW("双黄线", 0, null),
    MEDIAN("中央分隔带", 1, CrossSection.Kind.MEDIAN),
    GUARDRAIL("中央护栏", 1, CrossSection.Kind.BARRIER),
    GREEN("中央绿化带", 3, CrossSection.Kind.PLANTING);

    public final String label;
    public final double width;
    private final CrossSection.Kind kind;
    TerminalDivider(String label,double width,CrossSection.Kind kind){this.label=label;this.width=width;this.kind=kind;}
    public CrossSection.Band band(String id){
        if(kind==null)throw new IllegalStateException("双黄线不占用实体分隔带");
        return new CrossSection.Band(id,kind,CrossSection.Flow.NONE,width,kind==CrossSection.Kind.MEDIAN?.15:0,
                kind==CrossSection.Kind.PLANTING?"minecraft:grass_block":"minecraft:smooth_stone");
    }
    public TerminalDivider next(){return values()[(ordinal()+1)%values().length];}
}
