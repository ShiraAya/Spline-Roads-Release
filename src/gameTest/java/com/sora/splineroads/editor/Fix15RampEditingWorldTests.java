package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Focused real-world checks for authored handles and both lanes of a wide asymmetric ramp. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class Fix15RampEditingWorldTests {
    private enum Case { EDITED_SURVEY, WIDE_DIRECT, WIDE_AUXILIARY }
    @GameTest(template="flat_plot",batch="fix15_ramp_edit_survey",timeoutTicks=1600)
    public static void oneAuthoredPointSurvivesSavedBackgroundSurvey(GameTestHelper h)throws Exception{exercise(h,Case.EDITED_SURVEY);}
    @GameTest(template="flat_plot",batch="fix15_ramp_wide_direct",timeoutTicks=2000)
    public static void twoLaneShoulderDirectMouthsBuildWalkAndUndo(GameTestHelper h)throws Exception{exercise(h,Case.WIDE_DIRECT);}
    @GameTest(template="flat_plot",batch="fix16_ramp_wide_auxiliary",timeoutTicks=2000)
    public static void twoLaneShoulderAuxiliaryMouthsBuildWalkAndUndo(GameTestHelper h)throws Exception{exercise(h,Case.WIDE_AUXILIARY);}
    @GameTest(template="flat_plot",batch="fix15_ramp_packet",timeoutTicks=40)
    public static void maximumEditorCurvePacketFitsBoundedCommandDecoder(GameTestHelper h)throws Exception{
        var draft=road(UUID.randomUUID(),new Point3(0,64,0),new Point3(256,64,0),preset("r2_shoulder"));
        var input=GraphStorage.writeSegment(draft);input.putString("Action","prepare");input.putUUID("DraftId",draft.edge().id());
        input.putString("RampExit","DIRECT");input.putString("RampEntry","DIRECT");input.putString("RampConnection","DIRECTIONAL");
        var curves=new ArrayList<RoadCurve>();for(int i=0;i<1024;i++)curves.add(RoadCurve.line(new Point3(i*.25,64,0),new Point3((i+1)*.25,64,0)));
        input.put("RampPlanCurves",curvesTag(curves));var via=new ListTag();
        for(int i=0;i<254;i++)via.add(GraphStorage.point(curves.get(1+i*4).start()));input.put("Via",via);
        input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(UUID.randomUUID(),"lane_5",0,1,UUID.randomUUID())));
        input.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(UUID.randomUUID(),"lane_5",0,1,UUID.randomUUID())));
        var buffer=new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try{
            buffer.writeNbt(input);int bytes=buffer.readableBytes();
            h.assertTrue(bytes>65_536,"最大合法曲线请求没有覆盖旧64KiB失败边界");
            h.assertTrue(bytes<EditorNetwork.COMMAND_LIMIT,"最大合法曲线请求仍超出实际命令上限: "+bytes);
            var read=EditorNetwork.class.getDeclaredMethod("read",FriendlyByteBuf.class,int.class);read.setAccessible(true);
            rejectsOversizedPacket(h,read,buffer,65_536,"旧64KiB上限没有拒绝同一份合法曲线请求");
            var oversized=new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer(EditorNetwork.COMMAND_LIMIT+1));
            try{
                oversized.writeBytes(buffer,buffer.readerIndex(),bytes);oversized.writeZero(EditorNetwork.COMMAND_LIMIT+1-bytes);
                rejectsOversizedPacket(h,read,oversized,EditorNetwork.COMMAND_LIMIT,"新命令解码器没有拒绝超上限消息");
            }finally{oversized.release();}
            var received=(CompoundTag)read.invoke(null,buffer,EditorNetwork.COMMAND_LIMIT);
            h.assertTrue(received.equals(input),"实际命令解码丢失曲线、显式点或断面");
            h.assertTrue(received.getList("RampPlanCurves",Tag.TAG_COMPOUND).size()==1024&&received.getList("Via",Tag.TAG_COMPOUND).size()==254,"最大请求的数量在编码后改变");
            System.out.println("FIX15_RAMP_PACKET curves=1024 authored=254 profile=r2_shoulder bytes="+bytes+" limit="+EditorNetwork.COMMAND_LIMIT+" encode_decode=true old_limit_rejected=true oversize_rejected=true");h.succeed();
        }finally{buffer.release();}
    }
    private static void rejectsOversizedPacket(GameTestHelper h,java.lang.reflect.Method read,FriendlyByteBuf buffer,int limit,String failure)throws Exception{
        int before=buffer.readerIndex();boolean rejected=false;
        try{read.invoke(null,buffer,limit);}catch(java.lang.reflect.InvocationTargetException ex){
            if(!(ex.getCause() instanceof IllegalArgumentException))throw ex;rejected=true;
        }
        h.assertTrue(rejected&&buffer.readerIndex()==before,failure);
    }

    private static void exercise(GameTestHelper h,Case scenario)throws Exception{
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var origin=h.absolutePos(BlockPos.ZERO).offset(74000+scenario.ordinal()*3000,0,48000);
        var base=new Point3(origin.getX()+.5,level.getMinBuildHeight()+4.25,origin.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SR15Ramp"+scenario.ordinal()));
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
                System.err.println("FIX15_RAMP_WORLD failed case="+scenario+" phase="+state.stage+" job="+state.job.phase);
                failure.printStackTrace();state.finished=true;release.run();throw failure;
            }
        });
    }
    private static CrossSection preset(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long chunk:SpatialRoads.Geometry.of(road).chunks())for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            level.getChunk(ChunkPos.getX(chunk)+x,ChunkPos.getZ(chunk)+z);
    }
    private static Point3 lanePoint(RoadGraph.Segment road,double fraction){
        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals("lane_5")).findFirst().orElseThrow();
        return road.ribbon().station(road.ribbon().length()*fraction).at(lane.center());
    }
    private static CompoundTag command(UUID id,String operation){var tag=new CompoundTag();tag.putUUID("JobId",id);tag.putString("Op",operation);return tag;}
    private static ListTag curvesTag(List<RoadCurve> curves){
        var list=new ListTag();for(var curve:curves){
            var tag=new CompoundTag();tag.put("Start",GraphStorage.point(curve.start()));tag.put("Out",GraphStorage.point(curve.out()));
            tag.put("In",GraphStorage.point(curve.in()));tag.put("End",GraphStorage.point(curve.end()));list.add(tag);
        }return list;
    }
    private static double distance(Point3 point,List<RoadCurve> curves){
        double best=Double.POSITIVE_INFINITY;
        for(var curve:curves){
            var samples=curve.parameterSamples(.002);
            for(int i=1;i<samples.size();i++){
                var a=samples.get(i-1);var b=samples.get(i);var delta=b.at().sub(a.at());var relative=point.sub(a.at());
                double square=delta.x()*delta.x()+delta.y()*delta.y()+delta.z()*delta.z();
                double fraction=square<1e-18?0:Math.max(0,Math.min(1,(relative.x()*delta.x()+relative.y()*delta.y()+relative.z()*delta.z())/square));
                if(a.at().mix(b.at(),fraction).distance(point)>best+.005)continue;
                double lo=a.t(),hi=b.t();for(int j=0;j<48;j++){
                    double x=lo+(hi-lo)/3,y=hi-(hi-lo)/3;
                    if(curve.at(x).distance(point)<curve.at(y).distance(point))hi=y;else lo=x;
                }
                best=Math.min(best,Math.min(curve.at((lo+hi)/2).distance(point),Math.min(a.at().distance(point),b.at().distance(point))));
            }
        }return best;
    }

    private static final class Exercise {
        final GameTestHelper h;final ServerLevel level;final ServerPlayer player;final GraphStorage store;final Point3 base;
        final Case scenario;final Runnable release;
        EditHistory.Change hostInstall;Map<UUID,RoadGraph.Segment> original;Map<UUID,List<TerrainEdits.Delta>> terrainBefore;
        Map<BlockPos,TerrainEdits.State> rawBefore=new HashMap<>();ConstructionJobs.Job job;
        List<RoadGraph.Segment> route=List.of();List<RoadCurve> editedPlan=List.of();Point3 authored,freeMiddle;
        CompoundTag request;int stage,walkSteps;boolean finished,surveyChecked;
        Exercise(GameTestHelper h,ServerLevel level,ServerPlayer player,GraphStorage store,Point3 base,Case scenario,Runnable release){
            this.h=h;this.level=level;this.player=player;this.store=store;this.base=base;this.scenario=scenario;this.release=release;
        }
        Map<UUID,RoadGraph.Segment> owned(){
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())if(edge.owner().equals(player.getUUID()))result.put(edge.id(),store.graph.segment(edge.id()));return result;
        }
        void prepare(){
            var hostProfile=preset("o6_rail");
            var first=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(-336,0,0)),base.add(new Point3(-16,0,0)),hostProfile),64,true);
            var last=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(0,0,16)),base.add(new Point3(0,0,336)),hostProfile),64,true);
            var hosts=new ArrayList<>(first);hosts.addAll(last);load(level,hosts);
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),hosts);var geometry=EditorServer.validateChange(player,store,change);
            hostInstall=TerrainEdits.prepare(player,store,change,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),hostInstall,geometry);EditorServer.checkpoint(player,hostInstall);
            original=owned();terrainBefore=new HashMap<>(store.terrain);
            var from=store.graph.segment(first.get(scenario==Case.EDITED_SURVEY?1:2).edge().id());
            var to=store.graph.segment(last.get(scenario==Case.EDITED_SURVEY?3:2).edge().id());
            var profile=preset(scenario==Case.EDITED_SURVEY?"r1":"r2_shoulder");
            var draft=road(player.getUUID(),lanePoint(from,.45),lanePoint(to,.55),profile);
            request=GraphStorage.writeSegment(draft);request.putUUID("DraftId",UUID.randomUUID());request.putBoolean("ManualQueue",true);
            request.putString("RampExit",scenario==Case.WIDE_AUXILIARY?"AUXILIARY":"DIRECT");
            request.putString("RampEntry",scenario==Case.WIDE_AUXILIARY?"AUXILIARY":"DIRECT");request.putString("RampConnection","DIRECTIONAL");
            request.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(from.edge().id(),"lane_5",0,store.graph.versionOf(from.edge().id()),from.edge().alignment())));
            request.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(to.edge().id(),"lane_5",0,store.graph.versionOf(to.edge().id()),to.edge().alignment())));
            route=EditorServer.rampRoute(player,store,draft,request);
            if(scenario==Case.EDITED_SURVEY){
                h.assertTrue(request.contains("RampDraft"),"本场景没有经过真实的未载入路线勘测");
                var shape=route.stream().map(RoadGraph.Segment::curve).toList();var control=new RampControlEditor(shape,List.of());
                var path=CircularRoute.ribbon(shape);control.add(path.station(path.length()*.45).center());
                authored=control.points().get(0);editedPlan=control.curves();
                var via=new ListTag();via.add(GraphStorage.point(authored));request.put("Via",via);request.put("RampPlanCurves",curvesTag(editedPlan));
                route=EditorServer.rampRoute(player,store,draft,request);
                h.assertTrue(request.contains("RampDraft"),"编辑后没有保留待勘测状态");
                h.assertTrue(route.stream().map(RoadGraph.Segment::curve).toList().equals(editedPlan),"仅插入一个点便改变了真实曲线");
            }else{
                for(int i=0;i<8&&request.contains("RampDraft");i++){
                    for(long chunk:request.getLongArray("SurveyChunks"))level.getChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));
                    route=EditorServer.rampRoute(player,store,draft,request);
                }
                h.assertTrue(!request.contains("RampDraft"),"宽匝道地形勘测未完成");load(level,route);
            }
            var path=CircularRoute.ribbon(route.stream().map(RoadGraph.Segment::curve).toList());freeMiddle=path.station(path.length()*.5).center();
            var reply=new CompoundTag();EditorServer.prepareRoute(player,store,route,request,reply);
            h.assertTrue(reply.getBoolean("Queued"),"请求未进入真实后台准备路径");
            job=store.jobs.command(player,store,command(reply.getUUID("JobId"),"pause"),new CompoundTag());
            if(scenario==Case.EDITED_SURVEY){
                assertSingleControl(job.rampSurvey,"待勘测任务");h.assertTrue(job.held.isEmpty(),"保存测试前任务已经持有区块票据");
                var saved=new ListTag();for(var row:store.jobs.save())if(((CompoundTag)row).getUUID("Id").equals(job.id))saved.add(row.copy());
                h.assertTrue(saved.size()==1,"保存的任务数量错误");
                assertSingleControl(saved.getCompound(0).getCompound("RampSurvey"),"保存的勘测输入");
                var previous=job;store.jobs.read(saved);job=store.jobs.command(player,store,command(previous.id,"pause"),new CompoundTag());
                h.assertTrue(job!=previous,"任务没有从实际保存数据恢复");assertSingleControl(job.rampSurvey,"恢复的勘测输入");
                var reused=new CompoundTag();h.assertTrue(store.jobs.reuseDraft(player,store,request,reused)&&reused.getUUID("JobId").equals(job.id),"恢复后重复预览重新创建了任务");
            }
            job.paused=false;job.buildWhenClear=false;job.speed=ConstructionJobs.Speed.FAST;
        }
        void assertSingleControl(CompoundTag input,String phase){
            h.assertTrue(input!=null&&input.getList("Via",Tag.TAG_COMPOUND).size()==1,phase+"中的显式控制点增殖或丢失");
            h.assertTrue(GraphStorage.point(input.getList("Via",Tag.TAG_COMPOUND).getCompound(0)).distance(authored)<1e-8,phase+"丢失控制点XYZ");
            h.assertTrue(input.getList("RampPlanCurves",Tag.TAG_COMPOUND).equals(curvesTag(editedPlan)),phase+"丢失真实曲线控制柄");
        }
        void tick(){
            if(job.needed!=null)for(long chunk:job.needed)level.getChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            h.assertTrue(!job.paused,"后台准备/施工失败 "+scenario+" / "+job.phase+": "+job.message);
            if(scenario==Case.EDITED_SURVEY){
                h.assertTrue(owned().equals(original),"仅勘测编辑曲线却修改了主路");if(job.rampSurvey!=null)return;
                assertSingleControl(job.draftRequest,"完成后台勘测后");
                double worst=0;for(var segment:job.sections)for(int i=0;i<=4;i++)worst=Math.max(worst,distance(segment.curve().at(i/4.0),editedPlan));
                h.assertTrue(worst<1e-5,"后台勘测重新拟合并改变了仅加点的曲线: "+worst);
                h.assertTrue(job.sections.stream().anyMatch(r->r.start().position().distance(authored)<1e-7||r.end().position().distance(authored)<1e-7),"后台勘测遗漏显式点");
                var reply=new CompoundTag();ConstructionJobs.describe(job,reply,false,0);
                h.assertTrue(!reply.getList("RampCurves",Tag.TAG_COMPOUND).isEmpty(),"恢复后预览没有回传真实曲线");
                store.jobs.command(player,store,command(job.id,"cancel"),new CompoundTag());surveyChecked=true;finish();return;
            }
            if(stage==0){
                h.assertTrue(owned().equals(original),"宽匝道预览提前改变了主路");if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                var change=job.previewChange();load(level,change.before());load(level,change.after());
                var after=EditorServer.validateChange(player,store,change);var before=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();
                for(var delta:BakedRoadDecks.plan(player,store,change,before,after))rawBefore.put(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));
                for(var delta:job.deltas())rawBefore.put(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));
                store.jobs.command(player,store,command(job.id,"build"),new CompoundTag());stage=1;
            }else if(stage==1&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(job.applied==job.steps.size()&&job.steps.size()>1,"宽匝道没有实际安装所有施工分段");walk();
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(job.id),"宽匝道没有形成一次撤销");
                store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=2;
            }else if(stage==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(owned().equals(original)&&store.terrain.equals(terrainBefore),"宽匝道撤销未恢复主路或地形所有权");
                for(var entry:rawBefore.entrySet())h.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"宽匝道撤销遗留方块: "+entry.getKey());
                var p=freeMiddle;h.assertTrue(store.spatial.collisionShapes(level,new AABB(p.x()-.15,p.y()-.1,p.z()-.15,p.x()+.15,p.y()+.1,p.z()+.15)).isEmpty(),"宽匝道撤销残留碰撞缓存");finish();
            }
        }
        void walk(){
            load(level,owned().values());var profile=route.get(0).edge().profile();var lanes=LaneTapers.lanes(profile);
            h.assertTrue(lanes.size()==2&&profile.id().equals("r2_shoulder"),"未使用真实双车道应急带断面");
            var expected=new RoadSurfaceSupport(store.spatial);var pig=Objects.requireNonNull(EntityType.PIG.create(level));
            try{
                for(var lane:lanes){
                    var first=route.get(0).ribbon().station(0);var at=first.at(lane.center());var direction=new Point3(first.rightZ(),0,-first.rightX());
                    pig.setPos(at.x()-direction.x()*3,at.y()+1,at.z()-direction.z()*3);pig.move(MoverType.SELF,new Vec3(0,-2,0));
                    h.assertTrue(pig.onGround(),"实体未落在汇出点上游车道");
                    for(int step=1;step<=12;step++)walkTo(pig,at.sub(direction.mul(3-step*.25)),expected);
                    for(var part:route){var path=part.ribbon();int count=(int)Math.ceil(path.length()/.35);
                        for(int step=1;step<=count;step++)walkTo(pig,path.station(path.length()*step/count).at(lane.center()),expected);
                    }
                    var last=route.get(route.size()-1).ribbon();var row=last.station(last.length());var end=row.at(lane.center());var tangent=new Point3(row.rightZ(),0,-row.rightX());
                    for(int step=1;step<=12;step++)walkTo(pig,end.add(tangent.mul(step*.25)),expected);
                }
                // The asymmetric emergency strip must also have real support on both mouths.
                double edge=-profile.width()/2;for(var band:profile.bands()){
                    double offset=edge+band.width()/2;edge+=band.width();if(band.kind()!=CrossSection.Kind.SHOULDER||band.width()<1)continue;
                    for(var part:List.of(route.get(0),route.get(route.size()-1))){var path=part.ribbon();
                        for(double fraction:new double[]{0,.25,.5,.75,1}){
                            var at=path.station(path.length()*fraction).at(offset);double height=expected.top(pig,at);
                            h.assertTrue(Math.abs(height-at.y())<.15,"宽匝道应急带的接入口缺少连续实体支撑");
                        }
                    }
                }
            }finally{pig.discard();}
        }
        void walkTo(Entity entity,Point3 at,RoadSurfaceSupport expected){
            double height=expected.top(entity,at);
            entity.move(MoverType.SELF,new Vec3(at.x()-entity.getX(),-.15,at.z()-entity.getZ()));entity.move(MoverType.SELF,new Vec3(0,-.25,0));walkSteps++;
            h.assertTrue(entity.onGround()&&Math.hypot(entity.getX()-at.x(),entity.getZ()-at.z())<1e-5&&Math.abs(entity.getY()-height)<RoadSurfaceSupport.HEIGHT_ERROR,
                    "宽匝道车道/接缝无法连续行走: expected="+at+" actual="+entity.position()+" support="+height);
        }
        void finish(){
            var undo=hostInstall.reverse();load(level,undo.before());EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
            h.assertTrue(owned().isEmpty(),"fix15测试主路没有清理");finished=true;release.run();
            System.out.println("FIX15_RAMP_WORLD case="+scenario+" authored_points="+(scenario==Case.EDITED_SURVEY?1:0)+" saved_background_survey="+surveyChecked+" walk_steps="+walkSteps+" restored_blocks="+rawBefore.size()+" clean=true");h.succeed();
        }
    }
    private Fix15RampEditingWorldTests(){}
}
