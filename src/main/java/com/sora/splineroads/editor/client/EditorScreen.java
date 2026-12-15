package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import org.lwjgl.glfw.GLFW;

final class EditorScreen extends Screen {
    private final Minecraft mc;
    /** Authoritative waypoint drafts drive every freeform-ramp edit and preview. */
    private final FreeRampEditor freeRamp=new FreeRampEditor();
    private final class FreeRampEditor {
        private final FreeRampSession state=new FreeRampSession();
        private RoadGraph graph=new RoadGraph(),localSolveGraph;
        private UUID localSolveAlignment;
        private UUID installedAlignment;
        private RoadGraph endpointGraph;
        private UUID endpointAlignment;
        private FreeRampEndpointPicking.Index endpointIndex;
        private boolean occupiedEndpoint;
        private final Map<UUID,Long> versions=new LinkedHashMap<>();
        private FreeRampGeometry.Result solved;
        private RoadRibbon solvedRibbon;
        private List<Point3> displayWaypoints=List.of(),insertionHandles=List.of();
        private record GuideLine(Point3 a,Point3 b) {}
        private record GuideLabel(Point3 at,String label) {}
        private List<GuideLine> goreOutline=List.of();
        private List<GuideLabel> terminalLabels=List.of();
        private FreeRampDraft requested;
        private java.util.concurrent.FutureTask<Void> calculation;
        private java.util.concurrent.FutureTask<Void> previewCalculation;
        private java.util.concurrent.atomic.AtomicBoolean previewCancelled;
        private CompoundTag pendingPreview;
        private long pendingPreviewGeneration;
        private long previewBuildRequest=-1,previewBuildGeneration=-1;
        private boolean applyingPreparedPreview;
        private Button buildButton;
        private record PreparedPreview(SpatialRoads index,Map<UUID,CityEditor.Surface> roads,
                Map<UUID,CityEditor.Surface> staged,Map<UUID,List<RoadFixtures.Part>> fixtures,
                List<GuideLine> outline,List<GuideLabel> labels) {}
        private UUID planningDraft=UUID.randomUUID(),job;
        private boolean planningRequested,jobReady,jobPaused,pollInFlight;
        private long pollAfter,pollSentAt,renderedPreviewRequest=-1;
        private int renderedPreviewFrames;
        private long previewRequest=-1,previewGeneration=-1,previewSentAt,previewReceivedAt,previewDrawnAt;
        private int previewPolls;
        private long generation,startedGeneration,solvedGeneration=-1,displayGeneration=-1,lastSolve,prepareAfter;
        private int section=2,selected=-1,drag=-1,pickingEndpoint=-1;
        private boolean heightGesture,dragged,commitWhenReady,startKindManual,terminalMenu;
        private RoadSnapping.Hit startPick;
        private double cursorLift;
        private long lastClick;
        private double lastClickX,lastClickY;
        private List<String> serverWarnings=List.of();

        private boolean active(){return rampTool&&mode.equals("绘制");}
        private void retirePlan(){
            if(planningRequested&&state.stage()!=FreeRampSession.Stage.COMMITTED&&mc.getConnection()!=null){
                var cancel=EditorNetwork.message("cancel");cancel.putUUID("FreeRampDraftId",planningDraft);EditorNetwork.send(cancel);
            }
            planningDraft=UUID.randomUUID();planningRequested=jobReady=jobPaused=pollInFlight=false;job=null;pollAfter=0;
            pendingPreview=null;
            if(previewCancelled!=null)previewCancelled.set(true);
            previewRequest=previewGeneration=-1;previewSentAt=previewReceivedAt=previewDrawnAt=0;previewPolls=0;
        }
        private void reset(){
            retirePlan();lastClick=0;renderedPreviewRequest=-1;renderedPreviewFrames=0;generation++;state.reset();solved=null;solvedRibbon=null;displayWaypoints=insertionHandles=List.of();goreOutline=List.of();terminalLabels=List.of();requested=null;selected=drag=-1;section=2;prepareAfter=0;
            dragged=commitWhenReady=startKindManual=false;solvedGeneration=displayGeneration=-1;lastSolve=0;startedGeneration=generation;startPick=null;cursorLift=0;serverWarnings=List.of();
            pickingEndpoint=-1;terminalMenu=false;endpointGraph=null;endpointIndex=null;endpointAlignment=null;installedAlignment=null;
            if(calculation!=null){calculation.cancel(true);calculation=null;}
        }
        private void snapshot(){
            var roads=new ArrayList<RoadGraph.Segment>();versions.clear();
            for(var surface:CityEditor.surfaces()){
                roads.add(surface.segment());versions.put(surface.segment().edge().id(),surface.version());
            }
            graph=RoadGraph.restore(Math.max(1,roads.size()),roads);localSolveGraph=null;localSolveAlignment=null;
        }
        private RoadGraph localGraph(UUID alignment){
            if(localSolveGraph==null||!alignment.equals(localSolveAlignment)){
                localSolveGraph=FreeRampGeometry.withoutDependents(graph,alignment);localSolveAlignment=alignment;
            }
            return localSolveGraph;
        }
        private FreeRampEndpointPicking.Index endpoints(){
            if(endpointIndex==null||endpointGraph!=graph||!state.alignmentId().equals(endpointAlignment)){
                endpointGraph=graph;endpointAlignment=state.alignmentId();endpointIndex=new FreeRampEndpointPicking.Index(graph,endpointAlignment);
            }
            return endpointIndex;
        }
        private void begin(){reset();snapshot();profile=state.profile();structure=state.structure();status="点选起点：道路车道、匝道、开放端口或空地";}
        private void open(FreeRampDraft value){
            navigate("匝道");snapshot();state.open(FreeRampPlanner.storedContinuations(graph,value,value));installedAlignment=value.alignmentId();startKindManual=true;sync();section=2;changed(true);
            status="编辑已建匝道 · 橙色端头沿主线滑动，青色途径点自由调整";init();
        }
        private void sync(){
            profile=drawingProfile=state.profile();structure=state.structure();clearance=Double.toString(state.clearance());
            start=terminalPoint(state.start(),true);end=terminalPoint(state.end(),false);
            throughPoints.clear();for(var point:state.waypoints())throughPoints.add(point.position());
            snapStart=snapEnd=null;startId=null;
        }
        private Point3 terminalPoint(TerminalSpec terminal,boolean first){
            if(terminal==null)return null;
            try{return FreeRampGeometry.resolve(terminal,graph,state.reverseFlow(),state.profile(),first!=state.reverseFlow(),state.alignmentId()).position();}
            catch(IllegalArgumentException error){return terminal.freePosition();}
        }
        private Point3 lastPoint(){
            var points=state.waypoints();return points.isEmpty()?(state.start()==null?null:state.start().freePosition()):points.get(points.size()-1).position();
        }
        private Point3 pickPoint(double x,double y){
            snapHover=null;occupiedEndpoint=false;var hit=pointing(x,y);
            var raw=hit==null?onPlane(x,y,lastPoint()==null?pivot.y:lastPoint().y()):new Point3(hit.x,hit.y,hit.z);
            if(raw==null)return null;
            if(cursorLift!=0)return new Point3(raw.x(),Mth.clamp(raw.y()+cursorLift,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-.01),raw.z());
            var pick=endpoints().pick(raw,3.5,EditorScreen.this::eligible);
            snapHover=pick.hit();occupiedEndpoint=pick.occupied();
            if(occupiedEndpoint&&pickingEndpoint>=0)return raw;
            if(snapHover==null&&pickingEndpoint>=0){
                // The visible port handle remains selectable at the exact cap even
                // when the world ray falls just beyond the last pavement triangle.
                double best=12*scale(),depth=Double.POSITIVE_INFINITY;
                for(var port:endpoints().ports()){
                    if(!eligible(port.roadId()))continue;
                    for(var handle:port.handles((pickingEndpoint==0)!=state.reverseFlow())){
                        var xy=project(handle);if(xy==null)continue;
                        double distance=Math.hypot(x-xy[0],y-xy[1]);
                        if(distance<best||Math.abs(distance-best)<.1&&xy[2]<depth){best=distance;depth=xy[2];snapHover=port.handleHit(handle,raw);}
                    }
                }
            }
            if(snapHover!=null)return snapHover.point();
            if(pickingEndpoint>=0)return raw;
            snapHover=ContinuousCollision.snap(mc.level,raw,EnumSet.of(RoadSnapping.Mode.NODE,RoadSnapping.Mode.LANE,RoadSnapping.Mode.EDGE),3.5,EditorScreen.this::eligible,true);
            return snapHover==null?raw:snapHover.point();
        }
        private TerminalSpec terminal(RoadSnapping.Hit hit,Point3 point){
            return FreeRampGeometry.infer(hit,point,lastPoint(),graph,state.alignmentId());
        }
        private boolean restrictedRoad(UUID id){
            if(state.alignmentId().equals(installedAlignment)||id==null)return false;
            var surface=CityEditor.surface(id);
            var road=surface==null?graph.segment(id):surface.segment();
            return road!=null&&NewRampPolicy.restricted(road.edge().profile());
        }
        private boolean restrictedHit(){
            if(snapHover==null||!restrictedRoad(snapHover.road()))return false;
            status=NewRampPolicy.REASON;
            return true;
        }
        private void inferStart(){
            if(startKindManual||startPick==null||state.start()==null)return;
            var points=state.waypoints();var next=points.isEmpty()?(state.end()==null?null:state.end().freePosition()):points.get(0).position();
            if(next==null)return;
            var inferred=FreeRampGeometry.infer(startPick,state.start().freePosition(),next,graph,state.alignmentId());
            if(inferred.kind()!=state.start().kind())state.terminal(true,state.start().withKind(inferred.kind()));
        }
        private void changed(boolean validate){
            pickingEndpoint=-1;terminalMenu=false;
            commitWhenReady=false;retirePlan();invalidate();waiting=false;sync();serverWarnings=List.of();goreOutline=List.of();terminalLabels=List.of();generation++;
            if(state.start()!=null){
                try{requested=state.draft(state.end()==null?terminal(snapHover,hover==null?lastPoint():hover):state.end());}
                catch(IllegalArgumentException|NullPointerException error){requested=null;}
            }else requested=null;
            if(requested==null){
                startKindManual=false;startPick=null;cursorLift=0;
                draft=null;solved=null;solvedRibbon=null;displayWaypoints=insertionHandles=List.of();displayGeneration=solvedGeneration=-1;
                if(calculation!=null){calculation.cancel(true);calculation=null;}startedGeneration=generation;
            }else immediatePreview();
            if(validate&&state.tuning())prepareAfter=net.minecraft.Util.getMillis()+100;
            else prepareAfter=0;
            launch();
        }
        private void hover(double x,double y){
            if(pickingEndpoint>=0){
                EditorScreen.this.hover=pickPoint(x,y);
                if(!restrictedHit()&&status.equals(NewRampPolicy.REASON))status="点击青色开放端口或道路末端横断面";
                return;
            }
            if(state.stage()!=FreeRampSession.Stage.PICK_START&&state.stage()!=FreeRampSession.Stage.ROUTING)return;
            var at=pickPoint(x,y);if(Objects.equals(EditorScreen.this.hover,at))return;
            EditorScreen.this.hover=at;
            if(restrictedHit()){
                generation++;requested=null;draft=null;solved=null;solvedRibbon=null;displayGeneration=solvedGeneration=-1;
                return;
            }
            if(state.start()==null&&status.equals(NewRampPolicy.REASON))status="点选起点：道路车道、匝道、开放端口或空地";
            if(state.start()!=null&&at!=null){
                try{requested=state.draft(terminal(snapHover,at));generation++;immediatePreview();launch();}
                catch(IllegalArgumentException error){status=error.getMessage();}
            }
        }
        private void immediatePreview(){
            if(requested==null)return;
            try{
                var value=FreeRampGeometry.preview(requested,localGraph(requested.alignmentId()));
                if(!value.curves().isEmpty()){
                    solved=value;solvedRibbon=FreeRampGeometry.ribbon(value);displayGeneration=generation;cacheHandles(requested);
                    draft=solvedRibbon;
                }
            }catch(IllegalArgumentException error){draft=null;solvedRibbon=null;displayGeneration=-1;status=error.getMessage();}
        }
        private void launch(){
            if(!active()||mc.screen!=EditorScreen.this||requested==null||calculation!=null||startedGeneration==generation)return;
            var input=requested;var snapshot=localGraph(input.alignmentId());long version=generation;startedGeneration=version;lastSolve=net.minecraft.Util.getMillis();
            calculation=new java.util.concurrent.FutureTask<>(()->{
                try{
                    var result=FreeRampGeometry.solve(input,snapshot);
                    mc.execute(()->{
                        if(version!=startedGeneration)return;calculation=null;
                        if(!active()||mc.screen!=EditorScreen.this){startedGeneration=-1;return;}
                        if(version!=generation){launch();return;}
                        solved=result;solvedGeneration=displayGeneration=version;
                        solvedRibbon=result.curves().isEmpty()?null:FreeRampGeometry.ribbon(result);cacheHandles(input);
                        if(solvedRibbon!=null&&batchToken==null&&lanePreviewIndex==null)draft=solvedRibbon;
                        if(!result.valid()&&!result.errors().isEmpty()){
                            var issue=result.errors().get(0);conflictAt=issue.position();status=issue.message();
                        }else if(prepareAfter==0&&batchToken==null&&!planningRequested&&job==null){
                            conflictAt=null;status=state.tuning()?"拖动端头和途径点微调 · 点击曲线中点加点 · Enter 建造":"点击空地添加途径点 · 点选道路、双击或 Enter 完成";
                            if(!result.warnings().isEmpty())status+=" · "+result.warnings().get(0).message();
                        }
                        refreshBuildButton();
                    });
                }catch(RuntimeException error){mc.execute(()->{
                    if(version!=startedGeneration)return;calculation=null;
                    if(!active()||mc.screen!=EditorScreen.this){startedGeneration=-1;return;}
                    if(version==generation)status=error.getMessage()==null?"匝道预览计算失败":error.getMessage();launch();
                });}
                return null;
            });
            net.minecraft.Util.backgroundExecutor().execute(calculation);
        }
        private void tick(){
            if(!active())return;launch();
            long now=net.minecraft.Util.getMillis();
            if(pollInFlight&&now-pollSentAt>=1500)pollInFlight=false;
            boolean preparingCurrent=previewCalculation!=null&&previewBuildRequest==request&&previewBuildGeneration==generation;
            if(job!=null&&!jobReady&&!jobPaused&&!pollInFlight&&!preparingCurrent&&pendingPreview==null&&now>=pollAfter)pollJob("list");
            if(prepareAfter!=0&&net.minecraft.Util.getMillis()>=prepareAfter&&!dragged&&!waiting){prepareAfter=0;prepare();}
            refreshBuildButton();
        }
        private void prepare(){
            if(!state.tuning())return;
            // Repeated Enter/clicks attach build intent to this request. Restarting
            // it here used to cancel the very validation the player was waiting for.
            if(planningRequested&&previewGeneration==generation&&previewRequest==request)return;
            invalidate();waiting=false;prepareAfter=0;
            try{
                snapshot();NewRampPolicy.requireDraft(graph,state.draft());
                var msg=EditorNetwork.message("batchPrepare");msg.putString("Op","freeRamp");
                msg.put("FreeRampDraft",FreeRampCodec.write(state.draft()));msg.putUUID("DraftId",planningDraft);msg.putLong("Request",request);planningRequested=true;
                var hosts=new net.minecraft.nbt.ListTag();var selectedRoads=new net.minecraft.nbt.ListTag();
                var alignments=new HashSet<UUID>();alignments.add(state.alignmentId());
                if(state.start().hostAlignmentId()!=null)alignments.add(state.start().hostAlignmentId());
                if(state.end().hostAlignmentId()!=null)alignments.add(state.end().hostAlignmentId());
                for(var edge:graph.edges())if(alignments.contains(edge.alignment())||edge.id().equals(state.start().hostRoadId())||edge.id().equals(state.end().hostRoadId())){
                    var row=new CompoundTag();row.putUUID("Id",edge.id());row.putLong("Version",versions.getOrDefault(edge.id(),0L));hosts.add(row);
                    if(edge.alignment().equals(state.alignmentId()))selectedRoads.add(row.copy());
                }
                msg.put("HostVersions",hosts);msg.put("Selected",selectedRoads);writeTerrain(msg);
                previewRequest=request;previewGeneration=generation;previewSentAt=net.minecraft.Util.getMillis();previewReceivedAt=previewDrawnAt=0;previewPolls=0;EditorNetwork.send(msg);
                status="正在校验匝道与主线连接 · 可继续微调";
            }catch(IllegalArgumentException error){commitWhenReady=false;status=error.getMessage();}
        }
        private void submit(){
            if(waiting||!state.tuning())return;
            if(solvedGeneration==generation&&solved!=null&&!solved.valid()){status=solved.errors().get(0).message();return;}
            if(job!=null){
                if(!jobReady){commitWhenReady=true;if(!jobPaused)pollJob("list");status=jobPaused?"校验未通过，修改草稿后重试":"正在完成匝道校验，通过后建造";return;}
                pendingPreview=null;state.committing();waiting=true;jobReady=false;pollJob("build");status="正在建造匝道";init();return;
            }
            if(batchToken==null){commitWhenReady=true;prepare();return;}
            var msg=EditorNetwork.message("batchCommit");msg.putUUID("Token",batchToken);msg.putLong("Request",nextRequest());
            state.committing();EditorNetwork.send(msg);batchToken=null;waiting=true;status="正在建造匝道";init();
        }
        private void pollJob(String operation){
            if(job==null)return;
            if(operation.equals("list")&&pollInFlight)return;
            var message=EditorNetwork.message("draftJob");message.putString("Op",operation);message.putUUID("JobId",job);
            message.putBoolean("FreeRampPreview",true);message.putLong("Request",request);EditorNetwork.send(message);
            if(operation.equals("list")){pollInFlight=true;pollSentAt=net.minecraft.Util.getMillis();if(previewRequest==request)previewPolls++;}
            pollAfter=net.minecraft.Util.getMillis()+(state.stage()==FreeRampSession.Stage.COMMITTED?400:100);
        }
        /** A background plan stays in this tuning panel and consumes the same one-click build intent. */
        private boolean receiveJob(CompoundTag tag){
            boolean queued=tag.getBoolean("Queued")||tag.getBoolean("DraftJobReply")||tag.getBoolean("JobReply");
            boolean matching=job!=null&&tag.hasUUID("JobId")&&job.equals(tag.getUUID("JobId"));
            if(!queued||!tag.getBoolean("FreeRamp")&&!matching)return false;
            if(tag.getLong("Request")!=request||tag.hasUUID("DraftId")&&!planningDraft.equals(tag.getUUID("DraftId")))return true;
            if(job!=null&&tag.hasUUID("JobId")&&!job.equals(tag.getUUID("JobId")))return true;
            pollInFlight=false;
            if(tag.hasUUID("JobId"))job=tag.getUUID("JobId");
            if(tag.contains("ConflictAt"))conflictAt=GraphStorage.point(tag.getCompound("ConflictAt"));
            if(tag.getBoolean("Error")||tag.getBoolean("Paused")){
                waiting=false;jobReady=false;jobPaused=true;commitWhenReady=false;state.failed();
                status=tag.getString(tag.getBoolean("Error")?"Text":"ErrorText");init();return true;
            }
            if(state.stage()==FreeRampSession.Stage.COMMITTED&&Set.of("PLAN","REVIEW").contains(tag.getString("Phase")))return true;
            jobPaused=false;boolean rebuildControls=false;
            switch(tag.getString("Phase")){
                case "PLAN" -> {
                    waiting=false;jobReady=false;pollAfter=net.minecraft.Util.getMillis()+100;
                    String phase=tag.getString("WorkStage");
                    status=(phase.isBlank()?"正在校验匝道与地形":phase);
                    if(tag.contains("BakedProgress")){
                        if(tag.getInt("BakedProgress")>0)status+=" · 已核对 "+tag.getInt("BakedProgress")+" 处";
                    }else if(tag.contains("TerrainProgress")&&tag.getInt("TerrainProgress")>0)
                        status+=" · 地形检查 "+tag.getInt("TerrainProgress")+" 项";
                    else if(tag.contains("ValidationProgress")&&tag.getInt("ValidationProgress")>0)
                        status+=" · 已完成 "+tag.getInt("ValidationProgress")+" 项";
                    status+=commitWhenReady?" · 通过后建造":" · 可继续微调";
                }
                case "REVIEW" -> {
                    if(!tag.contains("LanePreviewRoads")&&!tag.contains("PreviewSegments")){pollAfter=0;break;}
                    waiting=false;jobReady=true;rebuildControls=true;readLanePreview(tag);readStagedPreview(tag);
                    if(tag.contains("Removal"))for(var item:tag.getList("Removal",net.minecraft.nbt.Tag.TAG_COMPOUND))removalPreview.add(((CompoundTag)item).getUUID("Id"));
                    receive(tag);cacheServerGuides();if(!staged.isEmpty()||!lanePreviewRoads.isEmpty())draft=null;
                    status="匝道预览已就绪 · 微调后确认建造";if(!serverWarnings.isEmpty())status+=" · "+serverWarnings.get(0);
                    if(commitWhenReady){commitWhenReady=false;submit();}
                }
                case "BUILD","ROLLBACK" -> {
                    rebuildControls=!waiting;if(state.tuning())state.committing();waiting=true;jobReady=false;pollAfter=net.minecraft.Util.getMillis()+400;
                    if(tag.getString("Phase").equals("ROLLBACK"))status="正在恢复匝道施工";
                    else{
                        String phase=tag.getString("WorkStage");status=phase.isBlank()||phase.equals("正在建造")?"正在建造匝道":phase;
                        if(tag.getInt("BakedProgress")>0)status+=" · 已核对 "+tag.getInt("BakedProgress")+" 处";
                    }
                }
                case "DONE" -> {
                    rebuildControls=true;planningRequested=false;job=null;waiting=false;selection.clear();EditorScreen.this.reset();
                    status="匝道已建成 · 继续点选下一条匝道起点";
                }
                case "CANCELLED" -> {
                    rebuildControls=true;planningRequested=false;job=null;waiting=false;jobReady=false;state.failed();status="匝道规划已取消，可继续微调";
                }
            }
            if(rebuildControls)init();return true;
        }
        private void receive(CompoundTag tag){
            if(!active())return;
            if(tag.getBoolean("Error")){commitWhenReady=false;pollInFlight=false;jobPaused=job!=null;planningRequested=false;state.failed();refreshBuildButton();return;}
            if(tag.getLong("Request")==previewRequest&&generation==previewGeneration&&previewReceivedAt==0
                    &&tag.contains("LanePreviewRoads")&&!lanePreviewRoads.isEmpty())previewReceivedAt=net.minecraft.Util.getMillis();
            if(tag.contains("FreeRampDraft")&&drag<0&&previewGeneration==generation&&tag.getLong("Request")==previewRequest){state.refreshPreview(FreeRampCodec.read(tag.getCompound("FreeRampDraft")));sync();}
            if(tag.contains("FreeRampWarnings"))serverWarnings=tag.getList("FreeRampWarnings",net.minecraft.nbt.Tag.TAG_STRING).stream().map(net.minecraft.nbt.Tag::getAsString).toList();
            if(tag.hasUUID("BatchToken")){
                status="匝道预览已就绪 · 微调后确认建造";
                if(!staged.isEmpty()||!lanePreviewRoads.isEmpty())draft=null;cacheServerGuides();
                if(!serverWarnings.isEmpty())status+=" · "+serverWarnings.get(0);
                if(commitWhenReady){commitWhenReady=false;submit();}
            }
        }
        private boolean click(double x,double y,int button){
            if(waiting||button!=0)return true;
            if(pickingEndpoint>=0)return pickContinuation(x,y);
            if(terminalMenu){terminalMenu=false;init();}
            if(state.tuning()){
                heightGesture=hasControlDown();drag=nearest(x,y);dragged=false;if(drag>=0)state.beginGesture();
                if(drag>=2){selected=drag-2;init();return true;}
                if(drag>=0){section=drag;init();return true;}
                int slot=midpointAt(x,y);
                if(slot>=0){
                    var point=midpoint(slot);state.beginGesture();state.insert(slot,new RampWaypoint(point,ElevationMode.AUTO,1));selected=slot;drag=slot+2;
                    changed(true);init();return true;
                }
                status="拖动橙色端头或青色途径点 · 点击曲线中的 ＋ 添加途径点";return true;
            }
            var at=pickPoint(x,y);if(at==null){status="光标没有可用落点，调整视角后重试";return true;}
            if(restrictedHit())return true;
            try{
                if(state.stage()==FreeRampSession.Stage.PICK_START){snapshot();startPick=snapHover;state.begin(terminal(snapHover,at));cursorLift=0;changed(false);status="点击空地添加途径点 · 点击目标道路或双击结束";init();return true;}
                if(state.stage()!=FreeRampSession.Stage.ROUTING)return true;
                long now=net.minecraft.Util.getMillis();
                boolean twice=now-lastClick<300&&Math.hypot(x-lastClickX,y-lastClickY)<5*scale();
                if(twice&&!state.waypoints().isEmpty()){state.editGesture(()->{state.finishLast(waypointPoint(state.waypoints().size()-1));inferStart();});cursorLift=0;changed(true);init();return true;}
                if(snapHover!=null&&snapHover.road()!=null){state.editGesture(()->{state.finish(terminal(snapHover,at));inferStart();});cursorLift=0;changed(true);init();return true;}
                if(lastPoint()!=null&&lastPoint().distance(at)<.001)return true;
                state.editGesture(()->{state.append(new RampWaypoint(at,cursorLift==0?ElevationMode.AUTO:ElevationMode.LOCKED_Y,1));inferStart();});
                lastClick=now;lastClickX=x;lastClickY=y;cursorLift=0;changed(false);init();return true;
            }catch(IllegalArgumentException error){status=error.getMessage();return true;}
        }
        private boolean drag(double x,double y,int button,double dx,double dy){
            if(button!=0||drag<0||!state.tuning()||waiting)return false;
            Point3 old=handlePoint(drag);if(old==null)return true;
            // Only a deliberate Ctrl height gesture edits the authored Y. A
            // modifier change while panning a point must not freeze the solved grade.
            boolean vertical=hasControlDown()&&(drag<2||heightGesture);
            if(vertical&&dy==0)return true;
            var next=vertical?new Point3(old.x(),Mth.clamp(old.y()-dy*zoom/height,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-.01),old.z()):onPlane(x,y,old.y());
            if(next==null||next.equals(old))return true;
            try{
                if(drag<2){
                    var terminal=drag==0?state.start():state.end();
                    if(terminal.snapNodeId()!=null){status="续接端头固定在道路末端；打开此端的接头方式可重选开放端口或改为自由端点";return true;}
                    if(terminal.kind()!=TerminalKind.FREE_NODE&&vertical){status="连接端头继承主线标高；拖动中间途径点调整坡度";return true;}
                    state.terminal(drag==0,terminal.hostRoadId()!=null&&terminal.kind()!=TerminalKind.FREE_NODE?FreeRampGeometry.moveTerminal(terminal,next,graph):FreeRampSession.free(next));
                }else{
                    int index=drag-2;var point=state.waypoints().get(index);
                    state.waypoint(index,vertical?point.withPosition(next,true):point.movedXZ(next));
                }
                dragged=true;changed(false);return true;
            }catch(IllegalArgumentException error){status=error.getMessage();return true;}
        }
        private boolean release(double x,double y,int button){
            if(button==0&&drag>=0){state.endGesture();drag=-1;boolean update=dragged;dragged=false;if(update)changed(true);init();return true;}
            return false;
        }
        private void back(){
            if(pickingEndpoint>=0||terminalMenu){pickingEndpoint=-1;terminalMenu=false;status="已返回端头编辑";init();return;}
            if(waiting)return;lastClick=0;state.back();selected=Math.min(selected,state.waypoints().size()-1);changed(false);
            status=state.stage()==FreeRampSession.Stage.PICK_START?"点选新的匝道起点":"继续绘制 · 右键撤回上一个途径点";init();
        }
        private void finish(){
            if(pickingEndpoint>=0){status="请先选择一个开放道路端口，或按 Esc 退出端口选择";return;}
            if(terminalMenu){terminalMenu=false;init();return;}
            try{
                if(state.stage()==FreeRampSession.Stage.ROUTING){
                    if(state.waypoints().isEmpty()&&restrictedHit())return;
                    state.editGesture(()->{
                        if(!state.waypoints().isEmpty())state.finishLast(waypointPoint(state.waypoints().size()-1));
                        else if(hover!=null&&lastPoint()!=null&&lastPoint().distance(hover)>.01)state.finish(terminal(snapHover,hover));
                        else throw new IllegalArgumentException("请先点击终点或添加一个途径点");
                        inferStart();
                    });changed(true);init();
                }else if(state.tuning())submit();
            }catch(IllegalArgumentException error){status=error.getMessage();}
        }
        private boolean key(int key){
            if((key==GLFW.GLFW_KEY_ESCAPE||key==GLFW.GLFW_KEY_BACKSPACE)&&(pickingEndpoint>=0||terminalMenu)){back();return true;}
            if(hasControlDown()&&(key==GLFW.GLFW_KEY_Z||key==GLFW.GLFW_KEY_Y)){
                if(key==GLFW.GLFW_KEY_Z?state.undo():state.redo()){selected=-1;changed(state.tuning());init();return true;}
                if(state.start()!=null)return true;
                return false;
            }
            if(key==GLFW.GLFW_KEY_ESCAPE&&state.stage()==FreeRampSession.Stage.PICK_START)return false;
            if(key==GLFW.GLFW_KEY_ESCAPE||key==GLFW.GLFW_KEY_BACKSPACE){back();return true;}
            if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){finish();return true;}
            if(key==GLFW.GLFW_KEY_DELETE){if(selected>=0){state.remove(selected);selected=Math.min(selected,state.waypoints().size()-1);changed(true);init();}return true;}
            if(key==GLFW.GLFW_KEY_PAGE_UP||key==GLFW.GLFW_KEY_PAGE_DOWN){lift(key==GLFW.GLFW_KEY_PAGE_UP?1:-1,1);return true;}
            return false;
        }
        private void lift(int sign,double step){
            if(state.tuning()&&selected>=0){
                var old=state.waypoints().get(selected);var p=waypointPoint(selected);
                double heightY=Mth.clamp(p.y()+sign*step,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-.01);
                state.waypoint(selected,old.withPosition(new Point3(p.x(),heightY,p.z()),true));changed(true);
            }else if(state.stage()==FreeRampSession.Stage.ROUTING||state.stage()==FreeRampSession.Stage.PICK_START){
                cursorLift+=sign*step;EditorScreen.this.hover=null;hover(lastMouseX,lastMouseY);
                status=String.format(Locale.ROOT,"当前点高度偏移 %+.2f m · 点击后锁定此点标高",cursorLift);
            }
            init();
        }
        private Point3 waypointPoint(int index){
            var point=state.waypoints().get(index);
            if(displayGeneration==generation&&index<displayWaypoints.size())return displayWaypoints.get(index);
            if(point.elevationMode()==ElevationMode.RELATIVE){
                var p=point.position();try{return new Point3(p.x(),p.y()+FreeRampGeometry.baselineAt(state.end()==null?requested:state.draft(),p,graph),p.z());}catch(IllegalArgumentException|NullPointerException ignored){}
            }
            return point.position();
        }
        private void cacheHandles(FreeRampDraft input){
            if(solvedRibbon==null){displayWaypoints=insertionHandles=List.of();return;}
            var points=new ArrayList<Point3>();var meters=new ArrayList<Double>();meters.add(0d);double previous=0;
            for(var point:input.waypoints()){
                double best=Double.POSITIVE_INFINITY,meter=previous;
                for(var row:solvedRibbon.stations())if(row.length()>=previous){
                    double distance=Math.hypot(row.center().x()-point.position().x(),row.center().z()-point.position().z());
                    if(distance<best){best=distance;meter=row.length();}
                }
                var at=solvedRibbon.station(meter).center();points.add(new Point3(point.position().x(),at.y(),point.position().z()));meters.add(meter);previous=meter;
            }
            meters.add(solvedRibbon.length());var midpoints=new ArrayList<Point3>();
            for(int i=1;i<meters.size();i++)midpoints.add(solvedRibbon.station((meters.get(i-1)+meters.get(i))/2).center());
            displayWaypoints=List.copyOf(points);insertionHandles=List.copyOf(midpoints);
        }
        private void cacheServerGuides(){
            if(applyingPreparedPreview)return;
            var guides=serverGuides(staged,lanePreviewRoads,lanePreviewIndex,state.alignmentId());
            goreOutline=guides.outline();terminalLabels=guides.labels();
        }
        private record GuideCache(List<GuideLine> outline,List<GuideLabel> labels) {}
        /** Only immutable road data is used here; the worker never touches the world or GL. */
        private GuideCache serverGuides(Map<UUID,CityEditor.Surface> stageRoads,Map<UUID,CityEditor.Surface> laneRoads,SpatialRoads index,UUID alignment){
            var labels=new ArrayList<GuideLabel>();var boundary=new LinkedHashMap<Set<Point3>,Integer>();
            var triangles=new HashSet<Set<Point3>>();var uniqueLabels=new HashSet<String>();
            for(var surface:stageRoads.values()){
                var road=surface.segment();var ribbon=surface.ribbon();
                for(var taper:road.edge().tapers())if(Math.abs(taper.begin()-taper.end())>1e-7){
                    for(boolean start:new boolean[]{true,false}){
                        double fraction=start?taper.begin():taper.end();if(Math.abs(fraction)>1e-6&&Math.abs(fraction-1)>1e-6)continue;
                        String key=taper.id()+"/"+fraction;if(!uniqueLabels.add(key))continue;
                        labels.add(new GuideLabel(ribbon.station(start?taper.from():taper.to()).center(),fraction<.5?"渐变起点":"渐变终点"));
                    }
                }
                if(index!=null&&road.edge().alignment().equals(alignment))for(var face:index.goreMasks(road.edge().id())){
                    if(face.a().equals(face.b())||face.b().equals(face.c())||face.c().equals(face.a()))continue;
                    var vertices=Set.of(face.a(),face.b(),face.c());if(!triangles.add(vertices))continue;
                    for(var pair:List.of(new Point3[]{face.a(),face.b()},new Point3[]{face.b(),face.c()},new Point3[]{face.c(),face.a()})){
                        if(pair[0].distance(pair[1])<1e-7)continue;boundary.merge(Set.of(pair[0],pair[1]),1,Integer::sum);
                    }
                }
            }
            var previewRoads=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var surface:laneRoads.values())previewRoads.put(surface.segment().edge().id(),surface.segment());
            for(var surface:stageRoads.values())previewRoads.put(surface.segment().edge().id(),surface.segment());
            for(var mouth:RampMouths.layout(previewRoads.values()).mouths()){
                if(!mouth.ramp().pieces().get(0).edge().alignment().equals(alignment))continue;
                var ramp=mouth.rampAt(mouth.nose());var host=mouth.hostAt(mouth.nose());
                double toward=(host.center().x()-ramp.center().x())*ramp.rightX()+(host.center().z()-ramp.center().z())*ramp.rightZ()>0?1:-1;
                labels.add(new GuideLabel(ramp.at(toward*mouth.ramp().profile().width()/2),mouth.start()?"A 鼻端分离点":"B 鼻端分离点"));
            }
            var outline=new ArrayList<GuideLine>();boundary.forEach((edge,count)->{if(count==1){var ends=edge.iterator();outline.add(new GuideLine(ends.next(),ends.next()));}});
            return new GuideCache(List.copyOf(outline),List.copyOf(labels));
        }
        private boolean stageServerPreview(CompoundTag tag){
            if(applyingPreparedPreview||tag.getLong("Request")!=request
                    ||(!tag.hasUUID("BatchToken")&&!tag.getString("Phase").equals("REVIEW"))
                    ||(!tag.contains("LanePreviewRoads")&&!tag.contains("PreviewSegments")))return false;
            if(tag.hasUUID("DraftId")&&!planningDraft.equals(tag.getUUID("DraftId")))return true;
            if(tag.getBoolean("Error")||tag.getBoolean("Paused"))return false;
            if(!state.tuning()||jobReady||job!=null&&tag.hasUUID("JobId")&&!job.equals(tag.getUUID("JobId")))return true;
            // Poll retries may deliver the same REVIEW twice. It must not run a
            // second worker or turn a submitted BUILD back into a ready preview.
            if(previewCalculation!=null&&previewBuildRequest==request&&previewBuildGeneration==generation)return true;
            if(pendingPreview!=null&&pendingPreview.getLong("Request")==request&&pendingPreviewGeneration==generation)return true;
            pollInFlight=false;
            pendingPreview=tag.copy();pendingPreviewGeneration=generation;
            status="校验通过 · 正在准备完整预览";
            launchPreviewBuild();return true;
        }
        private void launchPreviewBuild(){
            if(previewCalculation!=null||pendingPreview==null)return;
            if(!active()||mc.screen!=EditorScreen.this||!state.tuning()){pendingPreview=null;return;}
            var input=pendingPreview;long version=pendingPreviewGeneration,replyRequest=input.getLong("Request");
            var alignment=state.alignmentId();pendingPreview=null;
            previewBuildRequest=replyRequest;previewBuildGeneration=version;
            var cancelled=new java.util.concurrent.atomic.AtomicBoolean();previewCancelled=cancelled;
            previewCalculation=new java.util.concurrent.FutureTask<>(()->{
                SpatialRoads index=new SpatialRoads();
                try{
                    var all=new LinkedHashMap<UUID,RoadGraph.Segment>();
                    var visible=new LinkedHashMap<UUID,CityEditor.Surface>();
                    for(var item:input.getList("LanePreviewContext",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                        if(cancelled.get())throw new java.util.concurrent.CancellationException();
                        var road=GraphStorage.readSegment((CompoundTag)item);all.put(road.edge().id(),road);
                    }
                    for(var item:input.getList("LanePreviewRoads",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                        if(cancelled.get())throw new java.util.concurrent.CancellationException();
                        var road=GraphStorage.readSegment((CompoundTag)item);all.put(road.edge().id(),road);
                        visible.put(road.edge().id(),new CityEditor.Surface(road,road.ribbon(),0));
                    }
                    index.installAll(all.values());
                    // Warm the CPU-only paint, mouth and fixture caches on this worker.
                    for(var surface:visible.values()){
                        if(cancelled.get())throw new java.util.concurrent.CancellationException();
                        surface.interchangeGeometry(index);
                    }
                    var stages=new LinkedHashMap<UUID,CityEditor.Surface>();
                    var fixtures=new LinkedHashMap<UUID,List<RoadFixtures.Part>>();
                    for(var item:input.getList("PreviewSegments",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                        if(cancelled.get())throw new java.util.concurrent.CancellationException();
                        var road=GraphStorage.readSegment((CompoundTag)item);var id=road.edge().id();var surface=visible.get(id);
                        if(surface==null||!surface.segment().equals(road))surface=new CityEditor.Surface(road,road.ribbon(),0);
                        stages.put(id,surface);
                        fixtures.put(id,all.containsKey(id)?index.fixtures(id):surface.previewParts());
                    }
                    if(cancelled.get())throw new java.util.concurrent.CancellationException();
                    var guides=serverGuides(stages,visible,index,alignment);
                    var prepared=new PreparedPreview(index,visible,stages,fixtures,guides.outline(),guides.labels());
                    mc.execute(()->{
                        previewCalculation=null;previewCancelled=null;previewBuildRequest=previewBuildGeneration=-1;
                        if(cancelled.get()||!active()||mc.screen!=EditorScreen.this||!state.tuning()||replyRequest!=request||version!=generation
                                ||job!=null&&input.hasUUID("JobId")&&!job.equals(input.getUUID("JobId"))){
                            prepared.index().close();launchPreviewBuild();return;
                        }
                        clearLanePreview();
                        staged.values().forEach(CityEditor::release);staged.clear();stagedFixtures.clear();
                        lanePreviewIndex=prepared.index();lanePreviewRoads.putAll(prepared.roads());
                        staged.putAll(prepared.staged());stagedFixtures.putAll(prepared.fixtures());
                        goreOutline=prepared.outline();terminalLabels=prepared.labels();
                        applyingPreparedPreview=true;
                        try{EditorScreen.this.receive(input);}finally{applyingPreparedPreview=false;}
                        launchPreviewBuild();
                    });
                }catch(RuntimeException error){
                    index.close();mc.execute(()->{
                        previewCalculation=null;previewCancelled=null;previewBuildRequest=previewBuildGeneration=-1;
                        if(!cancelled.get()&&active()&&mc.screen==EditorScreen.this&&replyRequest==request&&version==generation){
                            waiting=jobReady=pollInFlight=commitWhenReady=planningRequested=false;jobPaused=true;state.failed();
                            status="完整预览生成失败："+Objects.toString(error.getMessage(),error.getClass().getSimpleName());refreshBuildButton();
                        }
                        launchPreviewBuild();
                    });
                }
                return null;
            });
            net.minecraft.Util.backgroundExecutor().execute(previewCalculation);
        }
        private Point3 handlePoint(int at){
            if(at>=2)return waypointPoint(at-2);
            if(displayGeneration==generation&&solved!=null){var resolved=at==0?solved.start():solved.end();if(resolved!=null)return resolved.position();}
            var terminal=at==0?state.start():state.end();if(terminal==null)return at==1&&state.stage()==FreeRampSession.Stage.ROUTING?hover:null;
            return at==0?start:end;
        }
        private int nearest(double x,double y){
            double best=12*scale();int result=-1;
            for(int i=0;i<2+state.waypoints().size();i++){var xy=project(handlePoint(i));if(xy==null)continue;double d=Math.hypot(x-xy[0],y-xy[1]);if(d<best){best=d;result=i;}}
            return result;
        }
        private Point3 midpoint(int slot){
            if(displayGeneration==generation&&slot<insertionHandles.size())return insertionHandles.get(slot);
            var a=slot==0?handlePoint(0):waypointPoint(slot-1);var b=slot==state.waypoints().size()?handlePoint(1):waypointPoint(slot);
            return a==null||b==null?null:a.mix(b,.5);
        }
        private int midpointAt(double x,double y){
            double best=10*scale();int result=-1;
            for(int i=0;i<=state.waypoints().size();i++){var xy=project(midpoint(i));if(xy==null)continue;double d=Math.hypot(x-xy[0],y-xy[1]);if(d<best){best=d;result=i;}}
            return result;
        }
        private void controls(){
            int r=right(),w=canvasWidth();
            control(w-34,4,29,27,"×",false,EditorScreen.this::onClose);
            control(r-90,51,83,26,"视角 "+Math.floorMod(Math.round(yaw),360)+"°",false,()->{yaw=(yaw+15)%360;updateCamera();init();});
            control(r+13,93,190,27,"A 端 · "+kindLabel(state.start()),section==0,()->selectSection(0));
            control(r+13,126,190,27,"B 端 · "+kindLabel(state.end()),section==1,()->selectSection(1));
            control(r+13,159,190,27,"匝道体 · "+laneCount()+" 车道",section==2,()->selectSection(2));
            if(section<2)terminalControls(r,section==0);else bodyControls(r);
            buildButton=control(r+13,396,190,28,"确认建造",true,this::finish);
            refreshBuildButton();
            control(r+13,431,92,24,"重新选端",false,()->{if(state.tuning()){state.back();changed(false);init();}}).active=state.tuning()&&!waiting;
            control(r+111,431,92,24,"取消草稿",false,()->{EditorScreen.this.reset();snapshot();init();}).active=!waiting;
            if(selected>=state.waypoints().size())selected=-1;
            if(selected>=0){
                var point=state.waypoints().get(selected);
                control(20,126,145,24,"点 "+(selected+1)+" · "+elevationLabel(point.elevationMode()),false,()->{
                    var old=state.waypoints().get(selected);var next=old.elevationMode()==ElevationMode.AUTO?ElevationMode.LOCKED_Y:old.elevationMode()==ElevationMode.LOCKED_Y?ElevationMode.RELATIVE:ElevationMode.AUTO;
                    var world=waypointPoint(selected);var saved=next==ElevationMode.RELATIVE?new Point3(world.x(),world.y()-FreeRampGeometry.baselineAt(state.draft(),world,graph),world.z()):world;
                    state.waypoint(selected,new RampWaypoint(saved,next,old.tension()));changed(true);init();
                });
                var y=field(20,176,92,number(point.elevationMode()==ElevationMode.RELATIVE?point.position().y():waypointPoint(selected).y()),point.elevationMode()==ElevationMode.RELATIVE?"相对两端基准偏移":"途径点 Y");
                control(116,175,49,22,"设置",false,()->numeric(()->{
                    double heightY=Double.parseDouble(y.getValue());var old=state.waypoints().get(selected);var p=old.position();
                    double worldY=old.elevationMode()==ElevationMode.RELATIVE?heightY+FreeRampGeometry.baselineAt(state.draft(),p,graph):heightY;
                    if(worldY<mc.level.getMinBuildHeight()||worldY>=mc.level.getMaxBuildHeight())throw new IllegalArgumentException("标高超出世界高度");
                    state.waypoint(selected,old.withPosition(new Point3(p.x(),heightY,p.z()),old.elevationMode()!=ElevationMode.RELATIVE));
                }));
                var tension=field(20,224,92,number(point.tension()),"曲线张力");
                control(116,223,49,22,"设置",false,()->numeric(()->state.waypoint(selected,state.waypoints().get(selected).withTension(Double.parseDouble(tension.getValue())))));
                control(20,263,68,24,"−1 m",false,()->lift(-1,1));control(96,263,69,24,"+1 m",false,()->lift(1,1));
                control(20,298,145,25,"删除途径点",false,()->{state.remove(selected);selected=Math.min(selected,state.waypoints().size()-1);changed(true);init();});
            }
            toolbar(w);
            if(waiting)for(var child:children())if(child instanceof AbstractWidget widget&&widget.getY()>=93&&widget.getY()<456)widget.active=false;
        }
        private void refreshBuildButton(){
            if(buildButton==null)return;
            String label=state.stage()==FreeRampSession.Stage.ROUTING?"结束绘制 · 进入微调":state.stage()==FreeRampSession.Stage.COMMITTED?"正在建造…":commitWhenReady?"校验通过后建造":"确认建造";
            buildButton.setMessage(Component.literal(label));
            buildButton.active=!waiting&&pickingEndpoint<0&&!terminalMenu&&!jobPaused
                    &&(state.stage()==FreeRampSession.Stage.ROUTING||state.tuning()&&(solvedGeneration!=generation||solved==null||solved.valid()));
        }
        private int laneCount(){return (int)state.profile().bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR).count();}
        private void selectSection(int value){section=value;terminalMenu=false;pickingEndpoint=-1;init();}
        private void chooseContinuation(boolean first){
            if(!first&&state.start()==null){status="请先选择 A 起点，再选择 B 端续接口";return;}
            section=first?0:1;terminalMenu=false;pickingEndpoint=section;selected=-1;drag=-1;state.endGesture();snapshot();
            status="点击青色开放端口或道路末端横断面；道路中段不能用于节点续接 · Esc 返回";init();
        }
        private boolean pickContinuation(double x,double y){
            var at=pickPoint(x,y);boolean first=pickingEndpoint==0;
            if(occupiedEndpoint){status="该车道已被续接，请选择相邻的空闲车道";return true;}
            if(at==null||snapHover==null||snapHover.mode()!=RoadSnapping.Mode.NODE){
                status="这里不是开放端口，请点击青色端口或道路的末端；连接道路中段请选择车道渐变或地面平交";return true;
            }
            var opposite=first?state.end():state.start();
            if(opposite!=null&&snapHover.node().equals(opposite.snapNodeId())){status="两端不能续接到同一个道路节点，请选择另一个开放端口";return true;}
            var value=terminal(snapHover,at);
            if(restrictedHit())return true;
            if(value.kind()!=TerminalKind.FREE_NODE||value.snapNodeId()==null){status="该车道已被占用，请重新选择空闲车道";return true;}
            try{
                FreeRampGeometry.resolve(value,graph,state.reverseFlow(),state.profile(),first!=state.reverseFlow(),state.alignmentId());
            }catch(IllegalArgumentException error){status=error.getMessage();return true;}
            state.editGesture(()->{
                if(first&&state.start()==null)state.begin(value);
                else if(!first&&!state.tuning())state.finish(value);
                else state.terminal(first,value);
            });
            if(first){startKindManual=true;startPick=null;}
            pickingEndpoint=-1;terminalMenu=false;cursorLift=0;changed(state.tuning());
            status=(first?"A 起点":"B 终点")+"已续接道路末端 · 标高与端头方向继承原道路";init();return true;
        }
        private void chooseTerminalKind(boolean first,TerminalKind kind){
            var old=first?state.start():state.end();if(old==null)return;
            var value=old.withKind(kind);
            if(kind==TerminalKind.FREE_NODE)value=new TerminalSpec(kind,old.hostRoadId(),old.hostAlignmentId(),old.hostStation(),old.laneId(),old.side(),
                    old.taperMode(),old.taperLength(),old.noseGuardLength(),terminalPoint(old,first),null);
            if(first)startKindManual=true;
            state.terminal(first,value);terminalMenu=false;pickingEndpoint=-1;changed(true);init();
        }
        private boolean arrivalDirection(boolean first,TerminalSpec terminal){
            return terminal!=null&&first==state.reverseFlow()&&FreeRampGeometry.canChooseArrivalDirection(terminal,graph,state.alignmentId());
        }
        private void numeric(Runnable change){try{change.run();changed(true);init();}catch(IllegalArgumentException error){status=error instanceof NumberFormatException?"请输入有效数字":error.getMessage();}}
        private void terminalControls(int r,boolean first){
            var terminal=first?state.start():state.end();
            if(pickingEndpoint>=0){
                control(r+13,207,190,25,"节点续接 · 正在选择端口",true,()->{}).active=false;
                control(r+13,270,190,24,"取消选择端口",false,()->{pickingEndpoint=-1;status="已返回端头编辑";init();});return;
            }
            if(terminal==null){
                control(r+13,207,190,25,"节点续接 · 点选开放端口",false,()->chooseContinuation(first)).active=first||state.start()!=null;return;
            }
            control(r+13,207,190,25,kindLabel(terminal)+(terminalMenu?"  ▾":"  ▸"),terminalMenu,()->{terminalMenu=!terminalMenu;init();});
            if(terminalMenu){
                int row=0;var host=terminal.hostRoadId()==null?null:graph.segment(terminal.hostRoadId());
                if(host!=null){
                    var kinds=host.edge().profile().roadClass()==CrossSection.RoadClass.RAMP?List.of(TerminalKind.RAMP_FORK):
                            host.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY?List.of(TerminalKind.LANE_TAPER,TerminalKind.SURFACE_JUNCTION):List.of(TerminalKind.LANE_TAPER);
                    for(var kind:kinds)control(r+13,240+31*row++,190,25,kind==TerminalKind.LANE_TAPER?"车道渐变":kind==TerminalKind.SURFACE_JUNCTION?"地面平交":"匝道 Y 型分合流",terminal.kind()==kind,()->chooseTerminalKind(first,kind));
                }
                control(r+13,240+31*row++,190,25,"节点续接 · 点选开放端口",terminal.snapNodeId()!=null,()->chooseContinuation(first));
                control(r+13,240+31*row,190,25,"自由端点",terminal.kind()==TerminalKind.FREE_NODE&&terminal.snapNodeId()==null,()->chooseTerminalKind(first,TerminalKind.FREE_NODE));return;
            }
            boolean arrival=arrivalDirection(first,terminal);
            if(terminal.kind()==TerminalKind.LANE_TAPER){
                control(r+13,240,190,25,terminal.taperMode()==TaperMode.AUXILIARY?"增道 · 主线车道数不变":"借道"+(first!=state.reverseFlow()?"分出":"汇入")+" · "+laneCount()+" 条车道",terminal.taperMode()==TaperMode.LANE_DROP,()->{
                    state.terminal(first,terminal.withTaperMode(terminal.taperMode()==TaperMode.AUXILIARY?TaperMode.LANE_DROP:TaperMode.AUXILIARY));changed(true);init();
                });
                if(arrival)control(r+13,270,terminal.oppositeFlow()?92:190,23,terminal.oppositeFlow()?"反向汇入":"汇入方向 · 与主路同向",terminal.oppositeFlow(),()->{
                    state.terminal(first,terminal.withOppositeFlow(!terminal.oppositeFlow()));changed(true);init();
                }).setTooltip(Tooltip.create(Component.literal("只改变汇入端接出的车道方向；A → B / B → A 的匝道行驶方向保持不变。单向主路支持借道反向接出。")));
                if(arrival&&terminal.oppositeFlow())control(r+111,270,92,23,"中间 · "+terminal.divider().label,false,()->{
                    state.terminal(first,terminal.withDivider(terminal.divider().next()));changed(true);init();
                }).setTooltip(Tooltip.create(Component.literal("点击切换形成双向路段后的中央分隔：双黄线、中央分隔带、中央护栏、中央绿化带。")));
            }
            if(terminal.kind()==TerminalKind.LANE_TAPER||terminal.kind()==TerminalKind.RAMP_FORK){
                int fieldY=arrival?312:291;
                var length=field(r+13,fieldY,84,number(terminal.taperLength()),"渐变长度");
                var guard=field(r+109,fieldY,94,number(terminal.noseGuardLength()),"鼻端延迟起坡");
                control(r+13,arrival?341:323,190,arrival?22:24,"应用渐变与起坡保护长度",false,()->numeric(()->state.terminal(first,terminal.withTaperLength(Double.parseDouble(length.getValue())).withNoseGuardLength(Double.parseDouble(guard.getValue())))));
            }
            if(terminal.hostRoadId()!=null&&terminal.kind()!=TerminalKind.FREE_NODE){
                int y=arrival?370:360;
                control(r+13,y,55,23,"−1 m",false,()->numeric(()->state.terminal(first,terminal.withStation(Math.max(0,terminal.hostStation()-1)))));
                control(r+148,y,55,23,"+1 m",false,()->numeric(()->state.terminal(first,terminal.withStation(terminal.hostStation()+1))));
            }else if(terminal.kind()==TerminalKind.FREE_NODE){
                control(r+13,277,190,25,"节点续接 · 点选开放端口",false,()->chooseContinuation(first));
            }
        }
        private void bodyControls(int r){
            control(r+13,210,91,25,"单车道",laneCount()==1,()->{state.profile(FreeRampSession.standardProfile(1));changed(true);init();});
            control(r+111,210,92,25,"双车道",laneCount()==2,()->{state.profile(FreeRampSession.standardProfile(2));changed(true);init();});
            control(r+13,244,190,25,"自动净空纵坡 · "+(state.autoElevation()?"开":"关"),state.autoElevation(),()->{state.autoElevation(!state.autoElevation());changed(true);init();});
            var gap=field(r+87,283,65,number(state.clearance()),"净空（米）");
            control(r+158,282,45,23,"设置",false,()->numeric(()->state.clearance(Double.parseDouble(gap.getValue()))));
            control(r+13,317,190,25,"结构 · "+state.structure().label,false,()->{
                var modes=List.of(RoadGraph.Structure.AUTO,RoadGraph.Structure.GROUND,RoadGraph.Structure.ELEVATED,RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL,RoadGraph.Structure.OPEN_CUT);
                state.structure(modes.get((modes.indexOf(state.structure())+1)%modes.size()));changed(true);init();
            });
            control(r+13,351,190,25,state.reverseFlow()?"行车方向 · B → A":"行车方向 · A → B",state.reverseFlow(),()->{state.reverseFlow(!state.reverseFlow());changed(true);init();});
        }
        private void drawPanels(GuiGraphics g){
            int r=right();panel(g,r,48,217,rightPanelHeight(48));label(g,"自由匝道",r+14,62,1.6f);
            String phase=switch(state.stage()){case PICK_START->"1 / 3  选择起点";case ROUTING->"2 / 3  绘制路径";case DRAFT_TUNING->"3 / 3  微调并建造";case COMMITTED->"正在建造";};
            g.drawString(EditorStyle.font(),phase,r+104,66,EditorStyle.CYAN,false);
            panel(g,10,48,167,selected>=0?288:128);label(g,"空间路径",20,64,1.5f);
            g.drawString(EditorStyle.font(),"途径点 · "+state.waypoints().size(),20,88,EditorStyle.CYAN,false);
            if(selected<0){
                g.drawString(EditorStyle.font(),"空地单击：加点",20,112,EditorStyle.TEXT,false);
                g.drawString(EditorStyle.font(),"道路 / 双击 / Enter：结束",20,129,EditorStyle.TEXT,false);
                g.drawString(EditorStyle.font(),"右键 / Ctrl+Z：撤回",20,146,EditorStyle.MUTED,false);
            }else{
                muted(g,state.waypoints().get(selected).elevationMode()==ElevationMode.RELATIVE?"相对两端基准 (m)":"标高 Y（米）",20,159);muted(g,"曲线张力",20,207);
            }
            if(section==2)muted(g,"净空 (m)",r+13,288);
            else{
                var terminal=section==0?state.start():state.end();
                boolean arrival=arrivalDirection(section==0,terminal);
                if(pickingEndpoint>=0){
                    EditorStyle.fitLabel(g,"点击青色开放端口 · Esc 返回",r+13,247,190,1.1f,EditorStyle.CYAN);
                    EditorStyle.fitLabel(g,"道路中段请用车道渐变或地面平交",r+13,310,190,1.05f,EditorStyle.MUTED);
                }else if(terminalMenu){EditorStyle.fitLabel(g,"节点续接只连接未占用的道路末端",r+13,369,190,1.05f,EditorStyle.MUTED);}
                else if(terminal==null){
                    EditorStyle.fitLabel(g,section==1&&state.start()==null?"先选择 A 起点，再选择 B 终点":"也可直接点选道路末端的横断面",r+13,247,190,1.1f,EditorStyle.MUTED);
                }
                else if(terminal.kind()==TerminalKind.LANE_TAPER||terminal.kind()==TerminalKind.RAMP_FORK){
                    int labelY=arrival?295:274;
                    EditorStyle.fieldCaption(g,"渐变","m",r+13,labelY,84);EditorStyle.fieldCaption(g,"鼻端保护","m",r+109,labelY,94);
                    if(terminal.kind()==TerminalKind.RAMP_FORK)EditorStyle.fitLabel(g,"Y 型分合流 · 公共段自动衔接",r+13,247,190,1.1f,EditorStyle.MUTED);
                }else if(terminal.kind()==TerminalKind.SURFACE_JUNCTION){
                    EditorStyle.fitLabel(g,"T 型平交 · 停止线 / 人行横道",r+13,247,190,1.1f,EditorStyle.MUTED);
                }else EditorStyle.fitLabel(g,(terminal.snapNodeId()==null?"自由落点：不连接已有道路":"节点续接：连接已有道路的开放末端"),r+13,247,190,1.1f,EditorStyle.MUTED);
                if(pickingEndpoint<0&&!terminalMenu&&terminal!=null&&terminal.hostRoadId()!=null&&terminal.kind()!=TerminalKind.FREE_NODE)
                    EditorStyle.fitLabel(g,number(terminal.hostStation())+" m",r+74,arrival?376:366,70,1.1f,EditorStyle.CYAN);
            }
            drawNotice(g,12,draft!=null);
        }
        private void overlay(GuiGraphics g){
            if(pickingEndpoint>=0){
                for(var port:endpoints().ports()){
                    if(!eligible(port.roadId()))continue;
                    boolean blocked=restrictedRoad(port.roadId());
                    for(var handle:port.handles((pickingEndpoint==0)!=state.reverseFlow())){
                        var xy=project(handle);if(xy==null||!inView(xy[0],xy[1]))continue;
                        int x=(int)(xy[0]/scale()),y=(int)(xy[1]/scale());g.renderOutline(x-6,y-6,13,13,blocked?0xffff6868:EditorStyle.CYAN);
                    }
                    if(snapHover!=null&&port.nodeId().equals(snapHover.node())){
                        var xy=project(snapHover.point());if(xy!=null)labelAt(g,blocked?"暂不能新建匝道":"节点续接 · 开放端口",xy,-12,blocked?0xffff6868:EditorStyle.CYAN);
                    }
                }
                return;
            }
            if(state.start()==null){
                if(hover!=null){var xy=project(hover);if(xy!=null&&inView(xy[0],xy[1])){int x=(int)(xy[0]/scale()),y=(int)(xy[1]/scale());
                    if(snapHover!=null&&restrictedRoad(snapHover.road())){
                        g.renderOutline(x-6,y-6,13,13,0xffff6868);labelAt(g,"暂不能新建匝道",xy,-10,0xffff6868);return;
                    }
                    g.renderOutline(x-6,y-6,13,13,EditorStyle.CYAN);
                    try{labelAt(g,kindLabel(terminal(snapHover,hover))+" · 自动顺向",xy,-10,EditorStyle.CYAN);}catch(IllegalArgumentException ignored){}
                }}return;
            }
            for(int i=0;i<2+state.waypoints().size();i++){
                var point=handlePoint(i);var xy=project(point);if(xy==null||!inView(xy[0],xy[1]))continue;
                int x=(int)(xy[0]/scale()),y=(int)(xy[1]/scale()),color=i<2?0xffffa653:EditorStyle.CYAN;
                if(i<2){
                    EditorStyle.box(g,x-5,y-5,11,11,color,EditorStyle.TEXT);
                    if(section==i)g.renderOutline(x-8,y-8,17,17,color);
                }else{g.fill(x-4,y-5,x+5,y+6,color);g.fill(x-5,y-3,x+6,y+4,color);if(selected==i-2)g.renderOutline(x-8,y-8,17,17,0xfff4f4f0);}
                String caption=i==0?"A 起点":i==1?"B 终点":"点 "+(i-1)+" · "+elevationLabel(state.waypoints().get(i-2).elevationMode());
                labelAt(g,caption,xy,-7,color);
                if(i<2&&solved!=null){
                    var terminal=i==0?solved.start():solved.end();if(terminal!=null&&terminal.tangent()!=null){
                        var tangent=terminal.tangent();double length=Math.hypot(tangent.x(),tangent.z());
                        if(length>1e-8)dashed(g,point.add(tangent.mul(-10/length)),point.add(tangent.mul(10/length)),0xfffab466);
                    }
                }
            }
            if(state.tuning())for(int i=0;i<=state.waypoints().size();i++){
                var xy=project(midpoint(i));if(xy!=null&&inView(xy[0],xy[1])){int x=(int)(xy[0]/scale()),y=(int)(xy[1]/scale());g.fill(x-3,y,x+4,y+1,0xffa5d9dc);g.fill(x,y-3,x+1,y+4,0xffa5d9dc);}
            }
            if(state.stage()==FreeRampSession.Stage.ROUTING&&hover!=null&&requested!=null){
                var xy=project(hover);if(xy!=null&&inView(xy[0],xy[1]))labelAt(g,kindLabel(requested.endTerminal())+" · 自动顺向",xy,10,EditorStyle.CYAN);
            }
            for(var line:goreOutline)dashed(g,line.a(),line.b(),0xfff2d997);
            for(var label:terminalLabels){var xy=project(label.at());if(xy!=null&&inView(xy[0],xy[1]))labelAt(g,label.label(),xy,-12,0xffffb878);}
            if(solved!=null&&solvedRibbon!=null&&!solved.curves().isEmpty()){
                int count=solved.curves().size(),step=Math.max(1,(count+7)/8);
                for(int i=0;i<count;i+=step){
                    var curve=solved.curves().get(i);var tangent=curve.tangent(.5);double horizontal=Math.hypot(tangent.x(),tangent.z());
                    if(horizontal<1e-8)continue;double grade=tangent.y()/horizontal*100;var xy=project(curve.at(.5));if(xy==null||!inView(xy[0],xy[1]))continue;
                    labelAt(g,String.format(Locale.ROOT,"%+.1f%%",grade),xy,7,Math.abs(grade)>8?0xffff7770:0xffa1efb0);
                }
                for(var issue:solved.issues())if(issue.position()!=null){var xy=project(issue.position());if(xy!=null&&inView(xy[0],xy[1])){int x=(int)(xy[0]/scale()),y=(int)(xy[1]/scale());g.renderOutline(x-5,y-5,11,11,issue.blocking()?0xffff6960:0xffffc070);}}
                var ribbon=solvedRibbon;
                for(double meter:new double[]{solved.guardStart(),Math.max(0,ribbon.length()-solved.guardEnd())}){
                    if(meter<=0||meter>=ribbon.length())continue;var point=ribbon.station(meter).center();var xy=project(point);
                    if(xy!=null&&inView(xy[0],xy[1]))labelAt(g,"起坡保护界",xy,-13,0xffe5bf85);
                }
            }
        }
        private void labelAt(GuiGraphics g,String text,double[] xy,int offsetY,int color){
            int x=(int)(xy[0]/scale())+7,y=Math.max(38,(int)(xy[1]/scale())+offsetY);
            int length=EditorStyle.font().width(text),limit=y+EditorStyle.font().lineHeight>=48&&y<=rightPanelBottom?right()-8:canvasWidth()-8;
            x=Math.min(x,limit-length);
            if(y+EditorStyle.font().lineHeight>=48&&y<=(selected>=0?336:176))x=Math.max(185,x);
            g.drawString(EditorStyle.font(),text,x,y,color,true);
        }
        private void dashed(GuiGraphics g,Point3 a,Point3 b,int color){
            var from=project(a);var to=project(b);if(from==null||to==null||!inView(from[0],from[1])||!inView(to[0],to[1]))return;
            double dx=(to[0]-from[0])/scale(),dy=(to[1]-from[1])/scale(),length=Math.hypot(dx,dy);if(length<1)return;
            var pose=g.pose();pose.pushPose();pose.translate(from[0]/scale(),from[1]/scale(),0);pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(dy,dx)));
            for(int x=0;x<length;x+=9)g.fill(x,0,(int)Math.min(length,x+5),1,color);pose.popPose();
        }
        private String number(double value){return String.format(Locale.ROOT,"%.2f",value);}
        private String kindLabel(TerminalSpec terminal){return terminal==null?"待选择":switch(terminal.kind()){case LANE_TAPER->"车道渐变";case RAMP_FORK->"匝道 Y 型分合流";case SURFACE_JUNCTION->"地面平交";case FREE_NODE->terminal.snapNodeId()==null?"自由端点":"节点续接";};}
        private String elevationLabel(ElevationMode mode){return switch(mode){case AUTO->"自动";case LOCKED_Y->"锁定 Y";case RELATIVE->"相对基准";};}
    }

    private final Entity previous;
    private final CameraType oldView;
    private final boolean oldHud;
    private final Marker camera;
    private final EditorBodyGuard.Lease bodyLease;
    private Vec3 orbitAnchor;
    private boolean rising,leftShift,rightShift,wasActive;
    private Vec3 pivot;
    private float yaw, pitch=90;
    private double zoom=38;
    private static final double[] CAMERA_SPEEDS={.25,.5,1,2,4,8,16};
    private static int cameraSpeed=2;
    private void cameraSpeed(int step){
        cameraSpeed=Mth.clamp(cameraSpeed+step,0,CAMERA_SPEEDS.length-1);init();
    }
    private int noticeLeft=12,noticeTop=454,noticeRight;
    private boolean drawingHud(){return !designScreen()&&Set.of("绘制","框选","节点").contains(mode);}

    float viewingDistance(){return (float)zoom;}
    FreeRampSession freeRampSession(){return freeRamp.state;}
    long freeRampValidationRequest(){return freeRamp.previewRequest;}
    Point3 freeRampWaypoint(int index){return freeRamp.waypointPoint(index);}
    /** Called only after the actual lane preview vertices have been submitted for this request. */
    void noteRoadPreviewRendered(int roads){
        if(!freeRamp.active()||lanePreviewIndex==null||roads==0)return;
        if(freeRamp.renderedPreviewRequest!=request)freeRamp.renderedPreviewFrames=0;
        freeRamp.renderedPreviewRequest=request;freeRamp.renderedPreviewFrames++;
        if(freeRamp.previewRequest==request&&freeRamp.previewGeneration==freeRamp.generation
                &&freeRamp.previewReceivedAt>0&&freeRamp.renderedPreviewFrames>=2&&freeRamp.previewDrawnAt==0)freeRamp.previewDrawnAt=net.minecraft.Util.getMillis();
    }
    boolean roadPreviewVisible(){return freeRamp.active()&&freeRamp.renderedPreviewRequest==request&&freeRamp.renderedPreviewFrames>=2&&freeRamp.solvedGeneration==freeRamp.generation;}
    record PreviewTiming(long request,long generation,long sentAt,long receivedAt,long drawnAt,int polls){}
    /** End-to-end edit preview timing, including scheduling and polling; this is not a frame-rate measurement. */
    PreviewTiming freeRampPreviewTiming(){
        return freeRamp.previewRequest==request&&freeRamp.previewGeneration==freeRamp.generation&&freeRamp.previewDrawnAt>0
                ?new PreviewTiming(request,freeRamp.generation,freeRamp.previewSentAt,freeRamp.previewReceivedAt,freeRamp.previewDrawnAt,freeRamp.previewPolls):null;
    }
    private long renderedScreenFrames;
    long renderedScreenFrames(){return renderedScreenFrames;}
    private boolean curved,circular,rotating,waiting;
    private UUID historyJob;
    private long historyRequest=-1,historyPollAfter;
    private boolean historyUndo;
    private boolean viewportRightHeld,viewportRightDragged,viewportMiddleHeld;
    private double viewportPressX,viewportPressY;
    private Point3 start,bend,end,hover;
    private final List<Point3> throughPoints=new ArrayList<>();
    private RoadSnapping.Hit lastThroughSnap;
    private boolean freeDrawing;
    private double throughX,throughY;
    private long throughClick;
    private Point3 conflictAt;private UUID inspection;private boolean inspectionClear;
    private final List<Point3> issues=new ArrayList<>();private final List<String> reasons=new ArrayList<>();private int issueIndex;
    Point3 conflictMarker(){return conflictAt;}
    private UUID startId,token,draftId=UUID.randomUUID();
    private String clearance="5",status="点击地面放置起点";
    private EditBox clearanceBox;
    private CrossSection profile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.DEFAULT), drawingProfile;
    private boolean showHistory,showClearance,libraryClosed,propertiesClosed,snapPanel,oneSideContact;
    private final EnumSet<RoadSnapping.Mode> snaps=EnumSet.of(RoadSnapping.Mode.NODE,RoadSnapping.Mode.EDGE,RoadSnapping.Mode.TANGENT);
    private RoadSnapping.Hit snapStart,snapEnd,snapHover;
    private double gridStep=1,angleStep=15;
    private boolean heightSnap,pickingHeight,pickingParallel,parallelPlacement,parallelDragging,drawingJobPreview;
    private UUID drawingPreviewId;
    private String snapHeightInput="",parallelDistanceInput="";
    private Double parallelDistance;
    private UUID parallelRoad;
    private List<RoadGraph.Segment> parallelReference=List.of();
    private final Map<UUID,Long> parallelVersions=new LinkedHashMap<>();
    private int parallelSide=1;
    private double parallelY;
    private List<RoadCurve> parallelCurves=List.of();
    private double computedParallelDistance=Double.NaN;
    private int computedParallelSide;
    private List<RoadGraph.Segment> computedParallelReference=List.of();
    private List<RoadCurve> parallelSources=List.of();
    private ParallelRoadGeometry.Range parallelRange;
    private boolean helpPanel;
    private int helpPage;
    private boolean suppressHover;
    private int lastMouseX,lastMouseY;
    private String mode="绘制";
    private boolean secondPage,hints=true,rampTool,placeTemplate,mirrored;
    private final LaneConnectionPanel laneConnections=new LaneConnectionPanel(this);
    private boolean junctionChild;
    private UUID parentJunction;
    private final Map<UUID,Long> parentRoads=new LinkedHashMap<>();
    private int arms=4,templateAngle,swapArm,turnIndex;
    private final int[] portMap={0,1,2,3,4,5};
    private void resetPairs(){for(int i=0;i<portMap.length;i++)portMap[i]=i;swapArm=0;}
    private boolean trumpetToll;
    private int loopMask=5;
    private InterchangeLayout.Style interchangeStyle=InterchangeLayout.Style.SPUI;
    private String diamondRange="600";
    private boolean existingDiamond(){return !placeTemplate&&interchangeStyle==InterchangeLayout.Style.SPUI;}
    private boolean selectedSlowRoad(){
        return !placeTemplate&&selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull)
                .anyMatch(s->NewRampPolicy.restricted(s.segment().edge().profile()));
    }
    private List<InterchangeLayout.Style> interchangeChoices(){
        boolean slow=selectedSlowRoad();
        return InterchangeLayout.Style.choices(arms).stream().filter(style->placeTemplate||style!=InterchangeLayout.Style.DIAMOND)
                .filter(style->!slow||style.supportsSlowRoads(false)).toList();
    }
    private String interchangeLabel(InterchangeLayout.Style style){return !placeTemplate&&style==InterchangeLayout.Style.SPUI?"菱形":style.label;}
    private String interchangeSelectionHint(){return existingDiamond()?"选择上层高架和下层道路 · 自动识别上下层，沿用或生成下层路口":"先选主路 A，再选主路 B";}
    private final Map<InterchangeLayout.Style,InterchangeLayout.MainRoadOptions> templateRoadOptions=new EnumMap<>(InterchangeLayout.Style.class);
    private String templateRoad="main_1";
    private boolean templateRoadPanel;
    private InterchangeLayout.MainRoadOptions templateOptions(){
        return DiamondLayout.normalize(interchangeStyle,templateRoadOptions.computeIfAbsent(interchangeStyle,InterchangeLayout.MainRoadOptions::defaults));
    }
    private InterchangeLayout.MainRoad selectedTemplateRoad(){
        var roads=InterchangeLayout.mainRoads(interchangeStyle);
        var selected=roads.stream().filter(road->road.id().equals(templateRoad)).findFirst().orElse(roads.get(0));
        templateRoad=selected.id();return selected;
    }
    private void updateTemplateRoad(InterchangeLayout.Options options){
        templateRoadOptions.put(interchangeStyle,DiamondLayout.normalize(interchangeStyle,templateOptions().with(selectedTemplateRoad().id(),options)));designPreview();
    }
    private Point3 templateCenter,templateDragAnchor;
    Vec3 templateShift=Vec3.ZERO;
    private boolean inspectionRequested;
    private CrossSection basicProfile=CrossSection.TWO_LANE.withLighting(StreetLights.Config.DEFAULT);
    final List<CityEditor.Surface> interchangePreview=new ArrayList<>();
    SpatialRoads interchangePreviewIndex;
    final Map<UUID,List<RoadJunctions.Hub>> interchangePreviewHubs=new HashMap<>();
    // Template geometry must not occupy Minecraft's chunk generation/lighting pool.
    // One worker survives screen replacement; only the newest waiting snapshot is kept.
    private static final java.util.concurrent.ThreadPoolExecutor TEMPLATE_PREVIEWS=newTemplatePreviewExecutor();
    static java.util.concurrent.ThreadPoolExecutor newTemplatePreviewExecutor(){
        var executor=new java.util.concurrent.ThreadPoolExecutor(1,1,30,java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(1),task->{
                var worker=new Thread(task,"SplineRoads-template-preview");worker.setDaemon(true);return worker;
            },(task,pool)->{
                if(pool.isShutdown())throw new java.util.concurrent.RejectedExecutionException("Template preview worker is closed");
                // A closed screen can still have a cancelled task waiting for its worker.
                // Cancel the superseded FutureTask too; never run geometry on the UI/common pool.
                var superseded=pool.getQueue().poll();
                if(superseded instanceof java.util.concurrent.Future<?> future)future.cancel(true);
                pool.execute(task);
            });
        executor.allowCoreThreadTimeOut(true);return executor;
    }
    private java.util.concurrent.FutureTask<Void> templatePreviewTask;
    private long templatePreviewGeneration;
    private volatile String templatePreviewWorker="";
    String templatePreviewWorker(){return templatePreviewWorker;}
    private record TemplatePreview(List<CityEditor.Surface> roads,SpatialRoads index,
                                   Map<UUID,List<RoadJunctions.Hub>> hubs,List<Point3> ports,
                                   List<Point3> ends,List<String> labels) {}
    private void cancelTemplatePreview(){
        templatePreviewGeneration++;
        if(templatePreviewTask!=null){templatePreviewTask.cancel(true);TEMPLATE_PREVIEWS.remove(templatePreviewTask);templatePreviewTask=null;}
    }
    private static void checkTemplatePreviewCancellation(){
        if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException("立交预览已取消");
    }
    private static TemplatePreview buildTemplatePreview(CompoundTag input,List<RoadGraph.Segment> fitted,
            UUID owner,InterchangeLayout.Style style,boolean mirror,int loops,boolean toll){
        checkTemplatePreviewCancellation();
        List<RoadGraph.Segment> roads;List<Point3> ports;
        if(input.contains("FittedPorts")){
            roads=fitted;ports=input.getList("FittedPorts",net.minecraft.nbt.Tag.TAG_COMPOUND).stream().map(v->GraphStorage.point((CompoundTag)v)).toList();
        }else{
            var plan=InterchangeLayout.place(style,owner,GraphStorage.point(input.getCompound("DesignCenter")),input.getDouble("DesignAngle"),
                mirror,loops,false,InterchangeOptions.readRoads(input,style));
            checkTemplatePreviewCancellation();
            plan=InterchangeLayout.trumpetToll(plan,toll);
            var generated=new ArrayList<>(plan.roads());
            for(var entry:input.getList("Approaches",net.minecraft.nbt.Tag.TAG_COMPOUND))generated.add(GraphStorage.readSegment((CompoundTag)entry));
            roads=List.copyOf(generated);ports=plan.ports().stream().map(RoadGraph.Node::position).toList();
        }
        checkTemplatePreviewCancellation();
        var index=new SpatialRoads();
        try{
            // This snapshot and every lazy clipping/fixture product belong only to
            // this worker until publication; neither Level nor live editor state is read.
            index.installTemplatePreview(roads);checkTemplatePreviewCancellation();
            var hubs=new HashMap<UUID,List<RoadJunctions.Hub>>();
            for(var hub:index.hubs()){
                var id=hub.cuts().keySet().stream().min(UUID::compareTo).orElseThrow();
                hubs.computeIfAbsent(id,key->new ArrayList<>()).add(hub);
            }
            hubs.replaceAll((id,values)->List.copyOf(values));
            var surfaces=new ArrayList<CityEditor.Surface>();
            for(var road:roads){
                checkTemplatePreviewCancellation();
                var surface=new CityEditor.Surface(road,road.ribbon(),0);surface.interchangeGeometry(index);surfaces.add(surface);
            }
            checkTemplatePreviewCancellation();
            var ends=new ArrayList<Point3>();var labels=new ArrayList<String>();
            for(var entry:input.getList("InterchangePairs",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var row=(CompoundTag)entry;ends.add(GraphStorage.point(row.getCompound("ArmEnd")));labels.add(row.contains("Label")?row.getString("Label"):"臂"+ends.size()+" → 口"+row.getInt("Port"));
            }
            return new TemplatePreview(List.copyOf(surfaces),index,Map.copyOf(hubs),List.copyOf(ports),List.copyOf(ends),List.copyOf(labels));
        }catch(RuntimeException failure){index.close();throw failure;}
    }
    private void cacheInterchangePreview(CompoundTag reply){
        cancelTemplatePreview();long generation=templatePreviewGeneration,expectedRequest=request;
        var input=reply.copy();var fitted=interchangePreview.stream().map(CityEditor.Surface::segment).toList();
        var style=input.contains("TemplateStyle")?InterchangeLayout.Style.valueOf(input.getString("TemplateStyle")):interchangeStyle;
        boolean mirror=input.contains("TemplateMirror")?input.getBoolean("TemplateMirror"):mirrored;
        int loops=input.contains("TemplateLoops")?input.getInt("TemplateLoops"):loopMask;
        boolean toll=input.contains("TemplateToll")?input.getBoolean("TemplateToll"):trumpetToll&&style==InterchangeLayout.Style.DOUBLE_TRUMPET;
        var owner=mc.player.getUUID();status="正在生成立交预览";templatePreviewWorker="";
        templatePreviewTask=new java.util.concurrent.FutureTask<>(()->{
            templatePreviewWorker=Thread.currentThread().getName();
            try{
                var result=buildTemplatePreview(input,fitted,owner,style,mirror,loops,toll);
                mc.execute(()->{
                    if(mc.screen!=this||request!=expectedRequest||templatePreviewGeneration!=generation){result.index().close();return;}
                    templatePreviewTask=null;interchangePreview.forEach(CityEditor::release);
                    if(interchangePreviewIndex!=null)interchangePreviewIndex.close();
                    interchangePreview.clear();interchangePreview.addAll(result.roads());interchangePreviewIndex=result.index();
                    interchangePreviewHubs.clear();interchangePreviewHubs.putAll(result.hubs());
                    planPorts=result.ports();planArmEnds=result.ends();pairLabels=result.labels();
                    // Inspection progress may have arrived while geometry was building.
                    // Do not restore an older inspection handle or overwrite its result.
                    if(!status.equals("正在生成立交预览"))input.putString("Text",status);
                    input.remove("DesignCenter");input.remove("Inspection");input.remove("RingImpact");receive(input);
                });
            }catch(RuntimeException failure){mc.execute(()->{
                if(mc.screen!=this||request!=expectedRequest||templatePreviewGeneration!=generation)return;
                templatePreviewTask=null;waiting=false;inspectionRequested=false;status="立交预览失败："+failure.getMessage();init();
            });}
            return null;
        });
        TEMPLATE_PREVIEWS.execute(templatePreviewTask);init();
    }
    private List<Point3> planPorts=List.of(),planArmEnds=List.of();
    private List<String> pairLabels=List.of();
    final SurfaceBlockTool blockTool=new SurfaceBlockTool();
    boolean blockMode(){return mode.equals(SurfaceBlockTool.NAME);}
    private StreetDecor.Kind decorKind=StreetDecor.Kind.BUS_SHELTER;
    private int decorRotation,modelPage;
    private String modelId="";
    private boolean modelMenu(){return mode.equals("自定义设施");}
    private StreetDecor placementPreview(Point3 at){
        return decorKind==StreetDecor.Kind.CUSTOM?StreetDecor.custom(null,null,at,decorRotation,modelId):StreetDecor.preview(decorKind,at,decorRotation);
    }
    StreetDecor customGhost(){
        var ghost=editingDecor()&&selectedDecor.hiddenSourceId()!=null?selectedDecor.shown():decorMode()&&!removingDecor?decorPreview:null;
        return ghost!=null&&ghost.kind==StreetDecor.Kind.CUSTOM?ghost:null;
    }
    private boolean facilitySnap=true,decorLifting;
    private Double decorHeight;
    private long decorHoverTick=Long.MIN_VALUE;
    private boolean removingDecor;
    private StreetDecor decorPreview;
    private boolean decorMode(){return mode.equals("其他设施");}
    final StreetDecorSelection selectedDecor=new StreetDecorSelection(this);
    private boolean editingDecor(){return mode.equals("框选")&&selectedDecor.active();}
    List<RoadFixtures.Part> decorGhost(){
        if(editingDecor())return selectedDecor.shown().parts();
        return decorMode()&&decorPreview!=null&&!removingDecor?decorPreview.parts():List.of();
    }
    GantryPanel.Preview gantryPreview(){return mode.equals("龙门架")?gantryPanel.preview():null;}
    void sendDecorEdit(CompoundTag msg){msg.putLong("Request",nextRequest());selectedDecor.submitted(request);waiting=true;EditorNetwork.send(msg);init();}
    boolean facilitySnap(){return facilitySnap;}
    void toggleFacilitySnap(){facilitySnap=!facilitySnap;decorHeight=decorPreview==null?null:decorPreview.foot.y();}
    String facilitySnapLabel(){return "吸附表面 · "+(facilitySnap?"开":"关");}
    String facilityMoveHint(){return "Ctrl+滚轮旋转 · "+(facilitySnap?"拖动自动贴合表面":"Ctrl+拖动升降");}
    private boolean facilityRotationActive(){return decorMode()&&!removingDecor||editingDecor()||editingFixture()||mode.equals("龙门架");}
    Point3 snapFacility(Point3 foot,double x,double y){
        double ceiling=foot.y();
        if(Double.isFinite(x)&&Double.isFinite(y)){
            var target=facilityPointing(x,y);if(target!=null)ceiling=Math.max(ceiling,target.y);
        }
        var point=FacilitySurface.snap(mc.level,foot,ceiling);
        return point==null?foot:point;
    }
    private Vec3 facilityPointing(double x,double y){
        var view=mc.gameRenderer.getMainCamera();var eye=view.getPosition();
        var ray=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        return FacilitySurface.pointing(mc.level,eye,ray,510,camera);
    }
    private boolean designScreen(){return mode.equals("路口")||mode.equals("自动立交")||mode.equals("设施")||decorMode()||modelMenu()||blockMode();}

    private boolean adjustEndpoints,allowLowering,styleList;
    private double relativeHeight;
    private Double fixedY;
    private boolean levelFromFirst,levelLocked;
    private boolean cardinalStraight;
    private String heightInput;
    private RoadGraph.Structure structure=RoadGraph.Structure.AUTO;
    private int handle=-1;
    private boolean draftHandleMoved;
    private boolean railMode;
    private String libraryGroup="普通";
    private UUID focusedJunction,lastJunctionClick;
    private long junctionClickTime;
    private double junctionClickX,junctionClickY;
    private net.minecraft.core.BlockPos railStart,railEnd;
    private String railClearance="6",bedWidth="0",poleSpacing="24",wireHeight="6.5";
    private boolean leftFence=true,rightFence=true,wire,poleLeft,meshFence,railDetails;
    private final List<com.sora.splineroads.rail.RailSelection.Pair> railPairs=new ArrayList<>();
    List<RoadFixtures.Part> railPreviewParts=List.of();
    final List<CityEditor.Surface> extraRailPreviews=new ArrayList<>();
    final Map<UUID,CityEditor.Surface> staged=new HashMap<>();
    final Map<UUID,List<RoadFixtures.Part>> stagedFixtures=new HashMap<>();
    private int bandIndex,dragBand=-1,catalogPage,paletteDrag=-1,lastPalette=-1;
    private long paletteClick,dragStartTime;
    private double pressX,pressY,bandPointerX,bandPointerY,dropMarker=Double.NaN;private boolean bandDragging;
    private String catalog="",presetName="自定义横截面";
    private List<RoadLibrary.Entry> choices=List.of();
    private String catalogQuery="";private RoadLibrary.Filter catalogFilter=RoadLibrary.Filter.ALL;
    private Set<String> favoriteProfiles=Set.of();private EditBox searchField;
    private boolean naming;private EditBox nameBox,widthBox,materialBox,liftBox;
    private final Map<UUID,Long> selection=new LinkedHashMap<>(),clipboard=new LinkedHashMap<>();
    private boolean accessPreview;
    private DrawnAccessDraft.Match accessDraft;
    private CrossSection.Flow accessGroundFlow=CrossSection.Flow.NONE;
    private UUID batchToken,dragNode;
    private final NodeEditDraft nodeEdits=new NodeEditDraft();
    private final NodeBatchReview nodeReview=new NodeBatchReview();
    private Point3 dragPosition,dragOrigin;
    private UUID handleRoad;
    private boolean outgoingHandle;
    private double boxX,boxY,boxEndX,boxEndY;
    private boolean boxing;
    private boolean layerPanel,layerLocked,hideOtherLayers;
    private boolean movingObjects;
    private String moveOffset="0 0 0";
    boolean xray;
    private double layerMin,layerMax;
    private String lowerText,upperText;
    private List<UUID> previousHits=List.of();
    private int hitIndex;
    private double hitX,hitY;
    boolean eligible(UUID id){
        var s=CityEditor.surface(id);
        return s!=null&&(!layerLocked||s.maxRoadY>=layerMin-1e-7&&s.minRoadY<=layerMax+1e-7);
    }
    boolean replacedByInterchange(UUID id){return !interchangePreview.isEmpty()&&ringImpact.contains(id);}
    /** Replaced host roads are hidden behind their complete new road/junction preview. */
    boolean replacedByRoadPreview(UUID id){return (freeRamp.active()||drawingJobPreview||mode.equals("路内收费站"))&&removalPreview.contains(id);}
    boolean hideLayer(UUID id){return hideOtherLayers&&!eligible(id);}
    private long selectionEpoch=-1;
    private Set<UUID> selectionKeys=Set.of(),selectedCurve=Set.of();
    boolean batchStaticRoads(){
        return selection.isEmpty()&&!hideOtherLayers&&staged.isEmpty()&&stagedFixtures.isEmpty()&&lanePreviewRoads.isEmpty()&&removalPreview.isEmpty()
                &&interchangePreview.isEmpty();
    }
    boolean individualRoad(UUID id){
        return selected(id)||staged.containsKey(id)||stagedFixtures.containsKey(id)||lanePreviewRoads.containsKey(id)
                ||removalPreview.contains(id)||hideLayer(id)||replacedByInterchange(id);
    }
    boolean selected(UUID id){
        if(selection.containsKey(id))return true;
        long epoch=ContinuousCollision.renderEpoch(mc.level);
        if(selectionEpoch!=epoch||!selectionKeys.equals(selection.keySet())){
            selectionEpoch=epoch;
            selectionKeys=Set.copyOf(selection.keySet());selectedCurve=Set.copyOf(propertySelection(selection).keySet());
        }
        return selectedCurve.contains(id);
    }
    private Map<UUID,Long> selectedRoadSections(Map<UUID,Long> selected){
        var result=new LinkedHashMap<>(selected);
        for(var id:selected.keySet())for(var piece:ContinuousCollision.authoredRoad(mc.level,id)){
            var s=CityEditor.surface(piece);if(s!=null)result.putIfAbsent(piece,s.version());
        }
        return result;
    }
    private Map<UUID,Long> propertySelection(Map<UUID,Long> selected){
        var result=new LinkedHashMap<UUID,Long>();
        for(var id:selected.keySet()){
            var surface=CityEditor.surface(id);
            if(surface==null||surface.segment().edge().interchange()==null){
                result.putAll(selectedRoadSections(Map.of(id,selected.get(id))));
                continue;
            }
            var edge=surface.segment().edge();
            result.put(id,selected.get(id));
            for(var peer:CityEditor.surfaces()){
                var e=peer.segment().edge();
                if(e.alignment().equals(edge.alignment())&&InterchangeLayout.same(e,edge))result.putIfAbsent(e.id(),peer.version());
            }
        }
        return result;
    }
    private Map<UUID,Long> wholeSelection(Map<UUID,Long> selected){
        var result=selectedRoadSections(selected);
        var groups=new HashSet<UUID>();
        for(var id:selected.keySet()){var surface=CityEditor.surface(id);if(surface!=null&&surface.segment().edge().interchange()!=null)groups.add(surface.segment().edge().interchange().group());}
        if(!groups.isEmpty())for(var surface:CityEditor.surfaces()){var edge=surface.segment().edge();if(edge.interchange()!=null&&groups.contains(edge.interchange().group()))result.put(edge.id(),surface.version());}
        return result;
    }
    private Map<UUID,Long> directionSelection(){
        var result=new LinkedHashMap<UUID,Long>();
        for(var entry:selectedRoadSections(selection).entrySet()){
            var surface=CityEditor.surface(entry.getKey());
            if(surface!=null&&TrafficDirections.oneWay(surface.segment())!=CrossSection.Flow.NONE)
                result.put(entry.getKey(),entry.getValue());
        }
        return result;
    }
    private boolean canReverseTraffic(){
        if(selection.isEmpty())return false;
        for(var id:selection.keySet()){
            var surface=CityEditor.surface(id);
            if(surface==null||surface.segment().edge().interchange()!=null||surface.segment().edge().toll()!=null
                    ||TrafficDirections.oneWay(surface.segment())==CrossSection.Flow.NONE)return false;
        }
        return true;
    }
    private String roadNameInput="",limitInput="",elevationInput="";
    private boolean speedPanel;
    private java.util.List<RoadGraph.Edge> selectedEdges(){
        return propertySelection(selection).keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).map(surface->surface.segment().edge()).toList();
    }
    private void openRoadProperties(){
        readRoadProperties();speedPanel=true;propertiesClosed=false;init();
    }
    private void readRoadProperties(){
        var speeds=selectedEdges().stream().map(e->e.profile().speedLimit()).distinct().toList();
        var road=inspected();roadNameInput=road==null?"":road.segment().edge().profile().roadName();elevationInput=road==null?"":Double.toString(road.segment().start().position().y());
        limitInput=speeds.size()==1?Integer.toString(speeds.get(0)):"";
    }
    private boolean containsRail(){
        return selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).anyMatch(s->!s.segment().edge().rail().sources().isEmpty());
    }
    private boolean railOnly(){
        return !selection.isEmpty()&&selection.keySet().stream().map(CityEditor::surface).allMatch(s->s!=null&&!s.segment().edge().rail().sources().isEmpty());
    }
    private void railStructureControls(RoadGraph.Edge edge,int x,int y,int width){
        var fence=edge.rail().fittings().fence();int half=(width-7)/2;
        control(x,y,half,26,"混凝土护栏",fence==RailFittings.Fence.CONCRETE,()->{requestedFence=RailFittings.Fence.CONCRETE;batch("railFence",null);});
        control(x+width-half,y,half,26,"护栏网",fence==RailFittings.Fence.MESH,()->{requestedFence=RailFittings.Fence.MESH;batch("railFence",null);});
        boolean raised=edge.profile().id().equals("rail_embankment"),ground=RailBeds.groundStyleAllowed(edge);
        control(x,y+33,width,26,!ground?"地面路基可改样式":raised?"改为标准地面路基":"改为地面梯形路堤",false,()->batch("railStyle",null)).active=ground;
    }
    private boolean requestedWire;
    private void railPropertyControls(){
        int x=right()+13;
        if(railOnly()){
            boolean allOn=selectedEdges().stream().allMatch(e->e.rail().fittings().catenary());
            boolean allOff=selectedEdges().stream().noneMatch(e->e.rail().fittings().catenary());
            control(x,143,92,26,"添加接触网",allOn,()->{requestedWire=true;batch("railWire",null);}).active=!allOn&&!waiting;
            control(x+99,143,91,26,"移除接触网",allOff,()->{requestedWire=false;batch("railWire",null);}).active=!allOff&&!waiting;
            if(selection.size()==1)railStructureControls(inspected().segment().edge(),x,180,190);
            control(x,256,190,26,"确认变更",true,this::submit).active=batchToken!=null&&!waiting;
        }
        control(x,railOnly()?292:158,190,25,"返回选区",false,()->{invalidate();speedPanel=false;init();});
    }
    private void roadPropertyControls(){
        if(containsRail()){railPropertyControls();return;}
        int x=right()+13;
        var field=field(x,144,190,limitInput,"路段限速");field.setMaxLength(3);field.setResponder(v->{limitInput=v;invalidate();});
        control(x,183,190,26,"预览路段限速",false,()->{
            try{int limit=Integer.parseInt(limitInput);if(limit<0||limit>999)throw new NumberFormatException();batch("speedLimit",null);}
            catch(NumberFormatException e){status="请输入 0–999，0 表示未设置";}
        });
        boolean assembled=selectedEdges().stream().anyMatch(e->e.interchange()!=null);
        var height=field(x,245,190,elevationInput,"整路绝对标高");height.setEditable(!assembled);height.setResponder(v->{elevationInput=v;invalidate();});
        control(x,273,190,26,"预览整路标高",false,()->{
            try{if(!Double.isFinite(Double.parseDouble(elevationInput)))throw new NumberFormatException();batch("elevation",null);}
            catch(NumberFormatException e){status="请输入有效的绝对 Y 坐标";}
        }).active=!assembled;
        control(x,305,190,25,"为已有道路生成碰撞方块",false,()->batch("bakeDeck",null));
        control(x,336,190,26,"确认变更",true,this::submit).active=batchToken!=null&&!waiting;
        var name=field(x,372,190,roadNameInput,"道路名称");name.setMaxLength(32);name.setHint(EditorStyle.styled("道路名称 / 主名 | 副名"));name.setResponder(v->{roadNameInput=v;invalidate();});
        control(x,403,190,25,"预览整路名称",false,()->batch("roadName",null));
        control(x,433,190,23,"返回选区",false,()->{speedPanel=false;init();});
    }
    private BoomGate.Travel gateTravel=BoomGate.Travel.BOTH;
    private BoomGate.Mode gateMode=BoomGate.Mode.MANUAL;
    private String decorUseHint(StreetDecor.Kind kind){
        return kind==StreetDecor.Kind.BOOM_GATE&&gateMode!=BoomGate.Mode.MANUAL?gateMode.label:kind.useHint();
    }
    private String propertyMessage="";
    private boolean precise;
    private EditBox exactStart,exactEnd,exactBend;
    private final BoundaryPanel boundaryPanel=new BoundaryPanel(this);
    final ParkingPanel parkingPanel=new ParkingPanel(this);
    boolean parking(){return mode.equals(ParkingPanel.NAME);}
    void submitParking(CompoundTag msg){
        msg.putLong("Request",nextRequest());waiting=true;status="正在校验停车场";EditorNetwork.send(msg);init();
    }
    private final PlantingPanel plantingPanel=new PlantingPanel(this);
    void submitPlanting(CompoundTag msg){
        if(waiting)return;
        msg.putLong("Request",nextRequest());waiting=true;status="正在植树";EditorNetwork.send(msg);init();
    }
    private final LaneMarkingPanel markingPanel=new LaneMarkingPanel(this);
    boolean previewingMarkings(){return mode.equals("标线")&&!staged.isEmpty();}
    void previewMarking(net.minecraft.nbt.ListTag pieces,String key,RoadPaint.Pattern pattern){
        invalidate();var msg=EditorNetwork.message("batchPrepare");msg.putLong("Request",nextRequest());
        msg.putString("Op","dividerPaint");msg.put("Selected",pieces);msg.putString("Divider",key);msg.putString("Pattern",pattern.name());
        waiting=true;status="正在预览分界线";EditorNetwork.send(msg);init();
    }
    private final TollPanel tollPanel=new TollPanel(this),inlinePanel=new TollPanel(this);
    private final SignalPanel signalPanel=new SignalPanel(this);
    final FixturePanel fixturePanel=new FixturePanel(this);
    private final GantryPanel gantryPanel=new GantryPanel(this);
    private final TaperPanel taperPanel=new TaperPanel(this);
    private CompoundTag taperRequest;
    boolean singleRoad(){return selection.size()==1&&inspected()!=null;}
    void openTaper(){if(!singleRoad())return;invalidate();mode="框选";layerPanel=false;movingObjects=false;propertiesClosed=false;taperPanel.open();init();}
    void clearTaperPreview(){invalidate();if(mode.equals("收费站")&&start!=null)rebuild(end==null?hover:end);}
    void planTaper(CompoundTag input){taperRequest=input;batch("taper",null);}
    boolean taperReady(){return batchToken!=null&&!waiting;}
    void confirmTaper(){if(taperReady()||facilityQueueReady())submit();}
    boolean facilityQueueReady(){return mode.equals("路内收费站")&&queuedDraft!=null&&!waiting;}
    private CompoundTag gantryEdit;
    private final JobPanel jobPanel=new JobPanel(this);
    void openJobs(){mode="施工任务";jobPanel.open();init();}
    CompoundTag jobStatus(){return jobPanel.snapshot();}
    Point3 jobStart(){return start!=null?start:new Point3(pivot.x,pivot.y,pivot.z);}
    Point3 jobEnd(){return end==null?jobStart():end;}
    void locateJob(Point3 p){pivot=new Vec3(p.x(),p.y(),p.z());updateCamera();returnToWorld();}
    void queueJob(Point3 a,Point3 b){
        var c=a.equals(start)&&b.equals(end)?curve(b):RoadCurve.line(a,b);
        if(a.distance(b)<1e-6)throw new IllegalArgumentException("请设置不同的起点和终点");
        var t=EditorNetwork.message("job");t.putString("Op","new");
        t.put("Start",GraphStorage.point(a));t.put("End",GraphStorage.point(b));t.put("Out",GraphStorage.point(c.out()));t.put("In",GraphStorage.point(c.in()));
        if(a.equals(start)&&b.equals(end))writePath(t);
        if(a.equals(start))writePick(t,"StartPick",snapStart);
        if(b.equals(end))writePick(t,"EndPick",snapEnd);
        writeOneSide(t);
        t.putDouble("Clearance",Double.parseDouble(clearance));t.putString("Structure",structure.name());writeTerrain(t);GraphStorage.writeProfile(t,draftProfile());EditorNetwork.send(t);
    }
    BoundaryMesh.Policy leftBoundary=BoundaryMesh.Policy.AUTO,rightBoundary=BoundaryMesh.Policy.AUTO;
    boolean editLeft,terrainWork=true;
    private CompoundTag boundaryEdit,turnEdit,terrainPreview;
    private net.minecraft.nbt.ListTag crossingPreview=new net.minecraft.nbt.ListTag();
    private net.minecraft.nbt.ListTag socketPreview=new net.minecraft.nbt.ListTag();
    final Map<UUID,CityEditor.Surface> lanePreviewRoads=new LinkedHashMap<>();
    final Set<UUID> removalPreview=new HashSet<>();
    record TollDraft(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> ink){}
    List<TollDraft> tollDraft=List.of();
    SpatialRoads lanePreviewIndex;
    private boolean terrainDialog, awaitingDraftReview;
    private UUID queuedDraft;
    RoadRibbon selectedRibbon(){
        if(draft!=null)return draft;
        for(var id:selection.keySet()){var s=CityEditor.surface(id);if(s!=null)return s.ribbon();}
        return null;
    }
    CityEditor.Surface inspected(){
        for(var id:selection.keySet()){var s=CityEditor.surface(id);if(s!=null)return s;}
        return null;
    }
    void openBoundaries(){
        if(!mode.equals("边界 / 地形") && inspected()!=null){
            var edge=inspected().segment().edge();leftBoundary=edge.leftBoundary();rightBoundary=edge.rightBoundary();terrainWork=edge.terrainWork();
        }
        mode="边界 / 地形";boundaryPanel.open();init();
    }
    RoadGraph.Structure draftStructure(){return rampTool?freeRamp.state.structure():structure;}
    RoadJunctions.Hub selectedHub(){
        var surface=inspected();if(surface==null)return null;
        var hubs=ContinuousCollision.hubs(mc.level);
        for(var hub:hubs)if(hub.node().id().equals(focusedJunction)&&hub.cuts().containsKey(surface.segment().edge().id()))return hub;
        return hubs.stream().filter(h->h.cuts().containsKey(surface.segment().edge().id())).findFirst().orElse(null);
    }
    private RoadJunctions.Hub junctionAt(double x,double y){
        var view=mc.gameRenderer.getMainCamera();var eye=view.getPosition();
        var dir=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var origin=new Point3(eye.x,eye.y,eye.z);var ray=new Point3(dir.x,dir.y,dir.z);
        var obstruction=xray?null:pointing(x,y);
        double nearest=obstruction==null?510:eye.distanceTo(obstruction)+.05;
        RoadJunctions.Hub closest=null;
        for(var hub:ContinuousCollision.hubs(mc.level)){
            if(hub.cuts().keySet().stream().noneMatch(this::eligible))continue;
            for(var face:hub.deck()){
                double distance=face.ray(origin,ray);
                if(distance<=nearest){nearest=distance;closest=hub;}
            }
        }
        return closest;
    }
    private boolean junctionClick(double x,double y){
        var hub=junctionAt(x,y);var id=hub==null?null:hub.node().id();long now=net.minecraft.Util.getMillis();
        boolean twice=id!=null&&id.equals(lastJunctionClick)&&now-junctionClickTime<=300&&Math.hypot(x-junctionClickX,y-junctionClickY)<=4*scale();
        lastJunctionClick=id;junctionClickX=x;junctionClickY=y;junctionClickTime=now;
        if(!twice)return false;
        lastJunctionClick=null;focusedJunction=id;selection.clear();
        for(var roadId:hub.cuts().keySet()){
            var road=CityEditor.surface(roadId);
            if(road!=null&&eligible(roadId))selection.put(roadId,road.version());
        }
        mode="路口";init();return true;
    }
    private void openInline(){
        if(!singleRoad())return;
        try{
            var road=inspected();var built=road.segment().edge().toll();
            var config=built==null?InlineStation.defaults(road.segment()):built.config();
            invalidate();draftId=UUID.randomUUID();mode="路内收费站";inlinePanel.openInline(config,road.ribbon().length()/2,built);
            status=built==null?"已按连续道路定位站中心；可点选路面或输入里程":"可调整整座收费站，预览后确认";init();
        }catch(IllegalArgumentException error){status=error.getMessage();init();}
    }
    void previewInline(){previewInline(false);}
    private void previewInline(boolean queue){
        try{if(!inlinePanel.editing())inlinePanel.meter();inlinePanel.config();batch(inlinePanel.editing()?"refitToll":"inlineToll",null,queue);}
        catch(IllegalArgumentException error){status=error instanceof NumberFormatException?"请检查里程、车道和通行尺寸":error.getMessage();}
    }
    private void openToll(){reset();railMode=false;curved=false;circular=false;mode="收费站";status="选择收费站 A 端";if(structure.excavated())structure=RoadGraph.Structure.AUTO;init();}
    void queueStation(){
        if(mode.equals("路内收费站")){previewInline(true);return;}
        if(start==null||end==null){status="请先放置收费站 A、B 两端";return;}
        prepare(true);init();
    }
    void buildStation(){if(prepared()&&!waiting)submit();}
    void stationCoordinates(){precise=true;init();}
    void cycleStationStructure(){structure=switch(structure){case AUTO->RoadGraph.Structure.GROUND;case GROUND->RoadGraph.Structure.ELEVATED;default->RoadGraph.Structure.AUTO;};invalidate();init();}
    void previewStation(){if(start==null||end==null){status="请先放置收费站 A、B 两端";return;}prepare();init();}
    void openStoredSign(CityEditor.Surface road,int index){
        invalidate();fixturePanel.open(new GantryPicking.Hit(road,index,null,null,null,0));mode=FixturePanel.MODE;
        status="拖动调整位置，预览后确认";init();
    }
    void openGantryProperties(GantryPicking.Hit hit){
        var shift=fixturePanel.shift;int rotation=fixturePanel.rotation;
        var words=fixturePanel.editedLegends();boolean hidden=fixturePanel.hidden();
        mode="龙门架";gantryPanel.select(hit.index());gantryPanel.edited(shift,rotation,words,hidden);init();
    }
    boolean editingFixture(){return mode.equals(FixturePanel.MODE);}
    void leaveFixture(){mode="框选";fixturePanel.hit=null;selection.clear();invalidate();status="点击设施或框选道路";init();}
    void previewFixture(String op,CompoundTag data){turnEdit=data;batch(op,null);init();}
    private boolean grabFixture(double x,double y){
        var cam=mc.gameRenderer.getMainCamera();var eye=cam.getPosition();
        var dir=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var hit=gantryAt(x,y);
        boolean editing=editingFixture();double distance=hit==null?Double.POSITIVE_INFINITY:hit.distance();
        if(mode.equals("框选")){
            var obstacle=pointing(x,y);double reach=obstacle==null?510:eye.distanceTo(obstacle)+.03;
            var end=eye.add(dir.scale(Math.min(reach,distance)));
            var decor=StreetDecorStore.client(mc.level).pick(eye,end);
            if(decor!=null){
                selection.clear();focusedJunction=null;invalidate();
                selectedDecor.begin(decor,x,y,eye.add(dir.scale(decor.hit(eye,end))).y);return true;
            }
            selectedDecor.clear();
        }
        if(editing&&fixturePanel.hit!=null){
            var shift=fixturePanel.shift;
            var foot=fixturePanel.hit.foot();
            var localEye=FacilityTransform.around(new Point3(eye.x-shift.x(),eye.y-shift.y(),eye.z-shift.z()),foot,-fixturePanel.rotation,new Point3(0,0,0));
            var localDir=FacilityTransform.rotateVector(new Point3(dir.x,dir.y,dir.z),-fixturePanel.rotation);
            double preview=GantryPicking.onTarget(fixturePanel.hit,new Vec3(localEye.x(),localEye.y(),localEye.z()),new Vec3(localDir.x(),localDir.y(),localDir.z()));
            var obstruction=pointing(x,y);
            boolean same=hit!=null&&hit.road()==fixturePanel.hit.road()&&hit.index()==fixturePanel.hit.index()&&
                (hit.gantry()||hit.key().equals(fixturePanel.hit.key()));
            if(Double.isFinite(preview)&&preview<=distance+.025&&(same||preview<=(obstruction==null?510:eye.distanceTo(obstruction)+.025))){
                hit=fixturePanel.hit;distance=preview;
            }
        }
        if(hit==null)return false;
        if(!editing||hit!=fixturePanel.hit){
            invalidate();selection.clear();focusedJunction=null;
            if(hit.gantry()){
                selection.put(hit.road().segment().edge().id(),hit.road().version());
            }else for(var id:hit.hub().cuts().keySet()){
                var road=CityEditor.surface(id);if(road!=null)selection.put(id,road.version());
            }
            fixturePanel.open(hit);mode=FixturePanel.MODE;status="拖动调整位置，预览后确认";init();
        }
        var at=eye.add(dir.scale(distance));fixturePanel.begin(x,y,new Point3(at.x,at.y,at.z));return true;
    }
    private boolean grabToll(double x,double y){
        var view=mc.gameRenderer.getMainCamera();var eye=view.getPosition();
        var ray=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var target=TollSelection.closest(eye,ray,510,this::eligible);if(target==null)return false;
        var obstacle=pointing(x,y);
        if(obstacle!=null&&eye.distanceTo(obstacle)+.04<target.distance()&&!TollSelection.ownCollision(target,obstacle))return false;
        var fixture=gantryAt(x,y);if(fixture!=null&&fixture.distance()<target.distance())return false;
        if(StreetDecorStore.client(mc.level).pick(eye,eye.add(ray.scale(target.distance())))!=null)return false;
        selectedDecor.clear();fixturePanel.hit=null;focusedJunction=null;selection.clear();
        selection.put(target.road().segment().edge().id(),target.road().version());openInline();return true;
    }
    private GantryPicking.Hit gantryAt(double x,double y){
        var view=mc.gameRenderer.getMainCamera();var eye=view.getPosition();var dir=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        // The sampled collision block around a lamp mast is wider than its tapered visual mesh.
        var block=mc.level.clip(new ContinuousCollision.FixtureRay(eye,eye.add(dir.scale(510)),camera));
        double reach=block.getType()==HitResult.Type.BLOCK?eye.distanceTo(block.getLocation()):510;
        var deck=ContinuousCollision.pick(mc.level,eye,dir,reach);
        var target=GantryPicking.closest(eye,dir,deck==null?reach:eye.distanceTo(deck)+.02,this::eligible);
        if(target==null)return null;
        var obstacle=pointing(x,y);
        return obstacle==null||eye.distanceTo(obstacle)+.03>=target.distance()||GantryPicking.ownCollision(target,obstacle)?target:null;
    }
    Point3 gantryHover(){return inView(lastMouseX,lastMouseY)?gantryStation(lastMouseX,lastMouseY):null;}
    Point3 gantryStation(double x,double y){
        var road=inspected();if(road==null)return null;
        var view=mc.gameRenderer.getMainCamera();var origin=view.getPosition();
        var ray=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var hit=pointing(x,y);double reach=hit==null?510:origin.distanceTo(hit)+.08;
        var hits=ContinuousCollision.roadHits(mc.level,origin,ray,reach,this::eligible);
        if(hits.isEmpty())return null;
        var picked=hits.get(0).id();
        if(!picked.equals(road.segment().edge().id())){
            if(!mode.equals("路内收费站")||!inlinePanel.contains(picked))return null;
            road=CityEditor.surface(picked);if(road==null)return null;
        }
        var at=origin.add(ray.scale(hits.get(0).distance()));
        return road.ribbon().station(Gantries.project(road.ribbon(),new Point3(at.x,at.y,at.z))).center();
    }
    private UUID templateNode;
    private boolean slipLeft;
    private List<SlipTurns.Choice> slipChoices=List.of();
    private SlipTurns.Choice slipChoice;
    private final PreviewTransfer previewTransfer=new PreviewTransfer();
    private boolean reviewingSlip,slipError,restoringSlip;
    void openSlip(){
        var hub=selectedHub();if(hub==null)return;
        focusedJunction=hub.node().id();templateNode=focusedJunction;
        selection.clear();for(var id:hub.cuts().keySet()){var road=CityEditor.surface(id);if(road!=null)selection.put(id,road.version());}
        mode="独立转弯车道";refreshSlip();
    }
    private void refreshSlip(){
        invalidate();slipChoice=null;slipError=false;restoringSlip=false;var hub=selectedHub();
        slipChoices=hub==null?List.of():SlipTurns.choices(hub,selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).map(CityEditor.Surface::segment).toList(),slipLeft);
        status=slipChoices.isEmpty()?"无可用近侧转向，驶出方向至少需要两条车道":"点击驶入、驶出方向预览转弯车道";init();
    }
    private void slipControls(){
        int r=right();control(18,96,149,26,slipLeft?"靠左行驶 · 左转":"靠右行驶 · 右转",true,()->{slipLeft=!slipLeft;refreshSlip();});
        int index=0;for(var choice:slipChoices)control(r+13,102+34*index++,190,26,choice.label(),choice.equals(slipChoice),()->{if(!waiting){slipChoice=choice;slipError=false;restoringSlip=false;batch("slip",null);init();}});
        if(selectedHub()!=null&&classicLaneGroup(selectedHub()))
            control(r+13,102+34*index++,190,26,"预览恢复普通路口",restoringSlip&&lanePreviewReady(),()->{
                if(!waiting){invalidate();slipChoice=null;slipError=false;restoringSlip=true;batch("restoreSlip",null);init();}
            });
        control(r+13,102+34*index+8,190,28,restoringSlip?"确认恢复普通路口":"确认转弯车道",true,this::submit).active=!waiting&&(batchToken!=null||queuedDraft!=null&&!reviewingSlip);
        toolbar(canvasWidth());
    }
    private Point3 ringCenter;
    private String ringRadius="20";
    private int ringLanes=1;
    private boolean ringLeft,ringRail;
    private UUID editRing;
    private final RingImpactList ringImpact=new RingImpactList();
    boolean selectedRing(){var s=inspected();return s!=null&&Roundabouts.ring(s.segment().edge().profile());}
    void openRoundabout(){
        var current=inspected();var group=selectedRing()?wholeSelection(selection):Map.<UUID,Long>of();
        reset();selection.clear();ringCenter=null;editRing=null;railMode=false;mode="环岛";status="在世界中点击环岛圆心";
        if(!group.isEmpty()){
            var parts=group.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull).map(CityEditor.Surface::segment).toList();
            try{
                ringCenter=Roundabouts.center(parts);var edge=current.segment().edge();editRing=edge.alignment();
                ringRadius=String.format(Locale.ROOT,"%.2f",Roundabouts.radius(parts,ringCenter));
                ringLanes=edge.profile().bands().size();ringLeft=Roundabouts.left(edge.profile());ringRail=edge.profile().id().endsWith("_rail");
                selection.putAll(group);status="修改环岛后可预览";
            }catch(IllegalArgumentException ex){mode="框选";selection.putAll(group);status=ex.getMessage();}
        }
        init();
    }
    private void previewRoundabout(){
        if(ringCenter==null)return;
        try{
            double radius=Double.parseDouble(ringRadius.trim());
            if(!Double.isFinite(radius)||radius<10||radius>48)throw new IllegalArgumentException("请输入 10–48 米的中心线半径");
            batch("roundabout",null);
        }catch(IllegalArgumentException bad){status="请输入 10–48 米的中心线半径";}
    }
    private void roundaboutControls(){
        int r=right();
        var radius=field(r+13,111,190,ringRadius,"环岛中心线半径");
        radius.setResponder(v->{ringRadius=v;invalidate();});
        control(r+13,151,190,26,ringLanes+" 条环道车道",false,()->{ringLanes=3-ringLanes;invalidate();init();});
        control(r+13,187,190,26,ringLeft?"左侧通行":"右侧通行",false,()->{ringLeft=!ringLeft;invalidate();init();}).active=editRing==null;
        control(r+13,223,190,26,ringRail?"外侧护栏 · 开":"外侧护栏 · 关",ringRail,()->{ringRail=!ringRail;invalidate();init();});
        control(r+13,270,190,26,"预览环岛",false,this::previewRoundabout).active=ringCenter!=null;
        control(r+13,310,190,28,editRing==null?"确认建造环岛":"确认修改环岛",true,this::submit).active=batchToken!=null;
        control(20,111,145,26,"重新选圆心",false,()->{ringCenter=null;invalidate();status="在世界中点击环岛圆心";init();}).active=editRing==null;
        ringImpact.controls(this,20,164);
        toolbar(canvasWidth());
    }
    void openSignals(){mode="路口信号";signalPanel.open();}
    void previewSignal(RoadJunctions.Hub hub,TrafficSignals value){
        selection.clear();for(var id:hub.cuts().keySet()){var road=CityEditor.surface(id);if(road!=null)selection.put(id,road.version());}
        turnEdit=new CompoundTag();turnEdit.putUUID("Node",hub.node().id());turnEdit.put("Signal",GraphStorage.signals(value));
        batch("signal",null);returnToWorld();
    }
    void applyTurn(RoadJunctions.Hub hub,RoadJunctions.Turn option,boolean allowed){
        if(hub==null){setMessage("请先框选连接路口的道路");return;}
        selection.clear();for(var id:hub.cuts().keySet()){var s=CityEditor.surface(id);if(s!=null)selection.put(id,s.version());}
        turnEdit=new CompoundTag();turnEdit.putUUID("Node",hub.node().id());turnEdit.putBoolean("Auto",option==null);
        if(option!=null){turnEdit.put("Turn",GraphStorage.turn(option.key()));turnEdit.putBoolean("Enabled",allowed);}
        batch("turn",null);returnToWorld();
    }
    private void toggleOneSide(RoadJunctions.Hub hub){
        selection.clear();for(var id:hub.cuts().keySet()){var s=CityEditor.surface(id);if(s!=null)selection.put(id,s.version());}
        turnEdit=new CompoundTag();turnEdit.putUUID("Node",hub.node().id());turnEdit.putBoolean("OneSide",!hub.node().oneSide());
        batch("turn",null);returnToWorld();
    }
    private void saveSelectedSection(){
        var surface=inspected();
        if(selection.size()!=1||surface==null||surface.version()!=selection.get(surface.segment().edge().id())){
            status="请重新选择一条道路";return;
        }
        profile=surface.segment().edge().profile();bandIndex=0;
        mode="横截面";propertyMessage="";naming=true;init();
    }
    void applyGantry(CompoundTag edit){
        if(waiting)return;
        if(!singleRoad()){status="请先选择一条道路";init();return;}
        gantryEdit=edit;batch("gantry",null);waiting=true;status="正在校验龙门架位置";init();
    }
    void returnToFacilities(){invalidate();mode="设施";init();}
    void returnToWorld(){mode="绘制";layerPanel=false;taperPanel.open=false;movingObjects=false;init();}
    void redraw(){init();}
    int logicalWidth(){return canvasWidth();}
    void setMessage(String message){status=message;}
    String message(){return status;}
    EditBox field(int x,int y,int w,String value,String title){
        var box=new EditBox(EditorStyle.font(),x,y,w,19,Component.literal(title));box.setMaxLength(100);box.setValue(value);return addRenderableWidget(box);
    }
    void positionFields(int mx,int my,int mw,int x,int y,int width,String title,String station,java.util.function.Consumer<String> save){
        var road=inspected();if(road==null)return;
        positionFields(road.ribbon(),mx,my,mw,x,y,width,title,station,save);
    }
    void positionFields(RoadRibbon path,int mx,int my,int mw,int x,int y,int width,String title,String station,java.util.function.Consumer<String> save){
        if(path==null)return;
        var meter=field(mx,my,mw,station,title);
        var coords=field(x,y,width,"","定位坐标 X Y Z");
        double initial;
        try{initial=Double.parseDouble(station);}catch(NumberFormatException e){initial=Double.NaN;}
        if(Double.isFinite(initial))coords.setValue(stationCoordinates(path,initial));
        boolean[] updating={false};
        meter.setResponder(value->{
            save.accept(value);if(updating[0])return;
            updating[0]=true;
            try{double m=Double.parseDouble(value);coords.setValue(Double.isFinite(m)?stationCoordinates(path,m):"");}
            catch(NumberFormatException ignored){coords.setValue("");}
            finally{updating[0]=false;}
            clearTaperPreview();
        });
        coords.setResponder(value->{
            if(updating[0])return;updating[0]=true;
            try{meter.setValue(String.format(Locale.ROOT,"%.3f",Gantries.project(path,JobPanel.point(value))));}
            catch(IllegalArgumentException ignored){meter.setValue("");}
            finally{updating[0]=false;}
            clearTaperPreview();
        });
    }
    private static String stationCoordinates(RoadRibbon path,double meter){
        var at=path.station(meter).center();
        return String.format(Locale.ROOT,"%.3f %.3f %.3f",at.x(),at.y(),at.z());
    }
    void applyBoundary(BoundaryMesh.Policy value,Double from,Double to){
        var old=editLeft?leftBoundary:rightBoundary;
        var newRule=from==null?new BoundaryMesh.Policy(value.mode(),value.reach(),value.height(),value.material(),old.ranges()):old.paint(from,to,value);
        if(editLeft)leftBoundary=newRule;else rightBoundary=newRule;
        if(!selection.isEmpty()&&draft==null){
            boundaryEdit=new CompoundTag();boundaryEdit.put("Rule",GraphStorage.policy(value));boundaryEdit.putBoolean("Left",editLeft);boundaryEdit.putBoolean("TerrainWork",terrainWork);
            if(from!=null){boundaryEdit.putDouble("FromMeters",from);boundaryEdit.putDouble("ToMeters",to);}
            batch("boundary",null);
        }else{invalidate();if(end!=null)prepare();else status="边界设置已应用至新路段";}
        returnToWorld();
    }
    private static final int H=506;
    private float scale(){return (float)height/H;}
    private int canvasWidth(){return Math.round(width/scale());}
    private int right(){return canvasWidth()-227;}
    CrossSection draftProfile(){if(rampTool)return freeRamp.state.profile();var selected=drawingProfile==null?profile:drawingProfile;return selected;}
    private boolean drawingJobReady(){return drawingJobPreview&&queuedDraft!=null&&terrainPreview!=null&&terrainPreview.getString("Phase").equals("REVIEW");}
    boolean prepared(){return token!=null||batchToken!=null||freeRamp.active()&&freeRamp.jobReady||drawingJobReady();}
    boolean busy(){return waiting;}
    private static final java.util.concurrent.atomic.AtomicLong REQUEST_SEQUENCE=new java.util.concurrent.atomic.AtomicLong();
    private long request=REQUEST_SEQUENCE.incrementAndGet();
    private long nextRequest(){return request=REQUEST_SEQUENCE.incrementAndGet();}
    RoadRibbon draft;
    private RoadRibbon lastPaintedDraft;private CrossSection lastPaintedProfile;private List<RoadPaint.Strip> cachedPaint=List.of();
    List<RoadPaint.Strip> draftMarkings(){
        if(mode.equals("收费站"))return List.of();
        var p=draftProfile();if(draft!=lastPaintedDraft||p!=lastPaintedProfile){cachedPaint=RoadPaint.previewStrips(draft,p);lastPaintedDraft=draft;lastPaintedProfile=p;}return cachedPaint;
    }

    EditorScreen(Minecraft mc) {
        super(Component.literal("城市道路编辑器"));
        this.mc=mc;
        bodyLease=EditorBodyGuard.acquire(mc);
        previous=mc.getCameraEntity();
        oldView=mc.options.getCameraType();
        oldHud=mc.options.hideGui;
        pivot=mc.player.position();
        yaw=mc.player.getYRot();
        camera=new Marker(net.minecraft.world.entity.EntityType.MARKER,mc.level);
        updateCamera();
        mc.setCameraEntity(camera);
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.options.hideGui=true;
    }
    private int rightPanelBottom,selectionPanelBottom,libraryBottom;
    int rightPanelHeight(int top){return rightPanelBottom-top;}
    private int widgetBottom(int left,int right,int firstY,int lastY,int minimum){
        int bottom=minimum;
        for(var child:children())if(child instanceof AbstractWidget widget && widget.visible &&
                widget.getX()>=left && widget.getX()+widget.getWidth()<=right &&
                widget.getY()>=firstY && widget.getY()<lastY)
            bottom=Math.max(bottom,widget.getY()+widget.getHeight());
        return bottom;
    }
    @Override protected void init(){
        buildControls();
        int r=right(),w=canvasWidth();
        int content=widgetBottom(r,w,48,459,80);
        if(mode.equals("自动立交")&&!placeTemplate&&!styleList)content=Math.max(content,439);
        if(junctionChild && !terrainDialog && !bridgePanel && !snapPanel && !precise && !naming &&
                (drawingHud() || Set.of("环岛","独立转弯车道","路口信号","逐车道连接图").contains(mode))){
            int x=mode.equals("逐车道连接图")?w-205:r+13;
            if(content+38<=459){
                control(x,content+6,mode.equals("逐车道连接图")?180:190,24,"‹ 返回路口",false,this::backToJunction);
                content+=30;
            }else{
                // An expanded height editor occupies the final row. Share its title row.
                for(var child:children())if(child instanceof Button b && b.getX()==r+11 && b.getY()==51)b.setWidth(107);
                control(r+122,51,81,25,"‹ 返回路口",false,this::backToJunction);
            }
        }
        rightPanelBottom=Math.min(459,content+8);
        selectionPanelBottom=widgetBottom(10,177,182,459,200)+8;
        libraryBottom=widgetBottom(10,177,48,catalog.isEmpty()?182:459,libraryClosed?75:171)+8;
    }
    private void buildControls() {
        clearWidgets();clearanceBox=null;
        if(helpPanel){helpControls();return;}
        if(terrainDialog){terrainControls();return;}
        if(parking()){parkingPanel.controls();control(canvasWidth()-34,4,29,27,"×",false,this::onClose);toolbar(canvasWidth());return;}
        if(mode.equals("植树")){plantingPanel.controls();control(canvasWidth()-34,4,29,27,"×",false,this::onClose);toolbar(canvasWidth());return;}
        if(mode.equals("标线")){markingPanel.controls();control(canvasWidth()-34,4,29,27,"×",false,this::onClose);toolbar(canvasWidth());return;}
        if(mode.equals("逐车道连接图")){laneConnections.controls();return;}
        if(mode.equals("施工任务")){jobPanel.controls();return;}
        if(mode.equals("独立转弯车道")&&!terrainDialog){slipControls();return;}
        if(mode.equals("环岛")&&!terrainDialog){roundaboutControls();return;}
        if(editingDecor()){selectedDecor.controls();return;}
        if(editingFixture()){fixturePanel.controls();return;}
        if(mode.equals("龙门架")){gantryPanel.controls();return;}
        if(bridgePanel){bridgeControls();return;}
        if(precise){preciseControls();return;}
        if(snapPanel){snapControls();return;}
        if(naming){nameControls();return;}
        if(mode.equals("横截面")){sectionControls();return;}
        if(freeRamp.active()){freeRamp.controls();return;}
        if(mode.equals("边界 / 地形")){boundaryPanel.controls();return;}
        int r=right(),w=canvasWidth();
        control(r-90,51,83,26,"视角 "+Math.floorMod(Math.round(yaw),360)+"°",false,()->{yaw=(yaw+15)%360;updateCamera();init();});
        control(w-34,4,29,27,"×",false,this::onClose);
        if(designScreen()){designControls(r);toolbar(w);return;}
        if(speedPanel&&mode.equals("框选")){roadPropertyControls();toolbar(w);return;}
        if(mode.equals("路口信号"))signalPanel.controls(r);else if(mode.equals("收费站"))tollPanel.controls(r);else if(mode.equals("路内收费站"))inlinePanel.controls(r);else {
        control(14,51,158,28,libraryClosed?"道路库  ▸":"道路库  ▾",false,()->{libraryClosed=!libraryClosed;init();});

        if(!libraryClosed&&!rampTool){
            control(21,88,68,28,"普通",!railMode&&libraryGroup.equals("普通"),()->catalog("普通"));
            control(96,88,68,28,"高速",!railMode&&libraryGroup.equals("高速"),()->catalog("高速"));
            control(21,122,68,28,"铁路",railMode,()->{catalog="";mode="绘制";railMode=true;reset();status="点击实轨选择整段 · Shift 可手选机械动力端点";init();}).active=com.sora.splineroads.rail.RailSelection.available();
            control(96,122,68,28,"预设",!railMode&&(libraryGroup.equals("自定义")),()->catalog("自定义"));

            if(!catalog.isEmpty())catalogControls();
        }
        control(r+11,51,193,28,movingObjects?"平移所选道路":taperPanel.open?"主路车道合流":layerPanel?"多层选择":mode.equals("节点")?"节点属性":propertiesClosed?"绘制属性  ▸":"绘制属性  ▾",false,()->{propertiesClosed=!propertiesClosed;init();});
        if(!propertiesClosed&&movingObjects){
            var offset=field(r+13,115,190,moveOffset,"平移 X Y Z");
            offset.setResponder(value->{moveOffset=value;invalidate();});
            control(r+13,158,188,27,"预览平移",true,()->{
                try{var delta=JobPanel.point(offset.getValue());if(delta.distance(new Point3(0,0,0))==0)throw new IllegalArgumentException("请输入平移距离");batch("move",delta);}
                catch(IllegalArgumentException error){status="请填写 X Y Z 的平移距离";}
            });
            control(r+13,208,188,27,"确认变更",true,this::submit).active=batchToken!=null&&!waiting;
        }
        if(!propertiesClosed&&taperPanel.open)taperPanel.controls(r);
        if(!propertiesClosed&&layerPanel)layerControls(r);
        if(!propertiesClosed&&!movingObjects&&!layerPanel&&!taperPanel.open&&railMode){railControls(r);}
        if(!propertiesClosed&&!movingObjects&&!layerPanel&&!taperPanel.open&&!railMode&&!rampTool){
            control(r+13,108,190,27,constrainedParallel()?"线型 · 跟随参考道路":circular?"三点圆弧":curved?"自由曲线":"直线",false,()->{
                if(waiting)return;if(!curved)curved=true;else if(!circular)circular=true;else{curved=false;circular=false;}reset();init();
            }).alignLeft().active=!constrainedParallel();
            control(r+13,161,90,27,fixedY==null?String.format(Locale.ROOT,"%+.1f m",relativeHeight):String.format(Locale.ROOT,"Y %.2f",fixedY),false,()->{showClearance=structureMenu||!showClearance;structureMenu=false;init();});
            control(r+108,161,95,27,structureSummary(),false,()->{showClearance=true;structureMenu=true;init();});
            if(showClearance)control(r+108,139,95,20,"退出高度 / 结构",false,this::closeHeightSettings);
            control(r+13,214,190,27,snapSummary(),false,()->{snapPanel=true;init();}).alignLeft();
            control(r+13,267,190,27,"自适应边界",false,this::openBoundaries).alignLeft();
            control(r+13,312,90,28,batchToken!=null||nodeReview.active()?"确认变更":"建造",true,this::submit).active=(token!=null||batchToken!=null||queuedDraft!=null&&(!nodeReview.active()||nodeReview.ready())&&(!drawingJobPreview||drawingJobReady()))&&!waiting;
            control(r+111,312,92,28,"取消",false,()->{if(!waiting){reset();init();}});
            if(!rampTool&&mode.equals("绘制")&&!showClearance){
                control(r+13,353,90,24,"水平",levelLocked,this::toggleLevel).active=!waiting&&!constrainedParallel();
                control(r+111,353,92,24,"端点坐标",false,()->{precise=true;init();}).active=!waiting&&!constrainedParallel();
                control(r+13,383,190,24,"正方向校准 · "+(cardinalStraight?"开":"关"),cardinalStraight&&!curved,this::toggleCardinalStraight).active=!waiting&&!curved&&!constrainedParallel();
                if(accessDraft!=null&&DrawnAccess.singleLane(accessDraft.profile())){
                    var flow=accessDraft.backwards()?TrafficDirections.reversed(accessDraft.profile().oneWayFlow()):accessDraft.profile().oneWayFlow();
                    boolean leavingGround=accessDraft.targetAtStart()==(accessDraft.profile().oneWayFlow()==CrossSection.Flow.REVERSE);
                    String direction=flow==CrossSection.Flow.FORWARD?"正向":"反向";
                    control(r+13,413,190,24,"地面"+(leavingGround?"汇出":"汇入")+" · "+direction+(accessGroundFlow==CrossSection.Flow.NONE?" (自动)":""),
                            accessGroundFlow!=CrossSection.Flow.NONE,this::cycleAccessDirection).active=!waiting;
                }
            }
            if(showClearance&&structureMenu)structureChoices(r);
            else if(showClearance){
                clearanceBox=new EditBox(EditorStyle.font(),r+88,358,114,19,Component.literal("净空"));
                clearanceBox.setMaxLength(12);clearanceBox.setValue(railMode?railClearance:clearance);
                clearanceBox.setResponder(s->{if(railMode)railClearance=s;else clearance=s;invalidate();if(end!=null)prepare();});
                addRenderableWidget(clearanceBox);
                {
                    var y=field(r+13,385,77,heightInput==null?String.format(Locale.ROOT,"%.2f",referenceY()):heightInput,"整段路面 Y");
                    y.setResponder(v->heightInput=v);
                    control(r+94,383,54,24,"锁定 Y",false,()->{
                        try{applyHeight(Double.parseDouble(y.getValue()));}catch(NumberFormatException invalid){status="请输入世界 Y 坐标";}
                    });
                    control(r+151,383,51,24,"随地形",fixedY==null,()->{levelLocked=levelFromFirst=heightSnap=pickingHeight=false;fixedY=null;heightInput=null;status="后续落点跟随地形";init();});
                    control(r+13,412,45,22,"−1 m",false,()->applyHeight(referenceY()-1));
                    control(r+62,412,45,22,"+1 m",false,()->applyHeight(referenceY()+1));
                    control(r+111,412,91,22,"精确坐标",false,()->{precise=true;init();}).active=!constrainedParallel();
                    control(r+13,437,89,20,"地形偏移 −1",false,()->{levelLocked=levelFromFirst=heightSnap=pickingHeight=false;fixedY=null;heightInput=null;relativeHeight--;init();});
                    control(r+111,437,91,20,"地形偏移 +1",false,()->{levelLocked=levelFromFirst=heightSnap=pickingHeight=false;fixedY=null;heightInput=null;relativeHeight++;init();});
                }
            }
        }
        }
        toolbar(w);
        if(catalog.isEmpty()&&(mode.equals("框选")||mode.equals("节点")))selectionControls();
    }
    void toolbar(int w){
        String[] names=secondPage?new String[]{"设施","标线",ParkingPanel.NAME,"植树","施工任务","撤销","重做"}:
            new String[]{"绘制","路口","匝道","自动立交","选择","横截面","边界 / 地形","节点"};
        int bw=(w-66)/8;
        control(5,469,23,29,"‹",false,()->{secondPage=!secondPage;init();});
        control(w-29,469,23,29,"›",false,()->{secondPage=!secondPage;init();});
        for(int i=0;i<names.length;i++){
            String name=names[i];boolean active=name.equals("匝道")?rampTool:name.equals("选择")?mode.equals("框选"):name.equals(mode)&&!rampTool;
            control(33+i*bw,469,bw-3,29,name,active,()->navigate(name)).tool(!secondPage||name.equals("设施")||name.equals("标线")||name.equals(ParkingPanel.NAME)||name.equals("植树")?name:"");
        }
        if(drawingHud()){
            control(w-221,5,47,25,"帮助",helpPanel,()->{helpPanel=!helpPanel;helpPage=freeRamp.active()?0:3;init();});
            control(w-170,5,27,25,"−",false,()->cameraSpeed(-1)).active=cameraSpeed>0;
            control(w-141,5,70,25,"移速 ×"+new java.text.DecimalFormat("0.##").format(CAMERA_SPEEDS[cameraSpeed]),false,()->{cameraSpeed=2;init();});
            control(w-69,5,27,25,"+",false,()->cameraSpeed(1)).active=cameraSpeed+1<CAMERA_SPEEDS.length;
        }
    }
    private void navigate(String name){
        junctionChild=false;
        if(waiting)return;
        if(name.equals("撤销")||name.equals("重做")){history(name.equals("撤销"));return;}
        if(name.equals("施工任务")){openJobs();return;}
        if(rampTool){profile=basicProfile;}
        boolean enteringRamp=name.equals("匝道");
        reset();speedPanel=false;rampTool=enteringRamp;railMode=false;layerPanel=false;taperPanel.open=false;movingObjects=false;
        catalog="";lastJunctionClick=null;showHistory=false;showClearance=false;
        if(enteringRamp){
            basicProfile=profile;profile=FreeRampSession.standardProfile(1);
            mode="绘制";libraryGroup="匝道";curved=false;circular=false;relativeHeight=0;structure=RoadGraph.Structure.AUTO;
            freeRamp.begin();
        }else if(name.equals("边界 / 地形")){openBoundaries();return;}
        else{
            mode=name.equals("选择")?"框选":name;
            if(parking()){selection.clear();parkingPanel.clear();}
            if(name.equals("植树")){selection.clear();plantingPanel.clear();status="左键绘制区域顶点 · 右键撤回上一点";}
            if(name.equals("标线")){selection.clear();markingPanel.clear();status="按住左键拖框，只选同一根车道分界线的一段";}
            if(name.equals("自动立交")){styleList=templateRoadPanel=false;selection.clear();resetPairs();templateCenter=null;status=placeTemplate?"点选模板中心":interchangeSelectionHint();}
            if(name.equals("绘制"))libraryGroup="普通";
        }
        init();
    }
    private void junctionChild(Runnable open){
        parentRoads.clear();parentRoads.putAll(selection);parentJunction=focusedJunction;junctionChild=true;open.run();
    }
    private void backToJunction(){
        invalidate();waiting=false;junctionChild=false;taperPanel.open=false;terrainDialog=false;showClearance=structureMenu=layerPanel=false;
        mode="路口";selection.clear();
        for(var id:parentRoads.keySet()){var surface=CityEditor.surface(id);if(surface!=null)selection.put(id,surface.version());}
        focusedJunction=parentJunction;status="点选路口中心或一条接入道路";init();
    }
    void laneDraftChanged(){invalidate();status="连接已更改，预览后可保存";init();}
    void previewLaneRules(Map<RoadGraph.TurnKey,Boolean> changes){
        var hub=selectedHub();if(reviewingSlip||hub==null||changes.isEmpty()&&!classicLaneGroup(hub))return;
        if(lanePreviewReady()){submit();return;}
        selection.clear();for(var id:hub.cuts().keySet()){var surface=CityEditor.surface(id);if(surface!=null)selection.put(id,surface.version());}
        turnEdit=new CompoundTag();turnEdit.putUUID("Node",hub.node().id());
        var rows=new net.minecraft.nbt.ListTag();
        changes.forEach((key,value)->{var row=GraphStorage.turn(key);row.putBoolean("Enabled",value);rows.add(row);});
        turnEdit.put("Turns",rows);batch("turn",null);
    }
    boolean classicLaneGroup(RoadJunctions.Hub hub){
        if(hub==null||hub.cuts().isEmpty())return false;
        var first=CityEditor.surface(hub.cuts().keySet().iterator().next());
        if(first==null||first.segment().edge().form()==null)return false;
        var group=first.segment().edge().form();
        return group.kind()==RoadForm.Kind.CLASSIC_ARM&&hub.cuts().keySet().stream().allMatch(id->{
            var road=CityEditor.surface(id);return road!=null&&road.segment().edge().form()!=null&&group.group().equals(road.segment().edge().form().group());
        });
    }
    boolean lanePreviewReady(){return batchToken!=null||queuedDraft!=null&&!reviewingSlip;}
    private void streetDecorClick(double x,double y){
        var end=pointing(x,y);
        var msg=EditorNetwork.message("streetDecor");
        if(removingDecor){
            var cameraView=mc.gameRenderer.getMainCamera();var eye=cameraView.getPosition();
            var ray=cameraView.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
            var hit=StreetDecorStore.client(mc.level).pick(eye,eye.add(ray.scale(end==null?510:eye.distanceTo(end)+.05)));
            if(hit==null){status="光标处没有可移除的装饰设施";return;}
            msg.putUUID("Remove",hit.id);
        }else{
            if(decorPreview==null){status="请点击已载入的地面或路面";return;}
            if(decorKind==StreetDecor.Kind.CUSTOM)msg.putString("Model",modelId);
            if(decorKind==StreetDecor.Kind.BOOM_GATE){msg.putString("GateMode",gateMode.name());msg.putString("GateTravel",gateTravel.name());}
            msg.putString("Kind",decorKind.name());msg.putInt("Rotation",decorRotation);
            msg.put("Foot",GraphStorage.point(decorPreview.foot));
        }
        msg.putLong("Request",nextRequest());waiting=true;EditorNetwork.send(msg);
    }
    private void designControls(int r){
        if(blockMode()){
            control(r+13,100,190,26,blockTool.snapping?"吸附表面 · 开":"吸附表面 · 关",blockTool.snapping,()->{blockTool.toggleSnap();init();});
            control(r+13,132,190,26,"旋转 90°",false,()->blockTool.rotate(1));
            control(r+13,164,190,26,blockTool.removing?"切换为放置":"拆除贴面装饰",blockTool.removing,()->{blockTool.removing=!blockTool.removing;blockTool.clear();init();});
            control(r+13,196,91,26,"撤销装饰",false,()->blockTool.history(true));
            control(r+112,196,91,26,"重做装饰",false,()->blockTool.history(false));
            if(mc.player.isCreative()){
                var source=field(r+13,229,190,blockTool.registryId,"方块注册名");source.setMaxLength(256);
                source.setHint(Component.literal("手持方块 / 输入注册名"));source.setResponder(blockTool::registry);
            }
            control(r+13,mc.player.isCreative()?256:228,190,26,"‹ 返回设施",false,this::returnToFacilities);return;
        }
        if(modelMenu()){
            var catalog=com.sora.splineroads.editor.models.FacilityCatalog.current();
            var models=List.copyOf(catalog.byId().values());int pages=Math.max(1,(models.size()+7)/8);
            modelPage=Math.min(modelPage,pages-1);
            for(int i=modelPage*8;i<Math.min(models.size(),(modelPage+1)*8);i++){
                var model=models.get(i);String title=model.name;
                if(models.stream().filter(m->m.name.equals(model.name)).count()>1)title+=" · "+model.source;
                control(r+13,91+i%8*32,190,26,title,model.id.equals(modelId),()->{
                    modelId=model.id;decorKind=StreetDecor.Kind.CUSTOM;mode="其他设施";removingDecor=false;decorHeight=null;decorPreview=null;
                    status=model.name+" · "+facilityMoveHint();init();
                });
            }
            if(pages>1){
                control(r+13,350,91,26,"‹ 上一页",false,()->{modelPage--;init();}).active=modelPage>0;
                control(r+112,350,91,26,"下一页 ›",false,()->{modelPage++;init();}).active=modelPage+1<pages;
            }
            control(r+13,384,190,26,"重新读取模型",false,()->{com.sora.splineroads.editor.models.FacilityCatalog.reload();init();});
            control(r+13,416,190,26,"‹ 返回其他设施",false,()->{mode="其他设施";init();});return;
        }
        if(decorMode()){
            int cell=0;
            for(var kind:StreetDecor.Kind.FURNITURE){
                control(r+13+(cell%2)*99,91+(cell/2)*32,91,26,kind.label,!removingDecor&&kind==decorKind,()->{decorKind=kind;removingDecor=false;decorPreview=null;decorHeight=null;status=facilityMoveHint()+" · "+decorUseHint(kind);init();}).active=!waiting;
                cell++;
            }
            control(r+13,91+(cell/2)*32,190,26,"自定义",!removingDecor&&decorKind==StreetDecor.Kind.CUSTOM,()->{
                mode="自定义设施";decorPreview=null;modelPage=0;init();
            }).active=!waiting;
            int y=97+(cell/2+1)*32;
            if(decorKind==StreetDecor.Kind.BOOM_GATE){
                boolean auto=gateMode==BoomGate.Mode.NEARBY;
                if(auto)control(r+141,y,62,25,gateTravel.label,false,()->{
                    gateTravel=gateTravel.next();status="箭头表示允许通行的方向";init();
                });
                control(r+13,y,auto?124:190,25,"道闸 · "+gateMode.label,false,()->{gateMode=gateMode.next();status=gateMode.label;init();});
                y+=29;
            }
            control(r+13,y,91,26,"↶ 15°",false,()->{decorRotation=(decorRotation+23)%24;decorPreview=null;init();});
            control(r+112,y,91,26,"15° ↷",false,()->{decorRotation=(decorRotation+1)%24;decorPreview=null;init();});
            control(r+13,y+36,190,26,facilitySnapLabel(),facilitySnap,()->{toggleFacilitySnap();status=facilityMoveHint();init();});
            control(r+13,y+72,190,26,"移除设施",removingDecor,()->{removingDecor=!removingDecor;decorPreview=null;init();}).active=!waiting;
            control(r+13,y+108,190,26,"‹ 返回设施",false,this::returnToFacilities).active=!waiting;
            return;
        }
        if(mode.equals("设施")){
            control(r+13,91,190,27,"龙门架 / 指路牌",false,()->{mode="龙门架";gantryPanel.select(0);}).active=singleRoad();
            control(r+13,127,190,27,"独立收费站",false,this::openToll);
            control(r+13,164,190,27,"路内收费站",false,this::openInline).active=singleRoad();
            control(r+13,201,190,27,"其他设施",false,()->{mode="其他设施";removingDecor=false;decorPreview=null;status=facilityMoveHint()+" · "+decorUseHint(decorKind);init();});
            control(r+13,238,190,27,SurfaceBlockTool.NAME,false,()->{mode=SurfaceBlockTool.NAME;blockTool.clear();init();});return;
        }
        if(mode.equals("路口")){
            var hub=selectedHub();
            control(r+13,91,190,26,selectedRing()?"编辑环岛":"环岛",false,()->junctionChild(this::openRoundabout));
            control(r+13,125,190,26,"独立近侧转弯",false,()->junctionChild(this::openSlip)).active=hub!=null;
            control(r+13,159,190,26,"路口信号",false,()->junctionChild(this::openSignals)).active=hub!=null;
            control(r+13,193,190,25,"自动生成车道连接",false,()->junctionChild(()->applyTurn(hub,null,false))).active=hub!=null;
            control(r+13,261,190,25,hub!=null&&hub.node().oneSide()?"恢复全向路口":"设为单边路口",false,()->junctionChild(()->toggleOneSide(hub))).active=hub!=null&&(hub.cuts().size()==3||hub.node().oneSide());
            control(r+13,227,190,26,"逐车道连接图",false,()->junctionChild(()->{laneConnections.open();mode="逐车道连接图";init();})).active=hub!=null;
            return;
        }
        if(templateRoadPanel&&placeTemplate){
            var selected=selectedTemplateRoad();var options=templateOptions().get(selected.id());
            boolean derivedLower=DiamondLayout.matches(interchangeStyle)&&selected.id().equals("main_2");
            control(r+13,88,190,27,selected.label(),true,()->{
                var roads=InterchangeLayout.mainRoads(interchangeStyle);
                templateRoad=roads.get((roads.indexOf(selected)+1)%roads.size()).id();init();
            }).active=!waiting;
            control(r+13,137,190,28,"道路类型 · "+(options.roadClass()==CrossSection.RoadClass.HIGHWAY?"高速":"普通道路"),false,()->{
                var type=options.roadClass()==CrossSection.RoadClass.HIGHWAY?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY;
                updateTemplateRoad(new InterchangeLayout.Options(options.lanes(),type,options.divider(),type==CrossSection.RoadClass.ORDINARY,options.walk(),options.cycle()));
            }).active=!waiting&&!derivedLower;
            control(r+13,174,190,28,"双向共 "+options.lanes()+" 车道",false,()->{
                updateTemplateRoad(new InterchangeLayout.Options(options.lanes()==8?2:options.lanes()+2,options.roadClass(),options.divider(),options.lights(),options.walk(),options.cycle()));
            }).active=!waiting&&!derivedLower;
            control(r+13,223,190,28,"中央分隔 · "+options.divider().label,false,()->{
                var choices=InterchangeLayout.Divider.values();
                updateTemplateRoad(new InterchangeLayout.Options(options.lanes(),options.roadClass(),choices[(options.divider().ordinal()+1)%choices.length],options.lights(),options.walk(),options.cycle()));
            }).active=!waiting&&!derivedLower;
            control(r+13,260,190,28,"路灯 · "+(options.lights()?"开":"关"),options.lights(),()->{
                updateTemplateRoad(new InterchangeLayout.Options(options.lanes(),options.roadClass(),options.divider(),!options.lights(),options.walk(),options.cycle()));
            }).active=!waiting;
            if(interchangeStyle.supportsSlowRoads(true)){
                control(r+13,297,92,26,"人行道",options.walk(),()->updateTemplateRoad(new InterchangeLayout.Options(
                        options.lanes(),options.roadClass(),options.divider(),options.lights(),!options.walk(),options.cycle()))).active=!waiting;
                control(r+110,297,93,26,"非机动车道",options.cycle(),()->updateTemplateRoad(new InterchangeLayout.Options(
                        options.lanes(),options.roadClass(),options.divider(),options.lights(),options.walk(),!options.cycle()))).active=!waiting;
            }
            control(r+13,337,190,26,"‹ 返回立交",false,()->{templateRoadPanel=false;init();});
            return;
        }
        if(styleList){
            int y=88;
            for(var choice:interchangeChoices()){
                control(r+13,y,190,24,interchangeLabel(choice),choice==interchangeStyle,()->{
                    styleList=false;
                    if(choice!=interchangeStyle){interchangeStyle=choice;loopMask=choice.defaultLoops();}
                    designPreview();
                });
                y+=27;
            }
            control(r+13,y+3,190,24,"返回",false,()->{styleList=false;init();});
            return;
        }
        ringImpact.controls(this,15,336);
        control(r+13,88,190,25,placeTemplate?"B · 模板放置":"A · 既有主路",true,()->{invalidate();placeTemplate=!placeTemplate;if(!placeTemplate&&interchangeStyle==InterchangeLayout.Style.DIAMOND)interchangeStyle=InterchangeLayout.Style.SPUI;templateRoadPanel=false;templateCenter=null;selection.clear();resetPairs();status=placeTemplate?"点选模板中心 · 高架与横向道路参数可独立调整":interchangeSelectionHint();init();}).active=!waiting;
        control(r+13,121,92,25,arms+" 向立交",false,()->{arms=arms==6||arms==4&&selectedSlowRoad()?3:arms+1;resetPairs();interchangeStyle=arms==4&&!placeTemplate?InterchangeLayout.Style.SPUI:interchangeChoices().get(0);invalidate();init();});
        control(r+110,121,93,25,"样式列表",false,()->{styleList=true;init();});
        control(r+13,154,190,25,interchangeLabel(interchangeStyle),false,()->{var styles=interchangeChoices();interchangeStyle=styles.get((styles.indexOf(interchangeStyle)+1)%styles.size());loopMask=interchangeStyle.defaultLoops();invalidate();status=interchangeSelectionHint();init();});
        control(r+13,188,92,25,placeTemplate?"旋转 "+templateAngle+"°":existingDiamond()?"自动识别上下层":"调换配对",false,()->{if(placeTemplate)templateAngle=(templateAngle+15)%360;else{int b=(swapArm+1)%arms;int previous=portMap[swapArm];portMap[swapArm]=portMap[b];portMap[b]=previous;}designPreview();}).active=!existingDiamond();
        control(r+110,188,93,25,"镜像",mirrored,()->{mirrored=!mirrored;designPreview();}).active=!existingDiamond();
        if(!placeTemplate)control(r+13,222,92,25,existingDiamond()?"沿用下层路口":"路臂 "+(swapArm+1)+" ↔ "+((swapArm+1)%arms+1),false,()->{swapArm=(swapArm+1)%arms;init();}).active=!existingDiamond();
        control(placeTemplate?r+13:r+110,222,placeTemplate?190:93,25,"预览",false,this::designPreview).active=!inspectionRequested&&!waiting;
        control(r+13,256,190,25,"确认建造",true,()->{if(batchToken!=null)submit();else batch("interchange",null,true);}).active=!waiting&&(inspectionClear||batchToken!=null);
        if(!issues.isEmpty())control(r+13,321,190,24,"查看冲突 "+(issueIndex+1)+" / "+issues.size(),false,()->{
            conflictAt=issues.get(issueIndex);pivot=new Vec3(conflictAt.x(),conflictAt.y(),conflictAt.z());updateCamera();status=reasons.get(issueIndex);issueIndex=(issueIndex+1)%issues.size();init();
        });
        if(existingDiamond()){
            var range=field(r+13,378,190,diamondRange,"立交范围（米）");
            range.setResponder(value->{diamondRange=value;invalidate();});
        }else if(!placeTemplate){
            control(r+13,378,190,23,"自动调整端点 · "+(adjustEndpoints?"开":"关"),adjustEndpoints,()->{adjustEndpoints=!adjustEndpoints;designPreview();});
            control(r+13,405,190,23,"允许自动降低标高 · "+(allowLowering?"开":"关"),allowLowering,()->{allowLowering=!allowLowering;designPreview();});
        }else control(r+13,378,190,25,"主路参数 · "+InterchangeLayout.mainRoads(interchangeStyle).size()+" 条独立设置",false,()->{templateRoadPanel=true;init();}).active=!waiting;
        if(interchangeStyle.selectableLoops()){
            var masks=List.of(5,10,3,6,12,9);var ports=List.of("东南","西南","西北","东北");var labels=new ArrayList<String>();
            for(int i=0;i<ports.size();i++)if((loopMask&(1<<i))!=0)labels.add(ports.get(i));
            control(r+13,348,190,24,"模板回环象限 · "+String.join("、",labels),false,()->{loopMask=masks.get((masks.indexOf(loopMask)+1)%masks.size());designPreview();});
        }
        if(interchangeStyle==InterchangeLayout.Style.DOUBLE_TRUMPET)control(r+13,348,190,24,"连接段双向收费",trumpetToll,()->{trumpetToll=!trumpetToll;designPreview();});
        control(r+13,289,190,24,"重新选点",false,this::clearDesignPlacement).active=!waiting;
    }
    private void clearDesignPlacement(){
        invalidate();selection.clear();templateCenter=null;
        status=placeTemplate?"点选新的模板中心":interchangeSelectionHint();init();
    }
    private void designPreview(){
        if(waiting)return;
        if(placeTemplate?templateCenter!=null:selection.size()>=2)batch("interchange",null);else invalidate();
        init();
    }
    private void selectionControls(){
            var picked=inspected();boolean grouped=picked!=null&&picked.segment().edge().interchange()!=null;
            control(14,202,48,26,grouped?"整组复制":"复制",false,this::copySelection);
            control(67,202,48,26,grouped?"整组平移":"平移",movingObjects,()->{invalidate();movingObjects=true;layerPanel=false;taperPanel.open=false;propertiesClosed=false;init();}).active=!selection.isEmpty();
            control(120,202,49,26,grouped?"整组拆除":"拆除",false,()->batch("delete",null));
            boolean rampPiece=selection.size()==1&&picked!=null&&picked.segment().edge().interchange()!=null&&picked.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP;
            control(14,235,74,26,rampPiece?"拆此转向":"中点分割",false,()->batch(rampPiece?"deleteTurn":"split",null));
            boolean lockedSection=lockedRampSectionSelection();
            var applySection=control(95,235,74,26,lockedSection?"断面固定":"应用断面",false,()->batch("profile",null));
            applySection.active=!lockedSection;
            if(lockedSection)applySection.setTooltip(Tooltip.create(Component.literal("该匝道的汇出或汇入方式固定使用单车道无应急带断面")));
            boolean railway=selection.size()==1&&picked!=null&&!picked.segment().edge().rail().sources().isEmpty();
            if(railway)railStructureControls(picked.segment().edge(),14,269,155);
            int sectionY=railway?335:269;
            control(14,sectionY,155,26,"保存所选横截面",false,this::saveSelectedSection).active=selection.size()==1;
            control(14,sectionY+34,155,24,"多层选择",layerPanel,()->{
                layerPanel=!layerPanel;taperPanel.open=false;movingObjects=false;propertiesClosed=false;
                if(lowerText==null){var s=inspected();lowerText=String.valueOf(s==null?mc.level.getMinBuildHeight():s.minRoadY);
                    upperText=String.valueOf(s==null?mc.level.getMaxBuildHeight():s.maxRoadY);}
                init();
            });
            control(14,sectionY+67,75,25,"逐车道合流",taperPanel.open,this::openTaper).active=singleRoad()&&!railway;
            control(94,sectionY+67,75,25,containsRail()?"铁路属性":"道路属性",speedPanel,this::openRoadProperties).active=mode.equals("框选")&&!selection.isEmpty();
            if(picked!=null&&picked.segment().edge().freeRamp()!=null)
                control(14,sectionY+100,155,25,"编辑匝道",false,()->freeRamp.open(picked.segment().edge().freeRamp())).active=!waiting;
            else if(picked!=null&&picked.segment().edge().interchange()!=null)
                control(14,sectionY+100,155,25,"更新出口牌",false,()->batch("interchangeSigns",null)).active=!selection.isEmpty();
            if(canReverseTraffic())control(14,sectionY+(picked!=null&&picked.segment().edge().freeRamp()!=null?131:100),155,25,"改变行驶方向",false,()->batch("reverseTraffic",null))
                    .active=!waiting;
    }
    private void layerControls(int r){
        var lower=field(r+13,108,90,lowerText,"最低高度");var upper=field(r+111,108,92,upperText,"最高高度");
        lower.setResponder(v->lowerText=v);upper.setResponder(v->upperText=v);
        control(r+13,146,190,27,"锁定高度范围",layerLocked,()->{
            try{lockLayer(Double.parseDouble(lowerText),Double.parseDouble(upperText));}
            catch(IllegalArgumentException invalid){status="请填写有限的高度值，最低高度不能高于最高高度";}
            init();
        });
        control(r+13,182,190,27,"锁定选中层",false,()->{
            var s=inspected();if(s!=null){lowerText=String.valueOf(s.minRoadY);upperText=String.valueOf(s.maxRoadY);lockLayer(s.minRoadY,s.maxRoadY);init();}
        }).active=selection.size()==1;
        control(r+13,225,92,26,"隐藏其他层",hideOtherLayers,()->{hideOtherLayers=!hideOtherLayers;init();}).active=layerLocked;
        control(r+111,225,92,26,"半透明透视",xray,()->{xray=!xray;previousHits=List.of();init();});
        control(r+13,268,190,27,"解除锁层",false,()->{layerLocked=false;hideOtherLayers=false;previousHits=List.of();status="可以选择所有高度的道路";init();}).active=layerLocked;
        control(r+111,298,92,24,"退出多层选择",false,this::closeLayerSettings);
    }
    private void closeLayerSettings(){layerPanel=false;init();}
    private void lockLayer(double lower,double upper){
        if(!Double.isFinite(lower)||!Double.isFinite(upper)||lower>upper)throw new IllegalArgumentException();
        layerMin=lower;layerMax=upper;layerLocked=true;previousHits=List.of();
        if(selection.keySet().removeIf(id->!eligible(id))&&batchToken!=null)invalidate();
        status="已锁定 "+lower+" 至 "+upper+" m · 相交路段整段可选";
    }

    private boolean railEmbankment;
    private RailFittings.Fence requestedFence=RailFittings.Fence.CONCRETE;
    private RoadGraph.Structure railStructure=RoadGraph.Structure.AUTO;
    private void railControls(int r){
        control(r+13,105,94,24,"添加邻轨",false,()->{railStart=null;railEnd=null;end=null;invalidate();status="点选下一股铁轨";init();}).active=railPairs.size()<8&&!railPairs.isEmpty();
        control(r+111,105,92,24,"移除末股",false,()->{
            railPairs.remove(railPairs.size()-1);if(railPairs.isEmpty())reset();
            else{var pair=railPairs.get(railPairs.size()-1);railStart=pair.from();railEnd=pair.to();start=trackPoint(railStart);end=trackPoint(railEnd);prepare();}init();
        }).active=!railPairs.isEmpty();
        control(r+13,163,90,24,"左侧护栏",leftFence,()->{leftFence=!leftFence;refreshRail();});
        control(r+110,163,92,24,"右侧护栏",rightFence,()->{rightFence=!rightFence;refreshRail();});
        control(r+13,195,90,24,"混凝土护栏",!meshFence,()->{meshFence=false;refreshRail();});
        control(r+110,195,92,24,"护栏网",meshFence,()->{meshFence=true;refreshRail();});
        control(r+13,235,90,26,"接触网",wire,()->{wire=!wire;refreshRail();});
        control(r+110,235,92,26,railDetails?"收起参数":"路基参数",railDetails,()->{railDetails=!railDetails;init();});
        if(railDetails){
            var wide=field(r+13,289,89,bedWidth,"路基宽度");var gap=field(r+111,289,90,railClearance,"铁路净空");
            var spacing=field(r+13,336,89,poleSpacing,"立柱间距");var cable=field(r+111,336,90,wireHeight,"导线高度");
            for(var box:List.of(wide,gap,spacing,cable))box.setMaxLength(10);
            wide.setResponder(v->{bedWidth=v;invalidate();});gap.setResponder(v->{railClearance=v;invalidate();});
            spacing.setResponder(v->{poleSpacing=v;invalidate();});cable.setResponder(v->{wireHeight=v;invalidate();});
            control(r+13,366,92,24,poleLeft?"单轨杆 · 左":"单轨杆 · 右",false,()->{poleLeft=!poleLeft;refreshRail();});
            control(r+111,366,90,24,"更新预览",false,this::refreshRail);
        }
        if(!railDetails){
            var modes=List.of(RoadGraph.Structure.AUTO,RoadGraph.Structure.GROUND,RoadGraph.Structure.ELEVATED,RoadGraph.Structure.EXCAVATION,
                RoadGraph.Structure.OPEN_CUT,RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ROUND_TUNNEL);
            control(r+13,268,92,24,"结构 · "+(railEmbankment?"地面":railStructure.label),false,()->{
                railStructure=modes.get((modes.indexOf(railStructure)+1)%modes.size());refreshRail();
            }).active=!railEmbankment;
            control(r+110,268,92,24,railEmbankment?"梯形路堤":"标准路基",railEmbankment,()->{railEmbankment=!railEmbankment;refreshRail();})
                    .active=railStructure==RoadGraph.Structure.GROUND||railStructure==RoadGraph.Structure.AUTO;
        }
        int y=railDetails?410:302;
        control(r+13,y,90,27,"建造",true,this::submit).active=token!=null&&!waiting;
        control(r+110,y,92,27,"取消",false,()->{reset();init();});
    }
    private String snapLabel(RoadSnapping.Mode option){return option==RoadSnapping.Mode.ANGLE?"角度 15°":option.label;}
    private String snapSummary(){
        var labels=new ArrayList<String>();for(var option:snaps)if(option!=RoadSnapping.Mode.GRID)labels.add(snapLabel(option));
        if(heightSnap)labels.add("高度");return labels.isEmpty()?"吸附已关闭":String.join(" / ",labels);
    }
    private String snapExplanation(RoadSnapping.Mode option){return switch(option){
        case NODE->"落点吸附到已有道路端点，并建立连接。";
        case EDGE->"落点吸附到道路左右边缘。";
        case LANE->"落点吸附到机动车道中心。";
        case TANGENT->"从已有道路接出时，让曲线方向与接点处道路方向连续。";
        case GRADE->"从已有道路接出时，沿用接点的纵坡；高度吸附开启时以固定 Y 为准。";
        case ANGLE->"从起点出发的方向以世界坐标每 15° 对齐；不锁高度。";
        case PARALLEL->"先选择参考道路。填写距离：复制整条连续道路的平面线型，可换侧和调高；留空：起点确定间距，端点可调整长度，两端保持平行。距离按两条道路中心线计算。";
        case GRID->"高度吸附取代网格吸附。";
    };}
    private void helpControls(){
        int width=Math.min(620,canvasWidth()-30),left=(canvasWidth()-width)/2;
        control(left+width-91,419,75,25,"返回编辑",true,()->{helpPanel=false;init();});
        String[] titles={"键鼠操作","接头方式","高度与预览","绘制吸附"};
        for(int i=0;i<titles.length;i++){int page=i;control(left+15+i*(width-30)/4,89,(width-30)/4-5,25,titles[i],helpPage==i,()->{helpPage=page;init();});}
    }
    private void drawHelp(GuiGraphics g){
        int width=Math.min(620,canvasWidth()-30),left=(canvasWidth()-width)/2;
        g.fill(0,0,canvasWidth(),H,0x99415559);panel(g,left,48,width,406);label(g,"道路编辑操作说明",left+15,63,1.6f);
        String[] rows=switch(helpPage){
            case 0->new String[]{
                "普通道路和匝道共用相机：WASD 平移；中键拖动旋转；滚轮缩放；Ctrl+滚轮调相机移速。",
                "空格上升，Shift 下降；T 切俯视，F 聚焦当前道路。",
                "左键点击落点；左键拖动端点或途径点平移；按住 Ctrl 再左键拖动，只改变高度。",
                "匝道：选择 A 起点，点击空地添加途径点，点击目标道路、双击终点或 Enter 结束布线。",
                "完成布线后可拖点微调；曲线中的 ＋ 可插入途径点，Delete 删除选中点。",
                "右键单击撤回上一落点；Ctrl+Z / Ctrl+Y 撤销或重做草稿编辑，一次拖动记为一步。",
                "橙色方块是 A/B 接头，青色方块是途径点。连接主路的接头沿主路滑动，标高跟随主路。",
                "点击确认建造提交；选中已建匝道可‘编辑匝道’，选中单向路可‘改变行驶方向’，预览后建造。"};
            case 1->new String[]{
                "A 起点、B 终点表示绘制顺序。实际行驶方向由‘A → B / B → A’单独决定。",
                "车道渐变：沿主路行驶方向分流或汇流，通过渐变段连接匝道。",
                "增道：在主路旁增加辅助车道，连接前后主路原有车道数保持不变。",
                "借道：使用主路车道分出或并入。反向汇入单向主路时，可选双黄线、中央分隔带、护栏或绿化带。",
                "匝道 Y 型分合流：连接另一条匝道，形成共同路面后再分开或汇合。",
                "地面平交：形成同一标高的普通道路路口；车辆需要转弯通过路口。",
                "自由端点：独立落在空间中，不会仅因靠近道路而自动连接。",
                "节点续接：在 A/B 端选‘节点续接’，再点道路末端的目标车道；按该车道组接入，已占用端口不可续接。"};
            case 2->new String[]{
                "渐变长度：主路与匝道分合流的横向过渡长度。鼻端是两幅路面实际分开的位置。",
                "鼻端保护：鼻端外额外保持主路标高与纵坡的距离，保护区结束后才开始改变纵坡。",
                "自动高度：系统根据两端与经过点连续调整纵坡，并尝试满足道路净空。",
                "锁定 Y：此途径点使用输入的世界高度。相对基准：输入值是相对两端基准线的高度差。",
                "曲线张力：控制途径点附近曲线弯曲范围；1.00 为默认值，修改不会改变该点的落点。",
                "净空：上下道路之间所需的可通行高度。结构可指定地面、高架或隧道，自动模式按现场选择。",
                "拖动立即显示曲线；松手后分步校验接头、地形和净空，完成后更新完整预览。校验中按 Enter 会在通过后建造。",
                "坡度和转弯建议是提醒；红色标记用于定位真正的路面重叠或净空冲突。"};
            default->new String[]{
                "高度：先点参考道路上的一点读取 Y，或直接输入世界 Y。开启后所有绘制点都固定在该高度。",
                "平行：先选择参考道路，默认使用同一条连续道路的全部线型。距离按两条中心线在水平投影中的距离计算。",
                "填写平行距离：按参考道路生成直线、曲线或圆弧。只可切换参考道路的左右侧，以及 Ctrl+拖动调高。",
                "平行距离留空：起点确定间距，拖动任一端点会同步调整另一端。",
                "角度吸附：从起点出发的方向以世界坐标每 15° 对齐；有助于画斜向直线，不改变高度。",
                "坡度吸附：从已有道路接出时沿用接点纵坡；它需要道路接点作为参考。高度吸附的固定 Y 优先。",
                "切线吸附：曲线接出时对齐原道路方向。节点、边缘、车道分别对应端点、路缘位置、车道中心。",
                "吸附面板打开时，面板外仍可中键旋转、滚轮缩放；输入框和按钮内不会触发相机。"};
        };
        int y=128;
        for(String row:rows){var lines=EditorStyle.font().split(Component.literal(row),width-34);for(var line:lines){g.drawString(EditorStyle.font(),line,left+17,y,EditorStyle.TEXT,false);y+=12;}y+=9;}
    }
    private void snapControls(){
        int r=right();int i=0;
        for(var option:RoadSnapping.Mode.values()){
            if(option==RoadSnapping.Mode.GRID)continue;
            int n=i++;var button=control(r+13+n%2*97,98+n/2*36,91,27,snapLabel(option),snaps.contains(option),()->{
                if(option==RoadSnapping.Mode.PARALLEL){
                    if(snaps.remove(option)){parallelPlacement=false;parallelReference=List.of();parallelRoad=null;parallelCurves=List.of();reset();}
                    else try{readParallelDistance();snaps.add(option);pickingParallel=true;pickingHeight=false;snapPanel=false;status="点击一条道路作为平行参考（整条连续道路）";}
                    catch(IllegalArgumentException error){status=error.getMessage();}
                }else if(!snaps.remove(option))snaps.add(option);
                init();
            });button.setTooltip(Tooltip.create(Component.literal(snapExplanation(option))));
        }
        control(r+110,206,91,27,"高度",heightSnap,()->{
            heightSnap=!heightSnap;
            if(heightSnap){pickingHeight=true;pickingParallel=false;snapPanel=false;status="点击参考道路的一点读取 Y，或在吸附设置中直接填写高度";}
            else{levelLocked=levelFromFirst=false;fixedY=null;heightInput=null;pickingHeight=false;status="高度吸附已关闭";}
            init();
        }).setTooltip(Tooltip.create(Component.literal("选择道路某一点读取世界 Y；也可直接填写。开启后新建道路所有点使用该高度。")));
        control(r+13,241,188,23,oneSideContact?"新建丁字口 · 单边":"新建丁字口 · 全向",oneSideContact,()->{oneSideContact=!oneSideContact;invalidate();init();});
        var height=field(r+13,292,90,snapHeightInput,"高度 Y（米）");height.setResponder(v->snapHeightInput=v);
        var distance=field(r+110,292,90,parallelDistanceInput,"平行距离（米，可留空）");distance.setResponder(v->parallelDistanceInput=v);
        control(r+13,320,90,22,"点选高度",false,()->{heightSnap=true;pickingHeight=true;pickingParallel=false;snapPanel=false;status="点击参考道路的一点读取高度";init();});
        control(r+110,320,90,22,"重选参考",false,()->{try{readParallelDistance();snaps.add(RoadSnapping.Mode.PARALLEL);pickingParallel=true;pickingHeight=false;snapPanel=false;status="点击平行参考道路";init();}catch(IllegalArgumentException error){status=error.getMessage();}});
        control(r+13,352,188,27,"应用吸附规则",true,()->{
            try{
                readParallelDistance();
                if(heightSnap){
                    if(snapHeightInput.isBlank()){pickingHeight=true;snapPanel=false;status="点击参考道路取高度，或返回设置填写 Y";init();return;}
                    double y=Double.parseDouble(snapHeightInput);if(!Double.isFinite(y)||y<mc.level.getMinBuildHeight()||y>=mc.level.getMaxBuildHeight())throw new IllegalArgumentException("高度 Y 超出世界范围");
                    pickingHeight=false;applyHeight(y);
                }
                snapPanel=false;snapHover=null;
                if(snaps.contains(RoadSnapping.Mode.PARALLEL)&&parallelReference.isEmpty()){pickingParallel=true;status="点击平行参考道路";}
                else if(lockedParallel()){pickingParallel=false;parallelY=fixedY==null?parallelY:fixedY;updateParallel(null);prepare();}
                else if(autoParallel()){configureParallelRange();if(end!=null)prepare();}
                else if(end!=null){rebuild(end);prepare();}init();
            }catch(IllegalArgumentException ex){status=ex instanceof NumberFormatException?"请输入有效高度；平行距离可留空":ex.getMessage();}
        });
    }
    private void readParallelDistance(){
        Double next=parallelDistanceInput.isBlank()?null:Double.valueOf(parallelDistanceInput);
        if(next!=null&&(!Double.isFinite(next)||next<0))throw new IllegalArgumentException("平行距离应为非负数；留空时用起点确定距离");
        if(!Objects.equals(next,parallelDistance)){parallelRange=null;parallelSources=List.of();}
        parallelDistance=next;
    }
    private boolean lockedParallel(){return mode.equals("绘制")&&!rampTool&&!railMode&&snaps.contains(RoadSnapping.Mode.PARALLEL)&&parallelDistance!=null&&!parallelReference.isEmpty();}
    private boolean autoParallel(){return mode.equals("绘制")&&!rampTool&&!railMode&&snaps.contains(RoadSnapping.Mode.PARALLEL)&&parallelDistance==null&&!parallelReference.isEmpty();}
    private boolean constrainedParallel(){return lockedParallel()||autoParallel();}
    private void configureParallelRange(){
        parallelSources=ParallelRoadGeometry.sources(parallelReference);parallelRange=null;parallelCurves=List.of();
        freeDrawing=false;curved=circular=false;bend=null;throughPoints.clear();snapStart=snapEnd=null;startId=null;
        parallelRange=ParallelRoadGeometry.resume(parallelSources,start,end,heightSnap?fixedY:null);
        if(parallelRange!=null)showParallelRange(end!=null);
        status="平行约束已开启 · 点选起终点；拖动任一端点会同步调整另一端的横向距离";
    }
    private ParallelRoadGeometry.Range activeParallelRange(){
        if(parallelSources.isEmpty())parallelSources=ParallelRoadGeometry.sources(parallelReference);
        if(parallelRange==null)parallelRange=ParallelRoadGeometry.resume(parallelSources,start,end,heightSnap?fixedY:null);
        return parallelRange;
    }
    private void showParallelRange(boolean completed){
        if(parallelRange==null)return;
        parallelY=parallelRange.y();start=ParallelRoadGeometry.point(parallelSources,parallelRange.from(),parallelRange.lateral(),parallelY);
        if(Math.abs(parallelRange.from()-parallelRange.to())<1e-9){parallelCurves=List.of();draft=null;if(completed)end=start;return;}
        parallelCurves=ParallelRoadGeometry.curves(parallelSources,parallelRange);
        var last=parallelCurves.get(parallelCurves.size()-1).end();
        if(completed)end=last;else hover=last;
        snapStart=snapEnd=snapHover=null;startId=null;freeDrawing=false;bend=null;throughPoints.clear();
        if(drawingProfile==null)drawingProfile=profile;
        draft=CircularRoute.ribbon(parallelCurves);
    }
    private boolean pickDrawingReference(double x,double y){
        if(!pickingHeight&&!pickingParallel)return false;
        var cam=mc.gameRenderer.getMainCamera();var origin=cam.getPosition();var ray=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var obstacle=mc.level.clip(new ClipContext(origin,origin.add(ray.scale(510)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,camera));
        double reach=obstacle.getType()==HitResult.Type.BLOCK?origin.distanceTo(obstacle.getLocation())+.05:510;
        var hits=ContinuousCollision.roadHits(mc.level,origin,ray,reach,this::eligible);
        if(hits.isEmpty()){status="请点击可见道路的路面";return true;}
        var hit=hits.get(0);var surface=CityEditor.surface(hit.id());if(surface==null)return true;
        var at=origin.add(ray.scale(hit.distance()));var point=new Point3(at.x,at.y,at.z);
        if(pickingHeight){
            pickingHeight=false;heightSnap=true;snapHeightInput=Double.toString(point.y());applyHeight(point.y());
            if(lockedParallel()){parallelY=point.y();updateParallel(null);prepare();}status="高度吸附：所有绘制点 Y = "+String.format(Locale.ROOT,"%.2f",point.y());init();return true;
        }
        try{
            pickingParallel=false;parallelRoad=hit.id();parallelVersions.clear();
            parallelReference=ParallelRoadGeometry.alignment(CityEditor.surfaces().stream().map(CityEditor.Surface::segment).toList(),parallelRoad);
            for(var road:parallelReference){var current=CityEditor.surface(road.edge().id());parallelVersions.put(road.edge().id(),current.version());}
            parallelY=fixedY==null?point.y():fixedY;
            if(lockedParallel()){
                parallelPlacement=true;updateParallel(point);
                status="移动鼠标选择左右侧，左键放置；Ctrl+左键拖动调高";
            }else {configureParallelRange();invalidate();showParallelRange(end!=null);if(end!=null)prepare();}
            init();
        }catch(IllegalArgumentException error){status=error.getMessage();}
        return true;
    }
    private void updateParallel(Point3 pointer){
        if(!lockedParallel())return;
        try{
            if(pointer!=null)parallelSide=ParallelRoadGeometry.side(parallelReference,pointer);
            double y=heightSnap&&fixedY!=null?fixedY:parallelY;
            if(!parallelCurves.isEmpty()&&computedParallelReference==parallelReference&&computedParallelSide==parallelSide&&computedParallelDistance==parallelDistance&&parallelCurves.get(0).start().y()==y)return;
            parallelCurves=ParallelRoadGeometry.curves(parallelReference,parallelDistance,parallelSide,y);
            computedParallelDistance=parallelDistance;computedParallelSide=parallelSide;computedParallelReference=parallelReference;
            start=parallelCurves.get(0).start();end=parallelCurves.get(parallelCurves.size()-1).end();bend=null;throughPoints.clear();
            snapStart=snapEnd=null;startId=null;freeDrawing=false;
            curved=parallelCurves.stream().anyMatch(c->c.out().distance(c.start().mix(c.end(),1d/3))>1e-6||c.in().distance(c.start().mix(c.end(),2d/3))>1e-6);circular=false;
            if(drawingProfile==null)drawingProfile=profile;
            invalidate();draft=CircularRoute.ribbon(parallelCurves);
        }catch(IllegalArgumentException error){status=error.getMessage();}
    }
    private void preciseControls(){
        int r=right();exactStart=field(r+13,115,190,JobPanel.coordinates(jobStart()),"起点 X Y Z");
        exactEnd=field(r+13,181,190,JobPanel.coordinates(jobEnd()),"终点 X Y Z");
        if(curved){
            exactBend=field(r+13,247,190,"",circular?"圆弧经过点 X Y Z":"经过点 X Y Z");
            exactBend.setMaxLength(circular?100:32767);
            exactBend.setValue(circular?(bend==null?"":JobPanel.coordinates(bend)):String.join("; ",throughPoints.stream().map(JobPanel::coordinates).toList()));
        }
        control(r+13,306,90,27,"预览",true,()->{
            try{
                var a=JobPanel.point(exactStart.getValue());var b=JobPanel.point(exactEnd.getValue());
                if(cardinalDraft())b=RoadSnapping.cardinal(b,a);
                var c=circular&&!exactBend.getValue().isBlank()?JobPanel.point(exactBend.getValue()):null;
                var via=new ArrayList<Point3>();
                if(curved&&!circular&&!exactBend.getValue().isBlank()){
                    for(var point:exactBend.getValue().split("[;；]",-1))via.add(JobPanel.point(point.strip()));
                    ThroughRoute.curves(a,via,b);
                }
                if(circular&&c==null)throw new IllegalArgumentException("请输入圆弧经过点");
                if(a.distance(b)<1e-7)throw new IllegalArgumentException("起点与终点重合");
                if(levelLocked){double y=a.y();b=atY(b,y);c=atY(c,y);via.replaceAll(point->atY(point,y));fixedY=y;heightInput=Double.toString(y);}
                else if(heightSnap&&fixedY!=null){a=atY(a,fixedY);b=atY(b,fixedY);c=atY(c,fixedY);double y=fixedY;via.replaceAll(point->atY(point,y));}
                else if(!rampTool){levelFromFirst=false;fixedY=null;heightInput=null;}
                if(!a.equals(start))startId=null;
                freeDrawing=curved&&!circular;throughPoints.clear();throughPoints.addAll(via);start=a;end=b;bend=c;snapStart=null;snapEnd=null;if(drawingProfile==null)drawingProfile=profile;precise=false;rebuild(b);prepare();init();
            }catch(IllegalArgumentException ex){status=ex instanceof NumberFormatException?"坐标须为数字":ex.getMessage();}
        });
        control(r+111,306,92,27,"返回",false,()->{precise=false;init();});
    }
    private void refreshRail(){invalidate();if(end!=null)prepare();init();}
    private static Point3 trackPoint(net.minecraft.core.BlockPos p){return new Point3(p.getX()+.5,p.getY(),p.getZ()+.5);}
    private static final StandardSections.Component[] components=StandardSections.Component.values();
    private int addComponent;
    private String bandName(CrossSection.Band band){
        var k=band.kind();
        if(k==CrossSection.Kind.SHOULDER){
            if(band.width()<=.55)return "路缘带";
            if(band.width()>=3)return "应急车道";
            return "路肩";
        }
        for(var item:components)if(item.kind==k)return item.label;
        return "铁路路基";
    }
    private void changedBands(List<CrossSection.Band> bands){
        profile=new CrossSection("custom",profile.version()+1,bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
        bandIndex=Mth.clamp(bandIndex,0,bands.size()-1);propertyMessage="";init();
    }
    private void addBandAt(int index){
        var bands=new ArrayList<>(profile.bands());
        bandIndex=index;bands.add(index,components[addComponent].create(UUID.randomUUID().toString(),profile.roadClass()));changedBands(bands);
    }
    private int dropAt(double x){
        double cursor=217,space=canvasWidth()-439;
        var bands=profile.bands();
        for(int i=0;i<bands.size();i++){
            double width=bands.get(i).width()*space/profile.width();
            if(x<cursor+width/2)return i;
            cursor+=width;
        }
        return bands.size();
    }
    private void drawBandDrag(GuiGraphics g){
        if(!bandDragging||!mode.equals("横截面"))return;
        if(paletteDrag<0&&(dragBand<0||dragBand>=profile.bands().size()))return;
        double x=bandPointerX/scale(),y=bandPointerY/scale();int left=217,right=canvasWidth()-222;

        if(x>=left&&x<=right&&y>=153&&y<=296){
            int slot=dropAt(x);double position=left;
            for(int i=0;i<slot;i++)position+=profile.bands().get(i).width()*(right-left)/profile.width();
            long now=net.minecraft.Util.getMillis();double f=1-Math.exp(-Math.max(0,now-dragStartTime)/45d);
            dropMarker=Double.isFinite(dropMarker)?dropMarker+(position-dropMarker)*f:position;dragStartTime=now;
            int p=(int)Math.round(dropMarker);g.fill(p-2,159,p+2,289,EditorStyle.CYAN);g.fill(p-7,159,p+7,163,EditorStyle.CYAN);
        }
        String name=paletteDrag<0?bandName(profile.bands().get(dragBand)):components[paletteDrag].label;
        int px=(int)x+8,py=(int)y-17;EditorStyle.box(g,px,py,83,23,EditorStyle.PANEL,EditorStyle.CYAN);
        label(g,name,px+6,py+5,1.2f);
    }
    private boolean furniturePage;
    private EditBox plantSpacingBox,lampSpacingBox;
    private static final List<String> WALK_FINISHES=List.of("stone_bricks","bricks","polished_andesite","polished_diorite","polished_granite","smooth_stone");
    private static final List<String> WALK_FINISH_NAMES=List.of("石砖","红砖","磨制安山岩","磨制闪长岩","磨制花岗岩","平滑石头");
    private void changeFurniture(boolean cyclePlant,boolean toggleTactile,boolean cycleFinish){
        if(!applyBand())return;
        var bands=new ArrayList<>(profile.bands());var b=bands.get(bandIndex);
        var types=CrossSection.Planting.values();var plant=cyclePlant?types[(b.planting().ordinal()+1)%types.length]:b.planting();
        String material=b.material();int finish=WALK_FINISHES.indexOf(material.replace("minecraft:",""));
        if(cycleFinish)material="minecraft:"+WALK_FINISHES.get((finish+1)%WALK_FINISHES.size());
        try{
            bands.set(bandIndex,new CrossSection.Band(b.id(),b.kind(),b.direction(),b.width(),b.height(),material,plant,b.spacing(),toggleTactile?!b.tactile():b.tactile()));
            changedBands(bands);
        }catch(IllegalArgumentException ex){propertyMessage=ex.getMessage();}
    }
    private void sectionControls(){
        int w=canvasWidth(),r=w-204,mid=202;
        bandIndex=Mth.clamp(bandIndex,0,profile.bands().size()-1);
        var band=profile.bands().get(bandIndex);
        for(int i=0;i<components.length;i++){
            int slot=i;control(20,100+i*28,155,24,components[i].label,addComponent==i,()->{addComponent=slot;init();});
        }
        int x=mid+15,space=r-x-18;double total=profile.width(),pos=0;
        for(int i=0;i<profile.bands().size();i++){
            int slot=i;var b=profile.bands().get(i);
            int l=x+(int)Math.round(space*pos/total);pos+=b.width();int next=x+(int)Math.round(space*pos/total);
            String arrow=switch(b.direction()){case FORWARD->"→";case REVERSE->"←";case BOTH->"↔";case NONE->"·";};
            String caption=b.direction()==CrossSection.Flow.NONE?switch(b.kind()){case WALK->"步";case CURB->"缘";case PLANTING->"绿";case MEDIAN->"中分";case BARRIER->"栏";case NOISE_WALL->"墙";default->"·";}:arrow;
            addRenderableWidget(new EditorStyle.BandSlot(l,Math.max(2,next-l),caption,b,slot==bandIndex,()->{if(applyBand()){bandIndex=slot;dragBand=slot;init();}}));
        }
        widthBox=materialBox=liftBox=plantSpacingBox=lampSpacingBox=null;
        control(r+13,97,81,24,"基本参数",!furniturePage,()->{if(applyBand()){furniturePage=false;init();}});
        control(r+99,97,82,24,"路侧设施",furniturePage,()->{if(applyBand()){furniturePage=true;init();}});
        if(furniturePage){
            if(band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.WALK){
                control(r+15,130,166,23,"种植 · "+band.planting().label,false,()->changeFurniture(true,false,false));
                plantSpacingBox=field(r+78,159,101,Double.toString(band.spacing()),"株距");
                if(band.kind()==CrossSection.Kind.WALK){
                    control(r+15,188,166,22,"盲道 · "+(band.tactile()?"开":"关"),band.tactile(),()->changeFurniture(false,true,false));
                    int finish=WALK_FINISHES.indexOf(band.material().replace("minecraft:",""));
                    control(r+15,215,166,22,finish<0?"自定义铺装":WALK_FINISH_NAMES.get(finish),false,()->changeFurniture(false,false,true));
                }
            }
            control(r+15,249,166,23,"高架中分 · "+profile.medianConversion().label,false,()->{
                if(!applyBand())return;var modes=CrossSection.MedianConversion.values();
                profile=new CrossSection("custom",profile.version()+1,profile.bands(),profile.dashedCenter(),profile.markings(),profile.roadClass(),modes[(profile.medianConversion().ordinal()+1)%modes.length],profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
                invalidate();init();
            });
            control(r+15,281,83,23,"道路灯 · "+profile.lighting().side().label,false,()->{
                if(!applyBand())return;var sides=StreetLights.Side.values();var light=profile.lighting();
                setLighting(new StreetLights.Config(sides[(light.side().ordinal()+1)%sides.length],light.spacing(),light.sidewalk()));invalidate();init();
            });
            control(r+100,281,82,23,"步道灯 · "+(profile.lighting().sidewalk()?"开":"关"),profile.lighting().sidewalk(),()->{
                if(!applyBand())return;var light=profile.lighting();
                setLighting(new StreetLights.Config(light.side(),light.spacing(),!light.sidewalk()));invalidate();init();
            });
            lampSpacingBox=field(r+78,316,101,Double.toString(profile.lighting().spacing()),"路灯间距");
        }
        int bw=Math.max(24,(space-8)/4);
        control(x,375,bw,28,"添加组件",false,()->addBandAt(bandIndex+1));
        control(x+bw+2,375,bw,28,"镜像",false,()->{
            var bands=StandardSections.mirror(profile).bands();
            bandIndex=bands.size()-1-bandIndex;changedBands(bands);
        });
        control(x+2*bw+4,375,bw,28,"删除",false,()->{
            if(profile.bands().size()==1)return;
            var bands=new ArrayList<>(profile.bands());bands.remove(bandIndex);changedBands(bands);
        });
        control(x+3*bw+6,375,bw,28,"保存预设",true,this::saveProfile);
        if(!furniturePage){
            widthBox=field(r+16,151,164,String.valueOf(band.width()),"组件宽度");
        control(r+92,252,90,22,"取手持方块",false,()->{
            String id=SurfaceDecorations.material(mc.player.getMainHandItem());
            if(id.isEmpty()){propertyMessage="请在主手持有方块";return;}
            materialBox.setValue(id);
            if(applyBand())propertyMessage="已取用 "+id;
        });
        materialBox=field(r+16,280,164,band.material(),"组件材质");
        materialBox.setMaxLength(32767);materialBox.setValue(band.material());
        liftBox=field(r+16,342,164,String.valueOf(band.height()),"组件高差");

        control(r+15,203,167,26,switch(band.direction()){case FORWARD->"正向 →";case REVERSE->"反向 ←";case BOTH->"双向 ↔";case NONE->"无方向";},false,()->{
            if(!applyBand())return;var bands=new ArrayList<>(profile.bands());var value=bands.get(bandIndex);
            var flow=switch(value.direction()){case FORWARD->CrossSection.Flow.REVERSE;case REVERSE->value.kind()==CrossSection.Kind.MOTOR?CrossSection.Flow.BOTH:CrossSection.Flow.NONE;case BOTH->CrossSection.Flow.NONE;case NONE->CrossSection.Flow.FORWARD;};
            bands.set(bandIndex,new CrossSection.Band(value.id(),value.kind(),flow,value.width(),value.height(),value.material(),value.planting(),value.spacing(),value.tactile()));changedBands(bands);
        });
        }
        control(r+15,384,167,25,"应用参数",false,this::applyBand);
        int slot=(w-22)/5;
        control(12,466,slot-4,30,"预设库",false,()->{mode="绘制";catalog("自定义");});
        control(12+slot,466,slot-4,30,"自定义横截面",true,()->{});
        control(12+2*slot,466,slot-4,30,"另存为新版本",false,this::saveProfile);
        boolean lockedSection=lockedRampSectionSelection();
        var applySection=control(12+3*slot,466,slot-4,30,lockedSection?"所选匝道断面固定":"应用选中路段",false,()->{if(applyBand()){mode="绘制";batch("profile",null);init();}});
        applySection.active=!selection.isEmpty()&&!lockedSection;
        if(lockedSection)applySection.setTooltip(Tooltip.create(Component.literal("该匝道的汇出或汇入方式固定使用单车道无应急带断面")));
        control(12+4*slot,466,slot-4,30,"返回",false,()->{if(applyBand()){mode="绘制";init();}});
    }
    private void setLighting(StreetLights.Config lighting){
        profile=new CrossSection("custom",profile.version()+1,profile.bands(),profile.dashedCenter(),profile.markings(),profile.roadClass(),profile.medianConversion(),lighting,profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    private boolean applyBand(){
        var b=profile.bands().get(bandIndex);
        try{
            String mat=materialBox==null?b.material():materialBox.getValue().strip();
            if(!mat.equals("splineroads:road/asphalt")){
                var key=net.minecraft.resources.ResourceLocation.tryParse(mat);
                if(key==null||!net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(key))throw new IllegalArgumentException("未知的方块材质");
            }
            var changed=new CrossSection.Band(b.id(),b.kind(),b.direction(),widthBox==null?b.width():Double.parseDouble(widthBox.getValue()),liftBox==null?b.height():Double.parseDouble(liftBox.getValue()),mat,b.planting(),plantSpacingBox==null?b.spacing():Double.parseDouble(plantSpacingBox.getValue()),b.tactile());
            var lighting=new StreetLights.Config(profile.lighting().side(),lampSpacingBox==null?profile.lighting().spacing():Double.parseDouble(lampSpacingBox.getValue()),profile.lighting().sidewalk());
            if(!lighting.equals(profile.lighting()))setLighting(lighting);
            if(!changed.equals(b)){var bands=new ArrayList<>(profile.bands());bands.set(bandIndex,changed);changedBands(bands);}
            return true;
        }catch(IllegalArgumentException ex){propertyMessage=ex instanceof NumberFormatException?"请输入有效的宽度和高差":ex.getMessage();return false;}
    }
    private void saveProfile(){if(applyBand()){naming=true;init();}}
    private void nameControls(){
        int x=canvasWidth()/2-130;nameBox=field(x+12,227,232,presetName,"预设名称");setInitialFocus(nameBox);
        control(x+12,267,110,26,"保存",true,()->{
            try{var saved=RoadLibrary.save(nameBox.getValue(),profile);presetName=saved.name();profile=saved.profile();naming=false;propertyMessage="已保存到个人蓝图库 · "+presetName+" v"+profile.version();init();}
            catch(java.io.IOException|IllegalArgumentException ex){propertyMessage=ex.getMessage();}
        });
        control(x+132,267,110,26,"取消",false,()->{naming=false;init();});
    }
    private boolean structureMenu;
    private String structureSummary(){
        if(!mode.equals("框选")||selection.isEmpty())return structure==RoadGraph.Structure.ELEVATED?"桥梁":structure.tunnel()?"隧道":structure.label;
        var existing=selection.keySet().stream().map(CityEditor::surface).filter(Objects::nonNull)
                .map(s->s.segment().edge().structure()).distinct().toList();
        return existing.size()==1?existing.get(0).label:"多种结构";
    }
    private boolean bridgePanel,editingBridge,tunnelPanel;
    private BridgeDesign.Type bridgeType;
    private BridgeDesign.Extension bridgeExtension;
    private String bridgeSpan,bridgeRise,bridgeGrade,bridgeDepth;
    private RoadGraph.Structure tunnelType;
    private void openBridge(boolean editing){openStructureDesign(editing,false);}
    private void openStructureDesign(boolean editing,boolean tunnel){
        tunnelPanel=tunnel;
        var existing=editing?inspected().segment().edge().structure():structure;
        tunnelType=existing==RoadGraph.Structure.ARCH_TUNNEL?existing:RoadGraph.Structure.TUNNEL;
        var design=editing?inspected().segment().edge().profile().bridge():draftProfile().bridge();
        bridgeExtension=design.extension();bridgeDepth=Double.toString(design.tunnelDepth());editingBridge=editing;bridgePanel=true;bridgeType=design.type();bridgeSpan=Double.toString(design.span());
        bridgeRise=Double.toString(design.rise());bridgeGrade=Double.toString(design.equals(BridgeDesign.Settings.DEFAULT)?6:design.maxGrade()*100);propertyMessage="";init();
    }
    private void bridgeControls(){
        int x=canvasWidth()/2-150;
        if(tunnelPanel)control(x+15,133,270,26,"洞型 · "+tunnelType.label,false,()->{
            tunnelType=tunnelType==RoadGraph.Structure.TUNNEL?RoadGraph.Structure.ARCH_TUNNEL:RoadGraph.Structure.TUNNEL;init();
        });
        else control(x+15,133,270,26,"桥型 · "+bridgeType.label,false,()->{
            var types=BridgeDesign.Type.values();bridgeType=types[(bridgeType.ordinal()+1)%types.length];
            bridgeSpan=Double.toString(bridgeType.span);init();
        });
        if(!tunnelPanel)field(x+16,188,266,bridgeSpan,"桥跨（米）").setResponder(v->bridgeSpan=v);
        if(tunnelPanel)field(x+16,191,266,bridgeDepth,"下潜深度（米）").setResponder(v->bridgeDepth=v);
        else field(x+16,236,266,bridgeRise,"桥面抬升（米）").setResponder(v->bridgeRise=v);
        field(x+16,tunnelPanel?246:284,266,bridgeGrade,"参考坡度（%）").setResponder(v->bridgeGrade=v);
        control(x+15,313,270,25,"接坡自动延长 · "+bridgeExtension.label,false,()->{
            var entries=BridgeDesign.Extension.values();bridgeExtension=entries[(bridgeExtension.ordinal()+1)%entries.length];init();
        });
        control(x+15,346,92,27,"返回",false,()->{bridgePanel=false;init();});
        control(x+114,346,171,27,editingBridge?"预览改建":"应用设置",true,()->{
            try{
                var design=new BridgeDesign.Settings(bridgeType,Double.parseDouble(bridgeSpan),Double.parseDouble(bridgeRise),Double.parseDouble(bridgeGrade)/100,Double.parseDouble(bridgeDepth),bridgeExtension);
                profile=profile.withBridge(design);if(drawingProfile!=null)drawingProfile=drawingProfile.withBridge(design);
                structure=tunnelPanel?tunnelType:RoadGraph.Structure.ELEVATED;bridgePanel=false;structureMenu=false;invalidate();
                if(editingBridge)batch("bridgeDesign",null);else if(end!=null)prepare();
                init();
            }catch(IllegalArgumentException ex){propertyMessage=ex instanceof NumberFormatException?"请输入有效数值":ex.getMessage();}
        });
    }
    private void closeHeightSettings(){showClearance=false;structureMenu=false;init();}
    private void structureChoices(int r){structureChoices(r,355);}
    private void structureChoices(int r,int top){
        boolean railway=mode.equals("框选")&&inspected()!=null&&!inspected().segment().edge().rail().sources().isEmpty();
        var choices=Arrays.stream(RoadGraph.Structure.values()).filter(v->railway?v!=RoadGraph.Structure.ARCH_TUNNEL:
            v!=RoadGraph.Structure.ELEVATED&&!v.tunnel()).toArray(RoadGraph.Structure[]::new);
        for(int i=0;i<choices.length;i++){
            var value=choices[i];
            control(r+13+(i%3)*64,top+(i/3)*27,61,24,value.label,structureSummary().equals(value.label),()->{
                structure=value;structureMenu=false;invalidate();
                if(mode.equals("框选")&&!selection.isEmpty())batch("structure",null);
                else if(end!=null)prepare();
                init();
            });
        }
        if(!railway){
            boolean editing=mode.equals("框选")&&inspected()!=null;
            control(r+77,top+27,61,24,"桥梁",false,()->openBridge(editing));
            control(r+141,top+27,61,24,"隧道",false,()->openStructureDesign(editing,true));
        }
        control(r+81,top+(railway?81:55),121,22,"返回高度设置",false,()->{structureMenu=false;init();});
    }
    private void catalog(String group){
        if(railMode){railMode=false;reset();}
        libraryGroup=group;catalog=group;catalogPage=0;catalogFilter=RoadLibrary.Filter.ALL;catalogQuery="";refreshCatalog();init();
    }
    private void refreshCatalog(){
        try{var result=RoadLibrary.search(catalog,catalogQuery,catalogFilter);choices=result.matches();favoriteProfiles=result.favorites();}
        catch(java.io.IOException ex){choices=List.of();favoriteProfiles=Set.of();status="无法读取道路库";}
    }
    private void remember(RoadLibrary.Entry choice,boolean favorite){
        try{RoadLibrary.remember(choice,favorite);}catch(java.io.IOException ex){status="无法保存道路库偏好";}
    }
    private void catalogControls(){
        int rows=4;
        searchField=field(19,185,150,catalogQuery,"搜索道路");searchField.setHint(EditorStyle.styled("搜索名称 / ID"));
        searchField.setResponder(value->{catalogQuery=value;catalogPage=0;refreshCatalog();init();setFocused(searchField);searchField.setCursorPosition(value.length());});
        int col=0;for(var filter:RoadLibrary.Filter.values()){
            control(19+col++*51,210,48,20,filter.label,catalogFilter==filter,()->{catalogFilter=filter;catalogPage=0;refreshCatalog();init();});
        }
        for(int i=0;i<rows&&catalogPage*rows+i<choices.size();i++){
            var choice=choices.get(catalogPage*rows+i);int y=235+i*25;
            control(19,y,122,23,choice.name()+(catalog.equals("自定义")?" v"+choice.profile().version():""),profile.equals(choice.profile()),()->{
    
                if(mode.equals("框选")||mode.equals("节点"))mode="绘制";remember(choice,false);profile=choice.profile();bandIndex=0;if(catalog.equals("自定义"))presetName=choice.name();
                if(start!=null&&mode.equals("绘制")){drawingProfile=profile;invalidate();if(end!=null){rebuild(end);prepare();}}
                catalog="";init();});
            control(144,y,25,23,favoriteProfiles.contains(choice.key())?"★":"☆",favoriteProfiles.contains(choice.key()),()->{remember(choice,true);refreshCatalog();catalogPage=Math.min(catalogPage,Math.max(0,(choices.size()-1)/rows));init();});
        }
        control(19,343,44,24,"上一页",false,()->{catalogPage--;init();}).active=catalogPage>0;
        control(67,343,47,24,"下一页",false,()->{catalogPage++;init();}).active=(catalogPage+1)*rows<choices.size();
        control(117,343,51,24,"关闭",false,()->{catalog="";init();});
    }
    private static void label(GuiGraphics g,String text,int x,int y,float size){EditorStyle.label(g,text,x,y,size,EditorStyle.TEXT);}
    private static void muted(GuiGraphics g,String text,int x,int y){EditorStyle.label(g,text,x,y,1.2f,EditorStyle.MUTED);}
    private static void panel(GuiGraphics g,int x,int y,int w,int h){EditorStyle.box(g,x,y,w,h,EditorStyle.PANEL,EditorStyle.LINE);}
    private void terrainControls(){
        int left=canvasWidth()/2-182;
        control(left+12,365,60,25,"上一页",false,()->page(-1)).active=terrainPreview.getInt("Page")>0;
        control(left+77,365,60,25,"下一页",false,()->page(1)).active=terrainPreview.getInt("Page")+1<terrainPreview.getInt("Pages");
        control(left+153,365,102,25,"确认建造",true,this::submit);
        control(left+263,365,89,25,"返回预览",false,this::dismissTerrainConfirmation);
    }
    private void page(int direction){
        if(queuedDraft!=null){
            requestDraftJob("page",terrainPreview.getInt("Page")+direction);
            return;
        }
        var active=batchToken!=null?batchToken:token;if(active==null)return;
        var msg=EditorNetwork.message("terrainPage");msg.putUUID("Token",active);msg.putInt("Page",terrainPreview.getInt("Page")+direction);
        msg.putLong("Request",request);EditorNetwork.send(msg);
    }
    private void drawChanges(GuiGraphics g){
        int left=canvasWidth()/2-182;
        g.fill(0,0,canvasWidth(),506,0x97313d42);panel(g,left,98,364,307);
        label(g,"建造前确认 · 方块差量",left+13,110,1.7f);
        muted(g,"共 "+terrainPreview.getInt("Count")+" 格     第 "+(terrainPreview.getInt("Page")+1)+" / "+terrainPreview.getInt("Pages")+" 页",left+14,140);
        var rows=terrainPreview.getList("Deltas",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for(int i=0;i<rows.size();i++){
            var row=rows.getCompound(i);var pos=net.minecraft.core.BlockPos.of(row.getLong("At"));
            var before=row.getString("From").replace("minecraft:","");var after=row.getString("To").replace("minecraft:","");
            label(g,pos.toShortString()+"   "+before+"  →  "+after,left+15,172+i*23,1.09f);
        }
    }
    void gateArrow(GuiGraphics g,StreetDecor item,BoomGate.Travel travel){
        double angle=Math.toRadians(15*item.rotation);
        var axis=new Point3(Math.cos(angle),0,Math.sin(angle));
        var center=item.foot.add(axis.mul(2)).add(new Point3(0,1.25,0)).add(axis.left().mul(-.285));
        var a=project(center.sub(axis.left().mul(1.8)));var b=project(center.add(axis.left().mul(1.8)));
        if(a==null||b==null)return;
        double dx=b[0]-a[0],dy=b[1]-a[1];
        if(Math.hypot(dx,dy)<1)return;
        var pose=g.pose();pose.pushPose();
        pose.translate((a[0]+b[0])/(2*scale()),(a[1]+b[1])/(2*scale()),0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(dy,dx)));
        int w=Math.max(13,Math.min(40,(int)(Math.hypot(dx,dy)/(2*scale()))));
        g.fill(-w,-1,w,1,EditorStyle.CYAN);
        for(int side:new int[]{1,-1})if(travel.sign==0||travel.sign==side)
            for(int i=0;i<7;i++){
                int x=side*(w-i);g.fill(x-1,-i,x+1,i+1,EditorStyle.CYAN);
            }
        pose.popPose();
    }
    private void drawToolbars(GuiGraphics g,int w){
        g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,459,w,H,EditorStyle.PANEL);
        EditorWordmark.draw(g,14,7,166,23);
    }
    private void renderPanels(GuiGraphics g){
        if(helpPanel){drawHelp(g);return;}
        if(terrainDialog){drawChanges(g);return;}
        if(parking()||mode.equals("植树")||mode.equals("标线"))drawToolbars(g,canvasWidth());
        if(parking()){parkingPanel.draw(g);drawNotice(g,12,false);return;}
        if(mode.equals("植树")){plantingPanel.draw(g);drawNotice(g,12,false);return;}
        if(mode.equals("标线")){markingPanel.draw(g);drawNotice(g,12,false);return;}
        if(mode.equals("逐车道连接图")){laneConnections.draw(g);return;}
        if(mode.equals("施工任务")){jobPanel.draw(g);return;}
        if(editingDecor()){selectedDecor.draw(g);return;}
        if(editingFixture()){fixturePanel.draw(g);return;}
        if(mode.equals("龙门架")){gantryPanel.draw(g);return;}
        if(bridgePanel){
            int x=canvasWidth()/2-150;panel(g,x,86,300,315);label(g,tunnelPanel?"公路隧道设计":"桥梁设计",x+15,102,1.7f);
            if(!tunnelPanel)muted(g,"桥跨 / m",x+16,167);
            muted(g,tunnelPanel?"下潜深度 / m":"桥面抬升 / m",x+16,tunnelPanel?170:215);
            muted(g,"参考纵坡 / %",x+16,tunnelPanel?225:263);
            if(tunnelPanel)muted(g,"坡度填 0 时使用默认值",x+16,277);
            if(!propertyMessage.isBlank())muted(g,propertyMessage,x+15,382);return;
        }
        if(snapPanel){
            int r=right();panel(g,r,48,217,405);label(g,"吸附规则",r+14,64,1.6f);
            EditorStyle.fieldCaption(g,"高度 Y","米",r+13,273,90);
            EditorStyle.fieldCaption(g,"平行距离","米",r+110,273,90);
            EditorStyle.fitLabel(g,"平行距离为中心线距离，留空由起点确定",r+13,389,190,.95f,EditorStyle.MUTED);
            EditorStyle.fitLabel(g,"面板外：中键旋转 · 滚轮缩放",r+13,403,190,.95f,EditorStyle.MUTED);
            var lines=EditorStyle.font().split(Component.literal(status),190);
            for(int i=0;i<Math.min(2,lines.size());i++)g.drawString(EditorStyle.font(),lines.get(i),r+13,424+11*i,EditorStyle.MUTED,false);
            return;
        }
        if(precise){int r=right();panel(g,r,48,217,345);label(g,"精确坐标",r+14,64,1.6f);muted(g,"起点 X Y Z",r+14,92);muted(g,"终点 X Y Z",r+14,158);if(curved)muted(g,circular?"圆弧经过点 X Y Z":"经过点 X Y Z（分号分隔）",r+14,224);muted(g,status,r+14,359);return;}
        if(speedPanel&&mode.equals("框选")){
            if(containsRail()){
                int x=right();panel(g,x,48,217,railOnly()?285:150);label(g,railOnly()?"铁路路基属性":"混合选区",x+13,65,1.5f);
                muted(g,railOnly()?"接触网 · 预览后确认":"请分别选择公路或铁路路基",x+13,109);drawNotice(g,12,false);return;
            }
            int x=right();panel(g,x,48,217,412);EditorStyle.fieldCaption(g,"整路绝对标高 Y","米",x+13,222,190);label(g,"道路属性",x+13,65,1.5f);
            var edges=selectedEdges();
            boolean mixed=edges.stream().map(e->List.of(e.profile(),e.structure(),e.leftBoundary(),e.rightBoundary())).distinct().limit(2).count()>1;
            muted(g,"已选 "+edges.size()+" 段 · "+(mixed?"多种配置":"相同配置"),x+13,94);
            muted(g,"限速 km/h · 0 表示未设置",x+13,122);drawNotice(g,12,false);return;
        }
        if(naming){int x=canvasWidth()/2-130;panel(g,x,180,260,142);label(g,"保存个人横截面蓝图",x+12,193,1.5f);if(!propertyMessage.isBlank())muted(g,propertyMessage,x+12,305);return;}
        int w=canvasWidth(),r=right();
        if(mode.equals("边界 / 地形")){boundaryPanel.draw(g);return;}
        boolean section=mode.equals("横截面");
        if(section)g.fill(0,0,w,H,0xfc25343b);
        drawToolbars(g,w);
        if((drawingHud()||facilityRotationActive())&&hints){
            int x=192;
            String wheel=facilityRotationActive()?"Ctrl+滚轮旋转":"Ctrl+滚轮调速";
            EditorStyle.fitLabel(g,"WASD 平移 · "+wheel+" · 空格/Shift 升降",x,5,w-225-x,1f,EditorStyle.MUTED);
            EditorStyle.fitLabel(g,"中键旋转 · 滚轮缩放 · T 俯视 · F 聚焦",x,19,w-225-x,1f,EditorStyle.MUTED);
        }else label(g,section?"横截面编辑器":"城市道路编辑器",Math.min(274,(int)(w*.29)),11,1.45f);
        if(section)EditorStyle.label(g,"预设 / 自定义",w-108,13,1.18f,EditorStyle.CYAN);
        if(freeRamp.active()){freeRamp.drawPanels(g);return;}
        if(designScreen()){
            panel(g,r,48,217,rightPanelHeight(48));label(g,mode.equals("自动立交")?(templateRoadPanel&&placeTemplate?"立交主路参数":styleList?arms+" 向立交样式":mode):mode,r+14,62,1.6f);
            String hint=mode.equals("自动立交")?(placeTemplate?(templateCenter==null?"点选模板中心":String.format(Locale.ROOT,"左键平移 · Ctrl+拖动升降 · Y %.2f · 右键取消",templateCenter.y()+templateShift.y)):(existingDiamond()?"选择上下两条主路 · 已选 "+selection.size()+" 条":"按顺序点选主路，已选 "+selection.size()+" 段")):mode.equals("路口")?"点选路口中心或一条接入道路":decorMode()?(removingDecor?"点击要移除的装饰设施":"点击地面或路面放置"+(decorPreview==null?decorKind.label:decorPreview.label())+" · 朝向 "+(15*decorRotation)+"°"):"点选需要设置设施的道路";
            if(modelMenu()){
                var catalog=com.sora.splineroads.editor.models.FacilityCatalog.current();
                if(catalog.byId().isEmpty())muted(g,"sr_facilities 中没有可用模型",r+13,94);
                hint="将模型放入当前实例的 sr_facilities";
            }
            int infoWidth=Math.min(w-25,430);
            panel(g,12,389,infoWidth,60);muted(g,blockMode()?"手持："+blockTool.held()+" · Ctrl+拖动升降":hint,20,398);
            var lines=EditorStyle.font().split(Component.literal(blockMode()?(blockTool.status()+" · "+SurfaceBlockTool.USE_HINT):modelMenu()?com.sora.splineroads.editor.models.FacilityCatalog.current().errors().stream().findFirst().orElse(""):status),infoWidth-18);
            for(int i=0;i<Math.min(3,lines.size());i++)g.drawString(EditorStyle.font(),lines.get(i),20,414+11*i,EditorStyle.TEXT,false);
            if(decorMode()&&!removingDecor&&decorPreview!=null&&decorPreview.gate!=null&&gateMode==BoomGate.Mode.NEARBY)
                gateArrow(g,decorPreview,gateTravel);
            if(!pairLabels.isEmpty())label(g,String.join("   ",pairLabels),15,364,.95f);
            if(mode.equals("自动立交")){
                if(templateRoadPanel&&placeTemplate){
                    muted(g,"点击上方切换主路 · 小地图高亮",r+13,120);
                    muted(g,DiamondLayout.matches(interchangeStyle)&&selectedTemplateRoad().id().equals("main_2")?"每向 = 高架 + 2 · 中央绿化带":"双向总数，每个方向占一半",r+13,207);
                    if(!interchangeStyle.supportsSlowRoads(true))muted(g,"此样式不支持人行道或非机动车道",r+13,299);
                    if(selectedTemplateRoad().id().equals("link"))muted(g,"包含中央连接段和两端过渡段",r+13,316);
                }else if(!styleList&&!placeTemplate){
                    if(existingDiamond()){
                        muted(g,"立交范围 / m · 128—4096",r+13,359);
                        muted(g,"无路口自动生成 · 多路口取两端",r+13,407);
                    }
                    muted(g,"车道、分隔、路灯继承既有主路",r+13,434);
                }
                if(!interchangePreview.isEmpty())boundaryPanel.planMap(g,interchangePreview,planPorts,planArmEnds,issues,
                    templateRoadPanel&&placeTemplate?selectedTemplateRoad().id():null);
                ringImpact.draw(g,15,239);
            }
            if(mode.equals("路口"))boundaryPanel.junctionMap(g,turnIndex);
            return;
        }
        if(mode.equals("收费站")){tollPanel.draw(g,r);return;}
        if(mode.equals("路内收费站")){inlinePanel.draw(g,r);return;}
        if(mode.equals("路口信号")){signalPanel.draw(g,r);return;}
        if(mode.equals("独立转弯车道")){
            panel(g,10,48,166,100);label(g,"通行侧",20,65,1.5f);panel(g,r,48,217,rightPanelHeight(48));label(g,"驶入方向 → 驶出方向",r+13,65,1.3f);EditorStyle.box(g,12,398,Math.min(w-24,Math.max(180,EditorStyle.font().width(status)+20)),36,EditorStyle.PANEL,EditorStyle.LINE);
            EditorStyle.label(g,status,20,409,1f,(slipChoices.isEmpty()||slipError)?0xffff6868:EditorStyle.TEXT);return;
        }
        if(mode.equals("环岛")){
            panel(g,10,48,166,100);label(g,"环岛",20,66,1.6f);panel(g,r,48,217,rightPanelHeight(48));ringImpact.draw(g,20,199);label(g,"环岛属性",r+13,62,1.5f);EditorStyle.fieldCaption(g,"中心线半径","米",r+13,88,190);
            label(g,status,17,417,1f);return;
        }
        if(section){
            int mid=202,rightEdge=w-204;
            panel(g,10,56,175,374);panel(g,mid,56,rightEdge-mid-10,374);panel(g,rightEdge,56,194,374);
            label(g,"组件库",20,72,1.6f);label(g,"横截面 · 自定义",mid+14,72,1.6f);
            label(g,"选中 · "+bandName(profile.bands().get(bandIndex)),rightEdge+14,72,1.6f);
            muted(g,String.format(Locale.ROOT,"道路宽度 %.2f m",profile.width()),mid+14,118);
            if(furniturePage){
                if(plantSpacingBox!=null)muted(g,"株距 (m)",rightEdge+16,164);
                muted(g,"灯距 (m)",rightEdge+16,321);
            }else{
                muted(g,"宽度 (m)",rightEdge+16,133);muted(g,"方向",rightEdge+16,180);
                muted(g,"材质",rightEdge+16,261);muted(g,"高差 (m)",rightEdge+16,321);
            }
            if(!propertyMessage.isBlank())muted(g,propertyMessage,mid+12,409);
            return;
        }
        panel(g,10,48,167,libraryBottom-48);
        if(catalog.isEmpty()&&(mode.equals("框选")||mode.equals("节点"))){
            panel(g,10,183,167,selectionPanelBottom-183);muted(g,"已选 "+selection.size()+" 条道路",16,186);
        }
        if(!libraryClosed){
            int lanes=(int)profile.bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR).count();
            label(g,railMode?"沿轨道路基":String.format(Locale.ROOT,"%d 车道  %.1f m",lanes,profile.width()),23,156,1.3f);
        }
        panel(g,r,48,217,rightPanelHeight(48));
        if(!propertiesClosed&&movingObjects)muted(g,"平移距离 X Y Z（米）",r+13,92);
        if(!propertiesClosed&&taperPanel.open){muted(g,"接入点里程 (m)",r+13,89);muted(g,"渐变长度 (m)",r+111,89);}
        if(!propertiesClosed&&layerPanel){muted(g,"最低高度 Y",r+13,89);muted(g,"最高高度 Y",r+111,89);EditorStyle.fitLabel(g,"Tab 切换候选",r+13,306,91,1f,EditorStyle.MUTED);}
        if(!propertiesClosed&&!movingObjects&&!layerPanel&&!taperPanel.open&&railMode){
            muted(g,"实轨 · 已选 "+railPairs.size()+" / 8 股",r+14,86);muted(g,"轨旁设施",r+14,143);
            if(railDetails){muted(g,"宽度（0 自动）",r+13,271);muted(g,"净空 (m)",r+111,271);muted(g,"柱距 (m)",r+13,317);muted(g,"线高 (m)",r+111,317);}
        }
        if(!propertiesClosed&&!movingObjects&&!layerPanel&&!taperPanel.open&&!railMode&&!rampTool){
            muted(g,"道路模式",r+14,91);muted(g,"高度 / 结构",r+14,145);
            muted(g,"吸附",r+14,197);muted(g,"地形边界",r+14,250);
            if(showClearance&&!structureMenu)muted(g,"净空 (m)",r+13,363);
        }
        int left=catalog.isEmpty()&&(mode.equals("框选")||mode.equals("节点"))?184:12;
        drawNotice(g,left,draft!=null);
        int compass=r-51;
        panel(g,compass,84,40,40);label(g,"N",compass+17,87,.9f);
        var pose=g.pose();pose.pushPose();pose.translate(compass+20,104,0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-yaw));label(g,"▲",-5,-5,1.2f);pose.popPose();
        label(g,Math.round(pitch)+"°",compass+12,113,.9f);
    }
    private void drawNotice(GuiGraphics g,int left,boolean withDraft){
        noticeLeft=left;noticeTop=454;
        if(withDraft || !status.isBlank()&&!status.equals("点击地面放置起点")){
            int mw=Math.min(440,right()-left-12);
            if(mw<35)return;
            var lines=EditorStyle.font().split(Component.literal(status),mw-18);
            int count=Math.min(3,lines.size());
            int panelHeight=12+count*13+(withDraft?16:0),top=453-panelHeight;
            noticeTop=top;noticeRight=left+mw;panel(g,left,top,mw,panelHeight);
            int row=top+6;
            if(withDraft){
                double len=draft.length();
                var first=draft.stations().get(0).center();var last=draft.stations().get(draft.stations().size()-1).center();
                String elevation=Math.abs(first.y()-last.y())<.005?String.format(Locale.ROOT,"Y %.2f",first.y()):String.format(Locale.ROOT,"Y %.2f → %.2f",first.y(),last.y());
                EditorStyle.fitLabel(g,String.format(Locale.ROOT,"%.1f m · %s",len,elevation)
                        +(parkingMouth&&parkingEdge()?" · 已对齐停车场边缘":""),left+9,row,mw-18,1.1f,EditorStyle.TEXT);
                row+=16;
            }
            for(int i=0;i<count;i++)g.drawString(EditorStyle.font(),lines.get(i),left+9,row+i*13,conflictAt==null?EditorStyle.CYAN:0xffff847e,false);
        }
    }

    EditorStyle.Control control(int x,int y,int w,int h,String title,boolean selected,Runnable action){
        return addRenderableWidget(new EditorStyle.Control(x,y,w,h,title,selected,action));
    }
    private void dismissTerrainConfirmation(){
        terrainDialog=false;
        init();
    }
    private void submit(){
        if(freeRamp.active()){freeRamp.submit();return;}
        if(waiting)return;
        if(nodeReview.active()&&queuedDraft!=null){
            if(!nodeReview.ready()){status="整批节点仍在后台校验，可继续拖动或 Esc 取消";return;}
            if(!terrainDialog&&terrainPreview!=null&&terrainPreview.getInt("Count")>0){terrainDialog=true;init();return;}
            nextRequest();nodeReview.submit(request);requestDraftJob("build",0);
            waiting=true;status="正在提交整批节点修改";init();return;
        }
        if(queuedDraft!=null&&drawingJobPreview){
            if(!drawingJobReady()){status="完整道路预览仍在后台校验，请稍候";return;}
            if(!terrainDialog&&terrainPreview.getInt("Count")>0){terrainDialog=true;init();return;}
            nextRequest();requestDraftJob("build",0);waiting=true;status="正在提交道路与路口";init();return;
        }
        if(queuedDraft!=null){
            // Native access and inline stations stay in their tools after REVIEW;
            // confirmation still reviews terrain before promoting the checked job.
            if((accessPreview||mode.equals("路内收费站"))&&!terrainDialog&&terrainPreview!=null&&terrainPreview.getString("Phase").equals("REVIEW")&&terrainPreview.getInt("Count")>0){
                terrainDialog=true;init();return;
            }
            nextRequest();requestDraftJob(terrainDialog?"build":"startDraft",0);
            waiting=true;
            status=terrainDialog?"正在提交":"正在读取施工规划";
            init();
            return;
        }
        if(!terrainDialog && terrainPreview!=null && terrainPreview.getInt("Count")>0 && (token!=null || batchToken!=null)){
            terrainDialog=true;
            init();
            return;
        }
        terrainDialog=false;
        if(batchToken!=null){
            var msg=EditorNetwork.message("batchCommit");msg.putUUID("Token",batchToken);msg.putLong("Request",nextRequest());
            if(nodeReview.active())nodeReview.submit(request);
            EditorNetwork.send(msg);batchToken=null;waiting=true;init();return;
        }
        if(end==null)return;
        if(token==null)return;
        var t=EditorNetwork.message("commit");t.putUUID("Token",token);t.putLong("Request",nextRequest());
        EditorNetwork.send(t);waiting=true;token=null;status="正在提交";init();
    }
    private void history(boolean undo){
        if(waiting)return;
        if(freeRamp.active()&&(undo?freeRamp.state.undo():freeRamp.state.redo())){freeRamp.selected=-1;freeRamp.changed(freeRamp.state.tuning());init();return;}
        if(freeRamp.active()&&freeRamp.state.start()!=null)return;
        reset();var t=EditorNetwork.message(undo?"undo":"redo");t.putLong("Request",request);
        historyRequest=request;historyUndo=undo;historyJob=null;historyPollAfter=0;
        EditorNetwork.send(t);waiting=true;status=undo?"正在撤销":"正在重做";init();
    }
    /** Completed queued builds keep their original draft identity. History is
     * explicitly requested here and must not be filtered as an old preview. */
    private boolean receiveHistoryJob(CompoundTag tag){
        if(historyRequest!=request||tag.getLong("Request")!=historyRequest)return false;
        if(!tag.hasUUID("JobId")){
            historyJob=null;historyRequest=-1;return false;
        }
        if(historyJob!=null&&!historyJob.equals(tag.getUUID("JobId")))return true;
        historyJob=tag.getUUID("JobId");historyPollAfter=net.minecraft.Util.getMillis()+250;
        boolean failed=tag.getBoolean("Error")||tag.getBoolean("Paused");
        boolean finished=Set.of("DONE","CANCELLED").contains(tag.getString("Phase"));
        if(failed||finished){
            waiting=false;historyJob=null;historyRequest=-1;
            status=failed?tag.getString(tag.getBoolean("Error")?"Text":"ErrorText"):historyUndo?"已撤销":"已重做";
            selection.clear();init();return true;
        }
        waiting=true;status=(historyUndo?"正在撤销道路":"正在重做道路")+" · "+tag.getInt("Built")+" / "+tag.getInt("Total");
        init();return true;
    }
    private void copySelection(){
        clipboard.clear();clipboard.putAll(wholeSelection(selection));
        status="已复制 "+clipboard.size()+" 段道路 · 指向目的地后 Ctrl+V";
    }
    private void batch(String op,Point3 delta){batch(op,delta,false);}
    private boolean lockedRampSectionSelection(){
        for(var id:wholeSelection(selection).keySet()){
            var surface=CityEditor.surface(id);if(surface==null)continue;var options=surface.segment().edge().rampOptions();
            if(options!=null&&!options.allowsCustomSection())return true;
        }
        return false;
    }
    private void batch(String op,Point3 delta,boolean manualQueue){
        if(op.equals("profile")&&lockedRampSectionSelection()){status="该匝道固定使用单车道无应急带断面";init();return;}
        var selected=switch(op){
            case "copy" -> clipboard;
            case "reverseTraffic" -> directionSelection();
            case "roadName","speedLimit" -> propertySelection(selection);
            case "move","profile","delete","boundary","structure","bridgeDesign","elevation","bakeDeck" -> wholeSelection(selection);
            default -> selection;
        };
        if(waiting||selected.isEmpty()&&!op.equals("roundabout")&&!op.equals("interchange")){status="请先选择路段";return;}
        var msg=EditorNetwork.message("batchPrepare");if(manualQueue)msg.putBoolean("ManualQueue",true);
        var list=new net.minecraft.nbt.ListTag();
        selected.forEach((id,rev)->{var item=new CompoundTag();item.putUUID("Id",id);item.putLong("Version",rev);list.add(item);});
        msg.put("Selected",list);msg.putString("Op",op);
        if(op.equals("railWire"))msg.putBoolean("Wire",requestedWire);
        if(op.equals("railFence"))msg.putString("Fence",requestedFence.name());
        if(op.equals("interchange")){
            if(existingDiamond()){
                double range;
                try{range=Double.parseDouble(diamondRange.trim());}catch(NumberFormatException e){status="请输入有效的菱形立交范围";return;}
                if(!Double.isFinite(range)||range<128||range>4096){status="菱形立交范围应为 128 至 4096 米";return;}
                msg.putDouble("DiamondRange",range);
            }
            if(manualQueue&&inspection!=null)msg.putUUID("Inspection",inspection);
            msg.putBoolean("AdjustEndpoints",adjustEndpoints);msg.putBoolean("AllowLowering",allowLowering);msg.putBoolean("Place",placeTemplate);msg.putBoolean("LayoutPreview",!manualQueue);
            if(interchangeStyle.selectableLoops())msg.putInt("LoopMask",loopMask);msg.putBoolean("TrumpetToll",trumpetToll&&interchangeStyle==InterchangeLayout.Style.DOUBLE_TRUMPET);msg.putString("Style",interchangeStyle.name());msg.putBoolean("Mirror",mirrored);msg.putInt("Angle",templateAngle);msg.putIntArray("Pairs",Arrays.copyOf(portMap,arms));
            if(templateCenter!=null)msg.put("Center",GraphStorage.point(templateCenter));
            if(placeTemplate)InterchangeOptions.writeRoads(msg,interchangeStyle,templateOptions());
        }
        if(op.equals("elevation"))msg.putDouble("Elevation",Double.parseDouble(elevationInput));
        if(op.equals("roadName"))msg.putString("RoadName",roadNameInput);
        if(op.equals("speedLimit"))msg.putInt("SpeedLimit",Integer.parseInt(limitInput));
        if(op.equals("restoreSlip"))msg.putUUID("Node",templateNode);
        if(op.equals("turn")||op.equals("slip")||op.equals("restoreSlip"))msg.putUUID("DraftId",draftId);
        if(op.equals("slip")){msg.putUUID("Node",templateNode);msg.putUUID("Main",slipChoice.from());msg.putUUID("ToArm",slipChoice.to());msg.putBoolean("LeftTraffic",slipLeft);}
        if(op.equals("roundabout")){
            if(editRing!=null)msg.putUUID("Ring",editRing);
            msg.put("Center",GraphStorage.point(ringCenter));msg.putDouble("Radius",Double.parseDouble(ringRadius.trim()));msg.putInt("Lanes",ringLanes);
            msg.putBoolean("LeftTraffic",ringLeft);msg.putBoolean("OuterRail",ringRail);msg.putString("Structure",structure.name());msg.putDouble("Clearance",Double.parseDouble(clearance));
        }
        if(op.equals("profile")||op.equals("bridgeDesign"))GraphStorage.writeProfile(msg,profile);
        if(op.equals("inlineToll"))msg.putDouble("Station",inlinePanel.localMeter());
        if(op.equals("inlineToll")||op.equals("refitToll")){msg.put("Toll",GraphStorage.toll(inlinePanel.config()));msg.putUUID("DraftId",draftId);}
        if(op.equals("gantry")&&gantryEdit!=null)msg.merge(gantryEdit);
        if(op.equals("structure")||op.equals("bridgeDesign"))msg.putString("Structure",structure.name());
        if(op.equals("boundary")&&boundaryEdit!=null)msg.merge(boundaryEdit);
        if(Set.of("turn","signal","rampSign","junctionFixture").contains(op)&&turnEdit!=null)msg.merge(turnEdit);
        if(op.equals("taper")&&taperRequest!=null)msg.merge(taperRequest);
        if(op.equals("split"))msg.putDouble("Fraction",.5);
        if(delta!=null)msg.put("Offset",GraphStorage.point(delta));
        if(op.equals("node")){msg.putUUID("Node",dragNode);msg.put("Position",GraphStorage.point(dragPosition));}
        if(op.equals("handle")){msg.putBoolean("Outgoing",outgoingHandle);msg.put("Position",GraphStorage.point(dragPosition));}
        boolean interchange=op.equals("interchange");
        // The submission consumes the checked plan. Keep it on the server until the request arrives.
        if(interchange&&manualQueue&&inspection!=null){inspectionRequested=false;inspection=null;}
        invalidate();msg.putLong("Request",request);
        if(interchange){inspectionRequested=!manualQueue;waiting=manualQueue;}
        EditorNetwork.send(msg);status="正在计算影响范围";
    }
    @Override public boolean isPauseScreen(){return false;}
    void opticalPose(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles event){
        if(event.getCamera().getEntity()!=camera)return;
        event.getCamera().setPosition(camera.position());event.setYaw(yaw);event.setPitch(pitch);event.setRoll(0);
    }
    private Vec3 pointing(double x,double y){
        var view=mc.gameRenderer.getMainCamera();var origin=view.getPosition();
        var dir=view.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var hit=mc.level.clip(new ClipContext(origin,origin.add(dir.scale(510)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,camera));
        double reach=hit.getType()==HitResult.Type.BLOCK?origin.distanceTo(hit.getLocation()):510;
        var deck=ContinuousCollision.pick(mc.level,origin,dir,reach);
        return deck!=null?deck:hit.getType()==HitResult.Type.BLOCK?hit.getLocation():null;
    }
    private Vec3 selectionCenter(){
        if(mode.equals("路内收费站")){var at=inlinePanel.focus();if(at!=null)return new Vec3(at.x(),at.y(),at.z());}
        if(mode.equals("龙门架")){var at=gantryPanel.focus();if(at!=null)return new Vec3(at.x(),at.y(),at.z());}
        if(selection.isEmpty())return null;
        AABB bounds=null;
        for(var id:selection.keySet()){
            var road=CityEditor.surface(id);if(road==null)continue;
            for(var station:road.ribbon().stations()){
                var p=station.center();var at=new AABB(p.x(),p.y(),p.z(),p.x(),p.y(),p.z());
                bounds=bounds==null?at:bounds.minmax(at);
            }
        }
        return bounds==null?null:bounds.getCenter();
    }
    private void startOrbit(){
        orbitAnchor=selectionCenter();
        if(orbitAnchor==null)orbitAnchor=pointing(width*.5,height*.5);
        if(orbitAnchor==null)orbitAnchor=pivot;
        rotating=true;
    }
    private void orbit(double dx,double dy){
        var old=orientation();yaw+=(float)dx*.35f;pitch=Mth.clamp(pitch+(float)dy*.35f,-5,90);
        var rotation=orientation().mul(old.conjugate());
        var delta=pivot.subtract(orbitAnchor);var offset=new org.joml.Vector3d(delta.x,delta.y,delta.z).rotate(rotation);
        pivot=orbitAnchor.add(offset.x,offset.y,offset.z);updateCamera();
    }
    private org.joml.Quaterniond orientation(){
        return new org.joml.Quaterniond().rotationYXZ(Math.toRadians(-yaw),Math.toRadians(pitch),0);
    }
    private void updateCamera(){
        var forward=Vec3.directionFromRotation(pitch,yaw);
        var p=pivot.subtract(forward.scale(zoom));
        camera.moveTo(p.x,p.y,p.z,yaw,pitch);
        camera.setOldPosAndRot();
    }
    private int viewTicks;
    private long sentCenter=Long.MIN_VALUE;
    private int sentRadius,sentEffectiveRadius;
    private UUID viewRequest;
    private boolean awaitingCameraChunks;
    void cameraChunksSent(UUID request,long center,int radius){
        if(!request.equals(viewRequest)||!awaitingCameraChunks||center!=sentCenter||radius<2||radius>Math.min(32,sentRadius))return;
        awaitingCameraChunks=false;
        var level=mc.level;
        var area=mc.levelRenderer.viewArea;
        if(level==null||level!=camera.level()||area==null)return;
        // Full chunk packets enqueue their light updates before the completion reply.
        level.queueLightUpdate(()->{
            if(mc.screen==this&&mc.level==level&&mc.levelRenderer.viewArea==area&&request.equals(viewRequest)
                    &&camera.chunkPosition().toLong()==sentCenter&&mc.options.renderDistance().get()==sentRadius){
                mc.levelRenderer.needsUpdate();
            }
        });
    }
    @Override public void tick(){
        if(mc.player==null || mc.level!=camera.level() || !mc.player.isCreative()){onClose();return;}
        if(parking()&&parkingPanel.selected()&&!waiting)parkingPanel.advance();
        var pos=camera.chunkPosition();viewTicks++;
        if(historyJob!=null&&historyRequest==request&&net.minecraft.Util.getMillis()>=historyPollAfter){
            var packet=EditorNetwork.message("draftJob");packet.putString("Op","list");packet.putUUID("JobId",historyJob);packet.putLong("Request",historyRequest);
            historyPollAfter=net.minecraft.Util.getMillis()+500;EditorNetwork.send(packet);
        }
        if(awaitingDraftReview&&viewTicks%8==0){
            awaitingDraftReview=false;requestDraftJob("list",0);
        }
        if(viewTicks%5==1){
            int radius=mc.options.renderDistance().get();
            int effective=mc.options.getEffectiveRenderDistance();
            boolean moved=pos.toLong()!=sentCenter||effective!=sentEffectiveRadius;
            if(moved||radius!=sentRadius||viewTicks%40==1){
                sentRadius=radius;
                if(moved){
                    sentCenter=pos.toLong();sentEffectiveRadius=effective;
                    viewRequest=UUID.randomUUID();awaitingCameraChunks=true;
                }
                var packet=EditorNetwork.message("cameraView");packet.putLong("Center",sentCenter);
                packet.putInt("Radius",sentRadius);packet.putUUID("ViewRequest",viewRequest);EditorNetwork.send(packet);
            }
        }
        if(mode.equals("施工任务")){jobPanel.tick();return;}
        freeRamp.tick();
        if(wasActive&&!mc.isWindowActive()){rising=false;leftShift=false;rightShift=false;}
        wasActive=mc.isWindowActive();
        if(getFocused() instanceof EditBox)return;
        var ahead=Vec3.directionFromRotation(0,yaw);
        var right=new Vec3(-ahead.z,0,ahead.x);
        double x=(down(GLFW.GLFW_KEY_D)?1:0)-(down(GLFW.GLFW_KEY_A)?1:0);
        double z=(down(GLFW.GLFW_KEY_W)?1:0)-(down(GLFW.GLFW_KEY_S)?1:0);
        double vertical=(rising?1:0)-(leftShift||rightShift?1:0);
        if(x!=0||z!=0||vertical!=0){
            double step=zoom*.025*CAMERA_SPEEDS[cameraSpeed];
            pivot=pivot.add(ahead.scale(z*step)).add(right.scale(x*step)).add(0,vertical*step,0);updateCamera();
        }
    }
    private boolean down(int key){return com.mojang.blaze3d.platform.InputConstants.isKeyDown(mc.getWindow().getWindow(),key);}
    /** Settings keep their own input region while the uncovered world remains a camera viewport. */
    private boolean cameraInView(double x,double y){
        if(!snapPanel)return inView(x,y);
        if(helpPanel||terrainDialog||bridgePanel)return false;
        double u=x/scale(),v=y/scale();
        return u>=0&&u<canvasWidth()&&v>36&&v<459&&!(u>=right()&&u<=right()+217&&v>=48&&v<=453);
    }
    private boolean inView(double x,double y){
        double u=x/scale(),v=y/scale();
        if(helpPanel||snapPanel)return false;
        if(freeRamp.active())return v>36&&v<459&&!(u>=10&&u<=177&&v>=48&&v<=(freeRamp.selected>=0?336:176))&&!(u>=right()&&v>=48&&v<=rightPanelBottom)&&!(u>=noticeLeft&&u<=noticeRight&&v>=noticeTop&&v<=453);
        if(parking()||mode.equals("标线")||mode.equals("植树"))return !terrainDialog&&v>36&&v<459&&!(u>=right()&&v>=48&&v<=rightPanelBottom)&&!(u>=noticeLeft&&u<=noticeRight&&v>=noticeTop&&v<=453);
        if(designScreen()&&!terrainDialog)return v>36&&v<459&&!(u>=right()&&v>=48&&v<=rightPanelBottom);
        if((mode.equals("收费站")||mode.equals("路内收费站"))&&!precise&&!terrainDialog)return v>36&&v<458&&!(u>=10&&u<=177&&v>=48&&v<=238)&&!(u>=right()&&v>=48&&v<=rightPanelBottom)&&!(u<437&&v>=395&&v<=441)&&!(mode.equals("路内收费站")&&u>=10&&u<=199&&v>=243&&v<=293);
        if(mode.equals("独立转弯车道")||mode.equals("环岛"))return v>36&&v<458 &&
            !(u>=10&&u<=177&&v>=48&&v<=148) && !(u>=right()&&v>=48&&v<=rightPanelBottom);
        if(editingDecor())return v>36&&v<459&&!(u>=right()&&v>=48&&v<=258)&&!(u<402&&v>=396&&v<=446);
        if(editingFixture())return v>36&&v<459&&!(u>=right()&&v>=48&&v<=357)&&!(u<352&&v>=410&&v<=446);
        if(mode.equals("龙门架"))return v>36&&v<459&&!(u>=10&&u<=177&&v>=48&&v<=397)&&!(u>=10&&u<=232&&v>=398&&v<=453)&&!(u>=right()&&u<=canvasWidth()-10&&v>=48&&v<=rightPanelBottom);
        if(mode.equals("路口信号"))return v>36&&v<458&&!(u>=10&&u<=177&&v>=48&&v<=181)&&!(u>=right()&&v>=48&&v<=rightPanelBottom);
        return !bridgePanel && !snapPanel && !precise && !naming && !terrainDialog && !mode.equals("施工任务") && !mode.equals("横截面") && !mode.equals("边界 / 地形") && v>36 && v<458 &&
            !(u>=10 && u<=177 && v>=48 && v<=libraryBottom) &&
            !(u>=right() && u<=canvasWidth()-10 && v>=48 && v<=rightPanelBottom) &&
            !((mode.equals("框选")||mode.equals("节点"))&&catalog.isEmpty()&&u>=10&&u<=177&&v>=183&&v<=selectionPanelBottom) &&
            !(mode.equals("框选")&&speedPanel&&u>=right()&&u<=canvasWidth()-10&&v>=48) &&
            !(drawingHud()&&u>=noticeLeft&&u<=noticeRight&&v>=noticeTop&&v<=453);
    }
    private boolean selectAt(double x,double y,boolean additive){
        var cam=mc.gameRenderer.getMainCamera();var origin=cam.getPosition();
        var dir=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        double reach=510;
        if(!xray){
            var obstruction=mc.level.clip(new ClipContext(origin,origin.add(dir.scale(reach)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,camera));
            if(obstruction.getType()==HitResult.Type.BLOCK)reach=origin.distanceTo(obstruction.getLocation())+.02;
        }
        var hits=ContinuousCollision.roadHits(mc.level,origin,dir,reach,this::eligible).stream().map(ContinuousCollision.RoadHit::id).toList();
        if(!additive)selection.clear();
        if(hits.isEmpty()){previousHits=List.of();status="光标处没有可选道路";return !selection.isEmpty();}
        hitIndex=hits.equals(previousHits)&&Math.hypot(x-hitX,y-hitY)<=3*scale()?(hitIndex+1)%hits.size():0;
        previousHits=hits;hitX=x;hitY=y;
        var id=hits.get(hitIndex);
        if(mode.equals("自动立交")&&!placeTemplate&&!interchangeStyle.supportsSlowRoads(false)&&NewRampPolicy.restricted(CityEditor.surface(id).segment().edge().profile())){
            status=InterchangeLayout.SLOW_ROAD_HINT;return false;
        }
        if(!propertySelection(selection).containsKey(id))selection.put(id,CityEditor.surface(id).version());
        if(mode.equals("框选")&&containsRail()){speedPanel=true;propertiesClosed=false;}
        else if(speedPanel)readRoadProperties();
        status="已选 "+selection.size()+" 条道路 · 候选 "+(hitIndex+1)+" / "+hits.size();
        return true;
    }
    private double referenceY(){
        if(fixedY!=null)return fixedY;
        var point=start==null?hover:start;
        return point==null?mc.player.getY():point.y();
    }
    private static Point3 atY(Point3 p,double y){return p==null?null:new Point3(p.x(),y,p.z());}
    private void toggleLevel(){
        if(waiting)return;
        if(levelLocked){
            levelLocked=levelFromFirst=heightSnap=pickingHeight=false;fixedY=null;heightInput=null;
            invalidate();rebuild(end==null?hover:end);
            if(end!=null)prepare();else status="水平已关闭 · 后续落点跟随地形";
            init();return;
        }
        levelLocked=true;
        if(start==null){levelFromFirst=true;fixedY=null;heightInput=null;status="点选起点，其余点将沿用起点标高";init();}
        else applyHeight(start.y());
    }
    private boolean cardinalDraft(){
        return cardinalStraight&&!curved&&!rampTool&&!railMode&&!constrainedParallel()&&(mode.equals("绘制")||mode.equals("节点"));
    }
    private void alignCardinalDraft(){
        if(!cardinalDraft()||start==null)return;
        var nextEnd=RoadSnapping.cardinal(end,start);var nextHover=RoadSnapping.cardinal(hover,start);
        if(!Objects.equals(end,nextEnd))snapEnd=null;
        if(!Objects.equals(hover,nextHover))snapHover=null;
        end=nextEnd;hover=nextHover;
    }
    private void toggleCardinalStraight(){
        if(waiting||curved)return;
        cardinalStraight=!cardinalStraight;alignCardinalDraft();
        invalidate();rebuild(end==null?hover:end);
        if(end!=null)prepare();
        else status=cardinalStraight?"正方向校准已开启 · 直线沿正东 / 南 / 西 / 北，高度保持独立":"正方向校准已关闭";
        init();
    }
    private Point3 cardinalPick(Point3 raw){
        var aimed=RoadSnapping.constrain(raw,start,snapStart,drawingSnapModes(),angleStep,gridStep,true);
        var hit=ContinuousCollision.snap(mc.level,aimed,snaps,1.5,this::eligible);
        if(hit!=null&&RoadSnapping.cardinalHit(hit.point(),start,aimed)
                &&(fixedY==null||Math.abs(hit.point().y()-fixedY)<1e-6)){
            snapHover=hit;return hit.point();
        }
        return parkingSnap(fixedY==null?aimed:atY(aimed,fixedY));
    }
    private void applyHeight(double y){
        if(waiting)return;
        if(!Double.isFinite(y)||y<mc.level.getMinBuildHeight()||y>=mc.level.getMaxBuildHeight()){status="路面 Y 超出世界高度";return;}
        if(lockedParallel()){
            levelFromFirst=false;parallelY=y;fixedY=y;heightInput=Double.toString(y);if(heightSnap)snapHeightInput=heightInput;
            updateParallel(null);if(end!=null)prepare();init();return;
        }
        if(autoParallel()){
            parallelY=y;fixedY=y;heightInput=Double.toString(y);if(heightSnap)snapHeightInput=heightInput;
            if(parallelRange!=null)parallelRange=new ParallelRoadGeometry.Range(parallelRange.from(),parallelRange.to(),parallelRange.lateral(),y);
            invalidate();showParallelRange(end!=null);if(end!=null)prepare();init();return;
        }
        if(start!=null&&Math.abs(start.y()-y)>1e-6){startId=null;snapStart=null;}
        if(end!=null&&Math.abs(end.y()-y)>1e-6)snapEnd=null;
        levelFromFirst=false;fixedY=y;heightInput=Double.toString(y);if(heightSnap)snapHeightInput=heightInput;if(lockedParallel())parallelY=y;start=atY(start,y);end=atY(end,y);bend=atY(bend,y);hover=atY(hover,y);
        throughPoints.replaceAll(p->atY(p,y));lastThroughSnap=null;snapHover=null;
        invalidate();rebuild(end==null?hover:end);
        if(end!=null)prepare();else status="已锁定整段路面 Y = "+heightInput;
        init();
    }
    private EnumSet<RoadSnapping.Mode> drawingSnapModes(){
        var values=EnumSet.copyOf(snaps);values.remove(RoadSnapping.Mode.GRID);values.remove(RoadSnapping.Mode.PARALLEL);return values;
    }
    private Point3 pick(double x,double y){
        if(freeRamp.active())return freeRamp.pickPoint(x,y);
        snapHover=null;
        if(autoParallel()){
            if(pickingParallel||pickingHeight)return null;
            var pointer=onPlane(x,y,parallelY);if(pointer==null)return null;
            if(start==null||end!=null)return pointer;
            var range=activeParallelRange();
            var at=ParallelRoadGeometry.project(parallelSources,pointer);
            parallelRange=new ParallelRoadGeometry.Range(range.from(),at.position(),range.lateral(),range.y());
            showParallelRange(false);
            return ParallelRoadGeometry.point(parallelSources,at.position(),parallelRange.lateral(),parallelRange.y());
        }
        if(fixedY!=null&&!rampTool&&!railMode&&mode.equals("绘制")){
            var at=onPlane(x,y,fixedY);if(at==null)return null;
            if(cardinalDraft()&&start!=null)return cardinalPick(at);
            var hit=ContinuousCollision.snap(mc.level,at,snaps,1.5,this::eligible);
            if(hit!=null&&Math.abs(hit.point().y()-fixedY)<1e-6){snapHover=hit;return hit.point();}
            return parkingSnap(atY(RoadSnapping.constrain(at,start,snapStart,drawingSnapModes(),angleStep,gridStep),fixedY));
        }
        var cam=mc.gameRenderer.getMainCamera();
        var origin=cam.getPosition();
        var dir=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        var hit=mc.level.clip(new ClipContext(origin,origin.add(dir.scale(510)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,camera));
        double reach=hit.getType()==HitResult.Type.BLOCK?origin.distanceTo(hit.getLocation()):510;
        Vec3 deck;
        if(layerLocked){
            var hits=ContinuousCollision.roadHits(mc.level,origin,dir,xray?510:reach,this::eligible);
            deck=hits.isEmpty()?null:origin.add(dir.scale(hits.get(0).distance()));
        }else deck=ContinuousCollision.pick(mc.level,origin,dir,reach);
        if(deck==null && (hit.getType()!=HitResult.Type.BLOCK||hit.getDirection()!=net.minecraft.core.Direction.UP))return null;
        var p=deck==null?hit.getLocation():deck;
        var raw=new Point3(p.x,Math.rint(p.y*4096)/4096+relativeHeight,p.z);
        if((!mode.equals("绘制")&&!mode.equals("收费站"))||railMode)return raw;

        if(cardinalDraft()&&start!=null)return cardinalPick(raw);
        snapHover=ContinuousCollision.snap(mc.level,raw,snaps,1.5,this::eligible);
        if(snapHover!=null)return snapHover.point();
        return parkingSnap(RoadSnapping.constrain(raw,start,snapStart,drawingSnapModes(),angleStep,gridStep));
    }
    private boolean parkingEdge(){
        return mode.equals("绘制")&&!railMode&&!rampTool&&!freeDrawing&&!circular&&!constrainedParallel()&&
                snaps.contains(RoadSnapping.Mode.EDGE)&&(structure==RoadGraph.Structure.AUTO||structure==RoadGraph.Structure.GROUND);
    }
    private Point3 parkingSnap(Point3 at){return parkingEdge()?RoadAccess.snap(mc.level,at,draftProfile(),handle==0?end:start):at;}
    private RoadCurve curve(Point3 last){
        var c=unseatedCurve(last);
        return parkingEdge()?RoadAccess.land(mc.level,c,draftProfile()):c;
    }
    private RoadCurve unseatedCurve(Point3 last){
        if(!curved || bend==null)return RoadCurve.line(start,last);
        var out=start.mix(bend,2.0/3);var in=last.mix(bend,2.0/3);
        if(snaps.contains(RoadSnapping.Mode.TANGENT)){
            if(snapStart!=null)out=RoadSnapping.align(start,out,snapStart.tangent());
            var target=end!=null?snapEnd:snapHover;if(target!=null)in=RoadSnapping.align(last,in,target.tangent());
        }
        return new RoadCurve(start,out,in,last);
    }
    private void writePath(CompoundTag t){
        if(constrainedParallel()){
            if(autoParallel()&&activeParallelRange()==null)throw new IllegalArgumentException("请先设置平行道路起点");
            t.putUUID("ParallelRoad",parallelRoad);t.putDouble("ParallelDistance",autoParallel()?Math.abs(parallelRange.lateral()):parallelDistance);t.putInt("ParallelSide",autoParallel()?(parallelRange.lateral()<0?-1:1):parallelSide);t.putDouble("ParallelY",start.y());
            if(autoParallel()){t.putDouble("ParallelFrom",parallelRange.from());t.putDouble("ParallelTo",parallelRange.to());}
            var versions=new net.minecraft.nbt.ListTag();parallelVersions.forEach((id,version)->{var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",version);versions.add(row);});t.put("ParallelReferences",versions);return;
        }
        if(circular&&bend!=null)t.put("ArcThrough",GraphStorage.point(bend));
        if(freeDrawing){var list=new net.minecraft.nbt.ListTag();for(var point:throughPoints)list.add(GraphStorage.point(point));t.put("Via",list);}
    }
    private List<Point3> draftHandles(){
        if(freeRamp.active())return List.of();
        var result=new ArrayList<Point3>(3+throughPoints.size());
        Collections.addAll(result,start,bend,end);result.addAll(throughPoints);return result;
    }
    private void finishThrough(){
        if(throughPoints.isEmpty()){status="先点击至少一个终点";return;}
        end=throughPoints.remove(throughPoints.size()-1);snapEnd=lastThroughSnap;
        rebuild(end);prepare();
    }
    private List<RoadCurve> authoredCurves(Point3 last){
        if(constrainedParallel()&&!parallelCurves.isEmpty())return parallelCurves;
        if(freeDrawing){
            var via=throughPoints;
            if(end==null&&!via.isEmpty()&&via.get(via.size()-1).distance(last)<.001)via=via.subList(0,via.size()-1);
            return ThroughRoute.curves(start,via,last);
        }
        return circular&&bend!=null?CircularRoute.through(start,bend,last):List.of(curve(last));
    }
    private DrawnAccessDraft.Contact accessContact(RoadSnapping.Hit hit){
        if(hit==null||hit.road()==null)return null;
        var surface=CityEditor.surface(hit.road());if(surface==null)return null;
        return new DrawnAccessDraft.Contact(hit,surface.segment(),hit.node()==null?0:ContinuousCollision.incidentRoads(mc.level,hit.node()).size());
    }
    private DrawnAccessDraft.Match matchAccess(Point3 last){
        if(!mode.equals("绘制")||rampTool||railMode||start==null||last==null)return null;
        var match=DrawnAccessDraft.match(draftProfile(),authoredCurves(last),accessContact(snapStart),accessContact(end==null?snapHover:snapEnd),accessGroundFlow);
        if(levelLocked&&match!=null)
            throw new IllegalArgumentException("水平已锁定起点标高；连接不同标高的地面道路前请关闭水平");
        if(match!=null&&cardinalDraft()){
            var anchor=match.targetAtStart()?start:last;
            if(!RoadSnapping.cardinal(match.landing(),anchor).equals(match.landing()))
                throw new IllegalArgumentException("接入落点偏离正方向，请移动端点或关闭正方向校准");
        }
        return match;
    }
    private void cycleAccessDirection(){
        if(waiting||accessDraft==null)return;
        var lanes=LaneTapers.lanes(accessDraft.host().edge().profile());
        var choices=new ArrayList<CrossSection.Flow>();choices.add(CrossSection.Flow.NONE);
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE))
            if(lanes.stream().anyMatch(l->l.flow().permits(flow)))choices.add(flow);
        accessGroundFlow=choices.get((choices.indexOf(accessGroundFlow)+1)%choices.size());
        invalidate();rebuild(end==null?hover:end);if(end!=null)prepare();init();
    }
    private boolean parkingMouth;
    private void rebuild(Point3 last){
        parkingMouth=false;
        if(freeRamp.active()){freeRamp.changed(false);return;}
        draft=null;tollDraft=List.of();accessDraft=null;
        if(levelLocked&&start!=null&&!rampTool&&!railMode&&mode.equals("绘制")){
            double y=start.y();fixedY=y;heightInput=Double.toString(y);if(heightSnap)snapHeightInput=heightInput;levelFromFirst=false;
            if(end!=null&&Math.abs(end.y()-y)>1e-6)snapEnd=null;
            if(hover!=null&&Math.abs(hover.y()-y)>1e-6)snapHover=null;
            if(throughPoints.stream().anyMatch(p->Math.abs(p.y()-y)>1e-6))lastThroughSnap=null;
            end=atY(end,y);bend=atY(bend,y);hover=atY(hover,y);last=atY(last,y);
            throughPoints.replaceAll(p->atY(p,y));
        }
        if(start==null || last==null || start.distance(last)<1e-7)return;
        try{
            if(mode.equals("收费站")){
                var axis=RoadCurve.line(start,last);draft=RoadRibbon.of(axis);
                var a=new RoadGraph.Node(draftId,start);var b=new RoadGraph.Node(UUID.randomUUID(),last);
                var edge=new RoadGraph.Edge(draftId,mc.player.getUUID(),a.id(),b.id(),axis.out(),axis.in(),profile,Double.parseDouble(clearance),structure);
                var station=TollStation.plan(new RoadGraph.Segment(a,b,edge),tollPanel.config());
                tollDraft=station.stream().map(s->{var ribbon=s.ribbon();return new TollDraft(ribbon,s.edge().profile(),RoadPaint.strips(s,ribbon,ribbon));}).toList();
            }else{
                var access=matchAccess(last);
                accessDraft=access;
                if(access!=null)drawingProfile=access.profile();
                if(access!=null&&end!=null){
                    if(access.targetAtStart()){end=access.landing();last=end;}
                    else {start=access.landing();startId=null;}
                }
                var curves=access==null?authoredCurves(last):access.curves();
                if(access==null&&parkingEdge()&&curves.size()==1){
                    boolean a=RoadAccess.onRim(mc.level,start,draftProfile());
                    boolean b=RoadAccess.onRim(mc.level,last,draftProfile());
                    parkingMouth=a||b;
                    draft=RoadRibbon.of(curves.get(0),a,b);
                }else draft=CircularRoute.ribbon(curves);
            }
        }catch(IllegalArgumentException ex){status=ex.getMessage();}
    }
    private void invalidate(){invalidate(false);}
    private void invalidate(boolean keepNodeEdits){
        historyJob=null;historyRequest=-1;
        if(!keepNodeEdits)nodeEdits.clear();
        previewTransfer.reset();reviewingSlip=false;accessPreview=false;drawingJobPreview=false;drawingPreviewId=null;cancelTemplatePreview();slopeWarnings.clear();
        var nodeDraft=nodeReview.abandon();
        if((inspectionRequested||inspection!=null||batchToken!=null||nodeDraft!=null)&&mc.getConnection()!=null){
            var cancel=EditorNetwork.message("cancel");if(nodeDraft!=null)cancel.putUUID("NodeDraft",nodeDraft);EditorNetwork.send(cancel);
        }
        inspectionRequested=false;templateDragAnchor=null;templateShift=Vec3.ZERO;inspection=null;inspectionClear=false;issues.clear();reasons.clear();issueIndex=0;boundaryPanel.clearMap();interchangePreview.forEach(CityEditor::release);interchangePreview.clear();if(interchangePreviewIndex!=null)interchangePreviewIndex.close();interchangePreviewIndex=null;interchangePreviewHubs.clear();planPorts=planArmEnds=List.of();pairLabels=List.of();ringImpact.clear();token=null;batchToken=null;conflictAt=null;terrainPreview=null;queuedDraft=null;awaitingDraftReview=false;crossingPreview.clear();socketPreview.clear();clearLanePreview();removalPreview.clear();railPreviewParts=List.of();staged.values().forEach(CityEditor::release);staged.clear();stagedFixtures.clear();terrainDialog=false;nextRequest();}
    private void reset(){accessDraft=null;accessGroundFlow=CrossSection.Flow.NONE;freeRamp.reset();parallelPlacement=lockedParallel();parallelDragging=false;parallelCurves=List.of();parallelRange=null;drawingJobPreview=false;selectedDecor.clear();levelFromFirst=levelLocked;if(levelLocked){fixedY=null;heightInput=null;}handle=-1;tollDraft=List.of();throughPoints.clear();lastThroughSnap=null;freeDrawing=false;throughClick=0;start=null;startId=null;snapStart=null;snapEnd=null;snapHover=null;draftId=UUID.randomUUID();bend=null;end=null;hover=null;railStart=null;railEnd=null;railPairs.clear();railPreviewParts=List.of();extraRailPreviews.clear();draft=null;drawingProfile=null;invalidate();status=rampTool?"点选起点：道路车道、匝道、开放端口或空地":"点击地面放置起点";}
    private void prepare(){prepare(false);}
    private void prepare(boolean manualQueue){
        if(freeRamp.active()){freeRamp.prepare();return;}
        if(!constrainedParallel())alignCardinalDraft();
        invalidate();
        waiting=false;
        if(start==null || end==null)return;
        try{

            double h=Double.parseDouble(railMode?railClearance:clearance);
            if(!Double.isFinite(h)||h<=0)throw new NumberFormatException();
            if(railMode){
                if(railStart==null||railEnd==null)return;
                var r=EditorNetwork.message("railPrepare");r.putLong("From",railStart.asLong());r.putLong("To",railEnd.asLong());
                var pairs=new long[railPairs.size()*2];int i=0;for(var pair:railPairs){pairs[i++]=pair.from().asLong();pairs[i++]=pair.to().asLong();}
                r.putIntArray("CreateAxes",railPairs.stream().mapToInt(com.sora.splineroads.rail.RailSelection.Pair::createAxis).toArray());
                r.putBoolean("Embankment",railEmbankment);r.putLongArray("TrackPairs",pairs);r.putDouble("BedWidth",Double.parseDouble(bedWidth));r.putString("Structure",railStructure.name());
                r.put("Fittings",GraphStorage.fittings(new RailFittings(leftFence,rightFence,wire,Double.parseDouble(poleSpacing),Double.parseDouble(wireHeight),poleLeft,meshFence?RailFittings.Fence.MESH:RailFittings.Fence.CONCRETE)));
                writeTerrain(r);r.putLong("Request",request);r.putDouble("Clearance",h);EditorNetwork.send(r);status="读取轨道曲线";return;
            }
            rebuild(end);var access=matchAccess(end);accessPreview=access!=null;
            var curve=curve(end);
            var t=EditorNetwork.message(accessPreview?"batchPrepare":"prepare");t.putUUID("DraftId",draftId);if(manualQueue)t.putBoolean("ManualQueue",true);
            writePath(t);
            t.put("Start",GraphStorage.point(start));t.put("End",GraphStorage.point(end));
            t.put("Out",GraphStorage.point(curve.out()));t.put("In",GraphStorage.point(curve.in()));
            t.putDouble("Clearance",h);t.putLong("Request",request);
            if(mode.equals("收费站"))t.put("Toll",GraphStorage.toll(tollPanel.config()));
            GraphStorage.writeProfile(t,draftProfile());
            t.putString("Structure",structure.name());writeTerrain(t);
            if(startId!=null)t.putUUID("From",startId);if(snapEnd!=null&&snapEnd.node()!=null)t.putUUID("To",snapEnd.node());
            writePick(t,"StartPick",snapStart);writePick(t,"EndPick",snapEnd);
            if(access!=null){
                var host=CityEditor.surface(access.host().edge().id());var target=CityEditor.surface(access.target().edge().id());
                if(host==null||target==null)throw new IllegalArgumentException("连接道路已变化，请重新吸附");
                t.putString("Op","drawnAccess");t.putUUID("Host",host.segment().edge().id());t.putLong("HostVersion",host.version());t.putDouble("Station",access.station());
                t.putUUID("Target",target.segment().edge().id());t.putLong("TargetVersion",target.version());t.putUUID("Endpoint",access.endpoint());
                t.putString("GroundFlow",accessGroundFlow.name());
            }else writeOneSide(t);
            EditorNetwork.send(t);status=accessPreview?"正在预览地面道路与高架 / 地道连接":"正在校验地面和净空";
        }catch(IllegalArgumentException ex){status=ex instanceof NumberFormatException?"请输入有效的距离（米）":ex.getMessage();}
    }
    private void writeOneSide(CompoundTag tag){
        if(oneSideContact&&draftProfile().roadClass()==CrossSection.RoadClass.ORDINARY&&!railMode&&!mode.equals("收费站"))
            tag.putBoolean("OneSideContact",true);
    }
    private void writeTerrain(CompoundTag tag){
        tag.putBoolean("TerrainWork",terrainWork);tag.put("LeftBoundary",GraphStorage.policy(leftBoundary));tag.put("RightBoundary",GraphStorage.policy(rightBoundary));
    }
    private void writePick(CompoundTag tag,String key,RoadSnapping.Hit hit){
        if(hit==null||hit.road()==null||hit.mode()!=RoadSnapping.Mode.EDGE&&hit.mode()!=RoadSnapping.Mode.LANE)return;
        var surface=CityEditor.surface(hit.road());if(surface==null)return;
        var lanes=LaneTapers.lanes(surface.segment().edge().profile());
        if(lanes.isEmpty()||hit.side()==0&&lanes.stream().noneMatch(l->l.id().equals(hit.band())))return;
        tag.put(key,GraphStorage.choice(new LaneJunctions.Choice(hit.road(),hit.band(),hit.side(),surface.version())));
    }
    private void requestDraftJob(String action,int page){
        var msg=EditorNetwork.message("draftJob");
        msg.putString("Op",action);msg.putUUID("JobId",queuedDraft);msg.putInt("Page",page);
        if(reviewingSlip)msg.putBoolean("SlipPreview",true);
        if(accessPreview)msg.putBoolean("DrawnAccessPreview",true);
        if(rampTool)msg.putBoolean("RampPreview",true);
        if(nodeReview.active())msg.putBoolean("NodePreview",true);
        if(drawingJobPreview)msg.putBoolean("DrawingPreview",true);
        if(mode.equals("路内收费站"))msg.putBoolean("TollPreview",true);
        msg.putBoolean("Details",true);msg.putLong("Request",request);EditorNetwork.send(msg);
    }
    private void receiveDraftJob(CompoundTag t){
        waiting=false;awaitingDraftReview=false;
        if(!t.getBoolean("Error")&&!t.getBoolean("Paused"))readDrawingPreview(t);
        if(t.getBoolean("Error")||t.getBoolean("Paused")){
            nodeReview.failed(t.getLong("Request"));
            terrainDialog=false;
            if(mode.equals("路内收费站")){queuedDraft=null;batchToken=null;}
            if(mode.equals("独立转弯车道")||mode.equals("逐车道连接图")){reviewingSlip=false;queuedDraft=null;slipError=mode.equals("独立转弯车道");}
            status=t.getString(t.getBoolean("Error")?"Text":"ErrorText");
        }else switch(t.getString("Phase")){
            case "PLAN" -> {
                awaitingDraftReview=true;waiting=!reviewingSlip&&!nodeReview.active()&&!rampTool&&!drawingJobPreview&&!mode.equals("路内收费站");
                status=t.contains("TotalUnits")
                    ?"正在校验地形 "+t.getInt("PlannedUnits")+"/"+t.getInt("TotalUnits")+" 段"
                    :"正在规划 "+t.getInt("Planned")+"/"+t.getInt("Total")+" 段";
            }
            case "REVIEW" -> {
                if(t.getBoolean("PageOnly")&&!terrainDialog)return;
                terrainPreview=t;
                if(nodeReview.active()){
                    nodeReview.ready(t.getLong("Request"));readLanePreview(t);
                    status="整批节点预览已就绪 · Enter 确认整批，Esc 取消整批";
                }else if(reviewingSlip){
                    reviewingSlip=false;
                    readLanePreview(t);
                    status=mode.equals("逐车道连接图")?"路口预览已就绪，可确认保存":"影响范围已算出，可确认转弯车道";
                }else if(accessPreview){
                    readLanePreview(t);if(!lanePreviewRoads.isEmpty())draft=null;
                    status="连接预览已就绪 · 自动调整地面车道，可确认建造";
                }else if(rampTool){
                    readLanePreview(t);
                    if(!lanePreviewRoads.isEmpty())draft=null;
                    terrainDialog=false;status="自由匝道预览已就绪 · Enter 确认建造";
                }else if(drawingJobPreview){terrainDialog=false;status=mode.equals("收费站")?"收费站完整预览已就绪 · 确认建造":"道路与路口完整预览已就绪 · 确认建造";}
                else if(mode.equals("路内收费站")){readLanePreview(t);terrainDialog=false;status="收费站预览已就绪 · 确认变更";}
                else terrainDialog=true;
            }
            case "BUILD","DONE" -> {
                nodeReview.complete(t.getLong("Request"));
                if(mode.equals("独立转弯车道")&&junctionChild)backToJunction();
                else if(mode.equals("独立转弯车道")){selection.clear();mode="路口";}
                else if(mode.equals("路内收费站")){selection.clear();mode="设施";}
                reset();status="已提交后台施工";
            }
            default -> {terrainDialog=false;queuedDraft=null;reviewingSlip=false;status="施工任务已结束，请重新预览";}
        }
        if(!precise)init();
    }
    private void readDrawingPreview(CompoundTag tag){
        if(!tag.getBoolean("DrawingPreview")&&!drawingJobPreview)return;
        drawingJobPreview=true;
        UUID previewId=tag.hasUUID("DrawingPreviewId")?tag.getUUID("DrawingPreviewId"):null;
        if(previewId!=null&&previewId.equals(drawingPreviewId))return;
        drawingPreviewId=previewId;readLanePreview(tag);
        if(tag.contains("Crossings"))crossingPreview=tag.getList("Crossings",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(tag.contains("LaneSockets"))socketPreview=tag.getList("LaneSockets",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(tag.contains("Removal")){removalPreview.clear();for(var item:tag.getList("Removal",net.minecraft.nbt.Tag.TAG_COMPOUND))removalPreview.add(((CompoundTag)item).getUUID("Id"));}
        if(!lanePreviewRoads.isEmpty())draft=null;
    }
    private void clearLanePreview(){
        // Local node previews borrow live and staged Surfaces. Only server-created
        // preview Surfaces belong exclusively to this map.
        for(var entry:lanePreviewRoads.entrySet())if(entry.getValue()!=CityEditor.surface(entry.getKey())&&entry.getValue()!=staged.get(entry.getKey()))CityEditor.release(entry.getValue());
        lanePreviewRoads.clear();if(lanePreviewIndex!=null)lanePreviewIndex.close();lanePreviewIndex=null;
    }
    private void readLanePreview(CompoundTag t){
        if(freeRamp.applyingPreparedPreview)return;
        if(t.contains("LanePreviewRoads")){
            clearLanePreview();lanePreviewIndex=new SpatialRoads();
            var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var item:t.getList("LanePreviewContext",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var road=GraphStorage.readSegment((CompoundTag)item);roads.put(road.edge().id(),road);
            }
            for(var item:t.getList("LanePreviewRoads",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var s=GraphStorage.readSegment((CompoundTag)item);roads.put(s.edge().id(),s);
                lanePreviewRoads.put(s.edge().id(),new CityEditor.Surface(s,s.ribbon(),0));
            }
            lanePreviewIndex.installAll(roads.values());
        }
    }
    private void readStagedPreview(CompoundTag tag){
        if(freeRamp.applyingPreparedPreview)return;
        if(tag.contains("PreviewSegments"))for(var entry:tag.getList("PreviewSegments",net.minecraft.nbt.Tag.TAG_COMPOUND)){
            var road=GraphStorage.readSegment((CompoundTag)entry);var path=road.ribbon();
            CityEditor.release(staged.put(road.edge().id(),new CityEditor.Surface(road,path,0)));stagedFixtures.put(road.edge().id(),RoadFixtures.generate(road,path));
        }
    }
    void receive(CompoundTag t){
        if(t.contains("PreviewPart")){
            if(t.getLong("Request")!=request)return;
            CompoundTag complete;
            try{complete=previewTransfer.receive(t);}
            catch(IllegalArgumentException ex){
                waiting=reviewingSlip=awaitingDraftReview=false;queuedDraft=batchToken=token=null;
                slipError=true;status=ex.getMessage();init();return;
            }
            if(complete!=null)receive(complete);
            return;
        }
        if(receiveHistoryJob(t))return;
        if(freeRamp.active()&&freeRamp.stageServerPreview(t))return;
        if(freeRamp.active()&&freeRamp.receiveJob(t))return;
        if(t.contains("ConflictAt")&&(t.getLong("Request")==request||t.getBoolean("JobReply")&&mode.equals("施工任务"))){conflictAt=GraphStorage.point(t.getCompound("ConflictAt"));}
        if(t.getBoolean("Queued")){
            if(t.getLong("Request")!=request)return;
            waiting=false;
            if(mode.equals("施工任务"))jobPanel.show(t);
            else if(t.getBoolean("StartRequested")){
                nodeReview.complete(t.getLong("Request"));
                reset();
                if(mode.equals("自动立交")){templateCenter=null;selection.clear();resetPairs();}
                status=switch(t.getString("Phase")){
                    case "BUILD" -> "已开始施工 · 进度可在施工任务中查看";
                    case "DONE" -> "施工完成";
                    case "REVIEW" -> "地形变更待确认 · 请在施工任务中查看";
                    default -> "已提交后台施工 · 进度可在施工任务中查看";
                };
            }else{
                if(nodeReview.active()&&t.hasUUID("JobId")){
                    nodeReview.queued(t.getLong("Request"),t.getUUID("JobId"));queuedDraft=nodeReview.job();
                    awaitingDraftReview=queuedDraft!=null;
                    status="正在后台校验整批节点 · 可继续拖动，Esc 取消整批";init();return;
                }
                reviewingSlip=(mode.equals("独立转弯车道")||mode.equals("逐车道连接图"))&&t.hasUUID("JobId");
                queuedDraft=(end!=null||mode.equals("路内收费站")||reviewingSlip)&&t.hasUUID("JobId")?t.getUUID("JobId"):null;
                if(accessPreview&&queuedDraft!=null){awaitingDraftReview=true;waiting=true;status="正在规划地面道路连接";init();return;}
                if(rampTool&&queuedDraft!=null){awaitingDraftReview=true;waiting=false;status="正在生成匝道预览 · 可继续调整连接方式和控制点";init();return;}
                if(reviewingSlip){awaitingDraftReview=true;status=mode.equals("逐车道连接图")?"后台正在重绘路口":"后台正在计算转弯车道影响范围";init();return;}
                if(queuedDraft!=null&&(mode.equals("绘制")||mode.equals("收费站"))&&!railMode){
                    drawingJobPreview=true;awaitingDraftReview=true;readDrawingPreview(t);
                    status=mode.equals("收费站")?"收费站模型已预览 · 正在后台校验地形，可继续调整":"正在生成道路与路口完整预览 · 可继续调整";init();return;
                }
                if(queuedDraft!=null&&mode.equals("路内收费站")){
                    readLanePreview(t);removalPreview.clear();for(var item:t.getList("Removal",net.minecraft.nbt.Tag.TAG_COMPOUND))removalPreview.add(((CompoundTag)item).getUUID("Id"));
                    awaitingDraftReview=true;status="收费站模型已预览 · 正在后台校验地形";init();return;
                }
                String why=t.getString("QueueReason");
                status=(why.isBlank()?"后台规划":why)+" · 可提交施工或在施工任务中确认";
            }
            if(!precise)init();return;
        }
        if(t.getBoolean("DraftJobReply")){
            if(t.getLong("Request")==request&&queuedDraft!=null&&(!t.hasUUID("JobId")||queuedDraft.equals(t.getUUID("JobId"))))receiveDraftJob(t);
            return;
        }
        if(t.getBoolean("JobReply")){if(mode.equals("施工任务"))jobPanel.receive(t);return;}
        if(t.getLong("Request")!=request)return;
        if(t.getBoolean("ParkingProgress")){status=t.getString("Text");waiting=true;return;}
        selectedDecor.reply(t);
        waiting=false;
        if(t.getBoolean("Error")){nodeReview.failed(t.getLong("Request"));inspectionRequested=false;slipError=mode.equals("独立转弯车道");}
        if(t.getBoolean("BatchDone"))nodeReview.complete(t.getLong("Request"));
        if(t.hasUUID("Inspection"))inspection=t.getUUID("Inspection");
        if(t.getBoolean("InspectionUpdate")){
            if(t.getBoolean("InspectionInvalid")){cancelTemplatePreview();inspection=null;inspectionRequested=false;}
            if(t.getBoolean("InspectionComplete"))inspectionRequested=false;
            for(var value:t.getList("Issues",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var issue=(CompoundTag)value;var at=GraphStorage.point(issue);issues.add(at);reasons.add(issue.getString("Reason"));if(conflictAt==null)conflictAt=at;
            }
            if(t.contains("Issues")&&!t.contains("Text"))return;
            if(t.contains("IssueAt")){conflictAt=GraphStorage.point(t.getCompound("IssueAt"));issues.add(conflictAt);reasons.add(t.getString("Reason"));}
            inspectionClear=t.getBoolean("Clear");status=t.getString("Text");init();return;
        }

        if(t.contains("RingImpact"))ringImpact.read(t);
        if(t.contains("FittedRoad")){
            var road=GraphStorage.readSegment(t.getCompound("FittedRoad"));interchangePreview.add(new CityEditor.Surface(road,road.ribbon(),0));return;
        }
        if(t.contains("DesignCenter")){cacheInterchangePreview(t);return;}
        if(t.contains("Deltas"))terrainPreview=t;
        if(t.contains("Crossings"))crossingPreview=t.getList("Crossings",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(t.contains("LaneSockets"))socketPreview=t.getList("LaneSockets",net.minecraft.nbt.Tag.TAG_COMPOUND);
        if(t.contains("Removal"))for(var item:t.getList("Removal",net.minecraft.nbt.Tag.TAG_COMPOUND))removalPreview.add(((CompoundTag)item).getUUID("Id"));
        readLanePreview(t);
        if(accessPreview&&!lanePreviewRoads.isEmpty())draft=null;
        if(rampTool){if(!lanePreviewRoads.isEmpty())draft=null;}
        if(t.getBoolean("PageOnly")){if(terrainDialog)init();return;}
        status=t.getString("Text");
        if(t.getBoolean("ParkingBuilt")){parkingPanel.built();status=t.getString("Text");}
        if(t.getBoolean("Planted"))plantingPanel.clear();
        if(t.contains("TaperLength")&&t.getDouble("TaperLength")>0)
            status=String.format(Locale.ROOT,"合流 %.2f m · 接入点已固定",t.getDouble("TaperLength"));
        readStagedPreview(t);
        if(mode.equals("节点")&&t.contains("PreviewSegments")&&!t.contains("LanePreviewRoads"))updateNodePreview();
        if(lanePreviewIndex==null&&t.contains("BridgePiers")){
            railPreviewParts=GraphStorage.readPiers(t).piers().stream().flatMap(p->p.parts().stream()).toList();
        }
        if(lanePreviewIndex==null&&t.contains("CutPreviews")){
            var parts=new ArrayList<>(railPreviewParts);
            for(var entry:t.getList("CutPreviews",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var road=GraphStorage.readSegment((CompoundTag)entry);RoadCut.fittings(parts,road.ribbon(),road.edge());
            }
            railPreviewParts=List.copyOf(parts);
        }
        if(t.contains("RailPreviews")){
            extraRailPreviews.clear();var parts=new ArrayList<RoadFixtures.Part>();boolean first=true;
            for(var item:t.getList("RailPreviews",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var rail=GraphStorage.readSegment((CompoundTag)item);var ribbon=rail.ribbon();parts.addAll(RoadFixtures.generate(rail,ribbon));
                if(first){draft=ribbon;drawingProfile=rail.edge().profile();first=false;}
                else extraRailPreviews.add(new CityEditor.Surface(rail,ribbon,0));
            }
            railPreviewParts=List.copyOf(parts);
        }
        if(t.hasUUID("Token")){token=t.getUUID("Token");status+=" · Enter 建造";}
        else if(t.hasUUID("BatchToken")){batchToken=t.getUUID("BatchToken");nodeReview.ready(t.getLong("Request"));if(!t.contains("TaperLength"))status+=mode.equals("节点")?" · Enter 确认整批，Esc 取消整批":" · Enter 确认";}
        else if(t.getBoolean("BatchDone")&&editingFixture()){leaveFixture();status="设施变更已保存";}
        else if(t.getBoolean("BatchDone")&&mode.equals("标线")){markingPanel.clear();invalidate();status="局部标线已保存，可继续框选";}
        else if(t.getBoolean("BatchDone")&&junctionChild){backToJunction();status="变更已保存";}
        else if(t.getBoolean("BatchDone")){if(speedPanel&&containsRail())speedPanel=false;if(mode.equals("路内收费站")||mode.equals("龙门架"))mode="设施";else if(mode.equals("环岛")||mode.equals("独立转弯车道"))mode="绘制";selection.clear();dragNode=null;taperPanel.open=false;movingObjects=false;reset();status="变更已保存";}
        else if(t.hasUUID("EndId")){
            reset();
            if(mode.equals("收费站")){status="收费站已建成，A、B 端可接道路";}
            else if(rampTool)status="匝道已建成 · 可选择下一对车道";
            else if(railMode)status="路基已建成 · 可继续选轨";
            else{start=GraphStorage.point(t.getCompound("End"));startId=t.getUUID("EndId");freeDrawing=curved&&!circular;drawingProfile=profile;
                // reset() removes the finished range; continuous drawing starts a new one
                // at the actual committed endpoint, with the same reference and offset.
                if(autoParallel())configureParallelRange();
                suppressHover=true;status="已建成 · 点击继续绘制，Esc 结束";}
        }else if(t.getBoolean("Error")){token=null;batchToken=null;}
        if(freeRamp.active()){freeRamp.receive(t);if(t.getBoolean("BatchDone"))status="匝道已建成 · 继续点选下一条匝道起点";}
        if(mode.equals("龙门架"))gantryPanel.received(t);
        if(!precise)init();
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(waiting&&mode.equals("自动立交")&&button!=2)return true;
        if(terrainDialog||bridgePanel)return super.mouseClicked(x/scale(),y/scale(),button);
        if(mode.equals("横截面")&&button==0){
            double lx=x/scale(),ly=y/scale();pressX=x;pressY=y;dragBand=paletteDrag=-1;bandDragging=false;dropMarker=Double.NaN;
            if(lx>=20&&lx<175&&ly>=100){
                int index=(int)((ly-100)/28);
                if(index<components.length&&ly<124+index*28){
                    paletteDrag=index;addComponent=index;init();return true;
                }
            }
        }
        if(super.mouseClicked(x/scale(),y/scale(),button))return true;
        if(mode.equals("逐车道连接图")){if(button==0&&!waiting)laneConnections.click(x/scale(),y/scale());return true;}
        if(button==2&&cameraInView(x,y)){setFocused(null);viewportMiddleHeld=true;startOrbit();return true;}
        if(!inView(x,y))return true;
        setFocused(null);
        if(button==1){viewportRightHeld=true;viewportRightDragged=false;viewportPressX=x;viewportPressY=y;return true;}
        if(freeRamp.active())return freeRamp.click(x,y,button);
        if(blockMode()){if(button==0){blockTool.hover(x,y,width,height);blockTool.click(hasControlDown());}return true;}
        if(modelMenu())return true;
        if(button==0&&pickDrawingReference(x,y))return true;
        if(button==0&&lockedParallel()){
            parallelDragging=true;
            if(parallelPlacement||start==null){parallelPlacement=false;updateParallel(onPlane(x,y,parallelY));prepare();}
            return true;
        }
        if(parking()){if(button==0&&!waiting)parkingPanel.begin(pointing(x,y));return true;}
        if(mode.equals("植树")){plantingPanel.click(button==0?pointing(x,y):null,button);return true;}
        if(mode.equals("标线")){if(button==0&&!waiting)markingPanel.begin(x,y);return true;}
        if(button==1&&!waiting&&mode.equals("自动立交")&&placeTemplate){
            clearDesignPlacement();return true;
        }
        if(decorMode()){
            if(button==0&&!waiting){
                if(hasControlDown()&&!facilitySnap&&!removingDecor&&decorPreview!=null){decorLifting=true;decorHeight=decorPreview.foot.y();}
                else streetDecorClick(x,y);
            }
            return true;
        }
        if(designScreen()&&button==0&&!waiting){
            if(mode.equals("自动立交")){
                if(placeTemplate){
                    if(templateCenter==null){templateCenter=pick(x,y);if(templateCenter!=null)designPreview();}
                    else if(!inspectionRequested&&interchangePreview.isEmpty())designPreview();
                    templateDragAnchor=templateCenter==null?null:onPlane(x,y,templateCenter.y());
                }
                else{invalidate();if(selectAt(x,y,true)&&selection.size()>=2)designPreview();else init();}
            }else{
                var hub=mode.equals("路口")?junctionAt(x,y):null;
                if(hub!=null){focusedJunction=hub.node().id();selection.clear();for(var id:hub.cuts().keySet()){var road=CityEditor.surface(id);if(road!=null)selection.put(id,road.version());}}
                else selectAt(x,y,false);init();
            }
            return true;
        }
        if(designScreen())return true;
        if(mode.equals("环岛")&&button==0&&!waiting&&editRing==null){var center=pick(x,y);if(center!=null){ringCenter=center;previewRoundabout();init();}return true;}
        if(mode.equals("路内收费站")){if(button==0&&!waiting&&!inlinePanel.editing())inlinePanel.pick(gantryStation(x,y));return true;}
        if(mode.equals("路口信号")||mode.equals("独立转弯车道"))return true;
        if(waiting)return true;
        if(mode.equals("龙门架")){if(button==0){if(hasControlDown()&&!facilitySnap)gantryPanel.beginHeight();else gantryPanel.click(gantryStation(x,y));}return true;}
        if(taperPanel.open&&button==0){
            if(taperPanel.picking)taperPanel.pick(pick(x,y));
            return true;
        }
        if(editingFixture()){if(button==0&&!waiting)grabFixture(x,y);return true;}
        if(mode.equals("框选")&&button==0){
            if(!hasShiftDown()&&(grabToll(x,y)||grabFixture(x,y)))return true;
            if(selectedDecor.active()){selectedDecor.clear();init();}
            if(!hasShiftDown()){selection.clear();}
            boxX=boxEndX=x;boxY=boxEndY=y;boxing=true;invalidate();return true;
        }
        if(mode.equals("绘制")&&button==0&&end!=null){
            handle=nearestHandle(x,y);draftHandleMoved=false;
            if(handle>=0)return true;

        }
        if(button==0&&autoParallel()){
            var pointer=onPlane(x,y,parallelY);if(pointer==null)return true;
            try{
                activeParallelRange();
                var at=ParallelRoadGeometry.project(parallelSources,pointer);
                if(start==null){
                    parallelRange=new ParallelRoadGeometry.Range(at.position(),at.position(),at.lateral(),parallelY);
                    invalidate();showParallelRange(false);drawingProfile=profile;status="点击平行道路终点 · 两端保持同一横向距离";
                }else{
                    parallelRange=new ParallelRoadGeometry.Range(parallelRange.from(),at.position(),parallelRange.lateral(),parallelRange.y());
                    invalidate();showParallelRange(true);prepare();
                }
            }catch(IllegalArgumentException error){status=error.getMessage();}
            return true;
        }
        if(mode.equals("节点")&&button==0){
            handle=nearestHandle(x,y);draftHandleMoved=false;
            if(handle<0&&pickStoredHandle(x,y))return true;
            if(handle<0){
                double best=10*scale();RoadGraph.Node node=null;
                for(var surface:CityEditor.surfaces())if(eligible(surface.segment().edge().id())){
                    var shown=nodeEdits.shown(surface.segment());
                    for(var n:List.of(shown.start(),shown.end())){
                        var xy=project(n.position());if(xy==null)continue;double dist=Math.hypot(xy[0]-x,xy[1]-y);
                        if(dist<best){best=dist;node=n;}
                    }
                }
                if(node!=null){
                    for(var id:ContinuousCollision.incidentRoads(mc.level,node.id())){
                        var surface=CityEditor.surface(id);
                        if(surface!=null&&surface.segment().edge().freeRamp()!=null){
                            freeRamp.open(surface.segment().edge().freeRamp());freeRamp.click(x,y,0);return true;
                        }
                    }
                    invalidate(true);dragNode=node.id();dragOrigin=dragPosition=node.position();selection.clear();
                    var incident=new ArrayList<NodeEditDraft.Source>();
                    for(var id:ContinuousCollision.incidentRoads(mc.level,dragNode)){
                        var surface=CityEditor.surface(id);if(surface==null)continue;
                        selection.put(id,surface.version());incident.add(new NodeEditDraft.Source(surface.segment(),surface.version()));
                    }
                    try{nodeEdits.beginNode(dragNode,incident);refreshNodeDraft();}
                    catch(IllegalArgumentException error){dragNode=null;status=error.getMessage();return true;}
                    status="拖动节点 · Ctrl 加拖动调高 · Enter 确认整批，Esc 取消整批";return true;
                }
            }
            status=handle<0?"选择道路端点或草稿控制柄":"拖动平移 · Ctrl 加拖动调高";
            return true;
        }
        if(button==1){
            if(end!=null){end=null;snapEnd=null;invalidate();}
            else if(freeDrawing&&!throughPoints.isEmpty()){throughPoints.remove(throughPoints.size()-1);throughClick=0;lastThroughSnap=null;}
            else if(bend!=null){bend=null;}else reset();
            rebuild(hover);if(rampTool)init();return true;
        }
        if(button!=0)return false;
        if(railMode){
            var cam=mc.gameRenderer.getMainCamera();
            var ray=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
            var hit=com.sora.splineroads.rail.RailSelection.mtrAvailable()?MtrRailPick.track(cam.getPosition(),ray):null;
            if(!hasShiftDown()&&(railStart==null||railEnd!=null)&&com.sora.splineroads.rail.RailSelection.createAvailable()){
                try{
                    var create=CreateRailPick.track(mc.level,cam.getPosition(),ray,hit==null?510:hit.depth());
                    if(create!=null)hit=create;
                }catch(IllegalArgumentException e){status=e.getMessage();return true;}
            }
            var pair=hit==null?null:hit.pair();
            if(pair!=null&&(railStart==null||railEnd!=null)){
                if(railEnd!=null&&!railPairs.isEmpty())railPairs.remove(railPairs.size()-1);
                railStart=pair.from();railEnd=pair.to();start=trackPoint(railStart);end=trackPoint(railEnd);
                railPairs.add(pair);status="已选整段铁轨 · 两端节点已定位";prepare();return true;
            }
            var pos=pickRail(x,y,hasShiftDown()||railStart!=null&&railEnd==null);
            if(pos==null){status="请点选已加载的 MTR 轨道或机械动力轨道方块";return true;}
            var point=new Point3(pos.getX()+.5,pos.getY(),pos.getZ()+.5);
            if(railStart==null){railStart=pos;start=point;status="选择轨道终点";}
            else{if(railEnd!=null&&!railPairs.isEmpty())railPairs.remove(railPairs.size()-1);railEnd=pos;end=point;railPairs.add(new com.sora.splineroads.rail.RailSelection.Pair(railStart,railEnd));prepare();}
            return true;
        }
        var p=pick(x,y);
        if(p==null){status=rampTool?"请点选已有道路的机动车道":"请选择已加载的地表";return true;}


        if(start==null){
            start=p;snapStart=snapHover;startId=snapStart==null?null:snapStart.node();drawingProfile=profile;
            if(levelFromFirst&&!rampTool&&!railMode&&mode.equals("绘制")){
                levelFromFirst=false;fixedY=p.y();heightInput=Double.toString(p.y());
            }
            freeDrawing=curved&&!circular;
            status=rampTool?"请选择汇入车道上的接点 · 两点确定后自动生成匝道":circular?"点击圆弧经过点":freeDrawing?"左键添加经过点，双击最后一点或按 Enter 预览":"点击终点";
            if(rampTool)init();
        }else if(freeDrawing&&end==null){
            long now=net.minecraft.Util.getMillis();
            if(!throughPoints.isEmpty()&&now-throughClick<=300&&Math.hypot(x-throughX,y-throughY)<=4*scale()){finishThrough();return true;}
            var previous=throughPoints.isEmpty()?start:throughPoints.get(throughPoints.size()-1);
            if(previous.distance(p)<.001)return true;
            if(throughPoints.size()>=255){status="已达 256 个点，按 Enter 预览";return true;}
            throughPoints.add(p);lastThroughSnap=snapHover;throughClick=now;throughX=x;throughY=y;rebuild(p);
            status="已放置 "+(throughPoints.size()+1)+" 个点 · 双击最后一点或按 Enter 预览";
        }else if(circular&&bend==null){bend=p;status="点击终点";}
        else{if(rampTool&&snapHover==null){status="请点选汇入车道";return true;}end=p;snapEnd=snapHover;rebuild(end);prepare();if(rampTool||accessDraft!=null)init();}
        return true;
    }
    private void viewportRightClick(){
        if(waiting)return;
        if(pickingParallel||pickingHeight){pickingParallel=pickingHeight=false;status="已取消选择参考";return;}
        if(freeRamp.active()){freeRamp.back();return;}
        if(parking()){parkingPanel.clear();return;}
        if(mode.equals("植树")){plantingPanel.click(null,1);return;}
        if(mode.equals("自动立交")&&placeTemplate){clearDesignPlacement();return;}
        if(!mode.equals("绘制")&&!mode.equals("收费站"))return;
        if(lockedParallel()){parallelPlacement=false;parallelReference=List.of();parallelRoad=null;reset();pickingParallel=true;status="已撤回平行草稿 · 点击新的参考道路";init();return;}
        if(end!=null){end=null;snapEnd=null;invalidate();}
        else if(freeDrawing&&!throughPoints.isEmpty()){throughPoints.remove(throughPoints.size()-1);throughClick=0;lastThroughSnap=null;}
        else if(bend!=null)bend=null;else reset();
        rebuild(hover);init();
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button==0&&blockMode()&&blockTool.lifting){blockTool.lift(-dy*zoom/height);return true;}
        if(button==1&&viewportRightHeld){
            if(Math.hypot(x-viewportPressX,y-viewportPressY)>3*scale())viewportRightDragged=true;
            return true;
        }
        if(button==2&&viewportMiddleHeld){
            orbit(dx,dy);return true;
        }
        if(freeRamp.active()&&freeRamp.drag(x,y,button,dx,dy))return true;
        if(button==0&&parallelDragging&&lockedParallel()){
            if(hasControlDown()){
                parallelY=Mth.clamp(parallelY-dy*zoom/height,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-.01);
                fixedY=parallelY;heightInput=Double.toString(parallelY);if(heightSnap)snapHeightInput=heightInput;updateParallel(null);
            }else updateParallel(onPlane(x,y,parallelY));return true;
        }
        if(decorLifting&&button==0&&decorPreview!=null){
            decorHeight=decorPreview.foot.y()-dy*zoom/height;
            decorPreview=placementPreview(new Point3(decorPreview.foot.x(),decorHeight,decorPreview.foot.z()));return true;
        }
        if(mode.equals("龙门架")&&button==0&&gantryPanel.dragging()){gantryPanel.dragHeight(-dy*zoom/height);return true;}
        if(editingDecor()&&button==0&&selectedDecor.dragging()){selectedDecor.drag(x,y,-dy*zoom/height,hasControlDown());return true;}
        if(editingFixture()&&button==0&&fixturePanel.dragging()){fixturePanel.drag(x,y,-dy*zoom/height,hasControlDown());return true;}
        if(parking()&&button==0&&parkingPanel.dragging()){parkingPanel.drag(inView(x,y)?pointing(x,y):null,false);return true;}
        if(mode.equals("标线")&&button==0&&markingPanel.dragging()){markingPanel.drag(x,y);return true;}
        if(bridgePanel)return super.mouseDragged(x/scale(),y/scale(),button,dx/scale(),dy/scale());
        if(button==0&&mode.equals("横截面")&&(paletteDrag>=0||dragBand>=0)){
            bandPointerX=x;bandPointerY=y;if(Math.hypot(x-pressX,y-pressY)>3*scale())bandDragging=true;return true;
        }
        if(button==0&&templateDragAnchor!=null){
            boolean vertical=hasControlDown();double plane=templateCenter.y()+templateShift.y;
            var previous=vertical?null:onPlane(x-dx,y-dy,plane);var current=vertical?null:onPlane(x,y,plane);
            var shift=TemplateDrag.move(new Point3(templateShift.x,templateShift.y,templateShift.z),previous,current,vertical,-dy*zoom/height);
            templateShift=new Vec3(shift.x(),shift.y(),shift.z());
            return true;
        }
        if(button==2&&rotating){orbit(dx,dy);return true;}
        if(boxing&&button==0){boxEndX=x;boxEndY=y;return true;}
        if((dragNode!=null||handleRoad!=null)&&button==0){
            var next=hasControlDown()?new Point3(dragPosition.x(),dragPosition.y()-dy*zoom/height,dragPosition.z()):onPlane(x,y,dragPosition.y());
            if(next!=null){dragPosition=next;previewHandleDrag();}return true;
        }
        if(button==0&&handle>=0&&!waiting){
            var p=draftHandles().get(handle);
            if(p==null)return true;
            var q=hasControlDown()?new Point3(p.x(),p.y()-dy*zoom/height,p.z()):onPlane(x,y,p.y());
            if(q==null)return true;
            if(autoParallel()&&parallelRange!=null&&(handle==0||handle==2)){
                if(q.equals(p))return true;
                try{
                    var next=parallelRange.moveEndpoint(parallelSources,handle==0,q,hasControlDown());
                    if(Math.abs(next.from()-next.to())<1e-9)return true;
                    if(hasControlDown()){
                        fixedY=next.y();heightInput=Double.toString(next.y());if(heightSnap)snapHeightInput=heightInput;
                    }
                    parallelRange=next;draftHandleMoved=true;invalidate();showParallelRange(true);
                }catch(IllegalArgumentException error){status=error.getMessage();}
                return true;
            }
            if(rampTool)q=atY(q,Mth.clamp(q.y(),mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-.001));
            if(levelLocked){if(handle!=0&&start!=null)q=atY(q,start.y());}
            else if(heightSnap&&fixedY!=null)q=atY(q,fixedY);
            if(cardinalDraft()&&(handle==0||handle==2))q=RoadSnapping.cardinal(q,handle==0?(end==null?hover:end):start);
            if(q.equals(p))return true;
            draftHandleMoved=true;
            if(handle==0){start=q;startId=null;snapStart=null;}else if(handle==1)bend=q;else if(handle==2){end=q;snapEnd=null;}else throughPoints.set(handle-3,q);
            invalidate();rebuild(end==null?hover:end);return true;
        }
        return super.mouseDragged(x/scale(),y/scale(),button,dx/scale(),dy/scale());
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0&&blockTool.lifting){blockTool.lifting=false;return true;}
        if(button==1&&viewportRightHeld){
            boolean click=!viewportRightDragged;viewportRightHeld=viewportRightDragged=rotating=false;
            if(click)viewportRightClick();return true;
        }
        if(button==2&&viewportMiddleHeld){viewportMiddleHeld=rotating=false;init();return true;}
        if(freeRamp.active()&&freeRamp.release(x,y,button))return true;
        if(button==0&&parallelDragging){parallelDragging=false;if(lockedParallel())prepare();return true;}
        if(terrainDialog||bridgePanel)return super.mouseReleased(x/scale(),y/scale(),button);
        if(button==0&&decorLifting){decorLifting=false;return true;}
        if(mode.equals("龙门架")&&button==0&&gantryPanel.dragging()){gantryPanel.release();return true;}
        if(editingDecor()&&button==0&&selectedDecor.dragging()){selectedDecor.release();return true;}
        if(editingFixture()&&button==0&&fixturePanel.dragging()){fixturePanel.release();return true;}
        if(parking()&&button==0&&parkingPanel.dragging()){parkingPanel.drag(inView(x,y)?pointing(x,y):null,true);return true;}
        if(mode.equals("标线")&&button==0&&markingPanel.dragging()){markingPanel.release(x,y);return true;}
        if(button==0&&templateDragAnchor!=null){
            templateDragAnchor=null;
            if(templateShift.lengthSqr()>1e-10){
                templateCenter=templateCenter.add(new Point3(templateShift.x,templateShift.y,templateShift.z));designPreview();
            }
            templateShift=Vec3.ZERO;return true;
        }
        if(button==0&&mode.equals("横截面")&&paletteDrag>=0){
            int palette=paletteDrag;boolean dragged=bandDragging;paletteDrag=-1;bandDragging=false;double lx=x/scale(),ly=y/scale();long now=net.minecraft.Util.getMillis();
            if(dragged&&ly>=153&&ly<=296&&lx>=217&&lx<=canvasWidth()-222)addBandAt(dropAt(lx));
            else if(!dragged&&lx>=20&&lx<175&&ly>=100+palette*28&&ly<124+palette*28){
                if(palette==lastPalette&&now-paletteClick<=300){addBandAt(bandIndex+1);lastPalette=-1;}else{lastPalette=palette;paletteClick=now;}
            }
            bandDragging=false;return true;
        }
        if(button==0 && dragBand>=0 && mode.equals("横截面")){
            int from=dragBand;boolean dragged=bandDragging;dragBand=-1;bandDragging=false;double lx=x/scale(),ly=y/scale();int mapLeft=217,mapRight=canvasWidth()-222;
            if(dragged&&from<profile.bands().size()&&ly>=153&&ly<=296&&lx>=mapLeft&&lx<=mapRight){
                int to=dropAt(lx);if(to>from)to--;
                if(to!=from){var bands=new ArrayList<>(profile.bands());var moved=bands.remove(from);bands.add(to,moved);bandIndex=to;changedBands(bands);}
            }
            return true;
        }
        bandDragging=false;
        if(button==2)rotating=false;
        if(button==2)init();
        if(button==0&&boxing){
            boxing=false;
            if(Math.hypot(x-boxX,y-boxY)<=3*scale()){
                if(!hasShiftDown()){
                    focusedJunction=null;
                    if(junctionClick(x,y))return true;
                }
                selectAt(x,y,hasShiftDown());init();return true;
            }
            previousHits=List.of();lastJunctionClick=focusedJunction=null;
            double l=Math.min(boxX,x)-2,t=Math.min(boxY,y)-2,w=Math.abs(x-boxX)+4,h=Math.abs(y-boxY)+4;
            var rect=new java.awt.geom.Rectangle2D.Double(l,t,w,h);
            for(var s:CityEditor.surfaces()){
                if(!eligible(s.segment().edge().id()))continue;
                var id=s.segment().edge().id();
                if(intersectsBox(s,rect)&&!propertySelection(selection).containsKey(id))selection.put(id,s.version());
            }
            if(containsRail()){speedPanel=true;propertiesClosed=false;}else if(speedPanel)readRoadProperties();
            status="已选 "+selection.size()+" 条道路";init();return true;
        }
        if(button==0&&(handleRoad!=null||dragNode!=null)){
            nodeEdits.finish();handleRoad=null;dragNode=null;
            if(!nodeEdits.empty())prepareNodeDraft();else{invalidate();init();}
            return true;
        }
        if(button==0&&handle>=0){handle=-1;boolean moved=draftHandleMoved;draftHandleMoved=false;if(moved&&end!=null)prepare();if(rampTool)init();return true;}
        return super.mouseReleased(x/scale(),y/scale(),button);
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(blockMode()&&hasControlDown()){blockTool.rotate(amount>0?1:-1);return true;}
        if(!cameraInView(x,y))return super.mouseScrolled(x/scale(),y/scale(),amount);
        if(hasControlDown()&&amount!=0){
            int steps=amount>0?1:-1;
            if(decorMode()&&!removingDecor){decorRotation=Math.floorMod(decorRotation+steps,24);if(decorPreview!=null)decorPreview=placementPreview(decorPreview.foot);return true;}
            if(editingDecor()){selectedDecor.rotate(steps);return true;}
            if(editingFixture()){fixturePanel.rotate(steps);return true;}
            if(mode.equals("龙门架")){gantryPanel.rotate(steps);return true;}

            cameraSpeed(steps);return true;
        }
        double previousZoom=zoom;var anchor=pointing(x,y);double limit=Math.min(220,mc.options.getEffectiveRenderDistance()*16*.60);
        zoom=Mth.clamp(zoom*Math.pow(.86,amount),3,limit);
        if(anchor!=null)pivot=anchor.add(pivot.subtract(anchor).scale(zoom/previousZoom));updateCamera();return true;
    }
    private boolean intersectsBox(CityEditor.Surface surface,java.awt.geom.Rectangle2D rect){
        var edge=surface.segment().edge();var path=ContinuousCollision.ribbon(mc.level,edge.id());
        var stations=(path==null?surface.ribbon():path).stations();double left=-edge.profile().width()/2;
        var polygon=new java.awt.geom.Path2D.Double();
        for(var band:edge.profile().bands()){
            double right=left+band.width();double[] prevL=null,prevR=null;
            for(var station:stations){
                var l=project(RoadFixtures.offset(station.at(left),0,band.height(),0));
                var r=project(RoadFixtures.offset(station.at(right),0,band.height(),0));
                if(l!=null&&r!=null&&prevL!=null&&prevR!=null){
                    polygon.reset();polygon.moveTo(prevL[0],prevL[1]);polygon.lineTo(l[0],l[1]);
                    polygon.lineTo(r[0],r[1]);polygon.lineTo(prevR[0],prevR[1]);polygon.closePath();
                    if(polygon.intersects(rect))return true;
                }
                prevL=l;prevR=r;
            }
            left=right;
        }
        return false;
    }
    Point3 onPlane(double x,double y,double heightY){
        var cam=mc.gameRenderer.getMainCamera();var origin=cam.getPosition();
        var dir=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height));
        if(Math.abs(dir.y)<1e-8)return null;
        double t=(heightY-origin.y)/dir.y;if(t<=0)return null;
        return new Point3(origin.x+dir.x*t,heightY,origin.z+dir.z*t);
    }
    private net.minecraft.core.BlockPos pickRail(double x,double y,boolean manualCreate){
        var cam=mc.gameRenderer.getMainCamera();var origin=cam.getPosition();
        var dir=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        return net.minecraft.world.level.BlockGetter.traverseBlocks(origin,origin.add(dir.scale(510)),mc.level,
            (level,pos)->{
                if(!level.hasChunkAt(pos))return null;
                var block=level.getBlockState(pos).getBlock();
                return com.sora.splineroads.rail.RailSelection.node(block)&&(manualCreate||!com.sora.splineroads.rail.RailSelection.createNode(block))?pos.immutable():null;
            },
            level->null);
    }
    double[] project(Point3 p){
        if(p==null)return null;
        var cam=mc.gameRenderer.getMainCamera();var near=cam.getNearPlane();var front=near.getPointOnPlane(0,0);
        var left=near.getPointOnPlane(1,0).subtract(front);var up=near.getPointOnPlane(0,1).subtract(front);
        var delta=new Vec3(p.x(),p.y(),p.z()).subtract(cam.getPosition());double d=delta.dot(front);
        if(d<=0)return null;
        double ratio=front.lengthSqr()/d;
        return new double[]{width*.5*(1+ratio*delta.dot(left)/left.lengthSqr()),height*.5*(1-ratio*delta.dot(up)/up.lengthSqr()),d};
    }
    private boolean pickStoredHandle(double x,double y){
        if(selection.size()!=1)return false;
        var surface=inspected();if(surface==null||!surface.segment().edge().rail().sources().isEmpty())return false;
        var e=nodeEdits.shown(surface.segment()).edge();
        double best=9*scale();Point3 picked=null;
        for(boolean outgoing:new boolean[]{true,false}){
            var position=outgoing?e.out():e.in();var xy=project(position);
            if(xy==null)continue;
            double d=Math.hypot(xy[0]-x,xy[1]-y);
            if(d<best){best=d;outgoingHandle=outgoing;picked=position;}
        }
        if(picked==null)return false;
        if(e.freeRamp()!=null){freeRamp.open(e.freeRamp());return true;}
        invalidate(true);handleRoad=e.id();dragPosition=dragOrigin=picked;
        try{nodeEdits.beginHandle(new NodeEditDraft.Source(surface.segment(),surface.version()),outgoingHandle);refreshNodeDraft();}
        catch(IllegalArgumentException error){handleRoad=null;status=error.getMessage();return false;}
        status="拖动曲线柄 · Ctrl 加拖动调高 · Enter 确认整批，Esc 取消整批";return true;
    }
    private void previewHandleDrag(){
        try{nodeEdits.drag(dragPosition);refreshNodeDraft();}
        catch(IllegalArgumentException error){status=error.getMessage();}
    }
    private void refreshNodeDraft(){
        var retained=new HashSet<UUID>();
        for(var road:nodeEdits.roads()){
            var id=road.edge().id();retained.add(id);var old=staged.get(id);
            if(old==null||old.segment()!=road){
                if(old!=null)CityEditor.release(old);
                staged.put(id,new CityEditor.Surface(road,road.ribbon(),nodeEdits.version(id)));
                stagedFixtures.remove(id);
            }
        }
        staged.entrySet().removeIf(entry->{
            if(retained.contains(entry.getKey()))return false;
            CityEditor.release(entry.getValue());var live=CityEditor.surface(entry.getKey());
            if(lanePreviewIndex!=null&&live!=null){lanePreviewIndex.install(live.segment());lanePreviewRoads.put(entry.getKey(),live);}
            stagedFixtures.remove(entry.getKey());return true;
        });
        updateNodePreview();
    }
    private void prepareNodeDraft(){
        invalidate(true);refreshNodeDraft();
        var msg=EditorNetwork.message("batchPrepare");msg.putLong("Request",request);msg.putString("Op","nodeBatch");
        msg.putUUID("DraftId",nodeReview.begin(request));
        msg.put("NodeEdits",NodeEditDraft.write(nodeEdits.edits()));
        waiting=true;EditorNetwork.send(msg);status="正在校验整批节点修改";init();
    }
    private void cancelNodeDraft(){
        if(nodeReview.committing()){status="整批节点正在提交，请等待服务端结果";return;}
        dragNode=handleRoad=null;invalidate();waiting=false;status="已取消整批未确认的节点修改";init();
    }
    private void updateNodePreview(){
        if(staged.isEmpty()){clearLanePreview();return;}
        if(lanePreviewIndex==null){
            lanePreviewIndex=new SpatialRoads();
            // An unchanged neighbor can acquire a new seam when the selected handle rotates.
            // Include its far approaches as context so its existing junction cut stays in place.
            var touched=new LinkedHashMap<>(staged);
            for(var surface:staged.values())for(var node:List.of(surface.segment().start(),surface.segment().end()))
                for(var id:ContinuousCollision.incidentRoads(mc.level,node.id())){
                    var nearby=CityEditor.surface(id);if(nearby!=null)touched.putIfAbsent(id,nearby);
                }
            var context=new HashSet<UUID>();
            for(var surface:touched.values())for(var node:List.of(surface.segment().start(),surface.segment().end()))
                context.addAll(ContinuousCollision.incidentRoads(mc.level,node.id()));
            context.removeAll(touched.keySet());
            for(var id:context){var surface=CityEditor.surface(id);if(surface!=null)lanePreviewIndex.install(surface.segment());}
            for(var entry:touched.entrySet())if(!staged.containsKey(entry.getKey()))lanePreviewIndex.install(entry.getValue().segment());
            for(var entry:touched.entrySet())if(!staged.containsKey(entry.getKey()))lanePreviewRoads.put(entry.getKey(),entry.getValue());
        }
        for(var entry:staged.entrySet())if(lanePreviewRoads.get(entry.getKey())!=entry.getValue()){
            lanePreviewIndex.install(entry.getValue().segment());lanePreviewRoads.put(entry.getKey(),entry.getValue());
        }
    }
    private void drawStoredHandles(GuiGraphics g){
        if(!mode.equals("节点"))return;
        for(var id:selection.keySet()){
            var surface=staged.containsKey(id)?staged.get(id):CityEditor.surface(id);if(surface==null)continue;
            var s=surface.segment();if(!s.edge().rail().sources().isEmpty()||s.edge().freeRamp()!=null)continue;
            for(boolean outgoing:new boolean[]{true,false}){
                var n=project(outgoing?s.start().position():s.end().position());var p=project(outgoing?s.edge().out():s.edge().in());
                if(n==null||p==null)continue;
                if(selection.size()==1){
                    var pose=g.pose();pose.pushPose();pose.translate(n[0]/scale(),n[1]/scale(),0);
                    pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(p[1]-n[1],p[0]-n[0])));
                    g.fill(0,0,Math.max(1,(int)(Math.hypot(p[1]-n[1],p[0]-n[0])/scale())),1,EditorStyle.CYAN);pose.popPose();
                    EditorStyle.box(g,(int)(p[0]/scale())-4,(int)(p[1]/scale())-4,9,9,EditorStyle.FIELD,EditorStyle.CYAN);
                }
                EditorStyle.box(g,(int)(n[0]/scale())-5,(int)(n[1]/scale())-5,11,11,EditorStyle.CYAN,EditorStyle.TEXT);
            }
        }
    }
    private int nearestHandle(double x,double y){
        double best=12*scale();int index=-1;
        var handles=draftHandles();
        for(int i=0;i<handles.size();i++){var xy=project(handles.get(i));if(xy==null)continue;
            double dist=Math.hypot(xy[0]-x,xy[1]-y);if(dist<best){best=dist;index=i;}}
        return index;
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_SPACE)rising=false;
        if(key==GLFW.GLFW_KEY_LEFT_SHIFT)leftShift=false;
        if(key==GLFW.GLFW_KEY_RIGHT_SHIFT)rightShift=false;
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(helpPanel){if(key==GLFW.GLFW_KEY_ESCAPE){helpPanel=false;init();}return true;}
        if(freeRamp.active()&&!(getFocused() instanceof EditBox)&&!waiting&&freeRamp.key(key))return true;
        if(terrainDialog){
            if(key==GLFW.GLFW_KEY_ESCAPE){dismissTerrainConfirmation();return true;}
            if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){submit();return true;}
            return super.keyPressed(key,scan,mods);
        }
        if(key==GLFW.GLFW_KEY_ESCAPE&&layerPanel&&!bridgePanel&&!precise&&!snapPanel){closeLayerSettings();return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE&&showClearance&&!bridgePanel&&!precise&&!snapPanel){closeHeightSettings();return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE&&junctionChild&&!bridgePanel&&!precise&&!snapPanel&&!naming){backToJunction();return true;}
        if(!(getFocused() instanceof EditBox)){
            if(key==GLFW.GLFW_KEY_SPACE){rising=true;return true;}
            if(key==GLFW.GLFW_KEY_LEFT_SHIFT)leftShift=true;
            if(key==GLFW.GLFW_KEY_RIGHT_SHIFT)rightShift=true;
        }
        if(key==GLFW.GLFW_KEY_TAB&&mode.equals("框选")&&!(getFocused() instanceof EditBox)&&inView(lastMouseX,lastMouseY)){
            if(waiting)return true;
            if(batchToken!=null)invalidate();
            selectAt(lastMouseX,lastMouseY,false);init();return true;
        }
        if(editingDecor()&&key==GLFW.GLFW_KEY_DELETE){selectedDecor.remove();return true;}
        if(editingDecor()&&key==GLFW.GLFW_KEY_ESCAPE){selectedDecor.clear();init();return true;}
        if(editingFixture()&&key==GLFW.GLFW_KEY_ESCAPE){leaveFixture();return true;}
        if(naming&&key==GLFW.GLFW_KEY_ESCAPE){naming=false;init();return true;}
        if(modelMenu()&&key==GLFW.GLFW_KEY_ESCAPE){mode="其他设施";init();return true;}
        if((blockMode()||decorMode()||mode.equals("龙门架")||mode.equals("路内收费站"))&&key==GLFW.GLFW_KEY_ESCAPE){returnToFacilities();return true;}
        if(snapPanel){if(key==GLFW.GLFW_KEY_ESCAPE){snapPanel=false;init();return true;}return super.keyPressed(key,scan,mods);}
        if(precise){if(key==GLFW.GLFW_KEY_ESCAPE){precise=false;init();return true;}return super.keyPressed(key,scan,mods);}
        if(bridgePanel){if(key==GLFW.GLFW_KEY_ESCAPE){bridgePanel=false;init();return true;}return super.keyPressed(key,scan,mods);}
        if(mode.equals("施工任务")){if(key==GLFW.GLFW_KEY_ESCAPE){returnToWorld();return true;}return super.keyPressed(key,scan,mods);}
        if(mode.equals("节点")&&!nodeEdits.empty()&&!(getFocused() instanceof EditBox)
                &&(key==GLFW.GLFW_KEY_ESCAPE||hasControlDown()&&key==GLFW.GLFW_KEY_Z)){cancelNodeDraft();return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE && start!=null && !waiting){reset();init();return true;}
        if(getFocused() instanceof EditBox)return super.keyPressed(key,scan,mods);
        if(key==GLFW.GLFW_KEY_ESCAPE && mode.equals("边界 / 地形")){returnToWorld();return true;}
        if(key==GLFW.GLFW_KEY_T){pitch=90;updateCamera();init();return true;}
        if(key==GLFW.GLFW_KEY_F){
            var target=selectionCenter();
            if(target==null&&start!=null){var p=end==null?start:start.mix(end,.5);target=new Vec3(p.x(),p.y(),p.z());}
            if(target==null)target=pointing(width*.5,height*.5);
            if(target!=null){pivot=target;updateCamera();}return true;
        }
        if(waiting)return true;
        if(key==GLFW.GLFW_KEY_ENTER&&nodeReview.ready()&&queuedDraft!=null){submit();return true;}
        if(mode.equals("绘制")&&!rampTool&&!railMode&&(key==GLFW.GLFW_KEY_PAGE_UP||key==GLFW.GLFW_KEY_PAGE_DOWN)){
            applyHeight(referenceY()+(key==GLFW.GLFW_KEY_PAGE_UP?1:-1)*(hasShiftDown()?.25:1));return true;
        }
        if((key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER)&&freeDrawing&&start!=null&&end==null){finishThrough();return true;}
        if(key==GLFW.GLFW_KEY_ENTER&&batchToken!=null){submit();return true;}
        if(editingFixture()&&(key==GLFW.GLFW_KEY_DELETE||hasControlDown()&&(key==GLFW.GLFW_KEY_C||key==GLFW.GLFW_KEY_V)))return true;
        if(key==GLFW.GLFW_KEY_DELETE&&!selection.isEmpty()){batch("delete",null);return true;}
        if(hasControlDown()&&key==GLFW.GLFW_KEY_C){copySelection();return true;}
        if(hasControlDown()&&key==GLFW.GLFW_KEY_V&&!clipboard.isEmpty()){
            var s=CityEditor.surface(clipboard.keySet().iterator().next());var p=pick(lastMouseX,lastMouseY);
            if(s!=null&&p!=null){var a=s.segment().start().position();batch("copy",new Point3(p.x()-a.x(),p.y()-a.y(),p.z()-a.z()));}
            return true;
        }
        if(key==GLFW.GLFW_KEY_ENTER && (end!=null||batchToken!=null)){
            submit();return true;
        }
        if(hasControlDown() && (key==GLFW.GLFW_KEY_Z || key==GLFW.GLFW_KEY_Y)){
            history(key==GLFW.GLFW_KEY_Z);return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    private long hoverTick=Long.MIN_VALUE;
    @Override public void render(GuiGraphics g,int x,int y,float delta){
        if(mc.level==null||mc.player==null){mc.setScreen(null);return;}
        renderedScreenFrames++;
        boolean moved=x!=lastMouseX||y!=lastMouseY;if(moved)suppressHover=false;
        lastMouseX=x;lastMouseY=y;
        if(blockMode()&&inView(x,y))blockTool.hover(x,y,width,height);
        else if(!blockTool.lifting)blockTool.clear();
        if(decorMode()&&!removingDecor&&!rotating&&(inView(x,y)||decorLifting)){
            if(!decorLifting&&(moved||decorPreview==null||decorHoverTick!=mc.level.getGameTime())){
                decorHoverTick=mc.level.getGameTime();
                var hit=facilityPointing(x,y);Point3 at=null;
                if(!facilitySnap&&decorHeight!=null)at=onPlane(x,y,decorHeight);
                else if(hit!=null){at=new Point3(hit.x,hit.y,hit.z);if(!facilitySnap)decorHeight=at.y();}
                if(at==null)decorPreview=null;
                else{
                    if(facilitySnap){var contact=FacilitySurface.below(mc.level,at,at.y());if(contact!=null)at=contact;}
                    if(decorPreview==null||!decorPreview.foot.equals(at)||decorPreview.rotation!=decorRotation||decorPreview.kind!=decorKind)
                        decorPreview=placementPreview(at);
                }
            }
        }else decorPreview=null;
        if(freeRamp.active()&&!rotating&&!viewportMiddleHeld&&!viewportRightHeld&&inView(x,y)&&(moved||hoverTick!=mc.level.getGameTime())){hoverTick=mc.level.getGameTime();freeRamp.hover(x,y);}
        if(parallelPlacement&&lockedParallel()&&!viewportRightHeld&&!viewportMiddleHeld&&moved&&inView(x,y))updateParallel(onPlane(x,y,parallelY));
        if(!rampTool&&!railMode && !pickingParallel&&!pickingHeight && (mode.equals("绘制")||mode.equals("收费站")) && start!=null && end==null && !rotating && !suppressHover && inView(x,y)){
            if(moved||hoverTick!=mc.level.getGameTime()){
                hoverTick=mc.level.getGameTime();var next=pick(x,y);if(!Objects.equals(hover,next)){hover=next;rebuild(hover);}}
        }
        g.pose().pushPose();g.pose().scale(scale(),scale(),1);
        if(boxing)g.fill((int)(Math.min(boxX,boxEndX)/scale()),(int)(Math.min(boxY,boxEndY)/scale()),
            (int)(Math.max(boxX,boxEndX)/scale()),(int)(Math.max(boxY,boxEndY)/scale()),0x664cc8dc);
        if(freeRamp.active())freeRamp.overlay(g);
        if(!rampTool&&!mode.equals("横截面")&&!mode.equals("施工任务")){
            var points=draftHandles();
            for(int i=0;i<points.size();i++){
                var xy=project(points.get(i));if(xy==null)continue;int xx=(int)(xy[0]/scale()),yy=(int)(xy[1]/scale());
                int color=EditorStyle.CYAN;
                EditorStyle.box(g,xx-5,yy-5,10,10,color,EditorStyle.TEXT);
                if(rampTool){
                    String caption=i==0?"汇出点":i==2?"汇入点":i>=3?"点 "+(i-2):"";
                    g.drawString(EditorStyle.font(),caption,xx+7,yy-5,color,true);
                }
            }
        }

        drawStoredHandles(g);
        if(conflictAt!=null){
            var xy=project(conflictAt);if(xy!=null){
                var pose=g.pose();pose.pushPose();pose.translate(xy[0]/scale(),xy[1]/scale(),0);
                pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(45));
                g.fill(-9,-2,9,2,0xff562027);g.fill(-2,-9,2,9,0xff562027);
                g.fill(-8,-1,8,1,0xffff5752);g.fill(-1,-8,1,8,0xffff5752);pose.popPose();
            }
        }
        if(!terrainDialog && !crossingPreview.isEmpty())drawTurns(g);
        if(!terrainDialog)for(var entry:socketPreview){
            var item=(CompoundTag)entry;var xy=project(GraphStorage.point(item));if(xy==null)continue;
            int sx=(int)(xy[0]/scale()),sy=(int)(xy[1]/scale());
            g.renderOutline(sx-3,sy-3,7,7,EditorStyle.CYAN);
            g.drawString(EditorStyle.font(),item.getString("Label"),sx+6,sy-5,EditorStyle.CYAN,true);
        }
        renderPanels(g);
        super.render(g,(int)(x/scale()),(int)(y/scale()),delta);
        drawBandDrag(g);
        drawSlopeWarning(g);
        if(conflictAt!=null){
            var xy=project(conflictAt);
            if(xy!=null&&Math.hypot(x-xy[0],y-xy[1])<=12*scale())g.renderTooltip(EditorStyle.font(),EditorStyle.styled(status),(int)(x/scale()),(int)(y/scale()));
        }
        g.pose().popPose();
    }
    private record SlopeWarning(double severity,String text) {}
    private final Map<CityEditor.Surface,SlopeWarning> slopeWarnings=new IdentityHashMap<>();
    private RoadRibbon slopeDraft;private CrossSection slopeProfile;private SlopeWarning draftSlopeWarning;
    private static double slope(Point3 a,Point3 b){
        double horizontal=Math.hypot(b.x()-a.x(),b.z()-a.z()),rise=Math.abs(b.y()-a.y());
        return horizontal>1e-7?rise/horizontal:rise>1e-7?Double.POSITIVE_INFINITY:0;
    }
    private static double maximumSlope(RoadRibbon ribbon,CrossSection profile){
        double result=0;var rows=ribbon.stations();double lateral=-profile.width()/2;boolean measured=false;
        for(var band:profile.bands()){
            double center=lateral+band.width()/2;lateral+=band.width();
            if(band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS&&band.kind()!=CrossSection.Kind.CYCLE)continue;
            measured=true;
            // The actual lane floor includes bicycle underpasses, widening and banking.
            var previous=ribbon.band(rows.get(0),center).at(center);
            for(int i=1;i<rows.size();i++){
                var next=ribbon.band(rows.get(i),center).at(center);result=Math.max(result,slope(previous,next));previous=next;
            }
        }
        if(!measured)for(int i=1;i<rows.size();i++)result=Math.max(result,slope(rows.get(i-1).center(),rows.get(i).center()));
        return result;
    }
    private static SlopeWarning slopeWarning(RoadRibbon ribbon,CrossSection profile){
        double recommended=profile.roadClass()==CrossSection.RoadClass.ORDINARY?.2:.15,actual=maximumSlope(ribbon,profile);
        String text=actual<=recommended+1e-7?"":Double.isFinite(actual)
            ?String.format(Locale.ROOT,"坡度过陡：%.1f%%（建议 ≤ %.0f%%）",actual*100,recommended*100):"坡度过陡：存在近乎竖直的路段";
        return new SlopeWarning(actual/recommended,text);
    }
    private SlopeWarning steepest(SlopeWarning previous,Collection<CityEditor.Surface> surfaces){
        for(var surface:surfaces){
            var next=slopeWarnings.computeIfAbsent(surface,s->slopeWarning(s.ribbon(),s.segment().edge().profile()));
            if(previous==null||next.severity()>previous.severity())previous=next;
        }
        return previous;
    }
    private void drawSlopeWarning(GuiGraphics g){
        if(terrainDialog||mode.equals("施工任务")||mode.equals("横截面"))return;
        var warning=steepest(steepest(steepest(steepest(null,interchangePreview),lanePreviewRoads.values()),staged.values()),extraRailPreviews);
        if(warning==null&&draft!=null){
            var profile=draftProfile();
            if(slopeDraft!=draft||slopeProfile!=profile){slopeDraft=draft;slopeProfile=profile;draftSlopeWarning=slopeWarning(draft,profile);}
            warning=draftSlopeWarning;
        }
        if(warning==null||warning.text().isEmpty())return;
        int x=12,width=Math.min(Math.min(440,right()-x-12),EditorStyle.font().width(warning.text())+20);
        if(width<35)return;
        var lines=EditorStyle.font().split(Component.literal(warning.text()),width-20);
        int rows=Math.min(3,lines.size()),height=14+rows*13;
        int bottom=drawingHud()&&noticeTop<454?noticeTop-5:453,top=bottom-height;
        EditorStyle.box(g,x,top,width,height,EditorStyle.PANEL,0xffe4a254);
        for(int i=0;i<rows;i++)g.drawString(EditorStyle.font(),lines.get(i),x+10,top+7+i*13,0xffffbc6b,false);
        if(drawingHud()){noticeLeft=x;noticeRight=Math.max(noticeRight,x+width);noticeTop=top;}
    }
    private void drawTurns(GuiGraphics g){
        for(var entry:crossingPreview){
            var hub=(CompoundTag)entry;var center=GraphStorage.point(hub);var anchor=project(center);if(anchor==null)continue;
            for(var item:hub.getList("Turns",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var t=(CompoundTag)item;var a=GraphStorage.point(t.getCompound("From"));var b=GraphStorage.point(t.getCompound("To"));
                var old=project(a);if(old==null)continue;
                int color=switch(t.getString("Move")){case "左转"->0xffe8ac63;case "右转"->0xff72d39e;default->EditorStyle.CYAN;};
                for(int k=1;k<=10;k++){
                    double f=k*.1;var xy=project(a.mix(center,f).mix(center.mix(b,f),f));if(xy==null)continue;
                    var pose=g.pose();pose.pushPose();pose.translate(old[0]/scale(),old[1]/scale(),0);
                    pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(xy[1]-old[1],xy[0]-old[0])));
                    g.fill(0,-1,Math.max(1,(int)Math.ceil(Math.hypot(xy[0]-old[0],xy[1]-old[1])/scale())),1,color);pose.popPose();old=xy;
                }
            }
        }
    }
    @Override public void removed(){
        bodyLease.close();
        freeRamp.reset();cancelTemplatePreview();slopeWarnings.clear();
        boundaryPanel.clearMap();interchangePreview.forEach(CityEditor::release);interchangePreview.clear();if(interchangePreviewIndex!=null)interchangePreviewIndex.close();interchangePreviewIndex=null;interchangePreviewHubs.clear();
        clearLanePreview();staged.values().forEach(CityEditor::release);staged.clear();
        var nodeDraft=nodeReview.abandon();
        awaitingCameraChunks=false;viewRequest=null;sentCenter=Long.MIN_VALUE;
        if(mc.getConnection()!=null){var view=EditorNetwork.message("cameraView");view.putBoolean("Close",true);EditorNetwork.send(view);var cancel=EditorNetwork.message("cancel");if(nodeDraft!=null)cancel.putUUID("NodeDraft",nodeDraft);EditorNetwork.send(cancel);}
        mc.setCameraEntity(previous==null?mc.player:previous);mc.options.setCameraType(oldView);mc.options.hideGui=oldHud;
        draft=null;
    }
}
