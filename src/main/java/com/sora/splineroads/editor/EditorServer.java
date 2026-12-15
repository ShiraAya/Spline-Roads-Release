package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.rail.RailSelection;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.ChunkWatchEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads")
public final class EditorServer {
    // At most one preview of each kind per player. New input, cancel, logout and dimension
    // changes release it; commit checks the actual graph/terrain instead of a wall-clock lease.
    record Candidate(UUID token, ServerLevel level, long revision, SpatialRoads.Geometry geometry,EditHistory.Change change,List<SpatialRoads.Geometry> after,Map<Long,Long> terrainSnapshot,RoadGraph.Node end,List<RoadJunctions.Hub> junctions) {}
    private static final Map<UUID, Candidate> plans = new HashMap<>();
    private record Batch(UUID token,long revision,ServerLevel level,EditHistory.Change change,List<SpatialRoads.Geometry> after,Map<Long,Long> terrainSnapshot,String operation){}
    private static final Map<UUID,Batch> batches=new HashMap<>();
    private record RailDraft(UUID sequence,List<RailSelection.Pair> pairs,RailFittings fittings,double width){}
    private static final Map<UUID,RailDraft> rails=new HashMap<>();
    private static final Map<UUID, Set<Long>> watches = new HashMap<>();

    public static void handle(ServerPlayer player, CompoundTag t) {
        if("useTollGate".equals(t.getString("Action"))){
            if(t.hasUUID("Target"))TollGates.use(player,t.getUUID("Target"));
            return;
        }
        if("useStreetDecor".equals(t.getString("Action"))){
            if(t.hasUUID("Target"))StreetDecorInteraction.use(player,t.getUUID("Target"));
            return;
        }
        if(RoadMapNetwork.handle(player,t))return;
        var level = player.serverLevel();
        var response = EditorNetwork.message("status");
        response.putLong("Request",t.getLong("Request"));
        if(SignTextEdits.action(t.getString("Action")))response.putBoolean("SignTextReply",true);
        if(t.getString("Action").equals("openSignText"))response.putBoolean("SignTextOpening",true);
        try {
            if("surfaceDecor".equals(t.getString("Action"))){
                response.putBoolean("SurfaceDecorReply",true);
                if(!player.mayBuild()||player.isSpectator())throw new IllegalArgumentException("需要建造权限");
                SurfaceDecorations.command(player,t,response);EditorNetwork.tell(player,response);return;
            }
            if (!player.isCreative() || !player.mayBuild()) throw new IllegalArgumentException("需要创造模式建造权限");
            t.remove("RampDraft");t.remove("SurveyChunks");t.remove("SurveySavedTurn");
            if(t.getString("Action").equals("cameraView")){
                var normal=watches.getOrDefault(player.getUUID(),Set.of());
                if(t.getBoolean("Close"))EditorChunkView.close(player,normal);
                else EditorChunkView.update(player,new net.minecraft.world.level.ChunkPos(t.getLong("Center")),t.contains("Radius")?t.getInt("Radius"):player.server.getPlayerList().getViewDistance(),normal,
                        t.hasUUID("ViewRequest")?t.getUUID("ViewRequest"):null);
                return;
            }
            var store = GraphStorage.in(level);
            switch(t.getString("Action")) {
                case "parkingArea" -> {
                    ParkingArea.build(player,store,t);return;
                }
                case "cancelParking" -> {
                    store.parking.cancel(player);return;
                }
                case "plantArea" -> {
                    int count=AreaPlanting.plant(player,store,t);
                    response.putBoolean("Planted",true);response.putString("Text","已种植 "+count+" 棵树，可整批撤销");
                }
                case "streetDecor" -> StreetDecorStore.command(player,t,response);
                case "openSignText", "saveSignText", "cancelSignText" -> SignTextEdits.command(player,store,t,response);
                case "draftJob" -> {
                    response.putBoolean("DraftJobReply",true);
                    if(!t.hasUUID("JobId")||!Set.of("startDraft","list","page","build").contains(t.getString("Op")))
                        throw new IllegalArgumentException("无效的草稿任务操作");
                    response.putBoolean("PageOnly",t.getString("Op").equals("page"));
                    var job=store.jobs.command(player,store,t,response);
                    if(t.getString("Op").equals("list"))previewDrawingJob(response,store,job);
                    if(t.getBoolean("SlipPreview") && t.getString("Op").equals("list") && job!=null && !job.paused
                            && job.phase==ConstructionJobs.Phase.REVIEW && job.editRequest!=null
                            && Set.of("slip","turn","restoreSlip").contains(job.editRequest.getString("Op")) && job.steps.size()==1){
                        previewLaneMesh(response,store,job.steps.get(0));
                    }
                    if(t.getBoolean("NodePreview")&&t.getString("Op").equals("list")&&job!=null&&!job.paused
                            &&job.phase==ConstructionJobs.Phase.REVIEW&&job.editRequest!=null&&job.editRequest.getString("Op").equals("nodeBatch"))
                        previewLaneMesh(response,store,job.previewChange());
                    if(t.getBoolean("DrawnAccessPreview")&&t.getString("Op").equals("list")&&job!=null&&!job.paused
                            &&job.phase==ConstructionJobs.Phase.REVIEW&&job.editRequest!=null&&job.editRequest.getString("Op").equals("drawnAccess"))
                        previewLaneMesh(response,store,job.previewChange());
                    if(t.getBoolean("TollPreview")&&t.getString("Op").equals("list")&&job!=null&&!job.paused
                            &&job.phase==ConstructionJobs.Phase.REVIEW&&job.editRequest!=null
                            &&Set.of("inlineToll","refitToll").contains(job.editRequest.getString("Op")))
                        previewToll(response,store,job.previewChange());
                    if(t.getBoolean("FreeRampPreview")&&t.getString("Op").equals("list")&&job!=null&&!job.paused
                            &&job.phase==ConstructionJobs.Phase.REVIEW&&job.freeRampEdit()){
                        var change=job.previewChange();previewLaneMesh(response,store,change);
                        var previews=new ListTag();for(var segment:change.after())previews.add(GraphStorage.writeSegment(segment));response.put("PreviewSegments",previews);
                        var removed=new ListTag();for(var old:change.before()){var row=new CompoundTag();row.putUUID("Id",old.edge().id());removed.add(row);}response.put("Removal",removed);
                    }
                }
                case "job" -> {
                    response.putBoolean("JobReply",true);
                    store.jobs.command(player,store,t,response);
                }
                case "batchPrepare" -> {
                    LatestPreviewWork.check();
                    plans.remove(player.getUUID());batches.remove(player.getUUID());
                    if(t.getString("Op").equals("freeRamp"))store.jobs.discardOtherFreeRampPreviews(player,store,t.hasUUID("DraftId")?t.getUUID("DraftId"):null);
                    if(t.getString("Op").equals("nodeBatch")&&!t.hasUUID("DraftId"))throw new IllegalArgumentException("节点批次缺少预览标识");
                    if(t.hasUUID("Inspection")){store.jobs.acceptInspection(player,store,t.getUUID("Inspection"),response);break;}
                    if(t.hasUUID("DraftId")&&store.jobs.reuseDraft(player,store,t,response))break;
                    EditHistory.Change proposed;
                    try{proposed=changes(player,store,t);}
                    catch(BuildWorkload.NeedsChunks missing){
                        if(!surveysTurn(t))throw missing;
                        response.putString("QueueReason","需要载入转弯车道的地形");
                        store.jobs.enqueueSlipSurvey(player,store,t,response);
                        break;
                    }
                    LatestPreviewWork.check();
                    if(t.getString("Op").equals("copy"))NewRampPolicy.requireCopy(proposed.after());
                    if(Set.of("inlineToll","refitToll").contains(t.getString("Op")))previewToll(response,store,proposed);
                    boolean assembly=java.util.stream.Stream.concat(proposed.before().stream(),proposed.after().stream()).anyMatch(s->s.edge().interchange()!=null);
                    if((t.getString("Op").equals("railWire")||assembly&&Set.of("roadName","speedLimit").contains(t.getString("Op")))
                            &&proposed.before().equals(proposed.after()))throw new IllegalArgumentException("所选道路已使用此设置");
                    boolean fixtures=FixtureEdits.onlyFixtures(proposed);
                    boolean classicRules=t.getString("Op").equals("turn")&&proposed.after().stream().anyMatch(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN);
                    boolean deferredEdit=!fixtures&&(classicRules||assembly||Set.of("inlineToll","refitToll","structure","bridgeDesign","roundabout","slip","restoreSlip","drawnAccess","interchange","freeRamp").contains(t.getString("Op")));
                    if(t.contains("InterchangePairs"))response.put("InterchangePairs",t.getList("InterchangePairs",net.minecraft.nbt.Tag.TAG_COMPOUND).copy());
                    if(t.contains("RingImpact"))response.put("RingImpact",t.getList("RingImpact",net.minecraft.nbt.Tag.TAG_COMPOUND).copy());
                    if(t.getString("Op").equals("interchange")&&t.getBoolean("LayoutPreview")){
                        response.put("DesignCenter",t.getCompound("DesignCenter"));response.putDouble("DesignAngle",t.getDouble("DesignAngle"));
                        if(t.getBoolean("Place")){
                            var templateStyle=InterchangeLayout.Style.valueOf(t.getString("Style"));
                            InterchangeOptions.writeRoads(response,templateStyle,InterchangeOptions.readRoads(t,templateStyle));response.putString("TemplateStyle",t.getString("Style"));
                            response.putBoolean("TemplateMirror",t.getBoolean("Mirror"));response.putBoolean("TemplateToll",t.getBoolean("TrumpetToll"));
                            response.putInt("TemplateLoops",t.contains("LoopMask")?t.getInt("LoopMask"):InterchangeLayout.Style.valueOf(t.getString("Style")).defaultLoops());
                        }
                        if(t.contains("FittedPorts")){
                            response.put("FittedPorts",t.get("FittedPorts"));
                            for(var segment:proposed.after()){
                                var row=EditorNetwork.message("status");row.putLong("Request",t.getLong("Request"));
                                row.put("FittedRoad",GraphStorage.writeSegment(segment));EditorNetwork.tell(player,row);
                            }
                            // Existing diamond junctions are preview context, never replacement work.
                            for(var context:t.getList("DiamondContext",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                                var row=EditorNetwork.message("status");row.putLong("Request",t.getLong("Request"));
                                row.put("FittedRoad",context.copy());EditorNetwork.tell(player,row);
                            }
                        }
                        var approaches=new net.minecraft.nbt.ListTag();
                        for(var segment:proposed.after())if(!t.contains("FittedPorts")&&segment.edge().interchange()==null)approaches.add(GraphStorage.writeSegment(segment));
                        response.put("Approaches",approaches);
                        store.jobs.inspect(player,store,proposed,t,response);
                        response.putString("Text","正在预检 "+proposed.after().size()+" 段，将调整 "+proposed.before().size()+" 个既有路段");
                        break;
                    }
                    EditHistory.Change change;List<SpatialRoads.Geometry> geometry;
                    if(fixtures){
                        change=FixtureEdits.preserveTerrain(store,proposed);geometry=FixtureEdits.geometry(store,change);
                        FixtureEdits.validate(player,store,change,geometry);
                    }else if(InterchangeAttributes.only(proposed)){
                        change=FixtureEdits.preserveTerrain(store,proposed);
                        geometry=InterchangeAttributes.geometry(store,change);deferredEdit=false;
                    }else if(t.getString("Op").equals("dividerPaint")){
                        change=proposed;geometry=LaneMarkingEdit.geometry(store,change);deferredEdit=false;
                    }else try{
                        // Even a short ramp can have expensive host mouths, tunnel surveys or
                        // terrain work. Keep all ramp preparation on the resumable job path.
                        if(deferredEdit&&(t.getString("Op").equals("freeRamp")||assembly||t.getString("Op").equals("drawnAccess")||t.getBoolean("ManualQueue")||proposed.after().stream().anyMatch(s->store.workload.missing(level,SpatialRoads.Geometry.of(s)))||
                            proposed.before().stream().anyMatch(s->store.workload.missing(level,store.spatial.get(s.edge().id()))))){
                            store.jobs.enqueueEdit(player,store,proposed,t,response);break;
                        }
                        change=planStructures(level,store,proposed);
                        LatestPreviewWork.check();
                        if(Set.of("move","copy","node","handle","nodeBatch").contains(t.getString("Op")))store.spatial.checkEditedDepartures(change);
                        geometry=validateChange(player,store,change);
                        LatestPreviewWork.check();
                        change=preparePreviewTerrain(player,store,change,geometry);
                        LatestPreviewWork.check();
                    }catch(Footprint.BudgetExceeded|TerrainEdits.BudgetExceeded|BuildWorkload.NeedsChunks deferred){
                        if(!deferredEdit)throw deferred;
                        store.jobs.enqueueEdit(player,store,proposed,t,response);break;
                    }
                    if(deferredEdit&&store.workload.queueWrites(level,change.deltas().size())){
                        if(t.getString("Op").equals("freeRamp")){
                            store.jobs.enqueuePreparedFreeRamp(player,store,change,geometry,t,response);
                            previewLaneMesh(response,store,change);
                            var previews=new ListTag();for(var g:geometry)previews.add(GraphStorage.writeSegment(g.presented()));response.put("PreviewSegments",previews);
                            var removed=new ListTag();for(var old:change.before()){var row=new CompoundTag();row.putUUID("Id",old.edge().id());removed.add(row);}response.put("Removal",removed);
                        }else store.jobs.enqueueEdit(player,store,proposed,t,response);
                        break;
                    }
                    var batch=new Batch(UUID.randomUUID(),store.graph.revision(),level,change,geometry,fixtures?Map.of():ContinuousCollision.snapshot(level,geometry),t.getString("Op"));
                    TerrainEdits.preview(response,change.deltas(),0);
                    batches.put(player.getUUID(),batch);
                    response.putUUID("BatchToken",batch.token());
                    if(deferredEdit||Set.of("freeRamp","reverseTraffic").contains(t.getString("Op")))previewLaneMesh(response,store,change);
                    if(t.getString("Op").equals("freeRamp")){
                        response.putBoolean("FreeRamp",true);response.put("FreeRampDraft",t.getCompound("FreeRampDraft").copy());
                        response.put("FreeRampWarnings",t.getList("FreeRampWarnings",Tag.TAG_STRING).copy());
                        var removed=new ListTag();for(var old:change.before()){var row=new CompoundTag();row.putUUID("Id",old.edge().id());removed.add(row);}
                        response.put("Removal",removed);
                    }
                    if((!(classicRules||Set.of("slip","restoreSlip","drawnAccess").contains(t.getString("Op")))||!response.contains("LanePreviewRoads"))&&(classicRules||Set.of("railWire","gantry","paint","dividerPaint","handle","node","nodeBatch","move","profile","structure","taper","signal","inlineToll","refitToll","roundabout","slip","restoreSlip","drawnAccess","interchange","freeRamp","reverseTraffic").contains(t.getString("Op")))){
                        var previews=new net.minecraft.nbt.ListTag();for(var g:geometry)previews.add(GraphStorage.writeSegment(g.presented()));response.put("PreviewSegments",previews);
                    }
                    if(t.getString("Op").equals("taper"))response.putDouble("TaperLength",LaneMergeEdit.addedLength(change));
                    response.putString("Text","影响 "+change.before().size()+" 个已有路段，提交 "+change.after().size()+" 个路段");
                    if(fixtures)response.putString("Text","设施预览已就绪 · 确认后更新位置与文字");
                    if(t.getString("Op").equals("railWire"))response.putString("Text",t.getBoolean("Wire")?"添加接触网预览":"移除接触网预览");
                    if(t.getString("Op").equals("delete")){
                        var ids=new net.minecraft.nbt.ListTag();
                        for(var s:change.before()){var row=new CompoundTag();row.putUUID("Id",s.edge().id());ids.add(row);}
                        response.put("Removal",ids);response.putString("Text","拆除预览 · "+ids.size()+" 段（含依赖）");
                    }
                    if(Set.of("move","node","nodeBatch").contains(t.getString("Op"))){
                        if(change.after().stream().anyMatch(s->s.start().socket()!=null||s.end().socket()!=null)){
                            response.putBoolean("MovedSockets",true);previewLaneMesh(response,store,change);
                            response.putString("Text","平移预览 · 匝道接头局部调整");
                        }
                    }
                }
                case "batchCommit" -> {
                    var batch=batches.get(player.getUUID());
                    if(batch==null||batch.level()!=level||!batch.token().equals(t.getUUID("Token")))
                        throw new IllegalArgumentException("操作预览已被替换或取消，请重新预览");
                    batches.remove(player.getUUID());
                    if(batch.operation().equals("copy"))NewRampPolicy.requireCopy(batch.change().after());
                    recheck(player,store,batch.change(),batch.after(),batch.terrainSnapshot());
                    applyChange(player,store,batch.revision(),batch.change(),batch.after());
                    store.history.record(player.getUUID(),batch.change());checkpoint(player,batch.change());
                    response.putBoolean("BatchDone",true);response.putString("Text","变更已保存");
                }
                case "railPrepare" -> {
                    plans.remove(player.getUUID());batches.remove(player.getUUID());
                    var pairs=new ArrayList<RailSelection.Pair>();var data=t.getLongArray("TrackPairs");
                    if(data.length==0)data=new long[]{t.getLong("From"),t.getLong("To")};
                    if(data.length%2!=0||data.length>16)throw new IllegalArgumentException("请选择 1–8 对轨道端点");
                    var axes=t.getIntArray("CreateAxes");
                    if(axes.length!=0&&axes.length!=data.length/2)throw new IllegalArgumentException("轨道方向数量有误");
                    for(int i=0;i<data.length;i+=2){
                        var from=BlockPos.of(data[i]);var to=BlockPos.of(data[i+1]);
                        if(player.distanceToSqr(from.getCenter())>2048.0*2048||player.distanceToSqr(to.getCenter())>2048.0*2048)
                            throw new IllegalArgumentException("铁路选择超出编辑范围");
                        pairs.add(new RailSelection.Pair(from,to,axes.length==0?0:axes[i/2]));
                    }
                    var draft=new RailDraft(UUID.randomUUID(),List.copyOf(pairs),GraphStorage.fittings(t.getCompound("Fittings")),t.getDouble("BedWidth"));
                    rails.put(player.getUUID(),draft);
                    double height=t.getDouble("Clearance");
                    readRail(player,draft,response,beds->{
                        var segments=new ArrayList<RoadGraph.Segment>();
                        var preview=new net.minecraft.nbt.ListTag();
                        for(var bed:beds){
                            var path=bed.path();var points=path.points();
                            var a=new RoadGraph.Node(UUID.randomUUID(),points.get(0));var b=new RoadGraph.Node(UUID.randomUUID(),points.get(points.size()-1));
                            boolean embankment=t.getBoolean("Embankment");
                            var structure=t.contains("Structure")?RoadGraph.Structure.valueOf(t.getString("Structure")):RoadGraph.Structure.AUTO;
                            if(embankment&&structure!=RoadGraph.Structure.AUTO&&structure!=RoadGraph.Structure.GROUND)
                                throw new IllegalArgumentException("梯形路堤需要地面结构");
                            var profile=RailBeds.profile(bed.width(),embankment);
                            // Keep Create's frame on its terminal cross-section. The first chord of
                            // a curved track rotates a wide bed into the adjoining straight.
                            var out=RailSelection.curveHandle(level,draft.pairs(),path,true);
                            var in=RailSelection.curveHandle(level,draft.pairs(),path,false);
                            var edge=new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),out,in,
                                profile,height,embankment?RoadGraph.Structure.GROUND:structure,path,
                                embankment?BoundaryMesh.Policy.EMBANKMENT:GraphStorage.policy(t.getCompound("LeftBoundary")),
                                embankment?BoundaryMesh.Policy.EMBANKMENT:GraphStorage.policy(t.getCompound("RightBoundary")),!t.contains("TerrainWork")||t.getBoolean("TerrainWork"));
                            segments.add(new RoadGraph.Segment(a,b,edge));
                        }
                        var id=UUID.randomUUID();var base=planStructures(level,store,new EditHistory.Change(id,List.of(),segments));var geometry=validateChange(player,store,base);
                        for(var s:base.after())preview.add(GraphStorage.writeSegment(s));
                        var change=TerrainEdits.prepare(player,store,base,geometry);
                        var c=new Candidate(id,level,store.graph.revision(),geometry.get(0),change,geometry,ContinuousCollision.snapshot(level,geometry),segments.get(0).end(),List.of());
                        TerrainEdits.preview(response,c.change().deltas(),0);
                        plans.put(player.getUUID(),c);response.putUUID("Token",c.token());response.put("RailPreviews",preview);
                        response.putString("Text",draft.pairs().size()+" 股实轨 · "+beds.size()+" 座路基");
                    });
                    return;
                }
                case "prepare" -> {
                    rails.remove(player.getUUID());RailSelection.cancel(player.getUUID());
                    plans.remove(player.getUUID());batches.remove(player.getUUID());
                    var selectedProfile=inputProfile(t);
                    if(store.jobs.reuseDraft(player,store,t,response))break;
                    var curve = new RoadCurve(point(player,t,"Start"), point(player,t,"Out"),
                            point(player,t,"In"), point(player,t,"End"));
                    var a = RoadAccess.endpoint(store,curve.start(),selectedProfile);
                    var b = RoadAccess.endpoint(store,curve.end(),selectedProfile);
                    if (t.hasUUID("From")) {
                        var known = store.graph.node(t.getUUID("From"));
                        if (known == null || !known.position().equals(a.position())) throw new IllegalArgumentException("吸附节点已变化");
                        a = known;
                    }
                    if(t.hasUUID("To")){
                        var known=store.graph.node(t.getUUID("To"));
                        if(known==null||!known.position().equals(b.position()))throw new IllegalArgumentException("吸附终点已变化");
                        b=known;
                    }
                    var edge = new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),
                            selectedProfile,t.getDouble("Clearance"),RoadGraph.Structure.valueOf(t.getString("Structure")),RoadGraph.RailPath.NONE,
                            GraphStorage.policy(t.getCompound("LeftBoundary")),GraphStorage.policy(t.getCompound("RightBoundary")),!t.contains("TerrainWork")||t.getBoolean("TerrainWork"));
                    var authored=new RoadGraph.Segment(a,b,edge);
                    if(edge.profile().roadClass()==CrossSection.RoadClass.RAMP)prepareRoute(player,store,rampRoute(player,store,authored,t),t,response);
                    else if(t.contains("Toll"))prepareRoute(player,store,TollStation.plan(authored,GraphStorage.toll(t.getCompound("Toll"))),t,response);
                    else if(t.contains("ParallelRoad")||t.contains("ArcThrough")||t.contains("Via")||((edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure().tunnel())&&!edge.profile().bridge().equals(BridgeDesign.Settings.DEFAULT)))
                        {
                            var fitted=BridgeDesign.prepare(pathSegments(player,authored,t));
                            if(t.hasUUID("From")&&fitted.get(0).start().position().distance(a.position())>.001||
                               t.hasUUID("To")&&fitted.get(fitted.size()-1).end().position().distance(b.position())>.001)
                                throw new IllegalArgumentException("接坡延长会移动已吸附端点，请改为仅延长自由端");
                            prepareRoute(player,store,fitted,t,response);
                        }
                    else prepareRoad(player,store,authored,t,response);
                }
                case "commit" -> {
                    var candidate=takeCandidate(player,t.getUUID("Token"));
                    var geometry = candidate.geometry();
                    if(!geometry.segment().edge().rail().sources().isEmpty()){
                        var selection=rails.get(player.getUUID());
                        if(selection==null)throw new IllegalArgumentException("请重新选轨");
                        readRail(player,selection,response,beds->{
                            var prepared=candidate.after().stream().filter(g->!g.segment().edge().rail().sources().isEmpty()).map(g->new RailBeds.Bed(g.segment().edge().rail(),g.segment().edge().profile().width())).toList();
                            if(!beds.equals(prepared))throw new IllegalArgumentException("轨道在预览后发生变化");
                            finish(player,candidate,store,response);rails.remove(player.getUUID());
                        });
                        return;
                    }
                    finish(player,candidate,store,response);
                }
                case "undo","redo" -> {
                    store.parking.checkIdle(player);
                    boolean undo = t.getString("Action").equals("undo");
                    if(store.jobs.historyBusy(player,store,undo,response)||undo&&store.jobs.undoUnfinished(player,store,response))break;
                    var change=store.history.pending(player.getUUID(),undo);
                    if(store.parking.history(player,change.id(),undo,t.getLong("Request")))return;
                    if(change.decoration()!=null){
                        SurfaceDecorations.replay(player,store,change,undo);
                        response.putString("Text",(undo?"已撤销":"已重做")+(change.decoration().custom()?"自定义设施":"贴面装饰"));break;
                    }
                    if(AreaPlanting.isBlockEdit(change)){
                        String label=ParkingArea.checkHistory(level,change,undo);
                        AreaPlanting.apply(player,store,change,label);store.history.applied(player.getUUID(),undo);
                        store.parking.legacyApplied(change.id(),undo);
                        checkpoint(player,change);response.putString("Text",(undo?"已撤销":"已重做")+label);break;
                    }
                    if(change.before().isEmpty()&&change.after().isEmpty()){
                        store.jobs.replay(player,store,change.id(),undo,response);break;
                    }
                    try{
                        applyRoadHistory(player,store,change,undo);
                        response.putString("Text",undo?"已撤销":"已重做");
                    }catch(BuildWorkload.NeedsChunks missing){
                        store.jobs.awaitHistoryChunks(player,change,undo,t.getLong("Request"),missing.chunk);
                        response.putString("Text",undo?"正在载入撤销所需区块":"正在载入重做所需区块");
                    }
                }
                case "terrainPage" -> {
                    var c=plans.get(player.getUUID());var b=batches.get(player.getUUID());var token=t.getUUID("Token");
                    var change=c!=null&&c.token().equals(token)?c.change():b!=null&&b.token().equals(token)?b.change():null;
                    if(change==null)throw new IllegalArgumentException("方块差量预览已失效");
                    TerrainEdits.preview(response,change.deltas(),t.getInt("Page"));response.putBoolean("PageOnly",true);
                }
                case "cancel" -> {
                    if(t.hasUUID("NodeDraft"))store.jobs.discardNodePreview(player,store,t.getUUID("NodeDraft"));
                    if(t.hasUUID("FreeRampDraftId"))store.jobs.discardFreeRampPreview(player,store,t.getUUID("FreeRampDraftId"));
                    store.jobs.dropInspection(player);plans.remove(player.getUUID());batches.remove(player.getUUID());rails.remove(player.getUUID());RailSelection.cancel(player.getUUID());return;
                }
                default -> throw new IllegalArgumentException("未知的编辑操作");
            }
        } catch (IllegalArgumentException | IllegalStateException ex) {
            response.putBoolean("Error",true);
            if(ex instanceof LaneExitCrossing.Conflict conflict)response.put("ConflictAt",GraphStorage.point(conflict.at));
            if(ex instanceof RoadEnvelope.Conflict conflict){
                response.put("ConflictAt",GraphStorage.point(conflict.at));response.putBoolean("SurfaceConflict",true);
            }
            response.putString("Text",Objects.toString(ex.getMessage(),"操作无效"));
        }
        LatestPreviewWork.check();EditorNetwork.tell(player,response);
    }

    private static EditHistory.Change preparePreviewTerrain(ServerPlayer player,GraphStorage store,
            EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        var planning=new TerrainEdits.Preparation(player,store,change,geometry,pos->TerrainEdits.State.at(player.serverLevel(),pos));
        do{LatestPreviewWork.check();}while(!planning.advance());
        return planning.result();
    }

    static Candidate takeCandidate(ServerPlayer p,UUID token){
        var c=plans.get(p.getUUID());
        if(c==null||c.level()!=p.serverLevel()||!c.token().equals(token))throw new IllegalArgumentException("预览已被替换或取消，请重新确认");
        plans.remove(p.getUUID());
        return c;
    }
    static void prepareRoad(ServerPlayer p,GraphStorage store,RoadGraph.Segment road,CompoundTag input,CompoundTag reply){
        var level=p.serverLevel();var load=store.workload;
        String reason="地形勘测量超过本刻预算";
        if(!load.queueBeforeMesh(level,road)){
            try{
                long start=System.nanoTime();var geometry=SpatialRoads.Geometry.of(road);
                if(!load.missing(level,geometry)){
                    var c=candidate(p,store,geometry,pick(store,input,"StartPick"),pick(store,input,"EndPick"),input.getBoolean("OneSideContact"));load.planned(geometry,System.nanoTime()-start);
                    var edits=c.change().deltas();
                    if(!load.queueWrites(level,edits.size())){
                        TerrainEdits.preview(reply,edits,0);plans.put(p.getUUID(),c);reply.putUUID("Token",c.token());
                        previewSupports(reply,c.after());
                        previewJunctions(reply,c.junctions());
                        reply.putString("Text",c.junctions().isEmpty()?"预览已就绪":"平交预览 · "+c.junctions().size()+" 个路口");
                        previewSockets(reply,c.change().after(),road.start().id(),road.end().id());previewLaneMesh(reply,store,c.change());return;
                    }
                    reason="需分批写入地形方块";
                }else reason="需要载入沿线区块";
            }catch(Footprint.BudgetExceeded|TerrainEdits.BudgetExceeded|BuildWorkload.NeedsChunks deferred){
                reason=deferred instanceof BuildWorkload.NeedsChunks?"需要载入沿线区块":"地形修改需要分段规划";
            }
        }
        reply.putString("QueueReason",reason);
        store.jobs.enqueueDraft(p,store,List.of(road),input,reply);
    }
    static EditHistory.Change planStructures(ServerLevel level,GraphStorage store,EditHistory.Change change){
        return planStructures(level,store,change,Map.of());
    }
    static EditHistory.Change planStructures(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved){
        return planStructures(level,store,change,reserved,p0->com.sora.splineroads.RoadCollisionBlocks.terrain(level,p0));
    }
    static EditHistory.Change planStructures(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> blocks){
        return planStructures(level,store,change,reserved,blocks,List.of());
    }
    static EditHistory.Change planStructures(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> blocks,Collection<RoadGraph.Segment> lightingRoute){
        return planStructures(level,store,change,reserved,blocks,lightingRoute,List.of());
    }
    static EditHistory.Change planStructures(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> blocks,Collection<RoadGraph.Segment> lightingRoute,Collection<RoadGraph.Segment> pendingRemoval){
        LatestPreviewWork.check();
        change=transferDependencies(store,change);
        var excavated=ExcavationSurvey.plan(level,store,change);
        LatestPreviewWork.check();
        var supported=BridgeFoundations.plan(level,store,excavated,reserved,blocks,lightingRoute);
        LatestPreviewWork.check();
        var crossings=CyclePassagePlanner.plan(store,RailCrossingPlanner.plan(level,store,supported),lightingRoute,pendingRemoval);
        LatestPreviewWork.check();
        return StreetLighting.plan(level,store,crossings,reserved,blocks,lightingRoute);
    }
    static EditHistory.Change transferDependencies(GraphStorage store,EditHistory.Change change){
        var changed=new ArrayList<>(change.before());changed.addAll(change.after());var hosts=store.spatial.transferDependents(changed);
        if(hosts.isEmpty())return change;
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:change.before())before.put(road.edge().id(),road);for(var road:change.after())after.put(road.edge().id(),road);
        for(var id:hosts){
            // A deliberately removed host must not be reintroduced by derivation.
            if(before.containsKey(id))continue;var host=store.graph.segment(id);if(host==null)continue;
            before.put(id,host);after.putIfAbsent(id,host);
        }
        if(before.size()==change.before().size())return change;
        if(before.size()>1024||after.size()>1024)throw new IllegalArgumentException("内侧匝道与相连主路超过一次修改预算，请分段修改");
        // validateChange authorizes every added host and checks its loaded area,
        // exactly like any other road participating in this transaction.
        return new EditHistory.Change(change.id(),List.copyOf(before.values()),List.copyOf(after.values()),change.previous(),change.next(),change.shared());
    }
    static CrossSection inputProfile(CompoundTag tag){
        var profile=rampSection(tag,GraphStorage.readProfile(tag));
        if(profile.roadClass()==CrossSection.RoadClass.TURN_LANE)throw new IllegalArgumentException("请选择普通道路或高速道路断面");
        for(var band:profile.bands()){
            if(band.material().equals("splineroads:road/asphalt"))continue;
            var key=net.minecraft.resources.ResourceLocation.tryParse(band.material());
            if(key==null||!net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(key)){
                throw new IllegalArgumentException("目标世界缺少横截面材质："+band.material());
            }
        }
        return profile;
    }
    /** Canonicalize before endpoint offsets, preview reuse and saved survey input are derived. */
    static CrossSection rampSection(CompoundTag input,CrossSection requested){
        if(requested.roadClass()!=CrossSection.RoadClass.RAMP&&!input.contains("RampExit")&&!input.contains("RampEntry")&&!input.contains("RampConnection"))return requested;
        // Test the authored section before a fixed lane mode can replace it.
        if(input.getString("Action").equals("prepare")||input.getString("Op").equals("new"))NewRampPolicy.require(requested);
        var options=rampOptions(input);var selected=options.section(requested);
        if(!options.allowsCustomSection()){
            if(!selected.equals(requested)){
                // A width change moves the mouths. Refit from the authored points,
                // rather than send the former wide section's hidden cubics back in.
                input.remove("RampPlanCurves");input.remove("RampGeneratedVia");
            }
            // writeProfile omits default-valued options, so remove their old values too.
            for(var key:List.of("Profile","ProfileVersion","RoadName","RoadClass","SpeedLimit","BridgeDesign","WalkLamps","LampSide","LampSpacing","MedianConversion","Bands","DashedCenter","Markings"))input.remove(key);
            GraphStorage.writeProfile(input,selected);
        }
        return selected;
    }
    static void normalizeRampSectionRequest(CompoundTag input){
        if(input!=null&&input.contains("Bands"))rampSection(input,GraphStorage.readProfile(input));
    }
    static void requireRampSection(List<RoadGraph.Segment> roads,CompoundTag input){
        if(rampOptions(input).allowsCustomSection())return;
        for(var road:roads)if(road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP&&!road.edge().profile().equals(RampOptions.standardSection()))
            throw new IllegalArgumentException("当前汇出和汇入方式固定使用单车道无应急带匝道，请重新预览");
    }
    static CrossSection editedSection(RoadGraph.Edge installed,CrossSection requested){
        var options=installed.rampOptions();
        // A locked layout is unchanged; ordinary naming, lighting and speed edits
        // made after construction remain properties of that installed section.
        if(options!=null&&!options.allowsCustomSection())return installed.profile();
        return requested.withRoadName(installed.profile().roadName());
    }
    static List<RoadGraph.Segment> pathSegments(ServerPlayer p,RoadGraph.Segment road,CompoundTag input){
        var a=road.start().position();var b=road.end().position();
        if(input.hasUUID("ParallelRoad")){
            var store=GraphStorage.in(p.serverLevel());
            var reference=ParallelRoadGeometry.alignment(store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList(),input.getUUID("ParallelRoad"));
            var versions=new HashMap<UUID,Long>();
            for(var value:input.getList("ParallelReferences",Tag.TAG_COMPOUND)){var row=(CompoundTag)value;versions.put(row.getUUID("Id"),row.getLong("Version"));}
            if(versions.size()!=reference.size())throw new IllegalArgumentException("平行参考道路已变化，请重新选择");
            for(var segment:reference)if(!versions.containsKey(segment.edge().id())||versions.get(segment.edge().id())!=store.graph.versionOf(segment.edge().id()))
                throw new IllegalArgumentException("平行参考道路已变化，请重新选择");
            double distance=input.getDouble("ParallelDistance");int side=input.getInt("ParallelSide");
            if(!Double.isFinite(distance)||distance<0||Math.abs(side)!=1)throw new IllegalArgumentException("平行距离参数无效");
            if(input.contains("ParallelFrom")!=input.contains("ParallelTo"))throw new IllegalArgumentException("平行起终点参数不完整");
            var curves=input.contains("ParallelFrom")
                    ?ParallelRoadGeometry.curves(ParallelRoadGeometry.sources(reference),new ParallelRoadGeometry.Range(input.getDouble("ParallelFrom"),input.getDouble("ParallelTo"),distance*side,input.getDouble("ParallelY")))
                    :ParallelRoadGeometry.curves(reference,distance,side,input.getDouble("ParallelY"));
            for(var curve:curves)for(var point:List.of(curve.start(),curve.out(),curve.in(),curve.end()))checkPoint(p,point);
            if(curves.get(0).start().distance(a)>.02||curves.get(curves.size()-1).end().distance(b)>.02)
                throw new IllegalArgumentException("平行预览端点已变化，请重新放置");
            return CircularRoute.segments(road,curves);
        }
        if(input.contains("ArcThrough"))return CircularRoute.segments(road,CircularRoute.through(a,point(p,input,"ArcThrough"),b));
        if(!input.contains("Via"))return List.of(road);
        if(!(input.get("Via") instanceof net.minecraft.nbt.ListTag points)||points.size()>254||
            !points.isEmpty()&&points.getElementType()!=net.minecraft.nbt.Tag.TAG_COMPOUND)throw new IllegalArgumentException("曲线经过点数据无效");
        var through=new ArrayList<Point3>();
        for(int i=0;i<points.size();i++){
            var tag=points.getCompound(i);var location=GraphStorage.point(tag);checkPoint(p,location);through.add(location);
        }
        return CircularRoute.segments(road,ThroughRoute.curves(a,through,b));
    }
    static List<RoadGraph.Segment> rampRoute(ServerPlayer p,GraphStorage store,RoadGraph.Segment road,CompoundTag input){
        NewRampPolicy.require(road.edge().profile());
        var section=rampSection(input,road.edge().profile());
        if(!section.equals(road.edge().profile()))road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(section));
        var a=pick(store,input,"StartPick");var b=pick(store,input,"EndPick");
        NewRampPolicy.requirePicks(store.graph,a,b);
        if(a==null&&b==null||!input.getBoolean("FreeRampPort")&&(a==null||b==null)||a!=null&&a.side()!=0||b!=null&&b.side()!=0)
            throw new IllegalArgumentException("请选择机动车道；延伸匝道至少一端须有车道接点");
        var from=a==null?null:LaneJunctions.find(road.start(),List.of(store.graph.segment(a.road())),a);
        var to=b==null?null:LaneJunctions.find(road.end(),List.of(store.graph.segment(b.road())),b);
        var options=rampOptions(input);options.validate(from,to);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withRampOptions(options));
        var original=road;road=RampSections.moveEndpoints(road,from,to,options);
        final var ramp=road;
        var level=p.serverLevel();
        var chunks=new LinkedHashSet<Long>();var groundCache=new HashMap<Long,Integer>();
        boolean[] waitingForGround={false};
        var via=new ArrayList<Point3>();var points=input.getList("Via",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(points.size()>254)throw new IllegalArgumentException("匝道经过点过多");
        for(var item:points){var at=GraphStorage.point((CompoundTag)item);checkPoint(p,at);via.add(at);}
        var rampHosts=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var target:new LaneJunctions.Target[]{from,to})if(target!=null)
            for(var id:store.spatial.authoredRoad(target.host().edge().id())){
                var host=store.graph.segment(id);if(host!=null)rampHosts.put(id,host);
            }
        var hostFittings=rampHostFittings(rampHosts.values(),store.spatial);
        var hostGround=new RampGround(rampHosts.values().stream().flatMap(host->store.spatial.get(host.edge().id()).decks().stream()).toList());
        RampRouting.ClearanceSurvey survey=(point,r,base)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var g:store.spatial.query(point.x()-r,point.z()-r,point.x()+r,point.z()+r)){
                var alignment=g.segment().edge().alignment();
                rampObstacles(obstacles,g.decks(),point,r,ramp.edge().clearance(),alignment,"道路");
                rampObstacles(obstacles,hostFittings.getOrDefault(g.segment().edge().id(),g.fittings()),point,r,ramp.edge().clearance(),null,"道路设施");
            }
            double terrain=Double.NEGATIVE_INFINITY;var localGround=hostGround.at(point,r,base);
            for(int x=(int)Math.floor(point.x()-r);x<=Math.floor(point.x()+r);x++)
                for(int z=(int)Math.floor(point.z()-r);z<=Math.floor(point.z()+r);z++){
                    long chunk=net.minecraft.world.level.ChunkPos.asLong(x>>4,z>>4);chunks.add(chunk);
                    long key=net.minecraft.world.level.ChunkPos.asLong(x,z);Integer ground=groundCache.get(key);
                    if(ground==null){
                        if(!level.hasChunk(x>>4,z>>4)){waitingForGround[0]=true;ground=Integer.MIN_VALUE;}
                        else ground=rampGround(level,x,z);
                        groundCache.put(key,ground);
                    }
                    if(ground!=Integer.MIN_VALUE)terrain=Math.max(terrain,localGround.floor(x,z,ground));
                }
            boolean excavatable=ramp.edge().structure()==RoadGraph.Structure.AUTO||ramp.edge().structure().excavated();
            return new RampRouting.Clearance(level.getMinBuildHeight()+RoadEnvelope.THICKNESS+.01,
                    level.getMaxBuildHeight()-ramp.edge().clearance()-.01,terrain,excavatable,List.copyOf(obstacles));
        };
        var edited=rampPlan(p,input);
        var routed=edited.isEmpty()?RampRouting.fitClearance(road,from,to,via,options,survey,rampHosts.values())
                :RampRouting.fitEditedClearance(road,from,to,via,edited,options,survey,rampHosts.values());
        var fitted=routed.segments();var generated=new net.minecraft.nbt.ListTag();
        for(var point:routed.generatedVia())generated.add(GraphStorage.point(point));input.put("RampGeneratedVia",generated);
        input.remove("RampDraft");input.remove("SurveyChunks");
        if(waitingForGround[0]){
            input.put("RampDraft",GraphStorage.writeSegment(original));input.putLongArray("SurveyChunks",chunks.stream().mapToLong(Long::longValue).toArray());
        }
        return fitted;
    }
    /** Generated lamps on any work piece of the connected hosts are replanned with the
     * final mouth. A work cut must not turn a movable lamp base into a height constraint.
     * Piers, fixed fixtures and lamps on unrelated roads retain their collision envelopes. */
    static Map<UUID,List<RoadEnvelope.Deck>> rampHostFittings(Collection<RoadGraph.Segment> hosts,SpatialRoads spatial){
        var result=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var road:hosts){
            var host=spatial.get(road.edge().id());if(host==null)continue;
            var lamps=new HashSet<RoadFixtures.Part>();
            for(var site:host.segment().edge().streetLights())lamps.addAll(site.parts());
            if(lamps.isEmpty())continue;
            // Keep the original decks (including PIER contact metadata) for every fixed part.
            var removable=new HashSet<RoadEnvelope.Deck>();
            for(var part:lamps)removable.addAll(part.collision());
            result.put(road.edge().id(),host.fittings().stream().filter(face->!removable.contains(face)).toList());
        }
        return Map.copyOf(result);
    }
    private static List<RoadCurve> rampPlan(ServerPlayer player,CompoundTag input){
        if(!input.contains("RampPlanCurves"))return List.of();
        if(!(input.get("RampPlanCurves") instanceof net.minecraft.nbt.ListTag values)||values.isEmpty()
                ||values.size()>1024||values.getElementType()!=net.minecraft.nbt.Tag.TAG_COMPOUND)
            throw new IllegalArgumentException("匝道编辑曲线数据无效");
        var result=new ArrayList<RoadCurve>();
        for(var item:values){
            var value=(CompoundTag)item;
            for(var key:List.of("Start","Out","In","End"))
                if(!value.contains(key,net.minecraft.nbt.Tag.TAG_COMPOUND))throw new IllegalArgumentException("匝道编辑曲线缺少端点或切线");
            result.add(new RoadCurve(point(player,value,"Start"),point(player,value,"Out"),point(player,value,"In"),point(player,value,"End")));
        }
        return List.copyOf(result);
    }
    private static int rampGround(ServerLevel level,int x,int z){
        var map=net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;
        int top=level.getHeight(map,x,z);
        var pos=new BlockPos.MutableBlockPos();
        // Deck collision blocks also register with the heightmap. Their precise road and fixture
        // geometry is already surveyed above, including the permitted contact with each host.
        while(top>level.getMinBuildHeight()){
            var state=level.getBlockState(pos.set(x,top-1,z));
            if(!com.sora.splineroads.RoadCollisionBlocks.isDeck(state)&&map.isOpaque().test(state))break;
            top--;
        }
        return top;
    }
    private static void rampObstacles(List<RampRouting.Obstacle> out,List<RoadEnvelope.Deck> faces,Point3 p,double radius,double clearance,UUID pavement,String label){
        for(var deck:faces){
            var h=deck.heights(p.x()-radius,p.z()-radius,p.x()+radius,p.z()+radius);
            if(h!=null)out.add(new RampRouting.Obstacle(h[0]-deck.thickness()-clearance-.25,
                    h[1]+deck.clearance()+RoadEnvelope.THICKNESS+.25,pavement,label,deck));
        }
    }
    static void prepareRoute(ServerPlayer p,GraphStorage store,List<RoadGraph.Segment> roads,CompoundTag input,CompoundTag reply){
        normalizeRampSectionRequest(input);requireRampSection(roads,input);
        roads=store.spatial.continueMarkings(roads);
        var from=routePick(store,input,"StartPick");var to=routePick(store,input,"EndPick");
        roads=gradeLaneRoute(store,roads,from,to);store.spatial.checkContacts(roads,from,to);
        if(roads.get(0).edge().profile().roadClass()==CrossSection.RoadClass.RAMP)previewRamp(reply,roads,input);
        for(var s:roads){
            for(var pt:List.of(s.start().position(),s.end().position(),s.edge().out(),s.edge().in()))checkPoint(p,pt);
        }
        var level=p.serverLevel();var load=store.workload;
        if(input.contains("RampDraft")||input.getBoolean("ManualQueue")||roads.stream().anyMatch(s->load.queueBeforeMesh(level,s))){
            reply.putString("QueueReason",input.contains("RampDraft")?"匝道需要勘测路线":input.getBoolean("ManualQueue")?"已选后台施工":"地形勘测量超过本刻预算");store.jobs.enqueueDraft(p,store,roads,input,reply);return;}
        try{
            var inputs=roads.stream().map(SpatialRoads.Geometry::of).toList();
            if(inputs.stream().anyMatch(g->load.missing(level,g))){reply.putString("QueueReason","需要载入沿线区块");store.jobs.enqueueDraft(p,store,roads,input,reply);return;}
            var local=roads.get(0).edge().profile().roadClass()==CrossSection.RoadClass.RAMP&&!rampOptions(input).equals(RampOptions.DEFAULT)?store.planningCopy():store.planningArea(inputs);var touched=new LinkedHashSet<UUID>();var newNodes=new HashSet<UUID>();RoadGraph.Node last=roads.get(roads.size()-1).end();
            for(var g:inputs){
                var ids=new HashSet<UUID>();for(long key:g.chunks())ids.addAll(local.spatial.in(key));
                var neighbors=rampNeighborhood(local,ids,g==inputs.get(0)?from:null,g==inputs.get(inputs.size()-1)?to:null,rampOptions(input));
                var layout=RoadJunctions.connect(g.segment(),neighbors,g==inputs.get(0),g==inputs.get(inputs.size()-1),from,to,input.getBoolean("OneSideContact"),rampOptions(input),roads);
                var unit=new EditHistory.Change(UUID.randomUUID(),layout.before(),layout.after());authorize(p,local,unit);
                local.graph.replace(local.graph.revision(),unit.before(),unit.after(),p.getUUID(),administrator(p));
                for(var old:unit.before()){touched.add(old.edge().id());local.spatial.remove(old.edge().id());}
                for(var s:unit.after()){touched.add(s.edge().id());local.spatial.install(s);}
                for(var n:layout.junctions())newNodes.add(n.id());last=layout.end();
            }
            var before=touched.stream().map(store.graph::segment).filter(Objects::nonNull).toList();
            var after=touched.stream().map(local.graph::segment).filter(Objects::nonNull).toList();
            var token=UUID.randomUUID();var base=planStructures(level,store,new EditHistory.Change(token,before,after));
            var geometry=validateChange(p,store,base);var change=TerrainEdits.prepare(p,store,base,geometry);
            var edits=change.deltas();if(load.queueWrites(level,edits.size())){reply.putString("QueueReason","需分批写入地形方块");store.jobs.enqueueDraft(p,store,roads,input,reply);return;}
            var hubs=local.spatial.hubs().stream().filter(h->newNodes.contains(h.node().id())).toList();
            var accepted=new Candidate(token,level,store.graph.revision(),inputs.get(0),change,geometry,ContinuousCollision.snapshot(level,geometry),last,hubs);
            plans.put(p.getUUID(),accepted);reply.putUUID("Token",token);TerrainEdits.preview(reply,edits,0);previewJunctions(reply,hubs);
            previewSupports(reply,geometry);
            reply.putString("Text",input.contains("Toll")?"收费站预览已就绪":hubs.isEmpty()?"预览已就绪 · 1 条道路":"平交预览 · "+hubs.size()+" 个路口");
            previewSockets(reply,after,roads.get(0).start().id(),roads.get(roads.size()-1).end().id());
            previewLaneMesh(reply,store,change);
        }catch(Footprint.BudgetExceeded|TerrainEdits.BudgetExceeded|BuildWorkload.NeedsChunks deferred){reply.putString("QueueReason",deferred instanceof BuildWorkload.NeedsChunks?"需要载入沿线区块":"地形修改需要分段规划");store.jobs.enqueueDraft(p,store,roads,input,reply);}
    }
    static boolean rebuildsTurn(CompoundTag request){
        return "turn".equals(request.getString("Op"))&&request.contains("Turns",9)&&request.getList("Turns",10).isEmpty()
                &&!request.getBoolean("Auto")&&!request.contains("OneSide");
    }
    static boolean surveysTurn(CompoundTag request){return "slip".equals(request.getString("Op"))||rebuildsTurn(request)||request.getBoolean("SurveySavedTurn");}
    static SlipTurns.Ground slipTerrain(ServerLevel level,boolean leftTraffic){
        return (x,z,y)->{
                var point=BlockPos.containing(x,y,z);
                for(int i=0;i<=1;i++){
                    var p=point.below(i);if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
                    var state=com.sora.splineroads.RoadCollisionBlocks.terrain(level,p);
                    double highest=Double.NaN;
                    for(var box:state.getCollisionShape(level,p).toAabbs())if(x-p.getX()>=box.minX&&x-p.getX()<=box.maxX&&z-p.getZ()>=box.minZ&&z-p.getZ()<=box.maxZ&&p.getY()+box.minY<=y+1e-7)
                        highest=Double.isNaN(highest)?p.getY()+box.maxY:Math.max(highest,p.getY()+box.maxY);
                    if(Double.isFinite(highest))return Math.min(highest,y);
                }
                return Double.NaN;
        };
    }
    private static EditHistory.Change nodeChanges(ServerPlayer player,GraphStorage store,CompoundTag input){
        var edits=NodeEditDraft.read(input.getList("NodeEdits",Tag.TAG_COMPOUND));
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        var included=new HashSet<UUID>();var positions=new HashMap<UUID,Point3>();var moved=new HashSet<UUID>();
        for(var edit:edits){
            var road=store.graph.segment(edit.id());
            if(road==null||store.graph.versionOf(edit.id())!=edit.version())throw new IllegalArgumentException("节点批次中的道路已变化，请取消后重新选择");
            requireOwner(player,road);checkArea(player,store.spatial.get(edit.id()),road.edge().interchange()==null);
            for(var p:List.of(edit.start(),edit.end(),edit.out(),edit.in()))checkPoint(player,p);
            var e=road.edge();
            if(e.freeRamp()!=null)throw new IllegalArgumentException("请在自由匝道编辑中拖动途径点，已为此匝道保留完整草稿");
            if(e.toll()!=null||!e.rail().sources().isEmpty())throw new IllegalArgumentException("收费站与铁路几何需要通过对应工程修改");
            boolean endpoints=!edit.start().equals(road.start().position())||!edit.end().equals(road.end().position());
            if(e.interchange()!=null&&(endpoints||e.profile().roadClass()!=CrossSection.RoadClass.RAMP))
                throw new IllegalArgumentException("模板立交仅支持局部匝道曲线柄修改，节点需整体平移");
            var next=NodeEditDraft.apply(road,edit);included.add(edit.id());before.add(road);after.add(next);
            for(var n:List.of(next.start(),next.end())){
                var previous=positions.putIfAbsent(n.id(),n.position());
                if(previous!=null&&!previous.equals(n.position()))throw new IllegalArgumentException("同一节点在批次中出现了不同坐标");
                if(!n.position().equals(store.graph.node(n.id()).position()))moved.add(n.id());
            }
        }
        for(var id:moved)if(!included.containsAll(store.spatial.incident(id)))throw new IllegalArgumentException("节点连接的道路未全部加载，请加载后重新拖动");
        var change=new EditHistory.Change(UUID.randomUUID(),before,after);
        return LaneHostEdit.follow(store,change);
    }
    static EditHistory.Change changes(ServerPlayer player,GraphStorage store,CompoundTag t){
        if(t.getString("Op").equals("freeRamp"))return FreeRampPlanner.request(player,store,t);
        if(t.getString("Op").equals("dividerPaint"))return LaneMarkingEdit.plan(player,store,t);
        if(t.getString("Op").equals("nodeBatch"))return nodeChanges(player,store,t);
        var selected=t.getList("Selected",net.minecraft.nbt.Tag.TAG_COMPOUND).copy();
        var authored=FreeRampPlanner.authoredEdit(player,store,t,selected);if(authored!=null)return authored;
        if(t.getString("Op").equals("reverseTraffic"))return TrafficDirectionEdit.plan(player,store,selected);
        if(t.getString("Op").equals("drawnAccess")){
            var main=store.graph.segment(t.getUUID("Host"));var target=store.graph.segment(t.getUUID("Target"));var node=t.getUUID("Endpoint");
            if(main==null||target==null||main.edge().alignment().equals(target.edge().alignment())||main.edge().id().equals(target.edge().id())||
                store.graph.versionOf(main.edge().id())!=t.getLong("HostVersion")||store.graph.versionOf(target.edge().id())!=t.getLong("TargetVersion"))
                throw new IllegalArgumentException("所选道路已变更，请重新选点");
            if(store.spatial.incident(node).size()!=1||!store.spatial.incident(node).contains(target.edge().id()))throw new IllegalArgumentException("请选择只连接一条道路的高架或地道端点");
            requireOwner(player,target);
            var before=store.spatial.authoredRoad(main.edge().id()).stream().map(store.graph::segment).toList();
            for(var road:before){requireOwner(player,road);checkArea(player,store.spatial.get(road.edge().id()),false);}
            var curve=new RoadCurve(point(player,t,"Start"),point(player,t,"Out"),point(player,t,"In"),point(player,t,"End"));
            var a=new RoadGraph.Node(UUID.randomUUID(),curve.start());var b=new RoadGraph.Node(UUID.randomUUID(),curve.end());
            if(t.hasUUID("From")){
                var known=store.graph.node(t.getUUID("From"));
                if(known==null||!known.position().equals(a.position()))throw new IllegalArgumentException("吸附起点已变化");
                a=known;
            }
            if(t.hasUUID("To")){
                var known=store.graph.node(t.getUUID("To"));
                if(known==null||!known.position().equals(b.position()))throw new IllegalArgumentException("吸附终点已变化");
                b=known;
            }
            if(!a.id().equals(node)&&!b.id().equals(node))throw new IllegalArgumentException("绘制道路须吸附高架或地道端点");
            var edge=new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),inputProfile(t),
                    t.getDouble("Clearance"),RoadGraph.Structure.valueOf(t.getString("Structure")),RoadGraph.RailPath.NONE,
                    GraphStorage.policy(t.getCompound("LeftBoundary")),GraphStorage.policy(t.getCompound("RightBoundary")),!t.contains("TerrainWork")||t.getBoolean("TerrainWork"));
            NewRampPolicy.requireAccess(store.graph,edge.profile(),t);
            var drawn=pathSegments(player,new RoadGraph.Segment(a,b,edge),t);
            return new EditHistory.Change(UUID.randomUUID(),before,DrawnAccess.plan(before,main,t.getDouble("Station"),target,node,drawn,player.getUUID(),
                    t.contains("GroundFlow")?CrossSection.Flow.valueOf(t.getString("GroundFlow")):CrossSection.Flow.NONE));
        }
        if(t.getString("Op").equals("interchange"))return InterchangeEditor.request(player,store,t);
        if(t.getString("Op").equals("roundabout")){
            if(t.hasUUID("Ring")){
                var ids=store.spatial.alignment(t.getUUID("Ring"));
                var old=new LinkedHashMap<UUID,RoadGraph.Segment>();
                for(var item:selected){
                    var row=(CompoundTag)item;var id=row.getUUID("Id");var s=store.graph.segment(id);
                    if(s==null||!ids.contains(id)||store.graph.versionOf(id)!=row.getLong("Version"))throw new IllegalArgumentException("环岛已变化，请重新选择");
                    requireOwner(player,s);checkArea(player,store.spatial.get(id),false);
                    old.put(id,s);
                }
                if(!old.keySet().equals(ids))throw new IllegalArgumentException("请选中完整的环道");
                var before=List.copyOf(old.values());
                var ring=Roundabouts.refit(before,t.getDouble("Radius"),t.getInt("Lanes"),t.getBoolean("OuterRail"));
                var moved=new HashMap<UUID,RoadGraph.Node>();var approaches=new TreeSet<UUID>();
                for(var part:ring){
                    var node=part.start();
                    if(node.position().distance(store.graph.node(node.id()).position())<1e-7)continue;
                    moved.put(node.id(),node);approaches.addAll(store.spatial.incident(node.id()));
                }
                approaches.removeAll(ids);
                var after=new ArrayList<>(ring);
                for(var id:approaches){
                    var road=store.graph.segment(id);
                    var pieces=new ArrayList<>(List.of(road));
                    for(boolean start:List.of(true,false)){
                        var target=moved.get(start?road.start().id():road.end().id());
                        if(target==null)continue;
                        int i=start?0:pieces.size()-1;
                        pieces.addAll(i,RoadJunctions.moveRingApproach(pieces.remove(i),start,target));
                    }
                    old.put(id,road);after.addAll(pieces);
                }
                var change=LaneHostEdit.follow(store,new EditHistory.Change(UUID.randomUUID(),List.copyOf(old.values()),after));
                var impact=new net.minecraft.nbt.ListTag();
                for(var affected:change.before()){
                    requireOwner(player,affected);checkArea(player,store.spatial.get(affected.edge().id()),false);
                    if(ids.contains(affected.edge().id()))continue;
                    var row=new CompoundTag();row.putUUID("Id",affected.edge().id());impact.add(row);
                }
                t.put("RingImpact",impact);
                return change;
            }
            var center=GraphStorage.point(t.getCompound("Center"));checkPoint(player,center);
            var roads=Roundabouts.create(player.getUUID(),center,t.getDouble("Radius"),t.getInt("Lanes"),t.getBoolean("LeftTraffic"),t.getBoolean("OuterRail"),
                    RoadGraph.Structure.valueOf(t.getString("Structure")),t.getDouble("Clearance"));
            return new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
        }
        
        if(selected.isEmpty()||selected.size()>1024)throw new IllegalArgumentException("请选择资源预算内的路段");
        List<RoadGraph.Segment> before=new ArrayList<>(),after=new ArrayList<>();
        Map<UUID,RoadGraph.Node> copied=new HashMap<>();
        Map<UUID,UUID> copiedTapers=new HashMap<>();
        Map<UUID,UUID> copiedGroups=new HashMap<>();
        Map<UUID,UUID> copiedPorts=new HashMap<>();
        Map<UUID,UUID> copiedAlignments=new HashMap<>();
        String op=t.getString("Op");
        if(op.equals("junctionFixture")||op.equals("rampSign"))return FixtureEdits.change(player,store,selected,t);
        if(op.equals("interchangeSigns"))return refreshInterchangeSigns(player,store,selected);
        if(op.equals("slip")||op.equals("restoreSlip")){
            if(!t.hasUUID("Node")||op.equals("slip")&&!t.hasUUID("Main"))throw new IllegalArgumentException("请选择主路与现有平交路口");
            var center=store.graph.node(t.getUUID("Node"));if(center==null)throw new IllegalArgumentException("路口已变化");
            var ids=store.spatial.incident(center.id());var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var item:selected){
                var row=(CompoundTag)item;var id=row.getUUID("Id");var road=store.graph.segment(id);
                if(road==null||store.graph.versionOf(id)!=row.getLong("Version"))throw new IllegalArgumentException("路段已被修改，请重新预览");
                requireOwner(player,road);checkArea(player,store.spatial.get(id),false);roads.put(id,road);
            }
            if(!roads.keySet().equals(ids))throw new IllegalArgumentException("路口的连接已变化，请重新选择");
            var originals=List.copyOf(roads.values());
            if(op.equals("restoreSlip")){
                var f=originals.get(0).edge().form();
                if(f==null||originals.stream().anyMatch(s->s.edge().form()==null||s.edge().form().kind()!=RoadForm.Kind.CLASSIC_ARM||!s.edge().form().group().equals(f.group())))
                    throw new IllegalArgumentException("请选择同一独立转向路口");
                var group=store.graph.edges().stream().filter(e->e.form()!=null&&e.form().group().equals(f.group())).map(e->store.graph.segment(e.id())).toList();
                var members=group.stream().map(s->s.edge().id()).collect(java.util.stream.Collectors.toSet());
                for(var s:group){
                    requireOwner(player,s);checkArea(player,store.spatial.get(s.edge().id()),false);
                    if(s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN)for(var end:List.of(s.start(),s.end()))
                        if(!members.containsAll(store.spatial.incident(end.id()))||!members.containsAll(store.spatial.attachedAt(end.id())))
                            throw new IllegalArgumentException("独立转向车道还有其他接路，请先断开该接路");
                }
                return SignalPlacement.refit(store.spatial,center,group,ClassicTurnPaint.restore(center,group));
            }
            var hub=store.spatial.hub(center.id());if(hub==null||!t.hasUUID("ToArm"))throw new IllegalArgumentException("路口或所选转弯已变化");
            var choice=new SlipTurns.Choice(t.getUUID("Main"),t.getUUID("ToArm"),"");
            var hosts=new LinkedHashMap<UUID,RoadGraph.Segment>();
            var group=originals.stream().map(r->r.edge().form()).filter(Objects::nonNull).filter(RoadForm::classic).map(RoadForm::group).findFirst();
            var previous=group.stream().flatMap(g->store.graph.edges().stream().filter(e->e.form()!=null&&e.form().kind()==RoadForm.Kind.CLASSIC_TURN&&e.form().group().equals(g))).map(e->store.graph.segment(e.id())).toList();
            var result=SlipTurns.plan(hub,originals,choice,t.getBoolean("LeftTraffic"),player.getUUID(),
                node->store.spatial.incident(node).stream().map(store.graph::segment).toList(),hosts,slipTerrain(player.serverLevel(),t.getBoolean("LeftTraffic")),previous);
            for(var host:hosts.values()){requireOwner(player,host);roads.put(host.edge().id(),host);}
            return SignalPlacement.refit(store.spatial,center,List.copyOf(roads.values()),result);
        }
        if(op.equals("deleteTurn")){
            if(selected.size()!=1)throw new IllegalArgumentException("请选择一个立交转向");
            var row=selected.getCompound(0);var road=store.graph.segment(row.getUUID("Id"));
            if(road==null||road.edge().interchange()==null||road.edge().profile().roadClass()!=CrossSection.RoadClass.RAMP||store.graph.versionOf(road.edge().id())!=row.getLong("Version"))throw new IllegalArgumentException("立交匝道已改变");
            var turn=store.spatial.alignment(road.edge().alignment()).stream().map(store.graph::segment).filter(s->InterchangeLayout.same(s.edge(),road.edge())).toList();
            var remove=LaneHostEdit.dependentRemoval(store,turn);for(var item:remove)requireOwner(player,item);
            return new EditHistory.Change(UUID.randomUUID(),remove,List.of());
        }
        boolean interchangeProperty=(op.equals("speedLimit")||op.equals("roadName"))&&InterchangeAttributes.includeSections(store,selected);
        if(Set.of("move","copy","delete").contains(op)){
            var original=new HashSet<UUID>();for(var item:selected)original.add(((CompoundTag)item).getUUID("Id"));
            var forms=new HashSet<UUID>();
            for(var id:original){var road=store.graph.segment(id);if(road!=null&&road.edge().form()!=null)forms.add(road.edge().form().group());}
            if(op.equals("delete")&&original.size()==1){
                var selectedRoad=store.graph.segment(original.iterator().next());
                if(selectedRoad!=null&&selectedRoad.edge().form()!=null&&selectedRoad.edge().form().kind()==RoadForm.Kind.ACCESS_LINK){
                    var old=new ArrayList<RoadGraph.Segment>();var restored=new ArrayList<RoadGraph.Segment>();
                    for(var e:store.graph.edges())if(e.form()!=null&&forms.contains(e.form().group())){
                        var road=store.graph.segment(e.id());requireOwner(player,road);old.add(road);
                        if(e.form().kind()==RoadForm.Kind.ACCESS_HOST)restored.add(new RoadGraph.Segment(road.start(),road.end(),
                                e.withForm(null).withProfile(DrawnAccess.baseProfile(e.profile())).withStreetLights(List.of())));
                    }
                    return new EditHistory.Change(UUID.randomUUID(),old,restored);
                }
            }
            var stationIds=new HashSet<UUID>();
            if(!forms.isEmpty())for(var e:store.graph.edges())if(e.form()!=null&&forms.contains(e.form().group()))stationIds.add(e.id());
            for(var id:original){var segment=store.graph.segment(id);if(segment!=null&&(segment.edge().toll()!=null||segment.edge().freeRamp()!=null))stationIds.addAll(store.spatial.alignment(segment.edge().alignment()));}
            var groups=new HashSet<UUID>();
            for(var id:original){var s=store.graph.segment(id);if(s!=null&&s.edge().interchange()!=null)groups.add(s.edge().interchange().group());}
            if(!groups.isEmpty())for(var edge:store.graph.edges())if(edge.interchange()!=null&&groups.contains(edge.interchange().group()))stationIds.add(edge.id());
            stationIds.removeAll(original);for(var id:stationIds){var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);}
            if(selected.size()>1024)throw new IllegalArgumentException("站区所含路段超出一次操作预算");
        }
        if(op.equals("move")){
            var ids=new LinkedHashSet<UUID>();for(var item:selected)ids.add(((CompoundTag)item).getUUID("Id"));
            for(var id:LaneHostEdit.hostPieces(store,ids))if(!ids.contains(id)){
                var item=new CompoundTag();item.putUUID("Id",id);item.putLong("Version",store.graph.versionOf(id));selected.add(item);
            }
            if(selected.size()>1024)throw new IllegalArgumentException("联动路段超出本次批量操作预算");
        }
        RoadGraph.Node signalNode=null;
        for(var entry:selected){
            var item=(CompoundTag)entry;var id=item.getUUID("Id");var s=store.graph.segment(id);
            if(s==null||store.graph.versionOf(id)!=item.getLong("Version"))throw new IllegalArgumentException("选中路段已变化，请重新选择");
            requireOwner(player,s);
            boolean refreshAutomaticStructure=s.edge().interchange()!=null&&op.equals("structure")&&s.edge().structure()==RoadGraph.Structure.AUTO&&t.getString("Structure").equals("AUTO");
            if(s.edge().interchange()!=null&&!refreshAutomaticStructure&&!(s.edge().interchange().junctionApproach()&&(op.equals("turn")||op.equals("signal")))&&!(op.equals("handle")&&s.edge().profile().roadClass()==CrossSection.RoadClass.RAMP)&&!Set.of("move","copy","delete","gantry","speedLimit","roadName","bakeDeck").contains(op))throw new IllegalArgumentException("模板立交可整体平移、复制或拆除，也可重新应用自动结构");
            // Gantries use FixtureEdits' exact fixture collision/permission
            // checks below; they do not survey or alter the host's terrain.
            // Requiring every remote host chunk here aborts a valid single
            // install before its actual dimensions can even be validated.
            checkArea(player,store.spatial.get(id),s.edge().interchange()==null&&!op.equals("inlineToll")&&!op.equals("refitToll")&&!op.equals("gantry"));
            if(op.equals("bakeDeck")){before.add(s);after.add(s);continue;}
            if(s.edge().toll()!=null&&Set.of("handle","node","split","profile","taper").contains(op))throw new IllegalArgumentException("收费站几何由站区接口和通道参数确定，请选择整站操作");
            if(op.equals("refitToll")){
                if(selected.size()!=1||s.edge().toll()==null)throw new IllegalArgumentException("请选择一座已建收费站");
                var group=store.spatial.alignment(s.edge().alignment()).stream().map(store.graph::segment).filter(v->v.edge().toll()!=null).toList();
                for(var piece:group){requireOwner(player,piece);checkArea(player,store.spatial.get(piece.edge().id()),false);}
                var next=TollStation.refit(group,GraphStorage.toll(t.getCompound("Toll")),node->store.spatial.incident(node).size()>1);
                return new EditHistory.Change(UUID.randomUUID(),group,next);
            }
            if(op.equals("inlineToll")){
                if(selected.size()!=1)throw new IllegalArgumentException("请选择一条既有道路");
                var corridor=InlineStation.corridor(store.spatial.alignment(s.edge().alignment()).stream().map(store.graph::segment).toList(),id,node->store.spatial.incident(node).size());
                var next=InlineStation.insert(corridor,corridor.selectedOffset()+t.getDouble("Station"),GraphStorage.toll(t.getCompound("Toll")));
                for(var piece:next.before()){requireOwner(player,piece);checkArea(player,store.spatial.get(piece.edge().id()),false);}
                return new EditHistory.Change(UUID.randomUUID(),next.before(),next.after());
            }
            if(op.equals("taper")){
                if(selected.size()!=1)throw new IllegalArgumentException("请选择一条主路");
                return FreeRampPlanner.follow(store.graph,LaneMergeEdit.change(player.serverLevel(),store,s,t));
            }
            if(!op.equals("copy"))before.add(s);
            if(op.equals("delete"))continue;
            if(op.equals("railStyle")){
                var edge=s.edge();
                if(edge.rail().sources().isEmpty())throw new IllegalArgumentException("请选择已建铁路路基");
                boolean embankment=!edge.profile().id().equals("rail_embankment");
                if(!RailBeds.groundStyleAllowed(edge))throw new IllegalArgumentException("仅地面铁路路基可切换梯形样式");
                var style=RailBeds.restyle(edge.profile(),embankment);
                var policy=embankment?BoundaryMesh.Policy.EMBANKMENT:BoundaryMesh.Policy.AUTO;
                var updated=new RoadGraph.Edge(edge.id(),edge.owner(),edge.start(),edge.end(),edge.out(),edge.in(),style,edge.clearance(),
                        RoadGraph.Structure.GROUND,edge.rail(),policy,policy,edge.terrainWork(),edge.startPort(),edge.endPort(),
                        edge.paintPhase(),edge.gantries(),BridgePiers.Layout.UNPLANNED,RoadCut.Layout.NONE,edge.tapers(),edge.alignment(),
                        edge.toll(),edge.streetLights(),edge.crossings(),edge.cycleSpans(),edge.interchange(),edge.form(),edge.rampOptions()).withFreeRamp(edge.freeRamp());
                after.add(new RoadGraph.Segment(s.start(),s.end(),updated));continue;
            }
            if(op.equals("railWire")){
                var edge=s.edge();
                var fittings=edge.rail().fittings().withCatenary(t.getBoolean("Wire"));
                after.add(new RoadGraph.Segment(s.start(),s.end(),edge.withRailFittings(fittings)));continue;
            }
            if(interchangeProperty){
                if(!s.edge().rail().sources().isEmpty())throw new IllegalArgumentException("请分别选择公路或铁路路基");
                var edge=s.edge();var profile=edge.profile();
                if(op.equals("speedLimit")&&!t.contains("SpeedLimit",Tag.TAG_INT))throw new IllegalArgumentException("请输入路段限速");
                profile=op.equals("speedLimit")?profile.withSpeedLimit(t.getInt("SpeedLimit")):profile.withRoadName(t.getString("RoadName"));
                after.add(new RoadGraph.Segment(s.start(),s.end(),edge.withProfile(profile)));continue;
            }
            if(op.equals("railFence")){
                after.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withRailFence(RailFittings.Fence.valueOf(t.getString("Fence")))));continue;
            }
            if(s.edge().freeRamp()!=null&&Set.of("node","handle").contains(op))throw new IllegalArgumentException("请通过编辑匝道调整途径点与端头");
            if(!s.edge().rail().sources().isEmpty()&&!op.equals("boundary")&&!op.equals("structure"))throw new IllegalArgumentException("铁路几何需通过实轨重新生成");
            var a=s.start();var b=s.end();var e=s.edge();
            var out=e.out();var in=e.in();var profile=e.profile();double clearance=e.clearance();var newId=id;
            var left=e.leftBoundary();var right=e.rightBoundary();boolean terrainWork=e.terrainWork();var startPort=e.startPort();var endPort=e.endPort();double paintPhase=e.paintPhase();var gantries=e.gantries();
            var structure=e.structure();
            var supports=switch(op){case "move","copy","node","handle","elevation","profile","structure","bridgeDesign" -> BridgePiers.Layout.UNPLANNED;default -> e.supports();};
            var excavation=switch(op){case "move","copy","node","handle","elevation","profile","structure","bridgeDesign" -> RoadCut.Layout.NONE;default -> e.excavation();};
            var tapers=e.tapers();
            switch(op){
                case "structure" -> {
                    if(e.toll()!=null&&!refreshAutomaticStructure)throw new IllegalArgumentException("站区跨多个关联路段，当前不支持单独切换其中一段的结构");
                    structure=RoadGraph.Structure.valueOf(t.getString("Structure"));
                }
                case "bridgeDesign" -> {
                    if(e.toll()!=null||!e.rail().sources().isEmpty())throw new IllegalArgumentException("请选择普通道路或高速主线设置公路桥梁");
                    profile=profile.withBridge(inputProfile(t).bridge());
                    var requested=RoadGraph.Structure.valueOf(t.getString("Structure"));
                    if(requested!=RoadGraph.Structure.ELEVATED&&requested!=RoadGraph.Structure.TUNNEL&&requested!=RoadGraph.Structure.ARCH_TUNNEL)throw new IllegalArgumentException("请选择公路桥或公路隧道");
                    structure=requested;
                }
                case "elevation" -> {
                    if(!t.contains("Elevation",net.minecraft.nbt.Tag.TAG_DOUBLE)||!Double.isFinite(t.getDouble("Elevation")))throw new IllegalArgumentException("请输入有效标高");
                    double y=t.getDouble("Elevation");
                    if(e.toll()!=null)throw new IllegalArgumentException("请通过站区设计调整收费站标高");
                    a=a.moved(new Point3(a.position().x(),y,a.position().z()));b=b.moved(new Point3(b.position().x(),y,b.position().z()));
                    out=new Point3(out.x(),y,out.z());in=new Point3(in.x(),y,in.z());
                    gantries=gantries.stream().map(g->g.translate(new Point3(0,y-g.anchor().y(),0),false)).toList();
                }
                case "roadName" -> profile=profile.withRoadName(t.getString("RoadName"));
                case "speedLimit" -> {
                    if(!t.contains("SpeedLimit",net.minecraft.nbt.Tag.TAG_INT))throw new IllegalArgumentException("请输入路段限速");
                    profile=profile.withSpeedLimit(t.getInt("SpeedLimit"));
                }
                case "profile" -> profile=editedSection(e,inputProfile(t));
                case "gantry" -> {
                    if(selected.size()!=1)throw new IllegalArgumentException("请先选择一条道路");
                    var items=new ArrayList<>(gantries);var idToEdit=t.hasUUID("FixtureId")?t.getUUID("FixtureId"):null;
                    var prior=gantries.stream().filter(g->g.id().equals(idToEdit)).findFirst().orElse(null);
                    if(idToEdit!=null&&prior==null)throw new IllegalArgumentException("所选龙门架已变化");
                    items.remove(prior);
                    if(!t.getBoolean("Remove")){
                        var path=s.ribbon();double station=t.getDouble("Station");
                        if(!Double.isFinite(station)||station<0||station>path.length())throw new IllegalArgumentException("锚点里程超出路段");
                        var kind=Gantries.Kind.valueOf(t.getString("Kind"));if(!kind.available())throw new IllegalArgumentException("该标牌已移除");
                        var anchor=prior!=null&&Math.abs(Gantries.project(path,prior.anchor())-station)<.001?prior.anchor():path.station(station).center();
                        var fixture=new Gantries.Gantry(idToEdit==null?UUID.randomUUID():idToEdit,anchor,t.getDouble("Height"),Gantries.Kind.valueOf(t.getString("Kind")),
                            t.getBoolean("Reverse"),t.getString("MainText"),t.getString("SubText"),t.getDouble("Visible"),t.contains("Lanes")?GraphStorage.lanePanels(t):prior==null?Map.of():prior.lanes());
                        fixture=fixture.withAdvance(t.contains("Advance")?GraphStorage.gantryOptions(t.getCompound("Advance")):prior==null?AdvanceSigns.Options.DEFAULT:prior.advance());
                        fixture=fixture.withPose(t.contains("Pose")?GraphStorage.facilityPose(t.getCompound("Pose")):prior==null?FacilityTransform.Pose.IDENTITY:prior.pose());
                        fixture=Gantries.visibility(fixture,t.contains("Hidden")?t.getBoolean("Hidden"):prior!=null&&Gantries.hidden(prior));
                        items.add(prior==null?items.size():gantries.indexOf(prior),fixture.withLegends(t.contains("Legends")?GraphStorage.guideLegends(t):prior==null?Map.of():prior.legends()));
                    }
                    gantries=List.copyOf(items);
                }
                case "boundary" -> {
                    boolean isLeft=t.getBoolean("Left");terrainWork=t.getBoolean("TerrainWork");
                    var previous=isLeft?left:right;
                    var value=GraphStorage.policy(t.getCompound("Rule"));
                    var policy=t.contains("FromMeters")?previous.paint(t.getDouble("FromMeters"),t.getDouble("ToMeters"),value):
                        new BoundaryMesh.Policy(value.mode(),value.reach(),value.height(),value.material(),previous.ranges());
                    if(isLeft)left=policy;else right=policy;
                }
                case "signal" -> {
                    var target=t.getUUID("Node");var old=store.graph.node(target);
                    var hub=store.spatial.hubs().stream().filter(h->h.node().id().equals(target)).findFirst()
                        .orElseThrow(()->new IllegalArgumentException("路口已改变"));
                    if(!hub.cuts().containsKey(id)||hub.cuts().size()!=selected.size())throw new IllegalArgumentException("请选择路口的全部接入道路");
                    if(signalNode!=null){if(a.id().equals(target))a=signalNode;else b=signalNode;break;}
                    var changed=SignalPlacement.fit(store.spatial,hub,GraphStorage.signals(t.getCompound("Signal")),true);
                    signalNode=changed;
                    if(a.id().equals(target))a=changed;else b=changed;
                }
                case "turn" -> {
                    var target=t.getUUID("Node");var old=store.graph.node(target);
                    if(old==null||(!a.id().equals(target)&&!b.id().equals(target)))throw new IllegalArgumentException("请选择路口的所有接入道路");
                    var hub=store.spatial.hubs().stream().filter(v->v.node().id().equals(target)).findFirst().orElseThrow(()->new IllegalArgumentException("路口已改变"));
                    var rules=new HashMap<>(old.rules());
                    boolean oneSide=t.contains("OneSide")?t.getBoolean("OneSide"):old.oneSide();
                    if(t.contains("OneSide")&&(hub.cuts().size()!=selected.size()||oneSide&&RoadJunctions.sideBranch(hub.cuts().keySet().stream().map(store.graph::segment).map(s0->RoadJunctions.Arm.at(s0,old)).toList())==null))
                        throw new IllegalArgumentException("单边路口需要一条双向主路及同侧的一条支路");
                    if(t.getBoolean("Auto"))rules.clear();
                    else if(!t.contains("OneSide")){
                        var rows=new ArrayList<CompoundTag>();
                        if(t.contains("Turns")){
                            for(var value:t.getList("Turns",10))rows.add((CompoundTag)value);
                        }else{var row=t.getCompound("Turn").copy();row.putBoolean("Enabled",t.getBoolean("Enabled"));rows.add(row);}
                        var options=new HashMap<RoadGraph.TurnKey,Boolean>();for(var option:hub.options())options.put(option.key(),option.automatic());
                        if(rows.size()>options.size())throw new IllegalArgumentException("车道连接数量超出路口范围");
                        for(var row:rows){
                            var key=GraphStorage.turn(row);var automatic=options.get(key);
                            if(automatic==null)throw new IllegalArgumentException("车道连接已改变");
                            if(row.getBoolean("Enabled")==automatic)rules.remove(key);else rules.put(key,row.getBoolean("Enabled"));
                        }
                    }
                    var node=new RoadGraph.Node(target,old.position(),rules,old.socket(),old.signals(),old.curveCut(),oneSide,oneSide?old.mainPort():null,old.furniture());
                    if(a.id().equals(target))a=node;else b=node;
                    after.add(new RoadGraph.Segment(a,b,e));
                    continue;
                }
                case "copy","move" -> {
                    var offset=GraphStorage.point(t.getCompound("Offset"));
                    boolean duplicate=op.equals("copy");
                    a=translate(a,offset,copied,duplicate);b=translate(b,offset,copied,duplicate);
                    gantries=gantries.stream().map(g->g.translate(offset,duplicate)).toList();
                    out=shift(out,offset);in=shift(in,offset);if(duplicate){newId=UUID.randomUUID();startPort=RoadGraph.Edge.port(newId,true);endPort=RoadGraph.Edge.port(newId,false);copiedPorts.put(e.startPort(),startPort);copiedPorts.put(e.endPort(),endPort);}
                }
                case "handle" -> {
                    if(selected.size()!=1)throw new IllegalArgumentException("请选择一条道路的曲线柄");
                    var next=point(player,t,"Position");
                    if(t.getBoolean("Outgoing"))out=next;else in=next;
                }
                case "node" -> {
                    var target=t.getUUID("Node");var next=point(player,t,"Position");var old=store.graph.node(target);
                    if(old==null||(!a.id().equals(target)&&!b.id().equals(target)))throw new IllegalArgumentException("节点不属于选中路段");
                    var prev=old.position();var offset=new Point3(next.x()-prev.x(),next.y()-prev.y(),next.z()-prev.z());
                    if(a.id().equals(target)){a=a.moved(next);out=shift(out,offset);}
                    if(b.id().equals(target)){b=b.moved(next);in=shift(in,offset);}
                }
                case "split" -> {
                    double f=t.getDouble("Fraction");
                    if(!Double.isFinite(f)||f<=0||f>=1)throw new IllegalArgumentException("分割位置应位于路段内部");
                    if(e.form()!=null){
                        after.addAll(RoadJunctions.splitAt(s,f));
                        continue;
                    }
                    var p=a.position().mix(out,f);var q=out.mix(in,f);var r=in.mix(b.position(),f);
                    var u=p.mix(q,f);var v=q.mix(r,f);var mid=new RoadGraph.Node(UUID.randomUUID(),u.mix(v,f));
                    var first=RoadRibbon.of(new RoadCurve(a.position(),p,u,mid.position())).stations();
                    double meters=first.get(first.size()-1).length();
                    var original=s.ribbon();
                    after.add(new RoadGraph.Segment(a,mid,new RoadGraph.Edge(id,e.owner(),a.id(),mid.id(),p,u,profile,clearance,e.structure(),RoadGraph.RailPath.NONE,left.within(0,meters),right.within(0,meters),terrainWork,startPort,UUID.randomUUID(),paintPhase,Gantries.within(gantries,original,0,meters,false),supports.within(0,meters,false),excavation.within(0,meters),LaneTapers.within(tapers,0,meters),e.alignment()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp())));
                    tapers=LaneTapers.within(tapers,meters,Double.POSITIVE_INFINITY);
                    excavation=excavation.within(meters,Double.POSITIVE_INFINITY);
                    supports=supports.within(meters,Double.POSITIVE_INFINITY,true);
                    gantries=Gantries.within(gantries,original,meters,Double.POSITIVE_INFINITY,true);
                    paintPhase+=meters;
                    left=left.within(meters,Double.POSITIVE_INFINITY);right=right.within(meters,Double.POSITIVE_INFINITY);
                    a=mid;out=v;in=r;newId=UUID.randomUUID();startPort=RoadGraph.Edge.port(newId,true);
                }
                default -> throw new IllegalArgumentException("未知的批量操作");
            }
            if(!tapers.isEmpty()&&(op.equals("node")||op.equals("handle")))
                tapers=LaneTapers.reproject(tapers,s.ribbon(),RoadRibbon.of(new RoadCurve(a.position(),out,in,b.position())));
            if(op.equals("copy"))tapers=tapers.stream().map(v->new LaneTapers.Span(copiedTapers.computeIfAbsent(v.id(),ignored->UUID.randomUUID()),v.lane(),v.receiver(),v.from(),v.to(),v.begin(),v.end(),v.closedAt(),v.reopenAt(),v.painted(),v.outerBegin(),v.outerEnd())).toList();
            var alignment=op.equals("copy")?copiedAlignments.computeIfAbsent(e.alignment(),k->UUID.randomUUID()):e.alignment();
            after.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(newId,op.equals("copy")?player.getUUID():e.owner(),a.id(),b.id(),out,in,profile,clearance,structure,e.rail(),left,right,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp()).withToll(e.toll()).withInterchange(e.interchange()==null?null:op.equals("handle")?e.interchange().bend(s,out,in):op.equals("copy")?e.interchange().copy(copiedGroups.computeIfAbsent(e.interchange().group(),key->UUID.randomUUID())):e.interchange()).withForm(e.form()==null?null:op.equals("copy")?e.form().withGroup(copiedGroups.computeIfAbsent(e.form().group(),key->UUID.randomUUID())):e.form())));
        }
        if(op.equals("turn")&&!after.isEmpty()){
            var form=after.get(0).edge().form();
            UUID target=t.getUUID("Node");
            if(form!=null&&form.kind()==RoadForm.Kind.CLASSIC_ARM&&store.spatial.incident(target).stream().allMatch(id->{
                var other=store.graph.segment(id).edge().form();
                return other!=null&&other.kind()==RoadForm.Kind.CLASSIC_ARM&&other.group().equals(form.group());
            })){
                var first=after.get(0);
                var changed=first.start().id().equals(target)?first.start():first.end();
                var group=store.graph.edges().stream().filter(edge->edge.form()!=null&&edge.form().group().equals(form.group()))
                        .map(edge->store.graph.segment(edge.id())).toList();
                for(var road:group){requireOwner(player,road);checkArea(player,store.spatial.get(road.edge().id()),false);}
                // A lane edit also refreshes saved crossing landings and divider openings.
                t.putBoolean("SurveySavedTurn",true);
                boolean left=group.stream().anyMatch(section->section.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&section.edge().profile().id().endsWith("_left"));
                return SignalPlacement.refit(store.spatial,changed,group,ClassicTurnPaint.rebuild(changed,group,slipTerrain(player.serverLevel(),left),id->store.spatial.incident(id).stream().map(store.graph::segment).toList()));
            }
        }
        if(op.equals("bridgeDesign")){
            var ids=new HashSet<UUID>();var starts=new HashMap<UUID,RoadGraph.Segment>();var ends=new HashSet<UUID>();
            for(var segment:after){
                ids.add(segment.edge().id());ends.add(segment.end().id());
                if(starts.put(segment.start().id(),segment)!=null)throw new IllegalArgumentException("请逐座选择连续、无分叉的桥梁");
            }
            var ordered=new ArrayList<RoadGraph.Segment>();
            var first=after.stream().filter(s->!ends.contains(s.start().id())).findFirst().orElseThrow(()->new IllegalArgumentException("请选择有起终点的桥梁"));
            for(var s=first;s!=null&&ordered.size()<=after.size();s=starts.get(s.end().id()))ordered.add(s);
            if(ordered.size()!=after.size())throw new IllegalArgumentException("请选择一条连续的桥梁轴线");
            after=new ArrayList<>(BridgeDesign.prepare(ordered));
            for(var road:after)for(var node:List.of(road.start(),road.end())){
                var old=store.graph.node(node.id());
                if(old!=null&&old.position().distance(node.position())>.001&&store.spatial.incident(node.id()).stream().anyMatch(key->!ids.contains(key)))
                    throw new IllegalArgumentException("桥梁抬升将移动选区外道路的连接点");
            }
        }
        if(op.equals("copy"))LaneHostEdit.copiedTopology(store,copied,copiedPorts,after);
        if(op.equals("delete")){
            before=LaneHostEdit.dependentRemoval(store,before);
            if(before.size()>1024)throw new IllegalArgumentException("拆除范围超过批量预算，请先拆除依赖匝道");
        }
        if(op.equals("elevation")){
            var moved=new LinkedHashMap<UUID,RoadGraph.Node>();var edited=new HashSet<UUID>();
            for(var road:after){
                edited.add(road.edge().id());
                for(var node:List.of(road.start(),road.end()))if(!node.position().equals(store.graph.node(node.id()).position()))moved.put(node.id(),node);
            }
            var neighbors=new LinkedHashSet<UUID>();for(var id:moved.keySet())neighbors.addAll(store.spatial.incident(id));neighbors.removeAll(edited);
            for(var id:neighbors){
                var old=store.graph.segment(id);requireOwner(player,old);var e=old.edge();
                if(e.toll()!=null||e.interchange()!=null||!e.rail().sources().isEmpty())throw new IllegalArgumentException("相连站区或轨道需连同工程修改标高");
                var a=moved.getOrDefault(old.start().id(),old.start());var b=moved.getOrDefault(old.end().id(),old.end());
                var out=e.out().add(a.position().sub(old.start().position()));var in=e.in().add(b.position().sub(old.end().position()));
                var edge=new RoadGraph.Edge(e.id(),e.owner(),a.id(),b.id(),out,in,e.profile(),e.clearance(),e.structure(),e.rail(),e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),e.gantries(),BridgePiers.Layout.UNPLANNED,RoadCut.Layout.NONE,e.tapers(),e.alignment()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp()).withCrossings(e.crossings());
                before.add(old);after.add(new RoadGraph.Segment(a,b,edge));
            }
        }
        var change=op.equals("delete")?FreeRampPlanner.remove(store.graph,before):new EditHistory.Change(UUID.randomUUID(),before,after);
        return Set.of("move","node","handle","elevation","profile","structure","bridgeDesign").contains(op)?LaneHostEdit.follow(store,change):change;
    }
    private static Point3 shift(Point3 p,Point3 d){return new Point3(p.x()+d.x(),p.y()+d.y(),p.z()+d.z());}
    private static RoadGraph.Node translate(RoadGraph.Node node,Point3 offset,Map<UUID,RoadGraph.Node> copied,boolean duplicate){
        return copied.computeIfAbsent(node.id(),id->new RoadGraph.Node(duplicate?UUID.randomUUID():id,shift(node.position(),offset),duplicate?Map.of():node.rules(),duplicate?null:node.socket(),duplicate?TrafficSignals.NONE:node.signals(),node.curveCut(),node.oneSide(),node.mainPort(),duplicate?Map.of():node.furniture()));
    }
    static boolean administrator(ServerPlayer p){return p.serverLevel().getServer().getPlayerList().isOp(p.getGameProfile());}
    /** Explicit, previewable upgrade; loading a world must never rewrite its physical fixtures. */
    private static EditHistory.Change refreshInterchangeSigns(ServerPlayer player,GraphStorage store,ListTag selected){
        var groups=new LinkedHashSet<UUID>();var selectedIds=new HashSet<UUID>();
        for(var entry:selected){
            var item=(CompoundTag)entry;var id=item.getUUID("Id");var road=store.graph.segment(id);
            if(road==null||!item.contains("Version",Tag.TAG_LONG)||store.graph.versionOf(id)!=item.getLong("Version")||!selectedIds.add(id))
                throw new IllegalArgumentException("选中路段已变化，请重新选择");
            requireOwner(player,road);
            if(road.edge().interchange()==null)throw new IllegalArgumentException("请选择自动立交中的路段来更新出口牌");
            groups.add(road.edge().interchange().group());
        }
        var before=new ArrayList<RoadGraph.Segment>();var after=new ArrayList<RoadGraph.Segment>();
        for(var group:groups){
            var roads=store.graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().group().equals(group))
                .map(e->store.graph.segment(e.id())).sorted(Comparator.comparingInt(s->s.edge().interchange().order())).toList();
            if(before.size()+roads.size()>1024)throw new IllegalArgumentException("立交所含路段超出一次操作预算");
            for(var road:roads){requireOwner(player,road);checkArea(player,store.spatial.get(road.edge().id()),false);}
            before.addAll(roads);
            after.addAll(InterchangeSigns.decorate(new InterchangeLayout.Plan(roads,List.of())).roads());
        }
        if(before.equals(after))throw new IllegalArgumentException("所选立交的出口牌已是当前布局");
        return new EditHistory.Change(UUID.randomUUID(),List.copyOf(before),List.copyOf(after));
    }
    static void requireOwner(ServerPlayer p,RoadGraph.Segment road){
        if(!road.edge().owner().equals(p.getUUID())&&!administrator(p))throw new IllegalArgumentException("只有道路所有者或服务器管理员可修改此路段");
    }
    private static void authorize(ServerPlayer p,GraphStorage store,EditHistory.Change change){
        if(administrator(p))return;
        var oldPorts=new HashSet<UUID>();
        for(var s:change.before()){
            requireOwner(p,s);oldPorts.add(s.edge().startPort());oldPorts.add(s.edge().endPort());
        }
        for(var s:change.after()){
            requireOwner(p,s);
            for(var n:List.of(s.start(),s.end()))if(n.socket()!=null){
                for(var host:store.spatial.incident(n.socket().hostNode())){
                    var segment=store.graph.segment(host);if(LaneJunctions.attached(n,segment))requireOwner(p,segment);
                }
            }
            if(!oldPorts.contains(s.edge().startPort()))for(var id:store.spatial.incident(s.start().id()))requireOwner(p,store.graph.segment(id));
            if(!oldPorts.contains(s.edge().endPort()))for(var id:store.spatial.incident(s.end().id()))requireOwner(p,store.graph.segment(id));
        }
    }
    static List<SpatialRoads.Geometry> validateChange(ServerPlayer p,GraphStorage store,EditHistory.Change change){
        return validateChange(p,store,change,null);
    }
    static List<SpatialRoads.Geometry> validateChange(ServerPlayer p,GraphStorage store,EditHistory.Change change,SpatialRoads.Report report){
        var validation=new ChangeValidation(p,store,change,report);
        while(!validation.advance()){}
        return validation.result();
    }
    /** Exact validation is resumable between immutable road pieces. The queued editor
     * yields here; synchronous callers run the identical stages to completion. Every
     * world/permission check remains on the server thread and all pieces are checked. */
    static final class ChangeValidation {
        final ServerPlayer player;
        final GraphStorage store;
        final EditHistory.Change change;
        final long revision;
        private final Set<UUID> excluding=new HashSet<>(),transferAlignments=new HashSet<>();
        private final List<SpatialRoads.Geometry> geometry=new ArrayList<>();
        private final Map<UUID,List<SpatialRoads.Geometry>> joins=new HashMap<>(),attached=new HashMap<>();
        private final SpatialRoads inside=new SpatialRoads();
        private final SpatialRoads.Report reporter;
        private final SpatialRoads.Neighbors near;
        private final java.util.function.Function<SpatialRoads.Geometry,List<RoadEnvelope.Deck>> pavement;
        private SpatialRoads.ValidationSession session;
        private List<SpatialRoads.Geometry> ready;
        private int phase,index,progress;
        private boolean mouthChanged;
        ChangeValidation(ServerPlayer player,GraphStorage store,EditHistory.Change change,SpatialRoads.Report report){
            this.player=player;this.store=store;this.change=change;this.revision=store.graph.revision();reporter=report==null?SpatialRoads.REJECT:report;
            authorize(player,store,change);
            for(var old:change.before()){
                if(!old.equals(store.graph.segment(old.edge().id())))throw new IllegalArgumentException("路段已被修改");
                checkArea(player,store.spatial.get(old.edge().id()));excluding.add(old.edge().id());
            }
            validateLaneSockets(store,change,excluding);
            near=new SpatialRoads.Neighbors(){
                public List<SpatialRoads.Geometry> at(UUID node){
                    var peers=new ArrayList<>(joins.getOrDefault(node,List.of()));
                    for(var id:store.spatial.incident(node))if(!excluding.contains(id))peers.add(store.spatial.get(id));return peers;
                }
                public List<SpatialRoads.Geometry> attached(UUID node){
                    var peers=new ArrayList<>(attached.getOrDefault(node,List.of()));
                    for(var id:store.spatial.attachedAt(node))if(!excluding.contains(id))peers.add(store.spatial.get(id));return peers;
                }
                public boolean transfers(UUID alignment){return transferAlignments.contains(alignment)||store.spatial.hasLaneTransfers(alignment);}
            };
            pavement=new java.util.function.Function<SpatialRoads.Geometry,List<RoadEnvelope.Deck>>(){
                SpatialRoads projected;
                public List<RoadEnvelope.Deck> apply(SpatialRoads.Geometry g){
                    if(projected==null){
                        projected=store.spatial.planningCopy();projected.replaceGeometry(excluding,geometry);
                    }
                    return projected.solid(g.segment().edge().id());
                }
            };
        }
        int progress(){return progress;}
        private void indexGeometry(){
            joins.clear();attached.clear();
            for(var g:geometry)for(var n:List.of(g.segment().start(),g.segment().end())){
                joins.computeIfAbsent(n.id(),k->new ArrayList<>()).add(g);
                if(n.socket()!=null)attached.computeIfAbsent(n.socket().hostNode(),k->new ArrayList<>()).add(g);
            }
        }
        boolean advance(){
            LatestPreviewWork.check();
            if(store.graph.revision()!=revision)throw new IllegalStateException("路网在净空校验期间已变化，请重新预览");
            if(ready!=null)return true;
            if(phase==0){
                if(index<change.after().size()){
                    var s=change.after().get(index);
                    for(var point:List.of(s.start().position(),s.end().position(),s.edge().out(),s.edge().in()))checkPoint(player,point);
                    geometry.add(SpatialRoads.Geometry.of(s,store.spatial.guided(s)));index++;progress++;return false;
                }
                indexGeometry();
                for(var entry:attached.entrySet())for(var branch:entry.getValue())for(var socket:List.of(branch.segment().start(),branch.segment().end())){
                    if(socket.socket()==null||!socket.socket().hostNode().equals(entry.getKey()))continue;
                    for(var host:near.at(entry.getKey())){
                        var road=host.segment();if(!LaneJunctions.attached(socket,road))continue;
                        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(socket.socket().lane())).findFirst().orElse(null);
                        if(lane!=null&&(branch.segment().edge().ordinaryGradeConnection()||!RampOptions.outer(new LaneJunctions.Target(road,lane,road.start().id().equals(entry.getKey())?0:1,0,0))))transferAlignments.add(road.edge().alignment());
                    }
                }
                phase=1;index=0;progress++;return false;
            }
            if(phase==1){
                if(index<geometry.size()){
                    var source=geometry.get(index);var shaped=SpatialRoads.mouthGeometry(source,near);
                    if(shaped!=source){geometry.set(index,shaped);mouthChanged=true;}
                    index++;progress++;return false;
                }
                if(mouthChanged)indexGeometry();
                session=new SpatialRoads.ValidationSession(near,geometry);phase=2;index=0;progress++;return false;
            }
            if(index<geometry.size()){
                var g=geometry.get(index);
                store.spatial.validate(g,excluding,reporter,pavement,session);inside.validate(g,Set.of(),reporter,pavement,session);
                checkArea(player,g);inside.addForValidation(g);index++;progress++;
                if(index<geometry.size())return false;
            }
            ready=List.copyOf(geometry);return true;
        }
        List<SpatialRoads.Geometry> result(){
            if(ready==null)throw new IllegalStateException("道路净空校验尚未完成");
            return ready;
        }
    }
    private static void validateLaneSockets(GraphStorage store,EditHistory.Change change,Set<UUID> excluding){
        var endpoints=new HashMap<UUID,RoadGraph.Node>();var newArms=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:change.after())for(var node:List.of(road.start(),road.end())){
            newArms.computeIfAbsent(node.id(),k->new ArrayList<>()).add(road);
            if(node.socket()!=null)endpoints.put(node.id(),node);
        }
        for(var old:change.before())for(var node:List.of(old.start(),old.end())){
            for(var id:store.spatial.attachedAt(node.id()))if(!excluding.contains(id)){
                var retained=store.graph.segment(id);
                for(var n:List.of(retained.start(),retained.end()))if(n.socket()!=null)endpoints.put(n.id(),n);
            }
        }
        for(var endpoint:endpoints.values()){
            UUID id=endpoint.socket().hostNode();var arms=new ArrayList<>(newArms.getOrDefault(id,List.of()));
            for(var existing:store.spatial.incident(id))if(!excluding.contains(existing))arms.add(store.graph.segment(existing));
            if(arms.stream().noneMatch(s->LaneJunctions.sitsOnLane(endpoint,s)))
                throw new IllegalArgumentException(String.format(Locale.ROOT,
                        "接入口（%.2f, %.2f, %.2f）已离开目标车道，请重新吸附此端点或一并调整接入处",
                        endpoint.position().x(),endpoint.position().y(),endpoint.position().z()));
        }
    }
    static void applyRoadHistory(ServerPlayer player,GraphStorage store,EditHistory.Change change,boolean undo){
        var markings=LaneMarkingEdit.onlyMarkings(change);var textOnly=SignTextEdits.onlyText(change);var fixtures=FixtureEdits.onlyFixtures(change);
        boolean attributes=InterchangeAttributes.only(change);
        var geometry=attributes?InterchangeAttributes.geometry(store,change):textOnly?SignTextEdits.geometry(store,change):fixtures?FixtureEdits.geometry(store,change):markings?LaneMarkingEdit.geometry(store,change):validateChange(player,store,change);
        if(fixtures&&!textOnly)FixtureEdits.validate(player,store,change,geometry);
        if(!markings&&!textOnly&&!fixtures&&!attributes){
            var evaluated=TerrainEdits.prepare(player,store,change,geometry);
            if(!evaluated.next().equals(change.next())||!evaluated.shared().equals(change.shared()))throw new IllegalStateException("历史操作的地形条件已改变，请查看当前位置");
        }
        applyChange(player,store,store.graph.revision(),change,geometry);
        store.history.applied(player.getUUID(),undo);checkpoint(player,change);
    }
    static void checkpoint(ServerPlayer p,EditHistory.Change change){
        if(java.nio.file.Files.exists(TerrainJournal.file(p.serverLevel())))TerrainJournal.queueCheckpoint(p.serverLevel());
    }
    static void applyChange(ServerPlayer p,GraphStorage store,long expected,EditHistory.Change change,List<SpatialRoads.Geometry> after){
        applyChange(p,store,expected,change,after,null);
    }
    static void applyChange(ServerPlayer p,GraphStorage store,long expected,EditHistory.Change change,List<SpatialRoads.Geometry> after,BakedRoadDecks.Prepared baked){
        applyChange(p,store,expected,change,after,baked,false);
    }
    static void applyChange(ServerPlayer p,GraphStorage store,long expected,EditHistory.Change change,List<SpatialRoads.Geometry> after,BakedRoadDecks.Prepared baked,boolean interchange){
        authorize(p,store,change);
        var removed=change.before().stream().map(s->store.spatial.get(s.edge().id())).toList();
        var previousTracking=new HashMap<UUID,Set<Long>>();
        boolean textOnly=SignTextEdits.onlyText(change)||InterchangeAttributes.only(change);
        boolean fixtures=FixtureEdits.onlyFixtures(change);
        for(var old:removed){checkArea(p,old,!textOnly&&!fixtures);previousTracking.put(old.segment().edge().id(),store.spatial.trackingChunks(old));}
        if(store.graph.revision()!=expected)throw new IllegalStateException("路网版本已变化，请刷新预览");
        var edits=change.deltas();
        boolean markings=LaneMarkingEdit.onlyMarkings(change)||textOnly||fixtures;
        if(!markings)BridgeFoundations.verify(p.serverLevel(),change,after);
        TerrainEdits.verify(p,edits);
        if(!TerrainEdits.subset(store.terrain,change.before()).equals(change.previous()))throw new IllegalStateException("地形所有权已变化");
        if(!markings)edits=baked==null?BakedRoadDecks.plan(p,store,change,removed,after):baked.verify(p,store,change);
        long writeStart=System.nanoTime();var transaction=TerrainJournal.begin(p.serverLevel(),edits,interchange);boolean wrote=false;
        try{
            TerrainEdits.write(p.serverLevel(),edits);wrote=true;
            store.graph.replace(expected,change.before(),change.after(),p.getUUID(),administrator(p));
        }catch(RuntimeException error){
            if(wrote)TerrainEdits.write(p.serverLevel(),edits.stream().map(TerrainEdits.Delta::reversed).toList());
            if(transaction!=null)TerrainJournal.recover(p.serverLevel(),store);
            throw error;
        }
        store.workload.wrote(edits.size(),System.nanoTime()-writeStart);
        if(transaction!=null)store.lastTerrainTransaction=transaction;
        for(var s:change.before())store.terrain.remove(s.edge().id());store.terrain.putAll(change.next().entries());
        if(fixtures)for(var g:after)store.spatial.replaceFixtures(g);
        else store.spatial.replaceGeometry(removed.stream().map(g->g.segment().edge().id()).toList(),after);
        var changedSigns=fixtures?List.<SpatialRoads.Geometry>of():store.spatial.refreshGuides();
        ContinuousCollision.prepareVehicles(p.serverLevel(),true);
        var publishIds=new LinkedHashSet<UUID>();
        for(var g:after)publishIds.add(g.segment().edge().id());
        for(var g:changedSigns)publishIds.add(g.segment().edge().id());
        store.setDirty();
        if(fixtures){
            for(var g:after)publishReplacement(p.serverLevel(),g,previousTracking.get(g.segment().edge().id()),store.spatial.trackingChunks(g));
            return;
        }
        for(var old:removed)publish(p.serverLevel(),old,false,previousTracking.get(old.segment().edge().id()));
        for(var id:publishIds){
            var current=store.spatial.get(id);publish(p.serverLevel(),current,true,store.spatial.trackingChunks(current));
        }
    }
    private static void readRail(ServerPlayer p,RailDraft selection,CompoundTag response,java.util.function.Consumer<List<RailBeds.Bed>> use){
        var level=p.serverLevel();var id=p.getUUID();
        RailSelection.readAll(id,level,selection.pairs()).whenComplete((paths,error)->level.getServer().execute(()->{
            if(rails.get(id)!=selection||p.isRemoved()||p.serverLevel()!=level)return;
            try{
                if(!p.isCreative()||!p.mayBuild())throw new IllegalArgumentException("创造模式权限发生变化");
                if(error!=null)throw new IllegalArgumentException(Objects.toString(error.getMessage(),"读取轨道超时"));
                use.accept(RailBeds.arrange(paths,selection.fittings(),selection.width()));
            }catch(IllegalArgumentException | IllegalStateException ex){response.putBoolean("Error",true);response.putString("Text",ex.getMessage());}
            EditorNetwork.tell(p,response);
        }));
    }
    static void previewDrawingJob(CompoundTag reply,GraphStorage store,ConstructionJobs.Job job){
        if(job==null||job.paused||job.editRequest!=null||job.twoEndedRamp()
                ||job.phase!=ConstructionJobs.Phase.PLAN&&job.phase!=ConstructionJobs.Phase.REVIEW)return;
        Object source=job.terrainPlan!=null?job.terrainPlan.change:job.layout;
        if(job.drawingPreview==null||job.drawingPreviewSteps!=job.steps.size()
                ||job.drawingPreviewSource!=source||job.drawingPreviewRevision!=store.graph.revision()){
            var change=job.drawingPreviewChange();var snapshot=new CompoundTag();snapshot.putBoolean("DrawingPreview",true);
            snapshot.putUUID("DrawingPreviewId",UUID.randomUUID());
            var removed=new HashSet<UUID>();var removal=new ListTag();
            for(var old:change.before()){
                removed.add(old.edge().id());var item=new CompoundTag();item.putUUID("Id",old.edge().id());removal.add(item);
            }
            snapshot.put("Removal",removal);
            var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
            var arms=new HashMap<UUID,LinkedHashMap<UUID,RoadGraph.Segment>>();
            for(var road:change.after())for(var node:List.of(road.start(),road.end())){
                nodes.put(node.id(),node);arms.computeIfAbsent(node.id(),key->new LinkedHashMap<>()).put(road.edge().id(),road);
            }
            var hubs=new ArrayList<RoadJunctions.Hub>();
            for(var node:nodes.values()){
                var local=arms.get(node.id());
                for(var id:store.spatial.incident(node.id()))if(!removed.contains(id))local.putIfAbsent(id,store.graph.segment(id));
                if(local.size()<3)continue;
                var hub=RoadJunctions.hub(node,local.values());if(hub!=null)hubs.add(hub);
            }
            previewJunctions(snapshot,hubs);previewLaneMesh(snapshot,store,change);
            job.drawingPreview=snapshot;job.drawingPreviewSteps=job.steps.size();
            job.drawingPreviewSource=source;job.drawingPreviewRevision=store.graph.revision();
        }
        for(var key:job.drawingPreview.getAllKeys())reply.put(key,job.drawingPreview.get(key).copy());
    }
    private static void previewSupports(CompoundTag reply,List<SpatialRoads.Geometry> geometry){
        var tag=new net.minecraft.nbt.ListTag();int count=0;
        for(var g:geometry)if(g.segment().edge().supports().resolved()){
            tag.addAll(GraphStorage.writeSegment(g.segment()).getList("BridgePiers",net.minecraft.nbt.Tag.TAG_COMPOUND));count++;
        }
        if(count>0)reply.put("BridgePiers",tag);
        var cuts=new net.minecraft.nbt.ListTag();
        for(var g:geometry)if(g.segment().edge().excavation().resolved())cuts.add(GraphStorage.writeSegment(g.segment()));
        if(!cuts.isEmpty())reply.put("CutPreviews",cuts);
    }
    private static void previewJunctions(CompoundTag reply,List<RoadJunctions.Hub> hubs){
        var list=new net.minecraft.nbt.ListTag();int count=0;
        for(var hub:hubs){
            var node=GraphStorage.point(hub.node().position());var turns=new net.minecraft.nbt.ListTag();
            for(var t:hub.turns()){
                if(++count>200)throw new IllegalArgumentException("路口预览超出单条消息预算");
                var tag=new CompoundTag();tag.put("From",GraphStorage.point(t.a()));tag.put("To",GraphStorage.point(t.b()));tag.putString("Move",t.movement());turns.add(tag);
            }
            node.put("Turns",turns);list.add(node);
        }
        reply.put("Crossings",list);
    }
    static void previewSockets(CompoundTag reply,List<RoadGraph.Segment> after,UUID start,UUID end){
        var items=new net.minecraft.nbt.ListTag();var seen=new HashSet<UUID>();
        for(var s:after)for(var n:List.of(s.start(),s.end())){
            if(n.socket()==null||!seen.add(n.id())||!n.id().equals(start)&&!n.id().equals(end))continue;
            var item=GraphStorage.point(n.position());String lane=n.socket().lane().startsWith(RampSections.ADDED_PREFIX)?"新增外侧车道":n.socket().lane();
            String text=(n.id().equals(start)?"汇出":"汇入")+" · "+lane;
            item.putString("Label",text);item.putUUID("Host",n.socket().hostNode());items.add(item);
        }
        if(!items.isEmpty()){
            reply.put("LaneSockets",items);
            reply.putString("Text","车道连接预览 · "+items.getCompound(0).getString("Label")+(items.size()>1?" / "+items.getCompound(1).getString("Label"):""));
        }
    }
    static void previewToll(CompoundTag reply,GraphStorage store,EditHistory.Change change){
        // Geometry and booth models require no terrain survey. Keep them present while
        // the bounded planner checks terrain; the commit still uses the checked job.
        reply.putBoolean("TollPreview",true);previewLaneMesh(reply,store,change);
        var removal=new ListTag();for(var old:change.before()){var row=new CompoundTag();row.putUUID("Id",old.edge().id());removal.add(row);}reply.put("Removal",removal);
    }
    private static void previewLaneMesh(CompoundTag reply,GraphStorage store,EditHistory.Change change){
        if(!reply.getBoolean("DrawingPreview")&&reply.getList("Crossings",net.minecraft.nbt.Tag.TAG_COMPOUND).isEmpty()&&!reply.contains("LaneSockets")&&!reply.getBoolean("MovedSockets")&&change.after().stream().noneMatch(s->s.edge().toll()!=null||!s.edge().cycleSpans().isEmpty()||!s.edge().crossings().isEmpty()||!s.edge().profile().bridge().equals(BridgeDesign.Settings.DEFAULT)||s.edge().profile().lighting().side()!=StreetLights.Side.OFF||s.edge().profile().medianConversion()!=CrossSection.MedianConversion.OFF||Roundabouts.ring(s.edge().profile())||!s.edge().supports().spans().isEmpty()||s.edge().excavation().resolved()||s.edge().profile().roadClass()!=CrossSection.RoadClass.ORDINARY||s.edge().profile().bands().stream().anyMatch(b->b.tactile()||b.planting()!=CrossSection.Planting.NONE||b.kind()==CrossSection.Kind.PLANTING||b.kind()==CrossSection.Kind.BARRIER||b.kind()==CrossSection.Kind.NOISE_WALL)))return;
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var removed=change.before().stream().map(s->s.edge().id()).collect(java.util.stream.Collectors.toSet());
        for(var s:change.after())roads.put(s.edge().id(),s);
        for(var s:change.after())for(var n:List.of(s.start(),s.end()))if(n.socket()!=null){
            for(var id:store.spatial.incident(n.socket().hostNode()))if(!removed.contains(id))roads.putIfAbsent(id,store.graph.segment(id));
        }
        if(!reply.getList("Crossings",net.minecraft.nbt.Tag.TAG_COMPOUND).isEmpty()){
            for(var s:change.after())for(var n:List.of(s.start(),s.end()))
                for(var id:store.spatial.incident(n.id()))if(!removed.contains(id))roads.putIfAbsent(id,store.graph.segment(id));
        }
        var mesh=new net.minecraft.nbt.ListTag();for(var s:roads.values())mesh.add(GraphStorage.writeSegment(s));
        reply.put("LanePreviewRoads",mesh);
        var adjacent=new HashSet<UUID>();for(var s:roads.values())for(var n:List.of(s.start(),s.end()))adjacent.addAll(store.spatial.incident(n.id()));
        adjacent.removeAll(removed);adjacent.removeAll(roads.keySet());
        var context=new net.minecraft.nbt.ListTag();for(var id:adjacent)context.add(GraphStorage.writeSegment(store.graph.segment(id)));
        reply.put("LanePreviewContext",context);
    }
    static RampOptions rampOptions(CompoundTag input){
        if(input==null)return RampOptions.DEFAULT;
        try{return new RampOptions(input.contains("RampExit")?RampOptions.Exit.valueOf(input.getString("RampExit")):RampOptions.Exit.DIRECT,
                input.contains("RampEntry")?RampOptions.Entry.valueOf(input.getString("RampEntry")):RampOptions.Entry.DIRECT,
                input.contains("RampConnection")?RampOptions.Connection.valueOf(input.getString("RampConnection")):RampOptions.Connection.DIRECTIONAL);}
        catch(IllegalArgumentException ex){throw new IllegalArgumentException("匝道连接方式无效");}
    }
    static LaneJunctions.Choice routePick(GraphStorage store,CompoundTag input,String key){
        var choice=pick(store,input,key);
        return choice==null?null:RampSections.choice(choice,store.graph.segment(choice.road()),rampOptions(input),key.equals("StartPick"),rampSection(input,GraphStorage.readProfile(input)));
    }
    static List<RoadGraph.Segment> gradeLaneRoute(GraphStorage store,List<RoadGraph.Segment> route,
            LaneJunctions.Choice from,LaneJunctions.Choice to){
        var selected=new ArrayList<RoadGraph.Segment>();
        for(var pick:new LaneJunctions.Choice[]{from,to})if(pick!=null){
            var road=store.graph.segment(pick.road());if(road!=null&&!selected.contains(road))selected.add(road);
        }
        return RoadJunctions.gradeLaneRoute(route,selected,from,to);
    }
    static List<RoadGraph.Segment> rampNeighborhood(GraphStorage store,Set<UUID> nearby,LaneJunctions.Choice from,LaneJunctions.Choice to,RampOptions options){
        var ids=new LinkedHashSet<>(nearby);
        if(options.exit()!=RampOptions.Exit.DIRECT||options.entry()!=RampOptions.Entry.DIRECT)
            for(var pick:new LaneJunctions.Choice[]{from,to})if(pick!=null){
                // A previously connected endpoint may already have split the original chosen segment.
                var seed=store.graph.segment(pick.road());
                if(seed!=null)ids.addAll(store.spatial.authoredRoad(seed.edge().id()));
                else for(var edge:store.graph.edges())if(edge.alignment().equals(pick.alignment()))ids.add(edge.id());
            }
        return ids.stream().map(store.graph::segment).filter(Objects::nonNull).toList();
    }
    static void previewRamp(CompoundTag reply,List<RoadGraph.Segment> route,CompoundTag input){
        var curves=new net.minecraft.nbt.ListTag();
        for(var road:route){var c=road.curve();var t=new CompoundTag();t.put("Start",GraphStorage.point(c.start()));t.put("Out",GraphStorage.point(c.out()));t.put("In",GraphStorage.point(c.in()));t.put("End",GraphStorage.point(c.end()));curves.add(t);}
        reply.put("RampCurves",curves);reply.putBoolean("RampPreview",true);
        if(input!=null&&input.contains("RampGeneratedVia"))reply.put("RampGeneratedVia",input.get("RampGeneratedVia").copy());
    }
    static LaneJunctions.Choice pick(GraphStorage store,CompoundTag input,String key){
        var value=GraphStorage.choice(input,key);
        if(value==null)return null;
        var road=store.graph.segment(value.road());
        if(road==null||store.graph.versionOf(value.road())!=value.revision())throw new IllegalArgumentException("吸附的道路已改变，请重新点选");
        return new LaneJunctions.Choice(value.road(),value.lane(),value.side(),value.revision(),road.edge().alignment());
    }
    static Candidate candidate(ServerPlayer player,GraphStorage store,SpatialRoads.Geometry g){
        return candidate(player,store,g,null,null,false);
    }
    static Candidate candidate(ServerPlayer player,GraphStorage store,SpatialRoads.Geometry g,LaneJunctions.Choice from,LaneJunctions.Choice to,boolean singleSide){
        store.spatial.checkContacts(List.of(g.segment()),from,to);
        var level=player.serverLevel();var id=UUID.randomUUID();
        var nearby=new HashSet<UUID>();for(long chunk:g.chunks())nearby.addAll(store.spatial.in(chunk));
        var layout=RoadJunctions.connect(g.segment(),nearby.stream().map(key->store.graph.segment(key)).toList(),true,true,from,to,singleSide);
        for(var old:layout.before())requireOwner(player,old);
        var base=planStructures(level,store,new EditHistory.Change(id,layout.before(),layout.after()));List<SpatialRoads.Geometry> after;
        if(base.after().size()==1 && base.after().get(0)==g.segment()){authorize(player,store,base);store.spatial.validate(g);after=List.of(g);}
        else after=validateChange(player,store,base);
        var change=TerrainEdits.prepare(player,store,base,after);
        var hubs=new ArrayList<RoadJunctions.Hub>();
        for(var n:layout.junctions()){
            var arms=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var key:nearby){var s=store.graph.segment(key);if((s.start().id().equals(n.id())||s.end().id().equals(n.id()))&&!layout.before().contains(s))arms.put(key,s);}
            for(var s:layout.after())if(s.start().id().equals(n.id())||s.end().id().equals(n.id()))arms.put(s.edge().id(),s);
            var hub=RoadJunctions.hub(n,arms.values());if(hub!=null)hubs.add(hub);
        }
        return new Candidate(id,level,store.graph.revision(),g,change,after,ContinuousCollision.snapshot(level,after),layout.end(),List.copyOf(hubs));
    }
    private static void recheck(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry,Map<Long,Long> snapshot){
        if(InterchangeAttributes.only(change)){
            for(var g:geometry)checkArea(player,g,false);
            return;
        }
        if(FixtureEdits.onlyFixtures(change)){FixtureEdits.validate(player,store,change,geometry);return;}
        for(var g:geometry)checkArea(player,g);
        if(!LaneMarkingEdit.onlyMarkings(change)&&!ContinuousCollision.current(player.serverLevel(),snapshot)){
            ExcavationSurvey.verify(player.serverLevel(),store,change);
            BridgeFoundations.verifyExposure(player.serverLevel(),change,geometry);
            var updated=TerrainEdits.prepare(player,store,change,geometry);
            if(!updated.next().equals(change.next())||!updated.shared().equals(change.shared()))throw new IllegalStateException("地形在预览后已改变，请重新查看方块差量");
        }
    }
    static void finish(ServerPlayer player,Candidate c,GraphStorage store,CompoundTag response){
        if(c.geometry().segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP){
            NewRampPolicy.requireRoads(c.change().before());
            NewRampPolicy.requireRoads(c.change().after());
        }
        recheck(player,store,c.change(),c.after(),c.terrainSnapshot());
        applyChange(player,store,c.revision(),c.change(),c.after());store.history.record(player.getUUID(),c.change());checkpoint(player,c.change());
        response.put("End",GraphStorage.point(c.end().position()));
        response.putUUID("EndId",c.end().id());response.putString("Text","道路已建成");
    }

    private static Point3 point(ServerPlayer player, CompoundTag t,String key) {
        Point3 p = GraphStorage.point(t.getCompound(key));
        checkPoint(player,p);return p;
    }
    static void checkPoint(ServerPlayer player,Point3 p){
        if(Math.abs(p.x())>29999984||Math.abs(p.z())>29999984||
            p.y()<player.level().getMinBuildHeight()||p.y()>=player.level().getMaxBuildHeight()||
            !player.level().getWorldBorder().isWithinBounds(BlockPos.containing(p.x(),p.y(),p.z())))throw new IllegalArgumentException("坐标超出世界范围");
    }
    static void checkArea(ServerPlayer player,SpatialRoads.Geometry g){checkArea(player,g,true);}
    private static void checkArea(ServerPlayer player,SpatialRoads.Geometry g,boolean loaded) {
        var level = player.serverLevel();
        int y = (int)Math.floor(g.segment().start().position().y())-1;
        for (var c : g.cells()) {
            var pos = new BlockPos(c.x(),y,c.z());
            if(!level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(player,pos))
                throw new IllegalArgumentException("影响范围包含受保护位置或超出世界边界");
            if(loaded&&!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
        }
    }
    static void checkGround(ServerPlayer player,SpatialRoads.Geometry g) {
        checkArea(player,g);
        var level = player.serverLevel();
        var s = g.segment();
        double y = s.start().position().y();
        boolean flat=Math.rint(y)==y && s.end().position().y()==y && s.edge().out().y()==y && s.edge().in().y()==y;
        if(!flat || s.edge().structure()==RoadGraph.Structure.ELEVATED || !s.edge().rail().sources().isEmpty()){
            checkDeckTerrain(player,g);return;
        }
        double clearance = s.edge().clearance();
        if (y+clearance > level.getMaxBuildHeight()) throw new IllegalArgumentException("净空超出世界高度");
        for (var c : g.cells()) {
            var p = new BlockPos(c.x(),(int)y-1,c.z());
            if (s.edge().structure()==RoadGraph.Structure.GROUND && !Block.isShapeFullBlock(com.sora.splineroads.RoadCollisionBlocks.terrain(level,p).getCollisionShape(level,p)))
                throw new IllegalArgumentException("此处缺少完整地面承载："+p.toShortString());
            for (int h = 1; h <= Math.ceil(clearance); h++) {
                var pos = p.above(h);
                var shape = com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos).getCollisionShape(level,pos);
                if (!shape.isEmpty() && h-1+shape.min(net.minecraft.core.Direction.Axis.Y) < clearance)
                    throw new IllegalArgumentException("地形净空不足："+pos.toShortString());
            }
        }
    }
    private static void checkDeckTerrain(ServerPlayer player,SpatialRoads.Geometry g){
        var level=player.serverLevel();
        double clearance=g.segment().edge().clearance();
        for(var cell:g.cells()){
            for(var face:g.decks()){
                double[] range=face.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);
                if(range==null)continue;
                if(range[1]+clearance>level.getMaxBuildHeight() || range[0]<level.getMinBuildHeight())
                    throw new IllegalArgumentException("道路通行空间超出世界高度");
                for(int y=(int)Math.floor(range[0]);y<(int)Math.ceil(range[1]+clearance);y++){
                    var pos=new BlockPos(cell.x(),y,cell.z());
                    if((!g.segment().edge().rail().sources().isEmpty()||!g.segment().edge().crossings().isEmpty()) && RailSelection.preserve(com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos).getBlock()))continue;
                    var shape=com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos).getCollisionShape(level,pos);
                    for(var bounds:shape.toAabbs()){
                        var box=bounds.move(pos);
                        var h=face.heights(box.minX,box.minZ,box.maxX,box.maxZ);
                        if(h!=null && box.maxY>h[0]+1e-7 && box.minY<h[1]+clearance-1e-7)
                            throw new IllegalArgumentException("道路或通行净空与方块相交："+pos.toShortString());
                    }
                }
            }
        }
    }
    private static void change(ServerPlayer player,SpatialRoads.Geometry g,boolean add) {
        var t = EditorNetwork.message(add?"surface":"remove");
        if (add){t.put("Segment",GraphStorage.writeSegment(g.presented()));t.putLong("Version",GraphStorage.in(player.serverLevel()).graph.versionOf(g.segment().edge().id()));}
        else t.putUUID("Id",g.segment().edge().id());
        EditorNetwork.tell(player,t);
    }
    private static void publish(ServerLevel level,SpatialRoads.Geometry g,boolean add,Set<Long> chunks) {
        for (ServerPlayer player : level.players())
            if (!Collections.disjoint(watches.getOrDefault(player.getUUID(),Set.of()),chunks)||EditorChunkView.watches(player.getUUID(),chunks)) change(player,g,add);
    }
    private static void publishReplacement(ServerLevel level,SpatialRoads.Geometry geometry,Set<Long> before,Set<Long> after){
        for(var player:level.players()){
            var watched=watches.getOrDefault(player.getUUID(),Set.of());
            boolean now=!Collections.disjoint(watched,after)||EditorChunkView.watches(player.getUUID(),after);
            boolean old=!Collections.disjoint(watched,before)||EditorChunkView.watches(player.getUUID(),before);
            if(now)change(player,geometry,true);else if(old)change(player,geometry,false);
        }
    }
    @SubscribeEvent public static void tickLevel(net.minecraftforge.event.TickEvent.LevelTickEvent event){
        if(event.level instanceof ServerLevel level){
            var store=GraphStorage.in(level);
            if(event.phase==net.minecraftforge.event.TickEvent.Phase.END){
                ContinuousCollision.prepareVehicles(level);
                for(var p:level.players())EditorChunkView.tick(p,watches.getOrDefault(p.getUUID(),Set.of()));
                store.jobs.tick(level,store);
                store.parking.tick(level,store);
                StreetDecorStore.server(level).tickGates(level);
                store.gates.tick(level,store);
                store.access.tick(level,store);
                if(store.history.retentionChanged||store.jobs.retentionChanged)HistoryRetention.trimWorld(level.getServer());
            }
        }
    }
    static boolean watching(ServerPlayer player,long chunk){
        return watches.getOrDefault(player.getUUID(),Set.of()).contains(chunk)||EditorChunkView.watches(player.getUUID(),chunk);
    }
    static void cameraAdded(ServerPlayer p,long key,Set<Long> normal,Set<Long> extra){
        if(!normal.contains(key))StreetDecorStore.tracking(p,key,true);
        var index=GraphStorage.in(p.serverLevel()).spatial;
        for(var id:index.in(key))if(Collections.disjoint(normal,index.trackingChunks(index.get(id)))&&index.trackingChunks(index.get(id)).stream().noneMatch(k->k!=key&&extra.contains(k)))change(p,index.get(id),true);
    }
    static void cameraRemoved(ServerPlayer p,long key,Set<Long> normal,Set<Long> extra){
        if(!normal.contains(key))StreetDecorStore.tracking(p,key,false);
        var index=GraphStorage.in(p.serverLevel()).spatial;
        for(var id:index.in(key))if(Collections.disjoint(normal,index.trackingChunks(index.get(id)))&&Collections.disjoint(extra,index.trackingChunks(index.get(id))))change(p,index.get(id),false);
    }
    @SubscribeEvent public static void watch(ChunkWatchEvent.Watch event) {
        var p = event.getPlayer(); var set = watches.computeIfAbsent(p.getUUID(),id->new HashSet<>());
        long chunk = event.getPos().toLong();
        var index = GraphStorage.in(event.getLevel()).spatial;
        for (var id : index.in(chunk)) if (Collections.disjoint(set,index.trackingChunks(index.get(id)))) change(p,index.get(id),true);
        set.add(chunk);
        if(!EditorChunkView.watches(p.getUUID(),chunk))StreetDecorStore.tracking(p,chunk,true);
    }
    @SubscribeEvent public static void unwatch(ChunkWatchEvent.UnWatch event) {
        var p=event.getPlayer(); var set=watches.get(p.getUUID()); if (set==null) return;
        long chunk=event.getPos().toLong(); set.remove(chunk);
        if(!EditorChunkView.watches(p.getUUID(),chunk))StreetDecorStore.tracking(p,chunk,false);
        var index=GraphStorage.in(event.getLevel()).spatial;
        for (var id : index.in(chunk)) if (Collections.disjoint(set,index.trackingChunks(index.get(id)))&&!EditorChunkView.watches(p.getUUID(),index.trackingChunks(index.get(id)))) change(p,index.get(id),false);
    }
    private static void forget(UUID id) { EditorNetwork.forgetPreviews(id);SignTextEdits.forget(id);EditorChunkView.forget(id);plans.remove(id); batches.remove(id); watches.remove(id);rails.remove(id);RailSelection.cancel(id); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { forget(e.getEntity().getUUID()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) { forget(e.getEntity().getUUID()); }
    @SubscribeEvent public static void saveChunk(net.minecraftforge.event.level.ChunkDataEvent.Save event){TerrainJournal.markSnapshot(event);}
    @SubscribeEvent public static void unloadLevel(net.minecraftforge.event.level.LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel level)TerrainJournal.forget(level);
    }
    @SubscribeEvent public static void stopping(net.minecraftforge.event.server.ServerStoppingEvent e){
        for(var level:e.getServer().getAllLevels())try{TerrainJournal.finishQueued(level);}
        catch(IllegalStateException error){com.mojang.logging.LogUtils.getLogger().error("Retaining road journal for recovery on next world load",error);}
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) { EditorNetwork.clearPreviews();SignTextEdits.clear();EditorChunkView.clear();plans.clear();batches.clear();watches.clear();for(var id:rails.keySet())RailSelection.cancel(id);rails.clear(); }
    private EditorServer() {}
}
