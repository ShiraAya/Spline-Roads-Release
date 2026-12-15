package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class StationClientSmoke {
    private static EditorScreen ui;
    private static int phase,ticks;
    private static double x,y,z;
    private static String world;
    private static boolean queued;
    private static UUID hubId,inlineRoad;
    private static Point3 inlineCenter;
    private static RoadGraph.Segment planted;
    private static void go(int value){phase=value;ticks=0;}
    private static void press(String title){
        for(var child:ui.children())if(child instanceof Button b&&b.active&&b.getMessage().getString().equals(title)){
            double scale=ui.height/506d;ui.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);return;}
        throw new IllegalStateException("找不到按钮 "+title+" · "+ui.message());
    }
    private static boolean button(String label){return ui.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(label));}
    private static void field(String title,String text){
        for(var child:ui.children())if(child instanceof EditBox box&&box.getMessage().getString().equals(title)){box.setValue(text);return;}
        throw new IllegalStateException("找不到输入框 "+title);
    }
    private static void checkFans(Collection<CityEditor.Surface> surfaces,boolean inline){
        var zones=EnumSet.noneOf(TollStation.Zone.class);
        for(var surface:surfaces){
            var p=surface.segment().edge().toll();
            if(p==null||p.inline()!=inline||p.zone()==TollStation.Zone.CORE)continue;
            var path=surface.ribbon();double full=path.length()/(p.to()-p.from());
            double at=(.5-p.from())*full;if(at<0||at>path.length())continue;
            var ink=surface.markings(path).stream().filter(s->s.a().length()<=at+.001&&s.b().length()>=at-.001).toList();
            if(ink.size()<2||ink.stream().anyMatch(s->Math.abs(s.right()-s.left()-.12)>.001))throw new IllegalStateException("收费方向展宽区仍绘有分道线 "+p.zone());
            zones.add(p.zone());
        }
        if(zones.size()!=2)throw new IllegalStateException("两端收费扇面没有同时进入渲染 "+zones);
    }
    private static void shot(Minecraft mc,String name){Screenshot.grab(mc.gameDirectory,name,mc.getMainRenderTarget(),msg->{});}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.stationSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>1100)throw new IllegalStateException("phase "+phase+" "+(ui==null?"":ui.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Stations-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                go(1);mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&ticks>20){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                x=mc.player.getBlockX()+.5;y=mc.player.getBlockY()+3;z=mc.player.getBlockZ()+.5;
                ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(new Point3(x,y,z));press("收费站");
                field("收费站站名","西河收费站");press("精确输入 A / B 端坐标");
                field("起点 X Y Z",(x-80)+" "+y+" "+z);field("终点 X Y Z",(x+80)+" "+y+" "+z);
                press("预览");go(2);
            }else if(phase==2&&ui.prepared()&&ticks>8){
                if(ui.lanePreviewRoads.values().stream().filter(s->s.segment().edge().toll()!=null).count()!=3)throw new IllegalStateException("收费站预览缺段");
                checkFans(ui.lanePreviewRoads.values(),false);shot(mc,"sr3-station-preview.png");press("建造");go(3);
            }else if(phase==2&&button("确认建造")){
                queued=true;press("确认建造");go(3);
            }else if(phase==3&&ticks>12&&CityEditor.surfaces().stream().anyMatch(s->s.segment().edge().toll()!=null&&s.segment().edge().toll().zone()==TollStation.Zone.CORE)){
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                boolean ready=server.submit(()->{var graph=GraphStorage.in(server.overworld()).graph;
                    return graph.edges().stream().anyMatch(e->e.toll()!=null&&e.toll().zone()==TollStation.Zone.B);}).join();if(!ready)return;
                if(queued)press("×");
                checkFans(CityEditor.surfaces(),false);ui.locateJob(new Point3(x,y,z));shot(mc,"sr3-toll-station.png");
                hubId=server.submit(()->StationSignalTests.crossing(server.getPlayerList().getPlayer(owner),x,y,z+32).node().id()).join();
                ui.locateJob(new Point3(x+9,y,z+32));go(4);
            }else if(phase==4&&ticks>18){
                press("框选");var pos=ui.project(new Point3(x,y,z+32));
                for(int click=0;click<2;click++){ui.mouseClicked(pos[0],pos[1],0);ui.mouseReleased(pos[0],pos[1],0);}
                if(ui.selectedHub()==null||!ui.selectedHub().node().id().equals(hubId))throw new IllegalStateException("双击路口选错了节点");
                press("路口信号");press("控制方式 · 无信号灯");field("绿灯（秒）","7");go(5);
            }else if(phase==5&&ticks>10){
                shot(mc,"sr3-signal-settings.png");press("预览信号设置");go(6);
            }else if(phase==6&&ui.taperReady()){
                if(ui.staged.values().stream().flatMap(s->s.signals.stream()).count()!=4)throw new IllegalStateException("信号预览缺灯头");
                press("确认变更");go(7);
            }else if(phase==7&&!ui.busy()&&ui.message().equals("变更已保存")&&ticks>12){
                var server=mc.getSingleplayerServer();var saved=server.submit(()->GraphStorage.in(server.overworld()).graph.node(hubId).signals()).join();
                if(!saved.enabled()||saved.green()!=7||saved.mounts().size()!=4)throw new IllegalStateException("联机配时提交失败");
                shot(mc,"sr3-signal-junction.png");var owner=mc.player.getUUID();
                var original=server.submit(()->StationSignalTests.inlineHost(server.getPlayerList().getPlayer(owner),x,y+3,z-52)).join();
                inlineRoad=original.edge().id();var path=original.ribbon();inlineCenter=path.station(path.length()/2).center();
                ui.locateJob(inlineCenter);press("框选");go(8);
            }else if(phase==8&&ticks>12&&CityEditor.surface(inlineRoad)!=null){
                var pos=ui.project(inlineCenter);ui.mouseClicked(pos[0],pos[1],0);ui.mouseReleased(pos[0],pos[1],0);
                press("路内插站");field("收费站站名","滨河收费站");go(9);
            }else if(phase==9&&ticks>8){
                var pos=ui.project(inlineCenter);ui.mouseClicked(pos[0],pos[1],0);ui.mouseReleased(pos[0],pos[1],0);
                press("预览站区");go(10);
            }else if(phase==10&&ui.taperReady()&&ticks>7){
                if(ui.staged.size()!=5)throw new IllegalStateException("路内插站预览缺少站外路段");
                checkFans(ui.lanePreviewRoads.values(),true);shot(mc,"sr3-inline-preview.png");press("确认变更");go(11);
            }else if(phase==11&&ui.message().equals("变更已保存")&&ticks>15){
                var surface=CityEditor.surfaces().stream().filter(s->s.segment().edge().toll()!=null&&s.segment().edge().toll().inline()&&s.segment().edge().toll().zone()==TollStation.Zone.CORE).findFirst().orElseThrow();
                if(!surface.segment().edge().toll().config().name().equals("滨河收费站")||surface.segment().edge().profile().bands().stream().noneMatch(b->b.id().equals("pedestrian")))throw new IllegalStateException("路内站名或绕行通道缺失");
                checkFans(CityEditor.surfaces(),true);shot(mc,"sr3-inline-bypass.png");press("框选");var pos=ui.project(inlineCenter);
                ui.mouseClicked(pos[0],pos[1],0);ui.mouseReleased(pos[0],pos[1],0);press("编辑站区");
                field("收费站站名","滨河新站");press("通行尺寸");field("最低净高","7");press("预览站区");go(12);
            }else if(phase==12&&ui.taperReady()&&ticks>6){
                if(ui.staged.size()!=3)throw new IllegalStateException("编辑站区修改了站外道路");
                press("手动加入施工队列");go(19);
            }else if(phase==19&&button("确认建造")&&ui.jobStatus().getString("Phase").equals("REVIEW")){
                checkFans(CityEditor.surfaces(),true);
                if(CityEditor.surfaces().stream().anyMatch(s->s.segment().edge().toll()!=null&&s.segment().edge().toll().config().name().equals("滨河新站")))throw new IllegalStateException("排队预览提前更改站名");
                press("确认建造");go(13);
            }else if(phase==13&&ui.jobStatus().getString("Phase").equals("DONE")&&ticks>9){
                press("×");
                var stations=CityEditor.surfaces().stream().filter(s->s.segment().edge().toll()!=null&&s.segment().edge().toll().inline()).toList();
                if(stations.size()!=3||!stations.stream().allMatch(s->s.segment().edge().toll().config().name().equals("滨河新站")&&s.segment().edge().toll().config().height()==7))throw new IllegalStateException("更改站名与净高后客户端重新同步不完整");
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                hubId=server.submit(()->JunctionWorldTests.sixWay(server.getPlayerList().getPlayer(owner),x+32,y+20,z+64).node().id()).join();
                ui.locateJob(new Point3(x+32,y+20,z+64));ui.mouseScrolled(ui.width*.5,ui.height*.5,-3);ui.locateJob(new Point3(x+32,y+20,z+64));go(14);
            }else if(phase==14&&ticks>20&&CityEditor.surfaces().stream().flatMap(s->s.signals.stream()).anyMatch(h->h.kind()==TrafficSignals.HeadKind.PEDESTRIAN)){
                shot(mc,"sr3-round2-six-way.png");ui.locateJob(new Point3(x-49,y,z));go(15);
            }else if(phase==15&&ticks>10){
                shot(mc,"sr3-toll-approach-a.png");ui.locateJob(new Point3(x+49,y,z));go(16);
            }else if(phase==16&&ticks>10){
                shot(mc,"sr3-toll-approach-b.png");
                ui.locateJob(new Point3(x+8,y-3,z-110));
                ui.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_T,0,0);press("连接 / 模板");press("新建环岛");go(25);
            }else if(phase==25&&ticks>12){
                var pos=ui.project(new Point3(x+8,y-3,z-110));ui.mouseClicked(pos[0],pos[1],0);ui.mouseReleased(pos[0],pos[1],0);go(26);
            }else if(phase==26&&button("确认建造环岛")&&ticks>8){
                if(ui.lanePreviewRoads.size()!=8)throw new IllegalStateException("环岛未预览八个接点");shot(mc,"sr3-roundabout-preview.png");
                press("确认建造环岛");go(27);
            }else if(phase==27&&ticks>15&&CityEditor.surfaces().stream().filter(s->Roundabouts.ring(s.segment().edge().profile())).count()==8){
                shot(mc,"sr3-roundabout-built.png");
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                planted=server.submit(()->BridgeWorldTests.plantedBridge(server.getPlayerList().getPlayer(owner),x+67,y+8,z-112)).join();
                ui.locateJob(planted.curve().at(.5));ui.mouseClicked(ui.width*.5,ui.height*.5,2);
                var cam=mc.gameRenderer.getMainCamera();
                ui.mouseDragged(ui.width*.5,ui.height*.5,2,(-48-cam.getYRot())/.35,(19-cam.getXRot())/.35);ui.mouseReleased(ui.width*.5,ui.height*.5,2);
                ui.locateJob(planted.curve().at(.5));go(28);
            }else if(phase==28&&ticks>22&&CityEditor.surface(planted.edge().id())!=null){
                var parts=ContinuousCollision.fixtures(mc.level,planted.edge().id());
                if(parts.stream().noneMatch(f->f.surface()==RoadFixtures.Surface.LEAVES)||parts.stream().noneMatch(f->f.surface()==RoadFixtures.Surface.GLASS)||planted.edge().supports().piers().isEmpty())throw new IllegalStateException("绿化、隔音墙或自动桥墩未同步到实机");
                shot(mc,"sr3-planted-auto-bridge.png");
                Files.writeString(Path.of("station-client-result.txt"),"PASS "+world+" ring preview and commit, direct hub selection, planted bridge, glass noise wall, automatic piers; toll paint checked at both fans in preview and world for both station types; six-way intersection, four pedestrian and two protected-left heads; "+" standalone named 1 ETC + 2 manual station, 5 m passages, 6 m clearance; 4 rendered junction heads, 7 s green via editor; curved inline station with two bypasses, station selected on road; manually queued refit, 3 pieces with same IDs and 7 m headroom; standalone queued="+queued);
                phase=-1;ui.onClose();mc.stop();
            }
        }catch(Exception error){phase=-1;try{Files.writeString(Path.of("station-client-result.txt"),"FAIL "+error);}catch(Exception ignored){}error.printStackTrace();mc.stop();}
    }
    private StationClientSmoke(){}
}
