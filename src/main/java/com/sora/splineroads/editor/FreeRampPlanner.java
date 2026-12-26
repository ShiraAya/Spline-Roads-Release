package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

/** Independent terminal contracts, one authored alignment and one reversible topology delta. */
public final class FreeRampPlanner {
    public record Plan(FreeRampDraft draft, List<RoadGraph.Segment> before,
                       List<RoadGraph.Segment> after, List<FreeRampGeometry.Issue> warnings) {
        public Plan { before=List.copyOf(before); after=List.copyOf(after); warnings=List.copyOf(warnings); }
        EditHistory.Change change() { return new EditHistory.Change(UUID.randomUUID(),before,after); }
    }

    static EditHistory.Change request(ServerPlayer player, GraphStorage store, CompoundTag request) {
        var draft=FreeRampCodec.read(request.getCompound("FreeRampDraft"));
        NewRampPolicy.requireDraft(store.graph,draft);
        for(var value:request.getList("HostVersions",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)value;
            if(!row.hasUUID("Id")||store.graph.versionOf(row.getUUID("Id"))!=row.getLong("Version"))
                throw new IllegalArgumentException("匝道宿主道路已变化，请刷新草稿后再提交");
        }
        var plan=plan(store.graph,player.getUUID(),draft);
        for(var road:plan.before())EditorServer.requireOwner(player,road);
        request.put("FreeRampDraft",FreeRampCodec.write(plan.draft()));
        var warnings=new ListTag();for(var issue:plan.warnings())warnings.add(StringTag.valueOf(issue.message()));
        request.put("FreeRampWarnings",warnings);
        return follow(store.graph,plan.change(),Set.of(draft.alignmentId()));
    }

    /** Ordinary property buttons still edit authored intent; generated work pieces are never the source. */
    static EditHistory.Change authoredEdit(ServerPlayer player,GraphStorage store,CompoundTag input,ListTag selected){
        String operation=input.getString("Op");
        if(!Set.of("profile","structure","roadName","speedLimit","elevation","move","copy","reverseTraffic").contains(operation)||selected.isEmpty())return null;
        var definitions=new LinkedHashMap<UUID,FreeRampDraft>();boolean ordinary=false;
        for(var value:selected){
            var row=(CompoundTag)value;var road=store.graph.segment(row.getUUID("Id"));
            if(road==null)throw new IllegalArgumentException("选中的道路已被删除，请刷新选择");
            if(road.edge().freeRamp()==null){ordinary=true;continue;}
            if(store.graph.versionOf(road.edge().id())!=row.getLong("Version"))throw new IllegalArgumentException("自由匝道已变化，请刷新选择");
            EditorServer.requireOwner(player,road);definitions.putIfAbsent(road.edge().alignment(),road.edge().freeRamp());
        }
        if(definitions.isEmpty())return null;
        if(ordinary)throw new IllegalArgumentException("请分别编辑自由匝道与普通道路，以保留匝道端头和途径点草稿");
        if(operation.equals("roadName")||operation.equals("speedLimit")){
            if(operation.equals("speedLimit")&&!input.contains("SpeedLimit",Tag.TAG_INT))throw new IllegalArgumentException("请输入路段限速");
            var change=properties(store.graph,definitions.keySet(),operation.equals("roadName")
                    ?profile->profile.withRoadName(input.getString("RoadName")):profile->profile.withSpeedLimit(input.getInt("SpeedLimit")));
            for(var road:change.before())EditorServer.requireOwner(player,road);
            return change;
        }
        var working=store.graph.planningCopy();var planned=new HashSet<UUID>();
        for(var original:definitions.values()){
            var draft=original;
            switch(operation){
                case "reverseTraffic" -> {
                    boolean reverse=!original.reverseFlow();
                    draft=original.withReverseFlow(reverse);
                    if(reverse)draft=draft.withEndTerminal(draft.endTerminal().withOppositeFlow(false));
                    else draft=draft.withStartTerminal(draft.startTerminal().withOppositeFlow(false));
                }
                case "profile" -> draft=original.withProfile(GraphStorage.readProfile(input).withRoadName(original.profile().roadName()));
                case "structure" -> draft=original.withStructure(RoadGraph.Structure.valueOf(input.getString("Structure")));
                case "roadName" -> draft=original.withProfile(original.profile().withRoadName(input.getString("RoadName")));
                case "speedLimit" -> draft=original.withProfile(original.profile().withSpeedLimit(input.getInt("SpeedLimit")));
                case "elevation" -> {
                    double y=input.getDouble("Elevation");if(!Double.isFinite(y))throw new IllegalArgumentException("请输入有效标高");
                    var a=original.startTerminal();var b=original.endTerminal();
                    if(a.kind()==TerminalKind.FREE_NODE&&a.snapNodeId()==null)a=a.withPosition(new Point3(a.freePosition().x(),y,a.freePosition().z()));
                    if(b.kind()==TerminalKind.FREE_NODE&&b.snapNodeId()==null)b=b.withPosition(new Point3(b.freePosition().x(),y,b.freePosition().z()));
                    var points=original.waypoints().stream().map(p->new RampWaypoint(new Point3(p.position().x(),y,p.position().z()),ElevationMode.LOCKED_Y,p.tension())).toList();
                    draft=new FreeRampDraft(original.alignmentId(),a,b,points,original.profile(),original.structure(),original.clearance(),original.autoElevation(),original.reverseFlow());
                }
                case "move","copy" -> {
                    var offset=GraphStorage.point(input.getCompound("Offset"));boolean copy=operation.equals("copy");
                    var start=FreeRampGeometry.resolve(original.startTerminal(),working,original.reverseFlow(),original.profile(),!original.reverseFlow(),original.alignmentId());
                    var end=FreeRampGeometry.resolve(original.endTerminal(),working,original.reverseFlow(),original.profile(),original.reverseFlow(),original.alignmentId());
                    var a=copy?TerminalSpec.free(start.position().add(offset)):translatedTerminal(start,offset,working);
                    var b=copy?TerminalSpec.free(end.position().add(offset)):translatedTerminal(end,offset,working);
                    var points=original.waypoints().stream().map(p->new RampWaypoint(p.position().add(p.elevationMode()==ElevationMode.RELATIVE?new Point3(offset.x(),0,offset.z()):offset),p.elevationMode(),p.tension())).toList();
                    draft=new FreeRampDraft(copy?UUID.randomUUID():original.alignmentId(),a,b,points,original.profile(),original.structure(),original.clearance(),original.autoElevation(),original.reverseFlow());
                }
            }
            if(operation.equals("copy"))NewRampPolicy.requireDraft(working,draft);
            var plan=plan(working,player.getUUID(),draft);
            for(var road:plan.before())EditorServer.requireOwner(player,road);
            working.replace(working.revision(),plan.before(),plan.after(),player.getUUID(),true);
            planned.add(draft.alignmentId());
        }
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        for(var edge:store.graph.edges()){
            var old=store.graph.segment(edge.id());var next=working.segment(edge.id());
            if(!Objects.equals(old,next)){before.add(old);if(next!=null)after.add(next);}
        }
        for(var edge:working.edges())if(store.graph.segment(edge.id())==null)after.add(working.segment(edge.id()));
        return follow(store.graph,new EditHistory.Change(UUID.randomUUID(),before,after),planned);
    }

    private static TerminalSpec translatedTerminal(FreeRampGeometry.ResolvedTerminal resolved,Point3 offset,RoadGraph graph){
        var terminal=resolved.spec();var position=resolved.position().add(offset);
        if(terminal.kind()==TerminalKind.FREE_NODE)return TerminalSpec.free(position);
        return FreeRampGeometry.moveTerminal(terminal,position,graph);
    }

    /** Pure graph entry point used by preview, host following and verification. */
    public static Plan plan(RoadGraph graph, UUID owner, FreeRampDraft input) {
        return plan(graph,owner,input,false,null);
    }
    private static Plan plan(RoadGraph graph, UUID owner, FreeRampDraft input,boolean following,Gantries.Gantry retainedSign) {
        if(!following)input=attachmentSlots(input,graph);
        final var requested=input;
        var routeOwner=graph.edges().stream().filter(e->e.alignment().equals(requested.alignmentId())).map(RoadGraph.Edge::owner).findFirst().orElse(owner);
        var signId=InterchangeSigns.freeRampSignId(input.alignmentId());
        var previousSign=retainedSign!=null?retainedSign:graph.edges().stream().flatMap(e->e.gantries().stream()).filter(g->g.id().equals(signId)).findFirst().orElse(null);
        var state=new State(graph,routeOwner,input.alignmentId());
        state.removePrior();
        var clean=state.graph();
        // Descendant ramps are rebuilt against the replacement host by follow() before the
        // complete transaction reaches collision validation. Their old mouths cannot constrain
        // the replacement geometry at positions that are about to cease to exist.
        var solved=FreeRampGeometry.solve(input,FreeRampGeometry.withoutDependents(clean,input.alignmentId()));
        if(!solved.valid())throw new IllegalArgumentException(solved.errors().stream().map(FreeRampGeometry.Issue::message).distinct().collect(Collectors.joining("；")));
        var draft=solved.draft();
        var terminals=List.of(solved.start(),solved.end());
        var mounts=state.splitHosts(terminals);
        for(int i=0;i<2;i++)state.applyTerminal(terminals.get(i),mounts.get(i),i==0,(i==0)!=draft.reverseFlow(),draft.profile());
        var a=state.endpoint(terminals.get(0),mounts.get(0),draft,true);
        var b=state.endpoint(terminals.get(1),mounts.get(1),draft,false);
        var curves=new ArrayList<>(solved.curves());
        if(curves.isEmpty())throw new IllegalArgumentException("匝道路径为空");
        var first=curves.get(0);var delta=a.position().sub(first.start());
        curves.set(0,new RoadCurve(a.position(),first.out().add(delta),first.in(),first.end()));
        int last=curves.size()-1;var end=curves.get(last);delta=b.position().sub(end.end());
        curves.set(last,new RoadCurve(end.start(),end.out(),end.in().add(delta),b.position()));
        var profile=trafficProfile(draft.profile(),draft.reverseFlow());
        RoadGraph.Node from=a;double station=0;
        for(int i=0;i<curves.size();i++){
            var curve=curves.get(i);
            var to=i==curves.size()-1?b:new RoadGraph.Node(id(draft.alignmentId(),"point/"+i),curve.end(),Map.of(),null,TrafficSignals.NONE,true);
            var edge=new RoadGraph.Edge(id(draft.alignmentId(),"segment/"+i),routeOwner,from.id(),to.id(),curve.out(),curve.in(),profile,
                    draft.clearance(),draft.structure()).withAlignment(draft.alignmentId()).withPaintPhase(station).withFreeRamp(draft);
            var segment=new RoadGraph.Segment(from,to,edge);state.put(segment);
            station+=segment.ribbon().length();from=to;
        }
        state.openSlowSeparators(terminals);
        state.refreshSurfaceNodes();
        for(var road:InterchangeSigns.decorateFreeRamps(state.roads.values(),draft.alignmentId(),previousSign))state.put(road);
        state.graph(); // Validate shared node identities before returning a transaction.
        return state.finish(draft,solved.warnings());
    }

    /** A new auxiliary lane follows the current outer lane. A saved alignment
     * retains its predecessor so re-editing it cannot jump outside a newer ramp. */
    private static FreeRampDraft attachmentSlots(FreeRampDraft draft,RoadGraph graph){
        var old=graph.edges().stream().filter(e->e.alignment().equals(draft.alignmentId())&&e.freeRamp()!=null)
                .map(RoadGraph.Edge::freeRamp).findFirst().orElse(null);
        var a=old==null||old.startTerminal().oppositeFlow()!=draft.startTerminal().oppositeFlow()
                ?attachmentSlot(draft.startTerminal(),draft,graph,!draft.reverseFlow()):draft.startTerminal();
        var b=old==null||old.endTerminal().oppositeFlow()!=draft.endTerminal().oppositeFlow()
                ?attachmentSlot(draft.endTerminal(),draft,graph,draft.reverseFlow()):draft.endTerminal();
        var adjusted=draft.withStartTerminal(a).withEndTerminal(b);
        return old==null?adjusted:retainedForks(graph,graph,storedContinuations(graph,adjusted,old));
    }

    /** Reuse the actual junction when a stored Y branch is rebuilt. Subdivision
     * changes the sampled arc length slightly. Applying the old, pre-cut meter
     * to an already cut curve would split off a sliver beside the socket.
     * Never transfer an attachment across a changed pick, host or port. */
    private static FreeRampDraft retainedForks(RoadGraph live,RoadGraph working,FreeRampDraft draft){
        for(boolean first:new boolean[]{true,false}){
            var spec=first?draft.startTerminal():draft.endTerminal();
            if(spec.kind()!=TerminalKind.RAMP_FORK||spec.hostAlignmentId()==null)continue;
            var end=live.node(id(draft.alignmentId(),first?"start":"end"));
            if(end==null||end.socket()==null)continue;
            boolean unchanged=live.edges().stream().anyMatch(e->e.freeRamp()!=null
                    &&(first?e.start():e.end()).equals(end.id())
                    &&spec.equals(first?e.freeRamp().startTerminal():e.freeRamp().endTerminal()));
            if(!unchanged)continue;
            var node=end.socket().hostNode();
            var before=live.node(node);var now=working.node(node);
            if(before==null||now==null||!before.position().equals(now.position()))continue;
            RoadGraph.Edge selected=null;
            double station=0;
            for(var edge:working.edges()){
                if(!edge.alignment().equals(spec.hostAlignmentId())||(!node.equals(edge.start())&&!node.equals(edge.end())))continue;
                var road=working.segment(edge.id());
                if(!LaneJunctions.attached(end,road)||LaneTapers.lanes(edge.profile()).stream().noneMatch(l->l.id().equals(spec.laneId())))continue;
                boolean start=node.equals(edge.start());
                double at=edge.paintPhase()+(start?0:road.ribbon().length());
                if(Math.abs(at-spec.hostStation())>.15)continue; // Same mount identity window as splitHosts.
                selected=edge;station=at;
                if(start)break;
            }
            if(selected==null)continue;
            var anchored=new TerminalSpec(spec.kind(),selected.id(),spec.hostAlignmentId(),station,
                    spec.laneId(),spec.side(),spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),
                    spec.freePosition(),spec.snapNodeId(),spec.oppositeFlow(),spec.divider());
            draft=first?draft.withStartTerminal(anchored):draft.withEndTerminal(anchored);
        }
        return draft;
    }

    /** Older saves can retain the original pointer band even when travel required
     * the other carriageway. Only recover an unchanged pick from its own real socket. */
    public static FreeRampDraft storedContinuations(RoadGraph graph,FreeRampDraft draft,FreeRampDraft stored){
        for(boolean first:new boolean[]{true,false}){
            var spec=first?draft.startTerminal():draft.endTerminal();
            if(spec.snapNodeId()==null||!spec.equals(first?stored.startTerminal():stored.endTerminal()))continue;
            var end=graph.node(id(draft.alignmentId(),first?"start":"end"));
            if(end==null||end.socket()==null||!end.socket().hostNode().equals(spec.snapNodeId()))continue;
            var socket=end.socket();if(socket.lane().equals(spec.laneId()))continue;
            var host=graph.segment(spec.hostRoadId());if(host==null||!LaneJunctions.attached(end,host))continue;
            var lanes=LaneTapers.lanes(host.edge().profile());
            var saved=lanes.stream().filter(l->l.id().equals(socket.lane())).findFirst().orElse(null);
            if(saved==null||lanes.stream().anyMatch(l->l.id().equals(spec.laneId())&&l.flow()==saved.flow()))continue;
            var corrected=new TerminalSpec(TerminalKind.FREE_NODE,spec.hostRoadId(),spec.hostAlignmentId(),spec.hostStation(),
                    socket.lane(),spec.side(),spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),end.position(),spec.snapNodeId()).withDivider(spec.divider());
            draft=first?draft.withStartTerminal(corrected):draft.withEndTerminal(corrected);
        }
        return draft;
    }
    private static TerminalSpec attachmentSlot(TerminalSpec spec,FreeRampDraft draft,RoadGraph graph,boolean departure){
        if(spec.kind()!=TerminalKind.LANE_TAPER&&spec.kind()!=TerminalKind.RAMP_FORK)return spec;
        boolean adding=spec.kind()==TerminalKind.RAMP_FORK?!departure:spec.taperMode()==TaperMode.AUXILIARY||!departure;
        if(!adding)return spec;
        var resolved=FreeRampGeometry.resolve(spec,graph,draft.reverseFlow(),draft.profile(),departure,draft.alignmentId());
        var lane=resolved.lane();var profile=resolved.host().edge().profile();int side=FreeRampGeometry.terminalSide(spec,profile,lane);
        // During follow() an old definition has temporarily had its work pieces
        // removed. Its existing generated bands still identify a stable slot.
        String own=prefix(draft.alignmentId(),departure!=draft.reverseFlow());
        var slots=LaneTapers.lanes(profile);var owned=slots.stream().filter(l->l.id().startsWith(own))
                .min(Comparator.comparingDouble(l->side*l.center())).orElse(null);
        // A previous taper can leave a fully collapsed owned band in
        // this work section. Its neighbour after a cut need not contain
        // that band. Never use such a phantom lane as a new predecessor.
        var frame=resolved.host().ribbon().station(resolved.localStation());
        var outer=slots.stream().filter(l->l.flow()==lane.flow()&&!l.id().startsWith(own)&&
                        (!l.id().startsWith(RampSections.ADDED_PREFIX)||LaneTapers.physicalWidth(l,frame)>1e-5)&&
                        (owned==null||side*l.center()<side*owned.center()))
                .max(Comparator.comparingDouble(l->side*l.center())).orElse(lane);
        return new TerminalSpec(spec.kind(),resolved.host().edge().id(),resolved.host().edge().alignment(),spec.hostStation(),outer.id(),
                side,spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),spec.freePosition(),spec.snapNodeId(),spec.oppositeFlow()).withDivider(spec.divider());
    }

    static EditHistory.Change properties(RoadGraph graph,Set<UUID> alignments,java.util.function.UnaryOperator<CrossSection> update){
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        for(var edge:graph.edges())if(alignments.contains(edge.alignment())&&edge.freeRamp()!=null){
            var road=graph.segment(edge.id());var draft=edge.freeRamp();
            var authored=draft.withProfile(update.apply(draft.profile())).withSurfaceFrames(draft.surfaceFrames());
            before.add(road);after.add(new RoadGraph.Segment(road.start(),road.end(),edge.withProfile(update.apply(edge.profile())).withFreeRamp(authored)));
        }
        return new EditHistory.Change(UUID.randomUUID(),before,after);
    }

    /** Rebuild every authored dependent once after a host changes. No generated control points survive. */
    static EditHistory.Change follow(RoadGraph live,EditHistory.Change base){
        return follow(live,base,Set.of());
    }
    static EditHistory.Change follow(RoadGraph live,EditHistory.Change base,Set<UUID> alreadyPlanned){
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:base.before())before.put(road.edge().id(),road);
        for(var road:base.after())after.put(road.edge().id(),road);
        var changed=base.after().stream().map(s->s.edge().alignment()).collect(Collectors.toCollection(LinkedHashSet::new));
        changed.addAll(base.before().stream().map(s->s.edge().alignment()).toList());
        var all=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var edge:live.edges())all.put(edge.id(),live.segment(edge.id()));
        before.keySet().forEach(all::remove);all.putAll(after);
        var drafts=new LinkedHashMap<UUID,FreeRampDraft>();var owners=new HashMap<UUID,UUID>();
        for(var road:all.values())if(road.edge().freeRamp()!=null){drafts.putIfAbsent(road.edge().alignment(),road.edge().freeRamp());owners.putIfAbsent(road.edge().alignment(),road.edge().owner());}
        var affected=new LinkedHashSet<UUID>();
        boolean again;
        do{
            again=false;
            for(var entry:drafts.entrySet()){
                if(affected.contains(entry.getKey()))continue;
                // A freshly planned branch already used the pending host edits. But
                // rebuilding a parent ramp replaces its work pieces, including a
                // child's Y socket. Reapply that child after the parent in this
                // transaction, even if the child initiated the edit.
                var triggers=alreadyPlanned.contains(entry.getKey())?affected:changed;
                if(FreeRampGeometry.dependencies(entry.getValue()).stream().noneMatch(triggers::contains))continue;
                affected.add(entry.getKey());changed.add(entry.getKey());again=true;
            }
        }while(again);
        if(affected.isEmpty())return base;
        var previousSigns=new HashMap<UUID,Gantries.Gantry>();
        for(var id:affected){var signId=InterchangeSigns.freeRampSignId(id);
            all.values().stream().flatMap(s->s.edge().gantries().stream()).filter(g->g.id().equals(signId)).findFirst().ifPresent(g->previousSigns.put(id,g));
        }
        java.util.function.Consumer<EditHistory.Change> incorporate=change->{
            for(var old:change.before()){
                var original=live.segment(old.edge().id());if(original!=null)before.putIfAbsent(original.edge().id(),original);
                after.remove(old.edge().id());all.remove(old.edge().id());
            }
            for(var road:change.after()){after.put(road.edge().id(),road);all.put(road.edge().id(),road);}
        };
        // A surface terminal shares its node ID with the host. Remove all stale dependent
        // work pieces before restoring the temporary graph, so one node cannot retain both
        // the old branch position and the new host position during the rebuild.
        var stale=all.values().stream().filter(s->affected.contains(s.edge().alignment())).toList();
        incorporate.accept(new EditHistory.Change(base.id(),stale,List.of()));
        var graph=RoadGraph.restore(Math.max(1,live.revision()),all.values());
        var cleaning=new State(graph,owners.get(affected.iterator().next()),affected.iterator().next());
        for(var alignment:affected)cleaning.removePrior(alignment);
        var cleanedBefore=new ArrayList<RoadGraph.Segment>();var cleanedAfter=new ArrayList<RoadGraph.Segment>();cleaning.diff(cleanedBefore,cleanedAfter);
        incorporate.accept(new EditHistory.Change(base.id(),cleanedBefore,cleanedAfter));
        var remaining=new LinkedHashSet<>(affected);
        while(!remaining.isEmpty()){
            var next=remaining.stream().filter(id->FreeRampGeometry.dependencies(drafts.get(id)).stream().noneMatch(remaining::contains)).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("匝道端头形成循环依赖，请重新选择接入道路"));
            graph=RoadGraph.restore(Math.max(1,live.revision()),all.values());
            var draft=drafts.get(next);
            incorporate.accept(plan(graph,owners.get(next),retainedForks(live,graph,storedContinuations(live,draft,draft)),true,previousSigns.get(next)).change());remaining.remove(next);
        }
        return new EditHistory.Change(base.id(),List.copyOf(before.values()),List.copyOf(after.values()));
    }

    /** Delete a whole free alignment and remove only the tapers and added bands it owns. */
    static EditHistory.Change remove(RoadGraph graph,List<RoadGraph.Segment> selected){
        var alignments=selected.stream().filter(s->s.edge().freeRamp()!=null).map(s->s.edge().alignment()).collect(Collectors.toSet());
        if(alignments.isEmpty())return new EditHistory.Change(UUID.randomUUID(),selected,List.of());
        var state=new State(graph,selected.get(0).edge().owner(),alignments.iterator().next());
        for(var alignment:alignments)state.removePrior(alignment);
        for(var road:selected)state.roads.remove(road.edge().id());
        state.refreshSurfaceNodes();
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        state.diff(before,after);
        return follow(graph,new EditHistory.Change(UUID.randomUUID(),before,after));
    }

    public static UUID id(UUID alignment,String purpose){
        return UUID.nameUUIDFromBytes((alignment+"/free-ramp/"+purpose).getBytes(StandardCharsets.UTF_8));
    }
    private static String prefix(UUID alignment,boolean start){return RampSections.ADDED_PREFIX+"free_"+alignment+"_"+(start?"a_":"b_");}
    private static UUID spanId(UUID alignment,boolean start,int lane){return id(alignment,(start?"a":"b")+"/span/"+lane);}
    private static CrossSection trafficProfile(CrossSection profile,boolean reverse){
        var flow=reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        var bands=profile.bands().stream().map(b->b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS
                ?new CrossSection.Band(b.id(),b.kind(),flow,b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()):b).toList();
        return copyProfile(profile,bands);
    }
    private static CrossSection copyProfile(CrossSection profile,List<CrossSection.Band> bands){
        return new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),
                profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    private record Step(RoadGraph.Segment road,String lane,CrossSection.Flow flow,int side,double from,double to,double begin,double end){}
    private record Mount(UUID node,UUID alignment,String lane,CrossSection.Flow flow,int side){}

    private static final class State {
        final RoadGraph original;final UUID owner;final UUID alignment;
        final LinkedHashMap<UUID,RoadGraph.Segment> roads=new LinkedHashMap<>();
        State(RoadGraph graph,UUID owner,UUID alignment){
            this.original=graph;this.owner=owner;this.alignment=alignment;
            for(var edge:graph.edges())roads.put(edge.id(),graph.segment(edge.id()));
        }
        void put(RoadGraph.Segment road){roads.put(road.edge().id(),road);}
        RoadGraph graph(){return RoadGraph.restore(Math.max(1,original.revision()),roads.values());}
        List<RoadGraph.Segment> incident(UUID node){return roads.values().stream().filter(s->s.start().id().equals(node)||s.end().id().equals(node)).toList();}
        void removePrior(){removePrior(alignment);}
        void removePrior(UUID group){
            var existing=roads.values().stream().filter(s->s.edge().alignment().equals(group)).toList();
            if(existing.stream().anyMatch(s->s.edge().freeRamp()==null))throw new IllegalArgumentException("草稿标识与另一条道路重复，请重新开始匝道");
            existing.forEach(s->roads.remove(s.edge().id()));
            var owned=new HashSet<UUID>();
            for(boolean start:List.of(true,false))for(int lane=0;lane<8;lane++)owned.add(spanId(group,start,lane));
            owned.add(id(group,"outer-openings"));
            for(boolean start:List.of(true,false))owned.add(id(group,start?"shoulder-a":"shoulder-b"));
            String a=prefix(group,true),b=prefix(group,false);
            String bufferA=RampSections.SIDE_BUFFER_PREFIX+id(group,"start"),bufferB=RampSections.SIDE_BUFFER_PREFIX+id(group,"end");
            for(var road:List.copyOf(roads.values())){
                var edge=road.edge();
                var signs=edge.gantries().stream().filter(g->!g.id().equals(InterchangeSigns.freeRampSignId(group))).toList();
                if(signs.size()!=edge.gantries().size()){edge=edge.withGantries(signs);road=new RoadGraph.Segment(road.start(),road.end(),edge);put(road);}
                var bands=edge.profile().bands().stream().filter(v->!v.id().startsWith(a)&&!v.id().startsWith(b)
                        &&!v.id().equals(bufferA)&&!v.id().equals(bufferB)).toList();
                var spans=edge.tapers().stream().filter(v->!owned.contains(v.id())&&!v.lane().startsWith(a)&&!v.lane().startsWith(b)).toList();
                if(bands.size()!=edge.profile().bands().size()||spans.size()!=edge.tapers().size()){
                    var profile=copyProfile(edge.profile(),bands);
                    var existingIds=bands.stream().map(CrossSection.Band::id).collect(Collectors.toSet());
                    var repaired=new ArrayList<LaneTapers.Span>();
                    for(var span:spans){
                        if(span.opening()||span.shoulder()||LaneTapers.CLOSED_EDGE.equals(span.receiver())||existingIds.contains(span.receiver())){repaired.add(span);continue;}
                        var source=lane(profile,span.lane());int side=RampOptions.outerSide(profile,source);
                        repaired.add(new LaneTapers.Span(span.id(),span.lane(),receiving(profile,source,side),span.from(),span.to(),span.begin(),span.end(),
                                span.closedAt(),span.reopenAt(),span.painted(),span.outerBegin(),span.outerEnd()));
                    }
                    // Profile and spans change together: the Edge constructor validates their agreement.
                    put(new RoadGraph.Segment(road.start(),road.end(),edge.withTapers(List.of()).withProfile(profile).withTapers(repaired)));
                }
            }
            refreshSurfaceNodes();
        }
        void openSlowSeparators(List<FreeRampGeometry.ResolvedTerminal> terminals){
            var hosts=new HashSet<UUID>();
            for(var t:terminals)if(t.spec().kind()==TerminalKind.LANE_TAPER&&t.lane()!=null
                    &&SlowCrossings.requires(t.host().edge().profile(),t.lane()))hosts.add(t.host().edge().alignment());
            if(hosts.isEmpty())return;
            var decks=new ArrayList<RoadEnvelope.Deck>();
            for(var r:roads.values())if(r.edge().alignment().equals(alignment))
                decks.addAll(RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()));
            var branches=new DeckClipIndex(decks);
            for(var road:List.copyOf(roads.values()))if(hosts.contains(road.edge().alignment()))
                put(InterchangeSlowRoutes.openSeparators(road,branches,id(alignment,"outer-openings")));
        }
        List<Mount> splitHosts(List<FreeRampGeometry.ResolvedTerminal> terminals){
            var cuts=new LinkedHashMap<UUID,TreeSet<Double>>();
            for(var term:terminals){
                if(term.host()==null||term.spec().kind()==TerminalKind.FREE_NODE)continue;
                double d=term.localStation(),length=term.host().ribbon().length();
                if(d>1e-5&&d<length-1e-5)cuts.computeIfAbsent(term.host().edge().id(),k->new TreeSet<>()).add(d);
            }
            for(var entry:cuts.entrySet()){
                var road=roads.remove(entry.getKey());
                var meters=new ArrayList<Double>();
                for(double d:entry.getValue())if(meters.isEmpty()||d-meters.get(meters.size()-1)>1e-4)meters.add(d);
                for(var piece:RoadJunctions.splitAtMeters(road,meters.stream().mapToDouble(Double::doubleValue).toArray()))
                    put(new RoadGraph.Segment(piece.start(),piece.end(),piece.edge().withFreeRamp(road.edge().freeRamp())));
            }
            var mounts=new ArrayList<Mount>();
            for(var term:terminals){
                if(term.host()==null||term.spec().kind()==TerminalKind.FREE_NODE){mounts.add(null);continue;}
                var hostId=term.host().edge().alignment();double best=Double.POSITIVE_INFINITY;UUID node=null;
                for(var road:roads.values())if(road.edge().alignment().equals(hostId)){
                    double station=term.spec().hostStation();
                    double d=Math.abs(road.edge().paintPhase()-station);
                    if(d<best){best=d;node=road.start().id();}
                    d=Math.abs(road.edge().paintPhase()+road.ribbon().length()-station);
                    if(d<best){best=d;node=road.end().id();}
                }
                if(node==null||best>.15)throw new IllegalArgumentException("无法定位匝道接入里程，请重新吸附端头");
                mounts.add(new Mount(node,hostId,term.lane()==null?"":term.lane().id(),
                        term.lane()==null?CrossSection.Flow.NONE:FreeRampGeometry.terminalFlow(term.spec(),term.lane(),false),
                        term.lane()==null?0:FreeRampGeometry.terminalSide(term.spec(),term.host().edge().profile(),term.lane())));
            }
            return mounts;
        }
        void applyTerminal(FreeRampGeometry.ResolvedTerminal term,Mount mount,boolean start,boolean departure,CrossSection ramp){
            if(mount==null)return;
            var kind=term.spec().kind();
            if(kind==TerminalKind.SURFACE_JUNCTION){
                for(var host:incident(mount.node())){
                    var n=host.start().id().equals(mount.node())?host.start():host.end();
                    var main=host.start().id().equals(mount.node())?host.edge().startPort():host.edge().endPort();
                    replaceNode(new RoadGraph.Node(n.id(),n.position(),n.rules(),null,n.signals(),false,true,main,n.furniture()));break;
                }
                return;
            }
            if(kind!=TerminalKind.LANE_TAPER&&kind!=TerminalKind.RAMP_FORK)return;
            var motor=LaneTapers.lanes(ramp);int count=motor.size();
            boolean slow=kind==TerminalKind.LANE_TAPER&&SlowCrossings.requires(term.host().edge().profile(),term.lane());
            boolean auxiliary=term.spec().taperMode()==TaperMode.AUXILIARY&&kind==TerminalKind.LANE_TAPER;
            if(departure&&!auxiliary){
                var selected=term.lane();int side=RampOptions.outerSide(term.host().edge().profile(),selected);
                var active=LaneTapers.activeLanes(term.host().edge().profile(),term.host().ribbon().station(term.localStation()));
                var outgoing=active.stream()
                        .filter(l->l.flow()==selected.flow()&&(l.center()-selected.center())*side<=1e-6)
                        .sorted(Comparator.comparingDouble(l->-side*l.center())).toList();
                if(kind==TerminalKind.RAMP_FORK&&outgoing.size()==count)return; // A shared-lane Y split.
                if(outgoing.size()<count)throw new IllegalArgumentException("借道分流的实际主线车道不足以容纳所选匝道截面");
                var steps=chain(mount,true,Double.POSITIVE_INFINITY);
                boolean wholeDirection=active.stream().filter(l->l.flow()==selected.flow()).count()==count;
                if(kind==TerminalKind.LANE_TAPER&&wholeDirection){
                    if(active.stream().noneMatch(l->l.flow()!=selected.flow()))
                        throw new IllegalArgumentException("借出后原路没有剩余机动车道，请改为开放端口续接或缩减匝道车道数");
                    protectThroughConnections(mount,steps,selected.flow());
                }
                for(var step:steps){
                    var road=roads.get(step.road().edge().id());var spans=new ArrayList<>(road.edge().tapers());
                    for(int i=0;i<count;i++){
                        var source=lane(road.edge().profile(),outgoing.get(i).id());
                        var receiver=receiving(road.edge().profile(),source,side);
                        var span=new LaneTapers.Span(spanId(alignment,start,i),source.id(),receiver,step.from(),step.to(),1,1);
                        if(slow){
                            double length=Math.max(24,term.spec().taperLength());
                            span=span.withOuter(Math.min(1,step.begin()/length),Math.min(1,step.end()/length));
                        }
                        spans.add(span);
                    }
                    var edge=road.edge();
                    if(slow&&spans.stream().anyMatch(LaneTapers.Span::separateOuter))
                        edge=edge.withProfile(RampSections.sideBuffer(edge.profile(),step.lane(),id(alignment,start?"start":"end")));
                    put(new RoadGraph.Segment(road.start(),road.end(),edge.withTapers(spans)));
                }
                return;
            }
            double length=term.spec().taperLength();
            var upstream=chain(mount,false,length);
            boolean permanent=!departure&&!auxiliary;
            var downstream=chain(mount,true,permanent?Double.POSITIVE_INFINITY:length);
            // A fork feeds another ramp here. Its added lane has no receiving
            // socket of its own at the far end of that ramp. Merge it back into
            // the through lane before that socket, never leave a full-width stub.
            // An open-ended host can still take the permanent added lane.
            if(permanent&&kind==TerminalKind.RAMP_FORK&&term.host().edge().freeRamp()!=null&&!downstream.isEmpty()){
                var last=downstream.get(downstream.size()-1);
                var outlet=last.to()>last.from()?last.road().end():last.road().start();
                if(outlet.socket()!=null){
                    permanent=false;
                    downstream=chain(mount,true,length);
                }
            }
            double beforeLength=upstream.isEmpty()?0:upstream.get(upstream.size()-1).end();
            double afterLength=downstream.isEmpty()?0:downstream.get(downstream.size()-1).end();
            // An emergency shoulder belongs to the shared pavement on the split
            // side. On the widened side it tapers to the actual ramp verge, so the
            // exposed edges meet at the socket without a full shoulder-width step.
            double verge=-1;
            if(auxiliary&&!slow){
                int direction=(term.lane().flow()==CrossSection.Flow.FORWARD?1:-1)*(start==departure?1:-1);
                int side=mount.side()*direction;
                verge=ramp.width()/2-side*RampMouths.motorEdge(ramp,side);
            }
            for(var step:upstream){
                double begin=departure?step.begin()/Math.max(1e-6,beforeLength):1;
                double end=departure?step.end()/Math.max(1e-6,beforeLength):1;
                addLanes(step,start,motor,begin,end,term.spec().divider(),slow&&!departure?beforeLength:0,departure?verge:-1);
            }
            for(var step:downstream){
                double begin=departure?1:permanent?0:step.begin()/Math.max(1e-6,afterLength);
                double end=departure?1:permanent?0:step.end()/Math.max(1e-6,afterLength);
                addLanes(step,start,motor,begin,end,term.spec().divider(),slow&&departure?afterLength:0,!departure?verge:-1);
            }
            if(departure&&upstream.isEmpty()||!departure&&downstream.isEmpty())
                throw new IllegalArgumentException("端头方向没有可连接的主线，请滑动端头或选择开放节点续接");
        }
        /** Closing a direction may pass ordinary work seams, but cannot consume
         * the traffic supply of a later junction, socket or separately authored road. */
        void protectThroughConnections(Mount mount,List<Step> steps,CrossSection.Flow flow){
            var affected=steps.stream().map(s->s.road().edge().id()).collect(Collectors.toSet());
            for(var step:steps){
                var road=step.road();var path=road.ribbon();
                for(var row:path.stations())if(LaneTapers.activeLanes(road.edge().profile(),row).stream().noneMatch(l->l.flow()!=flow))
                    throw new IllegalArgumentException("借出后下游原路没有剩余机动车道，请缩减匝道车道数或调整接入位置");
                var end=step.to()>step.from()?road.end():road.start();
                for(var next:incident(end.id())){
                    if(affected.contains(next.edge().id()))continue;
                    var outward=next.start().id().equals(end.id())?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
                    var frame=next.ribbon().station(next.start().id().equals(end.id())?0:next.ribbon().length());
                    if(LaneTapers.activeLanes(next.edge().profile(),frame).stream().anyMatch(l->l.flow()==outward))
                        throw new IllegalArgumentException("无法借出该方向全部车道：下游道路或路口仍连接此方向，请先调整后续连接");
                }
                for(var branch:roads.values())if(!branch.edge().alignment().equals(alignment)){
                    for(var node:List.of(branch.start(),branch.end())){
                        if(!LaneJunctions.attached(node,road))continue;
                        var selected=findLane(road.edge().profile(),node.socket().lane());
                        if(selected==null||selected.flow()==flow)
                            throw new IllegalArgumentException("无法借出该方向全部车道：受影响范围内仍有依赖此方向的匝道或接入口，请先调整连接");
                    }
                }
            }
            // A terminal at the existing endpoint has no downstream work piece;
            // it still must not steal a separately connected continuation there.
            if(steps.isEmpty())for(var next:incident(mount.node())){
                var selected=findLane(next.edge().profile(),mount.lane());
                boolean follows=next.start().id().equals(mount.node())==(flow==CrossSection.Flow.FORWARD);
                if(selected!=null&&follows)
                    throw new IllegalArgumentException("无法借出该方向全部车道：下游道路连接尚未纳入当前匝道，请先调整后续连接");
            }
        }
        List<Step> chain(Mount mount,boolean downstream,double requested){
            var result=new ArrayList<Step>();var visited=new HashSet<UUID>();UUID node=mount.node();double used=0;
            while(visited.size()<4096&&used<requested-1e-7){
                var candidates=new ArrayList<RoadGraph.Segment>();
                for(var road:incident(node)){
                    if(visited.contains(road.edge().id())||!road.edge().alignment().equals(mount.alignment()))continue;
                    var selected=findLane(road.edge().profile(),mount.lane());if(selected==null)continue;
                    boolean atStart=road.start().id().equals(node),forward=mount.flow()==CrossSection.Flow.FORWARD;
                    if(atStart==(downstream?forward:!forward))candidates.add(road);
                }
                if(candidates.size()!=1)break;
                var road=candidates.get(0);visited.add(road.edge().id());
                double length=road.ribbon().length();if(length<1e-7)break;
                double take=Math.min(length,requested-used);boolean atStart=road.start().id().equals(node);
                result.add(new Step(road,mount.lane(),mount.flow(),mount.side(),atStart?0:length,atStart?take:length-take,used,used+take));
                used+=take;node=atStart?road.end().id():road.start().id();
                if(take<length-1e-7)break;
                if(incident(node).stream().anyMatch(s->!s.edge().alignment().equals(mount.alignment())))break;
            }
            return result;
        }
        void addLanes(Step step,boolean start,List<LaneTapers.Lane> motor,double begin,double end,TerminalDivider divider,double outsideLength,double verge){
            var road=roads.get(step.road().edge().id());var profile=road.edge().profile();
            var selected=lane(profile,step.lane());int side=step.side();
            // The saved terminal owns a slot immediately outside its predecessor.
            // Appending an older ramp after every newer band moved its lane out
            // from under an unchanged endpoint during follow/re-edit.
            var bands=new ArrayList<>(profile.bands());int at=0;while(!bands.get(at).id().equals(selected.id()))at++;
            var originalBand=bands.get(at);var spans=new ArrayList<LaneTapers.Span>();
            if(verge>=0&&at+side>=0&&at+side<bands.size()){
                var shoulder=bands.get(at+side);
                if(shoulder.kind()==CrossSection.Kind.SHOULDER&&shoulder.width()>=3&&shoulder.width()>verge
                        &&Math.abs(shoulder.height()-selected.height())<1e-6
                        &&(shoulder.direction()==CrossSection.Flow.NONE||shoulder.direction()==selected.flow())){
                    spans.add(new LaneTapers.Span(id(alignment,start?"shoulder-a":"shoulder-b"),shoulder.id(),
                        LaneTapers.SHOULDER_EDGE,step.from(),step.to(),begin,end,1,1,false,1-verge/shoulder.width(),0));
                }
            }
            String previous=step.flow()==selected.flow()?selected.id():LaneTapers.CLOSED_EDGE;
            boolean separator=step.flow()!=selected.flow()&&divider.width>0;
            if(separator){bands.add(side>0?at+1:at,divider.band(prefix(alignment,start)+"divider"));if(side>0)at++;}
            for(int i=0;i<motor.size();i++){
                var source=motor.get(side>0?i:motor.size()-1-i);String name=prefix(alignment,start)+i;
                var extra=new CrossSection.Band(name,CrossSection.Kind.MOTOR,step.flow(),source.width(),selected.height(),originalBand.material());
                bands.add(side>0?at+i+1:at,extra);
                if(begin>1e-9||end>1e-9){
                    var span=new LaneTapers.Span(spanId(alignment,start,i),name,previous,step.from(),step.to(),begin,end);
                    // The motor lane leaves at the socket. The sidewalk and cycle
                    // track return gradually over the opposite side of the taper.
                    if(outsideLength>0)span=span.withOuter(step.begin()/outsideLength,step.end()/outsideLength);
                    spans.add(span);
                }
                previous=name;
            }
            for(var span:road.edge().tapers()){
                var source=span.shoulder()||span.opening()?null:findLane(profile,span.lane());
                if(source!=null&&source.flow()==step.flow()&&span.receiver().equals(selected.id())&&(source.center()-selected.center())*side>0)
                    span=new LaneTapers.Span(span.id(),span.lane(),previous,span.from(),span.to(),span.begin(),span.end(),span.closedAt(),span.reopenAt(),span.painted(),span.outerBegin(),span.outerEnd());
                spans.add(span);
            }
            var expanded=copyProfile(profile,bands);
            if(outsideLength>0)expanded=RampSections.sideBuffer(expanded,step.lane(),id(alignment,start?"start":"end"));
            var edge=road.edge().withTapers(List.of()).withProfile(expanded).withTapers(spans);
            put(new RoadGraph.Segment(road.start(),road.end(),edge));
        }
        RoadGraph.Node endpoint(FreeRampGeometry.ResolvedTerminal term,Mount mount,FreeRampDraft draft,boolean start){
            if(term.spec().kind()==TerminalKind.FREE_NODE){
                if(term.spec().snapNodeId()!=null){
                    var found=original.node(term.spec().snapNodeId());
                    if(found==null)throw new IllegalArgumentException("吸附端口已被删除，请重新选择端头");
                    if(incident(found.id()).size()>1&&ContinuationPort.at(found.id(),graph(),draft.alignmentId())==null)
                        throw new IllegalArgumentException("节点续接需要开放端口，请选择道路端点");
                    if(term.position().distance(found.position())<1e-7)return found;
                    var host=roads.get(term.host().edge().id());
                    if(host==null)throw new IllegalArgumentException("续接宿主道路已删除，请重新选择端头");
                    boolean atStart=host.start().id().equals(found.id());var path=host.ribbon();var row=path.station(atStart?0:path.length());
                    var selected=LaneTapers.activeLanes(host.edge().profile(),row).stream().filter(l->l.flow()==term.lane().flow())
                            .min(Comparator.comparingDouble(l->row.at(l.center()).add(new Point3(0,l.height(),0)).distance(term.position()))).orElse(term.lane());
                    UUID port=atStart?host.edge().startPort():host.edge().endPort();
                    var socket=new RoadGraph.LaneSocket(found.id(),selected.id(),port,port,0);
                    return new RoadGraph.Node(id(alignment,start?"start":"end"),term.position(),Map.of(),socket,TrafficSignals.NONE,true);
                }
                return new RoadGraph.Node(id(alignment,start?"start":"end"),term.position());
            }
            var hosts=incident(mount.node()).stream().filter(s->s.edge().alignment().equals(mount.alignment())).toList();
            if(hosts.isEmpty())throw new IllegalArgumentException("匝道接入主线缺失");
            var first=hosts.get(0);var hostNode=first.start().id().equals(mount.node())?first.start():first.end();
            if(term.spec().kind()==TerminalKind.SURFACE_JUNCTION)return hostNode;
            String socketLane=mount.lane();double distance=Double.POSITIVE_INFINITY,outward=Double.NEGATIVE_INFINITY;Point3 position=term.position();
            int side=mount.side();
            for(var host:hosts){
                var row=host.ribbon().station(host.start().id().equals(mount.node())?0:host.ribbon().length());
                for(var candidate:LaneTapers.lanes(host.edge().profile())){
                    if(!candidate.id().equals(mount.lane())&&!candidate.id().startsWith(prefix(alignment,start)))continue;
                    var low=row.at(candidate.center()-candidate.width()/2);var high=row.at(candidate.center()+candidate.width()/2);
                    if(low.distance(high)<1e-6)continue;
                    var center=row.at(candidate.center()).add(new Point3(0,candidate.height(),0));double d=center.distance(position);
                    double lateral=side*((center.x()-row.center().x())*row.rightX()+(center.z()-row.center().z())*row.rightZ());
                    if(d<distance-1e-7||Math.abs(d-distance)<=1e-7&&lateral>outward){socketLane=candidate.id();distance=d;outward=lateral;}
                }
            }
            var ports=hosts.stream().map(s->s.start().id().equals(mount.node())?s.edge().startPort():s.edge().endPort()).toList();
            var socket=new RoadGraph.LaneSocket(mount.node(),socketLane,ports.get(0),ports.size()>1?ports.get(1):ports.get(0),0,null,
                    term.lane()!=null&&SlowCrossings.requires(term.host().edge().profile(),term.lane()));
            return new RoadGraph.Node(id(alignment,start?"start":"end"),position,Map.of(),socket);
        }
        void replaceNode(RoadGraph.Node node){
            for(var road:incident(node.id()))put(new RoadGraph.Segment(road.start().id().equals(node.id())?node:road.start(),
                    road.end().id().equals(node.id())?node:road.end(),road.edge()));
        }
        void refreshSurfaceNodes(){
            var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
            for(var road:roads.values())for(var node:List.of(road.start(),road.end()))if(node.oneSide())nodes.put(node.id(),node);
            for(var node:nodes.values())if(incident(node.id()).size()<3)
                replaceNode(new RoadGraph.Node(node.id(),node.position(),Map.of(),node.socket(),TrafficSignals.NONE,true,false,null,Map.of()));
        }
        void diff(List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
            for(var edge:original.edges()){
                var old=original.segment(edge.id());var next=roads.get(edge.id());
                if(!Objects.equals(old,next)){before.add(old);if(next!=null)after.add(next);}
            }
            for(var road:roads.values())if(original.segment(road.edge().id())==null)after.add(road);
        }
        Plan finish(FreeRampDraft draft,List<FreeRampGeometry.Issue> warnings){
            replanHostSupports(draft);
            var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();diff(before,after);
            return new Plan(draft,before,after,warnings);
        }
        /** Automatic bearings belong to the connected host's layout, and must be planned with
         * the new ramp in place. Hand-authored fixtures and unrelated roads remain obstacles. */
        void replanHostSupports(FreeRampDraft draft){
            var hosts=new HashSet<>(FreeRampGeometry.dependencies(draft));
            var rampDecks=new ArrayList<RoadEnvelope.Deck>();
            for(var road:roads.values())if(road.edge().alignment().equals(draft.alignmentId()))
                rampDecks.addAll(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance()));
            for(var road:new ArrayList<>(roads.values())){
                var edge=road.edge();var supports=edge.supports();
                if(!hosts.contains(edge.alignment())||!supports.resolved())continue;
                var old=original.segment(edge.id());boolean changed=old==null||!old.equals(road);
                if(!changed)outer:for(var pier:supports.piers())for(var part:pier.parts())for(var face:part.collision())for(var deck:rampDecks)
                    if(RoadEnvelope.check(face.asPier(),deck)!=null){changed=true;break outer;}
                if(changed)put(new RoadGraph.Segment(road.start(),road.end(),edge.withSupports(BridgePiers.Layout.UNPLANNED.withRun(supports.offset(),supports.runLength()))));
            }
        }
    }
    private static LaneTapers.Lane findLane(CrossSection profile,String id){return LaneTapers.lanes(profile).stream().filter(l->l.id().equals(id)).findFirst().orElse(null);}
    private static LaneTapers.Lane lane(CrossSection profile,String id){
        var lane=findLane(profile,id);if(lane==null)throw new IllegalArgumentException("端头车道已改变，请重新选择接入车道");return lane;
    }
    private static String receiving(CrossSection profile,LaneTapers.Lane source,int side){
        return LaneTapers.lanes(profile).stream().filter(l->l.flow()==source.flow()&&(l.center()-source.center())*side<0&&LaneTapers.adjacent(source,l))
                .min(Comparator.comparingDouble(l->Math.abs(l.center()-source.center()))).map(LaneTapers.Lane::id).orElse(LaneTapers.CLOSED_EDGE);
    }
    private FreeRampPlanner(){}
}
