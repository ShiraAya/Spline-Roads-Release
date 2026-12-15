package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Real saved survey inputs and installed ramp-to-ramp sockets for the fix16 reports. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class Fix16RampWorldTests {
    private enum Case { DELETE_SAVED_SURVEY, SLOPED_RAMP_HOST }
    @GameTest(template="flat_plot",batch="fix16_control_delete_survey",timeoutTicks=1800)
    public static void deletedControlCannotReturnThroughSavedBackgroundSurvey(GameTestHelper h)throws Exception{exercise(h,Case.DELETE_SAVED_SURVEY);}
    @GameTest(template="flat_plot",batch="fix16_ramp_host",timeoutTicks=2400)
    public static void rampBranchesFromSlopedRampBuildWalkAndUndo(GameTestHelper h)throws Exception{exercise(h,Case.SLOPED_RAMP_HOST);}

    private static void exercise(GameTestHelper h,Case scenario)throws Exception{
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var origin=h.absolutePos(BlockPos.ZERO).offset(86000+scenario.ordinal()*3000,0,54000);
        var base=new Point3(origin.getX()+.5,level.getMinBuildHeight()+4.25,origin.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SR16Ramp"+scenario.ordinal()));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y(),base.z());
        var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
        @SuppressWarnings("unchecked") var players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());
        var previous=players.put(player.getUUID(),player);
        Runnable release=()->{if(previous==null)players.remove(player.getUUID());else players.put(player.getUUID(),previous);};
        var state=new Exercise(h,level,player,GraphStorage.in(level),base,scenario,release);
        try{state.prepare();}catch(RuntimeException|Error failure){failure.printStackTrace();release.run();throw failure;}
        h.onEachTick(()->{
            if(state.finished)return;
            try{state.tick();}catch(RuntimeException|Error failure){
                System.err.println("FIX16_RAMP_WORLD failed case="+scenario+" stage="+state.stage+" job="+(state.job==null?"none":state.job.phase));
                failure.printStackTrace();state.finished=true;release.run();throw failure;
            }
        });
    }
    private static CrossSection preset(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),owner,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long chunk:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
            level.getChunk(ChunkPos.getX(chunk)+dx,ChunkPos.getZ(chunk)+dz);
    }
    private static LaneTapers.Lane outerLane(RoadGraph.Segment road){
        var lanes=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).toList();return lanes.get(lanes.size()-1);
    }
    private static Point3 lanePoint(RoadGraph.Segment road,double fraction){
        var lane=outerLane(road);return road.ribbon().station(road.ribbon().length()*fraction).at(lane.center()).add(new Point3(0,lane.height(),0));
    }
    private static CompoundTag command(UUID id,String operation){var t=new CompoundTag();t.putUUID("JobId",id);t.putString("Op",operation);return t;}
    private static ListTag pointsTag(List<Point3> points){var tag=new ListTag();for(var p:points)tag.add(GraphStorage.point(p));return tag;}
    private static ListTag curvesTag(List<RoadCurve> curves){
        var tag=new ListTag();for(var curve:curves){var t=new CompoundTag();t.put("Start",GraphStorage.point(curve.start()));
            t.put("Out",GraphStorage.point(curve.out()));t.put("In",GraphStorage.point(curve.in()));t.put("End",GraphStorage.point(curve.end()));tag.add(t);}return tag;
    }
    private static final class Exercise {
        final GameTestHelper h;final ServerLevel level;final ServerPlayer player;final GraphStorage store;final Point3 base;
        final Case scenario;final Runnable release;final Map<BlockPos,TerrainEdits.State> rawBefore=new HashMap<>();
        EditHistory.Change hostInstall;Map<UUID,RoadGraph.Segment> original;Map<UUID,List<TerrainEdits.Delta>> terrainBefore;
        ConstructionJobs.Job job;List<RoadGraph.Segment> route=List.of();List<Point3> remaining=List.of();CompoundTag request;
        Point3 deleted,freeMiddle;int stage,walkSteps;boolean finished,savedSurveyChecked;
        Exercise(GameTestHelper h,ServerLevel level,ServerPlayer player,GraphStorage store,Point3 base,Case scenario,Runnable release){
            this.h=h;this.level=level;this.player=player;this.store=store;this.base=base;this.scenario=scenario;this.release=release;
        }
        Map<UUID,RoadGraph.Segment> owned(){
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())if(edge.owner().equals(player.getUUID()))result.put(edge.id(),store.graph.segment(edge.id()));return result;
        }
        void prepare(){
            boolean deletion=scenario==Case.DELETE_SAVED_SURVEY;var hostProfile=preset(deletion?"o6_rail":"r2_shoulder");double rise=deletion?0:6.4;
            var first=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(-336,0,0)),base.add(new Point3(-16,rise,0)),hostProfile),64,true);
            var last=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(0,rise,16)),base.add(new Point3(0,rise,336)),hostProfile),64,true);
            var hosts=new ArrayList<>(first);hosts.addAll(last);load(level,hosts);
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),hosts);var geometry=EditorServer.validateChange(player,store,change);
            hostInstall=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),hostInstall,geometry);EditorServer.checkpoint(player,hostInstall);
            original=owned();terrainBefore=new HashMap<>(store.terrain);
            var from=store.graph.segment(first.get(deletion?1:2).edge().id());var to=store.graph.segment(last.get(deletion?3:2).edge().id());
            // A restricted request deliberately advertises a wide shoulder section.
            // The real server must normalize it before queueing and saving the survey.
            var draft=road(player.getUUID(),lanePoint(from,.45),lanePoint(to,.55),preset(deletion?"r2_shoulder":"r1"));
            request=GraphStorage.writeSegment(draft);request.putUUID("DraftId",UUID.randomUUID());request.putBoolean("ManualQueue",true);
            request.putString("RampExit",deletion?"KEEP_LANE":"DIRECT");request.putString("RampEntry","DIRECT");request.putString("RampConnection","DIRECTIONAL");
            request.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(from.edge().id(),outerLane(from).id(),0,store.graph.versionOf(from.edge().id()),from.edge().alignment())));
            request.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(to.edge().id(),outerLane(to).id(),0,store.graph.versionOf(to.edge().id()),to.edge().alignment())));
            route=EditorServer.rampRoute(player,store,draft,request);
            UUID oldJob=null;
            if(deletion){
                h.assertTrue(GraphStorage.readProfile(request).equals(RampOptions.standardSection()),"限制模式未把双车道应急带请求归一为标准单车道");
                h.assertTrue(route.stream().allMatch(part->part.edge().profile().equals(RampOptions.standardSection())),"限制模式生成了自定义断面");
                draft=new RoadGraph.Segment(draft.start(),draft.end(),draft.edge().withProfile(RampOptions.standardSection()));
                h.assertTrue(request.contains("RampDraft"),"删除测试没有触发真实未载入区块勘测");
                var shape=route.stream().map(RoadGraph.Segment::curve).toList();var controls=new RampControlEditor(shape,List.of());var path=CircularRoute.ribbon(shape);
                for(double fraction:new double[]{.2,.35,.5,.65,.8})controls.add(path.station(path.length()*fraction).center());
                deleted=controls.points().get(2).add(new Point3(0,10,0));controls.move(2,deleted);
                request.put("Via",pointsTag(controls.points()));request.put("RampPlanCurves",curvesTag(controls.curves()));
                route=EditorServer.rampRoute(player,store,draft,request);
                h.assertTrue(route.stream().anyMatch(r->r.start().position().distance(deleted)<1e-7||r.end().position().distance(deleted)<1e-7),"删除前未产生实际10米抬升控制点");
                var staleReply=new CompoundTag();EditorServer.prepareRoute(player,store,route,request,staleReply);
                h.assertTrue(staleReply.getBoolean("Queued"),"删除前预览没有进入实际后台路径");oldJob=staleReply.getUUID("JobId");
                store.jobs.command(player,store,command(oldJob,"pause"),new CompoundTag());
                controls=new RampControlEditor(route.stream().map(RoadGraph.Segment::curve).toList(),controls.points());controls.remove(2);remaining=controls.points();
                h.assertTrue(remaining.size()==4,"删除中间点没有保留其余四个显式点");
                boolean invalidated=false;try{controls.curves();}catch(IllegalStateException expected){invalidated=true;}
                h.assertTrue(invalidated,"删除后旧隐形曲线仍可复用");
                request.put("Via",pointsTag(remaining));request.remove("RampPlanCurves");
                route=EditorServer.rampRoute(player,store,draft,request);assertDeletedShape(route,"删除后服务端重算");
                h.assertTrue(request.contains("RampDraft"),"删除后新路线没有保留待勘测状态");
            }else{
                h.assertTrue(from.edge().profile().roadClass()==CrossSection.RoadClass.RAMP&&to.edge().profile().roadClass()==CrossSection.RoadClass.RAMP,"接点不是实际匝道宿主");
                h.assertTrue(from.end().position().y()>from.start().position().y()+1,"汇出宿主没有纵坡");
                for(int attempt=0;attempt<8&&request.contains("RampDraft");attempt++){
                    for(long chunk:request.getLongArray("SurveyChunks"))level.getChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));
                    route=EditorServer.rampRoute(player,store,draft,request);
                }
                h.assertTrue(!request.contains("RampDraft"),"匝道接匝道勘测没有完成");load(level,route);
            }
            var path=CircularRoute.ribbon(route.stream().map(RoadGraph.Segment::curve).toList());freeMiddle=path.station(path.length()*.5).center();
            var reply=new CompoundTag();EditorServer.prepareRoute(player,store,route,request,reply);h.assertTrue(reply.getBoolean("Queued"),"新路线未进入后台准备路径");
            job=store.jobs.command(player,store,command(reply.getUUID("JobId"),"pause"),new CompoundTag());
            if(deletion){
                h.assertTrue(!job.id.equals(oldJob),"删除后仍复用含旧控制点的后台任务");var obsolete=oldJob;
                h.assertTrue(store.jobs.save().stream().noneMatch(t->((CompoundTag)t).getUUID("Id").equals(obsolete)),"旧控制点的后台任务仍能回写");
                assertRemaining(job.rampSurvey,"待勘测输入");h.assertTrue(job.held.isEmpty(),"保存前任务已经持有区块票据");
                var saved=new ListTag();for(var row:store.jobs.save())if(((CompoundTag)row).getUUID("Id").equals(job.id))saved.add(row.copy());
                h.assertTrue(saved.size()==1,"保存的删除后任务数量错误");assertRemaining(saved.getCompound(0).getCompound("RampSurvey"),"保存输入");
                var previous=job;store.jobs.read(saved);job=store.jobs.command(player,store,command(previous.id,"pause"),new CompoundTag());
                h.assertTrue(job!=previous,"后台任务未从真实NBT恢复");assertRemaining(job.rampSurvey,"恢复输入");
                var reused=new CompoundTag();h.assertTrue(store.jobs.reuseDraft(player,store,request,reused)&&reused.getUUID("JobId").equals(job.id),"同一删除后请求无法复用恢复任务");
            }
            job.paused=false;job.buildWhenClear=false;job.speed=ConstructionJobs.Speed.FAST;
        }
        void assertRemaining(CompoundTag input,String phase){
            h.assertTrue(input!=null&&input.getList("Via",Tag.TAG_COMPOUND).size()==4,phase+"没有保留四个显式点");
            h.assertTrue(!input.contains("RampPlanCurves"),phase+"保存了已删除控制点的隐形曲线");
            var source=input.contains("RampDraft")?input.getCompound("RampDraft"):input;
            h.assertTrue(GraphStorage.readProfile(source).equals(RampOptions.standardSection()),phase+"恢复了受限模式的双车道或应急带");
            for(int i=0;i<remaining.size();i++)h.assertTrue(GraphStorage.point(input.getList("Via",Tag.TAG_COMPOUND).getCompound(i)).distance(remaining.get(i))<1e-8,phase+"改变了保留点XYZ");
        }
        void assertDeletedShape(List<RoadGraph.Segment> roads,String phase){
            for(var point:remaining)h.assertTrue(roads.stream().anyMatch(r->r.start().position().distance(point)<1e-7||r.end().position().distance(point)<1e-7),phase+"遗漏保留点");
            for(var road:roads)for(var point:List.of(road.start().position(),road.edge().out(),road.edge().in(),road.end().position()))
                h.assertTrue(Math.abs(point.y()-base.y())<1e-6,phase+"保留了被删除的10米拱起: "+point);
        }
        void tick(){
            if(job.needed!=null)for(long chunk:job.needed)level.getChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            h.assertTrue(!job.paused,"fix16后台任务失败 "+scenario+" / "+job.phase+": "+job.message);
            if(scenario==Case.DELETE_SAVED_SURVEY&&!savedSurveyChecked){
                h.assertTrue(owned().equals(original),"删除后预览提前改变了宿主道路");if(job.rampSurvey!=null)return;
                assertRemaining(job.draftRequest,"完成勘测后请求");assertDeletedShape(job.sections,"保存恢复后生成结果");
                var reply=new CompoundTag();ConstructionJobs.describe(job,reply,false,0);h.assertTrue(!reply.getList("RampCurves",Tag.TAG_COMPOUND).isEmpty(),"后台预览未回传新曲线");
                savedSurveyChecked=true;route=List.copyOf(job.sections);
            }
            if(stage==0){
                h.assertTrue(owned().equals(original),"匝道接匝道预览提前改变宿主");if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                var change=job.previewChange();load(level,change.before());load(level,change.after());
                var after=EditorServer.validateChange(player,store,change);var before=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();
                for(var d:BakedRoadDecks.plan(player,store,change,before,after))rawBefore.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));
                for(var d:job.deltas())rawBefore.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));
                store.jobs.command(player,store,command(job.id,"build"),new CompoundTag());stage=1;
            }else if(stage==1&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(job.applied==job.steps.size()&&job.steps.size()>1,"匝道接匝道没有实际安装施工分段");walk();checkInstalledSectionEdit();
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(job.id),"匝道接匝道未形成单次撤销");
                store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=2;
            }else if(stage==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(owned().equals(original)&&store.terrain.equals(terrainBefore),"撤销未恢复原匝道宿主或地形所有权");
                for(var entry:rawBefore.entrySet())h.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"撤销遗留实际方块: "+entry.getKey());
                var p=freeMiddle;h.assertTrue(store.spatial.collisionShapes(level,new AABB(p.x()-.15,p.y()-.1,p.z()-.15,p.x()+.15,p.y()+.1,p.z()+.15)).isEmpty(),"撤销后新匝道仍有碰撞");finish();
            }
        }
        void checkInstalledSectionEdit(){
            var alignment=route.get(0).edge().alignment();var installed=owned().values().stream().filter(r->r.edge().alignment().equals(alignment)).findFirst().orElseThrow();
            var options=EditorServer.rampOptions(request);
            for(var part:owned().values())if(part.edge().alignment().equals(alignment))
                h.assertTrue(options.equals(part.edge().rampOptions()),"实际安装的施工分段丢失匝道连接方式");
            var restored=GraphStorage.readSegment(GraphStorage.writeSegment(installed));
            h.assertTrue(options.equals(restored.edge().rampOptions()),"安装匝道保存恢复后丢失断面限制");
            var edit=new CompoundTag();edit.putString("Op","profile");GraphStorage.writeProfile(edit,preset("r2_shoulder"));
            var selected=new ListTag();var row=new CompoundTag();row.putUUID("Id",installed.edge().id());row.putLong("Version",store.graph.versionOf(installed.edge().id()));selected.add(row);edit.put("Selected",selected);
            // The caller cannot change an installed ramp's rule by sending different modes.
            edit.putString("RampExit","DIRECT");edit.putString("RampEntry","DIRECT");
            var change=EditorServer.changes(player,store,edit);
            var actual=change.after().stream().filter(r->r.edge().id().equals(installed.edge().id())).findFirst().orElseThrow();
            var expected=options.allowsCustomSection()?preset("r2_shoulder").withRoadName(installed.edge().profile().roadName()):installed.edge().profile();
            h.assertTrue(actual.edge().profile().equals(expected)&&options.equals(actual.edge().rampOptions()),"已建匝道的普通断面修改绕过连接方式限制或丢失限制");
            edit.putString("Op","roadName");edit.putString("RoadName","匝道名称仍可编辑");
            var named=EditorServer.changes(player,store,edit).after().stream().filter(r->r.edge().id().equals(installed.edge().id())).findFirst().orElseThrow();
            h.assertTrue(named.edge().profile().equals(installed.edge().profile().withRoadName("匝道名称仍可编辑"))&&options.equals(named.edge().rampOptions()),"断面限制错误阻止道路命名或移除了限制");
            h.assertTrue(owned().get(installed.edge().id()).equals(installed),"检查断面修改的预览改变了已建道路");
        }
        void walk(){
            load(level,owned().values());var lane=LaneTapers.lanes(route.get(0).edge().profile()).get(0);
            var expected=new RoadSurfaceSupport(store.spatial);var pig=Objects.requireNonNull(EntityType.PIG.create(level));
            try{
                var first=route.get(0).ribbon().station(0);var at=first.at(lane.center());var dir=new Point3(first.rightZ(),0,-first.rightX());
                pig.setPos(at.x()-dir.x()*3,at.y()+1,at.z()-dir.z()*3);pig.move(MoverType.SELF,new Vec3(0,-2,0));h.assertTrue(pig.onGround(),"实体未落到匝道宿主上游");
                for(int i=1;i<=12;i++)walkTo(pig,at.sub(dir.mul(3-i*.25)),expected);
                for(var road:route){var path=road.ribbon();int count=(int)Math.ceil(path.length()/.35);
                    for(int i=1;i<=count;i++)walkTo(pig,path.station(path.length()*i/count).at(lane.center()),expected);
                }
                var last=route.get(route.size()-1).ribbon();var end=last.station(last.length());at=end.at(lane.center());dir=new Point3(end.rightZ(),0,-end.rightX());
                for(int i=1;i<=12;i++)walkTo(pig,at.add(dir.mul(i*.25)),expected);
            }finally{pig.discard();}
        }
        void walkTo(Entity entity,Point3 at,RoadSurfaceSupport expected){
            double y=expected.top(entity,at);entity.move(MoverType.SELF,new Vec3(at.x()-entity.getX(),-.15,at.z()-entity.getZ()));entity.move(MoverType.SELF,new Vec3(0,-.25,0));walkSteps++;
            h.assertTrue(entity.onGround()&&Math.hypot(entity.getX()-at.x(),entity.getZ()-at.z())<1e-5&&Math.abs(entity.getY()-y)<RoadSurfaceSupport.HEIGHT_ERROR,
                    "匝道宿主接缝通行失败 expected="+at+" actual="+entity.position()+" support="+y);
        }
        void finish(){
            var undo=hostInstall.reverse();load(level,undo.before());EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
            h.assertTrue(owned().isEmpty(),"fix16测试宿主没有清理");finished=true;release.run();
            System.out.println("FIX16_RAMP_WORLD case="+scenario+" retained_controls="+remaining.size()+" saved_survey="+savedSurveyChecked+" walk_steps="+walkSteps+" restored_blocks="+rawBefore.size()+" clean=true");h.succeed();
        }
    }
    private Fix16RampWorldTests(){}
}
