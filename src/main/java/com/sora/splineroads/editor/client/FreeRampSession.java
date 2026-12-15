package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Authored draft state. Generated curve knots never become player waypoints. */
final class FreeRampSession {
    enum Stage { PICK_START, ROUTING, DRAFT_TUNING, COMMITTED }
    private Stage stage=Stage.PICK_START;
    private UUID alignmentId=UUID.randomUUID();
    private TerminalSpec start,end;
    private final List<RampWaypoint> waypoints=new ArrayList<>();
    private final List<RampWaypoint> waypointView=Collections.unmodifiableList(waypoints);
    private CrossSection profile=standardProfile(1);
    private RoadGraph.Structure structure=RoadGraph.Structure.AUTO;
    private double clearance=5;
    private boolean autoElevation=true,reverseFlow;
    private record Snapshot(Stage stage,UUID id,TerminalSpec start,TerminalSpec end,List<RampWaypoint> points,
            CrossSection profile,RoadGraph.Structure structure,double clearance,boolean autoElevation,boolean reverseFlow) {}
    private final Deque<Snapshot> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private boolean gesture,gestureSaved;
    private Snapshot snapshot(){return new Snapshot(stage,alignmentId,start,end,List.copyOf(waypoints),profile,structure,clearance,autoElevation,reverseFlow);}
    private void restore(Snapshot value){stage=value.stage();alignmentId=value.id();start=value.start();end=value.end();waypoints.clear();waypoints.addAll(value.points());profile=value.profile();structure=value.structure();clearance=value.clearance();autoElevation=value.autoElevation();reverseFlow=value.reverseFlow();}
    private void remember(){
        if(gesture&&gestureSaved)return;
        var value=snapshot();if(!value.equals(undo.peekLast()))undo.addLast(value);
        while(undo.size()>50)undo.removeFirst();redo.clear();if(gesture)gestureSaved=true;
    }
    void beginGesture(){gesture=true;gestureSaved=false;}
    void endGesture(){gesture=gestureSaved=false;}
    /** One player edit may also normalize an inferred terminal; both belong to the same undo step. */
    void editGesture(Runnable edit){
        boolean nested=gesture;if(!nested)beginGesture();
        try{edit.run();}finally{if(!nested)endGesture();}
    }
    boolean undo(){if(undo.isEmpty())return false;endGesture();redo.addLast(snapshot());restore(undo.removeLast());return true;}
    boolean redo(){if(redo.isEmpty())return false;endGesture();undo.addLast(snapshot());restore(redo.removeLast());return true;}
    private void emptyDraft(){stage=Stage.PICK_START;alignmentId=UUID.randomUUID();start=end=null;waypoints.clear();}

    Stage stage(){return stage;}
    UUID alignmentId(){return alignmentId;}
    TerminalSpec start(){return start;}
    TerminalSpec end(){return end;}
    List<RampWaypoint> waypoints(){return waypointView;}
    CrossSection profile(){return profile;}
    RoadGraph.Structure structure(){return structure;}
    double clearance(){return clearance;}
    boolean autoElevation(){return autoElevation;}
    boolean reverseFlow(){return reverseFlow;}
    boolean tuning(){return stage==Stage.DRAFT_TUNING;}
    void reset(){emptyDraft();undo.clear();redo.clear();endGesture();}
    void begin(TerminalSpec terminal){
        if(stage!=Stage.PICK_START)throw new IllegalStateException("起点已经选定");
        remember();start=Objects.requireNonNull(terminal);stage=Stage.ROUTING;
    }
    void append(RampWaypoint point){
        if(stage!=Stage.ROUTING)throw new IllegalStateException("当前不是绘制阶段");
        remember();waypoints.add(Objects.requireNonNull(point));
    }
    void finish(TerminalSpec terminal){
        if(stage!=Stage.ROUTING)throw new IllegalStateException("当前不是绘制阶段");
        remember();end=Objects.requireNonNull(terminal);stage=Stage.DRAFT_TUNING;
    }
    void finishLast(){
        if(waypoints.isEmpty())throw new IllegalArgumentException("点击终点，或先添加一个途径点");
        finishLast(waypoints.get(waypoints.size()-1).position());
    }
    /** The view supplies world Y when the authored last point stores a relative offset. */
    void finishLast(Point3 worldPosition){
        if(waypoints.isEmpty())throw new IllegalArgumentException("点击终点，或先添加一个途径点");
        finish(free(worldPosition));waypoints.remove(waypoints.size()-1);
    }
    /** Escape retreats one phase. Right click while routing removes exactly one authored point. */
    void back(){
        remember();
        if(stage==Stage.DRAFT_TUNING){end=null;stage=Stage.ROUTING;}
        else if(stage==Stage.ROUTING&&!waypoints.isEmpty())waypoints.remove(waypoints.size()-1);
        else emptyDraft();
    }
    void committing(){if(!tuning())throw new IllegalStateException("请先完成匝道草稿");stage=Stage.COMMITTED;}
    void failed(){if(stage==Stage.COMMITTED)stage=Stage.DRAFT_TUNING;}
    void terminal(boolean first,TerminalSpec value){remember();if(first)start=Objects.requireNonNull(value);else end=Objects.requireNonNull(value);}
    void waypoint(int index,RampWaypoint value){remember();waypoints.set(index,Objects.requireNonNull(value));}
    void insert(int index,RampWaypoint value){remember();waypoints.add(index,Objects.requireNonNull(value));}
    void remove(int index){remember();waypoints.remove(index);}
    void profile(CrossSection value){remember();profile=Objects.requireNonNull(value);}
    void structure(RoadGraph.Structure value){remember();structure=Objects.requireNonNull(value);}
    void clearance(double value){if(!Double.isFinite(value)||value<=0)throw new IllegalArgumentException("净空应大于 0 米");remember();clearance=value;}
    void autoElevation(boolean value){remember();autoElevation=value;}
    void reverseFlow(boolean value){
        remember();reverseFlow=value;
        // Only the arrival end can request opposite host flow. The newly outgoing
        // terminal must not retain a hidden arrival-only option after reversing A/B.
        if(!value&&start!=null)start=start.withOppositeFlow(false);
        if(value&&end!=null)end=end.withOppositeFlow(false);
    }
    FreeRampDraft draft(TerminalSpec temporaryEnd){
        if(start==null)throw new IllegalArgumentException("请先选择起点");
        return new FreeRampDraft(alignmentId,start,end==null?Objects.requireNonNull(temporaryEnd):end,
                waypoints,profile,structure,clearance,autoElevation,reverseFlow);
    }
    FreeRampDraft draft(){return draft(end);}
    void open(FreeRampDraft value){
        undo.clear();redo.clear();endGesture();install(value);
    }
    /** A preview echo must not erase the player's undo stack for this same authored draft. */
    void refreshPreview(FreeRampDraft value){
        if(!alignmentId.equals(value.alignmentId())){open(value);return;}
        install(value);
    }
    private void install(FreeRampDraft value){
        alignmentId=value.alignmentId();start=value.startTerminal();end=value.endTerminal();
        waypoints.clear();waypoints.addAll(value.waypoints());profile=value.profile();structure=value.structure();
        clearance=value.clearance();autoElevation=value.autoElevation();reverseFlow=value.reverseFlow();stage=Stage.DRAFT_TUNING;
    }
    static TerminalSpec free(Point3 point){return new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,point,null);}
    static CrossSection standardProfile(int lanes){
        String id="r"+lanes;
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();
    }
}
