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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** The world height bounds force each of the automatic grade separation choices. */
@GameTestHolder("sr_surface_feedback") @PrefixGameTestTemplate(false)
public final class RampCrossingWorldTests {
    @GameTest(template="flat_plot",batch="ramp_crossing_above",timeoutTicks=1800)
    public static void automaticRampCrossesAboveRoadWhenBelowIsOutsideWorld(GameTestHelper h)throws Exception{exercise(h,false);}
    @GameTest(template="flat_plot",batch="ramp_crossing_below",timeoutTicks=1800)
    public static void automaticRampPassesBelowRoadWhenAboveIsOutsideWorld(GameTestHelper h)throws Exception{exercise(h,true);}

    private static void exercise(GameTestHelper h,boolean below)throws Exception{
        var key=net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation("splineroads","flat_interchange_test"));
        var level=Objects.requireNonNull(h.getLevel().getServer().getLevel(key));
        var origin=h.absolutePos(BlockPos.ZERO).offset(below?68000:66000,0,44000);
        var base=new Point3(origin.getX()+.5,below?level.getMaxBuildHeight()-10:level.getMinBuildHeight()+4.25,origin.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),below?"SRRampBelow":"SRRampAbove"));
        player.setGameMode(GameType.CREATIVE);player.moveTo(base.x(),base.y(),base.z());
        var field=net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");field.setAccessible(true);
        @SuppressWarnings("unchecked") var players=(Map<UUID,ServerPlayer>)field.get(level.getServer().getPlayerList());
        var previous=players.put(player.getUUID(),player);
        Runnable release=()->{if(previous==null)players.remove(player.getUUID());else players.put(player.getUUID(),previous);};
        var state=new Crossing(h,level,player,GraphStorage.in(level),base,below,release);
        try{state.prepare();}catch(RuntimeException|Error e){e.printStackTrace();release.run();throw e;}
        h.onEachTick(()->{
            if(state.finished)return;
            try{state.tick();}catch(RuntimeException|Error e){
                System.err.println("FIX14_CROSSING_WORLD failed direction="+(below?"below":"above")+" stage="+state.stage);e.printStackTrace();state.finished=true;release.run();throw e;
            }
        });
    }
    private static CrossSection profile(boolean ramp){
        var lanes=new ArrayList<CrossSection.Band>();
        if(!ramp)lanes.add(new CrossSection.Band("inner",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        lanes.add(new CrossSection.Band("outer",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        return new CrossSection(ramp?"world_cross_ramp":"world_cross_host",1,lanes,false,Map.of(),ramp?CrossSection.RoadClass.RAMP:CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
    }
    private static RoadGraph.Segment road(UUID owner,Point3 a,Point3 b,boolean ramp){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),owner,x.id(),y.id(),c.out(),c.in(),profile(ramp),5,ramp?RoadGraph.Structure.AUTO:RoadGraph.Structure.GROUND));
    }
    private static void load(ServerLevel level,Collection<RoadGraph.Segment> roads){
        for(var road:roads)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)level.getChunk(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
    }
    private static Point3 lane(RoadGraph.Segment road,double t){
        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals("outer")).findFirst().orElseThrow();
        return road.ribbon().station(road.ribbon().length()*t).at(lane.center());
    }
    private static CompoundTag command(UUID id,String op){var t=new CompoundTag();t.putUUID("JobId",id);t.putString("Op",op);return t;}

    private static final class Crossing {
        final GameTestHelper h;final ServerLevel level;final ServerPlayer player;final GraphStorage store;final Point3 base;
        final boolean below;final Runnable release;final List<EditHistory.Change> installed=new ArrayList<>();
        final Map<BlockPos,TerrainEdits.State> fixtureTerrain=new HashMap<>();
        Map<UUID,RoadGraph.Segment> original;Map<UUID,List<TerrainEdits.Delta>> terrainBefore;
        Map<BlockPos,TerrainEdits.State> rawBefore;RoadGraph.Segment crossed;List<RoadGraph.Segment> route;
        ConstructionJobs.Job job;Point3 crossingPoint;int stage,walkSteps;boolean finished;
        Crossing(GameTestHelper h,ServerLevel level,ServerPlayer player,GraphStorage store,Point3 base,boolean below,Runnable release){
            this.h=h;this.level=level;this.player=player;this.store=store;this.base=base;this.below=below;this.release=release;
        }
        Map<UUID,RoadGraph.Segment> owned(){
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var e:store.graph.edges())if(e.owner().equals(player.getUUID()))result.put(e.id(),store.graph.segment(e.id()));return result;
        }
        void stone(BlockPos at){
            level.getChunkAt(at);fixtureTerrain.putIfAbsent(at,TerrainEdits.State.raw(level,at));level.setBlock(at,Blocks.STONE.defaultBlockState(),2);
        }
        void install(RoadGraph.Segment road){
            load(level,List.of(road));
            if(below)for(var cell:SpatialRoads.Geometry.of(road).cells())stone(new BlockPos(cell.x(),(int)Math.floor(road.start().position().y())-1,cell.z()));
            var change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));
            load(level,change.after());var after=EditorServer.validateChange(player,store,change);change=TerrainEdits.prepare(player,store,change,after);
            EditorServer.applyChange(player,store,store.graph.revision(),change,after);EditorServer.checkpoint(player,change);installed.add(change);
        }
        void prepare(){
            if(below)for(int x=-160;x<=160;x++)for(int z=-8;z<=8;z++)stone(BlockPos.containing(base.x()+x,base.y()-10,base.z()+z));
            var from=road(player.getUUID(),base.add(new Point3(-240,0,0)),base.add(new Point3(-110,0,0)),false);
            var to=road(player.getUUID(),base.add(new Point3(110,0,0)),base.add(new Point3(240,0,0)),false);
            crossed=road(player.getUUID(),base.add(new Point3(0,below?2:0,-90)),base.add(new Point3(0,below?2:0,90)),false);
            install(from);install(to);install(crossed);
            from=store.graph.segment(from.edge().id());to=store.graph.segment(to.edge().id());crossed=store.graph.segment(crossed.edge().id());
            original=owned();terrainBefore=new HashMap<>(store.terrain);
            var draft=road(player.getUUID(),lane(from,.9),lane(to,.1),true);var input=GraphStorage.writeSegment(draft);
            input.putUUID("DraftId",UUID.randomUUID());input.putBoolean("ManualQueue",true);
            input.putString("RampExit","DIRECT");input.putString("RampEntry","DIRECT");input.putString("RampConnection","DIRECTIONAL");
            input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(from.edge().id(),"outer",0,store.graph.versionOf(from.edge().id()),from.edge().alignment())));
            input.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(to.edge().id(),"outer",0,store.graph.versionOf(to.edge().id()),to.edge().alignment())));
            for(int attempt=0;attempt<8;attempt++){
                route=EditorServer.rampRoute(player,store,draft,input);
                if(!input.contains("RampDraft"))break;
                for(long key:input.getLongArray("SurveyChunks"))level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            }
            h.assertTrue(!input.contains("RampDraft"),"避让路线的地形勘测未完成");load(level,route);
            crossingPoint=null;
            for(var segment:route){var c=segment.curve();if(c.start().x()>base.x()||c.end().x()<base.x())continue;
                double lo=0,hi=1;for(int i=0;i<60;i++){double mid=(lo+hi)/2;if(c.at(mid).x()<base.x())lo=mid;else hi=mid;}crossingPoint=c.at((lo+hi)/2);break;
            }
            h.assertTrue(crossingPoint!=null,"避让路线没有经过横向道路");
            double y=crossed.start().position().y();
            h.assertTrue(below?crossingPoint.y()<=y-5-RoadEnvelope.THICKNESS-.2:crossingPoint.y()>=y+5+RoadEnvelope.THICKNESS+.2,"自动纵断面没有按唯一可行方向避让: "+crossingPoint);
            var generated=input.getList("RampGeneratedVia",Tag.TAG_COMPOUND);h.assertTrue(!generated.isEmpty(),"自动避让没有返回可编辑的中间控制点");
            for(var value:generated){var point=GraphStorage.point((CompoundTag)value);h.assertTrue(route.stream().anyMatch(r->r.start().position().distance(point)<1e-7||r.end().position().distance(point)<1e-7),"预览控制点Y与实际拟合路线不一致");}
            var reply=new CompoundTag();EditorServer.prepareRoute(player,store,route,input,reply);h.assertTrue(reply.getBoolean("Queued"),"避让路线未进入指定的后台路径");
            job=store.jobs.command(player,store,command(reply.getUUID("JobId"),"pause"),new CompoundTag());job.paused=false;job.buildWhenClear=false;job.speed=ConstructionJobs.Speed.FAST;
        }
        void tick(){
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            ConstructionJobs.advance(level,store,player,job);TerrainJournal.finishQueued(level);
            h.assertTrue(!job.paused,"自动避让施工失败 "+(below?"below":"above")+" / "+job.phase+": "+job.message);
            if(stage==0){
                h.assertTrue(owned().equals(original),"避让预览提前修改了主路");if(job.phase!=ConstructionJobs.Phase.REVIEW)return;
                var change=job.previewChange();load(level,change.before());load(level,change.after());
                var before=change.before().stream().map(r->store.spatial.get(r.edge().id())).toList();var after=change.after().stream().map(SpatialRoads.Geometry::of).toList();
                rawBefore=new HashMap<>();
                for(var d:BakedRoadDecks.plan(player,store,change,before,after))rawBefore.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));
                for(var d:job.deltas())rawBefore.put(d.pos(),TerrainEdits.State.raw(level,d.pos()));
                store.jobs.command(player,store,command(job.id,"build"),new CompoundTag());stage=1;
            }else if(stage==1&&job.phase==ConstructionJobs.Phase.DONE){
                h.assertTrue(store.graph.segment(crossed.edge().id()).equals(crossed),"避让改变了无关的横向道路");
                h.assertTrue(job.steps.size()>1&&job.applied==job.steps.size(),"避让路线未实际经过分段安装");walk();
                h.assertTrue(store.history.pending(player.getUUID(),true).id().equals(job.id),"避让路线没有合并为一次撤销");store.jobs.replay(player,store,job.id,true,new CompoundTag());stage=2;
            }else if(stage==2&&job.phase==ConstructionJobs.Phase.CANCELLED){
                h.assertTrue(owned().equals(original)&&store.terrain.equals(terrainBefore),"避让撤销没有完整恢复主路和地形所有权");
                for(var e:rawBefore.entrySet())h.assertTrue(TerrainEdits.State.raw(level,e.getKey()).equals(e.getValue()),"避让撤销遗漏实际方块 "+e.getKey());
                var p=crossingPoint;var box=new AABB(p.x()-.2,p.y()-.1,p.z()-.2,p.x()+.2,p.y()+.1,p.z()+.2);h.assertTrue(store.spatial.collisionShapes(level,box).isEmpty(),"撤销后避让碰撞缓存未消失");
                for(int i=installed.size()-1;i>=0;i--){var undo=installed.get(i).reverse();load(level,undo.before());EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);}
                var restore=new ArrayList<TerrainEdits.Delta>();for(var e:fixtureTerrain.entrySet())restore.add(new TerrainEdits.Delta(e.getKey(),TerrainEdits.State.raw(level,e.getKey()),e.getValue()));TerrainEdits.write(level,restore);
                h.assertTrue(owned().isEmpty(),"避让测试主路未清理");finished=true;release.run();
                System.out.println("FIX14_CROSSING_WORLD direction="+(below?"below":"above")+" crossing_y="+crossingPoint.y()+" obstacle_y="+crossed.start().position().y()+" parts="+job.steps.size()+" walk_steps="+walkSteps+" restored_blocks="+rawBefore.size()+" automatic=true clearance=true build=true collision=true undo=true");h.succeed();
            }
        }
        void walk(){
            load(level,route);
            var pig=Objects.requireNonNull(EntityType.PIG.create(level));var p=route.get(0).start().position();pig.setPos(p.x(),p.y()+1,p.z());
            var expected=new RoadSurfaceSupport(store.spatial);
            try{
                pig.move(MoverType.SELF,new Vec3(0,-2,0));h.assertTrue(pig.onGround(),"避让路线起点没有支撑");
                for(var road:route){var path=road.ribbon();int steps=(int)Math.ceil(path.length()/.25);
                    for(int step=1;step<=steps;step++){
                        var point=path.station(path.length()*step/steps).center();
                        double support=expected.top(pig,point);
                        pig.move(MoverType.SELF,new Vec3(point.x()-pig.getX(),-.15,point.z()-pig.getZ()));pig.move(MoverType.SELF,new Vec3(0,-.25,0));walkSteps++;
                        h.assertTrue(Math.hypot(pig.getX()-point.x(),pig.getZ()-point.z())<1e-5&&pig.onGround()&&Math.abs(pig.getY()-support)<RoadSurfaceSupport.HEIGHT_ERROR,"实体经过自动纵坡时受阻或落空: expected="+point+" expected_surface="+support+" actual="+pig.position());
                    }
                }
            }finally{pig.discard();}
        }
    }
    private RampCrossingWorldTests(){}
}
