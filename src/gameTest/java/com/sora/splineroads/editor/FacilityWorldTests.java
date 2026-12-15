package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class FacilityWorldTests {
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void gantryPreservesAnchorAndClearsOverheadTerrain(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,27,8));
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRGantryTest"));
        var graph=GraphStorage.in(level);player.moveTo(base.getX(),base.getY(),base.getZ());
        double x=base.getX()+.5,y=base.getY(),z=base.getZ()+.5;
        var road=JunctionWorldTests.street(player.getUUID(),x,y,z,x+19,y,z);var path=road.ribbon();var edge=road.edge();
        var anchor=path.station(10).center();var frame=new Gantries.Gantry(UUID.randomUUID(),anchor,5.6,Gantries.Kind.SIGN,false,"市区","Central",128);
        var enhanced=new RoadGraph.Segment(road.start(),road.end(),new RoadGraph.Edge(edge.id(),edge.owner(),edge.start(),edge.end(),edge.out(),edge.in(),
            edge.profile(),edge.clearance(),edge.structure(),edge.rail(),edge.leftBoundary(),edge.rightBoundary(),edge.terrainWork(),edge.startPort(),edge.endPort(),edge.paintPhase(),List.of(frame)));
        var stone=BlockPos.containing(anchor.x()-.48,y+6,anchor.z());level.setBlockAndUpdate(stone,Blocks.STONE.defaultBlockState());
        var cand=EditorServer.candidate(player,graph,SpatialRoads.Geometry.of(enhanced));
        h.assertTrue(cand.change().deltas().stream().anyMatch(d->d.pos().equals(stone)),"设施净空以上的侵入方块没有进入差量");
        EditorServer.finish(player,cand,graph,new CompoundTag());h.assertTrue(level.getBlockState(stone).isAir(),"门架内石块未移除");
        var loaded=GraphStorage.read(graph.save(new CompoundTag())).graph.segment(edge.id());
        h.assertTrue(loaded.edge().gantries().equals(List.of(frame)),"世界锚点、标牌身份或文字在存档时丢失");
        var halves=RoadJunctions.workSections(loaded,10);
        h.assertTrue(halves.size()==2&&halves.get(0).edge().gantries().isEmpty()&&halves.get(1).edge().gantries().equals(List.of(frame)),"分割重复或丢失设施");
        var legacyIndex=new SpatialRoads();
        for(var part:halves){
            var start=new RoadGraph.Node(part.start().id(),part.start().position());
            var end=new RoadGraph.Node(part.end().id(),part.end().position());
            legacyIndex.add(SpatialRoads.Geometry.of(new RoadGraph.Segment(start,end,part.edge())));
        }
        var first=halves.get(0).edge().id();var second=halves.get(1).edge().id();
        h.assertTrue(legacyIndex.authoredRoad(second).equals(Set.of(first,second)),"旧存档中的施工切口未整路选中");
        var colliding=JunctionWorldTests.street(player.getUUID(),x+10,y+7,z-8,x+10,y+7,z+8);
        try{EditorServer.candidate(player,graph,SpatialRoads.Geometry.of(colliding));h.fail("跨层道路穿过指路牌");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("设施"),"冲突定位未识别门架");}
        var undo=graph.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,graph,graph.graph.revision(),undo,EditorServer.validateChange(player,graph,undo));EditorServer.checkpoint(player,undo);
        h.assertTrue(level.getBlockState(stone).is(Blocks.STONE)&&graph.graph.segment(edge.id())==null,"撤销设施未恢复石块");h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void plantingEndsFollowOpeningsAndExtensions(GameTestHelper h){
        var owner=UUID.randomUUID();
        var green=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();
        var source=FourthRoundTests.arm(new RoadGraph.Node(UUID.randomUUID(),new Point3(0,16,0)),40,0,owner,green);
        var window=new RailCrossings.Window(UUID.randomUUID(),12.6,18.2,new Point3(15,16,0),0,0,0);
        var road=new RoadGraph.Segment(source.start(),source.end(),source.edge().withCrossings(List.of(window)));
        var path=road.ribbon();
        var index=new SpatialRoads();index.add(SpatialRoads.Geometry.of(road));
        var id=road.edge().id();
        var parts=index.fixtures(id);
        for(double x:new double[]{.04,12.31,18.49,39.96})checkBed(h,parts,x,true);
        for(double x:new double[]{.5,12.0,18.8,39.5})checkBed(h,parts,x,false);
        var next=FourthRoundTests.arm(road.end(),28,0,owner,green);
        index.add(SpatialRoads.Geometry.of(next));
        checkBed(h,index.fixtures(id),39.96,false);
        checkBed(h,index.fixtures(next.edge().id()),40.04,false);
        index.remove(next.edge().id());
        checkBed(h,index.fixtures(id),39.96,true);
        var a=new Point3(25,16,-3);var b=new Point3(25,16,3);
        var c=new Point3(29,16,3);var d=new Point3(29,16,-3);
        parts=Streetscape.parts(road,path,List.of(new RoadEnvelope.Deck(a,b,c,0,-1),new RoadEnvelope.Deck(a,c,d,0,-1)));
        checkBed(h,parts,24.96,true);checkBed(h,parts,29.04,true);
        h.succeed();
    }
    private static void checkBed(GameTestHelper h,List<RoadFixtures.Part> parts,double x,boolean cap){
        var hit=new Point3(x,19,0);var down=new Point3(0,-1,0);
        boolean soil=false,stone=false;
        for(var part:parts){
            if(part.surface()!=RoadFixtures.Surface.SOIL&&part.surface()!=RoadFixtures.Surface.CONCRETE)continue;
            if(part.collision().stream().noneMatch(face->Double.isFinite(face.ray(hit,down))))continue;
            if(part.surface()==RoadFixtures.Surface.SOIL)soil=true;else stone=true;
        }
        h.assertTrue(soil!=cap&&stone==cap,"Planter at "+x+" should have "+(cap?"a stone cap":"continuous soil")+" soil="+soil+" stone="+stone);
    }
    @GameTest(template="flat_plot")
    public static void plantedWalkwayAndElevatedMedian(GameTestHelper h){
        var source=JunctionWorldTests.street(UUID.randomUUID(),0,12,0,54,12,0);
        var original=CrossSection.TWO_LANE;
        for(var plant:CrossSection.Planting.values()){
            var bands=new ArrayList<>(original.bands());
            bands.add(new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,4,.2,"minecraft:bricks",plant,12,true));
            var profile=new CrossSection("custom",2,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY,CrossSection.MedianConversion.BOTH);
            var tag=GraphStorage.writeSegment(source);GraphStorage.writeProfile(tag,profile);
            var road=GraphStorage.readSegment(tag);
            h.assertTrue(road.edge().profile().equals(profile),"种植、间距、饰面、盲道或高架中央分隔设置丢失");
            var ribbon=road.ribbon();var parts=Streetscape.parts(road,ribbon,List.of());
            h.assertTrue(parts.stream().anyMatch(p->p.color()==0xffe1b849),"人行道缺盲道");
            if(plant==CrossSection.Planting.FLOWERS)h.assertTrue(parts.stream().anyMatch(p->p.color()==0xfff79bc1),"缺花坛");
            else if(plant!=CrossSection.Planting.NONE){
                long trees=parts.stream().filter(p->p.surface().name().equals(plant.name()+"_LOG")&&p.solid()&&p.a().y()<13).count();
                h.assertTrue(trees==4,"行道树间距错误 "+plant+" "+trees);
            }
            var supports=new BridgePiers.Layout(true,List.of(),List.of(new BridgePiers.Span(12,38,true,true)));
            var elevated=new RoadGraph.Segment(road.start(),road.end(),road.edge().withSupports(supports));
            var adapted=Streetscape.parts(elevated,ribbon,List.of());
            double median=RoadPaint.lines(profile).stream().filter(line->line.name().equals("中央标线")).findFirst().orElseThrow().x();
            var expected=ribbon.station(20).at(median);
            h.assertTrue(adapted.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.METAL&&Math.abs(p.a().z()-expected.z())<.01),"架空段中央缺护栏");
            var lines=RoadPaint.strips(elevated,ribbon,ribbon).stream().filter(strip->strip.color()==0xffcc40).toList();
            h.assertTrue(!lines.isEmpty()&&lines.stream().noneMatch(strip->strip.b().length()>12.001&&strip.a().length()<37.999),"转换后双黄线仍穿过桥上护栏");
        }
        h.succeed();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void streetLightsRespectSideSpacingAndGantry(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,35,8));
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRLampTest"));
        player.moveTo(base.getX(),base.getY(),base.getZ());
        var source=JunctionWorldTests.street(player.getUUID(),base.getX()+.5,base.getY(),base.getZ()+.5,base.getX()+52.5,base.getY(),base.getZ()+.5);
        var profile=source.edge().profile();
        var options=new CrossSection(profile.id(),1,profile.bands(),false,Map.of(),profile.roadClass(),profile.medianConversion(),new StreetLights.Config(StreetLights.Side.RIGHT,12));
        var tag=GraphStorage.writeSegment(source);GraphStorage.writeProfile(tag,options);
        var road=GraphStorage.readSegment(tag);var anchor=road.ribbon().station(20).center();
        var sign=new Gantries.Gantry(UUID.randomUUID(),anchor,5.6,Gantries.Kind.SIGN,false,"测试","Test",100);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(sign)));
        var geometry=SpatialRoads.Geometry.of(road);for(long chunk:geometry.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
        var store=GraphStorage.in(level);var candidate=EditorServer.candidate(player,store,geometry);
        var after=candidate.change().after().get(0);var lights=after.edge().streetLights();
        h.assertTrue(lights.size()==3&&lights.stream().allMatch(l->l.foot().z()>anchor.z()&&Math.abs(l.foot().x()-anchor.x())>5),"单侧路灯间距或龙门架避让错误 "+lights);
        EditorServer.finish(player,candidate,store,new CompoundTag());
        var head=lights.get(0).parts().stream().filter(l->l.surface()==RoadFixtures.Surface.LAMP).findFirst().orElseThrow();
        var p=head.a().mix(head.b(),.5);var at=BlockPos.containing(p.x(),p.y()-.05,p.z());
        h.assertTrue(level.getBlockState(at).is(Blocks.LIGHT)&&level.getBlockState(at.below(4)).is(Blocks.LIGHT),"建造后缺光源 "+at+" "+level.getBlockState(at));
        h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(after)).edge().streetLights().equals(lights),"保存时丢失灯位");
        var undo=store.history.pending(player.getUUID(),true);
        EditorServer.applyChange(player,store,store.graph.revision(),undo,EditorServer.validateChange(player,store,undo));EditorServer.checkpoint(player,undo);
        h.assertTrue(level.getBlockState(at).isAir()&&level.getBlockState(at.below(4)).isAir(),"撤销后路灯光源残留");h.succeed();
    }
}
