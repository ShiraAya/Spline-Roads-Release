package com.sora.splineroads.graph;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Authoritative edit intent. Solved helper knots are never written into this list. */
public record FreeRampDraft(UUID alignmentId, TerminalSpec startTerminal, TerminalSpec endTerminal,
        List<RampWaypoint> waypoints, CrossSection profile, RoadGraph.Structure structure,
        double clearance, boolean autoElevation, boolean reverseFlow, List<SurfaceFrame> surfaceFrames) {
    /** Derived world-space surface gradients, measured along committed 3-D road distance. */
    public record SurfaceFrame(double station,double gradientX,double gradientZ,double jointReach) {
        public SurfaceFrame(double station,double gradientX,double gradientZ){this(station,gradientX,gradientZ,0);}
        SurfaceFrame withJoint(double reach){return new SurfaceFrame(station,gradientX,gradientZ,reach);}
        public SurfaceFrame { if(!Double.isFinite(station)||!Double.isFinite(gradientX)||!Double.isFinite(gradientZ)||station<0||!Double.isFinite(jointReach)||jointReach<0)throw new IllegalArgumentException("匝道横坡样本无效"); }
    }
    public FreeRampDraft(UUID alignmentId,TerminalSpec startTerminal,TerminalSpec endTerminal,List<RampWaypoint> waypoints,CrossSection profile,RoadGraph.Structure structure,double clearance,boolean autoElevation,boolean reverseFlow){
        this(alignmentId,startTerminal,endTerminal,waypoints,profile,structure,clearance,autoElevation,reverseFlow,List.of());
    }
    public FreeRampDraft withSurfaceFrames(List<SurfaceFrame> values){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,profile,structure,clearance,autoElevation,reverseFlow,values);}
    public FreeRampDraft {
        Objects.requireNonNull(alignmentId); Objects.requireNonNull(startTerminal); Objects.requireNonNull(endTerminal);
        Objects.requireNonNull(profile); Objects.requireNonNull(structure); waypoints=List.copyOf(waypoints);surfaceFrames=List.copyOf(surfaceFrames);
        if(surfaceFrames.size()>32768)throw new IllegalArgumentException("匝道横坡数据超出资源预算");
        if(waypoints.size()>512)throw new IllegalArgumentException("匝道途径点超出资源预算");
        if(!Double.isFinite(clearance)||clearance<=0)throw new IllegalArgumentException("匝道净空须为正数");
        if(profile.roadClass()!=CrossSection.RoadClass.RAMP)throw new IllegalArgumentException("自由匝道需要匝道横截面");
        var lanes=LaneTapers.lanes(profile);
        if(lanes.isEmpty()||lanes.size()>2||lanes.stream().anyMatch(l->l.flow()!=lanes.get(0).flow()))
            throw new IllegalArgumentException("自由匝道需要单向 1 或 2 车道截面");
    }
    public FreeRampDraft withStartTerminal(TerminalSpec v){return new FreeRampDraft(alignmentId,v,endTerminal,waypoints,profile,structure,clearance,autoElevation,reverseFlow);}
    public FreeRampDraft withEndTerminal(TerminalSpec v){return new FreeRampDraft(alignmentId,startTerminal,v,waypoints,profile,structure,clearance,autoElevation,reverseFlow);}
    public FreeRampDraft withWaypoints(List<RampWaypoint> v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,v,profile,structure,clearance,autoElevation,reverseFlow);}
    public FreeRampDraft withProfile(CrossSection v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,v,structure,clearance,autoElevation,reverseFlow);}
    public FreeRampDraft withStructure(RoadGraph.Structure v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,profile,v,clearance,autoElevation,reverseFlow);}
    public FreeRampDraft withClearance(double v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,profile,structure,v,autoElevation,reverseFlow);}
    public FreeRampDraft withAutoElevation(boolean v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,profile,structure,clearance,v,reverseFlow);}
    public FreeRampDraft withReverseFlow(boolean v){return new FreeRampDraft(alignmentId,startTerminal,endTerminal,waypoints,profile,structure,clearance,autoElevation,v);}
}
