package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeStructureWorldTests {
    @GameTest(template="slope_plot",timeoutTicks=200)
    public static void doubleTrumpetTollAllowsOnlySameAutomaticStructure(GameTestHelper h){
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(h.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRTollSupportRefit"));
        var origin=h.absolutePos(new BlockPos(0,32,0)).offset(-12100,0,9800);
        var template=InterchangeLayout.trumpetToll(InterchangeLayout.place(InterchangeLayout.Style.DOUBLE_TRUMPET,player.getUUID(),
                new Point3(origin.getX(),origin.getY(),origin.getZ()),.17,false),true);
        var empty=new CompoundTag();empty.putInt("Schema",1);var store=GraphStorage.read(empty);var selected=new ListTag();
        var old=new HashMap<UUID,RoadGraph.Segment>();
        for(var road:template.roads())if(road.edge().toll()!=null){
            var piece=road.edge().toll();var c=piece.config();
            var config=new TollStation.Config("山南收费站",c.twoWay(),c.reverse(),c.left(),c.highway(),
                    new TollStation.Direction(2,2,2,0),new TollStation.Direction(2,2,0,2),c.charged(),c.lane(),c.passage(),c.height());
            var toll=new TollStation.Piece(config,piece.zone(),piece.from(),piece.to(),piece.inline(),piece.approachA());
            var seeded=new RoadGraph.Segment(road.start(),road.end(),road.edge().withToll(toll).withSupports(new BridgePiers.Layout(true,List.of())));
            old.put(seeded.edge().id(),seeded);store.graph.insert(store.graph.revision(),seeded);store.spatial.install(seeded);
            var item=new CompoundTag();item.putUUID("Id",seeded.edge().id());item.putLong("Version",store.graph.versionOf(seeded.edge().id()));selected.add(item);
        }
        h.assertTrue(old.size()>=3,"未覆盖双喇叭实际的收费站入口、核心与出口 piece");
        var input=new CompoundTag();input.putString("Op","structure");input.putString("Structure","AUTO");input.put("Selected",selected);
        var changed=EditorServer.changes(player,store,input);
        h.assertTrue(changed.after().size()==old.size(),"原位重算丢失收费站分段");
        for(var road:changed.after()){
            var original=old.get(road.edge().id());
            h.assertTrue(!road.edge().supports().resolved()&&road.edge().structure()==RoadGraph.Structure.AUTO,"收费站未请求重新计算自动支撑");
            h.assertTrue(original.edge().toll().equals(road.edge().toll()),"支撑重算改变了收费站 piece、站名或 ETC/人工通道");
            h.assertTrue(original.edge().profile().equals(road.edge().profile())&&original.edge().interchange().equals(road.edge().interchange())
                    &&original.curve().equals(road.curve()),"支撑重算改变了收费站断面、形状或立交关联");
        }
        var invalid=input.copy();invalid.putString("Structure","GROUND");
        try{EditorServer.changes(player,store,invalid);throw new AssertionError("收费站修复入口不应允许切换成地面结构");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("模板立交"),"错误的收费站结构拒绝原因");}
        h.succeed();
    }

    @GameTest(template="slope_plot",timeoutTicks=600)
    public static void cloverRampRebuildsOldBearingsAndKeepsClosedEndsAfterReload(GameTestHelper h){
        var level=h.getLevel();var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRBearingRefit"));
        var origin=h.absolutePos(new BlockPos(0,32,0)).offset(-11000,0,9000);int floor=origin.getY();
        var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,player.getUUID(),
                new Point3(origin.getX()+.25,floor,origin.getZ()+.25),.27,false);
        var route=plan.roads().stream().filter(s->s.edge().interchange().name().equals("A→D 右转")).toList();
        h.assertTrue(route.size()>=6,"真实苜蓿模板缺少目标匝道工作段");
        // The emitted route is in travel order. Select work pieces 3–6 by identity,
        // not exact floating-point paint phases; their real arc lengths still have
        // to cover the intended 160–480m downhill fixture.
        var authored=List.copyOf(route.subList(2,6));
        UUID transitionId=authored.get(3).edge().id();double meter=0;
        for(int i=0;i<6;i++){
            var road=route.get(i);var path=road.ribbon();
            h.assertTrue(road.edge().alignment().equals(route.get(0).edge().alignment()),"目标工作段来自不同匝道路线");
            h.assertTrue(Math.abs(meter-i*80)<.001&&Math.abs(path.length()-80)<.001,"目标工作段偏离实际 80m 切片位置："+i+" / "+meter+" / "+path.length());
            h.assertTrue(Math.abs(road.edge().paintPhase()-meter)<1e-6,"标线里程与真实累计弧长不符");
            if(i>0)h.assertTrue(route.get(i-1).end().id().equals(road.start().id())
                    &&route.get(i-1).end().position().distance(road.start().position())<1e-7,"目标匝道工作段不连续");
            meter+=path.length();
        }
        var first=authored.get(0).start().position();var last=authored.get(3).end().position();
        double cosine=Math.cos(.27),sine=Math.sin(.27),x0=first.x()-origin.getX()-.25,z0=first.z()-origin.getZ()-.25,
                x1=last.x()-origin.getX()-.25,z1=last.z()-origin.getZ()-.25;
        h.assertTrue(cosine*x0+sine*z0>-320&&cosine*x0+sine*z0< -310&&-sine*x0+cosine*z0>40&&-sine*x0+cosine*z0<50
                &&cosine*x1+sine*z1>-82&&cosine*x1+sine*z1< -73&&-sine*x1+cosine*z1>245&&-sine*x1+cosine*z1<255,
                "目标四段已离开模板预定的下坡弯道位置");
        h.assertTrue(first.y()>floor+6&&first.y()<floor+6.6&&last.y()>floor+1.5&&last.y()<floor+2,
                "夹具没有同时覆盖高桥墩和低桥头过渡");
        double previousY=first.y();
        for(var road:authored)for(var station:road.ribbon().stations()){
            h.assertTrue(station.center().y()<=previousY+1e-7,"四段目标匝道并非连续下坡");
            previousY=station.center().y();
        }
        var reserved=new HashMap<Long,List<RoadEnvelope.Deck>>();
        for(var road:plan.roads()){
            var geometry=SpatialRoads.Geometry.of(road);
            for(long key:geometry.chunks())reserved.computeIfAbsent(key,k->new ArrayList<>()).addAll(geometry.decks());
        }
        var ground=new HashSet<Footprint.Cell>();
        for(var road:authored){
            var geometry=SpatialRoads.Geometry.of(road);
            for(long key:geometry.chunks())level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            var path=road.ribbon();
            for(double at=0;at<=path.length()+2;at+=2){
                var point=path.station(Math.min(at,path.length())).center();
                for(int x=(int)Math.floor(point.x())-7;x<=Math.floor(point.x())+7;x++)
                    for(int z=(int)Math.floor(point.z())-7;z<=Math.floor(point.z())+7;z++)ground.add(new Footprint.Cell(x,z));
            }
        }
        var pos=new BlockPos.MutableBlockPos();
        for(var cell:ground){
            level.getChunk(cell.x()>>4,cell.z()>>4);
            level.setBlock(pos.set(cell.x(),floor-1,cell.z()),Blocks.STONE.defaultBlockState(),2);
            for(int y=floor;y<=floor+16;y++)level.setBlock(pos.set(cell.x(),y,cell.z()),Blocks.AIR.defaultBlockState(),2);
        }
        var store=GraphStorage.in(level);var selected=new ListTag();
        var legacy=new ArrayList<RoadGraph.Segment>();
        for(var road:authored){
            var old=new RoadGraph.Segment(road.start(),road.end(),road.edge().withSupports(new BridgePiers.Layout(true,List.of(),
                    List.of(new BridgePiers.Span(0,road.ribbon().length(),true,true)))));
            legacy.add(old);store.graph.insert(store.graph.revision(),old);store.spatial.install(old);
            var row=new CompoundTag();row.putUUID("Id",old.edge().id());row.putLong("Version",store.graph.versionOf(old.edge().id()));selected.add(row);
        }
        var previous=GraphStorage.read(store.save(new CompoundTag()));
        h.assertTrue(legacy.stream().allMatch(s->previous.graph.segment(s.edge().id()).edge().supports().piers().isEmpty()),
                "旧 resolved 布局不应在读取存档时擅自修改");
        var input=new CompoundTag();input.putString("Op","structure");input.putString("Structure","AUTO");input.put("Selected",selected);
        var invalid=input.copy();invalid.putString("Structure","GROUND");
        try{EditorServer.changes(player,store,invalid);throw new AssertionError("模板不应通过修复入口切换结构类型");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("模板立交"),"错误的模板结构拒绝原因");}
        var reset=EditorServer.changes(player,store,input);
        h.assertTrue(reset.after().stream().allMatch(s->!s.edge().supports().resolved()),"重新应用当前自动结构没有清空旧桥墩布局");
        // Include the queued template's own reserved road decks, which used to reject its bearings.
        var fitted=EditorServer.planStructures(level,store,reset,reserved);
        var positions=fitted.after().stream().flatMap(s->s.edge().supports().piers().stream()
                .map(p->s.edge().paintPhase()+p.station())).sorted().toList();
        h.assertTrue(positions.size()>=10,"长下坡匝道仍缺桥墩："+positions);
        for(int i=1;i<positions.size();i++)h.assertTrue(positions.get(i)-positions.get(i-1)<=32.001,"连续安全地基处留下超长无墩桥跨："+positions);
        for(var road:fitted.after())for(var pier:road.edge().supports().piers()){
            // A fallback portal may stand beyond the narrow raised test strip and
            // reach the real lower terrain. Verify both complete, rotated feet.
            double width=pier.rightFloor()!=null?2.15:pier.single()?1.5:1.9;
            for(var foot:pier.foundations())for(var cell:BridgeFoundations.foundationCells(foot,width,pier.rightX(),pier.rightZ())){
                var bearing=new BlockPos(cell.x(),(int)Math.round(foot.y())-1,cell.z());
                h.assertTrue(Math.abs(foot.y()-Math.rint(foot.y()))<1e-7&&level.getBlockState(bearing).isFaceSturdy(level,bearing,net.minecraft.core.Direction.UP),
                        "桥墩未落在真实地基上："+bearing.toShortString());
            }
            var candidates=new HashSet<RoadEnvelope.Deck>();
            for(long key:SpatialRoads.Geometry.of(road).chunks())candidates.addAll(reserved.getOrDefault(key,List.of()));
            for(var part:pier.parts())for(var face:part.collision())for(var deck:candidates)
                h.assertTrue(RoadEnvelope.check(face.asPier(),deck)==null,"桥墩侵入预留道路或其净空");
        }
        var geometry=EditorServer.validateChange(player,store,fitted);
        var committed=TerrainEdits.prepare(player,store,fitted,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),committed,geometry);
        EditorServer.checkpoint(player,committed);
        h.assertTrue(!java.nio.file.Files.exists(TerrainJournal.file(level)),"结构重算事务尚未完成存盘，不能进入后续测试");
        var saved=GraphStorage.read(store.save(new CompoundTag()));
        var transition=fitted.after().stream().filter(s->s.edge().id().equals(transitionId)).findFirst().orElseThrow();
        var live=ContinuousCollision.boundary(level,transition.edge().id());
        var caps=live.stream().filter(BoundaryMesh.Face::endCap).toList();
        h.assertTrue(!caps.isEmpty(),"自动坡裙的桥头断面仍敞开");
        var path=transition.ribbon();
        for(var cap:caps){
            // Core cap triangles reach the road centre, several cells away from
            // the side skin. Their neighbour is at the same road station, not
            // necessarily within one world-grid cell of the clipped triangle.
            double station=boundaryStation(path,cap);
            var side=live.stream().filter(f->!f.endCap()&&f.side()==cap.side())
                    .min(Comparator.comparingDouble(f->Math.abs(boundaryStation(path,f)-station))).orElseThrow();
            h.assertTrue(Math.abs(boundaryStation(path,side)-station)<=.75&&side.material().equals(cap.material()),
                    "桥头端面与相邻边坡材质不一致："+cap.material()+" / "+cap.cellX()+","+cap.cellZ());
        }
        for(var road:fitted.after()){
            var loaded=saved.graph.segment(road.edge().id());
            h.assertTrue(loaded.edge().supports().equals(road.edge().supports()),"存档重载丢失重建桥墩或改变其间距");
            h.assertTrue(SpatialRoads.Geometry.of(loaded).fixtures().containsAll(loaded.edge().supports().piers().stream()
                    .flatMap(p->p.parts().stream()).toList()),"重载桥墩未进入实体模型");
        }
        var reloaded=WorldBoundary.compute(level,SpatialRoads.Geometry.of(saved.graph.segment(transition.edge().id())),
                fitted.after().stream().flatMap(s->RoadEnvelope.decks(s.ribbon(),s.edge().profile(),s.edge().clearance()).stream()).toList(),0);
        h.assertTrue(reloaded.faces().stream().anyMatch(BoundaryMesh.Face::endCap),"存档重载后派生坡裙端面消失");
        h.assertTrue(live.stream().filter(BoundaryMesh.Face::endCap).allMatch(f->
                com.sora.splineroads.RoadCollisionBlocks.terrain(level,new BlockPos(f.cellX(),floor+1,f.cellZ())).isAir()),
                "派生端面不应在桥下写入填土方块");
        h.succeed();
    }
    private static double boundaryStation(RoadRibbon path,BoundaryMesh.Face face){
        return (Gantries.project(path,face.a())+Gantries.project(path,face.b())+Gantries.project(path,face.c()))/3;
    }
}
