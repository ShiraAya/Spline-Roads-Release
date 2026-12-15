package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class InterchangeTrafficSideTests {
    @GameTest(template="flat_plot")
    public static void fittedRampsRespectTrafficAndPreserveTheSelectedRoads(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRTrafficSide"));
        var custom=new CrossSection("asymmetric",1,List.of(
            StandardSections.band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,1.5),
            StandardSections.band("west",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4.7),
            StandardSections.band("east",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,3.8),
            StandardSections.band("edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,1.0)));
        var left=StandardSections.mirror(custom);
        for(var section:List.of(CrossSection.TWO_LANE,custom,left))for(boolean mirror:List.of(false,true)){
            var input=new CompoundTag();var change=preview(player,section,section,null,mirror,input);
            var roads=change.after();
            var lanes=roads.stream().filter(s->InterchangeLayout.weavingSide(s.edge().profile())!=0).toList();
            h.assertTrue(lanes.stream().map(s->s.edge().alignment()).distinct().count()==4,"应有四条共通段");
            for(var lane:lanes){
                int inner=InterchangeLayout.weavingSide(lane.edge().profile());
                h.assertTrue(inner==(section==left?1:-1),"交织虚线没有跟随现场通行侧");
                var r=lane.ribbon();var a=r.station(r.length()/2);boolean matched=false;
                for(var main:roads){
                    if(main.edge().interchange()==null||main.edge().profile().roadClass().connector())continue;
                    var path=main.ribbon();var ss=path.stations();
                    for(int i=1;i<ss.size();i++){
                        var s=ss.get(i-1);var v=ss.get(i).center().sub(s.center());var d=a.center().sub(s.center());
                        double t=(d.x()*v.x()+d.z()*v.z())/(v.x()*v.x()+v.z()*v.z());if(t<0||t>1)continue;
                        var at=s.center().mix(ss.get(i).center(),t);
                        double tangent=a.rightX()*s.rightX()+a.rightZ()*s.rightZ();
                        if(Math.abs(tangent)<.99||Math.abs(at.y()-a.center().y())>.06||at.distance(a.center())>20)continue;
                        double side=(a.center().x()-at.x())*s.rightX()+(a.center().z()-at.z())*s.rightZ();
                        var traffic=LaneTapers.lanes(main.edge().profile());var adjacent=traffic.get(side<0?0:traffic.size()-1);
                        h.assertTrue((adjacent.flow()==CrossSection.Flow.FORWARD)==(tangent>0),"共通段与相邻主路逆向");
                        matched=true;
                    }
                }
                h.assertTrue(matched,"没有测到共通段的相邻主路");
            }
            for(var tag:input.getList("FittedPorts",Tag.TAG_COMPOUND)){
                var tip=GraphStorage.point((CompoundTag)tag);var seams=new ArrayList<Map<String,Point3>>();
                for(var road:roads){
                    boolean start=road.start().position().distance(tip)<1e-5;
                    if(!start&&road.end().position().distance(tip)>1e-5)continue;
                    var path=road.ribbon();var st=path.station(start?0:path.length());var positions=new HashMap<String,Point3>();
                    for(var lane:LaneTapers.lanes(road.edge().profile()))positions.put(lane.id(),st.at(lane.center()));
                    seams.add(positions);
                }
                h.assertTrue(seams.size()==2,"每个模板端口须接回原路");
                for(var e:seams.get(0).entrySet())h.assertTrue(e.getValue().distance(seams.get(1).get(e.getKey()))<.02,"非对称车道在原路接口换边");
            }
        }
        var one=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o2_one")).findFirst().orElseThrow();
        for(var other:List.of(one,left))try{
            preview(player,custom,other,null,false,new CompoundTag());h.fail("不相容路臂生成了逆向匝道");
        }catch(IllegalArgumentException expected){
            h.assertTrue(expected.getMessage().contains("路臂")&&(other==one?expected.getMessage().contains("机动车道"):expected.getMessage().contains("通行侧相反")),"缺少具体路臂及原因");
        }
        for(var remote:List.of(one,left))try{
            preview(player,custom,custom,remote,false,new CompoundTag());h.fail("接回远端分段时未检查交通方向");
        }catch(IllegalArgumentException expected){
            h.assertTrue(expected.getMessage().contains("实际接回路段")&&(remote==one?expected.getMessage().contains("机动车道"):expected.getMessage().contains("通行侧相反")),"应按接回的原路分段检查交通方向");
        }
        h.succeed();
    }
    private static EditHistory.Change preview(ServerPlayer p,CrossSection horizontal,CrossSection vertical,CrossSection remote,boolean mirror,CompoundTag input){
        var blank=new CompoundTag();blank.putInt("Schema",1);var store=GraphStorage.read(blank);var selected=new ListTag();
        for(boolean x:List.of(false,true)){
            // The two source alignments deliberately run in different compass directions.
            var a=new Point3(x?640:0,x?76:64,x?0:-640);var b=new Point3(-a.x(),a.y(),-a.z());
            var n=new RoadGraph.Node(UUID.randomUUID(),a);var m=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
            var road=new RoadGraph.Segment(n,m,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),n.id(),m.id(),c.out(),c.in(),x?horizontal:vertical,5,RoadGraph.Structure.AUTO));
            if(!x&&remote!=null){
                var parts=RoadJunctions.splitAt(road,.54);road=parts.get(0);var tail=parts.get(1);var e=tail.edge();
                var ext=new RoadGraph.Segment(tail.start(),tail.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),remote,5,e.structure()).withAlignment(e.alignment()));
                store.graph.insert(store.graph.revision(),ext);store.spatial.install(ext);
            }
            store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
            var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
        }
        input.put("Selected",selected);input.putString("Style","CLOVERLEAF");input.putString("Op","interchange");input.putBoolean("Mirror",mirror);
        input.putBoolean("AdjustEndpoints",true);
        return InterchangeEditor.plan(p,store,input);
    }
    private InterchangeTrafficSideTests(){}
}
