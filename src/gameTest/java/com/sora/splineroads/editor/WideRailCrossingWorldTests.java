package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class WideRailCrossingWorldTests {
    @GameTest(templateNamespace="sr_crossing",template="flat_plot",timeoutTicks=800)
    public static void savedTrackAndWideBusRoadKeepTheCrossingClear(GameTestHelper h){
        var level=h.getLevel();
        var at=h.absolutePos(new BlockPos(688,0,3496));
        level.getChunkAt(at);
        double y=level.getMinBuildHeight()+4;
        var center=new Point3(at.getX()+.5,y,at.getZ()+.5);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SavedRailQA"));
        player.setGameMode(GameType.CREATIVE);
        player.moveTo(center.x(),center.y(),center.z());
        var sampled=new ArrayList<Point3>();
        for(int x=-53;x<=53;x++)sampled.add(center.add(new Point3(x,0,0)));
        buildAndVerify(player,new RoadGraph.RailPath(List.of("persisted-track"),sampled));
        h.succeed();
    }
    private static CrossSection.Band band(String id,CrossSection.Kind k,CrossSection.Flow f,double w,double y){
        return new CrossSection.Band(id,k,f,w,y,"splineroads:road/asphalt");
    }
    private static RoadGraph.Segment segment(ServerPlayer player,Point3 a,Point3 b,CrossSection profile,RoadGraph.RailPath rail){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),start.id(),end.id(),
                c.out(),c.in(),profile,6,RoadGraph.Structure.GROUND,rail));
    }
    public static Point3 buildAndVerify(ServerPlayer player,RoadGraph.RailPath track){
        var built=RailBeds.arrange(List.of(track),new RailFittings(true,true,true,24,6.5,false,RailFittings.Fence.MESH),0).get(0);
        var p=built.path().points();var center=p.get(0).mix(p.get(p.size()-1),.5);
        var bed=segment(player,p.get(0),p.get(p.size()-1),new CrossSection("bed",1,List.of(new CrossSection.Band("bed",
                CrossSection.Kind.RAILBED,CrossSection.Flow.NONE,built.width(),0,"minecraft:smooth_stone"))),built.path());
        var bands=new ArrayList<CrossSection.Band>();var none=CrossSection.Flow.NONE;
        for(int side:new int[]{-1,1}){
            var half=new ArrayList<CrossSection.Band>();var f=side<0?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            half.add(new CrossSection.Band("walk"+side,CrossSection.Kind.WALK,none,10,.15,"minecraft:smooth_stone",CrossSection.Planting.FLOWERS,8,true));
            half.add(band("shoulder"+side,CrossSection.Kind.SHOULDER,none,.5,0));
            half.add(band("cycle"+side,CrossSection.Kind.CYCLE,f,4,.12));
            half.add(new CrossSection.Band("garden"+side,CrossSection.Kind.PLANTING,none,1,.18,"minecraft:grass_block",CrossSection.Planting.FLOWERS,8,false));
            half.add(band("bus"+side,CrossSection.Kind.BUS,f,4,0));
            half.add(band("outerMotor"+side,CrossSection.Kind.MOTOR,f,4,0));
            half.add(band("innerMotor"+side,CrossSection.Kind.MOTOR,f,4,0));
            if(side>0)Collections.reverse(half);
            bands.addAll(half);if(side<0)bands.add(band("barrier",CrossSection.Kind.BARRIER,none,1,.1));
        }
        var road=segment(player,center.add(new Point3(-4,0,-36)),center.add(new Point3(4,0,36)),new CrossSection("feedback_crossing",1,bands),RoadGraph.RailPath.NONE);
        var store=GraphStorage.in(player.serverLevel());VisualFeedbackScene.build(player,store,List.of(bed));VisualFeedbackScene.build(player,store,List.of(road));
        var loaded=GraphStorage.read(store.save(new CompoundTag()));var r=loaded.graph.segment(road.edge().id());var b=loaded.graph.segment(bed.edge().id());
        if(r.edge().crossings().size()!=1||b.edge().crossings().size()!=1||!b.edge().rail().sources().equals(track.sources()))throw new IllegalStateException("道口或真实铁轨标识丢失");
        var window=r.edge().crossings().get(0);var ribbon=r.ribbon();double mid=(window.from()+window.to())/2,left=-r.edge().profile().width()/2;
        for(var band:bands){
            double x=left+band.width()/2;left+=band.width();
            if(!ribbon.dividerOpening(mid,x,0)||Math.abs(ribbon.band(ribbon.station(mid),x).center().y()+band.height()-center.y())>.001||
                    ribbon.dividerOpening(window.from()-4,x,0))throw new IllegalStateException("道口铺面或引道高度错误 "+band.id());
        }
        var inside=Streetscape.parts(r,ribbon,List.of()).stream().filter(v->{
            double d=Gantries.project(ribbon,v.a().mix(v.b(),.5));return d>window.from()+.3&&d<window.to()-.3;
        }).count();
        if(inside!=0)throw new IllegalStateException("铁道路口内残留花坛、护栏或盲道件 "+inside);
        if(Streetscape.parts(r,ribbon,List.of()).stream().noneMatch(v->v.surface()==RoadFixtures.Surface.SOIL))throw new IllegalStateException("道口以外未保留绿化");
        if(RoadFixtures.fixed(b,b.ribbon()).stream().noneMatch(v->v.solid()&&!v.visible()&&v.height()==1.65))throw new IllegalStateException("铁路网栏未建成");
        var rail=b.ribbon();var opening=b.edge().crossings().get(0);
        var railParts=RoadFixtures.fixed(b,rail);
        var wires=railParts.stream().filter(v->v.color()==0xff444a4d).toList();
        var hangers=railParts.stream().filter(v->v.color()==0xff464c50).toList();
        if(wires.isEmpty()||hangers.isEmpty()||wires.get(0).a().distance(hangers.get(0).a())>.01||
                wires.get(wires.size()-1).b().distance(hangers.get(hangers.size()-1).a())>.01)
            throw new IllegalStateException("接触线未收至两端吊点");
        for(int i=1;i<wires.size();i++)if(wires.get(i).a().distance(wires.get(i-1).b())>.001)throw new IllegalStateException("道口跨越中存在断线");
        if(railParts.stream().anyMatch(v->v.color()==0xff848c8e&&RailCrossings.open(b.edge(),Gantries.project(rail,v.a()))))
            throw new IllegalStateException("道口范围内存在接触网支柱");
        for(double d=opening.from();d<opening.to();d+=.25){
            final double sample=d;
            if(wires.stream().noneMatch(w->Gantries.project(rail,w.a())<=sample+.001&&Gantries.project(rail,w.b())>=sample-.001))
                throw new IllegalStateException("道口上方接触线未覆盖 "+d);
        }
        var stripes=RoadPaint.strips(r,ribbon,ribbon);
        for(var line:RoadPaint.lines(r.edge().profile())){
            var flow=RoadPaint.dividerFlow(r.edge().profile(),line.key());if(flow==CrossSection.Flow.NONE)continue;
            boolean forward=flow==CrossSection.Flow.FORWARD;double near=forward?window.from()-1.7:window.to()+1.7;
            for(double delta=.05;delta<12;delta+=.25){
                double at=near+(forward?-delta:delta);
                if(stripes.stream().noneMatch(s->s.left()<line.x()&&s.right()>line.x()&&s.a().length()<=at&&s.b().length()>=at))
                    throw new IllegalStateException("道口进口分道实线残缺 "+line.name());
            }
        }
        var divider=RoadPaint.lines(r.edge().profile()).stream().filter(l->RoadPaint.dividerFlow(r.edge().profile(),l.key())==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
        var rules=new HashMap<>(r.edge().profile().markings());double near=window.from()-1.7;
        var local=divider.standard().paint(new RoadPaint.Range(near-11+r.edge().paintPhase(),near-1+r.edge().paintPhase(),RoadPaint.Pattern.DASH_YELLOW));
        rules.put(divider.key(),local);
        var custom=new RoadGraph.Segment(r.start(),r.end(),r.edge().withProfile(r.edge().profile().withMarkings(rules)));
        var edited=RoadPaint.strips(custom,ribbon,ribbon);
        for(double at=near-10.94;at<near-1.1;at+=.3){
            double sample=at,phase=(at+r.edge().paintPhase())%6;if(Math.abs(phase-3)<.001)continue;
            var ink=edited.stream().filter(s->s.left()<divider.x()&&s.right()>divider.x()&&s.a().length()<=sample&&s.b().length()>=sample).toList();
            if(phase<3?ink.size()!=1||ink.get(0).color()!=0xffcc40:!ink.isEmpty())throw new IllegalStateException("道口默认实线覆盖了手绘黄虚线");
        }
        var arrows=JunctionMarkings.railApproachArrows(r,ribbon,ribbon);
        if(arrows.size()!=18)throw new IllegalStateException("双向六车道应各有一支直行箭头，实际面片数 "+arrows.size());
        for(int i=0;i<arrows.size();i+=3){
            var stem=arrows.get(i);var tip=arrows.get(i+2);
            if(Math.abs(Gantries.project(ribbon,tip.a())-mid)>=Math.abs(Gantries.project(ribbon,stem.a())-mid))
                throw new IllegalStateException("道口直行箭头未指向停止线");
        }
        return center;
    }
    private WideRailCrossingWorldTests(){}
}
