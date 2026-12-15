package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.InterchangeWorldTests;
import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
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
public final class FacilityInteractionSmoke {
    private static EditorScreen ui;
    private static int phase,ticks,originalScale;
    private static CompletableFuture<List<UUID>> hosts;
    private static Point3 origin;
    private static double baseY,firstSpeed;
    private static void next(){phase++;ticks=0;}
    private static void check(boolean ok,String error){if(!ok)throw new IllegalStateException(error);}
    private static void press(String name){
        for(var c:ui.children())if(c instanceof Button b&&b.active&&b.getMessage().getString().equals(name)){
            double scale=ui.height/506d;ui.mouseClicked((b.getX()+b.getWidth()/2d)*scale,(b.getY()+b.getHeight()/2d)*scale,0);return;
        }
        throw new IllegalStateException("Missing "+name+" / "+ui.message());
    }
    private static EditBox field(String title){
        return ui.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(b->b.getMessage().getString().equals(title)).findFirst().orElseThrow(()->new IllegalStateException("Missing "+title+" / "+ui.message()));
    }
    private static Point3 at(int road,double meter){return CityEditor.surface(hosts.join().get(road)).ribbon().station(meter).center();}
    private static void click(Point3 p){
        var xy=ui.project(p);check(xy!=null,"point behind camera");
        ui.mouseClicked(xy[0],xy[1],0);ui.mouseReleased(xy[0],xy[1],0);
    }
    private static void shot(String name){var mc=Minecraft.getInstance();Screenshot.grab(mc.gameDirectory,"round15-"+name+"-"+mc.getWindow().getWidth()+".png",mc.getMainRenderTarget(),m->{});}
    private static void draftCheck(){check(ui.draft==null,"facility click created a road draft");}
    private static void expectMeter(String field,double value){
        check(Math.abs(Double.parseDouble(field(field).getValue())-value)<.15,"wrong station / "+field(field).getValue()+" vs "+value);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.facilityReviewSmoke")||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        int width=Integer.getInteger("sr.facilityWidth",1280);
        if(mc.getWindow().getWidth()!=width||mc.getWindow().getHeight()!=720){
            long handle=mc.getWindow().getWindow();
            GLFW.glfwRestoreWindow(handle);GLFW.glfwSetWindowSize(handle,width,720);
            if(++ticks>500)throw new IllegalStateException("Cannot restore isolated test viewport");
            return;
        }
        if(++ticks>500)throw new IllegalStateException("Facility test timed out "+phase+" / "+(ui==null?"":ui.message()));
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            originalScale=mc.options.guiScale().get();mc.options.guiScale().set(width<1100?1:3);mc.resizeDisplay();
            String name="SR-FacilityFeedback-"+UUID.randomUUID();
            var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
        }
        if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            origin=new Point3(mc.player.getBlockX()+.5,mc.player.getBlockY(),mc.player.getBlockZ()+.5);
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            hosts=server.submit(()->InterchangeWorldTests.rampHosts(server.getPlayerList().getPlayer(id),origin.x(),origin.y(),origin.z()));
            ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(origin);ui.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
        }else if(phase==2&&hosts.isDone()&&hosts.join().stream().allMatch(id->CityEditor.surface(id)!=null)&&ticks>12){
            baseY=mc.getCameraEntity().getY();ui.keyPressed(GLFW.GLFW_KEY_SPACE,0,0);next();
        }else if(phase==3&&ticks==6){
            ui.keyReleased(GLFW.GLFW_KEY_SPACE,0,0);firstSpeed=mc.getCameraEntity().getY()-baseY;press("+");
            baseY=mc.getCameraEntity().getY();ui.keyPressed(GLFW.GLFW_KEY_SPACE,0,0);next();
        }else if(phase==4&&ticks==6){
            ui.keyReleased(GLFW.GLFW_KEY_SPACE,0,0);double second=mc.getCameraEntity().getY()-baseY;
            check(firstSpeed>0&&Math.abs(second/firstSpeed-2)<.05,"camera speed multiplier unchanged");
            ui.locateJob(origin);ui.setMessage("相邻路段路面重叠，无法生成此路口。可用 0.00 m，需要 5.00 m。");next();
        }else if(phase==5&&ticks>8){
            shot("status-bottom-left");press("自动");press("隧道");next();
        }else if(phase==6&&ticks>7){
            shot("tunnel-fields");press("返回");press("选择");click(at(0,64));press("›");press("设施");press("龙门架 / 指路牌");next();
        }else if(phase==7&&ticks>6){
            click(at(0,59));expectMeter("里程",59);
            field("定位坐标 X Y Z").setValue(JobPanel.coordinates(at(0,67.25)));expectMeter("里程",67.25);
            field("里程").setValue("68.375");
            check(JobPanel.point(field("定位坐标 X Y Z").getValue()).distance(at(0,68.375))<.002,"station did not update world coordinates");
            press("预览设施");next();
        }else if(phase==8&&ui.taperReady()&&ticks>8){
            shot("gantry-preview");click(at(0,63));draftCheck();expectMeter("里程",63);
            check(!ui.taperReady(),"position change retained old plan");press("预览设施");next();
        }else if(phase==9&&ui.taperReady()){
            press("确认变更");next();
        }else if(phase==10&&CityEditor.surface(hosts.join().get(0)).segment().edge().gantries().size()==1&&ui.message().equals("变更已保存")){
            click(at(1,64));draftCheck();press("路内收费站");next();
        }else if(phase==11&&ticks>6){
            click(at(1,61));expectMeter("站中心里程",61);
            field("定位坐标 X Y Z").setValue(JobPanel.coordinates(at(1,66.25)));expectMeter("站中心里程",66.25);press("预览站区");next();
        }else if(phase==12&&(ui.taperReady()||ui.facilityQueueReady())&&ticks>8){
            shot("inline-preview");click(at(1,64));expectMeter("站中心里程",64);draftCheck();press("预览站区");next();
        }else if(phase==13&&(ui.taperReady()||ui.facilityQueueReady())){
            press("确认变更");next();
        }else if(phase==14&&CityEditor.surfaces().stream().anyMatch(surface->surface.segment().edge().toll()!=null)){
            click(origin);draftCheck();ui.openJobs();next();
        }else if(phase==15){
            var error=new CompoundTag();error.putBoolean("JobReply",true);error.putUUID("JobId",hosts.join().get(0));error.putString("Phase","PLAN");
            error.putBoolean("Paused",true);error.putString("ErrorText","相邻路段在 (430.32, 56.00, 254.11) 路面重叠：可用 0.00 m，需要 5.00 m");
            ui.receive(error);
            if(ticks>9){shot("paused-job-layout");System.out.println("FACILITY INTERACTION PASS: 2x actual camera travel, gantry and toll picked and positioned before and after preview, no road draft, both facilities built.");ui.onClose();mc.options.guiScale().set(originalScale);mc.resizeDisplay();phase=-1;mc.stop();}
        }
    }
}
