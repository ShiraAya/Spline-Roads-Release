package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Small synchronous motor-only preparation, then complete side-band queued construction. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class RampModesWorldTests {
    private static final boolean TRACE_NATIVE=Boolean.getBoolean("sr.rampNativeTrace");
    private record Mode(RampOptions.Exit exit,RampOptions.Entry entry) {
        RampOptions options(){return new RampOptions(exit,entry,RampOptions.Connection.DIRECTIONAL);}
        @Override public String toString(){return exit+"/"+entry;}
    }
    private static final List<Mode> MODES=List.of(
            new Mode(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.MERGE_LANE),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.ADD_LANE),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.AUXILIARY));

    @GameTest(template="flat_plot",batch="ramp_modes_world",timeoutTicks=3000)
    public static void everyEndpointModeBuildsWalksAndUndoesThroughBothPaths(GameTestHelper h)throws Exception {
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","deep_ramp_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var origin=h.absolutePos(BlockPos.ZERO).offset(56000,0,38000);
        // CyclePassagePlanner creates a 5.1 m underpass below the ordinary host. The deep
        // soil fixture has 12 m to the world floor, while this quarter block distinguishes
        // the ramp's own collision from grass support during the movement replay.
        var base=new Point3(origin.getX()+.5,level.getMinBuildHeight()+12.25,origin.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRRampModes"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y(),base.z());
        var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
        @SuppressWarnings("unchecked") var players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());
        var previous=players.put(player.getUUID(),player);
        var exercise=new Exercise(h,level,player,GraphStorage.in(level),base,()->{
            if(previous==null)players.remove(player.getUUID());else players.put(player.getUUID(),previous);
        });
        try{exercise.installHosts();}catch(RuntimeException|Error error){error.printStackTrace();exercise.release.run();throw error;}
        h.onEachTick(()->{
            if(exercise.finished)return;
            try{exercise.tick();}catch(RuntimeException|Error error){
                System.err.println("FIX14_RAMP_WORLD failed mode="+(exercise.index<MODES.size()?MODES.get(exercise.index):"cleanup")+" stage="+exercise.phase);error.printStackTrace();
                exercise.finished=true;exercise.release.run();throw error;
            }
        });
    }

    private static CrossSection hostProfile(){
        return new CrossSection("ramp_world_all_sides",1,List.of(
                band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15),
                band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2,0),
                band("emergency_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),
                band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),
                band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),
                band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,.15),
                band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),
                band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),
                band("emergency_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),
                band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2,0),
                band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15)),false,Map.of(),CrossSection.RoadClass.ORDINARY)
                .withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection synchronousProfile(){
        var bands=hostProfile().bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.MEDIAN).toList();
        return new CrossSection("ramp_world_motor_only",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection.Band band(String id,CrossSection.Kind kind,CrossSection.Flow flow,double width,double height){
        return new CrossSection.Band(id,kind,flow,width,height,kind==CrossSection.Kind.MOTOR?"splineroads:road/asphalt":"minecraft:stone");
    }
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
            level.getChunk(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double parameter){
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals("f2")).findFirst().orElseThrow();
        return new LaneJunctions.Target(host,lane,parameter,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){
        return target.host().ribbon().station(target.host().ribbon().length()*target.parameter()).at(target.lane().center());
    }
    private static CompoundTag command(UUID id,String op){var t=new CompoundTag();t.putUUID("JobId",id);t.putString("Op",op);return t;}

    private static final class Exercise {
        final GameTestHelper h;final ServerLevel level;final ServerPlayer player;final GraphStorage store;
        final Point3 base;final Runnable release;
        Map<UUID,RoadGraph.Segment> original;Map<UUID,List<TerrainEdits.Delta>> originalTerrain;
        Map<BlockPos,TerrainEdits.State> rawBefore=Map.of();
        EditHistory.Change hostInstall;RoadGraph.Segment fromHost,toHost;LaneJunctions.Target from,to;
        List<RoadGraph.Segment> route=List.of();ConstructionJobs.Job job;Point3 freeMiddle;CompoundTag clientRequest;
        int index,phase,walkSteps,raisedSteps,checkedBlocks;boolean finished,fullSides;
        TerrainEdits.State traceState;ConstructionJobs.Phase tracePhase;int traceApplied=-1;
        Exercise(GameTestHelper h,ServerLevel level,ServerPlayer player,GraphStorage store,Point3 base,Runnable release){
            this.h=h;this.level=level;this.player=player;this.store=store;this.base=base;this.release=release;
        }
        Map<UUID,RoadGraph.Segment> owned(){
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var e:store.graph.edges())if(e.owner().equals(player.getUUID()))result.put(e.id(),store.graph.segment(e.id()));return result;
        }
        void traceNative(String event,boolean boundary){
            if(!TRACE_NATIVE||!boundary&&(!fullSides||MODES.get(index).entry()!=RampOptions.Entry.MERGE_LANE))return;
            var at=BlockPos.containing(base.x()+.5,base.y(),base.z()+186.5);var state=TerrainEdits.State.raw(level,at);
            var currentPhase=job==null?null:job.phase;int applied=job==null?-1:job.applied;
            if(boundary||!state.equals(traceState)||currentPhase!=tracePhase||applied!=traceApplied){
                System.out.println("FIX14_NATIVE_TRACE event="+event+" tick="+h.getTick()+" mode="+(index<MODES.size()?MODES.get(index):"cleanup")+" full_sides="+fullSides+" stage="+phase+" job_phase="+currentPhase+" applied="+applied+" prior_applied="+traceApplied+" pos="+at+" state="+state.save());
                traceState=state;tracePhase=currentPhase;traceApplied=applied;
            }
        }
        void installHosts(){
            var profile=fullSides?hostProfile():synchronousProfile();
            var a=road(player.getUUID(),base.add(new Point3(-240,0,0)),base.add(new Point3(-24,0,0)),profile);
            var b=road(player.getUUID(),base.add(new Point3(0,0,24)),base.add(new Point3(0,0,240)),profile);
            var left=RoadJunctions.workSections(a,64,true);var right=RoadJunctions.workSections(b,64,true);
            h.assertTrue(left.size()>1&&right.size()>1,"主路未跨越工作分段");
            var roads=new ArrayList<>(left);roads.addAll(right);load(level,roads);
            var baseChange=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
            var geometry=EditorServer.validateChange(player,store,baseChange);
            hostInstall=TerrainEdits.prepare(player,store,baseChange,geometry);
            EditorServer.applyChange(player,store,store.graph.revision(),hostInstall,geometry);EditorServer.checkpoint(player,hostInstall);
            original=owned();originalTerrain=new HashMap<>(store.terrain);
            fromHost=store.graph.segment(left.get(left.size()-2).edge().id());toHost=store.graph.segment(right.get(1).edge().id());
            from=target(fromHost,.65);to=target(toHost,.35);
            traceNative("hosts_installed",true);
        }
        CompoundTag request(){
            traceNative("mode_start",true);
            var profile=new CrossSection("ramp_world_one",1,List.of(band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0)),false,Map.of(),CrossSection.RoadClass.RAMP).withLighting(StreetLights.Config.OFF);
            var draft=road(player.getUUID(),point(from),point(to),profile);var input=GraphStorage.writeSegment(draft);
            input.putUUID("DraftId",UUID.randomUUID());var mode=MODES.get(index);
            input.putString("RampExit",mode.exit.name());input.putString("RampEntry",mode.entry.name());input.putString("RampConnection","DIRECTIONAL");
            input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(fromHost.edge().id(),"f2",0,store.graph.versionOf(fromHost.edge().id()),fromHost.edge().alignment())));
            input.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(toHost.edge().id(),"f2",0,store.graph.versionOf(toHost.edge().id()),toHost.edge().alignment())));
            clientRequest=input.copy();
            for(int attempt=0;attempt<8;attempt++){
                route=EditorServer.rampRoute(player,store,draft,input);
                if(!input.contains("RampDraft"))break;
                for(long key:input.getLongArray("SurveyChunks"))level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            }
            h.assertTrue(!input.contains("RampDraft"),"载入区块后仍未完成匝道地形勘测");load(level,route);
            for(var part:route)for(var p:part.curve().samples(.25))h.assertTrue(Math.abs(p.y()-base.y())<1e-6,"同层匝道被抬高 "+MODES.get(index));
            freeMiddle=null;
            for(var part:route){var p=part.ribbon().station(part.ribbon().length()*.5).center();
                var box=new AABB(p.x()-.2,p.y()-.1,p.z()-.2,p.x()+.2,p.y()+.1,p.z()+.2);
                if(store.spatial.collisionShapes(level,box).isEmpty()){freeMiddle=p;break;}
            }
            h.assertTrue(freeMiddle!=null,"测试匝道未离开主路覆盖范围");
            return input;
        }
        void tick(){
            if(index==MODES.size()){
                var cleanup=hostInstall.reverse();load(level,cleanup.before());EditorServer.applyChange(player,store,store.graph.revision(),cleanup,EditorServer.validateChange(player,store,cleanup));EditorServer.checkpoint(player,cleanup);
                h.assertTrue(owned().isEmpty(),"测试主路未清理");
                if(!fullSides){fullSides=true;index=0;phase=1;installHosts();return;}
                finished=true;release.run();
                System.out.println("FIX14_RAMP_WORLD modes=8 sync_motor_only=8 queued_all_side_bands=8 same_level=true side_bands=emergency_cycle_walk entity_walk_steps="+walkSteps+" raised_crossing_steps="+raisedSteps+" raw_restored_blocks="+checkedBlocks+" undo=true");h.succeed();return;
            }
            if(phase==0){
                var input=request();var reply=new CompoundTag();EditorServer.prepareRoute(player,store,route,input,reply);
                h.assertTrue(reply.hasUUID("Token"),"即时匝道预览被分流到队列 "+MODES.get(index)+": "+reply.getString("QueueReason"));
                h.assertTrue(owned().equals(original),"即时预览提前修改了主路");
                var candidate=EditorServer.takeCandidate(player,reply.getUUID("Token"));capture(candidate.change(),candidate.after(),candidate.change().deltas());
                EditorServer.finish(player,candidate,store,new CompoundTag());checkBuilt();
                EditorServer.applyRoadHistory(player,store,store.history.pending(player.getUUID(),true),true);checkRestored();
                System.out.println("FIX14_RAMP_WORLD mode="+MODES.get(index)+" path=sync profile=motor_only prepare=true build=true collision=true undo=true");index++;return;
            }
            if(phase==1){
                var input=request();input.putBoolean("ManualQueue",true);var reply=new CompoundTag();
                EditorServer.prepareRoute(player,store,route,input,reply);h.assertTrue(reply.getBoolean("Queued"),"未进入后台路径");
                job=store.jobs.command(player,store,command(reply.getUUID("JobId"),"pause"),new CompoundTag());
                var sections=List.copyOf(job.sections);int prepared=job.steps.size();var retry=new CompoundTag();
                clientRequest.putBoolean("ManualQueue",true);
                h.assertTrue(store.jobs.reuseDraft(player,store,clientRequest,retry)&&retry.getUUID("JobId").equals(job.id),"重复预览因服务端自动控制点而重建了后台任务");
                h.assertTrue(job.sections.equals(sections)&&job.steps.size()==prepared,"重复预览清空了已准备的施工分段");
                job.paused=false;job.buildWhenClear=false;job.speed=ConstructionJobs.Speed.FAST;
                var options=MODES.get(index).options();
                double expectedStart=options.exit()==RampOptions.Exit.AUXILIARY?4:0;
                double expectedEnd=options.entry()==RampOptions.Entry.ADD_LANE||options.entry()==RampOptions.Entry.AUXILIARY?4:0;
                h.assertTrue(job.startPick.offset()==expectedStart&&job.endPick.offset()==expectedEnd,"后台任务丢失有效横向接点偏移");
                h.assertTrue(job.sections.size()>1,"后台任务未经过分段");phase=2;return;
            }
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            traceNative("before_advance",false);
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            traceNative("after_advance",false);
            h.assertTrue(!job.paused,"后台匝道失败 "+MODES.get(index)+" / "+job.phase+": "+job.message);
            if(phase==2){
                h.assertTrue(owned().equals(original),"后台预览提前发布了主路修改");
                if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                var combined=job.previewChange();capture(combined,combined.after().stream().map(SpatialRoads.Geometry::of).toList(),job.deltas());
                if(TRACE_NATIVE&&MODES.get(index).entry()==RampOptions.Entry.MERGE_LANE)for(int step=0;step<job.steps.size();step++){
                    var change=job.steps.get(step);System.out.println("FIX14_NATIVE_STEP index="+step+" id="+change.id()+" before="+change.before().stream().map(s->s.edge().id()+":"+s.start().position()+"->"+s.end().position()).toList()+" after="+change.after().stream().map(s->s.edge().id()+":"+s.start().position()+"->"+s.end().position()).toList());
                }
                store.jobs.command(player,store,command(job.id,"build"),new CompoundTag());phase=3;
            }else if(phase==3&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(job.steps.size()>1&&job.applied==job.steps.size(),"后台匝道没有实际安装全部工作分段");checkBuilt();
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(job.id),"后台匝道没有合并为一次撤销");
                store.jobs.replay(player,store,job.id,true,new CompoundTag());phase=4;
            }else if(phase==4&&job.phase==ConstructionJobs.Phase.CANCELLED){
                checkRestored();System.out.println("FIX14_RAMP_WORLD mode="+MODES.get(index)+" path=queued profile=emergency_cycle_walk prepare=true reuse=true parts="+job.steps.size()+" build=true collision=true undo=true");index++;phase=1;
            }
        }
        void capture(EditHistory.Change change,List<SpatialRoads.Geometry> after,List<TerrainEdits.Delta> terrain){
            load(level,change.before());load(level,change.after());
            var before=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();
            var raw=BakedRoadDecks.plan(player,store,change,before,after);var states=new HashMap<BlockPos,TerrainEdits.State>();
            for(var d:raw)states.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));
            for(var d:terrain)states.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));rawBefore=states;
        }
        void checkBuilt(){
            var roads=owned().values();int sockets=0;
            double transferredWidth=LaneTapers.lanes(route.get(0).edge().profile()).stream().mapToDouble(LaneTapers.Lane::width).sum();
            load(level,roads);
            if(fullSides)h.assertTrue(roads.stream().anyMatch(r->!r.edge().cycleSpans().isEmpty()),"后台全慢行场景没有实际规划非机动车下穿");
            for(var road:roads){
                for(var n:List.of(road.start(),road.end()))if(n.socket()!=null){sockets++;h.assertTrue(roads.stream().anyMatch(host->LaneJunctions.sitsOnLane(n,host)),"真实安装后接点偏离车道");}
                if(road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP)continue;
                double x=-road.edge().profile().width()/2;
                for(var band:road.edge().profile().bands()){
                    boolean buffer=band.id().startsWith(RampSections.SIDE_BUFFER_PREFIX);
                    if(buffer){
                        h.assertTrue(band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS&&band.direction()==CrossSection.Flow.NONE,
                                "合成侧带缓冲不能成为机动车道: "+band.id());
                        h.assertTrue(LaneTapers.lanes(road.edge().profile()).stream().noneMatch(l->l.id().equals(band.id())),
                                "合成侧带缓冲不能成为可吸附的车道接点: "+band.id());
                    }
                    if(buffer||band.kind()==CrossSection.Kind.SHOULDER||band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK)
                        for(double f:new double[]{0,.5,1}){
                            var row=road.ribbon().station(road.ribbon().length()*f);double width=row.at(x).distance(row.at(x+band.width()));
                            if(buffer){
                                var across=row.at(x+band.width()).sub(row.at(x));double signed=across.x()*row.rightX()+across.z()*row.rightZ();
                                h.assertTrue(Double.isFinite(width)&&Double.isFinite(signed)&&signed>=-1e-7&&width<=transferredWidth+1e-6,
                                        "合成侧带缓冲宽度超过移交车道或发生反折: "+band.id()+" width="+width+" / "+transferredWidth);
                            }else h.assertTrue(Math.abs(width-band.width())<1e-6,"真实主路的侧带宽度发生改变: "+band.id());
                        }
                    x+=band.width();
                }
            }
            h.assertTrue(sockets>=2,"真实安装缺失匝道接点");
            var mode=MODES.get(index);
            var exitRoads=roads.stream().filter(r->r.edge().alignment().equals(fromHost.edge().alignment())).toList();
            var exitEnd=exitRoads.stream().max(Comparator.comparingDouble(r->r.end().position().x())).orElseThrow();
            double retained=width(exitEnd,exitEnd.ribbon().length(),"f2");
            h.assertTrue(Math.abs(retained-(mode.exit==RampOptions.Exit.DROP_LANE?0:4))<1e-6,"汇出后的远端车道数量不符，可能丢失跨工作段的拓扑变化");
            if(mode.exit==RampOptions.Exit.KEEP_LANE){
                var reserved=exitRoads.stream().flatMap(r->r.edge().tapers().stream()).filter(s->s.lane().equals("f2")&&s.temporary()&&s.painted()).toList();
                h.assertTrue(!reserved.isEmpty(),"保留车道汇出缺失导流保留区");
                h.assertTrue(reserved.stream().anyMatch(s->s.end()==1&&Math.abs(s.shift(s.to()))<1e-8),"保留车道汇出没有在导流区后恢复通行");
                boolean hatched=false;
                for(var r:exitRoads){
                    for(var row:r.ribbon().stations())h.assertTrue(Math.abs(width(r,row.length(),"f2")-4)<1e-7,"保留车道的实体铺面被缩窄");
                    var path=store.spatial.ribbon(r.edge().id());
                    hatched|=RoadPaint.strips(r,r.ribbon(),path).stream().anyMatch(s->s.color()==RoadPaint.WHITE_COLOR&&s.left()==-.5&&s.right()==.5&&s.b().rightX()==0&&s.b().rightZ()==0);
                }
                h.assertTrue(hatched,"真实安装的保留车道导流区没有生成白色铺面标线");
            }
            if(mode.entry==RampOptions.Entry.ADD_LANE){
                var end=roads.stream().filter(r->r.edge().alignment().equals(toHost.edge().alignment())).max(Comparator.comparingDouble(r->r.end().position().z())).orElseThrow();
                var added=LaneTapers.lanes(end.edge().profile()).stream().filter(l->l.id().startsWith(RampSections.ADDED_PREFIX)).toList();
                h.assertTrue(added.size()==1&&Math.abs(width(end,end.ribbon().length(),added.get(0).id())-4)<1e-6,"新增车道汇入没有延续到下游工作段");
            }
            var pig=Objects.requireNonNull(EntityType.PIG.create(level));
            var expected=new RoadSurfaceSupport(store.spatial);
            try{
                var start=route.get(0).start().position();pig.setPos(start.x(),start.y()+1,start.z());pig.move(MoverType.SELF,new Vec3(0,-2,0));
                h.assertTrue(pig.onGround()&&Math.abs(pig.getY()-base.y())<.03,"原版实体没有落在高于地面的匝道上");
                for(var part:route){var path=part.ribbon();int steps=(int)Math.ceil(path.length()/.5);
                    for(int step=1;step<=steps;step++){
                        var p=path.station(path.length()*step/steps).center();
                        var box=new AABB(p.x()-.2,p.y()-.1,p.z()-.2,p.x()+.2,p.y()+.1,p.z()+.2);
                        h.assertTrue(!store.spatial.collisionShapes(level,box).isEmpty(),"实际路面碰撞缺失");
                        double support=expected.top(pig,p);
                        pig.move(MoverType.SELF,new Vec3(p.x()-pig.getX(),-.15,p.z()-pig.getZ()));
                        pig.move(MoverType.SELF,new Vec3(0,-.25,0));walkSteps++;if(support>base.y()+.1)raisedSteps++;
                        h.assertTrue(Math.hypot(pig.getX()-p.x(),pig.getZ()-p.z())<1e-5&&Math.abs(pig.getY()-support)<RoadSurfaceSupport.HEIGHT_ERROR&&pig.onGround(),"实体在匝道连续行走受阻 "+MODES.get(index)+" / "+step+" at "+p+" expected_surface="+support+" actual "+pig.position());
                    }
                }
            }finally{pig.discard();}
        }
        double width(RoadGraph.Segment road,double station,String laneId){
            var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElseThrow();
            var row=road.ribbon().station(station);return row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2));
        }
        void checkRestored(){
            traceNative("restore_check",true);
            h.assertTrue(owned().equals(original),"一次撤销未恢复所有主路工作段");
            h.assertTrue(store.terrain.equals(originalTerrain),"一次撤销未恢复原地形所有权");
            for(var e:rawBefore.entrySet()){
                var actual=TerrainEdits.State.raw(level,e.getKey());
                if(!actual.equals(e.getValue()))System.err.println("FIX14_NATIVE_MISMATCH mode="+MODES.get(index)+" pos="+e.getKey()+" expected="+e.getValue().save()+" actual="+actual.save());
                h.assertTrue(actual.equals(e.getValue()),"撤销没有恢复原生碰撞方块: "+e.getKey());checkedBlocks++;
            }
            var p=freeMiddle;var probe=new AABB(p.x()-.15,p.y()-.1,p.z()-.15,p.x()+.15,p.y()+.1,p.z()+.15);
            h.assertTrue(store.spatial.collisionShapes(level,probe).isEmpty(),"撤销后匝道碰撞缓存残留");
        }
    }
    private RampModesWorldTests(){}
}
