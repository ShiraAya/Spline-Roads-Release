package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class CartographicJunctionTests {
    private static CrossSection section(boolean landscaped){
        var bands=new ArrayList<CrossSection.Band>();
        for(int side:new int[]{-1,1}){
            var half=new ArrayList<CrossSection.Band>();
            var flow=side<0?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            if(landscaped)half.add(new CrossSection.Band("walk"+side,CrossSection.Kind.WALK,CrossSection.Flow.NONE,10,0,"minecraft:smooth_stone",CrossSection.Planting.NONE,16,true));
            half.add(new CrossSection.Band("shoulder"+side,CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
            if(landscaped){
                half.add(new CrossSection.Band("cycle"+side,CrossSection.Kind.CYCLE,flow,4,0,"splineroads:road/asphalt"));
                half.add(new CrossSection.Band("green"+side,CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2,0,"minecraft:grass_block"));
                half.add(new CrossSection.Band("bus"+side,CrossSection.Kind.BUS,flow,4,0,"splineroads:road/asphalt"));
            }else for(int i=0;i<2;i++)half.add(new CrossSection.Band("outer"+side+i,CrossSection.Kind.MOTOR,flow,4,0,"splineroads:road/asphalt"));
            half.add(new CrossSection.Band("motor"+side,CrossSection.Kind.MOTOR,flow,4,0,"splineroads:road/asphalt"));
            if(side>0)Collections.reverse(half);
            bands.addAll(half);
            if(side<0)bands.add(new CrossSection.Band("median",CrossSection.Kind.BARRIER,CrossSection.Flow.NONE,1,0,"minecraft:smooth_stone"));
        }
        return new CrossSection("curb_test",1,bands);
    }
    private static boolean has(CartographicMesh mesh,Point3 point,CartographicMesh.Material material){
        var origin=point.add(new Point3(0,4,0));var down=new Point3(0,-1,0);
        return mesh.faces.stream().anyMatch(f->f.color()!=0&&f.material()==material&&Double.isFinite(f.triangle().ray(origin,down)));
    }
    @GameTest(templateNamespace="sr_crossing",template="flat_plot")
    public static void fourApproachesMatchCurbAndRoadSurfaces(GameTestHelper h)throws java.io.IOException{
        var node=new RoadGraph.Node(UUID.randomUUID(),new Point3(189.47,56,114.11));
        var index=new SpatialRoads();var owner=UUID.randomUUID();var arms=new ArrayList<RoadGraph.Segment>();
        var tips=List.of(new Point3(139.67,56,113.47),new Point3(240.51,56,114.76),new Point3(191.26,56,67.11),new Point3(187.92,56,154.81));
        for(int i=0;i<tips.size();i++){
            var tip=new RoadGraph.Node(UUID.randomUUID(),tips.get(i));var a=i%2==0?tip:node;var b=i%2==0?node:tip;
            var curve=RoadCurve.line(a.position(),b.position());var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),section(i<2),5);
            var road=new RoadGraph.Segment(a,b,edge);index.install(road);arms.add(road);
        }
        var hub=index.hub(node.id());h.assertTrue(hub!=null&&hub.cuts().size()==4,"未构建反馈中的四进口路口");
        for(int i=0;i<arms.size();i++){
            var road=arms.get(i);var id=road.edge().id();var path=index.ribbon(id);
            var mesh=CartographicMesh.decode(CartographicMesh.capture(index,id).encode());
            double cut=hub.cuts().get(id);boolean start=road.start().id().equals(node.id());
            double meter=start?cut+2.75:road.ribbon().length()-cut-2.75;
            double far=start?meter+7:meter-7;var at=path.station(meter);var intact=path.station(far);
            if(i<2){
                var tactile=mesh.faces.stream().filter(f->f.color()==0xffe1b849&&f.material()==CartographicMesh.Material.CONCRETE).toList();
                h.assertTrue(!tactile.isEmpty()&&tactile.stream().allMatch(CartographicMesh.Face::groundMarking),"旧路径的盲道色面应保留地图材质并从 DH 隐藏");
                h.assertTrue(mesh.faces.stream().anyMatch(f->!f.groundMarking()&&f.material()==CartographicMesh.Material.PAVING),"DH 实体人行道被移除");
                for(int side:new int[]{-1,1}){
                    var green=road.edge().profile().bands().stream().filter(b->b.id().equals("green"+side)).findFirst().orElseThrow();
                    var p=at.at(side*9.5);
                    h.assertTrue(path.asphaltSurface(green,meter,side*9.5)&&has(mesh,p,CartographicMesh.Material.ASPHALT)&&!has(mesh,p,CartographicMesh.Material.GREEN),"绿化带端头缺少真实的沥青面 "+p);
                    int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
                    var tile=new CartographicMesh.Tile(ChunkPos.asLong(x>>4,z>>4),List.of(mesh));
                    h.assertTrue(tile.at(x,55,z).is(Blocks.GRAY_CONCRETE),"端头采样仍是绿色方块 "+p);
                    h.assertTrue(has(mesh,intact.at(side*9.5),CartographicMesh.Material.GREEN)&&has(mesh,intact.at(side*20),CartographicMesh.Material.PAVING),"非开口绿化带或人行道被改写");
                }
                h.assertTrue(!has(mesh,at.at(0),CartographicMesh.Material.CONCRETE),"斑马线内保留了中央分隔带的混凝土底面");
            }else h.assertTrue(has(mesh,intact.at(0),CartographicMesh.Material.CONCRETE),"无斑马线进口丢失了原有中央护栏");
            var crossings=hub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.CROSSWALK||p.kind()==JunctionMarkings.Kind.STOP).toList();
            h.assertTrue(!crossings.isEmpty(),"近景路口缺少斑马线或停止线");
            for(var p:crossings){
                var origin=p.a().mix(p.c(),.5).add(new Point3(0,4,0));
                var ink=mesh.faces.stream().filter(f->f.material()==CartographicMesh.Material.INK&&Double.isFinite(f.triangle().ray(origin,new Point3(0,-1,0)))).toList();
                h.assertTrue(!ink.isEmpty()&&ink.stream().allMatch(CartographicMesh.Face::groundMarking),"缓存中的路口标线未与 DH 实体面分开");
            }
        }
        h.succeed();
    }
    @GameTest(templateNamespace="sr_crossing",template="flat_plot")
    public static void oldSurveyedTactileAndSignPaintKeepTheirRoles(GameTestHelper h)throws java.io.IOException{
        var origin=new Point3(0,60,0);var a=new RoadGraph.Node(UUID.randomUUID(),origin);
        var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(new Point3(0,0,40)));
        var curve=RoadCurve.line(a.position(),b.position());var id=UUID.randomUUID();
        var edge=new RoadGraph.Edge(id,UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),section(false),5);
        var rows=List.of(new RoadForm.Row(new Point3(0,0,0),1,0,26),new RoadForm.Row(new Point3(0,0,40),1,0,26));
        var p=new Point3(1,.2,8);var q=new Point3(2,.2,8);var r=new Point3(2,.2,10);
        var tactile=new RoadForm.Face(p,q,r,0xe9be42,RoadForm.Layer.WALL,.015);
        var printed=new RoadForm.Face(p,q,r,0xf4f3dc,RoadForm.Layer.WALL,.08);
        var form=RoadForm.decode(new RoadForm(UUID.randomUUID(),RoadForm.Kind.CLASSIC_ARM,rows,List.of(tactile,printed)).encode());
        var sign=new Gantries.Gantry(UUID.randomUUID(),origin.add(new Point3(0,0,20)),5,Gantries.Kind.SIGN,false,"示例","",128);
        var index=new SpatialRoads();index.install(new RoadGraph.Segment(a,b,edge.withForm(form).withGantries(List.of(sign))));
        var mesh=CartographicMesh.decode(CartographicMesh.capture(index,id).encode());
        h.assertTrue(form.groundMarking(form.faces().get(0))&&!form.groundMarking(form.faces().get(1)),"旧墙面盲道与实体标牌颜色未区分");
        var wall=mesh.faces.stream().filter(f->f.material()==CartographicMesh.Material.CONCRETE&&f.triangle().a().equals(origin.add(p))).toList();
        h.assertTrue(wall.stream().anyMatch(CartographicMesh.Face::groundMarking)&&wall.stream().anyMatch(f->!f.groundMarking()),"保存的旧设施面分类丢失");
        h.assertTrue(mesh.faces.stream().anyMatch(f->f.color()==0xff1c8a36&&!f.groundMarking()),"龙门架绿色标牌实体误入地面标记");
        h.succeed();
    }
    private CartographicJunctionTests(){}
}
