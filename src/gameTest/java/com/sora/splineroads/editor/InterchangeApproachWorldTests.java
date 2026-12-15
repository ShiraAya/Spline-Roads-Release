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
public final class InterchangeApproachWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=100)
    public static void wideSurveyedMainEndsRemainOutsideFittedTemplate(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRWideApproach"));
        var empty=new CompoundTag();empty.putInt("Schema",1);var store=GraphStorage.read(empty);
        var section=StandardSections.divided(8,CrossSection.RoadClass.HIGHWAY,"green");
        var selected=new ListTag();
        for(var source:List.of(JunctionWorldTests.street(player.getUUID(),-128,71,0,128,71,0),
                JunctionWorldTests.street(player.getUUID(),0,64,-128,0,64,128))){
            var road=new RoadGraph.Segment(source.start(),source.end(),source.edge().withProfile(section));
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
            var choice=new CompoundTag();choice.putUUID("Id",road.edge().id());choice.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(choice);
        }
        var input=new CompoundTag();input.putString("Style","TURBINE");input.put("Selected",selected);input.putBoolean("AdjustEndpoints",true);
        var change=InterchangeEditor.plan(player,store,input);
        var ports=input.getList("FittedPorts",Tag.TAG_COMPOUND).stream().map(t->GraphStorage.point((CompoundTag)t)).toList();
        var approaches=change.after().stream().filter(r->r.edge().interchange()==null).toList();
        h.assertTrue(approaches.size()==4,"八车道短主路缺少四条端部连接");
        for(var road:approaches){
            boolean fromPort=ports.contains(road.start().position());
            var from=fromPort?road.start().position():road.end().position();var to=fromPort?road.end().position():road.start().position();
            var axis=to.sub(from);double length=Math.hypot(axis.x(),axis.z());
            h.assertTrue(length>=47.99,"既有道路外端落在适配后的主路端口内侧");
            double previous=Double.NEGATIVE_INFINITY;
            for(int i=0;i<=100;i++){
                double t=fromPort?i/100.:1-i/100.;var delta=road.curve().at(t).sub(from);
                double along=(delta.x()*axis.x()+delta.z()*axis.z())/length;
                h.assertTrue(along>=previous-1e-7,"接回既有主路的曲线折返形成回环");previous=along;
            }
        }
        input.putBoolean("AdjustEndpoints",false);
        try{InterchangeEditor.plan(player,store,input);h.fail("端点固定时仍移动了不足长度的八车道主路");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("端点固定"),"端点策略返回了无关错误");}
        h.succeed();
    }
    private InterchangeApproachWorldTests(){}
}
