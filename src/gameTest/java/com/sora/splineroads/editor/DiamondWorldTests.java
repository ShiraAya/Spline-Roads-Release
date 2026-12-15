package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Every case goes through structures, collision validation, terrain preparation and graph publication. */
@GameTestHolder("sr_diamond_world") @PrefixGameTestTemplate(false)
public final class DiamondWorldTests {
    private static Point3 base(GameTestHelper h,int index){var p=h.absolutePos(BlockPos.ZERO).offset(24000+index*2400,0,22000);return new Point3(p.getX()+.25,h.getLevel().getMinBuildHeight()+4.25,p.getZ()+.25);}
    private static net.minecraft.server.level.ServerPlayer player(GameTestHelper h,Point3 at){
        var p=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRDiamond"));p.setGameMode(GameType.CREATIVE);p.moveTo(at.x(),at.y()+20,at.z());return p;
    }
    @GameTest(template="flat_plot",batch="diamond_layouts",timeoutTicks=3600)
    public static void parallelDiamondTemplatesPassTheRealConstructionChain(GameTestHelper h){
        int index=0;for(var style:List.of(InterchangeLayout.Style.SPUI,InterchangeLayout.Style.DIAMOND))for(var type:List.of(CrossSection.RoadClass.HIGHWAY,CrossSection.RoadClass.ORDINARY)){
            var center=base(h,index++);var p=player(h,center);var store=GraphStorage.in(h.getLevel());
            var built=DiamondFeedbackFixture.template(p,center,style,type,type==CrossSection.RoadClass.ORDINARY);var group=built.after().get(0).edge().interchange().group();
            var roads=store.graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().group().equals(group)).map(e->store.graph.segment(e.id())).toList();
            h.assertTrue(roads.size()==built.after().size(),"模板施工未发布全部道路");
            var junctions=store.spatial.hubs().stream().filter(j->Math.hypot(j.node().position().x()-center.x(),j.node().position().z()-center.z())<180).toList();
            h.assertTrue(junctions.size()==(style==InterchangeLayout.Style.SPUI?1:2)&&junctions.stream().allMatch(j->j.cuts().size()==4),"建成后的地面路口不是手绘布局");
            h.assertTrue(roads.stream().filter(r->r.edge().interchange().name().equals("主路 1")).anyMatch(r->!r.edge().supports().piers().isEmpty()),"上层高架未经过真实桥墩规划");
            var inspection=DiamondFeedbackFixture.verifyGeometry(roads);
            h.assertTrue(inspection.laneSamples()>0&&inspection.railOpenings()>=8,"建成的模板没有完整验收通行车道与护栏开口");
            System.out.println("DIAMOND_WORLD template="+style+" type="+type+" roads="+roads.size()+" hubs="+junctions.size()+" outerLaneSamples="+inspection.laneSamples()+" railOpenings="+inspection.railOpenings()+" structure=true clearance=true terrain=true applied=true");
        }h.succeed();
    }
    @GameTest(template="flat_plot",batch="diamond_layouts",timeoutTicks=3600)
    public static void existingDiamondCreatesOrReusesJunctionsAndBuildsWithExistingPiers(GameTestHelper h){
        for(int count:new int[]{0,1,3}){
            var center=base(h,6+count);var p=player(h,center);var store=GraphStorage.in(h.getLevel());
            var site=DiamondFeedbackFixture.existing(p,center,count);var original=new LinkedHashMap<UUID,RoadGraph.Segment>();
            var forced=count==0?DiamondFeedbackFixture.forceOldPierAtMissingJunction(p,site):null;
            for(var id:site.transverse())original.put(id,store.graph.segment(id));
            var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();for(var id:site.junctions())nodes.put(id,store.graph.node(id));
            var proposed=InterchangeEditor.plan(p,store,DiamondFeedbackFixture.request(p,site));
            h.assertTrue(proposed.before().stream().noneMatch(s->original.containsKey(s.edge().id())),"既有菱形重建了原有横向道路");
            if(forced!=null){
                h.assertTrue(proposed.before().stream().anyMatch(s->s.edge().supports().piers().contains(forced)),"新横路所占旧墩未保留在可撤销原始副本中");
                h.assertTrue(proposed.after().stream().anyMatch(s->s.edge().structure()==RoadGraph.Structure.ELEVATED&&!s.edge().supports().resolved()),"实际冲突的既有桥墩没有进入正常重新规划");
            }
            var built=DiamondFeedbackFixture.build(p,proposed);
            for(var entry:original.entrySet())h.assertTrue(entry.getValue().equals(store.graph.segment(entry.getKey())),"既有横路在施工后发生了非必要改变");
            for(var entry:nodes.entrySet())h.assertTrue(entry.getValue().equals(store.graph.node(entry.getKey())),"既有路口节点、转向规则或设施未沿用");
            var nearby=store.spatial.hubs().stream().filter(j->Math.hypot(j.node().position().x()-center.x(),j.node().position().z()-center.z())<200).toList();
            h.assertTrue(nearby.size()==Math.max(1,count),"既有菱形没有按范围内路口数布置");
            h.assertTrue(built.after().stream().anyMatch(r->r.edge().form()!=null),"下层道路没有保存匝道浅坡实际占用");
            for(var road:built.after())h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(road)).equals(road),"菱形建成后保存读档丢失实际几何");
            DiamondFeedbackFixture.verifyGeometry(built.after());
            System.out.println("DIAMOND_WORLD existingJunctions="+count+" hubs="+nearby.size()+" before="+built.before().size()+" after="+built.after().size()+" existingPiers=true clearance=true terrain=true applied=true reusedCrossRoads=true");
        }h.succeed();
    }
    @GameTest(template="flat_plot",batch="diamond_layouts",timeoutTicks=3600)
    public static void existingDiamondKeepsWholeSlowBandsOutsideItsSecondLaneLandings(GameTestHelper h){
        var center=base(h,12);var p=player(h,center);var store=GraphStorage.in(h.getLevel());
        var site=DiamondFeedbackFixture.existing(p,center,2,true,true,true);
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var id:site.transverse())before.put(id,store.graph.segment(id));
        var built=DiamondFeedbackFixture.retrofit(p,site);
        var roads=new ArrayList<>(built.after());for(var road:before.values())if(roads.stream().noneMatch(s->s.edge().id().equals(road.edge().id())))roads.add(road);
        var geometry=DiamondFeedbackFixture.verifyGeometry(roads);var slow=DiamondFeedbackFixture.verifySlowGeometry(roads);
        h.assertTrue(geometry.laneSamples()>0&&slow.floorSamples()>0,"既有菱形未检查实际第二外车道和保留慢行铺装");
        h.assertTrue(roads.stream().filter(s->s.edge().form()!=null).anyMatch(s->s.edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE)),"保存的菱形实际断面未包含自行车道");
        for(var old:before.values())h.assertTrue(old.equals(store.graph.segment(old.edge().id())),"菱形慢行兼容改动重建了原有横路");
        System.out.println("DIAMOND_WORLD existingSlow=true leftTraffic=true motorSamples="+geometry.laneSamples()+" slowFloorSamples="+slow.floorSamples()+" savedForms=true originalCrossRoads=true");
        h.succeed();
    }
    @GameTest(template="flat_plot",batch="diamond_layouts",timeoutTicks=4800)
    public static void skewCloverleafPersistsBicycleUnderpassesAndPedestrianCrossings(GameTestHelper h)throws Exception{
        var center=base(h,15);var p=player(h,center);var store=GraphStorage.in(h.getLevel());
        var site=SlowInterchangeFixture.install(p,center,true,false);
        var proposed=InterchangeEditor.plan(p,store,SlowInterchangeFixture.request(p,site));
        SlowInterchangeFixture.verify(proposed.after(),site);
        DiamondFeedbackFixture.build(p,proposed);
        var saved=SlowInterchangeFixture.verifySaved(p,site);
        h.assertTrue(saved.cycleFloorSamples()>0&&saved.cycleSeams()>0&&saved.walkCutSamples()>0,"真实建成并保存后的慢行地板、接缝或过街丢失");
        System.out.println("DIAMOND_WORLD skewSlow=true angle=75 upperAndLower=true cycleFloorSamples="+saved.cycleFloorSamples()+" seams="+saved.cycleSeams()+" walkCutSamples="+saved.walkCutSamples()+" atomicFileRoundTrip=true");
        h.succeed();
    }
    private DiamondWorldTests(){}
}
