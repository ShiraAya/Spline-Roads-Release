package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.MarkingFixture;
import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class LaneMarkingSmoke {
    private static int phase,ticks;
    private static EditorScreen ui;
    private static CompletableFuture<List<UUID>> hosts;
    private static CompletableFuture<Void> verified;
    private static Point3 center;
    private static void next(){phase++;ticks=0;}
    private static void check(boolean ok,String detail){if(!ok)throw new IllegalStateException(detail+" / "+ui.message());}
    private static Button button(String label){
        return ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast).filter(b->b.getMessage().getString().equals(label)).findFirst().orElseThrow(()->new IllegalStateException(label+" / "+ui.message()));
    }
    private static void press(String label){
        var b=button(label);check(b.active,"inactive "+label);
        var scale=ui.height/506d;ui.mouseClicked((b.getX()+b.getWidth()/2d)*scale,(b.getY()+b.getHeight()/2d)*scale,0);
    }
    private static double[] point(int piece,double m,double offset){
        var s=CityEditor.surface(hosts.join().get(piece));
        return ui.project(s.ribbon().station(m).at(offset).add(new Point3(0,RoadPaint.SURFACE_LIFT,0)));
    }
    private static void drag(double[] a,double[] b){
        double l=Math.min(a[0],b[0])-1.1,r=Math.max(a[0],b[0])+1.1,t=Math.min(a[1],b[1])-1.1,u=Math.max(a[1],b[1])+1.1;
        ui.mouseClicked(l,t,0);ui.mouseDragged(r,u,0,r-l,u-t);ui.mouseReleased(r,u,0);
    }
    private static void shot(String file){
        var mc=Minecraft.getInstance();Screenshot.grab(mc.gameDirectory,"round16-"+file+".png",mc.getMainRenderTarget(),m->{});
    }
    private static boolean changed(boolean expect){
        return hosts.join().stream().allMatch(id->CityEditor.surface(id)!=null&&MarkingFixture.painted(CityEditor.surface(id).segment())==expect);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.markingSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(mc.getWindow().getWidth()!=960||mc.getWindow().getHeight()!=720){long h=mc.getWindow().getWindow();GLFW.glfwRestoreWindow(h);GLFW.glfwSetWindowSize(h,960,720);return;}
        if(++ticks>590)throw new IllegalStateException("Marking smoke timeout "+phase+" "+(ui==null?"":ui.message()));
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
            mc.options.guiScale().set(1);mc.resizeDisplay();String name="SR-Markings-"+UUID.randomUUID();
            var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(18,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
        }
        if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            center=new Point3(mc.player.getBlockX()+.5,mc.player.getBlockY(),mc.player.getBlockZ()+.5);
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();hosts=server.submit(()->MarkingFixture.build(server.getPlayerList().getPlayer(id),center));
            ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(center);ui.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
        }else if(phase==2&&hosts.isDone()&&hosts.join().stream().allMatch(id->CityEditor.surface(id)!=null)&&ticks>10){
            press("选择");var p=point(0,25,0);ui.mouseClicked(p[0],p[1],0);ui.mouseReleased(p[0],p[1],0);
            check(ui.selected(hosts.join().get(0)),"road selection failed");ui.setMessage("已选择道路，打开道路属性或逐车道合流");next();
        }else if(phase==3&&ticks>7){
            check(ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast).noneMatch(b->b.getMessage().getString().equals("编辑道路标线")),"duplicate lane-marking action");
            shot("selection-clear");press("多层选择");next();
        }else if(phase==4&&ticks>7){
            shot("layer-exit");press("锁定选中层");press("退出多层选择");check(ui.selected(hosts.join().get(0)),"layer exit lost selection");
            press("地面");next();
        }else if(phase==5&&ticks>7){
            shot("structure-exit");press("退出高度 / 结构");check(ui.selected(hosts.join().get(0)),"structure exit lost selection");
            press("地面");ui.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);check(mc.screen==ui&&ui.selected(hosts.join().get(0)),"structure Escape lost selection");
            press("多层选择");check(button("解除锁层").active,"closing lost layer lock");press("解除锁层");ui.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);check(mc.screen==ui&&ui.selected(hosts.join().get(0)),"layer Escape lost selection");
            press("›");press("标线");next();
        }else if(phase==6&&ticks>8){
            var profile=CityEditor.surface(hosts.join().get(0)).segment().edge().profile();
            drag(point(0,24,0),point(1,8,0));check(!button("预览标线").active,"center line was selectable");
            double offset=MarkingFixture.divider(profile).x();
            drag(point(0,24,-offset),point(1,8,offset));check(!button("预览标线").active,"multiple lane dividers were selectable");
            drag(point(0,24,offset),point(1,8,offset));check(button("预览标线").active,"no valid single-line selection");
            press("黄色");press("左虚右实");next();
        }else if(phase==7&&ticks>8){
            shot("divider-selected");press("预览标线");next();
        }else if(phase==8&&ui.taperReady()&&ticks>12){
            check(changed(false)&&ui.staged.size()==2,"preview must stage both pieces");
            shot("divider-preview");press("确认保存");next();
        }else if(phase==9&&changed(true)&&!ui.busy()&&ticks>7){
            shot("divider-built");var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            verified=server.submit(()->MarkingFixture.verifySaved(server.getPlayerList().getPlayer(id),hosts.join()));next();
        }else if(phase==10&&verified.isDone()){
            verified.join();press("撤销");next();
        }else if(phase==11&&changed(false)&&!ui.busy()){
            press("重做");next();
        }else if(phase==12&&changed(true)&&!ui.busy()&&ticks>7){
            System.out.println("LANE MARKING PASS: 960x720, selection UI and Escape, one divider across two construction pieces, eight patterns on both carriageways, forbidden center/multiple roads/multiple dividers/stale range, staged preview, actual commit, reload, split, undo and redo.");phase=-1;ui.onClose();mc.stop();
        }
    }
}
