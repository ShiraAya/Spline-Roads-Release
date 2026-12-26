package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public final class GraphStorage extends SavedData {
    public final RoadGraph graph;
    final SpatialRoads spatial;
    // Only on an automatic interchange inspection's disposable planning copy.
    CycleUnderpass.PlanningGeometry inspectionGeometry;
    final RoadAccess access=new RoadAccess();
    final TollGates gates=new TollGates();
    final ParkingJobs parking=new ParkingJobs();
    final StreetZone surveys=new StreetZone();
    final ZoneJobs zones=new ZoneJobs();
    final MetroJobs metro=new MetroJobs();
    final EditHistory history = new EditHistory();
    final ConstructionJobs jobs = new ConstructionJobs();
    final BuildWorkload workload = new BuildWorkload();
    final java.util.Map<java.util.UUID,java.util.List<TerrainEdits.Delta>> terrain=new java.util.HashMap<>();
    java.util.UUID lastTerrainTransaction;
    private boolean recovered;
    private net.minecraft.server.MinecraftServer historyServer;
    final Map<UUID,RoadMapNetwork.Fingerprint> mapContent=new HashMap<>();
    private UUID mapWorld;
    UUID mapIdentity(){if(mapWorld==null){mapWorld=UUID.randomUUID();setDirty();}return mapWorld;}
    private GraphStorage(RoadGraph graph) { this(graph,null); }
    private GraphStorage(RoadGraph graph,SpatialRoads source) {
        this.graph = graph;
        spatial = new SpatialRoads();
        // Restore the complete topology before deriving lane joins. Replaying
        // every saved work section separately repeatedly rebuilds the same
        // junctions and long ramp alignments while entering a large world.
        if(source==null)spatial.installAll(graph.edges().stream().map(edge->graph.segment(edge.id())).toList());
        else spatial.replaceGeometry(List.of(),graph.edges().stream().map(edge->source.get(edge.id())).toList());
        spatial.refreshGuides();
    }

    GraphStorage planningArea(java.util.Collection<SpatialRoads.Geometry> geometry){
        var ids=new java.util.HashSet<java.util.UUID>();
        for(var g:geometry)for(long chunk:g.chunks())ids.addAll(spatial.in(chunk));
        return new GraphStorage(RoadGraph.restore(graph.revision(),ids.stream().map(graph::segment).toList()),spatial);
    }
    private GraphStorage(GraphStorage live){
        graph=live.graph.planningCopy();
        spatial=live.spatial.planningCopy();
        terrain.putAll(live.terrain);
    }
    GraphStorage planningCopy(){return new GraphStorage(this);}

    static GraphStorage stored(ServerLevel level) {
        var store=level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(() -> new GraphStorage(new RoadGraph()), (data, registries) -> GraphStorage.read(data)), "splineroads_graph");
        store.historyServer=level.getServer();
        return store;
    }
    public static GraphStorage in(ServerLevel level) {
        var store=stored(level);
        if(!store.recovered){
            store.recovered=true;
            try{
                TerrainJournal.recover(level,store);
            }catch(RuntimeException ex){store.recovered=false;throw ex;}
        }
        ContinuousCollision.bind(level,store.spatial);
        return store;
    }

    public static CompoundTag point(Point3 p) {
        CompoundTag data = new CompoundTag();
        data.putDouble("X", p.x()); data.putDouble("Y", p.y()); data.putDouble("Z", p.z());
        return data;
    }

    public static Point3 point(CompoundTag t) {
        for (String key : new String[]{"X", "Y", "Z"}) {
            if (!t.contains(key, Tag.TAG_DOUBLE)) throw new IllegalArgumentException("坐标字段缺失");
        }
        return new Point3(t.getDouble("X"), t.getDouble("Y"), t.getDouble("Z"));
    }

    // The graph and its undo history often share immutable forms. Keep the NBT arrays independently writable.
    private static final com.google.common.cache.LoadingCache<RoadForm,byte[]> encodedForms =
            com.google.common.cache.CacheBuilder.newBuilder().weakKeys().maximumWeight(16L << 20)
                    .weigher((RoadForm form, byte[] bytes) -> Math.max(64, bytes.length))
                    .build(com.google.common.cache.CacheLoader.from(RoadForm::encode));

    public static CompoundTag writeSegment(RoadGraph.Segment s) {
        var t = new CompoundTag();
        var e = s.edge();
        if(e.freeRamp()!=null)t.put("FreeRampDraft",FreeRampCodec.write(e.freeRamp()));
        if(e.rampOptions()!=null){
            var options=new CompoundTag();options.putString("Exit",e.rampOptions().exit().name());options.putString("Entry",e.rampOptions().entry().name());
            options.putString("Connection",e.rampOptions().connection().name());t.put("RampDefinition",options);
        }
        t.putUUID("Id", e.id()); t.putUUID("Owner", e.owner());
        if(e.toll()!=null){var piece=e.toll();var data=toll(piece.config());data.putString("Zone",piece.zone().name());data.putDouble("From",piece.from());data.putDouble("To",piece.to());data.putBoolean("Inline",piece.inline());data.putDouble("ApproachA",piece.approachA());
            if(!piece.axis().isEmpty()){var axis=new ListTag();for(var c:piece.axis()){var curve=new CompoundTag();curve.put("Start",point(c.start()));curve.put("Out",point(c.out()));curve.put("In",point(c.in()));curve.put("End",point(c.end()));axis.add(curve);}data.put("Axis",axis);}t.put("Station",data);}
        if(!e.alignment().equals(e.id()))t.putUUID("Alignment",e.alignment());
        t.putUUID("From", e.start()); t.putUUID("To", e.end());t.putUUID("StartPort",e.startPort());t.putUUID("EndPort",e.endPort());
        if(!s.start().rules().isEmpty())t.put("StartTurns",turns(s.start().rules()));if(!s.end().rules().isEmpty())t.put("EndTurns",turns(s.end().rules()));
        if(s.start().mainPort()!=null)t.putUUID("StartMainPort",s.start().mainPort());
        if(s.start().oneSide())t.putBoolean("StartOneSide",true);
        if(s.start().curveCut())t.putBoolean("StartCurveCut",true);
        if(s.end().mainPort()!=null)t.putUUID("EndMainPort",s.end().mainPort());
        if(s.end().oneSide())t.putBoolean("EndOneSide",true);
        if(s.end().curveCut())t.putBoolean("EndCurveCut",true);
        if(!s.start().furniture().isEmpty())t.put("StartFurniture",furniture(s.start().furniture()));
        if(!s.end().furniture().isEmpty())t.put("EndFurniture",furniture(s.end().furniture()));
        if(s.start().socket()!=null)t.put("StartSocket",socket(s.start().socket()));
        if(s.end().socket()!=null)t.put("EndSocket",socket(s.end().socket()));
        if(!s.start().signals().equals(TrafficSignals.NONE))t.put("StartSignal",signals(s.start().signals()));
        if(!s.end().signals().equals(TrafficSignals.NONE))t.put("EndSignal",signals(s.end().signals()));
        t.put("Start", point(s.start().position())); t.put("End", point(s.end().position()));
        t.put("Out", point(e.out())); t.put("In", point(e.in()));
        writeProfile(t,e.profile());
        var intervals=new ListTag();
        e.profile().markings().forEach((key,style)->{
            if(style.ranges().isEmpty())return;
            var row=new CompoundTag();row.putString("Key",key);var list=new ListTag();
            for(var range:style.ranges()){
                var value=new CompoundTag();value.putDouble("From",range.from());value.putDouble("To",range.to());
                value.putString("Pattern",range.pattern().name());list.add(value);
            }
            row.put("Ranges",list);intervals.add(row);
        });
        if(!intervals.isEmpty())t.put("DividerRanges",intervals);
        if(!e.tapers().isEmpty()){
            var items=new ListTag();
            for(var span:e.tapers()){
                var v=new CompoundTag();v.putUUID("Id",span.id());v.putString("Lane",span.lane());v.putString("Receiver",span.receiver());
                v.putDouble("From",span.from());v.putDouble("To",span.to());v.putDouble("Begin",span.begin());v.putDouble("End",span.end());if(span.temporary()){v.putDouble("Closed",span.closedAt());v.putDouble("Reopen",span.reopenAt());}if(span.painted())v.putBoolean("Painted",true);
                if(span.shoulder()||span.separateOuter()){v.putDouble("OuterBegin",span.outerBegin());v.putDouble("OuterEnd",span.outerEnd());}items.add(v);
            }
            t.put("LaneTapers",items);
        }
        if(e.form()!=null)t.putByteArray("RoadForm",encodedForms.getUnchecked(e.form()).clone());
        if(e.interchange()!=null){
            var piece=e.interchange();var data=new CompoundTag();data.putUUID("Group",piece.group());data.putString("Style",piece.style().name());data.putString("Name",piece.name());data.putInt("Order",piece.order());data.putInt("TerminalFlags",piece.terminalFlags());
            var knots=new ListTag();for(var k:piece.knots()){var knot=point(k.point());knot.putDouble("Width",k.width());knots.add(knot);}
            data.put("Knots",knots);
            if(!piece.reference().isEmpty()){
                var original=new ListTag();for(var k:piece.reference()){var knot=point(k.point());knot.putDouble("Width",k.width());original.add(knot);}data.put("Reference",original);
            }
            if(piece.startRight()!=null){data.put("StartRight",point(piece.startRight()));data.put("EndRight",point(piece.endRight()));}
            t.put("InterchangePiece",data);
        }
        if(!e.cycleSpans().isEmpty()){
            var cycles=new ListTag();for(var span:e.cycleSpans()){
                var v=new CompoundTag();v.putString("Band",span.band());v.putDouble("Left",span.left());v.putDouble("Right",span.right());
                v.putDouble("Start",span.start());v.putDouble("From",span.from());v.putDouble("To",span.to());v.putDouble("End",span.end());v.putDouble("Drop",span.drop());cycles.add(v);
            }
            t.put("CyclePassages",cycles);
        }
        if(!e.crossings().isEmpty()){
            var list=new ListTag();for(var c:e.crossings()){
                var t1=point(c.origin());t1.putUUID("Peer",c.peer());t1.putDouble("From",c.from());t1.putDouble("To",c.to());
                t1.putDouble("GX",c.gx());t1.putDouble("GZ",c.gz());t1.putDouble("Approach",c.approach());
                var markers=new ListTag();for(var m:c.markers()){
                    var marker=point(m.foot());marker.putDouble("DX",m.rightX());marker.putDouble("DZ",m.rightZ());markers.add(marker);
                }
                t1.put("Markers",markers);list.add(t1);
            }
            t.put("RailCrossings",list);
        }
        if(!e.streetLights().isEmpty()){
            var lamps=new ListTag();
            for(var site:e.streetLights()){
                var lamp=point(site.foot());lamp.putInt("Style",site.style());lamp.putBoolean("Bracket",site.bracket());lamp.putDouble("DX",site.inward().x());lamp.putDouble("DZ",site.inward().z());
                if(site.origin()!=null)lamp.put("Origin",point(site.origin()));
                if(site.forced())lamp.putBoolean("Forced",true);
                lamps.add(lamp);
            }
            t.put("StreetLights",lamps);
        }
        if(!e.gantries().isEmpty()){var items=new ListTag();for(var g:e.gantries())items.add(gantry(g));t.put("Gantries",items);}
        if(e.supports().runLength()>0){
            t.putDouble("BridgeOffset",e.supports().offset());t.putDouble("BridgeLength",e.supports().runLength());
        }
        if(e.supports().resolved()){
            var list=new ListTag();
            for(var pier:e.supports().piers()){
                var data=point(pier.soffit());data.putDouble("Station",pier.station());data.putDouble("Floor",pier.floor());
                data.putDouble("RightX",pier.rightX());data.putDouble("RightZ",pier.rightZ());data.putDouble("Reach",pier.reach());data.putBoolean("Single",pier.single());if(pier.capOffset()!=0)data.putDouble("CapOffset",pier.capOffset());if(pier.rightFloor()!=null)data.putDouble("RightFloor",pier.rightFloor());
                if(pier.shared()!=null){
                    var frame=pier.shared();var frameTag=new CompoundTag();frameTag.putUUID("LeftRamp",frame.leftRamp());frameTag.putUUID("RightRamp",frame.rightRamp());
                    frameTag.putDouble("Left",frame.left());frameTag.putDouble("Right",frame.right());frameTag.putDouble("LeftFloor",frame.leftFloor());
                    frameTag.putDouble("RightFloor",frame.rightFloor());frameTag.putDouble("Top",frame.beamTop());data.put("SharedFrame",frameTag);
                }
                list.add(data);
            }
            t.put("BridgePiers",list);
            var spans=new ListTag();
            for(var span:e.supports().spans()){
                var item=new CompoundTag();item.putDouble("From",span.from());item.putDouble("To",span.to());
                item.putBoolean("Left",span.left());item.putBoolean("Right",span.right());spans.add(item);
            }
            if(!spans.isEmpty())t.put("BridgeSpans",spans);
        }
        if(e.excavation().resolved()){
            var spans=new ListTag();
            for(var s1:e.excavation().spans()){
                var data=new CompoundTag();data.putDouble("From",s1.from());data.putDouble("To",s1.to());data.putDouble("Clearance",s1.clearance());
                data.putDouble("Left",s1.left());data.putDouble("Right",s1.right());data.putBoolean("Roof",s1.roof());spans.add(data);
            }
            t.put("ExcavationSpans",spans);
        }
        t.putDouble("Clearance", e.clearance());t.putDouble("PaintPhase",e.paintPhase());
        t.putString("Structure",e.structure().name());t.putBoolean("TerrainWork",e.terrainWork());
        t.put("LeftBoundary",policy(e.leftBoundary()));t.put("RightBoundary",policy(e.rightBoundary()));
        if(!e.rail().sources().isEmpty()){
            ListTag ids=new ListTag();for(String source:e.rail().sources())ids.add(StringTag.valueOf(source));
            t.put("Rails",ids);long[] xyz=new long[3*e.rail().points().size()];int i=0;
            for(var p:e.rail().points()){xyz[i++]=Double.doubleToLongBits(p.x());xyz[i++]=Double.doubleToLongBits(p.y());xyz[i++]=Double.doubleToLongBits(p.z());}
            t.putLongArray("RailSamples",xyz);t.put("RailFittings",fittings(e.rail().fittings()));
            if(e.rail().tracks().size()>1){
                var tracks=new ListTag();for(var track:e.rail().tracks()){
                    var saved=new CompoundTag();var sources=new ListTag();for(var source:track.sources())sources.add(StringTag.valueOf(source));
                    saved.put("Sources",sources);saved.putLongArray("Points",coordinates(track.points()));tracks.add(saved);
                }t.put("Tracks",tracks);
            }
        }
        return t;
    }

    private static int[] counts(TollStation.Direction d){return new int[]{d.a(),d.b(),d.etc(),d.manual()};}
    private static TollStation.Direction counts(int[] data){
        if(data.length!=4)throw new IllegalArgumentException("收费站方向参数缺失");
        return new TollStation.Direction(data[0],data[1],data[2],data[3]);
    }
    public static CompoundTag toll(TollStation.Config c){
        var t=new CompoundTag();t.putString("Name",c.name());t.putBoolean("TwoWay",c.twoWay());t.putBoolean("Reverse",c.reverse());
        t.putBoolean("Left",c.left());t.putBoolean("Highway",c.highway());t.putInt("Charged",c.charged());t.putBoolean("AutomaticGate",c.automatic());
        t.putDouble("Lane",c.lane());t.putDouble("Passage",c.passage());t.putDouble("Height",c.height());
        t.putIntArray("Forward",counts(c.forward()));t.putIntArray("Backward",counts(c.backward()));return t;
    }
    public static TollStation.Config toll(CompoundTag t){
        return new TollStation.Config(t.getString("Name"),t.getBoolean("TwoWay"),t.getBoolean("Reverse"),t.getBoolean("Left"),t.getBoolean("Highway"),
            counts(t.getIntArray("Forward")),counts(t.getIntArray("Backward")),t.getInt("Charged"),t.getDouble("Lane"),t.getDouble("Passage"),t.getDouble("Height"),t.getBoolean("AutomaticGate"));
    }
    public static CompoundTag fixtureEdit(JunctionFurniture.Edit edit){
        var tag=new CompoundTag();tag.put("Offset",point(edit.offset()));tag.putBoolean("Hidden",edit.hidden());tag.putInt("Rotation",edit.rotation());
        var words=new CompoundTag();edit.words().forEach(words::putString);tag.put("Words",words);return tag;
    }
    public static JunctionFurniture.Edit fixtureEdit(CompoundTag tag){
        var data=tag.getCompound("Words");var words=new HashMap<String,String>();
        data.getAllKeys().forEach(key->words.put(key,data.getString(key)));
        return new JunctionFurniture.Edit(point(tag.getCompound("Offset")),tag.getBoolean("Hidden"),words,tag.getInt("Rotation"));
    }
    private static ListTag furniture(Map<JunctionFurniture.Key,JunctionFurniture.Edit> values){
        var list=new ListTag();
        values.forEach((key,edit)->{var row=fixtureEdit(edit);row.putUUID("Port",key.port());row.putInt("Slot",key.slot());list.add(row);});
        return list;
    }
    private static Map<JunctionFurniture.Key,JunctionFurniture.Edit> furniture(CompoundTag tag,String name){
        var values=new HashMap<JunctionFurniture.Key,JunctionFurniture.Edit>();
        for(var entry:tag.getList(name,Tag.TAG_COMPOUND)){
            var row=(CompoundTag)entry;values.put(new JunctionFurniture.Key(row.getUUID("Port"),row.getInt("Slot")),fixtureEdit(row));
        }
        return values;
    }
    public static CompoundTag signals(TrafficSignals signal){
        var t=new CompoundTag(); t.putBoolean("On",signal.enabled()); t.putInt("Green",signal.green());
        t.putInt("Yellow",signal.yellow());t.putInt("AllRed",signal.allRed());t.putInt("Offset",signal.offset());
        var ports=new ListTag();
        signal.mounts().forEach((id,m)->{var p=new CompoundTag();p.putUUID("Port",id);p.putInt("Phase",m.phase());p.putDouble("Meters",m.meters());p.putBoolean("Crossing",m.crossing());
            if(m.installation()!=null){p.put("SignalHead",point(m.installation().head()));p.put("MastFoot",point(m.installation().foot()));
                var walk=new ListTag();for(var pedestal:m.installation().pedestrians()){
                    var data=new CompoundTag();data.put("Foot",point(pedestal.foot()));data.put("Front",point(pedestal.front()));data.putBoolean("Shared",pedestal.shared());if(pedestal.mastPort()!=null)data.putUUID("MastPort",pedestal.mastPort());walk.add(data);
                }
                if(!walk.isEmpty())p.put("WalkMasts",walk);
            }
            var lanes=new ListTag();m.leftLanes().forEach(lane->lanes.add(StringTag.valueOf(lane)));p.put("LeftLanes",lanes);ports.add(p);});
        t.put("Mounts",ports);return t;
    }
    public static TrafficSignals signals(CompoundTag t){
        if(t.isEmpty())return TrafficSignals.NONE;
        var mounts=new java.util.HashMap<java.util.UUID,TrafficSignals.Mount>();
        for(var row:t.getList("Mounts",Tag.TAG_COMPOUND)){
            var p=(CompoundTag)row;
            if(mounts.put(p.getUUID("Port"),new TrafficSignals.Mount(p.getInt("Phase"),p.getDouble("Meters"),!p.contains("Crossing")||p.getBoolean("Crossing"),p.getList("LeftLanes",Tag.TAG_STRING).stream().map(Tag::getAsString).collect(java.util.stream.Collectors.toSet()),
                    p.contains("SignalHead")&&p.contains("MastFoot")?new TrafficSignals.Installation(point(p.getCompound("SignalHead")),point(p.getCompound("MastFoot")),p.getList("WalkMasts",Tag.TAG_COMPOUND).stream().map(v->{var mast=(CompoundTag)v;return new TrafficSignals.Pedestal(point(mast.getCompound("Foot")),point(mast.getCompound("Front")),mast.getBoolean("Shared"),mast.hasUUID("MastPort")?mast.getUUID("MastPort"):null);}).toList()):null))!=null)
                throw new IllegalArgumentException("信号灯入口重复");
        }
        return new TrafficSignals(t.getBoolean("On"),t.getInt("Green"),t.getInt("Yellow"),t.getInt("AllRed"),t.getInt("Offset"),mounts);
    }
    public static ListTag lanePanels(java.util.Map<String,Gantries.LanePanel> lanes){
        var result=new ListTag();lanes.forEach((id,p)->{
            var row=new CompoundTag();row.putString("Lane",id);row.putString("Vehicle",p.vehicle());row.putString("Translation",p.translation());
            row.putString("Maximum",p.maximum());row.putString("Minimum",p.minimum());row.putBoolean("Closed",p.closed());result.add(row);
        });return result;
    }
    static java.util.Map<String,Gantries.LanePanel> lanePanels(CompoundTag input){
        var result=new java.util.HashMap<String,Gantries.LanePanel>();
        for(var item:input.getList("Lanes",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;var p=new Gantries.LanePanel(row.getString("Vehicle"),row.getString("Translation"),row.getString("Maximum"),row.getString("Minimum"),row.getBoolean("Closed"));
            if(result.put(row.getString("Lane"),p)!=null)throw new IllegalArgumentException("重复的标牌车道");
        }return result;
    }
    public static ListTag guideLegends(Map<String,GuideSigns.Legend> legends){
        var result=new ListTag();
        legends.forEach((id,legend)->{
            var row=new CompoundTag();row.putString("Id",id);
            legend.words().forEach((key,word)->row.putString(key.name(),word));
            row.putBoolean("HideNumber",!legend.number());row.putBoolean("HideRoadName",!legend.roadName());row.putBoolean("HideExit",!legend.exit());row.putBoolean("HideDistance",!legend.distance());result.add(row);
        });
        return result;
    }
    public static Map<String,GuideSigns.Legend> guideLegends(CompoundTag t){
        var result=new HashMap<String,GuideSigns.Legend>();var list=t.getList("Legends",Tag.TAG_COMPOUND);
        if(list.size()>64)throw new IllegalArgumentException("标牌文字分组过多");
        for(var item:list){
            var row=(CompoundTag)item;var words=new EnumMap<GuideSigns.Field,String>(GuideSigns.Field.class);
            for(var field:GuideSigns.Field.values())if(row.contains(field.name(),Tag.TAG_STRING))words.put(field,row.getString(field.name()));
            var legend=new GuideSigns.Legend(words,!row.getBoolean("HideNumber"),!row.getBoolean("HideRoadName"),!row.getBoolean("HideExit"),!row.getBoolean("HideDistance"));
            if(result.put(row.getString("Id"),legend)!=null)throw new IllegalArgumentException("标牌文字分组重复");
        }
        return result;
    }
    public static CompoundTag facilityPose(FacilityTransform.Pose pose){
        var tag=new CompoundTag();tag.put("Offset",point(pose.offset()));tag.putInt("Rotation",pose.rotation());return tag;
    }
    public static FacilityTransform.Pose facilityPose(CompoundTag tag){
        return new FacilityTransform.Pose(tag.contains("Offset")?point(tag.getCompound("Offset")):new Point3(0,0,0),tag.getInt("Rotation"));
    }
    public static CompoundTag gantry(Gantries.Gantry g){
        var t=new CompoundTag();t.putUUID("Id",g.id());t.put("Anchor",point(g.anchor()));t.putString("Kind",g.kind().name());
        t.put("Advance",gantryOptions(g.advance()));
        if(g.sidewalkFeet())t.putBoolean("SidewalkFeet",true);
        t.put("Pose",facilityPose(g.pose()));
        if(g.branches()!=0)t.putInt("Branches",g.branches());
        if(g.post()!=null){
            t.putDouble("PostX",g.post().rightX());t.putDouble("PostZ",g.post().rightZ());t.putBoolean("PostHidden",g.post().hidden());
            var paving=new ListTag();for(var face:g.post().pavement()){
                var triangle=new CompoundTag();triangle.put("A",point(face.a()));triangle.put("B",point(face.b()));triangle.put("C",point(face.c()));paving.add(triangle);
            }
            t.put("PostPavement",paving);
        }
        var branches=new ListTag();
        for(var branch:g.routes()){
            var row=new CompoundTag();row.putString("Id",branch.id());row.putInt("Side",branch.side());row.putString("Form",branch.form().name());row.putString("Lane",branch.lane());branches.add(row);
        }
        if(!branches.isEmpty())t.put("GuideBranches",branches);
        if(!g.legends().isEmpty())t.put("Legends",guideLegends(g.legends()));
        t.put("Lanes",lanePanels(g.lanes()));t.putDouble("Height",g.clearance());t.putString("Text",g.text());t.putString("Sub",g.secondary());t.putDouble("Visible",g.viewDistance());t.putBoolean("Reverse",g.reverse());return t;
    }
    public static Gantries.Gantry gantry(CompoundTag t){
        return new Gantries.Gantry(t.getUUID("Id"),point(t.getCompound("Anchor")),t.getDouble("Height"),Gantries.Kind.valueOf(t.getString("Kind")),
            t.getBoolean("Reverse"),t.getString("Text"),t.getString("Sub"),t.getDouble("Visible"),lanePanels(t),t.getInt("Branches"),t.getList("GuideBranches",Tag.TAG_COMPOUND).stream().map(item->{
                var row=(CompoundTag)item;return new GuideSigns.Branch(row.getString("Id"),row.getInt("Side"),GuideSigns.Form.valueOf(row.getString("Form")),row.getString("Lane"));
            }).toList(),guideLegends(t),t.contains("PostX")?new Gantries.ForkPost(t.getDouble("PostX"),t.getDouble("PostZ"),t.getBoolean("PostHidden"),t.getList("PostPavement",Tag.TAG_COMPOUND).stream().map(item->{
                var triangle=(CompoundTag)item;return new Gantries.PadFace(point(triangle.getCompound("A")),point(triangle.getCompound("B")),point(triangle.getCompound("C")));
            }).toList()):null,t.getBoolean("SidewalkFeet"),facilityPose(t.getCompound("Pose")),gantryOptions(t.getCompound("Advance")));
    }
    public static CompoundTag gantryOptions(AdvanceSigns.Options options){
        var tag=new CompoundTag();tag.putString("Payment",options.payment().name());tag.putString("Distance",options.distance());
        tag.putInt("Services",options.services());tag.putBoolean("LeftTraffic",options.leftTraffic());return tag;
    }
    public static AdvanceSigns.Options gantryOptions(CompoundTag tag){
        if(tag.isEmpty())return AdvanceSigns.Options.DEFAULT;
        return new AdvanceSigns.Options(AdvanceSigns.Payment.valueOf(tag.getString("Payment")),tag.getString("Distance"),tag.getInt("Services"),tag.getBoolean("LeftTraffic"));
    }
    public static void writeProfile(CompoundTag t, CrossSection profile) {
        t.putString("Profile", profile.id()); t.putInt("ProfileVersion", profile.version());
        t.putString("RoadName",profile.roadName());t.putString("RoadClass",profile.roadClass().name());t.putInt("SpeedLimit",profile.speedLimit());
        if(!profile.bridge().equals(BridgeDesign.Settings.DEFAULT)){
            var bridge=new CompoundTag();var design=profile.bridge();
            bridge.putString("Type",design.type().name());bridge.putDouble("Span",design.span());bridge.putDouble("Rise",design.rise());bridge.putDouble("MaxGrade",design.maxGrade());bridge.putDouble("Depth",design.tunnelDepth());bridge.putString("Extension",design.extension().name());
            if(design.tunnelWall())bridge.putBoolean("TunnelWall",true);
            t.put("BridgeDesign",bridge);
        }
        if(!profile.lighting().equals(StreetLights.Config.OFF)){
            t.putBoolean("WalkLamps",profile.lighting().sidewalk());t.putString("LampSide",profile.lighting().side().name());t.putDouble("LampSpacing",profile.lighting().spacing());
        }
        if(profile.medianConversion()!=CrossSection.MedianConversion.OFF)t.putString("MedianConversion",profile.medianConversion().name());
        var bands = new ListTag();
        for (var band : profile.bands()) {
            var entry = new CompoundTag();
            entry.putString("Id", band.id()); entry.putString("Kind", band.kind().name());
            entry.putString("Flow", band.direction().name()); entry.putString("Material", band.material());
            if(band.planting()!=CrossSection.Planting.NONE)entry.putString("Planting",band.planting().name());
            if(band.spacing()!=16)entry.putDouble("PlantSpacing",band.spacing());
            if(band.tactile())entry.putBoolean("Tactile",true);
            entry.putDouble("Width", band.width()); entry.putDouble("Height", band.height());
            bands.add(entry);
        }
        t.put("Bands", bands);t.putBoolean("DashedCenter",profile.dashedCenter());
        var marks=new ListTag();profile.markings().forEach((key,style)->{
            var mark=new CompoundTag();mark.putString("Key",key);mark.putString("Pattern",style.pattern().name());mark.putDouble("Width",style.width());marks.add(mark);
        });if(!marks.isEmpty())t.put("Markings",marks);
    }

    private static long[] coordinates(java.util.List<Point3> points){
        var arr=new long[3*points.size()];int k=0;for(var p:points){arr[k++]=Double.doubleToLongBits(p.x());arr[k++]=Double.doubleToLongBits(p.y());arr[k++]=Double.doubleToLongBits(p.z());}return arr;
    }
    private static java.util.List<Point3> points(long[] arr){
        if(arr.length%3!=0||arr.length>1800*3*8)throw new IllegalArgumentException("轨道采样长度无效");
        var points=new ArrayList<Point3>();for(int i=0;i<arr.length;i+=3)points.add(new Point3(Double.longBitsToDouble(arr[i]),Double.longBitsToDouble(arr[i+1]),Double.longBitsToDouble(arr[i+2])));return points;
    }
    public static CompoundTag fittings(RailFittings f){
        var t=new CompoundTag();t.putBoolean("Left",f.leftFence());t.putBoolean("Right",f.rightFence());t.putBoolean("Wire",f.catenary());
        t.putDouble("Spacing",f.spacing());t.putDouble("Height",f.wireHeight());t.putBoolean("PoleLeft",f.poleLeft());t.putString("Fence",f.fence().name());return t;
    }
    public static RailFittings fittings(CompoundTag t){
        if(t.isEmpty())return RailFittings.DEFAULT;
        return new RailFittings(t.getBoolean("Left"),t.getBoolean("Right"),t.getBoolean("Wire"),t.getDouble("Spacing"),t.getDouble("Height"),t.getBoolean("PoleLeft"),RailFittings.Fence.valueOf(t.getString("Fence")));
    }
    public static CompoundTag turn(RoadGraph.TurnKey key){
        var t=new CompoundTag();t.putUUID("From",key.from());t.putUUID("To",key.to());t.putString("Lane",key.lane());t.putString("Target",key.target());return t;
    }
    public static RoadGraph.TurnKey turn(CompoundTag t){return new RoadGraph.TurnKey(t.getUUID("From"),t.getString("Lane"),t.getUUID("To"),t.getString("Target"));}
    private static ListTag turns(java.util.Map<RoadGraph.TurnKey,Boolean> turns){
        var list=new ListTag();turns.forEach((key,enabled)->{var t=turn(key);t.putBoolean("Enabled",enabled);list.add(t);});return list;
    }
    private static java.util.Map<RoadGraph.TurnKey,Boolean> turns(ListTag list){
        var map=new java.util.HashMap<RoadGraph.TurnKey,Boolean>();for(var item:list){var t=(CompoundTag)item;map.put(turn(t),t.getBoolean("Enabled"));}return map;
    }
    private static CompoundTag socket(RoadGraph.LaneSocket s){
        var t=new CompoundTag();t.putUUID("Host",s.hostNode());t.putString("Lane",s.lane());t.putUUID("PortA",s.firstPort());t.putUUID("PortB",s.secondPort());t.putInt("Side",s.side());if(s.slowCrossing())t.putBoolean("SlowCrossing",true);if(s.fixedNode()!=null)t.putUUID("FixedNode",s.fixedNode());return t;
    }
    private static RoadGraph.LaneSocket socket(CompoundTag t,String key){
        if(!t.contains(key))return null;
        var s=t.getCompound(key);return new RoadGraph.LaneSocket(s.getUUID("Host"),s.getString("Lane"),s.getUUID("PortA"),s.getUUID("PortB"),s.getInt("Side"),s.hasUUID("FixedNode")?s.getUUID("FixedNode"):null,s.getBoolean("SlowCrossing"));
    }
    public static CompoundTag choice(LaneJunctions.Choice pick){
        var t=new CompoundTag();t.putUUID("Road",pick.road());t.putString("Lane",pick.lane());t.putInt("Side",pick.side());t.putLong("Version",pick.revision());if(pick.offset()!=0)t.putDouble("LateralOffset",pick.offset());if(!pick.road().equals(pick.alignment()))t.putUUID("Alignment",pick.alignment());return t;
    }
    static LaneJunctions.Choice choice(CompoundTag t,String key){
        if(!t.contains(key))return null;var d=t.getCompound(key);
        return new LaneJunctions.Choice(d.getUUID("Road"),d.getString("Lane"),d.getInt("Side"),d.getLong("Version"),d.hasUUID("Alignment")?d.getUUID("Alignment"):d.getUUID("Road"),d.getDouble("LateralOffset"));
    }
    public static RoadGraph.Segment readSegment(CompoundTag t) {
        var from = new RoadGraph.Node(t.getUUID("From"), point(t.getCompound("Start")),turns(t.getList("StartTurns",Tag.TAG_COMPOUND)),socket(t,"StartSocket"),signals(t.getCompound("StartSignal")),t.getBoolean("StartCurveCut"),t.getBoolean("StartOneSide"),t.hasUUID("StartMainPort")?t.getUUID("StartMainPort"):null,furniture(t,"StartFurniture"));
        var to = new RoadGraph.Node(t.getUUID("To"), point(t.getCompound("End")),turns(t.getList("EndTurns",Tag.TAG_COMPOUND)),socket(t,"EndSocket"),signals(t.getCompound("EndSignal")),t.getBoolean("EndCurveCut"),t.getBoolean("EndOneSide"),t.hasUUID("EndMainPort")?t.getUUID("EndMainPort"):null,furniture(t,"EndFurniture"));
        var profile = readProfile(t);
        var intervals=t.getList("DividerRanges",Tag.TAG_COMPOUND);
        if(!intervals.isEmpty()){
            var styles=new HashMap<>(profile.markings());
            if(intervals.size()>profile.bands().size())throw new IllegalArgumentException("局部标线超过道路分界线数量");
            for(var entry:intervals){
                var row=(CompoundTag)entry;var key=row.getString("Key");var base=styles.get(key);
                if(base==null||RoadPaint.dividerFlow(profile,key)==CrossSection.Flow.NONE)continue;
                var list=row.getList("Ranges",Tag.TAG_COMPOUND);
                if(list.size()>256)throw new IllegalArgumentException("局部标线区间过多");
                var ranges=list.stream().map(item->{var v=(CompoundTag)item;
                    return new RoadPaint.Range(v.getDouble("From"),v.getDouble("To"),RoadPaint.Pattern.valueOf(v.getString("Pattern")));}).toList();
                styles.put(key,new RoadPaint.Style(base.pattern(),base.width(),ranges));
            }
            profile=profile.withMarkings(styles);
        }
        var ids=new ArrayList<String>();for(var id:t.getList("Rails",Tag.TAG_STRING))ids.add(id.getAsString());
        var samples=points(t.getLongArray("RailSamples"));var tracks=new ArrayList<RoadGraph.Track>();
        for(var item:t.getList("Tracks",Tag.TAG_COMPOUND)){
            var saved=(CompoundTag)item;tracks.add(new RoadGraph.Track(saved.getList("Sources",Tag.TAG_STRING).stream().map(Tag::getAsString).toList(),points(saved.getLongArray("Points"))));
        }
        if(tracks.isEmpty()&&!ids.isEmpty())tracks.add(new RoadGraph.Track(ids,samples));
        var edge = new RoadGraph.Edge(t.getUUID("Id"), t.getUUID("Owner"), from.id(), to.id(),
                point(t.getCompound("Out")), point(t.getCompound("In")), profile, t.getDouble("Clearance"),
                t.contains("Structure")?RoadGraph.Structure.valueOf(t.getString("Structure")):RoadGraph.Structure.GROUND,new RoadGraph.RailPath(ids,samples,tracks,fittings(t.getCompound("RailFittings"))),
                policy(t.getCompound("LeftBoundary")),policy(t.getCompound("RightBoundary")),!t.contains("TerrainWork")||t.getBoolean("TerrainWork"),
                t.hasUUID("StartPort")?t.getUUID("StartPort"):RoadGraph.Edge.port(t.getUUID("Id"),true),t.hasUUID("EndPort")?t.getUUID("EndPort"):RoadGraph.Edge.port(t.getUUID("Id"),false),t.getDouble("PaintPhase"),
                t.getList("Gantries",Tag.TAG_COMPOUND).stream().map(v->gantry((CompoundTag)v)).toList(),readPiers(t),readExcavation(t),
                t.getList("LaneTapers",Tag.TAG_COMPOUND).stream().map(v->{
                    var data=(CompoundTag)v;return new LaneTapers.Span(data.getUUID("Id"),data.getString("Lane"),data.getString("Receiver"),
                        data.getDouble("From"),data.getDouble("To"),data.getDouble("Begin"),data.getDouble("End"),data.contains("Closed")?data.getDouble("Closed"):1,data.contains("Reopen")?data.getDouble("Reopen"):1,data.getBoolean("Painted"),
                        data.contains("OuterBegin")?data.getDouble("OuterBegin"):data.getDouble("Begin"),data.contains("OuterEnd")?data.getDouble("OuterEnd"):data.getDouble("End"));
                }).toList());
        if(t.contains("FreeRampDraft"))edge=edge.withFreeRamp(FreeRampCodec.read(t.getCompound("FreeRampDraft")));
        if(t.contains("RoadForm"))edge=edge.withForm(RoadForm.decode(t.getByteArray("RoadForm")));
        if(t.contains("RampDefinition")){
            var options=t.getCompound("RampDefinition");edge=edge.withRampOptions(new RampOptions(RampOptions.Exit.valueOf(options.getString("Exit")),
                    RampOptions.Entry.valueOf(options.getString("Entry")),RampOptions.Connection.valueOf(options.getString("Connection"))));
        }
        if(t.contains("InterchangePiece")){
            var data=t.getCompound("InterchangePiece");var knots=data.getList("Knots",Tag.TAG_COMPOUND).stream().map(v->{
                var knot=(CompoundTag)v;return new InterchangeLayout.Knot(point(knot),knot.getDouble("Width"));
            }).toList();
            edge=edge.withInterchange(new InterchangeLayout.Piece(data.getUUID("Group"),InterchangeLayout.Style.valueOf(data.getString("Style")),data.getInt("Order"),data.getString("Name"),knots,
                    data.getList("Reference",Tag.TAG_COMPOUND).stream().map(v->{var knot=(CompoundTag)v;return new InterchangeLayout.Knot(point(knot),knot.getDouble("Width"));}).toList(),terminalFlags(data),
                    interchangeFrame(data,"StartRight"),interchangeFrame(data,"EndRight")));
        }
        if(t.contains("CyclePassages"))edge=edge.withCycleSpans(t.getList("CyclePassages",Tag.TAG_COMPOUND).stream().map(v->{
            var c=(CompoundTag)v;return new CycleUnderpass.Span(c.getString("Band"),c.getDouble("Left"),c.getDouble("Right"),c.getDouble("Start"),c.getDouble("From"),c.getDouble("To"),c.getDouble("End"),c.getDouble("Drop"));
        }).toList());
        if(t.contains("RailCrossings"))edge=edge.withCrossings(t.getList("RailCrossings",Tag.TAG_COMPOUND).stream().map(v->{
            var c=(CompoundTag)v;var markers=c.getList("Markers",Tag.TAG_COMPOUND).stream().map(entry->{
                var m=(CompoundTag)entry;return new RailCrossings.Marker(point(m),m.getDouble("DX"),m.getDouble("DZ"));
            }).toList();return new RailCrossings.Window(c.getUUID("Peer"),c.getDouble("From"),c.getDouble("To"),point(c),c.getDouble("GX"),c.getDouble("GZ"),c.getDouble("Approach"),markers);
        }).toList());
        if(t.contains("StreetLights"))edge=edge.withStreetLights(t.getList("StreetLights",Tag.TAG_COMPOUND).stream().map(v->{
            var lamp=(CompoundTag)v;return new StreetLights.Site(point(lamp),new Point3(lamp.getDouble("DX"),0,lamp.getDouble("DZ")),lamp.getInt("Style"),lamp.contains("Bracket")?lamp.getBoolean("Bracket"):lamp.getInt("Style")==4,
                    lamp.contains("Origin")?point(lamp.getCompound("Origin")):null,lamp.getBoolean("Forced"));
        }).toList());
        if(t.contains("Station")){var piece=t.getCompound("Station");var axis=new ArrayList<RoadCurve>();for(var value:piece.getList("Axis",Tag.TAG_COMPOUND)){var c=(CompoundTag)value;axis.add(new RoadCurve(point(c.getCompound("Start")),point(c.getCompound("Out")),point(c.getCompound("In")),point(c.getCompound("End"))));}
            edge=edge.withToll(new TollStation.Piece(toll(piece),TollStation.Zone.valueOf(piece.getString("Zone")),piece.getDouble("From"),piece.getDouble("To"),piece.getBoolean("Inline"),piece.getDouble("ApproachA"),axis));}
        return new RoadGraph.Segment(from,to,t.hasUUID("Alignment")?edge.withAlignment(t.getUUID("Alignment")):edge);
    }

    private static RoadCut.Layout readExcavation(CompoundTag tag){
        if(!tag.contains("ExcavationSpans",Tag.TAG_LIST))return RoadCut.Layout.NONE;
        var spans=new ArrayList<RoadCut.Span>();
        for(var item:tag.getList("ExcavationSpans",Tag.TAG_COMPOUND)){
            var s=(CompoundTag)item;spans.add(new RoadCut.Span(s.getDouble("From"),s.getDouble("To"),s.getDouble("Clearance"),s.getDouble("Left"),s.getDouble("Right"),s.getBoolean("Roof")));
        }
        return new RoadCut.Layout(true,spans);
    }
    public static BridgePiers.Layout readPiers(CompoundTag tag){
        double offset=tag.getDouble("BridgeOffset"),length=tag.getDouble("BridgeLength");
        if(!tag.contains("BridgePiers",Tag.TAG_LIST))return BridgePiers.Layout.UNPLANNED.withRun(offset,length);
        var piers=new ArrayList<BridgePiers.Pier>();
        for(var item:tag.getList("BridgePiers",Tag.TAG_COMPOUND)){
            var p=(CompoundTag)item;
            BridgePiers.SharedFrame frame=null;
            if(p.contains("SharedFrame",Tag.TAG_COMPOUND)){
                var t=p.getCompound("SharedFrame");
                frame=new BridgePiers.SharedFrame(t.getUUID("LeftRamp"),t.getUUID("RightRamp"),t.getDouble("Left"),t.getDouble("Right"),
                        t.getDouble("LeftFloor"),t.getDouble("RightFloor"),t.getDouble("Top"));
            }
            piers.add(new BridgePiers.Pier(p.getDouble("Station"),point(p),p.getDouble("Floor"),p.getDouble("RightX"),p.getDouble("RightZ"),p.getDouble("Reach"),p.getBoolean("Single"),p.contains("RightFloor")?p.getDouble("RightFloor"):null,p.getDouble("CapOffset"),frame));
        }
        var spans=new ArrayList<BridgePiers.Span>();
        for(var item:tag.getList("BridgeSpans",Tag.TAG_COMPOUND)){
            var s=(CompoundTag)item;spans.add(new BridgePiers.Span(s.getDouble("From"),s.getDouble("To"),s.getBoolean("Left"),s.getBoolean("Right")));
        }
        return new BridgePiers.Layout(true,piers,spans,offset,length);
    }

    public static CrossSection readProfile(CompoundTag t) {
        var bands = new ArrayList<CrossSection.Band>();
        var values = t.getList("Bands", Tag.TAG_COMPOUND);
        if (values.size()>128) throw new IllegalArgumentException("横截面超出组件预算");
        for (int i = 0; i < values.size(); i++) {
            var b = values.getCompound(i);
            bands.add(new CrossSection.Band(b.getString("Id"), CrossSection.Kind.valueOf(b.getString("Kind")),
                CrossSection.Flow.valueOf(b.getString("Flow")), b.getDouble("Width"), b.getDouble("Height"), b.getString("Material"),
                b.contains("Planting")?CrossSection.Planting.valueOf(b.getString("Planting")):CrossSection.Planting.NONE,
                b.contains("PlantSpacing")?b.getDouble("PlantSpacing"):16,b.getBoolean("Tactile")));
        }
        var marks=new java.util.HashMap<String,RoadPaint.Style>();var list=t.getList("Markings",Tag.TAG_COMPOUND);
        if(list.size()>bands.size()+2)throw new IllegalArgumentException("标线设置数量超过横截面界面数");
        for(var value:list){var m=(CompoundTag)value;marks.put(m.getString("Key"),new RoadPaint.Style(RoadPaint.Pattern.valueOf(m.getString("Pattern")),m.getDouble("Width")));}
        var id=t.getString("Profile");
        var type=t.contains("RoadClass")?CrossSection.RoadClass.valueOf(t.getString("RoadClass")):CrossSection.RoadClass.fromLegacyId(id);
        var design=BridgeDesign.Settings.DEFAULT;
        if(t.contains("BridgeDesign")){
            var b=t.getCompound("BridgeDesign");design=new BridgeDesign.Settings(BridgeDesign.Type.valueOf(b.getString("Type")),b.getDouble("Span"),b.getDouble("Rise"),b.getDouble("MaxGrade"),b.getDouble("Depth"),b.contains("Extension")?BridgeDesign.Extension.valueOf(b.getString("Extension")):BridgeDesign.Extension.OFF,b.getBoolean("TunnelWall"));
        }
        return new CrossSection(id,t.getInt("ProfileVersion"),bands,t.contains("DashedCenter")?t.getBoolean("DashedCenter"):id.equals("o2_dashed"),marks,type,
                t.contains("MedianConversion")?CrossSection.MedianConversion.valueOf(t.getString("MedianConversion")):CrossSection.MedianConversion.OFF,
                t.contains("LampSide")?new StreetLights.Config(StreetLights.Side.valueOf(t.getString("LampSide")),t.getDouble("LampSpacing"),t.getBoolean("WalkLamps")):StreetLights.Config.OFF,design,t.getInt("SpeedLimit"),t.getString("RoadName"));
    }
    public static CompoundTag policy(BoundaryMesh.Policy policy){
        var t=new CompoundTag();t.putString("Mode",policy.mode().name());t.putDouble("Reach",policy.reach());
        t.putDouble("Height",policy.height());t.putString("Material",policy.material());
        if(!policy.ranges().isEmpty()){
            var list=new ListTag();for(var range:policy.ranges()){
                var item=policy(range.value());item.putDouble("From",range.from());item.putDouble("To",range.to());list.add(item);
            }
            t.put("Ranges",list);
        }
        return t;
    }
    public static BoundaryMesh.Policy policy(CompoundTag t){
        if(t.isEmpty())return BoundaryMesh.Policy.AUTO;
        var ranges=new ArrayList<BoundaryMesh.Range>();var list=t.getList("Ranges",Tag.TAG_COMPOUND);
        if(list.size()>128)throw new IllegalArgumentException("边界里程区间过多");
        for(int i=0;i<list.size();i++){
            var entry=list.getCompound(i);
            if(entry.contains("Ranges"))throw new IllegalArgumentException("边界区间不能嵌套");
            ranges.add(new BoundaryMesh.Range(entry.getDouble("From"),entry.getDouble("To"),policy(entry)));
        }
        var mode=BoundaryMesh.Mode.valueOf(t.getString("Mode"));var material=t.getString("Material");
        if(mode==BoundaryMesh.Mode.MATERIAL && (net.minecraft.resources.ResourceLocation.tryParse(material)==null ||
                !net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(net.minecraft.resources.ResourceLocation.parse(material))))
            throw new IllegalArgumentException("未知的边界材质："+material);
        return new BoundaryMesh.Policy(mode,t.getDouble("Reach"),t.getDouble("Height"),material,ranges);
    }

    private static Point3 interchangeFrame(CompoundTag piece,String key){
        if(!piece.contains(key))return null;
        if(!piece.contains(key,Tag.TAG_COMPOUND))throw new IllegalArgumentException("立交切口方向类型无效");
        return point(piece.getCompound(key));
    }
    static int terminalFlags(CompoundTag piece){
        if(!piece.contains("TerminalFlags"))return -1;
        if(!piece.contains("TerminalFlags",Tag.TAG_INT))throw new IllegalArgumentException("立交端点标志类型无效");
        int flags=piece.getInt("TerminalFlags");
        if(flags< -1||flags>3)throw new IllegalArgumentException("立交端点标志无效");
        return flags;
    }

    public static GraphStorage read(CompoundTag data) {
        if (data.getInt("Schema") != 1) throw new IllegalArgumentException("无法读取此路网格式");
        // Only this full-world entry point knows the remaining queue and undo/redo topology.
        // Individual network/chunk readSegment calls must retain unknown endpoint flags.
        boolean migrated=InterchangeTerminalMigration.upgrade(data);
        var list = data.getList("Edges", Tag.TAG_COMPOUND);
        var segments = new ArrayList<RoadGraph.Segment>(list.size());
        var versions=new java.util.HashMap<java.util.UUID,Long>();
        for(int i=0;i<list.size();i++){var t=list.getCompound(i);var s=readSegment(t);segments.add(s);if(t.contains("EdgeVersion"))versions.put(s.edge().id(),t.getLong("EdgeVersion"));}
        var result=new GraphStorage(RoadGraph.restore(data.getLong("Revision"),segments,versions));
        if(migrated)result.setDirty();
        if(data.hasUUID("MapWorld"))result.mapWorld=data.getUUID("MapWorld");
        result.gates.load(data.getList("ClosedGates",Tag.TAG_INT_ARRAY));
        result.parking.read(data.getCompound("Parking"));
        result.metro.read(data);
        result.zones.read(data.getList("Zones",Tag.TAG_COMPOUND));
        result.history.read(data.getList("History",Tag.TAG_COMPOUND));
        if(!data.contains("Parking"))result.history.parkingIndex(result.parking);
        result.parking.rememberOwners(result.history);
        if(result.jobs.read(data.getList("Jobs",Tag.TAG_COMPOUND)))result.setDirty();
        HistoryRetention.trim(List.of(result));
        result.history.retentionChanged=true;
        if(data.hasUUID("TerrainTransaction"))result.lastTerrainTransaction=data.getUUID("TerrainTransaction");
        result.terrain.putAll(TerrainEdits.Ownership.read(data.getList("Terrain",Tag.TAG_COMPOUND)).entries());
        return result;
    }

    private boolean compressInterchangeCheckpoint;
    void saveInterchangeCheckpoint(ServerLevel level) {
        compressInterchangeCheckpoint=true;
        try { level.getDataStorage().save(); }
        finally { compressInterchangeCheckpoint=false; }
    }

    @Override public void save(File file, net.minecraft.core.HolderLookup.Provider registries) {
        if(!isDirty())return;
        Path target=file.toPath().toAbsolutePath();
        var root=new CompoundTag();
        root.put("data",save(new CompoundTag(),registries));
        NbtUtils.addCurrentDataVersion(root);
        try{
            Path temp=Files.createTempFile(target.getParent(),".splineroads-graph-",".tmp");
            try{
                if(compressInterchangeCheckpoint)CheckpointCompression.write(root,temp);
                else NbtIo.writeCompressed(root,temp);
                try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
                Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(temp);}
        }catch(IOException ex){
            throw new UncheckedIOException("无法保存道路图 "+target,ex);
        }
        parking.afterSave(history);
        zones.afterSave(history,target.getParent());
        metro.afterSave(history,target.getParent());
        setDirty(false);
    }
    @Override public CompoundTag save(CompoundTag data, net.minecraft.core.HolderLookup.Provider registries) {
        if(history.retentionChanged||jobs.retentionChanged){
            if(historyServer==null)HistoryRetention.trim(List.of(this));else HistoryRetention.trimWorld(historyServer);
        }
        if(mapWorld!=null)data.putUUID("MapWorld",mapWorld);
        data.putInt("Schema", 1);if(lastTerrainTransaction!=null)data.putUUID("TerrainTransaction",lastTerrainTransaction);
        data.putLong("Revision", graph.revision());
        var edges = new ListTag();
        for(var edge:graph.edges()){var s=writeSegment(graph.segment(edge.id()));s.putLong("EdgeVersion",graph.versionOf(edge.id()));edges.add(s);}
        data.put("Edges", edges);data.put("Jobs",jobs.save());
        data.put("ClosedGates",gates.save());
        data.put("Parking",parking.save());
        zones.save(data);metro.save(data);
        data.put("History",history.save());data.put("Terrain",new TerrainEdits.Ownership(terrain).save());
        return data;
    }
}
