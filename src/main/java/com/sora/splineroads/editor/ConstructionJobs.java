package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;

/** Server-thread queue. A confirmed interchange can request chunks for the next inspected section while waiting. Plans and their cursor are saved with the graph. */
final class ConstructionJobs {
    enum Phase { PLAN, REVIEW, BUILD, ROLLBACK, DONE, CANCELLED }
    enum Speed {
        SMOOTH(1,2), BALANCED(2,4), FAST(4,8);
        final int requests, millis;
        Speed(int requests,int millis){this.requests=requests;this.millis=millis;}
    }
    static final TicketType<UUID> TICKET=TicketType.create("splineroads_construction",UUID::compareTo);

    boolean retentionChanged;
    void collectHistory(Map<UUID,Long> all){
        for(var job:jobs.values())if(job.finished())all.merge(job.historyId(),job.finishedAt,Math::max);
    }
    boolean retainHistory(Set<UUID> ids){
        return jobs.values().removeIf(job->job.finished()&&!ids.contains(job.historyId()));
    }
    private void completed(Job job){
        if(job.finished()){job.undoBySection=false;job.terrainSnapshots.clear();job.finishedAt=HistoryRetention.nextTime();retentionChanged=true;}
    }
    private final Map<UUID,Job> jobs=new LinkedHashMap<>();
    private int turn,inspectionTurn;
    private Job checkpointJob;
    // A cold undo/redo is still an unapplied input. Move the history cursor only after the
    // normal validation and transaction have succeeded with all requested chunks available.
    private final Map<UUID,HistoryLoad> historyLoads=new LinkedHashMap<>();
    private static final class HistoryLoad {
        final UUID ticket=UUID.randomUUID(),change;
        final boolean undo;
        final Set<Long> needed,held=new HashSet<>();
        long request,expires;
        HistoryLoad(UUID change,boolean undo,Set<Long> needed){
            this.change=change;this.undo=undo;this.needed=needed;
        }
        void release(ServerLevel level){
            for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,ticket);
        }
    }
    void awaitHistoryChunks(ServerPlayer p,EditHistory.Change change,boolean undo,long request,long missing){
        var level=p.serverLevel();
        if(!BuildWorkload.intersectsBorder(level.getWorldBorder(),missing))throw new IllegalArgumentException("历史操作所需区块超出世界边界");
        var pending=historyLoads.get(p.getUUID());
        if(pending==null||!pending.change.equals(change.id())||pending.undo!=undo){
            var keys=chunks(level.getWorldBorder(),change.before(),change.after());
            if(pending!=null)pending.release(level);
            pending=new HistoryLoad(change.id(),undo,keys);
            historyLoads.put(p.getUUID(),pending);
        }
        pending.needed.add(missing);pending.request=request;pending.expires=level.getGameTime()+1200;
    }
    private void loadHistory(ServerLevel level,GraphStorage store){
        for(var it=historyLoads.entrySet().iterator();it.hasNext();){
            var entry=it.next();var pending=entry.getValue();
            var p=level.getServer().getPlayerList().getPlayer(entry.getKey());
            if(p==null||p.serverLevel()!=level){pending.release(level);it.remove();continue;}
            var reply=EditorNetwork.message("status");reply.putLong("Request",pending.request);
            try{
                if(!p.isCreative()||!p.mayBuild())throw new IllegalArgumentException("建造权限已改变");
                var change=store.history.pending(p.getUUID(),pending.undo);
                if(!change.id().equals(pending.change))throw new IllegalArgumentException("历史记录已改变，请重新操作");
                if(level.getGameTime()>pending.expires)throw new IllegalStateException("区块载入超时，请重试");
                int requested=0;boolean ready=true;
                for(long key:pending.needed){
                    var pos=new ChunkPos(key);
                    if(pending.held.add(key))level.getChunkSource().addRegionTicket(TICKET,pos,0,pending.ticket);
                    if(level.getChunkSource().getChunkNow(pos.x,pos.z)==null){
                        ready=false;
                        if(++requested>=2)break;
                    }
                }
                if(!ready)continue;
                EditorServer.applyRoadHistory(p,store,change,pending.undo);
                reply.putString("Text",pending.undo?"已撤销":"已重做");
            }catch(BuildWorkload.NeedsChunks missing){
                if(BuildWorkload.intersectsBorder(level.getWorldBorder(),missing.chunk)&&pending.needed.add(missing.chunk))continue;
                reply.putBoolean("Error",true);reply.putString("Text","无法载入历史操作所需区块");
            }catch(IllegalArgumentException|IllegalStateException failed){
                reply.putBoolean("Error",true);reply.putString("Text",Objects.toString(failed.getMessage(),"历史操作中断"));
            }
            pending.release(level);it.remove();EditorNetwork.tell(p,reply);
        }
    }

    private final Map<UUID,Inspection> inspections=new LinkedHashMap<>();
    private static final class Inspection {
        final Job job;final long request;int conflicts;
        Inspection(Job job,long request){this.job=job;this.request=request;}
    }
    /** Discard only an unstarted preview of this exact node transaction. */
    void discardNodePreview(ServerPlayer player,GraphStorage store,UUID draft){
        discardPreview(player,store,draft,"nodeBatch");
    }
    void discardFreeRampPreview(ServerPlayer player,GraphStorage store,UUID draft){
        discardPreview(player,store,draft,"freeRamp");
    }
    void discardOtherFreeRampPreviews(ServerPlayer player,GraphStorage store,UUID draft){
        boolean removed=false;
        for(var it=jobs.values().iterator();it.hasNext();){
            var job=it.next();
            if(!job.owner.equals(player.getUUID())||!job.freeRampEdit()||job.applied!=0
                    ||job.phase!=Phase.PLAN&&job.phase!=Phase.REVIEW||Objects.equals(job.draft,draft))continue;
            job.release(player.serverLevel());job.forgetPlanning();it.remove();removed=true;
        }
        if(removed)store.setDirty();
    }
    private void discardPreview(ServerPlayer player,GraphStorage store,UUID draft,String operation){
        boolean removed=false;
        for(var it=jobs.values().iterator();it.hasNext();){
            var job=it.next();
            if(!job.owner.equals(player.getUUID())||!draft.equals(job.draft)||job.editRequest==null
                    ||!job.editRequest.getString("Op").equals(operation)||job.applied!=0
                    ||job.phase!=Phase.PLAN&&job.phase!=Phase.REVIEW)continue;
            job.release(player.serverLevel());job.forgetPlanning();it.remove();removed=true;
        }
        if(removed)store.setDirty();
    }
    void dropInspection(ServerPlayer player){
        var old=inspections.remove(player.getUUID());if(old!=null)old.job.release(player.serverLevel());
    }
    void inspect(ServerPlayer p,GraphStorage store,EditHistory.Change change,CompoundTag request,CompoundTag reply){
        dropInspection(p);
        // Preview uses the same graph dependencies as construction: a socket
        // needs an installed host, and removal must retire its branches first.
        // Slow-route fitting appends split host pieces after the ramp geometry.
        var parts=ConstructionOrder.hostOrder(change.before());Collections.reverse(parts);
        parts.addAll(ConstructionOrder.hostOrder(change.after()));
        var j=new Job(UUID.randomUUID(),p.getUUID(),parts,store.graph.revision());j.editRequest=request.copy();
        j.keepSurvey="interchange".equals(request.getString("Op"))&&change.after().stream()
                .anyMatch(segment->TrafficSignals.slowPath(segment.edge().profile()));
        j.removalCount=change.before().size();inspections.put(j.owner,new Inspection(j,request.getLong("Request")));
        reply.putUUID("Inspection",j.id);
    }
    void acceptInspection(ServerPlayer player,GraphStorage store,UUID id,CompoundTag reply){
        var scan=inspections.get(player.getUUID());
        if(scan==null||!scan.job.id.equals(id)||scan.conflicts!=0||scan.job.phase!=Phase.REVIEW||scan.job.revision!=store.graph.revision())throw new IllegalArgumentException("预检已失效，请重新预览立交");
        // This is the player's final build action after the complete interchange
        // inspection. Terrain edits were already planned with that inspection;
        // do not require the same build action again in the task list.
        // Ownership, permissions and live terrain are verified again at commit.
        var job=scan.job;job.requireCreationAllowed(store.graph);job.buildWhenReady(true);job.phase=Phase.BUILD;
        job.inspectedInterchange=job.sections.stream().anyMatch(part->part.edge().interchange()!=null);
        inspections.remove(job.owner);jobs.put(job.id,job);store.setDirty();
        reply.putBoolean("Queued",true);reply.putBoolean("StartRequested",job.buildWhenClear);reply.putBoolean("JobReply",true);describe(job,reply,false,0);
    }
    private void inspectTick(ServerLevel level,GraphStorage store){
        if(inspections.isEmpty())return;
        // A lone inspection was yielding for most of a 50 ms tick even
        // while the server was idle. Spend a little more of that slack on
        // ready units only. A cold-chunk wait still yields immediately.
        var server=level.getServer();
        boolean spare=inspections.size()==1&&server.getPlayerCount()==1&&server.getAverageTickTime()<30
                &&jobs.values().stream().noneMatch(Job::active);
        long until=System.nanoTime()+(spare?10_000_000:4_000_000);
        var scans=new ArrayList<>(inspections.values());
        int first=Math.floorMod(inspectionTurn++,scans.size());
        for(int i=0;i<scans.size();i++){
            var scan=scans.get((first+i)%scans.size());var j=scan.job;var p=level.getServer().getPlayerList().getPlayer(j.owner);
            if(p==null||p.serverLevel()!=level||!p.isCreative()||!p.mayBuild()){j.release(level);inspections.remove(j.owner);continue;}
            // A preview belongs to the active editing session, not to a short timer which can
            // run out while its mesh is still being assembled or the player reviews the result.
            if(j.revision!=store.graph.revision()){
                var msg=EditorNetwork.message("status");msg.putLong("Request",scan.request);msg.putBoolean("InspectionUpdate",true);
                msg.putBoolean("InspectionInvalid",true);msg.putString("Text","路网已变化，请重新预览");
                EditorNetwork.tell(p,msg);j.release(level);inspections.remove(j.owner);continue;
            }
            if(j.phase==Phase.REVIEW&&(scan.conflicts!=0||level.getGameTime()>j.surveyUntil))j.dropSurvey(level);
            if(j.phase==Phase.REVIEW||System.nanoTime()>=until)continue;
            Progress prior;
            do{
                prior=j.progress();inspectSection(level,store,p,scan,until);
            }while(j.phase==Phase.PLAN&&!j.paused&&!j.progress().equals(prior)&&System.nanoTime()<until);
        }
    }
    /** Keep reports local to one section while spending the remaining tick
     * budget on further ready sections. Cold chunks still yield immediately. */
    private static void inspectSection(ServerLevel level,GraphStorage store,ServerPlayer p,Inspection scan,long until){
        var j=scan.job;
        int beforeSteps=j.steps.size(),index=j.nextSectionIndex();
        record Patch(UUID object,int x,int y,int z){}
        record Finding(RoadEnvelope.Violation violation,String label){}
        var findings=new LinkedHashMap<Patch,Finding>();
        j.inspectionReport=(object,v,label)->{
            var at=v.at();var key=new Patch(object,(int)Math.floor(at.x()/4),(int)Math.floor(at.y()),(int)Math.floor(at.z()/4));
            var old=findings.get(key);if(old==null||v.available()<old.violation().available())findings.put(key,new Finding(v,label));
        };
        j.inspectedGeometry=null;
        try{
            // Validation and terrain now yield inside one section. Use the
            // remaining inspection budget for those small units instead of
            // imposing a whole extra tick per unit. Keep each report scoped
            // to its original section, and still yield on cold chunk loads.
            Progress prior;
            do{prior=j.progress();advance(level,store,p,j);}
            while(!j.paused&&j.phase==Phase.PLAN&&j.steps.size()==beforeSteps
                    &&!j.progress().equals(prior)&&System.nanoTime()<until);
        }finally{j.inspectionReport=null;}
        var msg=EditorNetwork.message("status");
        if(j.paused){
            var s=j.sections.get(index);var at=j.issue==null?s.ribbon().station(s.ribbon().length()/2).center():j.issue;
            msg.put("IssueAt",GraphStorage.point(at));msg.putString("Reason",j.message);j.issue=null;scan.conflicts++;
            // Later segments must still see geometry already checked in this preview,
            // even if terrain preparation for this segment failed.
            if(j.inspectedGeometry!=null&&j.shadow!=null)project(p,j,j.inspectedGeometry);
            j.finishSection();j.steps.add(new EditHistory.Change(UUID.randomUUID(),List.of(),List.of()));j.paused=false;
            if(j.steps.size()==j.sections.size()){j.phase=Phase.REVIEW;j.forgetPlanning();}
        }
        j.inspectedGeometry=null;
        if(!findings.isEmpty()){
            var batch=new ListTag();
            for(var entry:findings.entrySet()){
                var finding=entry.getValue();var object=entry.getKey().object();var at=finding.violation().at();
                var item=GraphStorage.point(at);item.putUUID("Road",j.sections.get(index).edge().id());item.putUUID("Other",object);
                item.putDouble("Available",finding.violation().available());item.putDouble("Required",finding.violation().required());
                item.putString("Reason","路段 "+(index+1)+" · "+finding.label()+object.toString().substring(0,8)+" · "+finding.violation().message());batch.add(item);
                if(batch.size()==64){
                    var packet=EditorNetwork.message("status");packet.putLong("Request",scan.request);packet.putBoolean("InspectionUpdate",true);
                    packet.put("Issues",batch);EditorNetwork.tell(p,packet);batch=new ListTag();
                }
            }
            if(!batch.isEmpty())msg.put("Issues",batch);
            scan.conflicts+=findings.size();
        }
        boolean progress=j.steps.size()!=beforeSteps||level.getGameTime()%20==0;
        if(findings.isEmpty()&&!msg.contains("IssueAt")&&j.phase!=Phase.REVIEW&&!progress)return;
        msg.putLong("Request",scan.request);msg.putBoolean("InspectionUpdate",true);
        msg.putBoolean("InspectionComplete",j.phase==Phase.REVIEW);
        msg.putBoolean("Clear",j.phase==Phase.REVIEW&&scan.conflicts==0);msg.putString("Text",j.phase==Phase.REVIEW?
                "预检完成 · "+j.sections.size()+" 段，"+scan.conflicts+" 处冲突 · 替换 "+j.deltas().stream().filter(TerrainEdits::needsReview).count()+" 个方块":"正在预检 "+j.steps.size()+"/"+j.sections.size()+" 段"+(j.needed==null?"":" · 载入区块 "+j.readyChunks+"/"+j.needed.size())+(scan.conflicts==0?"":" · "+scan.conflicts+" 处冲突"));
        EditorNetwork.tell(p,msg);
    }

    record PlannedTerrain(long graphRevision,Map<Long,Long> chunks,List<SpatialRoads.Geometry> geometry,BakedRoadDecks.Prepared baked){
        PlannedTerrain{chunks=Map.copyOf(chunks);geometry=List.copyOf(geometry);}
    }
    private record PlanSection(UUID road,boolean forward){}
    private record Progress(Phase phase,int section,int terrain,int validation,int baked){}
    static final class Job {
        final UUID id,owner;
        final List<RoadGraph.Segment> sections;
        ArrayDeque<PlanSection> planOrder;
        UUID draft;Point3 issue;
        LatestPreviewWork.Ticket previewTicket;
        CompoundTag editRequest,rampSurvey,draftRequest;
        void survey(CompoundTag input){
            if(!input.contains("RampDraft"))return;
            rampSurvey=new CompoundTag();
            for(var key:List.of("RampDraft","SurveyChunks","StartPick","EndPick","FreeRampPort","RampExit","RampEntry","RampConnection","RampGeneratedVia","RampPlanCurves"))if(input.contains(key))rampSurvey.put(key,input.get(key).copy());
            if(input.contains("Via"))rampSurvey.put("Via",input.get("Via").copy());
        }
        int removalCount=-1;
        Map<Long,List<RoadEnvelope.Deck>> reserved;
        Map<Long,List<RoadEnvelope.Deck>> clearance(){
            if(!stagedEdit())return Map.of();
            if(reserved!=null)return reserved;
            reserved=new HashMap<>();
            for(var s:sections.subList(removalCount,sections.size()))for(var face:reservedDecks(s)){
                int x0=(int)Math.floor(Math.min(face.a().x(),Math.min(face.b().x(),face.c().x())))>>4;
                int x1=(int)Math.floor(Math.max(face.a().x(),Math.max(face.b().x(),face.c().x())))>>4;
                int z0=(int)Math.floor(Math.min(face.a().z(),Math.min(face.b().z(),face.c().z())))>>4;
                int z1=(int)Math.floor(Math.max(face.a().z(),Math.max(face.b().z(),face.c().z())))>>4;
                for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)reserved.computeIfAbsent(ChunkPos.asLong(x,z),k->new ArrayList<>()).add(face);
            }
            return reserved;
        }
        private static List<RoadEnvelope.Deck> reservedDecks(RoadGraph.Segment road){
            var edge=road.edge();var path=road.ribbon();
            var form=edge.form();var piece=edge.interchange();
            if(form!=null&&form.kind()==RoadForm.Kind.ACCESS_HOST&&piece!=null
                    &&(DiamondLayout.matches(piece.style())&&piece.name().equals("主路 2")||TrafficSignals.slowPath(edge.profile()))){
                // The shallow ramp slot has already been cut out of the lower
                // carriageway. Reserve the exact remaining motor and walking decks.
                return edge.surfaceForm().decks(road.start().position(),edge.clearance(),path,edge.profile());
            }
            return RoadEnvelope.decks(path,edge.profile(),edge.clearance());
        }
        boolean stagedEdit(){return removalCount>=0;}
        EditHistory.Change previewChange(){
            var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var step:steps){
                for(var road:step.before())if(after.remove(road.edge().id())==null)before.putIfAbsent(road.edge().id(),road);
                for(var road:step.after())after.put(road.edge().id(),road);
            }
            return new EditHistory.Change(id,List.copyOf(before.values()),List.copyOf(after.values()));
        }
        Object drawingPreviewSource;
        int drawingPreviewSteps=-1;
        long drawingPreviewRevision=-1;
        CompoundTag drawingPreview;
        /** The viewport follows the whole authored road while terrain work advances in pieces. */
        EditHistory.Change drawingPreviewChange(){
            var before=new LinkedHashMap<UUID,RoadGraph.Segment>();
            var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
            var changes=new ArrayList<>(steps);
            boolean current=phase==Phase.PLAN&&(terrainPlan!=null||layout!=null);
            if(current)changes.add(terrainPlan!=null?terrainPlan.change:
                    new EditHistory.Change(id,layout.before(),layout.after()));
            for(var change:changes){
                for(var road:change.before())if(after.remove(road.edge().id())==null)before.putIfAbsent(road.edge().id(),road);
                for(var road:change.after())after.put(road.edge().id(),road);
            }
            for(int index=steps.size()+(current?1:0);index<sections.size();index++){
                var road=sections.get(index);after.putIfAbsent(road.edge().id(),road);
            }
            return new EditHistory.Change(id,List.copyOf(before.values()),List.copyOf(after.values()));
        }
        EditHistory.Change editBase;
        EditHistory.Change tollPreview;
        double editSectionLength;
        TerrainEdits.Preparation terrainPlan;
        EditorServer.ChangeValidation validation;
        boolean preparedGeometryReuse;
        BakedRoadDecks.Preparation bakedPlan;
        InterchangeConstruction interchange;
        boolean undoBySection;
        final Map<UUID,PlannedTerrain> terrainSnapshots=new HashMap<>();
        LaneJunctions.Choice startPick,endPick;
        boolean singleSide;
        final List<EditHistory.Change> steps=new ArrayList<>();
        final Set<Long> held=new LinkedHashSet<>(),visited=new HashSet<>();
        final long[] nanos=new long[Phase.values().length];
        boolean buildWhenClear,inspectedInterchange;
        // Separate ticket ownership allows the current section to release every one of its
        // tickets even where consecutive sections cover the same chunk.
        private static final TicketType<UUID> NEXT_SECTION=TicketType.create("splineroads_next_section",UUID::compareTo);
        private static final int MAX_NEXT_CHUNKS=64;
        private static final int LOOKAHEAD_SECTIONS=3;
        final Set<Long> nextTickets=new LinkedHashSet<>();
        private final Set<Long> nextWindow=new LinkedHashSet<>();
        // Only footprint keys are prefetched. Actual checks always wait for
        // the current section, in the original host/branch dependency order.
        private final Map<UUID,Set<Long>> inspectionChunks=new HashMap<>();
        boolean inspectingTemplate(){return phase==Phase.PLAN && inspectionReport!=null && stagedEdit();}
        Set<Long> inspectionArea(ServerLevel level,RoadGraph.Segment road){
            return inspectionChunks.computeIfAbsent(road.edge().id(),
                    id->chunks(level.getWorldBorder(),List.of(),List.of(road)));
        }
        private int nextTicketStep=-1;
        private long nextTicketRevision=-1;
        private void clearNextTickets(ServerLevel level){
            for(long key:nextTickets)level.getChunkSource().removeRegionTicket(NEXT_SECTION,new ChunkPos(key),0,id);
            inspectionChunks.clear();nextTickets.clear();nextWindow.clear();nextTicketStep=-1;nextTicketRevision=-1;
        }
        void requestInspectedChunks(ServerLevel level,GraphStorage store,int index,int coldBudget){
            boolean surveying=inspectingTemplate();
            if(!surveying&&(!inspectedInterchange||phase!=Phase.BUILD))return;
            int count=surveying?sections.size():steps.size();
            if(paused||index>=count||coldBudget<=0)return;
            long revision=store.graph.revision();
            var chunks=level.getChunkSource();
            if(nextTicketStep!=index||nextTicketRevision!=revision){
                nextWindow.clear();
                for(int i=index;i<Math.min(count,index+LOOKAHEAD_SECTIONS)&&nextWindow.size()<MAX_NEXT_CHUNKS;i++){
                    Set<Long> keys;
                    if(surveying){
                        try{keys=inspectionArea(level,sections.get(i));}
                        catch(IllegalArgumentException unavailable){break;} // Handle at its own cursor.
                    }else{
                        var snapshot=terrainSnapshots.get(steps.get(i).id());
                        if(snapshot==null||snapshot.graphRevision()!=revision+i-applied)break;
                        keys=snapshot.chunks().keySet();
                    }
                    for(long key:keys){
                        if(BuildWorkload.intersectsBorder(level.getWorldBorder(),key))nextWindow.add(key);
                        if(nextWindow.size()==MAX_NEXT_CHUNKS)break;
                    }
                }
                for(var it=nextTickets.iterator();it.hasNext();){
                    long key=it.next();
                    if(!nextWindow.contains(key)){chunks.removeRegionTicket(NEXT_SECTION,new ChunkPos(key),0,id);it.remove();}
                }
                nextTicketStep=index;nextTicketRevision=revision;
            }
            for(long key:nextWindow){
                if(!nextTickets.add(key))continue;
                var pos=new ChunkPos(key);chunks.addRegionTicket(NEXT_SECTION,pos,0,id);
                if(chunks.getChunkNow(pos.x,pos.z)==null&&--coldBudget==0)break;
            }
        }
        void adoptInspectedChunks(ServerLevel level){
            if(phase!=Phase.BUILD&&!inspectingTemplate())return;
            for(long key:nextTickets)if(needed.contains(key)&&held.add(key))
                level.getChunkSource().addRegionTicket(TICKET,new ChunkPos(key),0,id);
        }
        long historyOrder;
        void buildWhenReady(boolean value){
            buildWhenClear=value;
            if(value&&historyOrder==0)historyOrder=HistoryRetention.nextTime();
        }
        Phase phase=Phase.PLAN;
        Speed speed=Speed.BALANCED;
        boolean paused,historyRecorded;
        SpatialRoads.Report inspectionReport;
        EditHistory.Change inspectedGeometry;
        String message="",queueReason="";
        long revision,elapsedMillis,writes,lastTickNanos,sectionNanos,bakedWorkNanos;
        int applied,validationReuses,bakedReuses,transientRetries,readyChunks;
        final Set<BlockPos> retainedBlocks=new HashSet<>();
        GraphStorage shadow;
        final Map<BlockPos,TerrainEdits.State> projected=new HashMap<>();
        List<TerrainEdits.Delta> changes;
        Set<Long> needed;
        RoadJunctions.Layout layout;
        Job(UUID id,UUID owner,List<RoadGraph.Segment> sections,long revision){
            this.id=id;this.owner=owner;this.sections=new ArrayList<>(sections);this.revision=revision;
        }
        boolean twoEndedRamp(){return editRequest==null&&!stagedEdit()&&!sections.isEmpty()&&sections.get(0).edge().profile().roadClass()==CrossSection.RoadClass.RAMP;}
        boolean freeRampEdit(){return editRequest!=null&&editRequest.getString("Op").equals("freeRamp");}
        /** A saved review can be confirmed without running the editor's preview again. */
        void requireCreationAllowed(RoadGraph graph){
            if(applied!=0||historyRecorded)return;
            if(twoEndedRamp()){
                NewRampPolicy.requireRoads(sections);
                NewRampPolicy.requirePicks(graph,startPick,endPick);
                for(var step:steps)NewRampPolicy.requireRoads(step.before());
            }else if(editRequest!=null)switch(editRequest.getString("Op")){
                case "interchange" -> NewRampPolicy.requireInterchange(editRequest,sections);
                case "freeRamp" -> NewRampPolicy.requireDraft(graph,FreeRampCodec.read(editRequest.getCompound("FreeRampDraft")));
                case "drawnAccess" -> NewRampPolicy.requireAccess(graph,GraphStorage.readProfile(editRequest),editRequest);
                case "copy" -> {
                    NewRampPolicy.requireCopy(sections);
                    for(var step:steps)NewRampPolicy.requireCopy(step.after());
                }
            }
        }
        boolean obsoletePreview(){return freeRampEdit()&&applied==0&&(phase==Phase.PLAN||phase==Phase.REVIEW)
                &&previewTicket!=null&&!previewTicket.current();}
        int nextSectionIndex(){
            if(!twoEndedRamp())return steps.size();
            if(planOrder==null){
                planOrder=new ArrayDeque<>();int left=steps.size(),right=sections.size()-1;
                // A legacy unfinished plan consumed a prefix; install its arrival
                // socket first. New ramps advance from both real sockets inward.
                boolean forward=steps.isEmpty();
                while(left<=right){int index=forward?left++:right--;planOrder.addLast(new PlanSection(sections.get(index).edge().id(),forward));forward=!forward;}
            }
            if(planOrder.isEmpty())throw new IllegalStateException("匝道施工分段顺序已完成");
            var id=planOrder.getFirst().road();
            for(int i=0;i<sections.size();i++)if(sections.get(i).edge().id().equals(id))return i;
            throw new IllegalStateException("匝道施工分段顺序与路线不一致");
        }
        void finishSection(){if(twoEndedRamp()){nextSectionIndex();planOrder.removeFirst();}}
        void replaceSection(int index,List<RoadGraph.Segment> smaller){
            if(twoEndedRamp()){
                if(nextSectionIndex()!=index)throw new IllegalStateException("不能替换非当前匝道施工段");
                var old=planOrder.removeFirst();var replacement=new ArrayList<PlanSection>();
                for(var road:smaller)replacement.add(new PlanSection(road.edge().id(),old.forward()));
                if(!old.forward())Collections.reverse(replacement);
                var tail=new ArrayList<>(planOrder);planOrder.clear();planOrder.addAll(replacement);planOrder.addAll(tail);
            }
            sections.remove(index);sections.addAll(index,smaller);
        }
        ListTag planOrderTag(){
            var tag=new ListTag();if(planOrder!=null)for(var part:planOrder){var item=new CompoundTag();item.putUUID("Road",part.road());item.putBoolean("Forward",part.forward());tag.add(item);}return tag;
        }
        void readPlanOrder(ListTag saved){
            planOrder=new ArrayDeque<>();var known=new HashSet<UUID>();for(var road:sections)known.add(road.edge().id());var seen=new HashSet<UUID>();
            for(var raw:saved){var tag=(CompoundTag)raw;var id=tag.getUUID("Road");if(!known.contains(id)||!seen.add(id))throw new IllegalArgumentException("保存的匝道施工分段顺序无效");planOrder.addLast(new PlanSection(id,tag.getBoolean("Forward")));}
            if(planOrder.size()+steps.size()!=sections.size())throw new IllegalArgumentException("保存的匝道施工分段数量不一致");
        }
        long finishedAt;
        boolean finished(){return phase==Phase.DONE||phase==Phase.CANCELLED;}
        UUID historyId(){
            return id;
        }
        boolean active(){return phase==Phase.PLAN||phase==Phase.BUILD||phase==Phase.ROLLBACK;}
        int cursor(){return phase==Phase.PLAN?steps.size():applied;}
        // Only completed computation advances the same-tick loop. Ticket requests alone
        // must still yield, preserving the per-tick cold-chunk request limit.
        Progress progress(){return new Progress(phase,cursor(),terrainPlan==null?-1:terrainPlan.progress(),validation==null?-1:validation.progress(),bakedPlan==null?-1:bakedPlan.progress());}
        // A complete interchange transaction needs all inspected chunks again.
        // Keep a bounded set of already-loaded chunks warm until confirmation.
        // Expiry releases only the cache. The preview and its checks remain valid.
        private static final TicketType<UUID> SURVEY=TicketType.create("splineroads_interchange_survey",UUID::compareTo,1200);
        private final Set<Long> surveyed=new HashSet<>();
        private long surveyUntil;
        private boolean keepSurvey;
        void retainSurvey(ServerLevel level){
            if(!keepSurvey||!inspectingTemplate())return;
            for(long key:held){
                if(surveyed.size()>=2048)break;
                if(surveyed.add(key))level.getChunkSource().addRegionTicket(SURVEY,new ChunkPos(key),0,id);
            }
            surveyUntil=level.getGameTime()+200;
        }
        void dropSurvey(ServerLevel level){
            for(long key:surveyed)level.getChunkSource().removeRegionTicket(SURVEY,new ChunkPos(key),0,id);
            surveyed.clear();
        }
        void release(ServerLevel level){
            dropSurvey(level);clearNextTickets(level);releaseCurrent(level);
        }
        void releaseCurrent(ServerLevel level){
            if(interchange!=null){interchange.close();interchange=null;}
            if(bakedPlan!=null){bakedWorkNanos+=bakedPlan.workNanos();bakedPlan.close();}bakedPlan=null;
            for(long key:held)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,id);
            held.clear();needed=null;readyChunks=0;layout=null;editBase=null;terrainPlan=null;validation=null;preparedGeometryReuse=false;sectionNanos=0;
        }
        void forgetPlanning(){shadow=null;reserved=null;projected.clear();}
        List<TerrainEdits.Delta> deltas(){
            if(changes==null){
                var merged=new TreeMap<BlockPos,TerrainEdits.Delta>();
                for(var step:steps)for(var d:step.deltas()){
                    var first=merged.get(d.pos());var combined=first==null?d:new TerrainEdits.Delta(d.pos(),first.before(),d.after());
                    if(combined.before().equals(combined.after()))merged.remove(d.pos());else merged.put(d.pos(),combined);
                }
                changes=List.copyOf(merged.values());
            }
            return changes;
        }
    }

    private static CompoundTag draftSignature(CompoundTag input){
        var signature=input.copy();
        for(var key:List.of("Request","ManualQueue","RampDraft","SurveyChunks","SurveySavedTurn","FreeRampWarnings"))signature.remove(key);
        if(signature.contains("FreeRampDraft"))signature.getCompound("FreeRampDraft").remove("SurfaceFrames");
        return signature;
    }
    private static boolean sameDraft(CompoundTag input,CompoundTag previous){
        if(previous==null)return false;
        var a=draftSignature(input);var b=draftSignature(previous);
        // These points are a server result, not a change to the authored request.
        a.remove("RampGeneratedVia");b.remove("RampGeneratedVia");return a.equals(b);
    }
    boolean reuseDraft(ServerPlayer p,GraphStorage store,CompoundTag input,CompoundTag reply){
        EditorServer.normalizeRampSectionRequest(input);
        if(!input.hasUUID("DraftId"))return false;
        var draft=input.getUUID("DraftId");
        for(var it=jobs.values().iterator();it.hasNext();){
            var old=it.next();
            if(!old.owner.equals(p.getUUID())||!draft.equals(old.draft))continue;
            boolean preview=old.phase==Phase.PLAN||old.phase==Phase.REVIEW;
            if(!preview&&old.phase!=Phase.BUILD)continue;
            if(preview&&old.revision!=store.graph.revision()){
                old.release(p.serverLevel());old.forgetPlanning();it.remove();store.setDirty();continue;
            }
            var previous=old.editRequest==null?old.draftRequest:draftSignature(old.editRequest);
            if(!sameDraft(input,previous)||(preview&&old.paused&&old.editRequest!=null&&EditorServer.surveysTurn(old.editRequest))){
                if(preview){old.release(p.serverLevel());it.remove();store.setDirty();}
                continue;
            }
            boolean start=old.phase==Phase.BUILD||!old.freeRampEdit()&&input.getBoolean("ManualQueue");
            old.requireCreationAllowed(store.graph);
            if(preview&&old.freeRampEdit())old.previewTicket=LatestPreviewWork.currentTicket();
            if(old.buildWhenClear!=start){
                old.buildWhenReady(start);
                if(start&&old.phase==Phase.REVIEW&&old.deltas().stream().noneMatch(TerrainEdits::needsReview))old.phase=Phase.BUILD;
                store.setDirty();
            }
            reply.putBoolean("Queued",true);reply.putBoolean("StartRequested",start);reply.putBoolean("JobReply",true);
            describe(old,reply,false,0);
            if(old.tollPreview!=null)EditorServer.previewToll(reply,store,old.phase==Phase.REVIEW?old.previewChange():old.tollPreview);
            if(old.draftRequest!=null&&old.draftRequest.contains("Toll"))EditorServer.previewDrawingJob(reply,store,old);
            return true;
        }
        return false;
    }
    Job enqueueDraft(ServerPlayer p,GraphStorage store,List<RoadGraph.Segment> roads,CompoundTag input,CompoundTag reply){
        EditorServer.normalizeRampSectionRequest(input);EditorServer.requireRampSection(roads,input);
        var from=EditorServer.routePick(store,input,"StartPick");var to=EditorServer.routePick(store,input,"EndPick");
        roads=EditorServer.gradeLaneRoute(store,roads,from,to);
        store.spatial.checkContacts(roads,from,to);
        if(reuseDraft(p,store,input,reply)){
            var reused=jobs.get(reply.getUUID("JobId"));EditorServer.previewDrawingJob(reply,store,reused);return reused;
        }
        UUID draft=input.hasUUID("DraftId")?input.getUUID("DraftId"):null;
        var parts=sections(store.spatial,store.spatial.continueMarkings(roads));
        var job=new Job(UUID.randomUUID(),p.getUUID(),parts,store.graph.revision());job.draft=draft;job.queueReason=reply.getString("QueueReason");job.draftRequest=draftSignature(input);job.buildWhenReady(input.getBoolean("ManualQueue"));
        job.startPick=from;job.endPick=to;job.singleSide=input.getBoolean("OneSideContact");job.survey(input);
        jobs.put(job.id,job);store.setDirty();
        reply.putBoolean("Queued",true);reply.putBoolean("StartRequested",job.buildWhenClear);reply.putBoolean("JobReply",true);describe(job,reply,false,0);
        EditorServer.previewDrawingJob(reply,store,job);
        return job;
    }
    Job enqueueEdit(ServerPlayer player,GraphStorage store,EditHistory.Change change,CompoundTag request,CompoundTag reply){
        return enqueueEdit(player,store,change,change.before().isEmpty()?change.after().get(0):change.before().get(0),request,reply);
    }
    /** A write-budget decision follows a completed survey. Keep that exact preview;
     * moving the commit into the queue must not perform the entire survey a second time. */
    Job enqueuePreparedFreeRamp(ServerPlayer player,GraphStorage store,EditHistory.Change change,
            List<SpatialRoads.Geometry> geometry,CompoundTag request,CompoundTag reply){
        var job=enqueueEdit(player,store,change,request,reply);
        if(!job.freeRampEdit()||job.phase!=Phase.PLAN||!job.steps.isEmpty())return job;
        job.steps.add(change);job.editBase=null;job.phase=Phase.REVIEW;
        job.terrainSnapshots.put(change.id(),new PlannedTerrain(store.graph.revision(),ContinuousCollision.snapshot(player.serverLevel(),geometry),geometry,null));
        job.forgetPlanning();describe(job,reply,false,0);store.setDirty();return job;
    }
    void enqueueSlipSurvey(ServerPlayer player,GraphStorage store,CompoundTag request,CompoundTag reply){
        var selected=request.getList("Selected",Tag.TAG_COMPOUND);
        var seed=request.hasUUID("Main")?store.graph.segment(request.getUUID("Main"))
                :selected.isEmpty()?null:store.graph.segment(selected.getCompound(0).getUUID("Id"));
        if(seed==null)throw new IllegalArgumentException("路口已变化，请重新选择");
        enqueueEdit(player,store,null,seed,request,reply);
    }
    private Job enqueueEdit(ServerPlayer player,GraphStorage store,EditHistory.Change change,RoadGraph.Segment seed,CompoundTag request,CompoundTag reply){
        var edit=request.copy();edit.remove("Request");edit.remove("ManualQueue");
        UUID draft=edit.hasUUID("DraftId")?edit.getUUID("DraftId"):null;
        for(var existing:jobs.values()){
            if(existing.owner.equals(player.getUUID())&&edit.equals(existing.editRequest)&&(existing.active()||existing.phase==Phase.REVIEW)){
                if(existing.freeRampEdit()&&existing.applied==0&&(existing.phase==Phase.PLAN||existing.phase==Phase.REVIEW))existing.previewTicket=LatestPreviewWork.currentTicket();
                if(request.getBoolean("ManualQueue")&&!existing.freeRampEdit()){
                    existing.buildWhenReady(true);
                    if(existing.phase==Phase.REVIEW&&existing.deltas().stream().noneMatch(TerrainEdits::needsReview))existing.phase=Phase.BUILD;
                    store.setDirty();
                }
                reply.putBoolean("Queued",true);reply.putBoolean("JobReply",true);reply.putBoolean("StartRequested",existing.buildWhenClear);describe(existing,reply,false,0);return existing;
            }
        }
        var job=new Job(UUID.randomUUID(),player.getUUID(),List.of(seed),store.graph.revision());
        String op=request.getString("Op");
        if(op.equals("drawnAccess")||op.equals("freeRamp"))job.editSectionLength=64;
        if(op.equals("freeRamp"))job.previewTicket=LatestPreviewWork.currentTicket();
        // batchPrepare already resolved the complete free-ramp graph and generated its nose
        // sign. This immutable result belongs to this graph revision and this exact input.
        if(change!=null&&op.equals("freeRamp"))job.editBase=editWorkSections(change,job.editSectionLength,store.graph);
        if(change!=null&&!op.equals("freeRamp") && (op.equals("interchange")||!op.equals("handle")&&java.util.stream.Stream.concat(change.before().stream(),change.after().stream()).anyMatch(s->s.edge().interchange()!=null))){
            var removal=ConstructionOrder.hostOrder(change.before());Collections.reverse(removal);
            job.sections.clear();job.sections.addAll(removal);job.removalCount=job.sections.size();job.sections.addAll(ConstructionOrder.hostOrder(change.after()));
        }
        if(change!=null&&Set.of("inlineToll","refitToll").contains(op))job.tollPreview=change;
        job.buildWhenReady(request.getBoolean("ManualQueue")&&!op.equals("freeRamp"));job.draft=draft;job.editRequest=edit;jobs.put(job.id,job);store.setDirty();
        reply.putBoolean("Queued",true);reply.putBoolean("StartRequested",job.buildWhenClear);reply.putBoolean("JobReply",true);describe(job,reply,false,0);return job;
    }
    /** Work boundaries partition the authored surface; the resulting edit is still one transaction. */
    static EditHistory.Change editWorkSections(EditHistory.Change change,double maximum){
        return editWorkSections(change,maximum,null);
    }
    private static EditHistory.Change editWorkSections(EditHistory.Change change,double maximum,RoadGraph context){
        if(!(maximum>0))return change;
        var parts=new ArrayList<RoadGraph.Segment>();
        for(var road:change.after()){
            parts.addAll(RoadJunctions.workSections(road,maximum,true));
            if(parts.size()>8192)throw new IllegalArgumentException("超过单个施工任务的区段预算");
        }
        if(parts.stream().noneMatch(r->r.edge().gantries().stream().anyMatch(g->g.kind()==Gantries.Kind.FORK)))
            return new EditHistory.Change(change.id(),change.before(),parts);
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();var removed=new HashSet<UUID>();
        for(var old:change.before())removed.add(old.edge().id());
        if(context!=null)for(var edge:context.edges())if(!removed.contains(edge.id()))roads.put(edge.id(),context.segment(edge.id()));
        for(var part:parts)roads.put(part.edge().id(),part);
        return new EditHistory.Change(change.id(),change.before(),InterchangeSigns.conformFreeRampPavement(parts,roads.values()));
    }
    private static List<RoadGraph.Segment> splitSection(SpatialRoads index,RoadGraph.Segment road,double limit){
        var path=road.ribbon();
        if(path.length()<=limit)return List.of(road);
        var rows=path.stations();var peers=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1).center();var b=rows.get(i).center();
            for(var g:index.query(Math.min(a.x(),b.x())-.01,Math.min(a.z(),b.z())-.01,Math.max(a.x(),b.x())+.01,Math.max(a.z(),b.z())+.01))
                peers.put(g.segment().edge().id(),g.segment());
        }
        return RoadJunctions.workSections(road,limit,true,peers.values());
    }
    private static List<RoadGraph.Segment> sections(SpatialRoads index,List<RoadGraph.Segment> roads){
        var parts=new ArrayList<RoadGraph.Segment>();
        for(var s:roads){
            parts.addAll(splitSection(index,s,64));
            if(parts.size()>8192)throw new IllegalArgumentException("超过单个任务的区段预算");
        }
        return parts;
    }
    Job command(ServerPlayer p,GraphStorage store,CompoundTag t,CompoundTag reply){
        var group=t.getString("Group");
        var owned=matching(p,group);
        var j=t.hasUUID("JobId")?jobs.get(t.getUUID("JobId")):owned.isEmpty()?null:owned.get(owned.size()-1);
        if(j!=null&&!j.owner.equals(p.getUUID()))throw new IllegalArgumentException("没有操作此任务的权限");
        String op=t.getString("Op");
        if(op.equals("new")){
            var profile=EditorServer.inputProfile(t);
            var a=RoadAccess.endpoint(store,point(p,t,"Start"),profile);
            var b=RoadAccess.endpoint(store,point(p,t,"End"),profile);
            var curve=new RoadCurve(a.position(),point(p,t,"Out"),point(p,t,"In"),b.position());
            var edge=new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,
                t.getDouble("Clearance"),RoadGraph.Structure.valueOf(t.getString("Structure")),RoadGraph.RailPath.NONE,
                GraphStorage.policy(t.getCompound("LeftBoundary")),GraphStorage.policy(t.getCompound("RightBoundary")),t.getBoolean("TerrainWork"));
            var proposed=new RoadGraph.Segment(a,b,edge);
            var roads=edge.profile().roadClass()==CrossSection.RoadClass.RAMP?EditorServer.rampRoute(p,store,proposed,t):t.contains("Toll")?TollStation.plan(proposed,GraphStorage.toll(t.getCompound("Toll"))):EditorServer.pathSegments(p,proposed,t);
            var from=EditorServer.routePick(store,t,"StartPick");var to=EditorServer.routePick(store,t,"EndPick");
            roads=EditorServer.gradeLaneRoute(store,roads,from,to);store.spatial.checkContacts(roads,from,to);
            j=new Job(UUID.randomUUID(),p.getUUID(),sections(store.spatial,store.spatial.continueMarkings(roads)),store.graph.revision());
            j.buildWhenReady(true);j.draftRequest=draftSignature(t);j.startPick=from;j.endPick=to;j.singleSide=t.getBoolean("OneSideContact");j.survey(t);
            jobs.put(j.id,j);store.setDirty();
        }else if(!op.equals("list")){
            if(j==null)throw new IllegalArgumentException("未找到施工任务");
            switch(op){
                case "pause" -> {if(j.active()){j.paused=true;j.lastTickNanos=0;j.release(p.serverLevel());}}
                case "resume" -> {
                    if(j.active()){
                        if(j.phase==Phase.PLAN&&j.revision!=store.graph.revision()){restart(j,store);}
                        j.paused=false;j.message="";j.transientRetries=0;
                    }
                }
                case "reviewAgain" -> {
                    if(j.applied!=0)throw new IllegalArgumentException("请先回滚已施工区段");
                    if(j.historyRecorded){store.history.forget(j.owner,j.id);j.historyRecorded=false;}
                    j.release(p.serverLevel());restart(j,store);
                }
                case "startDraft" -> {
                    j.requireCreationAllowed(store.graph);
                    // Older lane-rule previews stored their edit request and job ID without a draft ID.
                    if(j.draft==null && (j.editRequest==null || !EditorServer.surveysTurn(j.editRequest)))
                        throw new IllegalArgumentException("找不到预览草稿");
                    if(j.editRequest==null&&j.rampSurvey==null)EditorServer.requireRampSection(j.sections,j.draftRequest);
                    j.buildWhenReady(true);
                    if(j.phase==Phase.REVIEW&&j.deltas().stream().noneMatch(TerrainEdits::needsReview))j.phase=Phase.BUILD;
                }
                case "build" -> {
                    if(j.phase!=Phase.REVIEW)throw new IllegalArgumentException("完整规划尚未完成");
                    j.requireCreationAllowed(store.graph);
                    if(j.editRequest==null)EditorServer.requireRampSection(j.sections,j.draftRequest);
                    j.buildWhenReady(true);j.phase=Phase.BUILD;j.paused=false;j.message="";
                }
                case "cancel" -> {
                    if(j.phase!=Phase.ROLLBACK)j.retainedBlocks.clear();
                    if(j.historyRecorded){store.history.forget(j.owner,j.id);j.historyRecorded=false;}
                    j.release(p.serverLevel());j.forgetPlanning();j.phase=j.applied==0?Phase.CANCELLED:Phase.ROLLBACK;completed(j);j.paused=false;j.message="";j.transientRetries=0;
                }
                case "speed" -> j.speed=Speed.valueOf(t.getString("Speed"));
                case "page" -> {if(j.phase==Phase.PLAN)throw new IllegalArgumentException("差量尚未生成");}
                default -> throw new IllegalArgumentException("未知施工任务操作");
            }
            store.setDirty();
        }
        var owners=matching(p,op.equals("new")?"":group);
        reply.putDouble("Mspt",p.serverLevel().getServer().getAverageTickTime());
        int index=j==null?0:owners.indexOf(j);reply.putInt("Index",index);reply.putInt("Jobs",owners.size());
        if(index>0)reply.putUUID("Prev",owners.get(index-1).id);if(index+1<owners.size())reply.putUUID("Next",owners.get(index+1).id);
        if(j!=null)describe(j,reply,t.getBoolean("Details")||op.equals("page"),t.getInt("Page"));
        return j;
    }
    static Job latestUnfinished(Collection<Job> jobs,UUID owner,long completedOrder){
        return jobs.stream().filter(j->j.owner.equals(owner)&&!j.finished()&&!j.historyRecorded
                &&j.historyOrder>0&&j.historyOrder>completedOrder).max(Comparator.comparingLong(j->j.historyOrder)).orElse(null);
    }
    boolean newerUnfinished(UUID player,long order){return latestUnfinished(jobs.values(),player,order)!=null;}
    /** A visible unfinished road is still the user's most recent build action. */
    boolean undoUnfinished(ServerPlayer player,GraphStorage store,CompoundTag reply){
        var job=latestUnfinished(jobs.values(),player.getUUID(),store.history.latestUndoOrder(player.getUUID()));
        if(job==null)return false;
        job.release(player.serverLevel());job.forgetPlanning();job.paused=false;job.message="";job.transientRetries=0;
        if(job.phase!=Phase.ROLLBACK)job.retainedBlocks.clear();
        job.phase=job.applied==0?Phase.CANCELLED:Phase.ROLLBACK;completed(job);store.setDirty();
        reply.putBoolean("Queued",job.applied>0);reply.putBoolean("JobReply",true);describe(job,reply,false,0);
        reply.putString("Text",job.applied==0?"已取消最后一次建造":"正在撤销最后一次建造的已完成区段");
        return true;
    }
    boolean historyBusy(ServerPlayer player,GraphStorage store,boolean undo,CompoundTag reply){
        var job=jobs.values().stream().filter(j->j.owner.equals(player.getUUID())&&
                (j.phase==Phase.ROLLBACK&&j.applied>0||j.phase==Phase.BUILD&&j.historyRecorded&&j.applied<j.steps.size()))
                .max(Comparator.comparingLong(j->j.historyOrder)).orElse(null);
        if(job==null)return false;
        // A paused older task must not swallow an undo for a newer completed action.
        if(job.paused&&undo&&store.history.latestUndoOrder(player.getUUID())>job.historyOrder)return false;
        boolean reverse=undo!=(job.phase==Phase.ROLLBACK);
        if(reverse||job.paused){
            job.release(player.serverLevel());job.forgetPlanning();job.terrainSnapshots.clear();
            if(reverse){job.retainedBlocks.clear();if(job.historyRecorded&&!store.history.move(job.owner,job.id,undo))job.historyRecorded=false;}
            job.phase=undo?(job.applied==0?Phase.CANCELLED:Phase.ROLLBACK):
                    (job.applied==job.steps.size()?Phase.DONE:Phase.BUILD);
            job.paused=false;job.message="";job.transientRetries=0;
            if(job.phase==Phase.DONE)recordCompletedHistory(store,job);
            completed(job);store.setDirty();
            reply.putBoolean("Queued",job.active());reply.putBoolean("JobReply",true);describe(job,reply,false,0);
            reply.putString("Text",undo?"正在撤销已完成区段":"正在重做剩余区段");
        }else reply.putString("Text",job.phase==Phase.ROLLBACK?"正在撤销已建区段，请等待完成":"正在重做已建区段，请等待完成");
        return true;
    }
    void replay(ServerPlayer player,GraphStorage store,UUID id,boolean undo,CompoundTag reply){
        var j=jobs.get(id);
        if(j==null||!j.owner.equals(player.getUUID())||!j.historyRecorded)throw new IllegalStateException("找不到这次施工的完整记录");
        j.release(player.serverLevel());j.forgetPlanning();j.retainedBlocks.clear();
        j.phase=undo?(j.applied==0?Phase.CANCELLED:Phase.ROLLBACK):(j.applied==j.steps.size()?Phase.DONE:Phase.BUILD);
        completed(j);j.message="";j.paused=false;j.transientRetries=0;store.history.applied(j.owner,undo);store.setDirty();
        reply.putBoolean("Queued",true);reply.putBoolean("JobReply",true);describe(j,reply,false,0);
    }
    private List<Job> matching(ServerPlayer p,String group){
        return jobs.values().stream().filter(j->j.owner.equals(p.getUUID()))
            .filter(j->switch(group){case "queue"->j.phase==Phase.PLAN||j.phase==Phase.REVIEW;
                case "history"->j.phase==Phase.DONE||j.phase==Phase.CANCELLED||!j.message.isEmpty();default->true;}).toList();
    }
    private static Point3 point(ServerPlayer p,CompoundTag t,String key){
        var v=GraphStorage.point(t.getCompound(key));var l=p.serverLevel();var pos=BlockPos.containing(v.x(),v.y(),v.z());
        if(Math.abs(v.x())>29999984||Math.abs(v.z())>29999984||l.isOutsideBuildHeight(pos)||!l.getWorldBorder().isWithinBounds(pos))
            throw new IllegalArgumentException("任务坐标超出世界范围");
        return v;
    }
    static void describe(Job j,CompoundTag r,boolean details,int page){
        if(j.freeRampEdit()){
            r.putBoolean("FreeRamp",true);
            r.put("FreeRampDraft",j.editRequest.getCompound("FreeRampDraft").copy());
            r.put("FreeRampWarnings",j.editRequest.getList("FreeRampWarnings",Tag.TAG_STRING).copy());
            if(j.draft!=null)r.putUUID("DraftId",j.draft);
            r.putString("WorkStage",j.bakedPlan!=null?"准备路面碰撞":j.phase!=Phase.PLAN?j.phase==Phase.REVIEW?"校验完成":j.phase==Phase.BUILD?"正在建造":j.phase==Phase.DONE?"建造完成":j.phase.name():
                    j.terrainPlan!=null?"准备地形":j.validation!=null?"校验连接与净空":j.needed!=null&&j.readyChunks<j.needed.size()?"载入地形区块":"规划主线接入与结构");
            if(j.validation!=null)r.putInt("ValidationProgress",j.validation.progress());
            if(j.terrainPlan!=null)r.putInt("TerrainProgress",j.terrainPlan.progress());
            if(j.bakedPlan!=null)r.putInt("BakedProgress",j.bakedPlan.progress());
        }
        if(j.editRequest!=null&&j.editRequest.contains("RingImpact"))r.put("RingImpact",j.editRequest.getList("RingImpact",Tag.TAG_COMPOUND).copy());
        if(!j.queueReason.isEmpty())r.putString("QueueReason",j.queueReason);
        r.putUUID("JobId",j.id);r.putString("Phase",j.phase.name());r.putBoolean("Paused",j.paused);r.putString("ErrorText",j.message);r.putInt("RetainedBlocks",j.retainedBlocks.size());
        r.putInt("Total",j.sections.size());r.putInt("Planned",j.steps.size());r.putInt("Built",j.applied);
        if(j.terrainPlan!=null){r.putInt("PlannedUnits",j.terrainPlan.planned());r.putInt("TotalUnits",j.terrainPlan.total());}
        r.putInt("Chunks",j.visited.size());r.putInt("Tickets",j.held.size());r.putLong("Writes",j.writes);r.putLong("Elapsed",j.elapsedMillis);
        r.putLongArray("Timing",j.nanos);r.putString("Speed",j.speed.name());r.putInt("ValidationReuses",j.validationReuses);
        r.putInt("BakedReuses",j.bakedReuses);r.putLong("BakedWorkNanos",j.bakedWorkNanos+(j.bakedPlan==null?0:j.bakedPlan.workNanos()));
        r.put("Start",GraphStorage.point(j.sections.get(0).start().position()));r.put("End",GraphStorage.point(j.sections.get(j.sections.size()-1).end().position()));
        if(!j.freeRampEdit()&&j.sections.get(0).edge().profile().roadClass()==CrossSection.RoadClass.RAMP){
            EditorServer.previewRamp(r,j.sections,j.draftRequest);
            if(j.phase!=Phase.PLAN&&!j.steps.isEmpty()){
                var mesh=new ListTag();for(var road:j.previewChange().after())mesh.add(GraphStorage.writeSegment(road));
                r.put("LanePreviewRoads",mesh);r.put("LanePreviewContext",new ListTag());
            }
        }
        if(j.phase!=Phase.PLAN){
            r.putInt("Count",j.deltas().size());
            if(!j.steps.isEmpty()){
                var ends=j.twoEndedRamp()?new ArrayList<>(j.previewChange().after()):new ArrayList<>(j.steps.get(0).after());
                if(!j.twoEndedRamp()&&j.steps.size()>1)ends.addAll(j.steps.get(j.steps.size()-1).after());
                EditorServer.previewSockets(r,ends,j.sections.get(0).start().id(),j.sections.get(j.sections.size()-1).end().id());
            }
            if(details)TerrainEdits.preview(r,j.deltas(),page);
        }
    }
    private static List<RoadGraph.Segment> repartitionDraft(Job j,GraphStorage store){
        var request=j.draftRequest;
        if(j.applied!=0||j.editRequest!=null||j.rampSurvey!=null||request==null||j.sections.size()<2||
                request.contains("Via")||request.contains("ArcThrough")||request.contains("Toll"))return j.sections;
        for(var key:List.of("Start","End","Out","In","LeftBoundary","RightBoundary"))
            if(!request.contains(key,Tag.TAG_COMPOUND))return j.sections;
        var first=j.sections.get(0);var last=j.sections.get(j.sections.size()-1);
        var e=first.edge();var a=first.start();var b=last.end();
        if(e.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||!e.profile().bridge().equals(BridgeDesign.Settings.DEFAULT)
                ||!a.position().equals(GraphStorage.point(request.getCompound("Start")))||!b.position().equals(GraphStorage.point(request.getCompound("End"))))return j.sections;
        var previous=a;
        for(var part:j.sections){
            var edge=part.edge();
            if(!part.start().equals(previous)||part!=first&&!previous.curveCut()||edge.form()!=null||edge.interchange()!=null||
                    edge.toll()!=null||!edge.rail().sources().isEmpty()||!edge.alignment().equals(e.alignment())||
                    !edge.gantries().isEmpty()||!edge.tapers().isEmpty()||edge.supports().resolved()||edge.excavation().resolved()||
                    !edge.streetLights().isEmpty()||!edge.crossings().isEmpty()||!edge.cycleSpans().isEmpty())return j.sections;
            previous=part.end();
        }
        // Older saves store cuts but retain the original cubic in DraftRequest. Rebuild only uncommitted plain drafts.
        var full=new RoadGraph.Edge(e.id(),e.owner(),a.id(),b.id(),GraphStorage.point(request.getCompound("Out")),
                GraphStorage.point(request.getCompound("In")),e.profile(),e.clearance(),e.structure(),e.rail(),
                GraphStorage.policy(request.getCompound("LeftBoundary")),GraphStorage.policy(request.getCompound("RightBoundary")),e.terrainWork(),
                e.startPort(),last.edge().endPort(),e.paintPhase(),List.of(),e.supports(),e.excavation(),List.of(),e.alignment()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
        return splitSection(store.spatial,new RoadGraph.Segment(a,b,full),64);
    }
    private static void restart(Job j,GraphStorage store){
        var fresh=repartitionDraft(j,store);
        if(fresh!=j.sections){j.sections.clear();j.sections.addAll(fresh);}
        if(j.bakedPlan!=null){j.bakedWorkNanos+=j.bakedPlan.workNanos();j.bakedPlan.close();j.bakedPlan=null;}
        j.forgetPlanning();j.terrainPlan=null;j.validation=null;j.terrainSnapshots.clear();j.steps.clear();j.planOrder=null;j.changes=null;j.revision=store.graph.revision();j.phase=Phase.PLAN;j.paused=false;j.message="";j.transientRetries=0;
    }
    void tick(ServerLevel level,GraphStorage store){
        if(!TerrainJournal.advanceCheckpoint(level)){
            if(TerrainJournal.checkpointFailed(level))for(var job:jobs.values())if((job.active()||job==checkpointJob)&&!job.paused){
                job.paused=true;job.message="区块存盘失败，已保留恢复日志；请检查磁盘后重新载入存档";
                job.release(level);store.setDirty();
            }
            if(!TerrainJournal.checkpointFailed(level)&&checkpointJob!=null&&checkpointJob.phase==Phase.BUILD){
                var job=checkpointJob;
                var player=level.getServer().getPlayerList().getPlayer(job.owner);
                if(player!=null&&player.serverLevel()==level&&player.isCreative()&&player.mayBuild())
                    job.requestInspectedChunks(level,store,job.applied,requestBudget(level,job));
                else job.clearNextTickets(level);
            }
            return;
        }
        checkpointJob=null;
        loadHistory(level,store);
        inspectTick(level,store);
        boolean retired=false;
        for(var it=jobs.values().iterator();it.hasNext();){
            var job=it.next();if(!job.obsoletePreview())continue;
            job.release(level);job.forgetPlanning();it.remove();retired=true;
        }
        if(retired)store.setDirty();
        if(jobs.isEmpty())return;
        var active=jobs.values().stream().filter(j->j.active()&&!j.paused).toList();
        if(active.isEmpty())return;
        long deadline=System.nanoTime()+8_000_000;
        int first=Math.floorMod(turn++,active.size());
        for(int i=0;i<active.size()&&System.nanoTime()<deadline;i++){
            var j=active.get((first+i)%active.size());var p=level.getServer().getPlayerList().getPlayer(j.owner);
            if(p==null||p.serverLevel()!=level||!p.isCreative()||!p.mayBuild()){
                j.paused=true;j.lastTickNanos=0;j.message="建造者离开或建造权限已改变";j.release(level);store.setDirty();continue;
            }
            advanceWithin(level,store,p,j,deadline);
        }
    }
    static void advanceWithin(ServerLevel level,GraphStorage store,ServerPlayer p,Job j,long deadline){
        long limit=Math.min(deadline,System.nanoTime()+j.speed.millis*1_000_000L);
        Progress prior;
        do{
            prior=j.progress();advance(level,store,p,j);
        }while(j.active()&&!j.paused&&!j.progress().equals(prior)&&System.nanoTime()<limit);
    }
    private static int requestBudget(ServerLevel level,Job job){
        return level.getServer().getAverageTickTime()>50?1:job.speed.requests;
    }
    static void advance(ServerLevel level,GraphStorage store,ServerPlayer p,Job j){
        if(j.freeRampEdit()&&j.applied==0&&j.phase==Phase.PLAN&&j.previewTicket!=null){
            if(!LatestPreviewWork.execute(j.previewTicket,()->advanceCurrent(level,store,p,j))){
                j.release(level);j.forgetPlanning();j.phase=Phase.CANCELLED;store.jobs.jobs.remove(j.id);store.setDirty();
            }
        }else advanceCurrent(level,store,p,j);
    }
    private static void advanceCurrent(ServerLevel level,GraphStorage store,ServerPlayer p,Job j){
        if(!TerrainJournal.advanceCheckpoint(level)||j.paused||!j.active())return;
        if(!p.getUUID().equals(j.owner)||p.serverLevel()!=level||!p.isCreative()||!p.mayBuild())throw new IllegalArgumentException("任务建造权限已改变");
        long start=System.nanoTime();var phase=j.phase;
        if(j.lastTickNanos!=0)j.elapsedMillis+=(start-j.lastTickNanos)/1_000_000;
        j.lastTickNanos=start;

        try{
            if(j.editRequest==null&&j.rampSurvey==null&&!j.historyRecorded&&(phase==Phase.PLAN||phase==Phase.BUILD))
                EditorServer.requireRampSection(j.sections,j.draftRequest);
            if(phase==Phase.PLAN){
                if(j.revision!=store.graph.revision()){
                    if(j.editRequest!=null||j.startPick!=null||j.endPick!=null)throw new IllegalStateException("所选路网已变化，请重新预览");
                    j.release(level);restart(j,store);
                }
                if(j.shadow==null&&(j.editRequest==null||j.stagedEdit())){
                    if(!j.stagedEdit())store.spatial.checkContacts(j.sections,j.startPick,j.endPick);
                    for(var choice:new LaneJunctions.Choice[]{j.startPick,j.endPick})
                        if(choice!=null&&store.graph.versionOf(choice.road())!=choice.revision())throw new IllegalArgumentException("吸附的道路已改变，请重新点选");
                    j.shadow=store.planningCopy();
                    if(j.inspectingTemplate()){
                        j.shadow.spatial.beginTemplatePreview();
                        j.shadow.inspectionGeometry=CycleUnderpass.PlanningGeometry.forInspection();
                    }
                    for(var step:j.steps)project(p,j,step);
                }
            }
            if(InterchangeConstruction.applies(j)){
                if(j.interchange==null)j.interchange=new InterchangeConstruction(level,store,j);
                if(!j.interchange.advance(level,store,p,j))return;
                j.transientRetries=0;
                j.applied=phase==Phase.BUILD?j.steps.size():0;
                j.phase=phase==Phase.BUILD?Phase.DONE:Phase.CANCELLED;
                recordCompletedHistory(store,j);
                store.jobs.completed(j);
                if(!j.retainedBlocks.isEmpty())j.message="已保留 "+j.retainedBlocks.size()+" 处外部修改";
                store.setDirty();
                TerrainJournal.queueCheckpoint(level,store);
                store.jobs.checkpointJob=j;
                j.release(level);
                return;
            }
            boolean resolveEdit=phase==Phase.PLAN&&!j.stagedEdit()&&j.editRequest!=null;
            if(j.needed==null){
                if(resolveEdit){
                    // Parsing an edit may itself read terrain or require the selected old road's
                    // chunks. Establish the load state before parsing, including after reviewAgain.
                    j.needed=new TreeSet<>();
                    for(var seed:j.sections){
                        var known=store.spatial.get(seed.edge().id());
                        if(known!=null)for(long key:known.chunks())if(BuildWorkload.intersectsBorder(level.getWorldBorder(),key))j.needed.add(key);
                    }
                    for(var item:j.editRequest.getList("Selected",Tag.TAG_COMPOUND)){
                        var arm=store.spatial.get(((CompoundTag)item).getUUID("Id"));
                        if(arm!=null)for(long key:arm.chunks())if(BuildWorkload.intersectsBorder(level.getWorldBorder(),key))j.needed.add(key);
                    }
                    if(j.editBase!=null)j.needed.addAll(chunks(level.getWorldBorder(),j.editBase.before(),j.editBase.after()));
                }else if(phase==Phase.PLAN&&j.rampSurvey!=null){
                    j.needed=new TreeSet<>();for(long key:j.rampSurvey.getLongArray("SurveyChunks"))j.needed.add(key);
                }else if(phase==Phase.PLAN&&j.stagedEdit()){
                    int i=j.steps.size();var piece=j.sections.get(i);boolean remove=i<j.removalCount;
                    j.editBase=new EditHistory.Change(UUID.randomUUID(),remove?List.of(piece):List.of(),remove?List.of():List.of(piece));
                    j.needed=j.inspectingTemplate()?new TreeSet<>(j.inspectionArea(level,piece)):
                            chunks(level.getWorldBorder(),j.editBase.before(),j.editBase.after());
                }else if(phase==Phase.PLAN){
                    int index=j.nextSectionIndex();var road=j.sections.get(index);var g=SpatialRoads.Geometry.of(road);var nearby=new HashSet<UUID>();
                    for(long key:g.chunks())nearby.addAll(j.shadow.spatial.in(key));
                    var options=EditorServer.rampOptions(j.draftRequest);
                    var neighbors=EditorServer.rampNeighborhood(j.shadow,nearby,index==0?j.startPick:null,index+1==j.sections.size()?j.endPick:null,options);
                    j.layout=RoadJunctions.connect(road,neighbors,index==0,index+1==j.sections.size(),j.startPick,j.endPick,j.singleSide,options,j.sections);
                    j.needed=chunks(level.getWorldBorder(),j.layout.before(),j.layout.after());
                }else{
                    var step=j.steps.get(phase==Phase.BUILD?j.applied:j.applied-1);
                    var cached=phase==Phase.BUILD?j.terrainSnapshots.get(step.id()):null;
                    j.needed=cached!=null&&cached.graphRevision()==store.graph.revision()
                            ?preparedChunks(level.getWorldBorder(),store,step,cached.geometry())
                            :chunks(level.getWorldBorder(),step.before(),step.after());
                    if(cached!=null&&cached.graphRevision()==store.graph.revision())for(long key:cached.chunks().keySet())
                        if(BuildWorkload.intersectsBorder(level.getWorldBorder(),key))j.needed.add(key);
                }
            }
            j.adoptInspectedChunks(level);
            int requestBudget=j.inspectingTemplate()?16:requestBudget(level,j);
            for(long key:j.needed){
                if(j.held.contains(key))continue;
                var pos=new ChunkPos(key);
                level.getChunkSource().addRegionTicket(TICKET,pos,0,j.id);j.held.add(key);
                if(level.getChunkSource().getChunkNow(pos.x,pos.z)==null&&--requestBudget==0)break;
            }
            // A held ticket is a request, not a loaded FULL chunk. Report actual
            // readiness and keep yielding until every required chunk is available.
            j.readyChunks=0;
            for(long key:j.needed)if(level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key))!=null)j.readyChunks++;
            // Use only capacity left after issuing the real current section's requests.
            if(j.held.size()==j.needed.size())j.requestInspectedChunks(level,store,j.cursor()+1,requestBudget);
            if(j.held.size()!=j.needed.size()||j.readyChunks!=j.needed.size())return;
            j.visited.addAll(j.needed);
            if(resolveEdit&&j.editBase==null){
                j.editBase=EditorServer.changes(p,store,j.editRequest);
                if(!EditorServer.surveysTurn(j.editRequest))j.editBase=editWorkSections(j.editBase,j.editSectionLength,store.graph);
                if(j.needed.addAll(chunks(level.getWorldBorder(),j.editBase.before(),j.editBase.after())))return;
            }
            if(phase==Phase.PLAN&&j.rampSurvey!=null){
                var input=j.rampSurvey.copy();var source=GraphStorage.readSegment(input.getCompound("RampDraft"));
                var fitted=EditorServer.rampRoute(p,store,source,input);
                if(input.contains("RampDraft")){
                    // A different feasible turning radius can expose additional chunks on the next survey.
                    for(long key:input.getLongArray("SurveyChunks"))j.needed.add(key);
                    j.rampSurvey=input.copy();
                    j.rampSurvey.putLongArray("SurveyChunks",j.needed.stream().mapToLong(Long::longValue).toArray());
                    store.setDirty();return;
                }
                if(j.draftRequest!=null){
                    EditorServer.normalizeRampSectionRequest(j.draftRequest);
                    EditorServer.rampSection(j.draftRequest,fitted.get(0).edge().profile());
                    j.startPick=EditorServer.routePick(store,j.draftRequest,"StartPick");j.endPick=EditorServer.routePick(store,j.draftRequest,"EndPick");
                }
                store.spatial.checkContacts(fitted,j.startPick,j.endPick);
                var route=sections(store.spatial,store.spatial.continueMarkings(fitted));j.sections.clear();j.sections.addAll(route);j.planOrder=null;
                if(j.draftRequest!=null&&input.contains("RampGeneratedVia"))j.draftRequest.put("RampGeneratedVia",input.get("RampGeneratedVia").copy());
                j.rampSurvey=null;j.release(level);store.setDirty();return;
            }
            if(phase==Phase.PLAN){
                var view=j.shadow!=null?j.shadow:store;
                if(j.terrainPlan==null){
                    if(j.validation==null){
                        var base=EditorServer.planStructures(level,view,j.editRequest==null?new EditHistory.Change(UUID.randomUUID(),j.layout.before(),j.layout.after()):j.editBase,j.clearance(),pos->{
                            var prior=j.projected.get(pos);return prior==null?com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos):prior.block();
                        },j.stagedEdit()?j.sections.subList(j.removalCount,j.sections.size()):j.editRequest==null?j.sections:j.editBase.after(),
                                j.stagedEdit()?j.sections.subList(Math.min(j.steps.size(),j.removalCount),j.removalCount):List.of());
                        j.validation=new EditorServer.ChangeValidation(p,view,base,j.inspectionReport==null?null:
                                (object,violation,label)->j.inspectionReport.problem(object,violation,label));
                        return;
                    }
                    if(!j.validation.advance())return;
                    j.terrainPlan=new TerrainEdits.Preparation(p,view,j.validation.change,j.validation.result(),pos->{
                        var value=j.projected.get(pos);return value==null?TerrainEdits.State.at(level,pos):value;
                    },j.editRequest==null?j.sections:j.stagedEdit()?j.sections.subList(j.removalCount,j.sections.size()):List.of());
                }
                if(j.inspectionReport!=null)j.inspectedGeometry=j.terrainPlan.change;
                if(!j.terrainPlan.advance())return;
                var full=j.terrainPlan.result();
                BakedRoadDecks.Prepared baked=null;
                var snapshot=new HashMap<>(j.terrainPlan.terrainSnapshot);
                if(j.freeRampEdit()){
                    if(!ContinuousCollision.current(level,snapshot))throw new BakedRoadDecks.Stale();
                    if(j.bakedPlan==null)j.bakedPlan=new BakedRoadDecks.Preparation(p,view,full,
                            full.before().stream().map(road->view.spatial.get(road.edge().id())).toList(),j.terrainPlan.geometry);
                    if(!j.bakedPlan.advance())return;
                    baked=j.bakedPlan.result();baked.terrainSnapshot().forEach(snapshot::putIfAbsent);
                    if(!ContinuousCollision.current(level,snapshot))throw new BakedRoadDecks.Stale();
                }
                if(j.terrainPlan.geometry.size()==1)store.workload.planned(j.terrainPlan.geometry.get(0),j.sectionNanos+System.nanoTime()-start);
                j.terrainSnapshots.put(full.id(),new PlannedTerrain(j.terrainPlan.graphRevision,snapshot,j.terrainPlan.geometry,baked));
                if(j.stagedEdit()&&j.editRequest!=null&&"interchange".equals(j.editRequest.getString("Op"))
                        &&j.steps.size()+1==j.sections.size()){
                    full=InterchangeFoundations.finish(p,store,j,full);
                }
                j.inspectedGeometry=null;
                if(j.shadow!=null)project(p,j,full);
                j.retainSurvey(level);
                j.finishSection();j.steps.add(full);j.changes=null;j.transientRetries=0;
                if(j.steps.size()==j.sections.size()){
                    j.phase=j.buildWhenClear&&j.deltas().stream().noneMatch(TerrainEdits::needsReview)?Phase.BUILD:Phase.REVIEW;
                    j.forgetPlanning();
                }
            }else{
                boolean forward=phase==Phase.BUILD;
                var step=forward?j.steps.get(j.applied):j.steps.get(j.applied-1).reverse();
                boolean removing=!forward&&step.after().isEmpty()&&step.next().entries().isEmpty();
                List<SpatialRoads.Geometry> geometry;BakedRoadDecks.Prepared baked=null;boolean reused=false;
                if(j.terrainPlan!=null&&j.terrainPlan.graphRevision!=store.graph.revision()||j.validation!=null&&j.validation.revision!=store.graph.revision()){
                    if(j.bakedPlan!=null){j.bakedWorkNanos+=j.bakedPlan.workNanos();j.bakedPlan.close();j.bakedPlan=null;}
                    j.terrainPlan=null;j.validation=null;j.preparedGeometryReuse=false;
                }
                if(j.terrainPlan==null){
                    var snapshot=forward?j.terrainSnapshots.get(step.id()):null;
                    // Only the identical graph and terrain may reuse their complete exact
                    // validation. Applying still verifies ownership, all deltas and supports.
                    boolean reuse=snapshot!=null&&snapshot.graphRevision()==store.graph.revision()
                            &&ContinuousCollision.current(level,snapshot.chunks());
                    if(reuse){
                        reused=true;baked=snapshot.baked();
                        geometry=snapshot.geometry();
                        for(var g:geometry)EditorServer.checkArea(p,g);
                    }else{
                        if(snapshot!=null&&snapshot.graphRevision()==store.graph.revision()){
                            // Earlier sections can change terrain in a shared chunk.
                            // The exact road topology is still the inspected one:
                            // reuse only its geometry, and resurvey all world state below.
                            geometry=snapshot.geometry();
                            for(var g:geometry)EditorServer.checkArea(p,g);
                            j.preparedGeometryReuse=true;
                        }else{
                            if(j.validation==null)j.validation=new EditorServer.ChangeValidation(p,store,step,null);
                            if(!j.validation.advance())return;
                            geometry=j.validation.result();
                        }
                        if(removing)step=TerrainEdits.removalReplay(p,store,step);
                        else{
                            if(forward)ExcavationSurvey.verify(level,store,step);
                            j.terrainPlan=new TerrainEdits.Preparation(p,store,step,geometry,pos->TerrainEdits.State.at(level,pos),
                                    !forward?List.of():j.editRequest==null?j.sections:j.stagedEdit()?j.sections.subList(j.removalCount,j.sections.size()):List.of());
                        }
                    }
                }else geometry=j.terrainPlan.geometry;
                if(j.terrainPlan!=null){
                    if(!j.terrainPlan.advance())return;
                    if(!ContinuousCollision.current(level,j.terrainPlan.terrainSnapshot)){
                        // An unrelated change in a watched chunk can invalidate an undo
                        // survey. Nothing has been written: rebuild both preparations and
                        // compare their exact receipts with this same history step again.
                        throw new BakedRoadDecks.Stale();
                    }
                    var observed=j.terrainPlan.result();
                    if(!observed.previous().equals(step.previous())||!observed.next().equals(step.next())||!observed.shared().equals(step.shared()))
                        throw new IllegalStateException("方块或所有权在预览后变化；可重试，或撤销已完成区段");
                }
                if(j.freeRampEdit()&&baked==null){
                    if(j.bakedPlan==null)j.bakedPlan=new BakedRoadDecks.Preparation(p,store,step,
                            step.before().stream().map(road->store.spatial.get(road.edge().id())).toList(),geometry);
                    if(!j.bakedPlan.advance())return;
                    baked=j.bakedPlan.result();
                }
                boolean interchange=forward&&(j.inspectedInterchange||step.after().stream().anyMatch(road->road.edge().interchange()!=null));
                if(forward&&j.applied==0)j.requireCreationAllowed(store.graph);
                EditorServer.applyChange(p,store,store.graph.revision(),step,geometry,baked,interchange);
                if(reused||j.preparedGeometryReuse)j.validationReuses++;
                if(reused&&baked!=null&&j.bakedPlan==null)j.bakedReuses++;
                j.terrainSnapshots.remove(step.id());
                j.applied+=forward?1:-1;j.writes+=step.deltas().size();j.transientRetries=0;
                j.retainedBlocks.addAll(step.retained());
                if(j.applied==j.steps.size()){
                    j.phase=Phase.DONE;
                    recordCompletedHistory(store,j);
                }
                if(j.applied==0)j.phase=Phase.CANCELLED;
                store.jobs.completed(j);
                if(j.finished()&&!j.retainedBlocks.isEmpty())j.message="已保留 "+j.retainedBlocks.size()+" 处外部修改";
                store.setDirty();
                // Construction already waits for advanceCheckpoint before its next
                // mutation. Keep the recovery journal while chunk writes finish; never
                // join disk work on the tick which accepted the user's ramp.
                TerrainJournal.queueCheckpoint(level,interchange?store:null);
                store.jobs.checkpointJob=j.inspectedInterchange&&j.phase==Phase.BUILD?j:null;
            }
            if(phase==Phase.PLAN&&j.phase==Phase.REVIEW&&!j.surveyed.isEmpty()){
                j.clearNextTickets(level);j.releaseCurrent(level);
            }else if(j.inspectingTemplate()||j.inspectedInterchange&&j.phase==Phase.BUILD)j.releaseCurrent(level);
            else j.release(level);
            store.setDirty();
        }catch(BuildWorkload.NeedsChunks missing){
            if(j.needed!=null&&BuildWorkload.intersectsBorder(level.getWorldBorder(),missing.chunk)){
                j.needed.add(missing.chunk);
                if(j.interchange!=null)j.interchange.missing();
            }else{
                j.paused=true;j.message="地形采样越过世界边界";j.release(level);store.setDirty();
            }
        }catch(BakedRoadDecks.Stale changed){
            // Prepared values have not written anything yet. Preserve the phase,
            // original steps and applied cursor while release discards all surveys.
            // A delayed preview reply must never masquerade as a new review phase.
            if(phase==Phase.BUILD&&j.applied<j.steps.size())j.terrainSnapshots.remove(j.steps.get(j.applied).id());
            j.release(level);j.message="";
            if(++j.transientRetries>=5){j.paused=true;j.message="地形连续变化，已暂停本步骤；可重试或撤销已完成区段";}
            store.setDirty();
        }catch(Footprint.BudgetExceeded|TerrainEdits.BudgetExceeded oversized){
            if(phase==Phase.PLAN){
                int index=j.nextSectionIndex();var road=j.sections.get(index);double length=road.ribbon().length();
                if(j.stagedEdit()){
                    if(index>=j.removalCount&&length>.5&&j.sections.size()<8192){
                        var smaller=RoadJunctions.workSections(road,length/2,true);
                        if(smaller.size()>1&&j.sections.size()+smaller.size()-1<=8192){j.replaceSection(index,smaller);j.reserved=null;}
                        else{j.paused=true;j.message=oversized.getMessage();}
                    }else{j.paused=true;j.message=oversized.getMessage();}
                }else if(j.editRequest!=null&&(j.editSectionLength==0||j.editSectionLength>1)){
                    j.editSectionLength=j.editSectionLength==0?32:j.editSectionLength/2;
                }else if(j.editRequest==null&&length>.5&&j.sections.size()<8192){
                    var smaller=splitSection(j.shadow==null?store.spatial:j.shadow.spatial,road,length/2);
                    if(smaller.size()>1){j.replaceSection(index,smaller);}
                    else{j.paused=true;j.message=oversized.getMessage();}
                }else{j.paused=true;j.message=oversized.getMessage();}
            }else{j.paused=true;j.message=oversized.getMessage();}
            j.release(level);store.setDirty();
        }catch(IllegalArgumentException|IllegalStateException error){
            if(error instanceof RoadEnvelope.Conflict conflict)j.issue=conflict.at;
            j.paused=true;j.message=Objects.toString(error.getMessage(),"施工中断");j.release(level);store.setDirty();
        }finally{
            long nanos=System.nanoTime()-start;j.nanos[phase.ordinal()]+=nanos;
            if(phase==Phase.PLAN&&j.needed!=null)j.sectionNanos+=nanos;
            if(!j.active()||j.paused){j.elapsedMillis+=nanos/1_000_000;j.lastTickNanos=0;}
        }
    }
    static Set<Long> preparedChunks(net.minecraft.world.level.border.WorldBorder border,GraphStorage store,
            EditHistory.Change change,List<SpatialRoads.Geometry> after){
        var keys=new TreeSet<Long>();var pos=new BlockPos.MutableBlockPos();
        var geometry=new ArrayList<>(after);
        for(var road:change.before()){
            var known=store.spatial.get(road.edge().id());geometry.add(known==null?SpatialRoads.Geometry.of(road):known);
        }
        for(var g:geometry){
            for(var cell:g.cells())if(!border.isWithinBounds(pos.set(cell.x(),0,cell.z())))
                throw new IllegalArgumentException("道路占用范围超出世界边界");
            for(long key:g.chunks())if(BuildWorkload.intersectsBorder(border,key))keys.add(key);
        }
        return keys;
    }
    static Set<Long> chunks(net.minecraft.world.level.border.WorldBorder border,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
        var keys=new TreeSet<Long>();
        var pos=new BlockPos.MutableBlockPos();
        for(var roads:List.of(before,after))for(var road:roads){
            var geometry=SpatialRoads.Geometry.of(road);
            for(var cell:geometry.cells())if(!border.isWithinBounds(pos.set(cell.x(),0,cell.z())))
                throw new IllegalArgumentException("道路占用范围超出世界边界");
            for(long key:geometry.chunks())if(BuildWorkload.intersectsBorder(border,key))keys.add(key);
        }
        return keys;
    }
    private static void project(ServerPlayer p,Job j,EditHistory.Change step){
        var s=j.shadow;s.graph.replace(s.graph.revision(),step.before(),step.after(),j.owner,EditorServer.administrator(p));
        var removed=step.before().stream().map(r->r.edge().id()).toList();
        var prepared=j.terrainSnapshots.get(step.id());
        // The completed exact validation already owns these immutable meshes.
        // Publish one final topology, just as the real commit does; deriving
        // every intermediate removal/addition repeats each neighbouring mouth.
        if(prepared!=null)s.spatial.replaceGeometry(removed,prepared.geometry());
        else s.spatial.applyAll(removed,step.after());
        for(var r:step.before())s.terrain.remove(r.edge().id());
        s.terrain.putAll(step.next().entries());
        for(var d:step.deltas())j.projected.put(d.pos(),d.after());
    }
    static void recordCompletedHistory(GraphStorage store,Job job){
        if(job.phase!=Phase.DONE||job.applied!=job.steps.size()||job.steps.isEmpty()||job.historyRecorded)return;
        // One drawn road can span many streamed construction sections. Keep every
        // section in the job and expose exactly one undo transaction for that draw.
        job.buildWhenReady(true);
        store.history.record(job.owner,new EditHistory.Change(job.id,List.of(),List.of()),job.historyOrder);
        job.historyRecorded=true;
    }
    ListTag save(){
        var list=new ListTag();for(var j:jobs.values()){
            var t=new CompoundTag();t.putUUID("Id",j.id);t.putUUID("Owner",j.owner);t.putString("Phase",j.phase.name());t.putBoolean("Paused",j.paused);
            t.putString("QueueReason",j.queueReason);t.putString("Message",j.message);t.putString("Speed",j.speed.name());t.putInt("Applied",j.applied);t.putLong("Revision",j.revision);
            t.putLong("Elapsed",j.elapsedMillis);t.putLong("Writes",j.writes);t.putInt("TransientRetries",j.transientRetries);
            if(!j.retainedBlocks.isEmpty())t.putLongArray("RetainedBlocks",j.retainedBlocks.stream().mapToLong(BlockPos::asLong).toArray());
            t.putLongArray("Timing",j.nanos);t.putLongArray("Visited",j.visited.stream().mapToLong(Long::longValue).toArray());
            if(j.rampSurvey!=null)t.put("RampSurvey",j.rampSurvey.copy());
            t.putBoolean("BuildWhenClear",j.buildWhenClear);if(j.stagedEdit())t.putInt("RemovalCount",j.removalCount);
            t.putBoolean("HistoryRecorded",j.historyRecorded);t.putLong("HistoryOrder",j.historyOrder);if(j.finished())t.putLong("FinishedAt",j.finishedAt);
            if(j.draftRequest!=null)t.put("DraftRequest",j.draftRequest.copy());
            if(j.singleSide)t.putBoolean("OneSideContact",true);
            if(j.editRequest!=null){t.put("EditRequest",j.editRequest.copy());t.putDouble("EditSectionLength",j.editSectionLength);}
            if(j.draft!=null)t.putUUID("DraftId",j.draft);
            if(j.startPick!=null)t.put("StartPick",GraphStorage.choice(j.startPick));if(j.endPick!=null)t.put("EndPick",GraphStorage.choice(j.endPick));
            if(j.planOrder!=null)t.put("PlanOrder",j.planOrderTag());
            var sections=new ListTag();for(var r:j.sections)sections.add(GraphStorage.writeSegment(r));t.put("Sections",sections);t.put("Steps",EditHistory.saveSteps(j.steps));list.add(t);
        }return list;
    }
    boolean read(ListTag list){
        // Select completed jobs before expanding heavy terrain snapshots from older saves.
        var archived=new ArrayList<Integer>();
        for(int i=0;i<list.size();i++){
            String phase=list.getCompound(i).getString("Phase");
            if(phase.equals("DONE")||phase.equals("CANCELLED"))archived.add(i);
        }
        archived.sort(Comparator.comparingLong(i->finishedAt(list.getCompound(i),i-list.size())));
        var expired=new HashSet<>(archived.subList(0,Math.max(0,archived.size()-HistoryRetention.LIMIT)));
        for(int i=0;i<list.size();i++){
            if(expired.contains(i))continue;
            var t=list.getCompound(i);var sections=t.getList("Sections",Tag.TAG_COMPOUND).stream().map(v->GraphStorage.readSegment((CompoundTag)v)).toList();
            var j=new Job(t.getUUID("Id"),t.getUUID("Owner"),sections,t.getLong("Revision"));j.buildWhenClear=t.getBoolean("BuildWhenClear");j.phase=Phase.valueOf(t.getString("Phase"));j.speed=Speed.valueOf(t.getString("Speed"));
            if(t.contains("RampSurvey"))j.rampSurvey=t.getCompound("RampSurvey").copy();
            if(t.contains("RemovalCount"))j.removalCount=t.getInt("RemovalCount");
            j.historyRecorded=t.getBoolean("HistoryRecorded");
            j.historyOrder=t.getLong("HistoryOrder");HistoryRetention.observe(j.historyOrder);
            j.finishedAt=finishedAt(t,i-list.size());HistoryRetention.observe(j.finishedAt);
            if(t.contains("EditRequest")){j.editRequest=t.getCompound("EditRequest").copy();j.editSectionLength=t.getDouble("EditSectionLength");}
            if(t.hasUUID("DraftId"))j.draft=t.getUUID("DraftId");
            if(t.contains("DraftRequest"))j.draftRequest=t.getCompound("DraftRequest").copy();
            j.singleSide=t.getBoolean("OneSideContact");
            j.startPick=GraphStorage.choice(t,"StartPick");j.endPick=GraphStorage.choice(t,"EndPick");
            j.queueReason=t.getString("QueueReason");j.paused=t.getBoolean("Paused");j.message=t.getString("Message");j.applied=t.getInt("Applied");j.elapsedMillis=t.getLong("Elapsed");j.writes=t.getLong("Writes");j.transientRetries=t.getInt("TransientRetries");
            for(long at:t.getLongArray("RetainedBlocks"))j.retainedBlocks.add(BlockPos.of(at));
            for(long c:t.getLongArray("Visited"))j.visited.add(c);var times=t.getLongArray("Timing");System.arraycopy(times,0,j.nanos,0,Math.min(times.length,j.nanos.length));
            EditHistory.readSteps(t.getList("Steps",Tag.TAG_COMPOUND),j.steps);if(t.contains("PlanOrder"))j.readPlanOrder(t.getList("PlanOrder",Tag.TAG_COMPOUND));jobs.put(j.id,j);
        }
        return !expired.isEmpty();
    }
    private static long finishedAt(CompoundTag job,long legacyOrder){
        return job.contains("FinishedAt")?job.getLong("FinishedAt"):legacyOrder;
    }
}
