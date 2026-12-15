package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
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

/** The selected inner lane is handed to a real AUTO ramp while its neighboring lane stays open. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class InnerRampWorldTests {
    private static final int TIMEOUT_TICKS=2400;
    private record Mode(RampOptions.Exit exit,RampOptions.Entry entry){
        boolean innerStart(){return exit!=RampOptions.Exit.DIRECT;}
        @Override public String toString(){return exit+"/"+entry;}
    }
    private static final List<Mode> MODES=List.of(
            new Mode(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT),
            new Mode(RampOptions.Exit.DIRECT,RampOptions.Entry.MERGE_LANE));

    @GameTest(template="flat_plot",batch="inner_ramp_keep_world",timeoutTicks=TIMEOUT_TICKS)
    public static void innerKeepLaneBuildsWalksAndUndoesThroughRealQueue(GameTestHelper h)throws Exception{exercise(h,MODES.get(0));}
    @GameTest(template="flat_plot",batch="inner_ramp_drop_world",timeoutTicks=TIMEOUT_TICKS)
    public static void innerDropLaneBuildsWalksAndUndoesThroughRealQueue(GameTestHelper h)throws Exception{exercise(h,MODES.get(1));}
    @GameTest(template="flat_plot",batch="inner_ramp_merge_world",timeoutTicks=TIMEOUT_TICKS)
    public static void innerMergeLaneBuildsWalksAndUndoesThroughRealQueue(GameTestHelper h)throws Exception{exercise(h,MODES.get(2));}

    private static void exercise(GameTestHelper h,Mode mode)throws Exception{
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","deep_ramp_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var origin=h.absolutePos(BlockPos.ZERO).offset(76000,0,48000);
        var base=new Point3(origin.getX()+.5,level.getMinBuildHeight()+12.25,origin.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRInnerRamp"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y(),base.z());
        var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
        @SuppressWarnings("unchecked") var players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());
        var previous=players.put(player.getUUID(),player);
        Runnable release=()->{if(previous==null)players.remove(player.getUUID());else players.put(player.getUUID(),previous);};
        var state=new Exercise(h,level,player,GraphStorage.in(level),base,mode,release);
        try{state.installHosts();state.begin();}catch(RuntimeException|Error error){release.run();throw error;}
        h.onEachTick(()->{
            if(state.finished)return;
            try{
                if(h.getTick()>=TIMEOUT_TICKS-1)h.fail("内侧世界测试截止前尚未完成 "+state.status("deadline"));
                state.tick();
            }catch(RuntimeException|Error error){
                System.err.println(state.status("failed"));error.printStackTrace();state.finished=true;release.run();throw error;
            }
        });
    }
    private static CrossSection profile(boolean ramp){
        var bands=new ArrayList<CrossSection.Band>();
        if(!ramp)for(var id:List.of("r2","r1"))bands.add(new CrossSection.Band(id,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
        if(!ramp)bands.add(new CrossSection.Band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band(ramp?"ramp":"f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        return new CrossSection(ramp?"inner_world_ramp":"inner_world_host",1,bands,false,Map.of(),ramp?CrossSection.RoadClass.RAMP:CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
    }
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,boolean ramp){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),c.out(),c.in(),profile(ramp),5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,String lane,double fraction){
        double scaled=fraction*roads.size();int index=Math.min(roads.size()-1,(int)scaled);var host=roads.get(index);
        var selected=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(lane)).findFirst().orElseThrow();
        return new LaneJunctions.Target(host,selected,scaled-index,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());}
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)level.getChunk(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
    }
    private static CompoundTag command(UUID id,String op){var tag=new CompoundTag();tag.putUUID("JobId",id);tag.putString("Op",op);return tag;}
    private static boolean paved(List<RoadEnvelope.Deck> faces,Point3 point){
        for(var face:faces)if(Math.abs(face.ray(point.add(new Point3(0,100,0)),new Point3(0,-1,0))-100)<1e-5)return true;return false;
    }
    private static boolean nativePaved(ServerLevel level,Point3 point){
        var pos=BlockPos.containing(point.x(),point.y()-.05,point.z());
        for(var box:level.getBlockState(pos).getCollisionShape(level,pos).toAabbs()){
            if(point.x()>pos.getX()+box.minX&&point.x()<pos.getX()+box.maxX&&point.z()>pos.getZ()+box.minZ&&point.z()<pos.getZ()+box.maxZ
                    &&Math.abs(pos.getY()+box.maxY-point.y())<RoadSurfaceSupport.HEIGHT_ERROR)return true;
        }
        return false;
    }

    private static final class Exercise {
        final GameTestHelper h;final ServerLevel level;final ServerPlayer player;final GraphStorage store;final Point3 base;final Mode mode;final Runnable release;final long startedTick;
        List<RoadGraph.Segment> left,right,route;EditHistory.Change hostInstall;LaneJunctions.Target from,to;
        Map<UUID,RoadGraph.Segment> original;Map<UUID,List<TerrainEdits.Delta>> terrainBefore;Map<BlockPos,TerrainEdits.State> rawBefore;
        ConstructionJobs.Job job;Point3 separatedPoint;int stage,walkSteps,restoredBlocks;boolean finished;
        long lastLoggedTick;ConstructionJobs.Phase lastLoggedPhase;
        Exercise(GameTestHelper h,ServerLevel level,ServerPlayer player,GraphStorage store,Point3 base,Mode mode,Runnable release){this.h=h;this.level=level;this.player=player;this.store=store;this.base=base;this.mode=mode;this.release=release;startedTick=h.getTick();}
        String status(String event){return "FIX14_INNER_WORLD_PROGRESS mode="+mode+" event="+event+" tick="+h.getTick()+" elapsed_ticks="+(h.getTick()-startedTick)+" stage="+stage+" phase="+(job==null?"HOSTS":job.phase)+" planned="+(job==null?0:job.steps.size())+" total="+(job==null?0:job.sections.size())+" applied="+(job==null?0:job.applied)+" paused="+(job!=null&&job.paused)+" error="+(job==null?"":job.message);}
        void progress(String event){System.out.println(status(event));lastLoggedTick=h.getTick();lastLoggedPhase=job==null?null:job.phase;}
        Map<UUID,RoadGraph.Segment> owned(){
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var edge:store.graph.edges())if(edge.owner().equals(player.getUUID()))result.put(edge.id(),store.graph.segment(edge.id()));return result;
        }
        void installHosts(){
            progress("start");
            left=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(-240,0,0)),base.add(new Point3(-24,0,0)),false),64,true);
            right=RoadJunctions.workSections(road(player.getUUID(),base.add(new Point3(0,0,24)),base.add(new Point3(0,0,240)),false),64,true);
            h.assertTrue(left.size()==4&&right.size()==4,"内侧用例未得到54m连续工作段");
            var roads=new ArrayList<>(left);roads.addAll(right);load(level,roads);
            var baseChange=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
            var after=EditorServer.validateChange(player,store,baseChange);hostInstall=TerrainEdits.prepare(player,store,baseChange,after);
            EditorServer.applyChange(player,store,store.graph.revision(),hostInstall,after);EditorServer.checkpoint(player,hostInstall);
            left=left.stream().map(r->store.graph.segment(r.edge().id())).toList();right=right.stream().map(r->store.graph.segment(r.edge().id())).toList();
            original=owned();terrainBefore=new HashMap<>(store.terrain);
        }
        void begin(){
            from=target(left,mode.innerStart()?"f1":"f2",.7);to=target(right,mode.innerStart()?"f2":"f1",.3);
            var draft=road(player.getUUID(),point(from),point(to),true);var input=GraphStorage.writeSegment(draft);
            input.putUUID("DraftId",UUID.randomUUID());input.putBoolean("ManualQueue",true);input.putString("RampExit",mode.exit().name());input.putString("RampEntry",mode.entry().name());input.putString("RampConnection","DIRECTIONAL");
            input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,store.graph.versionOf(from.host().edge().id()),from.host().edge().alignment())));
            input.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,store.graph.versionOf(to.host().edge().id()),to.host().edge().alignment())));
            var client=input.copy();
            for(int attempt=0;attempt<8;attempt++){
                route=EditorServer.rampRoute(player,store,draft,input);if(!input.contains("RampDraft"))break;
                for(long key:input.getLongArray("SurveyChunks"))level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            }
            h.assertTrue(!input.contains("RampDraft"),"内侧匝道勘测没有完成");load(level,route);
            separatedPoint=route.stream().flatMap(r->r.curve().samples(.25).stream()).max(Comparator.comparingDouble(p->Math.abs(p.y()-base.y()))).orElseThrow();
            h.assertTrue(Math.abs(separatedPoint.y()-base.y())>=5.5,"内侧匝道没有形成独立跨车道的高度层");
            var controls=input.getList("RampGeneratedVia",Tag.TAG_COMPOUND);h.assertTrue(!controls.isEmpty(),"内侧自动引段没有返回可编辑控制点");
            for(var value:controls){var p=GraphStorage.point((CompoundTag)value);h.assertTrue(route.stream().anyMatch(r->r.start().position().distance(p)<1e-7||r.end().position().distance(p)<1e-7),"内侧预览点不是实际节点XYZ");}
            var reply=new CompoundTag();EditorServer.prepareRoute(player,store,route,input,reply);h.assertTrue(reply.getBoolean("Queued"),"内侧匝道未进入后台施工");
            job=store.jobs.command(player,store,command(reply.getUUID("JobId"),"pause"),new CompoundTag());
            var retry=new CompoundTag();h.assertTrue(store.jobs.reuseDraft(player,store,client,retry)&&retry.getUUID("JobId").equals(job.id),"内侧自动控制点使重复预览丢失原任务");
            job.paused=false;job.buildWhenClear=false;job.speed=ConstructionJobs.Speed.FAST;stage=0;progress("prepare_requested");
        }
        void tick(){
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            if(job.phase!=lastLoggedPhase||h.getTick()-lastLoggedTick>=200)progress("progress");
            h.assertTrue(!job.paused,"内侧后台规划/安装失败 "+mode+" / "+job.phase+": "+job.message);
            if(stage==0){
                h.assertTrue(owned().equals(original),"内侧预览提前改变了主路");if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                var change=job.previewChange();load(level,change.before());load(level,change.after());
                var after=EditorServer.validateChange(player,store,change);var before=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();
                rawBefore=new HashMap<>();for(var delta:BakedRoadDecks.plan(player,store,change,before,after))rawBefore.put(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));
                for(var delta:job.deltas())rawBefore.put(delta.pos(),TerrainEdits.State.raw(level,delta.pos()));
                store.jobs.command(player,store,command(job.id,"build"),new CompoundTag());stage=1;progress("build_requested");
            }else if(stage==1&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(job.steps.size()>1&&job.applied==job.steps.size(),"内侧匝道未安装全部施工分段");checkTransferred();walk();
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(job.id),"内侧匝道未合并为一次撤销");
                store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=2;progress("undo_requested");
            }else if(stage==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(owned().equals(original)&&store.terrain.equals(terrainBefore),"内侧撤销未恢复完整主路和地形所有权");
                for(var entry:rawBefore.entrySet()){h.assertTrue(TerrainEdits.State.raw(level,entry.getKey()).equals(entry.getValue()),"内侧撤销遗漏原生方块 "+entry.getKey());restoredBlocks++;}
                var p=separatedPoint;h.assertTrue(store.spatial.collisionShapes(level,new AABB(p.x()-.15,p.y()-.1,p.z()-.15,p.x()+.15,p.y()+.1,p.z()+.15)).isEmpty(),"内侧撤销留下跨层碰撞");
                var undo=hostInstall.reverse();load(level,undo.before());EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
                h.assertTrue(owned().isEmpty(),"内侧测试主路未清理");finished=true;release.run();
                progress("complete");
                System.out.println("FIX14_INNER_WORLD mode="+mode+" parts="+job.steps.size()+" prepared=true transferred=true neighbor_preserved=true build=true collision=true undo=true structure=AUTO work_sections=54 walk_steps="+walkSteps+" restored_blocks="+restoredBlocks+" strict=true");h.succeed();
            }
        }
        void checkTransferred(){
            var target=mode.innerStart()?from:to;var hosts=owned().values().stream().filter(r->r.edge().alignment().equals(target.host().edge().alignment())).toList();load(level,hosts);
            var faces=new ArrayList<RoadEnvelope.Deck>();for(var host:hosts){faces.addAll(store.spatial.solid(host.edge().id()));
                var neighbour=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals("f2")).findFirst().orElseThrow();
                for(var row:store.spatial.ribbon(host.edge().id()).stations())h.assertTrue(Math.abs(row.at(neighbour.center()-2).distance(row.at(neighbour.center()+2))-4)<1e-6,"内侧移交挤坏相邻f2车道宽度");
            }
            var anchor=point(target);var selected=mode.innerStart()?anchor.add(new Point3(8,0,0)):anchor.add(new Point3(0,0,-8));
            var neighbour=mode.innerStart()?selected.add(new Point3(0,0,4)):selected.add(new Point3(-4,0,0));
            h.assertTrue(!paved(faces,selected),"选中内侧车道的旧平路面未实际移交");h.assertTrue(paved(faces,neighbour),"移交错误删除相邻通行车道");
            h.assertTrue(!nativePaved(level,selected),"原生碰撞方块仍保留已移交车道的旧路面高度");
            h.assertTrue(nativePaved(level,neighbour),"相邻通行车道的原生路面碰撞被删除");
        }
        void walk(){
            load(level,route);var pig=Objects.requireNonNull(EntityType.PIG.create(level));var expected=new RoadSurfaceSupport(store.spatial);
            var start=route.get(0).start().position();pig.setPos(start.x(),start.y()+1,start.z());
            try{
                pig.move(MoverType.SELF,new Vec3(0,-2,0));h.assertTrue(pig.onGround(),"内侧匝道起点未落地");
                for(var road:route){var path=road.ribbon();int count=(int)Math.ceil(path.length()/.25);
                    for(int i=1;i<=count;i++){
                        var p=path.station(path.length()*i/count).center();double support=expected.top(pig,p);
                        pig.move(MoverType.SELF,new Vec3(p.x()-pig.getX(),-.15,p.z()-pig.getZ()));pig.move(MoverType.SELF,new Vec3(0,-.25,0));walkSteps++;
                        h.assertTrue(Math.hypot(pig.getX()-p.x(),pig.getZ()-p.z())<1e-5&&pig.onGround()&&Math.abs(pig.getY()-support)<RoadSurfaceSupport.HEIGHT_ERROR,"内侧实际引段行走受阻 "+mode+" expected="+p+" surface="+support+" actual="+pig.position());
                    }
                }
            }finally{pig.discard();}
        }
    }
    private InnerRampWorldTests(){}
}
