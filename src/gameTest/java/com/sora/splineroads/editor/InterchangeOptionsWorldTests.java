package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeOptionsWorldTests {
    @GameTest(template="flat_plot")
    public static void templateOptionsSurvivePreviewBuildAndReload(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRTemplateRoad"));
        var options=new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,true);
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.DIAMOND,InterchangeLayout.Style.SPUI,InterchangeLayout.Style.DIRECTIONAL_SIX)){
            var input=new CompoundTag();input.putString("Style",style.name());input.putBoolean("Place",true);input.putBoolean("Mirror",true);
            input.putInt("Angle",37);input.put("Center",GraphStorage.point(new Point3(40,64,70)));InterchangeOptions.write(input,options);
            var preview=input.copy();preview.putBoolean("LayoutPreview",true);
            var first=InterchangeEditor.plan(player,blank(),preview);
            var second=InterchangeEditor.plan(player,blank(),input);
            var mouths=RampMouths.layout(first.after()).mouths();
            var signIds=new HashSet<UUID>();int exits=0;
            h.assertTrue(first.before().isEmpty()&&first.after().size()==second.after().size(),"模板预览与建造的路段数不同");
            h.assertTrue(InterchangeOptions.read(preview).equals(options),"服务端没有保留经过验证的主路参数");
            for(int i=0;i<first.after().size();i++){
                var a=first.after().get(i);var b=second.after().get(i);var e=a.edge();
                h.assertTrue(e.profile().equals(b.edge().profile())&&e.interchange().knots().equals(b.edge().interchange().knots()),"预览与最终建造使用不同的断面或路径");
                var restored=GraphStorage.readSegment(GraphStorage.writeSegment(a));
                h.assertTrue(restored.edge().profile().equals(e.profile())&&restored.edge().interchange().knots().equals(e.interchange().knots()),"新立交读档后丢失断面选项或路径");
                h.assertTrue(restored.edge().gantries().equals(e.gantries()),"自动出口牌读档后丢失 ID、内容、朝向或显示距离");
                h.assertTrue(e.gantries().size()==b.edge().gantries().size(),"预览与施工生成的出口牌数量不同");
                for(int j=0;j<e.gantries().size();j++){
                    var sign=e.gantries().get(j);var built=b.edge().gantries().get(j);
                    h.assertTrue(signIds.add(sign.id()),"自动出口牌重复生成");
                    h.assertTrue(sign.kind()==built.kind()&&sign.reverse()==built.reverse()&&Objects.equals(sign.post(),built.post())
                            &&sign.anchor().equals(built.anchor())&&sign.legends().equals(built.legends()),"预览与施工出口牌朝向或内容不同");
                    if(sign.kind()==Gantries.Kind.FORK){
                        exits++;
                        h.assertTrue(sign.post()!=null&&!sign.reverse(),"原有 FORK 应使用独立立柱物理朝向，不能再次翻转文字");
                        h.assertTrue(sign.viewDistance()>=256&&!sign.legends().isEmpty(),"出口牌缺少显示距离或可编辑内容区域");
                        h.assertTrue(Gantries.inscriptions(sign,a.ribbon(),e.profile()).isEmpty(),"自动出口牌预填了玩家尚未输入的文字");
                        var exit=sign.routes().stream().filter(branch->branch.id().startsWith("exit:")).findFirst().orElseThrow();
                        var mouth=mouths.stream().filter(m->m.start()&&m.host().pieces().stream().anyMatch(piece->piece.edge().id().equals(e.id()))
                                &&exit.id().equals("exit:"+m.ramp().pieces().get(0).edge().interchange().order())).findFirst().orElseThrow();
                        var approach=mouth.host().path().station(mouth.hostMeter());
                        double facing=sign.post().rightX()*approach.rightX()+sign.post().rightZ()*approach.rightZ();
                        for(var branch:sign.routes())if(branch.side()!=0){
                            var lane=LaneTapers.lanes(e.profile()).stream().filter(l->l.id().equals(branch.lane())).findFirst().orElseThrow();
                            int direction=lane.flow()==CrossSection.Flow.REVERSE?-1:1;
                            h.assertTrue(Math.abs(facing-direction)<1e-7,"出口牌立柱物理朝向与它指示的驶出车道相反");
                        }
                    }
                }
                if(e.profile().roadClass().connector())continue;
                boolean cross=(style==InterchangeLayout.Style.DIAMOND||style==InterchangeLayout.Style.SPUI)&&!e.interchange().name().equals("主路 1");
                h.assertTrue(e.profile().roadClass()==(cross?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY),"地面交叉路错误地采用高速道路类型");
                int expectedLanes=DiamondLayout.matches(style)&&e.interchange().name().equals("主路 2")?10:6;
                h.assertTrue(LaneTapers.lanes(e.profile()).size()==expectedLanes&&e.profile().lighting().side()==StreetLights.Side.BOTH,"车道数或手动开启的高速路灯没有进入施工方案");
                h.assertTrue(e.profile().bands().stream().anyMatch(band->band.kind()==CrossSection.Kind.PLANTING),"中央绿化带没有进入施工方案");
            }
            h.assertTrue(exits>0,"模板没有自动生成出口牌");
        }
        // Omitted fields are old saved requests, not a reason to overwrite saved roads.
        var legacy=new CompoundTag();legacy.putString("Style","CLOVERLEAF");legacy.putBoolean("Place",true);legacy.put("Center",GraphStorage.point(new Point3(0,64,0)));
        var defaultPlan=InterchangeEditor.plan(player,blank(),legacy);
        h.assertTrue(InterchangeOptions.read(legacy).equals(InterchangeLayout.Options.DEFAULT),"旧请求没有获得兼容默认参数");
        h.assertTrue(defaultPlan.after().stream().allMatch(s->s.edge().profile().lighting().side()==StreetLights.Side.OFF),"高速模板默认仍生成路灯");
        var invalid=legacy.copy();invalid.getCompound(InterchangeOptions.KEY).putInt("Lanes",7);
        try{InterchangeEditor.plan(player,blank(),invalid);h.fail("服务端接受奇数总车道数");}catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("主路参数"),"参数错误缺少可读提示");}
        h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void everyMainRoadKeepsIndependentSettingsThroughPreviewBuildAndReload(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRSeparateMainRoads"));
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.DIAMOND,InterchangeLayout.Style.SPUI,
                InterchangeLayout.Style.TRUMPET,InterchangeLayout.Style.DIRECTIONAL_FIVE,InterchangeLayout.Style.DIRECTIONAL_SIX,InterchangeLayout.Style.DOUBLE_TRUMPET)){
            var options=InterchangeLayout.MainRoadOptions.defaults(style);int index=0;
            for(var corridor:InterchangeLayout.mainRoads(style)){
                options=options.with(corridor.id(),index++==0
                    ?new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,true)
                    :new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
            }
            options=DiamondLayout.normalize(style,options);
            var input=new CompoundTag();input.putString("Style",style.name());input.putBoolean("Place",true);input.putBoolean("Mirror",true);
            input.putInt("Angle",29);input.put("Center",GraphStorage.point(new Point3(15,64,45)));InterchangeOptions.writeRoads(input,style,options);
            var preview=input.copy();preview.putBoolean("LayoutPreview",true);
            var first=InterchangeEditor.plan(player,blank(),preview);var built=InterchangeEditor.plan(player,blank(),input);
            h.assertTrue(InterchangeOptions.readRoads(preview,style).equals(options),"服务端预览把多条主路参数合并成一个");
            h.assertTrue(first.after().size()==built.after().size(),"独立主路预览与建造数量不同");
            var seen=new HashSet<String>();
            for(int i=0;i<first.after().size();i++){
                var road=first.after().get(i);var edge=road.edge();var saved=GraphStorage.readSegment(GraphStorage.writeSegment(road)).edge();
                h.assertTrue(edge.profile().equals(built.after().get(i).edge().profile())&&edge.interchange().knots().equals(built.after().get(i).edge().interchange().knots()),"各主路预览与施工断面或路径不同");
                h.assertTrue(saved.profile().equals(edge.profile())&&saved.interchange().knots().equals(edge.interchange().knots()),"独立断面或适配路径读档后丢失");
                if(edge.profile().roadClass().connector())continue;
                String id=InterchangeLayout.mainRoadId(style,edge.interchange().name());seen.add(id);var expected=options.get(id);
                h.assertTrue(LaneTapers.lanes(edge.profile()).size()==expected.lanes()&&edge.profile().roadClass()==expected.roadClass(),"主路使用了其他主路的车道数或道路类型");
                h.assertTrue(edge.profile().lighting().side()==(expected.lights()?StreetLights.Side.BOTH:StreetLights.Side.OFF),"主路使用了其他主路的路灯参数");
                h.assertTrue(edge.profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.PLANTING)==(expected.divider()==InterchangeLayout.Divider.GREEN),"主路使用了其他主路的中央分隔");
            }
            h.assertTrue(seen.equals(options.roads().keySet()),"界面列出不存在的主路或漏掉实际主路");
        }
        h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void existingRoadModeKeepsItsOwnSectionAndExplicitLighting(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRInheritedRoad"));
        var section=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"green")
                .withLighting(new StreetLights.Config(StreetLights.Side.RIGHT,33));
        var store=blank();var selected=new ListTag();var original=new ArrayList<RoadGraph.Segment>();
        for(boolean horizontal:List.of(true,false)){
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(horizontal?-650:0,horizontal?76:64,horizontal?0:-650));
            var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(horizontal?650:0,horizontal?76:64,horizontal?0:650));
            var curve=RoadCurve.line(a.position(),b.position());
            var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),section,5));
            // Existing roads arrive as bounded work sections. A synthetic 1.3 km single
            // edge exceeds the per-section footprint budget before interchange fitting.
            var sections=RoadJunctions.workSections(road,80);
            for(var part:sections){original.add(part);store.graph.insert(store.graph.revision(),part);store.spatial.install(part);}
            var crossing=new Point3(0,a.position().y(),0);
            var pick=sections.stream().min(Comparator.comparingDouble(part->{
                var path=part.ribbon();return path.station(Gantries.project(path,crossing)).center().distance(crossing);
            })).orElseThrow();
            var row=new CompoundTag();row.putUUID("Id",pick.edge().id());row.putLong("Version",store.graph.versionOf(pick.edge().id()));selected.add(row);
        }
        var input=new CompoundTag();input.putString("Style","CLOVERLEAF");input.put("Selected",selected);input.putBoolean("AdjustEndpoints",true);
        // B-mode settings left in a packet must not redefine an existing connection.
        InterchangeOptions.write(input,new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,false));
        var plan=InterchangeEditor.plan(player,store,input);
        for(var road:plan.after())if(!road.edge().profile().roadClass().connector()){
            var profile=road.edge().profile();
            h.assertTrue(profile.roadClass()==CrossSection.RoadClass.ORDINARY&&LaneTapers.lanes(profile).size()==4,"A 模式被模板参数改成了八车道高速");
            h.assertTrue(profile.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.PLANTING)&&profile.bands().stream().noneMatch(b->b.kind()==CrossSection.Kind.BARRIER),"A 模式重置了既有中央分隔");
            h.assertTrue(profile.lighting().spacing()==33&&profile.lighting().side()!=StreetLights.Side.OFF,"A 模式覆盖了用户的路灯配置");
        }
        for(var road:original){
            h.assertTrue(store.graph.segment(road.edge().id()).edge().profile().equals(section),"预览修改了原路");
            h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(road)).edge().profile().lighting().equals(section.lighting()),"旧路读档后被新的默认值重置");
        }
        h.succeed();
    }
    private static GraphStorage blank(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private InterchangeOptionsWorldTests(){}
}
