package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class StationSignalTests {
    public static RoadJunctions.Hub crossing(ServerPlayer p,double x,double y,double z){
        var store=GraphStorage.in(p.serverLevel());
        for(var arm:List.of(JunctionWorldTests.street(p.getUUID(),x-18,y,z,x+18,y,z),JunctionWorldTests.street(p.getUUID(),x,y,z-18,x,y,z+18)))
            EditorServer.finish(p,EditorServer.candidate(p,store,SpatialRoads.Geometry.of(arm)),store,new CompoundTag());
        return store.spatial.hubs().stream().filter(h->h.node().position().distance(new Point3(x,y,z))<.01).findFirst().orElseThrow();
    }
    private static CompoundTag select(GraphStorage store,Collection<UUID> ids,String op){
        var t=new CompoundTag();var list=new ListTag();for(var id:ids){var i=new CompoundTag();i.putUUID("Id",id);i.putLong("Version",store.graph.versionOf(id));list.add(i);}
        t.put("Selected",list);t.putString("Op",op);return t;
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void signalTimingAndUndo(GameTestHelper h){
        var level=h.getLevel();var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRStation"));var base=h.absolutePos(new BlockPos(8,71,8));
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;p.moveTo(x,y,z);
        var hub=crossing(p,x,y,z);var store=GraphStorage.in(level);
        var arms=TrafficSignals.approaches(hub,store.graph::segment);var mounts=new HashMap<UUID,TrafficSignals.Mount>();
        h.assertTrue(!hub.node().signals().enabled()&&arms.size()==4,"新路口默认信号或入口错误");
        for(int i=0;i<4;i++)mounts.put(TrafficSignals.port(arms.get(i)),new TrafficSignals.Mount(i%2,123));
        var t=select(store,hub.cuts().keySet(),"signal");t.putUUID("Node",hub.node().id());
        t.put("Signal",GraphStorage.signals(new TrafficSignals(true,5,2,1,-1,mounts)));
        var change=EditorServer.changes(p,store,t);var g=EditorServer.validateChange(p,store,change);change=TerrainEdits.prepare(p,store,change,g);
        h.assertTrue(!store.graph.node(hub.node().id()).signals().enabled(),"预览提前启用信号");
        EditorServer.applyChange(p,store,store.graph.revision(),change,g);store.history.record(p.getUUID(),change);EditorServer.checkpoint(p,change);
        var restored=GraphStorage.read(store.save(new CompoundTag()));var clock=restored.graph.node(hub.node().id()).signals();
        var port=TrafficSignals.port(arms.get(0));var next=TrafficSignals.port(arms.get(1));
        h.assertTrue(clock.state(port,20)==1&&clock.state(port,119)==1&&clock.state(port,120)==2&&clock.state(port,160)==0&&clock.state(next,179)==0&&clock.state(next,180)==1&&clock.state(port,-300)==1,"绿黄全红或跨周期偏移错误");
        h.assertTrue(clock.mounts().get(port).meters()!=123&&Math.abs(hub.cuts().get(arms.get(0).segment().edge().id())+.3-clock.mounts().get(port).meters())<1e-7,"灯杆未按服务端入口定位");
        h.assertTrue(g.stream().flatMap(v->TrafficSignals.heads(v.segment(),v.ribbon()).stream()).count()==4,"没有生成四个灯头");
        var undo=store.history.pending(p.getUUID(),true);EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        h.assertTrue(!store.graph.node(hub.node().id()).signals().enabled(),"撤销配时失败");h.succeed();
    }
    private static void loadFixtureChunks(ServerPlayer player,List<RoadGraph.Segment> roads){
        var chunks=new HashSet<Long>();
        for(var road:roads)chunks.addAll(SpatialRoads.Geometry.of(road).chunks());
        for(long key:chunks)player.serverLevel().getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
    }
    private static void applyFixture(ServerPlayer player,GraphStorage store,EditHistory.Change proposed){
        // A moved mast can reach a diagonal chunk outside both original road ribbons.
        loadFixtureChunks(player,proposed.after());
        var plan=EditorServer.planStructures(player.serverLevel(),store,proposed);
        var geometry=EditorServer.validateChange(player,store,plan);
        var change=TerrainEdits.prepare(player,store,plan,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);
        store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);
    }
    public static void enableSmokeLights(ServerPlayer player,RoadJunctions.Hub hub){
        var store=GraphStorage.in(player.serverLevel());
        var arms=TrafficSignals.approaches(hub,store.graph::segment);var mounts=new HashMap<UUID,TrafficSignals.Mount>();
        for(int i=0;i<arms.size();i++)mounts.put(TrafficSignals.port(arms.get(i)),new TrafficSignals.Mount(i,12));
        var configure=select(store,hub.cuts().keySet(),"signal");configure.putUUID("Node",hub.node().id());
        configure.put("Signal",GraphStorage.signals(new TrafficSignals(true,12,2,1,-3,mounts)));
        applyFixture(player,store,EditorServer.changes(player,store,configure));
    }
    private static CompoundTag editFixture(GraphStorage store,RoadJunctions.Hub hub,JunctionFurniture.Key key,JunctionFurniture.Edit edit){
        var t=select(store,hub.cuts().keySet(),"junctionFixture");t.putUUID("Node",hub.node().id());
        t.putUUID("Port",key.port());t.putInt("Slot",key.slot());t.put("Edit",GraphStorage.fixtureEdit(edit));
        return t;
    }
    private static JunctionFurniture.Sign sign(GraphStorage store,UUID node,JunctionFurniture.Key key){
        return store.spatial.hub(node).furniture().stream().filter(item->item.key().equals(key)).findFirst().orElseThrow();
    }
    @GameTest(template="flat_plot",timeoutTicks=650)
    public static void selectHideMoveAndRestoreJunctionFixtures(GameTestHelper h){
        var level=h.getLevel();var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRFixture"));
        var base=h.absolutePos(new BlockPos(8,112,8)).offset(2400,0,-2400);player.moveTo(base.getX()+.5,base.getY(),base.getZ()+.5);
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)level.getChunk((base.getX()>>4)+x,(base.getZ()>>4)+z);
        var hub=crossing(player,player.getX(),player.getY(),player.getZ());var store=GraphStorage.in(level);var node=hub.node().id();
        var original=hub.furniture().stream().filter(s->s.key().slot()==JunctionFurniture.ROAD_NAME).findFirst().orElseThrow();
        var shift=new Point3(32,.5,32);var key=original.key();
        var hidden=new JunctionFurniture.Edit(shift,true,Map.of("road/main","西河路","road/sub","West River Road"));
        var plan=EditorServer.changes(player,store,editFixture(store,hub,key,hidden));
        h.assertTrue(!sign(store,node,key).edit().hidden(),"预览提前隐藏了标牌");
        applyFixture(player,store,plan);
        var saved=GraphStorage.read(store.save(new CompoundTag()));var ghost=sign(saved,node,key);var savedHub=saved.spatial.hub(node);
        h.assertTrue(ghost.edit().equals(hidden)&&ghost.foot().distance(original.foot().add(shift))<1e-7&&!ghost.parts().isEmpty(),"隐藏标牌失去位置、编辑模型或文字");
        h.assertTrue(Collections.disjoint(ghost.parts(),savedHub.boards())&&Collections.disjoint(ghost.faces(),savedHub.signs())&&savedHub.labels().stream().noneMatch(l->l.text().equals("西河路")),"隐藏标牌仍有碰撞、面片或可见文字");
        var undo=store.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));store.history.applied(player.getUUID(),true);EditorServer.checkpoint(player,undo);
        h.assertTrue(sign(store,node,key).foot().equals(original.foot())&&!sign(store,node,key).edit().hidden(),"撤销标牌编辑失败");
        var redo=store.history.pending(player.getUUID(),false);EditorServer.applyChange(player,store,store.graph.revision(),redo,EditorServer.validateChange(player,store,redo));store.history.applied(player.getUUID(),false);EditorServer.checkpoint(player,redo);
        var shown=new JunctionFurniture.Edit(shift,false,hidden.words());
        applyFixture(player,store,EditorServer.changes(player,store,editFixture(store,hub,key,shown)));
        h.assertTrue(store.spatial.hub(node).labels().stream().filter(l->l.text().equals("西河路")).count()==2,"恢复标牌后双面文字错误");
        var movedFoot=sign(store,node,key).foot().add(new Point3(0,1,0));
        h.assertTrue(!store.spatial.collisionShapes(level,new net.minecraft.world.phys.AABB(BlockPos.containing(movedFoot.x(),movedFoot.y(),movedFoot.z()))).isEmpty(),"标牌移出道路区块后没有碰撞");
        long remoteChunk=net.minecraft.world.level.ChunkPos.asLong(net.minecraft.util.Mth.floor(movedFoot.x())>>4,net.minecraft.util.Mth.floor(movedFoot.z())>>4);
        h.assertTrue(store.spatial.in(remoteChunk).containsAll(hub.cuts().keySet())&&hub.cuts().keySet().stream().allMatch(id->store.spatial.trackingChunks(store.spatial.get(id)).contains(remoteChunk)),"远端区块观察者没有收到完整路口");
        enableSmokeLights(player,store.spatial.hub(node));
        var road=store.graph.segment(original.road());var lamp=TrafficSignals.heads(road,road.ribbon()).get(0);
        var moved=new JunctionFurniture.Edit(new Point3(.2,0,.15),false,Map.of());
        applyFixture(player,store,EditorServer.changes(player,store,editFixture(store,hub,lamp.key(),moved)));
        var reread=GraphStorage.read(store.save(new CompoundTag()));var next=reread.graph.segment(original.road());
        var head=TrafficSignals.heads(next,next.ribbon()).stream().filter(v->v.key().equals(lamp.key())).findFirst().orElseThrow();
        h.assertTrue(head.origin().distance(lamp.origin().add(moved.offset()))<1e-7&&head.pole().a().distance(lamp.pole().a().add(moved.offset()))<1e-7&&head.clock().equals(lamp.clock()),"被拖动灯头、灯柱或相位时长不匹配");
        h.assertTrue(sign(reread,node,key).edit().equals(shown),"调整配时或信号灯位置丢失了标牌");
        h.succeed();
    }
    public static RoadJunctions.Hub buildWideSignals(ServerPlayer player,Point3 center){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        double x=center.x(),y=center.y(),z=center.z();
        var bands=new ArrayList<CrossSection.Band>(CrossSection.TWO_LANE.bands());
        bands.add(0,new CrossSection.Band("walkL",CrossSection.Kind.WALK,CrossSection.Flow.NONE,10,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("walkR",CrossSection.Kind.WALK,CrossSection.Flow.NONE,10,.15,"minecraft:smooth_stone"));
        var profile=new CrossSection("wide_sidewalk_signal",1,bands);
        for(var street:List.of(JunctionWorldTests.street(player.getUUID(),x-45,y,z,x+45,y,z),JunctionWorldTests.street(player.getUUID(),x,y,z-45,x,y,z+45))){
            var road=new RoadGraph.Segment(street.start(),street.end(),street.edge().withProfile(profile));
            for(long chunk:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            EditorServer.finish(player,EditorServer.candidate(player,store,SpatialRoads.Geometry.of(road)),store,new CompoundTag());
        }
        var hub=store.spatial.hubs().stream().filter(v->v.node().position().distance(center)<.01).findFirst().orElseThrow();
        enableSmokeLights(player,hub);
        return store.spatial.hub(hub.node().id());
    }
    @GameTest(templateNamespace="sr_crossing",template="flat_plot",timeoutTicks=800)
    public static void wideSidewalkSignalsAndLegacyEdits(GameTestHelper h){
        var level=h.getLevel();var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRCurb"));
        var base=h.absolutePos(new BlockPos(0,0,0)).offset(1232,0,3248);
        double x=base.getX()+.5,y=level.getMinBuildHeight()+4,z=base.getZ()+.5;
        player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);player.moveTo(x,y,z);
        var store=GraphStorage.in(level);
        var center=new Point3(x,y,z);
        var hub=buildWideSignals(player,center);
        var profile=store.graph.segment(hub.cuts().keySet().iterator().next()).edge().profile();
        var arms=TrafficSignals.approaches(hub,store.graph::segment);
        for(var arm:arms){
            var head=TrafficSignals.heads(arm.segment(),arm.ribbon()).stream().filter(v->v.kind()==TrafficSignals.HeadKind.VEHICLE).findFirst().orElseThrow();
            var delta=head.pole().a().sub(center);double along=-(delta.x()*arm.x()+delta.z()*arm.z()),across=Math.abs(delta.z()*arm.x()-delta.x()*arm.z());
            h.assertTrue(Math.abs(along-profile.width()/2-.65)<.02&&Math.abs(across-CrossSection.TWO_LANE.width()/2-.70)<.02&&Math.abs(delta.y())<.02,
                    "宽人行道灯柱未落在斑马线路口侧路缘 "+along+" / "+across+" / "+delta.y());
        }
        var masts=new HashMap<UUID,Point3>();var walks=new ArrayList<TrafficSignals.Head>();
        for(var arm:arms)for(var head:TrafficSignals.heads(arm.segment(),arm.ribbon())){
            if(head.kind()==TrafficSignals.HeadKind.VEHICLE)masts.put(head.port(),head.pole().a());
            if(head.kind()==TrafficSignals.HeadKind.PEDESTRIAN){
                walks.add(head);
                var delta=head.pole().a().sub(center);double along=delta.x()*arm.x()+delta.z()*arm.z();
                double end=JunctionMarkings.crossingEnd(arm.segment(),arm.starts(),hub.cuts().get(arm.segment().edge().id()));
                h.assertTrue(along<end-4-.19||along>end+.19,"灯柱侵入行人过街通道");
            }
        }
        var shared=walks.stream().filter(w->!w.pole().solid()).toList();
        h.assertTrue(!shared.isEmpty()&&shared.stream().allMatch(w->masts.values().stream().anyMatch(foot->foot.distance(w.pole().a())<1e-6)),"共杆灯头没有落在实际机动车灯杆上");
        var port=TrafficSignals.port(arms.get(0));var key=new JunctionFurniture.Key(port,JunctionFurniture.VEHICLE);
        var moved=new JunctionFurniture.Edit(new Point3(.1,0,.1),false,Map.of());
        applyFixture(player,store,EditorServer.changes(player,store,editFixture(store,hub,key,moved)));
        var walkPort=TrafficSignals.port(arms.get(1));var walkKey=new JunctionFurniture.Key(walkPort,JunctionFurniture.WALK_FIRST);
        var ped=TrafficSignals.heads(arms.get(1).segment(),arms.get(1).ribbon()).stream().filter(head->head.key().equals(walkKey)).findFirst().orElseThrow();
        var direction=ped.pole().a().sub(center);var walkEdit=new JunctionFurniture.Edit(new Point3(Math.copySign(3,direction.x()),0,Math.copySign(3,direction.z())),false,Map.of());
        applyFixture(player,store,EditorServer.changes(player,store,editFixture(store,hub,walkKey,walkEdit)));
        var saved=store.save(new CompoundTag());var id=hub.node().id();
        // Previous versions stored the default foot at the outer edge; use those coordinates for both moved and automatic masts.
        for(var edge:saved.getList("Edges",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)edge;String field=t.getUUID("From").equals(id)?"StartSignal":t.getUUID("To").equals(id)?"EndSignal":null;
            if(field==null)continue;
            for(var raw:t.getCompound(field).getList("Mounts",Tag.TAG_COMPOUND)){
                var mast=((CompoundTag)raw).getCompound("MastFoot");var foot=GraphStorage.point(mast);
                ((CompoundTag)raw).put("MastFoot",GraphStorage.point(foot.add(new Point3(-6,0,Math.copySign(10,foot.z())))));
            }
        }
        var legacy=GraphStorage.read(saved);var old=legacy.graph.node(id);
        loadFixtureChunks(player,hub.cuts().keySet().stream().map(legacy.graph::segment).toList());
        var reconfigure=select(legacy,hub.cuts().keySet(),"signal");reconfigure.putUUID("Node",id);
        var clock=old.signals();reconfigure.put("Signal",GraphStorage.signals(new TrafficSignals(true,25,3,2,4,clock.mounts())));
        var plan=EditorServer.changes(player,legacy,reconfigure);EditorServer.validateChange(player,legacy,plan);
        var updated=plan.after().stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end())).filter(n->n.id().equals(id)).findFirst().orElseThrow();
        for(var arm:arms){
            var p=TrafficSignals.port(arm);
            var expected=p.equals(port)?old.signals().mounts().get(p):store.graph.node(id).signals().mounts().get(p);
            var actual=updated.signals().mounts().get(p);
            var prior=expected.installation();var fitted=actual.installation();
            h.assertTrue(fitted.head().equals(prior.head())&&fitted.foot().equals(prior.foot())&&actual.phase()==expected.phase()
                    &&actual.meters()==expected.meters()&&actual.crossing()==expected.crossing()&&actual.leftLanes().equals(expected.leftLanes()),"已有路口重设后机动车灯杆或配时错误 "+p);
            h.assertTrue(fitted.pedestrians().size()==prior.pedestrians().size(),"丢失人行灯");
            for(int i=0;i<prior.pedestrians().size();i++){
                var was=prior.pedestrians().get(i);var now=fitted.pedestrians().get(i);
                if(!p.equals(walkPort)&&!p.equals(port)&&port.equals(was.mastPort())){
                    h.assertTrue(!now.shared()&&now.front().equals(was.front())&&now.foot().distance(was.foot())<1.25,"已迁走的灯杆仍承载自动人行灯");
                }else h.assertTrue(now.equals(was),"重设时改变了原有人行灯 "+p+" "+was+" "+now);
            }
        }
        h.assertTrue(updated.furniture().get(key).equals(moved)&&updated.furniture().get(walkKey).equals(walkEdit)&&updated.signals().green()==25&&old.signals().green()==12,"手动位移、配时或预览隔离丢失");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void editExistingRampSign(GameTestHelper h){
        var level=h.getLevel();var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRFork"));
        var base=h.absolutePos(new BlockPos(0,96,0)).offset(-2256,0,2256);
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;player.moveTo(x,y,z);
        var store=GraphStorage.in(level);int lane=0;
        for(var kind:List.of(Gantries.Kind.FORK,Gantries.Kind.EXIT,Gantries.Kind.JUNCTION,Gantries.Kind.SIGN)){
            double roadZ=z+lane++*32;
            var road=JunctionWorldTests.street(player.getUUID(),x,y,roadZ,x+24,y,roadZ);
            var anchor=new Point3(x+12,y,roadZ+(kind==Gantries.Kind.FORK?12:0));
            var original=new Gantries.Gantry(UUID.randomUUID(),anchor,kind==Gantries.Kind.FORK?2.5:6,kind,false,"外环","Outer Ring",120);
            if(kind!=Gantries.Kind.SIGN)original=original.withRoutes(List.of(GuideSigns.THROUGH,new GuideSigns.Branch("branch",1,GuideSigns.Form.DIRECT,"")));
            if(kind==Gantries.Kind.FORK)original=original.withPost(anchor,new Gantries.ForkPost(0,1,false));
            road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(original)));
            var geometry=SpatialRoads.Geometry.of(road);
            for(long chunk:geometry.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            EditorServer.finish(player,EditorServer.candidate(player,store,geometry),store,new CompoundTag());
            var id=road.edge().id();var request=select(store,List.of(id),kind==Gantries.Kind.SIGN?"gantry":"rampSign");
            request.putUUID("FixtureId",original.id());
            if(kind==Gantries.Kind.SIGN){
                request.putString("Kind","SIGN");request.putDouble("Height",6);request.putDouble("Visible",120);request.putDouble("Station",12);
                request.putString("MainText","滨江大道");request.putString("SubText","Riverside Avenue");
                applyFixture(player,store,EditorServer.changes(player,store,request));var reloaded=GraphStorage.read(store.save(new CompoundTag())).graph.segment(id);
                var words=Gantries.inscriptions(reloaded.edge().gantries().get(0),reloaded.ribbon(),reloaded.edge().profile());
                h.assertTrue(words.stream().anyMatch(w->w.text().equals("滨江大道"))&&words.stream().anyMatch(w->w.text().equals("Riverside Avenue")),"普通龙门架双语文字未保存");continue;
            }
            var shift=new Point3(2,.1,.15);
            request.put("Shift",GraphStorage.point(shift));request.putBoolean("Hidden",true);
            request.put("Legends",GraphStorage.guideLegends(Map.of("branch",GuideSigns.Legend.EMPTY.with(GuideSigns.Field.MAIN,"北出口"))));
            applyFixture(player,store,EditorServer.changes(player,store,request));
            var saved=GraphStorage.read(store.save(new CompoundTag())).graph.segment(id);var sign=saved.edge().gantries().get(0);
            h.assertTrue(Gantries.hidden(sign)&&sign.anchor().distance(anchor.add(shift))<1e-7&&sign.routes().equals(original.routes()),kind+" 匝道标牌隐藏、拖动或分支读档错误");
            h.assertTrue(Gantries.frameParts(sign,saved.ribbon(),saved.edge().profile(),false).isEmpty()&&Gantries.symbols(sign,saved.ribbon(),saved.edge().profile()).isEmpty()&&Gantries.inscriptions(sign,saved.ribbon(),saved.edge().profile()).isEmpty(),kind+" 隐藏标牌仍有符号或文字");
            var show=select(store,List.of(id),"rampSign");show.putUUID("FixtureId",original.id());show.put("Shift",GraphStorage.point(new Point3(0,0,0)));
            show.put("Legends",GraphStorage.guideLegends(sign.legends()));
            applyFixture(player,store,EditorServer.changes(player,store,show));var restored=store.graph.segment(id);var visible=restored.edge().gantries().get(0);
            h.assertTrue(!Gantries.frameParts(visible,restored.ribbon(),restored.edge().profile(),false).isEmpty()&&Gantries.inscriptions(visible,restored.ribbon(),restored.edge().profile()).stream().anyMatch(v->v.text().equals("北出口")),kind+" 恢复后缺少新文字或实体");
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void standaloneStationAndPort(GameTestHelper h){
        var level=h.getLevel();var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRStation"));var base=h.absolutePos(new BlockPos(4,95,3));
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;p.moveTo(x,y,z);
        var store=GraphStorage.in(level);var axis=JunctionWorldTests.street(p.getUUID(),x,y,z,x+160,y,z);
        var roads=TollStation.plan(axis,TollStation.Config.DEFAULT);var core=roads.get(1);var profile=core.edge().profile();
        h.assertTrue(Math.abs(core.ribbon().length()-28)<.001&&profile.bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR&&b.width()==5).count()==3,"核心长度、通道宽或数量错误");
        var a=roads.get(0);var path=a.ribbon();
        h.assertTrue(Math.abs(path.station(0).at(4.5).z()-z-4.5)<.001&&Math.abs(path.station(path.length()).at(4.5).z()-z-profile.width()/2)<.001,"收费站过渡段未与接口和核心同宽");
        var furniture=TollFurniture.build(core,core.ribbon());h.assertTrue(furniture.signs().stream().filter(s->s.text().equals("ETC")).count()==1&&furniture.signs().stream().filter(s->s.text().equals("人工")).count()==2,"收费通道类型和文字错误");
        double left=-profile.width()/2;for(var band:profile.bands()){
            double right=left+band.width();
            if(band.kind()==CrossSection.Kind.MOTOR){
                var center=core.ribbon().station(14).center();
                for(var part:furniture.parts())if(part.solid()&&part.a().y()-y<6-1e-6)
                    for(var face:part.collision())h.assertTrue(face.heights(center.x()-5.9,z+left+.002,center.x()+5.9,z+right-.002)==null,"收费设施侵入 5 m 净宽");
            }
            left=right;
        }
        for(long chunk:ConstructionJobs.chunks(level.getWorldBorder(),List.of(),roads))
            level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
        var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);var geometry=EditorServer.validateChange(p,store,change);
        EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);var port=roads.get(2).end();
        var next=JunctionWorldTests.street(p.getUUID(),x+160,y,z,x+180,y,z);var c=next.curve();
        var connected=new RoadGraph.Segment(port,next.end(),new RoadGraph.Edge(next.edge().id(),p.getUUID(),port.id(),next.end().id(),c.out(),c.in(),roads.get(2).edge().profile(),5,RoadGraph.Structure.AUTO));
        for(long chunk:SpatialRoads.Geometry.of(connected).chunks())
            level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
        EditorServer.finish(p,EditorServer.candidate(p,store,SpatialRoads.Geometry.of(connected)),store,new CompoundTag());
        var saved=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(saved.spatial.incident(port.id()).size()==2&&saved.graph.segment(core.edge().id()).equals(core),"先建站后接路或存档重载失败");
        var del=EditorServer.changes(p,store,select(store,List.of(core.edge().id()),"delete"));
        h.assertTrue(del.before().size()==3,"选中收费核心拆除时未包含完整站区");h.succeed();
    }
    private record RailLayer(RoadFixtures.Surface material,int color,double width,double height,double base){}
    private static Set<RailLayer> railLayers(List<RoadFixtures.Part> parts,Point3 edge,int side){
        var result=new HashSet<RailLayer>();
        for(var p:parts){
            if(p.a().x()>=edge.x()||p.b().x()<=edge.x())continue;
            double fraction=(edge.x()-p.a().x())/(p.b().x()-p.a().x());
            var cut=p.a().mix(p.b(),fraction);
            if(Math.abs(cut.z()-edge.z()+side*.21)>.001||cut.y()-edge.y()>1.4)continue;
            result.add(new RailLayer(p.surface(),p.color(),p.width(),p.height(),Math.rint((cut.y()-edge.y())*1000)/1000));
        }
        return result;
    }
    @GameTest(template="flat_plot")
    public static void elevatedTollRailMatchesConnectingRoad(GameTestHelper h){
        var axis=JunctionWorldTests.street(UUID.randomUUID(),0,72,0,180,72,0);
        var config=TollStation.Config.DEFAULT;
        var e=axis.edge();
        var bridge=new RoadGraph.Segment(axis.start(),axis.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),
                e.out(),e.in(),config.section(TollStation.Zone.A),5,RoadGraph.Structure.ELEVATED));
        var normal=RoadFixtures.generate(bridge,bridge.ribbon());
        for(int side:new int[]{-1,1}){
            var reference=railLayers(normal,bridge.ribbon().station(10.37).at(side*bridge.edge().profile().width()/2),side);
            h.assertTrue(reference.size()==3&&reference.stream().filter(l->l.material()==RoadFixtures.Surface.METAL).count()==2,
                    "普通高架护栏应有混凝土基座和两层金属横杆");
            for(var road:TollStation.plan(bridge,config)){
                var path=road.ribbon();var parts=RoadFixtures.generate(road,path);double half=road.edge().profile().width()/2;
                for(double distance:List.of(.13,path.length()*.497,path.length()-.13)){
                    var edge=path.station(distance).at(side*half);
                    h.assertTrue(railLayers(parts,edge,side).equals(reference),"收费站接缝、渐宽段或核心的护栏与连接道路不一致");
                }
                h.assertTrue(parts.stream().anyMatch(p->p.solid()&&p.visible()&&p.surface()==RoadFixtures.Surface.METAL&&
                        p.a().equals(p.b())&&p.width()==.13&&p.a().z()*side>half-.5),"收费站外缘缺少金属立柱");
                h.assertTrue(parts.stream().noneMatch(p->p.color()==0xffadafa8),"收费站旧的实心矮墙仍在");
            }
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=600)
    public static void inlineCurvedStationBypassAndUndo(GameTestHelper h){
        var level=h.getLevel();var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRInline"));
        var base=h.absolutePos(new BlockPos(0,150,0)).offset(3072,0,-3072);double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;player.moveTo(x,y,z);
        var road=inlineHost(player,x,y,z);var store=GraphStorage.in(level);var edge=road.edge();
        var bands=edge.profile().bands();var gate=edge.gantries().get(0);var path=road.ribbon();
        var cfg=InlineStation.defaults(road);
        var t=select(store,List.of(edge.id()),"inlineToll");t.put("Toll",GraphStorage.toll(cfg));
        t.putDouble("Station",9);
        try{EditorServer.changes(player,store,t);throw new AssertionError("不足长度也允许插站");}catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("站区"),expected.getMessage());}
        t.putDouble("Station",path.length()/2);
        var change=EditorServer.changes(player,store,t);
        for(long key:ConstructionJobs.chunks(level.getWorldBorder(),change.before(),change.after()))
            level.getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        var geometry=EditorServer.validateChange(player,store,change);
        change=TerrainEdits.prepare(player,store,change,geometry);
        h.assertTrue(store.graph.segment(edge.id()).equals(road)&&change.after().size()==5,"预览提前改写原路或缺段");
        var pieces=change.after();var a=pieces.get(0);var b=pieces.get(4);var core=pieces.get(2);
        h.assertTrue(a.start().equals(road.start())&&b.end().equals(road.end())&&a.edge().startPort().equals(edge.startPort())&&b.edge().endPort().equals(edge.endPort())
            &&a.edge().gantries().equals(List.of(gate))&&b.edge().alignment().equals(edge.alignment()),"站外连接或门架丢失");
        for(var s:pieces){
            for(int j=0;j<=24;j++){
                var point=s.curve().at(j/24.);double at=Gantries.project(path,point);
                h.assertTrue(point.distance(path.station(at).center())<.04,"弯道路面偏离原始曲线");
            }
            var deck=s.ribbon();var profile=s.edge().profile();
            for(int j=0;j<=8;j++){
                var at=deck.station(j/8.*deck.length());double low=-profile.width()/2,high=-low;
                h.assertTrue(Math.abs(at.at(low).distance(at.at(low+2.5))-2.5)<1e-6&&Math.abs(at.at(high).distance(at.at(high-2.1))-2.1)<1e-6,"慢行绕行通道在渐变处变宽或变窄");
            }
            h.assertTrue(profile.bands().get(0).equals(bands.get(0))&&profile.bands().get(profile.bands().size()-1).equals(bands.get(bands.size()-1)),"慢行通道材质、标高或方向丢失");
        }
        var roof=TollFurniture.build(core,core.ribbon()).parts().stream().filter(v->v.color()==0xff52616a).toList();
        h.assertTrue(roof.size()==2&&roof.stream().allMatch(v->Math.abs(v.b().sub(v.a()).x()*v.up().x()+v.b().sub(v.a()).y()*v.up().y()+v.b().sub(v.a()).z()*v.up().z())<1e-6),"弯坡上的站棚发生扭曲");
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);
        var saved=GraphStorage.read(store.save(new CompoundTag()));h.assertTrue(saved.graph.segment(core.edge().id()).equals(core),"插站重读不一致");
        var refit=select(store,List.of(core.edge().id()),"refitToll");
        var modified=new TollStation.Config("滨河新站",cfg.twoWay(),cfg.reverse(),cfg.left(),cfg.highway(),
            new TollStation.Direction(1,1,1,0),cfg.backward(),cfg.charged(),cfg.lane(),cfg.passage(),7);
        refit.put("Toll",GraphStorage.toll(modified));var revision=EditorServer.changes(player,store,refit);
        h.assertTrue(revision.after().size()==3&&revision.after().stream().allMatch(s->s.edge().toll().config().equals(modified)),"改名或 ETC 设置没有应用至所有三段");
        h.assertTrue(revision.after().stream().allMatch(s->store.graph.segment(s.edge().id()).curve().equals(s.curve())),"修改收费门架改变了站区曲线");
        var wrong=new TollStation.Config("错误接口",true,false,false,false,new TollStation.Direction(2,2,1,0),cfg.backward(),3,4,4,6);
        refit.put("Toll",GraphStorage.toll(wrong));try{EditorServer.changes(player,store,refit);throw new AssertionError("路内站允许覆盖接入道路的车道数");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("接口"),expected.getMessage());}
        var undo=store.history.pending(player.getUUID(),true);EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
        h.assertTrue(store.graph.segment(road.edge().id()).equals(road)&&store.graph.segment(core.edge().id())==null,"撤销没有还原原路");h.succeed();
    }
    public static RoadGraph.Segment inlineHost(ServerPlayer player,double x,double y,double z){
        var seed=JunctionWorldTests.street(player.getUUID(),x-100,y,z,x+100,y+6,z);var old=seed.edge();
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("pedestrian",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2.5,.18,"minecraft:bricks"));
        bands.addAll(CrossSection.TWO_LANE.bands());
        bands.add(new CrossSection.Band("bicycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2.1,.08,"minecraft:stone"));
        var section=new CrossSection("river_avenue",1,bands);
        var curve=new RoadCurve(seed.start().position(),new Point3(x-53,y+1.2,z+23),new Point3(x+44,y+4.7,z+14),seed.end().position());
        var path=RoadRibbon.of(curve);var gate=new Gantries.Gantry(UUID.randomUUID(),path.station(9).center(),5.6,Gantries.Kind.SIGN,false,"旧路标牌","",128);
        var edge=new RoadGraph.Edge(old.id(),old.owner(),old.start(),old.end(),curve.out(),curve.in(),section,5,RoadGraph.Structure.AUTO,
            old.rail(),old.leftBoundary(),old.rightBoundary(),true,old.startPort(),old.endPort(),0,List.of(gate));
        var road=new RoadGraph.Segment(seed.start(),seed.end(),edge);var store=GraphStorage.in(player.serverLevel());
        var add=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road));
        for(long key:ConstructionJobs.chunks(player.serverLevel().getWorldBorder(),add.before(),add.after()))
            player.serverLevel().getChunk(net.minecraft.world.level.ChunkPos.getX(key),net.minecraft.world.level.ChunkPos.getZ(key));
        EditorServer.applyChange(player,store,store.graph.revision(),add,EditorServer.validateChange(player,store,add));EditorServer.checkpoint(player,add);
        return road;
    }
    private StationSignalTests(){}
}

