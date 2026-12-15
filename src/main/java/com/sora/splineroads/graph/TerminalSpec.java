package com.sora.splineroads.graph;

import java.util.Objects;
import java.util.UUID;

/** Host station is paintPhase + local ribbon distance, so splitting never changes it. */
public record TerminalSpec(TerminalKind kind, UUID hostRoadId, UUID hostAlignmentId,
        double hostStation, String laneId, int side, TaperMode taperMode,
        double taperLength, double noseGuardLength, Point3 freePosition, UUID snapNodeId, boolean oppositeFlow, TerminalDivider divider) {
    public static final double DEFAULT_GUARD=14;
    public TerminalSpec(TerminalKind kind, UUID hostRoadId, UUID hostAlignmentId,
            double hostStation, String laneId, int side, TaperMode taperMode,
            double taperLength, double noseGuardLength, Point3 freePosition, UUID snapNodeId) {
        this(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,snapNodeId,false);
    }
    public TerminalSpec(TerminalKind kind, UUID hostRoadId, UUID hostAlignmentId,
            double hostStation, String laneId, int side, TaperMode taperMode,
            double taperLength, double noseGuardLength, Point3 freePosition, UUID snapNodeId, boolean oppositeFlow) {
        this(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,snapNodeId,oppositeFlow,TerminalDivider.DOUBLE_YELLOW);
    }
    public TerminalSpec {
        Objects.requireNonNull(kind); Objects.requireNonNull(taperMode); Objects.requireNonNull(freePosition); Objects.requireNonNull(divider);
        laneId=laneId==null?"":laneId;
        if (!Double.isFinite(hostStation)||!Double.isFinite(taperLength)||taperLength<=0
                ||!Double.isFinite(noseGuardLength)||noseGuardLength<0||Math.abs((long)side)>1)
            throw new IllegalArgumentException("匝道端头参数无效");
        if(kind!=TerminalKind.FREE_NODE&&hostRoadId==null&&hostAlignmentId==null)
            throw new IllegalArgumentException("接入端头缺少宿主道路");
        if(oppositeFlow&&(kind!=TerminalKind.LANE_TAPER||taperMode!=TaperMode.LANE_DROP))
            throw new IllegalArgumentException("反向汇入只适用于借道接入口");
    }
    public static TerminalSpec free(Point3 point) {
        return new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,LaneTapers.DEFAULT_LENGTH,DEFAULT_GUARD,point,null);
    }
    public TerminalSpec withKind(TerminalKind value){return new TerminalSpec(value,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,value==TerminalKind.FREE_NODE?snapNodeId:null,oppositeFlow&&value==TerminalKind.LANE_TAPER,divider);}
    public TerminalSpec withTaperMode(TaperMode value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,value,taperLength,noseGuardLength,freePosition,snapNodeId,oppositeFlow&&value==TaperMode.LANE_DROP,divider);}
    public TerminalSpec withTaperLength(double value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,value,noseGuardLength,freePosition,snapNodeId,oppositeFlow,divider);}
    public TerminalSpec withNoseGuardLength(double value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,value,freePosition,snapNodeId,oppositeFlow,divider);}
    public TerminalSpec withStation(double value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,value,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,snapNodeId,oppositeFlow,divider);}
    public TerminalSpec withPosition(Point3 value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,value,snapNodeId,oppositeFlow,divider);}
    public TerminalSpec withOppositeFlow(boolean value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,snapNodeId,value,divider);}
    public TerminalSpec withDivider(TerminalDivider value){return new TerminalSpec(kind,hostRoadId,hostAlignmentId,hostStation,laneId,side,taperMode,taperLength,noseGuardLength,freePosition,snapNodeId,oppositeFlow,value);}
    public boolean tangentLocked(){return kind==TerminalKind.LANE_TAPER||kind==TerminalKind.RAMP_FORK;}
}
