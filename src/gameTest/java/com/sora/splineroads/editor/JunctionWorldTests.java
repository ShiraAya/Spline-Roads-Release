package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class JunctionWorldTests {
    static RoadGraph.Segment street(UUID owner,double x,double y,double z,double toX,double toY,double toZ){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(toX,toY,toZ));
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.AUTO));
    }
    @GameTest(template="slope_plot")
    public static void nodeMoveKeepsPaintJoinedOnShortArm(GameTestHelper h){
        var center=h.absolutePos(new BlockPos(4,40,4));
        var owner=UUID.randomUUID();
        double x=center.getX()+.5,y=center.getY(),z=center.getZ()+.5;
        var left=street(owner,x-3,y,z-.75,x,y,z);
        var right=street(owner,x,y,z,x+22,y,z);
        right=right.reshaped(left.end(),right.end(),right.edge().out(),right.edge().in());
        var next=left.end().moved(left.end().position().add(new Point3(.1,0,-.25)));
        var shift=next.position().sub(left.end().position());
        left=left.reshaped(left.start(),next,left.edge().out(),left.edge().in().add(shift));
        right=right.reshaped(next,right.end(),right.edge().out().add(shift),right.edge().in());
        var index=new SpatialRoads();index.install(left);index.install(right);
        for(int pass=0;pass<2;pass++){
            var a=index.ribbon(left.edge().id());var b=index.ribbon(right.edge().id());
            var outgoing=RoadPaint.strips(left,left.ribbon(),a).stream().filter(v->v.b().length()==a.length()).toList();
            var incoming=RoadPaint.strips(right,right.ribbon(),b).stream().filter(v->v.a().length()==0).toList();
            h.assertTrue(outgoing.size()>=4&&incoming.size()==outgoing.size(),"missing yellow/white stripes");
            for(var line:outgoing){
                var match=incoming.stream().filter(v->v.left()==line.left()&&v.right()==line.right()).findFirst().orElseThrow();
                for(double offset:new double[]{line.left(),line.right()})
                    h.assertTrue(line.b().at(offset).distance(match.a().at(offset))<1e-6,"moved-node marking split at "+offset);
            }
            // Reload in reverse order. Both sides must derive the same miter from their untrimmed mate.
            index=new SpatialRoads();index.install(GraphStorage.readSegment(GraphStorage.writeSegment(right)));
            index.install(GraphStorage.readSegment(GraphStorage.writeSegment(left)));
        }
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void ordinaryRoadMakesThreeToSixWayJunction(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(3,193,9));
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRSixWay"));
        double x=pos.getX()+.5,y=pos.getY(),z=pos.getZ()+.5;p.moveTo(x,y,z);
        sixWay(p,x,y,z);
        var store=GraphStorage.in(level);var all=store.graph.edges().stream().filter(e->e.owner().equals(p.getUUID())).map(e->store.graph.segment(e.id())).toList();
        var cleanup=TerrainEdits.prepare(p,store,new EditHistory.Change(UUID.randomUUID(),all,List.of()),List.of());EditorServer.applyChange(p,store,store.graph.revision(),cleanup,List.of());EditorServer.checkpoint(p,cleanup);h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void bareBranchRebakesBothSidewalkLandings(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(BlockPos.ZERO);var owner=UUID.randomUUID();
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(owner,"SRWalkLanding"));
        var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(pos.getX()+30000.5,-60,pos.getZ()+12600.5),Map.of(),null,TrafficSignals.NONE,false,true);
        player.moveTo(center.position().x(),center.position().y(),center.position().z());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var west=FourthRoundTests.arm(center,-38,0,owner,profile);var east=FourthRoundTests.arm(center,38,0,owner,profile);
        var branch=FourthRoundTests.arm(center,0,38,owner,CrossSection.TWO_LANE);var store=GraphStorage.in(level);
        FourthRoundTests.commit(player,store,List.of(),List.of(west,east));
        FourthRoundTests.commit(player,store,List.of(),List.of(branch));
        var hub=store.spatial.hub(center.id());var samples=new ArrayList<Point3>();
        for(var road:List.of(west,east)){
            var ribbon=road.ribbon();var portal=ribbon.station(hub.cuts().get(road.edge().id())+.35);
            samples.add(portal.at(Math.copySign(profile.width()/2-1.5,portal.rightZ())));
        }
        for(int pass=0;pass<2;pass++){
            for(var site:samples){
                var cell=BlockPos.containing(site.x(),site.y()+.01,site.z());
                var height=level.getBlockState(cell).getCollisionShape(level,cell).toAabbs().stream()
                        .filter(box->site.x()-cell.getX()>=box.minX&&site.x()-cell.getX()<box.maxX
                                &&site.z()-cell.getZ()>=box.minZ&&site.z()-cell.getZ()<box.maxZ)
                        .mapToDouble(box->box.maxY).max().orElse(0);
                h.assertTrue(height>.05&&height<.25,"支路施工或单选支路编辑未重铺两侧坡口 "+site+" height="+height);
                if(pass==0)level.setBlock(cell,com.sora.splineroads.RoadCollisionBlocks.FLAT.get().defaultBlockState()
                        .setValue(com.sora.splineroads.RoadCollisionBlocks.SLICE,7),2);
            }
            if(pass==0){
                var old=store.graph.segment(branch.edge().id());var named=old.edge().withProfile(old.edge().profile().withRoadName("支路"));
                FourthRoundTests.commit(player,store,List.of(old),List.of(new RoadGraph.Segment(old.start(),old.end(),named)));
            }
        }
        FourthRoundTests.commit(player,store,List.of(store.graph.segment(west.edge().id()),store.graph.segment(east.edge().id()),store.graph.segment(branch.edge().id())),List.of());
        h.succeed();
    }
    public static RoadJunctions.Hub sixWay(net.minecraft.server.level.ServerPlayer p,double x,double y,double z){
        var level=p.serverLevel();var pos=BlockPos.containing(x,y,z);var store=GraphStorage.in(level);var owner=p.getUUID();
        var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
        bands.add(new CrossSection.Band("footway",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:bricks"));
        var footway=new CrossSection("walk",1,bands);
        var main=street(owner,x-48,y,z,x+48,y,z);
        main=new RoadGraph.Segment(main.start(),main.end(),new RoadGraph.Edge(main.edge().id(),owner,main.start().id(),main.end().id(),main.edge().out(),main.edge().in(),footway,5,RoadGraph.Structure.AUTO));
        for(int cx=(pos.getX()-54)>>4;cx<=(pos.getX()+54)>>4;cx++)for(int cz=(pos.getZ()-54)>>4;cz<=(pos.getZ()+54)>>4;cz++)level.getChunk(cx,cz);
        EditorServer.finish(p,EditorServer.candidate(p,store,SpatialRoads.Geometry.of(main)),store,new CompoundTag());
        RoadJunctions.Hub latest=null;int degree=2;
        for(var branch:List.of(street(owner,x,y,z+2,x,y,z+46),street(owner,x,y,z-45,x,y,z),
            street(owner,x,y,z,x+36,y,z+36),street(owner,x-36,y,z-36,x,y,z))){
            var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(branch));degree++;
            if(plan.junctions().size()!=1)throw new IllegalStateException("缺少 "+degree+" 向路口预览");
            var hub=plan.junctions().get(0);
            if(hub.cuts().size()!=degree||hub.turns().size()!=degree*(degree-1))throw new IllegalStateException("路口未重算全部入口和转向");
            var required=EnumSet.of(JunctionMarkings.Kind.STOP,JunctionMarkings.Kind.ARROW,JunctionMarkings.Kind.CROSSWALK);
            var observed=EnumSet.noneOf(JunctionMarkings.Kind.class);
            for(var patch:hub.paint())if(required.contains(patch.kind())){
                observed.add(patch.kind());
                if(List.of(patch.a(),patch.b(),patch.c(),patch.d()).stream().anyMatch(vertex->Math.abs(vertex.y()-y)>1e-6))
                    throw new IllegalStateException("标线偏离路面高度："+patch.kind());
            }
            if(!observed.equals(required))throw new IllegalStateException("停止线、箭头、人行横道不完整："+observed);
            latest=hub;
            EditorServer.finish(p,plan,store,new CompoundTag());
        }
        var mounts=new HashMap<UUID,TrafficSignals.Mount>();
        for(var arm:TrafficSignals.approaches(latest,store.graph::segment)){
            var port=TrafficSignals.port(arm);var lanes=new HashSet<String>();
            if(TrafficSignals.slowPath(arm.segment().edge().profile()))for(var turn:latest.turns())
                if(turn.key().from().equals(port)&&turn.movement().equals("左转"))lanes.add(turn.key().lane());
            mounts.put(port,new TrafficSignals.Mount(mounts.size()%3,1,true,lanes));
        }
        var input=new CompoundTag();input.putString("Op","signal");input.putUUID("Node",latest.node().id());
        input.put("Signal",GraphStorage.signals(new TrafficSignals(true,7,2,1,0,mounts)));
        var selection=new net.minecraft.nbt.ListTag();for(var id:latest.cuts().keySet()){
            var item=new CompoundTag();item.putUUID("Id",id);item.putLong("Version",store.graph.versionOf(id));selection.add(item);
        }
        input.put("Selected",selection);var change=EditorServer.changes(p,store,input);var geometry=EditorServer.validateChange(p,store,change);
        change=TerrainEdits.prepare(p,store,change,geometry);EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);
        var heads=change.after().stream().flatMap(s->TrafficSignals.heads(s,s.ribbon()).stream()).toList();
        if(heads.stream().filter(h->h.kind()==TrafficSignals.HeadKind.PEDESTRIAN).count()!=4||heads.stream().filter(h->h.kind()==TrafficSignals.HeadKind.LEFT).count()!=2)
            throw new IllegalStateException("六向路口的行人或左转灯头数错误");
        return latest;
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void circularRoadCommitsAndUndoesTogether(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(12,43,9));
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRArc"));
        p.moveTo(base.getX(),base.getY(),base.getZ());var store=GraphStorage.in(level);
        var main=street(p.getUUID(),base.getX()-8,base.getY(),base.getZ(),base.getX()+8,base.getY(),base.getZ());
        var through=new Point3(base.getX(),base.getY()+1,base.getZ()+8);
        var route=CircularRoute.segments(main,CircularRoute.through(main.start().position(),through,main.end().position()));
        var reply=new CompoundTag();EditorServer.prepareRoute(p,store,route,new CompoundTag(),reply);
        h.assertTrue(reply.getList("Crossings",10).isEmpty()&&reply.getString("Text").contains("1 条道路"),"圆弧内部被报告为路口或多条道路");
        h.assertTrue(reply.hasUUID("Token"),"已加载的小圆弧未获得统一预览");
        var commit=EditorNetwork.message("commit");commit.putUUID("Token",reply.getUUID("Token"));
        var signed=EditorServer.takeCandidate(p,commit.getUUID("Token"));EditorServer.finish(p,signed,store,new CompoundTag());
        var undo=store.history.pending(p.getUUID(),true);h.assertTrue(undo.before().size()==route.size(),"圆弧未归并为一次历史操作");
        EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void onlyOwnerOrServerOperatorMaySplit(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(14,29,12));
        var users=level.getServer().getPlayerList();
        var owner=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RoadOwner"));
        var builder=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RoadOperator"));
        var graph=GraphStorage.in(level);double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        owner.moveTo(x,y,z);builder.moveTo(x,y,z);
        var old=street(owner.getUUID(),x-12,y,z,x+12,y,z);var proposed=SpatialRoads.Geometry.of(street(builder.getUUID(),x,y,z-12,x,y,z+12));
        EditorServer.finish(owner,EditorServer.candidate(owner,graph,SpatialRoads.Geometry.of(old)),graph,new CompoundTag());
        old=graph.graph.segment(old.edge().id());
        try{
            try{EditorServer.candidate(builder,graph,proposed);h.fail("普通玩家跨越他人道路获得预览");}
            catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("所有者"),"错误原因不是所有权");}
            users.op(builder.getGameProfile());var plan=EditorServer.candidate(builder,graph,proposed);users.deop(builder.getGameProfile());
            try{EditorServer.finish(builder,plan,graph,new CompoundTag());h.fail("OP 被撤销后仍提交了旧预览");}
            catch(IllegalArgumentException expected){h.assertTrue(graph.graph.segment(old.edge().id()).equals(old),"权限失败改变了原路");}
            users.op(builder.getGameProfile());var valid=EditorServer.candidate(builder,graph,proposed);
            EditorServer.finish(builder,valid,graph,new CompoundTag());
            h.assertTrue(valid.change().after().stream().filter(s->s.edge().owner().equals(owner.getUUID())).count()==2,"原主路拆分丢失所有者");
            h.assertTrue(valid.change().after().stream().filter(s->s.edge().owner().equals(builder.getUUID())).count()==2,"新路所有者错误");
            var undo=graph.history.pending(builder.getUUID(),true);
            EditorServer.applyChange(builder,graph,graph.graph.revision(),undo,EditorServer.validateChange(builder,graph,undo));EditorServer.checkpoint(builder,undo);
            h.assertTrue(old.equals(graph.graph.segment(old.edge().id())),"管理员撤销后没有恢复旧对象");
        }finally{users.deop(builder.getGameProfile());}
        graph.graph.remove(graph.graph.revision(),old.edge().id(),owner.getUUID());graph.spatial.remove(old.edge().id());h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void crossingCommitAndUndo(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(17,19,6));
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRJunction"));
        p.moveTo(base.getX(),base.getY(),base.getZ());var store=GraphStorage.in(level);
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        for(int i=-14;i<=14;i++)for(int k=-14;k<=14;k++)for(int j=-2;j<=6;j++)level.setBlock(base.offset(i,j,k),Blocks.AIR.defaultBlockState(),2);
        var east=street(p.getUUID(),x-12,y,z,x+12,y,z);var north=street(p.getUUID(),x,y,z-12,x,y,z+12);
        var first=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(east));EditorServer.finish(p,first,store,new CompoundTag());
        east=store.graph.segment(east.edge().id());
        var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(north));
        h.assertTrue(plan.junctions().size()==1&&plan.junctions().get(0).turns().size()==12,"四向路口应有十二组默认转向");
        h.assertTrue(store.graph.segment(east.edge().id()).equals(east)&&store.graph.segment(north.edge().id())==null,"预览修改了既有道路");
        h.assertTrue(plan.change().before().size()==1&&plan.after().size()==4,"交点没有拆分为四条可编辑道路");
        EditorServer.finish(p,plan,store,new CompoundTag());
        var hub=plan.junctions().get(0);
        h.assertTrue(store.spatial.hubs().stream().anyMatch(v->v.node().id().equals(hub.node().id())),"实际装载缺少路口");
        var pig=EntityType.PIG.create(level);
        try{
            pig.setPos(x,y+2,z);pig.move(MoverType.SELF,new Vec3(0,-4,0));
            h.assertTrue(pig.onGround()&&Math.abs(pig.getY()-y)<1e-5,"路口中心未提供支撑");
            for(int i=0;i<36;i++){pig.move(MoverType.SELF,new Vec3(.25,-.08,0));h.assertTrue(pig.onGround()&&Math.abs(pig.getY()-y)<1e-5,"路口与道路衔接处断层");}
        }finally{pig.discard();}
        var restored=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(restored.graph.node(hub.node().id())!=null&&restored.spatial.hubs().stream().anyMatch(v->v.node().id().equals(hub.node().id())&&v.turns().size()==12),"重载后拓扑不同");
        var undo=store.history.pending(p.getUUID(),true);
        EditorServer.applyChange(p,store,store.graph.revision(),undo,List.of(SpatialRoads.Geometry.of(east)));EditorServer.checkpoint(p,undo);
        h.assertTrue(store.graph.node(hub.node().id())==null&&east.equals(store.graph.segment(east.edge().id())),"撤销未恢复旧路的 ID 和完整几何");
        var high=street(p.getUUID(),x,y+5.35,z-12,x,y+5.35,z+12);
        h.assertTrue(EditorServer.candidate(p,store,SpatialRoads.Geometry.of(high)).junctions().isEmpty(),"净空足够的跨线桥不应连接");
        var low=street(p.getUUID(),x,y+4,z-12,x,y+4,z+12);
        try{EditorServer.candidate(p,store,SpatialRoads.Geometry.of(low));h.fail("净空不足的跨线桥通过");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("净空"),"错误原因应为净空");}
        store.graph.remove(store.graph.revision(),east.edge().id(),p.getUUID());store.spatial.remove(east.edge().id());h.succeed();
    }
}
