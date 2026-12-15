package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class FourthRoundTests {
    private static CrossSection profile(String key){
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(key)).findFirst().orElseThrow();
    }
    static RoadGraph.Segment arm(RoadGraph.Node origin,int x,int z,UUID owner,CrossSection section){
        var end=new RoadGraph.Node(UUID.randomUUID(),origin.position().add(new Point3(x,0,z)));
        var c=RoadCurve.line(origin.position(),end.position());
        return new RoadGraph.Segment(origin,end,new RoadGraph.Edge(UUID.randomUUID(),owner,origin.id(),end.id(),c.out(),c.in(),section,5,RoadGraph.Structure.GROUND));
    }
    private static ServerPlayer player(GameTestHelper h,RoadGraph.Node n){
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"FourthRound"));
        p.moveTo(n.position().x(),n.position().y(),n.position().z());return p;
    }
    private static RoadGraph.Node origin(GameTestHelper h,int shift){
        var p=h.absolutePos(new BlockPos(0,0,0));return new RoadGraph.Node(UUID.randomUUID(),new Point3(p.getX()+shift+.5,-60,p.getZ()+7400.5));
    }
    static EditHistory.Change commit(ServerPlayer p,GraphStorage store,List<RoadGraph.Segment> old,List<RoadGraph.Segment> after){
        var level=p.serverLevel();for(var s:after)for(long k:SpatialRoads.Geometry.of(s).chunks())level.getChunk(ChunkPos.getX(k),ChunkPos.getZ(k));
        var change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),old,after));
        var geometry=EditorServer.validateChange(p,store,change);change=TerrainEdits.prepare(p,store,change,geometry);
        EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);return change;
    }
    @GameTest(templateNamespace="sr_single_side",template="flat_plot",timeoutTicks=600)
    public static void oneSidedJunctionEditCycle(GameTestHelper h){
        var n=origin(h,28600);oneSideScene(player(h,n),n.position());h.succeed();
    }
    public static void oneSideScene(ServerPlayer player,Point3 center){
        var store=GraphStorage.in(player.serverLevel());var owner=player.getUUID();
        var west=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-70,0,0)));
        var main=arm(west,140,0,owner,profile("o6_green_walk"));
        var south=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(0,0,65)));
        var branch=arm(south,0,-65,owner,profile("o4_yellow_walk"));
        var chunks=new HashSet<Long>();
        for(var road:List.of(main,branch))for(var key:SpatialRoads.Geometry.of(road).chunks()){
            int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
            for(int x=cx-1;x<=cx+1;x++)for(int z=cz-1;z<=cz+1;z++)chunks.add(ChunkPos.asLong(x,z));
        }
        for(long key:chunks)player.serverLevel().getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
        commit(player,store,List.of(),List.of(main));
        var geometry=SpatialRoads.Geometry.of(branch);EditorServer.Candidate preview;
        while(true)try{
            preview=EditorServer.candidate(player,store,geometry,null,null,true);break;
        }catch(BuildWorkload.NeedsChunks wait){
            if(!chunks.add(wait.chunk))throw new IllegalStateException("单边预览中地形区块尚未就绪 "+new ChunkPos(wait.chunk),wait);
            player.serverLevel().getChunk(ChunkPos.getX(wait.chunk),ChunkPos.getZ(wait.chunk));
        }
        var junction=preview.junctions().stream().map(RoadJunctions.Hub::node).filter(n->n.position().distance(center)<.01).findFirst().orElseThrow();
        if(!junction.oneSide())throw new IllegalStateException("新建丁字口的预览未使用单边模式");
        EditorServer.finish(player,preview,store,new CompoundTag());
        for(int phase=0;phase<3;phase++){
            boolean single=phase!=1;
            if(phase!=0)try{
            var command=new CompoundTag();command.putString("Op","turn");command.putUUID("Node",junction.id());command.putBoolean("OneSide",single);
            var selected=new ListTag();
            for(var id:store.spatial.incident(junction.id())){
                var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
            }
            command.put("Selected",selected);
            var change=EditorServer.changes(player,store,command);commit(player,store,change.before(),change.after());
            }catch(RuntimeException e){throw new IllegalStateException("路口切换阶段 "+phase+" "+e.getMessage(),e);}
            var saved=GraphStorage.read(store.save(new CompoundTag()));var hub=saved.spatial.hub(junction.id());
            if(hub.node().oneSide()!=single)throw new IllegalStateException("重读后单边模式不符");
            long large=hub.boards().stream().filter(p->p.height()==6.73).count();
            long small=hub.boards().stream().filter(p->p.height()==2.13).count();
            if(large!=(single?2:3)||small!=large||!hub.labels().isEmpty()||hub.signs().isEmpty())
                throw new IllegalStateException("大小牌数量、留白或无字牌底板错误 "+large+"/"+small);
            if(!single){
                if(hub.turns().stream().noneMatch(t->t.movement().equals("左转")&&t.a().z()>center.z()&&t.b().z()<center.z()))
                    throw new IllegalStateException("恢复全向后支路不能左转穿过主路");
                continue;
            }
            var branchPort=branch.edge().endPort();
            var rightTurns=hub.turns().stream().filter(t->t.key().from().equals(branchPort)).toList();
            if(rightTurns.stream().map(t->t.key().lane()).distinct().count()!=2||rightTurns.stream().anyMatch(t->!t.movement().equals("右转")))
                throw new IllegalStateException("单边支路的两条进口未全部右转");
            if(hub.options().stream().anyMatch(t->!t.movement().equals("直行")&&!t.movement().equals("右转")
                    ||t.movement().equals("右转")&&(t.a().z()<center.z()||t.b().z()<center.z())))
                throw new IllegalStateException("单边路口存在穿越中央带的车道连接");
            var far=hub.turns().stream().filter(t->t.a().z()<center.z()&&t.b().z()<center.z()).toList();
            if(far.size()!=3||far.stream().anyMatch(t->!t.movement().equals("直行")))throw new IllegalStateException("对向三个车道应保留直行");
            if(hub.paint().stream().anyMatch(p->p.kind()==JunctionMarkings.Kind.CROSSWALK&&Math.abs(p.a().x()-p.d().x())>3.9))
                throw new IllegalStateException("单边路口主路中央带上仍有横向斑马线");
            for(int x:new int[]{-4,4}){
                var origin=center.add(new Point3(x,2,0));var down=new Point3(0,-1,0);
                if(hub.boards().stream().filter(p->p.surface()==RoadFixtures.Surface.LEAVES).flatMap(p->p.collision().stream())
                        .noneMatch(f->Double.isFinite(f.ray(origin,down))))throw new IllegalStateException("主路中央绿篱未贯通");
            }
            for(var id:hub.cuts().keySet()){
                var trunk=saved.graph.segment(id);
                if(!trunk.edge().alignment().equals(main.edge().alignment()))continue;
                boolean starts=trunk.start().id().equals(junction.id());var ribbon=trunk.ribbon();
                var foliage=java.util.stream.Stream.concat(saved.spatial.fixtures(id).stream(),hub.boards().stream())
                        .filter(p->p.surface()==RoadFixtures.Surface.LEAVES).flatMap(p->p.collision().stream()).toList();
                for(double shift:new double[]{-.17,-.08,-.01,.01,.08,.17}){
                    double d=hub.cuts().get(id)+shift;
                    var origin=ribbon.station(starts?d:ribbon.length()-d).center().add(new Point3(0,2,0));
                    if(foliage.stream().noneMatch(f->Double.isFinite(f.ray(origin,new Point3(0,-1,0)))))
                        throw new IllegalStateException("单边路口绿篱在主路拼缝处缺段 "+shift);
                }
            }
        }
        // Same edit operation as "道路属性 → 预览整路名称 → 确认变更", including an empty value.
        for(String name:List.of("南门路|SOUTH GATE","")){
            var input=new CompoundTag();input.putString("Op","roadName");input.putString("RoadName",name);
            var selected=new ListTag();
            for(var id:store.spatial.alignment(branch.edge().alignment())){
                var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
            }
            input.put("Selected",selected);var edit=EditorServer.changes(player,store,input);
            commit(player,store,edit.before(),edit.after());
            var loaded=GraphStorage.read(store.save(new CompoundTag()));
            var savedHub=loaded.spatial.hub(junction.id());
            var words=savedHub.labels().stream().map(Gantries.Inscription::text).toList();
            if(name.isEmpty()?!words.isEmpty():Collections.frequency(words,"南门路")!=3||Collections.frequency(words,"SOUTH GATE")!=3)
                throw new IllegalStateException("大小牌自填、双面显示、清空或重读错误 "+words);
            if(savedHub.signs().isEmpty())throw new IllegalStateException("清除牌面文字导致底板或箭头丢失");
        }
    }
    @GameTest(templateNamespace="sr_crossing",template="flat_plot",timeoutTicks=600)
    public static void pedestrianCrossesMedian(GameTestHelper h){
        var green=profile("o6_green_walk");
        var variants=List.of(profile("o4_rail_walk"),centralBand(green,CrossSection.Kind.MEDIAN),
                centralBand(green,CrossSection.Kind.NOISE_WALL),centralBand(green,CrossSection.Kind.PLANTING));
        for(boolean mixed:List.of(false,true)){
            var center=origin(h,mixed?26900:26600);var player=player(h,center);var store=GraphStorage.in(h.getLevel());
            var roads=new ArrayList<RoadGraph.Segment>();int index=0;
            for(int[] dir:new int[][]{{68,0},{0,68},{-68,0},{0,-68}})
                roads.add(arm(center,dir[0],dir[1],player.getUUID(),mixed?variants.get(index++):green));
            commit(player,store,List.of(),roads);
            var hub=store.spatial.hub(center.id());
            for(var road:roads){
                var direction=road.end().position().sub(center.position()).mul(1/road.ribbon().length());
                java.util.function.ToDoubleFunction<Point3> station=p->
                        (p.x()-center.position().x())*direction.x()+(p.z()-center.position().z())*direction.z();
                // Read the visible zebra geometry; a signal mount can move it away from the basic hub cut.
                var stripe=hub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.CROSSWALK)
                        .filter(p->station.applyAsDouble(p.a())>0)
                        .filter(p->Math.abs(station.applyAsDouble(p.a())-station.applyAsDouble(p.d()))>3.9).findFirst().orElseThrow();
                double first=station.applyAsDouble(stripe.a()),last=station.applyAsDouble(stripe.d());
                double low=Math.min(first,last),high=Math.max(first,last);
                for(double meter:new double[]{low+.36,(low+high)/2,high-.36})
                    crossOnFoot(h,road,road.ribbon().station(meter));
                var beyond=road.ribbon().station(high+9).center();
                var median=new net.minecraft.world.phys.AABB(beyond.x()-.4,beyond.y()+.25,beyond.z()-.4,
                        beyond.x()+.4,beyond.y()+1.8,beyond.z()+.4);
                h.assertTrue(h.getLevel().getBlockCollisions(null,median).iterator().hasNext(),
                        "过街带以外的中央设施丢失 "+road.edge().profile().id());
            }
            if(!mixed)checkSplitPassage(h,roads,hub);
        }
        h.succeed();
    }
    private static void checkSplitPassage(GameTestHelper h,List<RoadGraph.Segment> roads,RoadJunctions.Hub hub){
        var original=roads.get(0);double cut=hub.cuts().get(original.edge().id());
        var center=original.ribbon().station(cut+3.5).center();
        var light=new StreetLights.Site(center.add(new Point3(0,.3,0)),new Point3(0,0,1),1);
        var lit=new RoadGraph.Segment(original.start(),original.end(),original.edge().withStreetLights(List.of(light)));
        var pieces=RoadJunctions.splitAtMeters(lit,cut+3.5);var index=new SpatialRoads();
        for(var road:roads.subList(1,roads.size()))index.install(road);
        for(var piece:pieces)index.install(piece);
        for(var piece:pieces){
            var id=piece.edge().id();var path=index.ribbon(id);
            boolean near=piece.start().id().equals(original.start().id());
            h.assertTrue(path.dividerOpening(near?path.length()-.1:.1,0,0),"道路分段截断了斑马线的中央通道");
            h.assertTrue(index.get(id).presented().edge().streetLights().isEmpty(),"既有中央路灯挡住过街带");
        }
        for(var piece:pieces)index.remove(piece.edge().id());
    }
    private static CrossSection centralBand(CrossSection base,CrossSection.Kind kind){
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:base.bands())bands.add(b.kind()==CrossSection.Kind.PLANTING
                ?new CrossSection.Band(b.id(),kind,CrossSection.Flow.NONE,b.width(),.5,
                        kind==CrossSection.Kind.PLANTING?b.material():"minecraft:smooth_stone",
                        kind==CrossSection.Kind.PLANTING?CrossSection.Planting.OAK:CrossSection.Planting.NONE,8,false):b);
        return new CrossSection("walk_test_"+kind.name().toLowerCase(Locale.ROOT),1,bands).withLighting(base.lighting());
    }
    private static void crossOnFoot(GameTestHelper h,RoadGraph.Segment road,RoadRibbon.Station station){
        var level=h.getLevel();var walker=net.minecraft.world.entity.EntityType.VILLAGER.create(level);
        if(walker==null)throw new IllegalStateException("无法创建过街行人");
        var profile=road.edge().profile();double sidewalk=profile.width()/2-1;
        var start=station.at(-sidewalk);int steps=(int)Math.ceil(2*sidewalk/.2);
        try{
            walker.moveTo(start.x(),start.y()+1.5,start.z(),0,0);
            h.assertTrue(level.addFreshEntity(walker),"无法生成过街行人");
            walker.move(net.minecraft.world.entity.MoverType.SELF,new net.minecraft.world.phys.Vec3(0,-2,0));
            for(int i=1;i<=steps;i++){
                double lateral=-sidewalk+2*sidewalk*i/steps;var p=station.at(lateral);
                walker.move(net.minecraft.world.entity.MoverType.SELF,new net.minecraft.world.phys.Vec3(p.x()-walker.getX(),-.25,p.z()-walker.getZ()));
                if(Math.hypot(walker.getX()-p.x(),walker.getZ()-p.z())>.025||
                        Math.abs(lateral)<1&&Math.abs(walker.getY()-p.y())>.14)
                    throw new IllegalStateException("行人通过斑马线受阻 "+profile.id()+" 距节点 "+station.length()+" 横向 "+lateral+" 实际位置 "+walker.position());
            }
        }finally{walker.discard();}
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void fifthArmGreenMedianAndSidewalk(GameTestHelper h){
        var n=origin(h,6100);var p=player(h,n);var store=GraphStorage.in(h.getLevel());var section=profile("o6_green_walk");
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int[] dir:new int[][]{{65,0},{0,65},{-65,0},{0,-65}})roads.add(arm(n,dir[0],dir[1],p.getUUID(),section));
        commit(p,store,List.of(),roads);var fifth=arm(n,52,38,p.getUUID(),section);
        commit(p,store,List.of(),List.of(fifth));var hub=store.spatial.hub(n.id());
        h.assertTrue(hub!=null&&hub.cuts().size()==5&&hub.paint().stream().anyMatch(q->q.kind()==JunctionMarkings.Kind.WALK),"第五条斜接进口未建成");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void fiftyFourMeterSplitSlip(GameTestHelper h){
        var n=origin(h,6600);var p=player(h,n);var store=GraphStorage.in(h.getLevel());
        var all=new ArrayList<RoadGraph.Segment>();for(int[] dir:new int[][]{{54,0},{0,54},{-54,0},{0,-54}})
            all.addAll(RoadJunctions.splitAtMeters(arm(n,dir[0],dir[1],p.getUUID(),profile("o4_yellow")),24));
        commit(p,store,List.of(),all);
        var roads=store.spatial.incident(n.id()).stream().map(store.graph::segment).toList();var hub=store.spatial.hub(n.id());
        var hosts=new HashMap<UUID,RoadGraph.Segment>();
        try{
            SlipTurns.plan(hub,roads,SlipTurns.choices(hub,roads,false).get(0),false,p.getUUID(),
                id->store.spatial.incident(id).stream().map(store.graph::segment).toList(),hosts);
            throw new IllegalStateException("54 米接路应提示延长");
        }catch(IllegalArgumentException ex){h.assertTrue(ex.getMessage().contains("延长"),ex.getMessage());}
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=500)
    public static void extendedSplitSlip(GameTestHelper h){
        var n=origin(h,21600);var p=player(h,n);var store=GraphStorage.in(h.getLevel());
        var all=new ArrayList<RoadGraph.Segment>();
        for(int[] d:new int[][]{{108,0},{-108,0},{0,108}})
            all.addAll(RoadJunctions.splitAtMeters(arm(n,d[0],d[1],p.getUUID(),profile("o6_green")),24));
        commit(p,store,List.of(),all);
        var roads=store.spatial.incident(n.id()).stream().map(store.graph::segment).toList();var hub=store.spatial.hub(n.id());
        var hosts=new HashMap<UUID,RoadGraph.Segment>();
        var built=SlipTurns.plan(hub,roads,SlipTurns.choices(hub,roads,false).get(0),false,p.getUUID(),
            id->store.spatial.incident(id).stream().map(store.graph::segment).toList(),hosts,EditorServer.slipTerrain(h.getLevel(),false));
        h.assertTrue(built.stream().anyMatch(r->r.edge().profile().id().equals("slip_turn_right")),"延长后的分段接路未生成独立转向");
        commit(p,store,new ArrayList<>(hosts.values()),built);
        checkEditedSlipArrow(h,p,store,n,built);
        h.succeed();
    }
    private static void checkEditedSlipArrow(GameTestHelper h,ServerPlayer player,GraphStorage store,RoadGraph.Node n,List<RoadGraph.Segment> original){
        var hub=store.spatial.hub(n.id());
        var u=hub.turns().stream().filter(v->v.a().x()<n.position().x()-8&&v.movement().equals("掉头"))
                .min(Comparator.comparingDouble(v->Math.abs(v.a().z()-n.position().z()))).orElseThrow();
        var straight=hub.options().stream().filter(v->v.key().from().equals(u.key().from())&&v.key().lane().equals(u.key().lane())&&v.movement().equals("直行")).findFirst().orElseThrow();
        var request=new CompoundTag();request.putString("Op","turn");request.putUUID("Node",n.id());
        var selected=new ListTag();
        for(var id:store.spatial.incident(n.id())){
            var row=new CompoundTag();row.putUUID("Id",id);row.putLong("Version",store.graph.versionOf(id));selected.add(row);
        }
        request.put("Selected",selected);
        var edits=new ListTag();
        for(var turn:hub.turns())if(turn.key().from().equals(u.key().from())&&turn.key().lane().equals(u.key().lane())){
            var row=GraphStorage.turn(turn.key());row.putBoolean("Enabled",false);edits.add(row);
        }
        var enable=GraphStorage.turn(straight.key());enable.putBoolean("Enabled",true);edits.add(enable);request.put("Turns",edits);
        var change=EditorServer.changes(player,store,request);
        int curved=arrowVertices(original,u.a());
        int linear=arrowVertices(change.after(),u.a());
        h.assertTrue(curved>linear+5&&linear>=3,"内侧掉头箭头未重绘为直行箭头 "+curved+"/"+linear);
        commit(player,store,change.before(),change.after());
        var saved=GraphStorage.read(store.save(new CompoundTag()));
        var allowed=saved.spatial.hub(n.id()).turns().stream().filter(t->t.key().from().equals(u.key().from())&&t.key().lane().equals(u.key().lane())).toList();
        h.assertTrue(allowed.size()==1&&allowed.get(0).key().equals(straight.key()),"编辑后的独立转向进口规则在读档后丢失");
        var restored=change.after().stream().map(s->saved.graph.segment(s.edge().id())).toList();
        h.assertTrue(arrowVertices(restored,u.a())==linear,"编辑后的箭头在读档后丢失");
    }
    private static int arrowVertices(List<RoadGraph.Segment> roads,Point3 mouth){
        var ink=new HashSet<Point3>();
        for(var road:roads)for(var f:road.edge().form().faces())if(f.layer()==RoadForm.Layer.PAINT){
            for(var v:List.of(f.a(),f.b(),f.c())){
                var p=v.add(road.start().position());
                if(p.x()<mouth.x()-1&&p.x()>mouth.x()-24&&Math.abs(p.z()-mouth.z())<1.85)ink.add(p);
            }
        }
        return ink.size();
    }
    @GameTest(template="flat_plot",timeoutTicks=700)
    public static void twoAdjacentSlipTurnsSurviveSave(GameTestHelper h){
        var n=origin(h,22400);var p=player(h,n);var store=GraphStorage.in(h.getLevel());
        var center=BlockPos.containing(n.position().x(),n.position().y(),n.position().z());
        var soil=center.offset(8,-1,-60);var level=h.getLevel();
        level.getChunkAt(soil);
        level.setBlockAndUpdate(soil,Blocks.DIRT_PATH.defaultBlockState());
        // A village house stands next to the path where this slip joins the north arm.
        for(int x=10;x<=16;x++)for(int z=-69;z<=-57;z++)for(int y=0;y<4;y++)
            level.setBlock(center.offset(x,y,z),Blocks.COBBLESTONE.defaultBlockState(),2);
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int[] d:new int[][]{{108,0},{0,108},{-108,0},{0,-108}})roads.add(arm(n,d[0],d[1],p.getUUID(),profile("o6_green")));
        store.history.record(p.getUUID(),commit(p,store,List.of(),roads));
        List<RoadGraph.Segment> previous=List.of();UUID firstId=null;String nextFrom=null;
        for(int pass=0;pass<2;pass++){
            var current=store.spatial.incident(n.id()).stream().map(store.graph::segment).toList();
            var hub=store.spatial.hub(n.id());var choices=SlipTurns.choices(hub,current,false);
            var desired=nextFrom;
            var choice=desired==null?choices.get(0):choices.stream().filter(c->c.label().startsWith(desired+" →")).findFirst().orElseThrow();
            nextFrom=choice.label().split(" → ")[1];
            var hosts=new HashMap<UUID,RoadGraph.Segment>();
            var update=SlipTurns.plan(hub,current,choice,false,p.getUUID(),id->store.spatial.incident(id).stream().map(store.graph::segment).toList(),hosts,EditorServer.slipTerrain(h.getLevel(),false),previous);
            store.history.record(p.getUUID(),commit(p,store,new ArrayList<>(hosts.values()),update));
            previous=update.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).map(s->store.graph.segment(s.edge().id())).toList();
            if(pass==0)firstId=previous.get(0).edge().id();
        }
        var restored=GraphStorage.read(store.save(new net.minecraft.nbt.CompoundTag()));
        h.assertTrue(previous.size()==2&&restored.graph.segment(firstId)!=null,"相邻路角添加专用道后丢失原转向");
        for(var turn:previous){
            var saved=restored.graph.segment(turn.edge().id());
            h.assertTrue(saved!=null&&restored.spatial.incident(saved.start().socket().hostNode()).size()==2&&restored.spatial.incident(saved.end().socket().hostNode()).size()==2,"转向的进出接点未保存");
        }
        for(var turn:previous)for(var part:RoadFixtures.fixed(turn,turn.ribbon())){
            if(part.lining()==null||Math.abs(part.width()-RoadCut.WALL_WIDTH)>1e-7)continue;
            for(var face:part.collision())
                h.assertTrue(face.heights(soil.getX(),soil.getZ(),soil.getX()+1,soil.getZ()+1)==null,"主路车道内残留匝道挡墙");
        }
        h.assertTrue(level.getBlockState(soil).is(Blocks.DIRT),"未保留主路地基");
        for(int i=0;i<3;i++){
            var undo=store.history.pending(p.getUUID(),true);
            var geometry=EditorServer.validateChange(p,store,undo);
            var checked=TerrainEdits.prepare(p,store,undo,geometry);
            h.assertTrue(checked.next().equals(undo.next())&&checked.shared().equals(undo.shared()),"撤销时地形台账发生变化");
            EditorServer.applyChange(p,store,store.graph.revision(),undo,geometry);
            store.history.applied(p.getUUID(),true);EditorServer.checkpoint(p,undo);
        }
        h.assertTrue(level.getBlockState(soil).is(Blocks.DIRT_PATH),"撤销后未还原土径");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void bridgeSeatsInWidePlantedMedian(GameTestHelper h){
        var n=origin(h,7100);var p=player(h,n);var level=p.serverLevel();var store=GraphStorage.in(level);
        var center=n.position();var ground=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(0,0,-32)));
        var lower=arm(ground,0,64,p.getUUID(),profile("o6_green").withLighting(StreetLights.Config.OFF));
        commit(p,store,List.of(),List.of(lower));double pitch=profile("o2_yellow").bridge().span();
        var start=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-pitch/2,13,0)));
        var raw=arm(start,(int)Math.ceil(pitch),0,p.getUUID(),profile("o2_yellow").withLighting(StreetLights.Config.OFF));
        var edge=raw.edge();var road=new RoadGraph.Segment(start,raw.end(),new RoadGraph.Edge(edge.id(),p.getUUID(),edge.start(),edge.end(),edge.out(),edge.in(),edge.profile(),5,RoadGraph.Structure.ELEVATED));
        commit(p,store,List.of(),List.of(road));
        var piers=store.graph.segment(edge.id()).edge().supports().piers();
        h.assertTrue(piers.stream().anyMatch(s->Math.abs(s.soffit().x()-center.x())<.56),"宽三米的绿带未接到桥墩 "+piers);h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void autoDetectsSideCutWithoutRoof(GameTestHelper h){
        var n=origin(h,7600);var p=player(h,n);var level=p.serverLevel();var store=GraphStorage.in(level);
        var raw=JunctionWorldTests.street(p.getUUID(),n.position().x(),n.position().y(),n.position().z(),n.position().x()+28,n.position().y(),n.position().z());
        double half=raw.edge().profile().width()/2;var pos=new BlockPos.MutableBlockPos();var base=n.position();
        for(int x=(int)Math.floor(base.x());x<=Math.ceil(base.x()+28);x++)for(int z=(int)Math.floor(base.z()+half);z<=Math.ceil(base.z()+half+3);z++)
            for(int y=(int)base.y();y<base.y()+4;y++)level.setBlock(pos.set(x,y,z),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),2);
        for(long k:SpatialRoads.Geometry.of(raw).chunks())level.getChunk(ChunkPos.getX(k),ChunkPos.getZ(k));
        var planned=ExcavationSurvey.plan(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(raw))).after().get(0);
        var spans=planned.edge().excavation().spans();h.assertTrue(spans.stream().anyMatch(s->s.right()>3)&&spans.stream().noneMatch(RoadCut.Span::roof),"单侧边坡未生成开放式明挖");h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void raisedExitToFreeBridgeAndTunnel(GameTestHelper h){
        var original=origin(h,8150);
        // Preserve the raised mainline and 21 m descent, while keeping every positive endpoint inside the world.
        // The original -67 m tunnel endpoint was below this dimension's -64 m build floor.
        var n=original.moved(original.position().add(new Point3(0,7,0)));var player=player(h,n);var store=GraphStorage.in(h.getLevel());
        var first=new RoadGraph.Node(UUID.randomUUID(),n.position().add(new Point3(0,14,0)));
        var main=arm(first,75,0,player.getUUID(),profile("o2_yellow").withLighting(StreetLights.Config.OFF));
        commit(player,store,List.of(),List.of(main));var lane=LaneTapers.lanes(main.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
        var pos=main.ribbon().station(30).at(lane.center());var seed=new RoadGraph.Node(UUID.randomUUID(),pos);
        for(var type:List.of(RoadGraph.Structure.ELEVATED,RoadGraph.Structure.OPEN_CUT,RoadGraph.Structure.TUNNEL)){
            var end=new RoadGraph.Node(UUID.randomUUID(),pos.add(new Point3(195,type==RoadGraph.Structure.ELEVATED?0:-21,65)));
            var c=RoadCurve.line(pos,end.position());var raw=new RoadGraph.Segment(seed,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),seed.id(),end.id(),c.out(),c.in(),profile("r1"),5,type));
            var input=new CompoundTag();input.putBoolean("FreeRampPort",true);
            input.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(main.edge().id(),lane.id(),0,store.graph.versionOf(main.edge().id()),main.edge().alignment())));
            var route=EditorServer.rampRoute(player,store,raw,input.copy());
            h.assertTrue(route.size()>0&&route.stream().allMatch(s->s.edge().structure()==type)&&route.get(route.size()-1).end().position().distance(end.position())<.001,"单端匝道结构或标高未保留 "+type);
            h.assertTrue(route.stream().allMatch(s->s.start().position().y()>=h.getLevel().getMinBuildHeight()+RoadEnvelope.THICKNESS&&s.end().position().y()>=h.getLevel().getMinBuildHeight()+RoadEnvelope.THICKNESS),"有效单端匝道超出世界底部 "+type);
            if(type!=RoadGraph.Structure.ELEVATED){
                var invalidEnd=end.moved(new Point3(end.position().x(),original.position().y()+14-21,end.position().z()));
                var invalidCurve=RoadCurve.line(pos,invalidEnd.position());
                var invalid=new RoadGraph.Segment(seed,invalidEnd,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),seed.id(),invalidEnd.id(),invalidCurve.out(),invalidCurve.in(),profile("r1"),5,type));
                RoadEnvelope.Conflict rejected=null;
                try{EditorServer.rampRoute(player,store,invalid,input.copy());}catch(RoadEnvelope.Conflict expected){rejected=expected;}
                h.assertTrue(rejected!=null&&rejected.at.y()<h.getLevel().getMinBuildHeight(),"原始越界终点未被明确拒绝 "+type);
            }
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void unsupportedOutboardLampHasDeckBracket(GameTestHelper h){
        var center=origin(h,8500);var p=player(h,center);var level=h.getLevel();var store=GraphStorage.in(level);
        var start=center.moved(center.position().add(new Point3(0,4,0)));var road=arm(start,48,0,p.getUUID(),profile("o4_yellow"));
        for(long chunk:SpatialRoads.Geometry.of(road).chunks())level.getChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk));
        var change=EditorServer.planStructures(level,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));
        var lamps=change.after().get(0).edge().streetLights();
        h.assertTrue(!lamps.isEmpty()&&lamps.stream().allMatch(l->l.bracket()&&l.parts().stream().anyMatch(part->part.width()==.70&&Math.abs(part.a().y()+.47-l.foot().y())<1e-7)),"普通道路外侧悬空路灯缺少嵌入桥面的支座");
        h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(change.after().get(0))).edge().streetLights().equals(lamps),"路灯支座存档后改变");
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=600)
    public static void ordinaryMedianAccessBothLevels(GameTestHelper h){
        var marker=origin(h,9000);var player=player(h,marker);var store=GraphStorage.in(h.getLevel());
        for(var type:List.of(RoadGraph.Structure.ELEVATED,RoadGraph.Structure.OPEN_CUT,RoadGraph.Structure.TUNNEL)){
            var at=marker.position().add(new Point3(-130,17,type.ordinal()*64));
            var link=ordinaryMedianScene(player,at,type);
            var saved=GraphStorage.writeSegment(link);
            h.assertTrue(GraphStorage.readSegment(saved).edge().form().equals(link.edge().form()),"重读后连接坡道改变");
        }
        h.succeed();
    }
    public static RoadGraph.Segment ordinaryMedianScene(ServerPlayer player,Point3 at,RoadGraph.Structure type){
        return ordinaryMedianScene(player,at,type,false);
    }
    public static RoadGraph.Segment ordinaryMedianScene(ServerPlayer player,Point3 at,RoadGraph.Structure type,boolean naturalTerrain){
        var store=GraphStorage.in(player.serverLevel());
        var start=new RoadGraph.Node(UUID.randomUUID(),at);
        var main=arm(start,305,0,player.getUUID(),profile("o6_green").withLighting(StreetLights.Config.OFF));
        var t=new RoadGraph.Node(UUID.randomUUID(),at.add(new Point3(220,type==RoadGraph.Structure.ELEVATED?10:-10,26)));
        var raw=arm(t,55,0,player.getUUID(),profile("o2_yellow").withLighting(StreetLights.Config.OFF));var e=raw.edge();
        var target=new RoadGraph.Segment(t,raw.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),5,type));
        var level=player.serverLevel();
        if(naturalTerrain){
            var ground=BlockPos.containing(at.x(),at.y()-1,at.z());
            if(!level.getBlockState(ground).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)||
                !level.getBlockState(ground.below(14)).is(net.minecraft.world.level.block.Blocks.STONE))
                throw new IllegalStateException("地道复测要求天然草地及足够厚的地下岩层");
        }else{
            var pos=new BlockPos.MutableBlockPos();
            for(int x=(int)Math.floor(at.x())-1;x<=Math.ceil(at.x()+306);x++)
                for(int z=(int)Math.floor(at.z())-16;z<=Math.ceil(at.z()+40);z++){
                    level.getChunk(x>>4,z>>4);
                    int depth=type==RoadGraph.Structure.ELEVATED?1:12;
                    for(int y=(int)at.y()-depth;y<(int)at.y();y++)
                        level.setBlock(pos.set(x,y,z),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),2);
                }
        }
        commit(player,store,List.of(),List.of(main));
        commit(player,store,List.of(),List.of(target));
        var input=new CompoundTag();input.putString("Op","drawnAccess");input.putUUID("Host",main.edge().id());input.putUUID("Target",target.edge().id());
        input.putDouble("Station",130);input.putLong("HostVersion",store.graph.versionOf(main.edge().id()));input.putLong("TargetVersion",store.graph.versionOf(target.edge().id()));input.putUUID("Endpoint",t.id());
        var landing=DrawnAccess.landing(main,130,target.edge().profile(),false);
        var curve=new RoadCurve(landing,landing.add(new Point3(35,0,0)),t.position().sub(new Point3(35,0,0)),t.position());
        input.put("Start",GraphStorage.point(curve.start()));input.put("Out",GraphStorage.point(curve.out()));
        input.put("In",GraphStorage.point(curve.in()));input.put("End",GraphStorage.point(curve.end()));input.putUUID("To",t.id());
        input.putDouble("Clearance",5);input.putString("Structure","AUTO");GraphStorage.writeProfile(input,target.edge().profile());
        var planned=EditorServer.changes(player,store,input);
        commit(player,store,planned.before(),planned.after());
        var link=planned.after().stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK)
                .map(r->store.graph.segment(r.edge().id())).findFirst().orElseThrow();
        var hosts=planned.after().stream().filter(r->r.edge().alignment().equals(main.edge().alignment()))
                .map(r->store.graph.segment(r.edge().id())).toList();
        if(!link.end().id().equals(t.id())||hosts.stream().noneMatch(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_HOST))
            throw new IllegalStateException("绘制接入道路及地面开口没有一并提交");
        if(!link.curve().equals(curve))throw new IllegalStateException("地面连接重写了用户绘制的曲线");
        if(type==RoadGraph.Structure.TUNNEL||type==RoadGraph.Structure.ELEVATED)
            verifyAccessDrive(level,hosts,link,target,type==RoadGraph.Structure.TUNNEL);
        return link;
    }
    private static void verifyAccessDrive(net.minecraft.server.level.ServerLevel level,List<RoadGraph.Segment> main,RoadGraph.Segment link,RoadGraph.Segment target,boolean tunnel){
        var path=link.ribbon();var continuation=target.ribbon();
        var upper=tunnel?main.stream().flatMap(r->SpatialRoads.Geometry.of(r).decks().stream()).toList():List.<RoadEnvelope.Deck>of();
        if(tunnel){
            var firstRoof=link.edge().excavation().spans().stream().filter(RoadCut.Span::roof).findFirst().orElseThrow();
            var portal=path.station(firstRoof.from());
            double cover=main.get(0).start().position().y()-portal.center().y();
            double crown=RoadCut.portalTopHeight(link.edge().structure(),link.edge().profile().width()/2,firstRoof.clearance(),0);
            if(cover<crown+RoadEnvelope.THICKNESS-1e-5)throw new IllegalStateException("洞门顶外缘穿入上层道路 "+(crown+RoadEnvelope.THICKNESS-cover));
            verifyApproachWalls(link,upper,firstRoof.from());
        }
        var up=new Point3(0,1,0);boolean underMain=false;
        for(var lane:LaneTapers.lanes(link.edge().profile())){
            boolean reverse=lane.flow()==CrossSection.Flow.REVERSE;
            var rider=net.minecraft.world.entity.EntityType.ARMOR_STAND.create(level);
            if(rider==null)throw new IllegalStateException("无法创建通行测试实体");
            rider.setNoGravity(true);
            double total=path.length()+6;
            int steps=(int)Math.ceil(total/.5);
            try{
                for(int i=0;i<=steps;i++){
                    double at=total*(reverse?steps-i:i)/steps;
                    var station=at<=path.length()?path.station(at):continuation.station(at-path.length());
                    for(double offset:new double[]{-.35,0,.35}){
                        var p=station.at(lane.center()+lane.width()*offset);
                        var clearance=new net.minecraft.world.phys.AABB(p.x()-.035,p.y()+.22,p.z()-.035,
                            p.x()+.035,p.y()+link.edge().clearance()-.08,p.z()+.035);
                        for(var obstacle:level.getBlockCollisions(null,clearance))
                            throw new IllegalStateException("接入坡道车道净空受阻：里程 "+at+" 位置 "+p+" 车道 "+lane.id()+" 碰撞范围 "+obstacle.bounds());
                        for(var deck:upper){
                            double roof=deck.ray(p,up);
                            if(roof<=.1||!Double.isFinite(roof))continue;
                            underMain=true;
                            if(roof-deck.thickness()<RoadCut.HEADROOM-.09)
                                throw new IllegalStateException("普通道路下方净高仅 "+(roof-deck.thickness())+" 米，里程 "+at);
                        }
                    }
                    var center=station.at(lane.center()).add(new Point3(0,.24,0));
                    if(i==0){
                        rider.moveTo(center.x(),center.y(),center.z(),0,0);
                        if(!level.addFreshEntity(rider))throw new IllegalStateException("无法加入驾驶测试实体");
                    }else{
                        var delta=new net.minecraft.world.phys.Vec3(center.x()-rider.getX(),center.y()-rider.getY(),center.z()-rider.getZ());
                        rider.move(net.minecraft.world.entity.MoverType.SELF,delta);
                        if(rider.position().distanceToSqr(center.x(),center.y(),center.z())>.025*.025)
                            throw new IllegalStateException("实际实体行驶受阻，里程 "+at+" 车道 "+lane.id());
                    }
                }
            }finally{rider.discard();}
        }
        if(tunnel&&!underMain)throw new IllegalStateException("地道未从普通道路下方通过");
    }
    private static void verifyApproachWalls(RoadGraph.Segment link,List<RoadEnvelope.Deck> upper,double portal){
        var path=link.ribbon();double half=link.edge().profile().width()/2;
        var parts=new ArrayList<RoadFixtures.Part>();RoadCut.fittings(parts,path,link.edge());
        var tops=new ArrayList<RoadEnvelope.Deck>();
        for(var part:parts){
            var q=part.top();
            tops.add(new RoadEnvelope.Deck(q.get(0),q.get(1),q.get(2),0,-1));
            tops.add(new RoadEnvelope.Deck(q.get(0),q.get(2),q.get(3),0,-1));
        }
        var up=new Point3(0,1,0);
        for(int side:new int[]{-1,1}){
            for(double at=.5;at<portal-2;at+=1){
                var row=path.station(at);
                var p=RoadFixtures.offset(row.at(side*half),.08*side*row.rightX(),0,.08*side*row.rightZ());
                double underside=upper.stream().mapToDouble(d->d.ray(p,up)-d.thickness()).min().orElse(Double.POSITIVE_INFINITY);
                if(underside<.15||underside>3)continue;
                double wall=tops.stream().mapToDouble(d->d.ray(p,up)).min().orElse(Double.POSITIVE_INFINITY);
                if(Double.isFinite(wall)&&wall>underside+.08)throw new IllegalStateException("明挖坡道侧墙穿入主路板底：里程 "+at+" 侧 "+side+" 墙顶 "+wall+" 板底 "+underside);
            }
            // Drawn curves may leave the host opening before the old fixed portal station.
            // Check every remaining overlap without requiring the removed planner's wall length.
        }
    }
    public static Point3 highwayFork(ServerPlayer p,Point3 at){
        var n=new RoadGraph.Node(UUID.randomUUID(),at);var store=GraphStorage.in(p.serverLevel());
        var main=arm(n,110,0,p.getUUID(),profile("h4_rail").withLighting(StreetLights.Config.OFF));
        commit(p,store,List.of(),List.of(main));var lane=LaneTapers.lanes(main.edge().profile()).stream()
                .filter(l->l.flow()==CrossSection.Flow.FORWARD).max(Comparator.comparingDouble(l->l.center())).orElseThrow();
        var station=main.ribbon().station(32);var start=new RoadGraph.Node(UUID.randomUUID(),station.at(lane.center()));
        var end=new RoadGraph.Node(UUID.randomUUID(),start.position().add(new Point3(72,0,28)));
        var c=new RoadCurve(start.position(),start.position().add(new Point3(21,0,0)),end.position().add(new Point3(-17,0,-11)),end.position());
        var branch=new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),start.id(),end.id(),c.out(),c.in(),profile("r1"),5,RoadGraph.Structure.GROUND));
        var pick=new LaneJunctions.Choice(main.edge().id(),lane.id(),0,store.graph.versionOf(main.edge().id()),main.edge().alignment());
        var layout=RoadJunctions.connect(branch,List.of(main),true,false,pick,null);
        commit(p,store,layout.before(),layout.after());
        var ramp=layout.after().stream().filter(s->s.edge().profile().roadClass().connector()).findFirst().orElseThrow();
        var fixtures=store.spatial.fixtures(ramp.edge().id());
        var gore=fixtures.stream().filter(f->f.height()==.008&&f.surface()==RoadFixtures.Surface.ROAD_MARKING).toList();
        if(gore.isEmpty()||layout.after().stream().flatMap(s->store.spatial.fixtures(s.edge().id()).stream()).noneMatch(f->f.width()==.16&&f.height()==1.05))
            throw new IllegalStateException("实机分流口缺少导流面或护栏端柱");
        // Fixed survey point for the feedback screenshot, independent of paint tessellation.
        return at.add(new Point3(64.866,.052,9.5));
    }
    public static int templateBuilt(ServerPlayer p){
        var store=GraphStorage.in(p.serverLevel());var input=new CompoundTag();var state=new CompoundTag();
        input.putString("Op","list");store.jobs.command(p,store,input,state);
        if(state.getInt("Jobs")!=1||state.getBoolean("Paused"))throw new IllegalStateException("模板施工任务异常 "+state);
        if("REVIEW".equals(state.getString("Phase"))){
            input.putString("Op","build");input.putUUID("JobId",state.getUUID("JobId"));
            store.jobs.command(p,store,input,new CompoundTag());
        }
        if(!"DONE".equals(state.getString("Phase")))return -1;
        var saved=GraphStorage.read(store.save(new CompoundTag()));
        long count=saved.graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().style()==InterchangeLayout.Style.SPUI).count();
        if(count!=state.getInt("Built")||count!=state.getInt("Total"))throw new IllegalStateException("存档路段数量不符 "+state);
        return (int)count;
    }
    public static final class BackgroundCheck {
        private UUID draftJob,inspection,checkedJob;
        private RoadGraph.Segment road(Point3 at,ServerPlayer p){
            return JunctionWorldTests.street(p.getUUID(),at.x(),at.y(),at.z(),at.x()+84,at.y(),at.z());
        }
        public boolean poll(ServerPlayer p,Point3 at){
            var store=GraphStorage.in(p.serverLevel());var response=new CompoundTag();
            if(draftJob==null){
                p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                var segment=road(at,p);var input=new CompoundTag();input.putUUID("DraftId",UUID.randomUUID());
                store.jobs.enqueueDraft(p,store,List.of(segment),input,response);draftJob=response.getUUID("JobId");
                input.putBoolean("ManualQueue",true);input.putLong("Request",2);
                store.jobs.enqueueDraft(p,store,List.of(segment),input,response);
                if(!response.getBoolean("StartRequested")||!draftJob.equals(response.getUUID("JobId")))throw new IllegalStateException("预览转后台施工产生重复任务");
            }else if(inspection==null){
                if(!done(p,store,draftJob))return false;
                var segment=road(at.add(new Point3(0,0,30)),p);
                store.jobs.inspect(p,store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(segment)),new CompoundTag(),response);
                inspection=response.getUUID("Inspection");
            }else if(checkedJob==null){
                try{store.jobs.acceptInspection(p,store,inspection,response);}
                catch(IllegalArgumentException waiting){return false;}
                checkedJob=response.getUUID("JobId");
                if(!response.getBoolean("StartRequested"))throw new IllegalStateException("已确认的预检未请求施工");
            }else return done(p,store,checkedJob);
            return false;
        }
        private boolean done(ServerPlayer p,GraphStorage store,UUID id){
            var query=new CompoundTag();query.putUUID("JobId",id);query.putString("Op","list");var result=new CompoundTag();
            store.jobs.command(p,store,query,result);
            if(result.getBoolean("Paused")||result.getString("Phase").equals("REVIEW"))throw new IllegalStateException("已确认的洁净施工任务意外停止 "+result);
            return result.getString("Phase").equals("DONE")&&result.getInt("Built")==result.getInt("Total")&&result.getInt("Built")>0;
        }
    }
}
