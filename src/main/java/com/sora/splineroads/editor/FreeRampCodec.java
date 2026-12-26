package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.ArrayList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Lossless authored data shared by the editor, network, history and world save. */
public final class FreeRampCodec {
    public static final int VERSION = 1;

    public static CompoundTag write(FreeRampDraft draft) {
        var tag = new CompoundTag();
        tag.putInt("Version", VERSION);
        tag.putUUID("Alignment", draft.alignmentId());
        tag.put("StartTerminal", writeTerminal(draft.startTerminal()));
        tag.put("EndTerminal", writeTerminal(draft.endTerminal()));
        var points = new ListTag();
        for (var point : draft.waypoints()) {
            var value = GraphStorage.point(point.position());
            value.putString("ElevationMode", point.elevationMode().name());
            value.putDouble("Tension", point.tension());
            points.add(value);
        }
        tag.put("Waypoints", points);
        var profile = new CompoundTag();
        GraphStorage.writeProfile(profile, draft.profile());
        tag.put("Profile", profile);
        tag.putString("Structure", draft.structure().name());
        tag.putDouble("Clearance", draft.clearance());
        tag.putBoolean("AutoElevation", draft.autoElevation());
        tag.putBoolean("ReverseFlow", draft.reverseFlow());
        if(!draft.surfaceFrames().isEmpty()){
            var frames=new ListTag();
            for(var frame:draft.surfaceFrames()){
                var item=new CompoundTag();item.putDouble("Station",frame.station());
                item.putDouble("GradientX",frame.gradientX());item.putDouble("GradientZ",frame.gradientZ());
                if(frame.jointReach()>0)item.putDouble("JointReach",frame.jointReach());
                frames.add(item);
            }
            tag.put("SurfaceFrames",frames);
        }
        return tag;
    }

    public static FreeRampDraft read(CompoundTag tag) {
        if (tag.getInt("Version") != VERSION || !tag.hasUUID("Alignment"))
            throw new IllegalArgumentException("自由匝道草稿格式无效，请重新打开编辑器");
        var saved = tag.getList("Waypoints", Tag.TAG_COMPOUND);
        if (saved.size() > 512) throw new IllegalArgumentException("自由匝道途径点超过单次编辑预算");
        var points = new ArrayList<RampWaypoint>();
        for (var item : saved) {
            var point = (CompoundTag) item;
            points.add(new RampWaypoint(GraphStorage.point(point),
                    ElevationMode.valueOf(point.getString("ElevationMode")), point.getDouble("Tension")));
        }
        var draft = new FreeRampDraft(tag.getUUID("Alignment"),
                readTerminal(tag.getCompound("StartTerminal")), readTerminal(tag.getCompound("EndTerminal")),
                points, GraphStorage.readProfile(tag.getCompound("Profile")),
                RoadGraph.Structure.valueOf(tag.getString("Structure")), tag.getDouble("Clearance"),
                tag.getBoolean("AutoElevation"), tag.getBoolean("ReverseFlow"));
        var frames=tag.getList("SurfaceFrames",Tag.TAG_COMPOUND);
        if(frames.size()>32768)throw new IllegalArgumentException("匝道路面帧超过保存预算");
        if(!frames.isEmpty())draft=draft.withSurfaceFrames(frames.stream().map(item->{var frame=(CompoundTag)item;
            return new FreeRampDraft.SurfaceFrame(frame.getDouble("Station"),frame.getDouble("GradientX"),frame.getDouble("GradientZ"),frame.getDouble("JointReach"));}).toList());
        return draft;
    }

    public static CompoundTag writeTerminal(TerminalSpec terminal) {
        var tag = new CompoundTag();
        tag.putString("Kind", terminal.kind().name());
        if (terminal.hostRoadId() != null) tag.putUUID("HostRoad", terminal.hostRoadId());
        if (terminal.hostAlignmentId() != null) tag.putUUID("HostAlignment", terminal.hostAlignmentId());
        tag.putDouble("HostStation", terminal.hostStation());
        if (terminal.laneId() != null) tag.putString("Lane", terminal.laneId());
        tag.putInt("Side", terminal.side());
        tag.putString("TaperMode", terminal.taperMode().name());
        tag.putBoolean("OppositeFlow", terminal.oppositeFlow());
        tag.putString("Divider", terminal.divider().name());
        tag.putDouble("TaperLength", terminal.taperLength());
        tag.putDouble("NoseGuardLength", terminal.noseGuardLength());
        if (terminal.freePosition() != null) tag.put("Position", GraphStorage.point(terminal.freePosition()));
        if (terminal.snapNodeId() != null) tag.putUUID("SnapNode", terminal.snapNodeId());
        return tag;
    }

    public static TerminalSpec readTerminal(CompoundTag tag) {
        return new TerminalSpec(TerminalKind.valueOf(tag.getString("Kind")),
                tag.hasUUID("HostRoad") ? tag.getUUID("HostRoad") : null,
                tag.hasUUID("HostAlignment") ? tag.getUUID("HostAlignment") : null,
                tag.getDouble("HostStation"), tag.getString("Lane"), tag.getInt("Side"),
                TaperMode.valueOf(tag.getString("TaperMode")), tag.getDouble("TaperLength"),
                tag.getDouble("NoseGuardLength"), tag.contains("Position") ? GraphStorage.point(tag.getCompound("Position")) : null,
                tag.hasUUID("SnapNode") ? tag.getUUID("SnapNode") : null,tag.getBoolean("OppositeFlow"),
                tag.contains("Divider")?TerminalDivider.valueOf(tag.getString("Divider")):TerminalDivider.DOUBLE_YELLOW);
    }

    private FreeRampCodec() {}
}
