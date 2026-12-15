package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class TaperClientSmoke {
    private static EditorScreen editor;
    private static int phase,ticks;
    private static double x,y,z;
    private static String world;
    private static CompletableFuture<UUID> host;
    private static void go(int next){phase=next;ticks=0;}
    private static void press(String title){
        for(var c:editor.children())if(c instanceof Button b&&b.getMessage().getString().equals(title)&&b.active){
            double scale=editor.height/506.;editor.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);return;
        }
        throw new IllegalStateException("missing "+title+" / "+editor.message());
    }
    private static void aim(double px,double pz){
        var pt=editor.project(new Point3(px,y,pz));editor.mouseClicked(pt[0],pt[1],0);editor.mouseReleased(pt[0],pt[1],0);
    }
    private static void field(String name,String text){
        for(var child:editor.children())if(child instanceof EditBox box&&box.getMessage().getString().equals(name)){box.setValue(text);return;}
        throw new IllegalStateException("missing "+name);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.taperSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>600)throw new IllegalStateException("phase "+phase+" "+(editor==null?"":editor.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Taper-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                go(1);mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                x=mc.player.getBlockX()-18.5;y=mc.player.getBlockY()+3;z=mc.player.getBlockZ()+.5;
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                host=server.submit(()->TaperWorldTests.install(server.getPlayerList().getPlayer(owner),x,y,z));
                editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(new Point3(x+23.5,y,z+2));go(2);
            }else if(phase==2&&host.isDone()&&ticks>15){
                if(CityEditor.surface(host.join())==null)return;
                press("框选");aim(x+23.5,z+2);if(!editor.selected(host.join()))throw new IllegalStateException("host not selected");
                press("连接 / 模板");press("主路车道合流");press("拾取接入点");aim(x+23.5,z+2);press("预览渐变");go(3);
            }else if(phase==3&&editor.taperReady()){
                if(!editor.message().contains("12.00 m"))throw new IllegalStateException("unexpected range "+editor.message());
                if(editor.staged.size()!=2)throw new IllegalStateException("ordinary seam cut off the transition");
                var s=editor.staged.get(host.join());
                if(Math.abs(s.segment().edge().tapers().get(0).from()-23.5)>.015)throw new IllegalStateException("clicked anchor moved");
                go(4);
            }else if(phase==4&&ticks>10){
                Screenshot.grab(mc.gameDirectory,"sr3-taper-preview.png",mc.getMainRenderTarget(),msg->{});
                press("确认变更");go(5);
            }else if(phase==5&&!editor.busy()&&editor.message().equals("变更已保存")){
                var edge=CityEditor.surface(host.join()).segment().edge();var id=edge.tapers().get(0).id();
                var all=CityEditor.surfaces().stream().flatMap(s->s.segment().edge().tapers().stream()).filter(s->s.id().equals(id)).toList();
                double actual=all.stream().mapToDouble(s->Math.abs(s.to()-s.from())).sum();
                if(all.size()!=2||Math.abs(actual-12)>.015)throw new IllegalStateException("committed range "+actual);
                editor.locateJob(new Point3(x+12,y+10,z-22));press("高速");field("搜索道路","h1_one");press("单向 1 车道");
                if(editor.draftProfile().width()!=5.5||editor.draftProfile().bands().get(1).width()!=4.5)throw new IllegalStateException("wrong highway carriageway width");
                press("横截面");press("机动车道");press("添加组件");
                if(editor.draftProfile().bands().stream().filter(v->v.kind()==com.sora.splineroads.graph.CrossSection.Kind.MOTOR&&v.width()==4.5).count()!=2)
                    throw new IllegalStateException("added highway lane did not inherit 4.5 m");
                press("添加组件");
                if(editor.draftProfile().width()!=14.5)throw new IllegalStateException("a second added highway lane lost its road class");
                go(14);
            }else if(phase==14&&ticks>8){
                Screenshot.grab(mc.gameDirectory,"sr3-highway-width.png",mc.getMainRenderTarget(),msg->{});
                editor.returnToWorld();press("精确坐标");
                field("起点 X Y Z",x+" "+(y+10)+" "+(z-22));field("终点 X Y Z",(x+25)+" "+(y+10)+" "+(z-22));press("预览");go(12);
            }else if(phase==12&&editor.prepared()){press("建造");go(13);
            }else if(phase==13&&ticks>12&&editor.message().contains("已建成")){
                var built=mc.getSingleplayerServer().submit(()->GraphStorage.in(mc.getSingleplayerServer().overworld()).graph.edges().stream().filter(e->e.profile().width()==14.5)
                    .anyMatch(e->e.profile().roadClass()==com.sora.splineroads.graph.CrossSection.RoadClass.HIGHWAY&&e.profile().bands().stream().filter(b->b.width()==4.5).count()==3)).join();
                if(!built)throw new IllegalStateException("server road did not retain the three 4.5 m highway lanes");
                Files.writeString(Path.of("taper-client-result.txt"),"PASS "+world+" 32 m clipped to 12 m; added and built three 4.5 m highway lanes with two 0.5 m edge bands");
                phase=-1;editor.onClose();mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("taper-client-result.txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
    private TaperClientSmoke(){}
}
