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
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class FeedbackClientSmoke {
    private static EditorScreen ui;
    private static int phase,ticks,frames;
    private static double x,y,z,baseY,maxJitter;
    private static float savedYaw;
    private static String world;
    private static UUID road,fixture;
    private static Vec3 previous;
    private static Point3 station;
    private static double[] anchorBefore;
    private static boolean firstPerson;
    private static Point3[] curvePoints;
    private static int initialBands;
    private static int obliqueLight,topLight;
    private static Point3 lightPoint;
    private static int sampleLight(Minecraft mc){
        var xy=ui.project(lightPoint);
        try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            int px=(int)Math.round(xy[0]*img.getWidth()/ui.width),py=(int)Math.round(xy[1]*img.getHeight()/ui.height);
            int[] values=new int[81];int i=0;
            for(int a=-4;a<=4;a++)for(int b=-4;b<=4;b++){int rgb=img.getPixelRGBA(px+a,py+b);values[i++]=((rgb&255)+((rgb>>8)&255)+((rgb>>16)&255))/3;}
            Arrays.sort(values);return values[40];
        }
    }
    private static double[] paletteFrom,paletteTo;
    private static final String QA_RESULT=" free curve via double click and Enter; draw-mode endpoint drag; palette double click, insertion and reorder";
    private static void go(int value){phase=value;ticks=0;}
    private static void check(boolean yes,String reason){if(!yes)throw new IllegalStateException(reason);}
    private static void press(String title){
        for(var c:ui.children())if(c instanceof Button b&&b.getMessage().getString().equals(title)&&b.active){
            double scale=ui.height/506d;ui.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);return;
        }
        throw new IllegalStateException("找不到 "+title+" / "+ui.message());
    }
    private static EditBox box(String label){
        for(var c:ui.children())if(c instanceof EditBox b&&b.getMessage().getString().equals(label))return b;
        throw new IllegalStateException("找不到 "+label);
    }
    private static void aim(Point3 p){var pt=ui.project(p);check(pt!=null,"投影失败");ui.mouseClicked(pt[0],pt[1],0);ui.mouseReleased(pt[0],pt[1],0);}
    private static void shot(String s){var mc=Minecraft.getInstance();Screenshot.grab(mc.gameDirectory,s,mc.getMainRenderTarget(),msg->{});}
    @SubscribeEvent public static void frame(RenderLevelStageEvent e){
        if(!Boolean.getBoolean("sr.feedbackSmoke")||e.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS||phase!=2)return;
        var cam=e.getCamera();var actual=cam.getPosition();
        if(previous!=null)maxJitter=Math.max(maxJitter,actual.distanceTo(previous));
        maxJitter=Math.max(maxJitter,actual.distanceTo(cam.getEntity().position()));
        maxJitter=Math.max(maxJitter,Math.abs(cam.getYRot()-savedYaw));
        maxJitter=Math.max(maxJitter,Math.abs(cam.getXRot()-90));previous=actual;frames++;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.feedbackSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>750)throw new IllegalStateException("phase "+phase+" "+(ui==null?"":ui.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
                firstPerson=net.minecraftforge.fml.ModList.get().isLoaded("firstperson");
                if(firstPerson)check((boolean)Class.forName("dev.tr7zw.firstperson.api.FirstPersonAPI").getMethod("isEnabled").invoke(null),"FirstPerson 未启用");
                world="SR3-Feedback-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                go(1);mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&ticks>20){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                x=mc.player.getBlockX()+.5;y=mc.player.getBlockY()+4;z=mc.player.getBlockZ()+.5;savedYaw=37;mc.player.setYRot(savedYaw);
                ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(new Point3(x,y,z));go(2);
            }else if(phase==2&&ticks>45&&frames>=20){
                check(maxJitter<1e-5,"静止相机抖动 "+maxJitter);
                check(mc.getCameraEntity().getType()==net.minecraft.world.entity.EntityType.MARKER,"相机有可见实体模型");
                var cam=mc.gameRenderer.getMainCamera();var right=new Vec3(cam.getLeftVector()).scale(-2);var test=cam.getPosition().add(new Vec3(cam.getLookVector()).scale(10)).add(right);
                check(ui.project(new Point3(test.x,test.y,test.z))[0]>ui.width/2d,"屏幕右侧投影被镜像");
                shot("sr3-feedback-camera.png");baseY=mc.getCameraEntity().getY();ui.keyPressed(GLFW.GLFW_KEY_SPACE,0,0);go(3);
            }else if(phase==3&&ticks>=8){
                ui.keyReleased(GLFW.GLFW_KEY_SPACE,0,0);check(mc.getCameraEntity().getY()>baseY+4,"空格没有上升");ui.keyPressed(GLFW.GLFW_KEY_LEFT_SHIFT,0,0);go(4);
            }else if(phase==4&&ticks>=8){
                ui.keyReleased(GLFW.GLFW_KEY_LEFT_SHIFT,0,0);check(Math.abs(mc.getCameraEntity().getY()-baseY)<1.01,"Shift 没有按相同速度下降");
                press("+0.0 m");press("精确坐标");box("起点 X Y Z").setValue((x-26)+" "+y+" "+z);box("终点 X Y Z").setValue((x+26)+" "+y+" "+z);press("预览");go(5);
            }else if(phase==5&&ui.prepared()){press("建造");go(6);
            }else if(phase==6&&ticks>8&&ui.message().contains("已建成")){
                road=CityEditor.surfaces().iterator().next().segment().edge().id();ui.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                ui.locateJob(new Point3(x+5,y,z));press("选择");go(19);
            }else if(phase==19&&ticks>5){
                aim(new Point3(x,y,z));check(ui.selected(road),"鼠标选路失败");
                anchorBefore=ui.project(new Point3(x,y,z));double a=ui.width*.5,b=ui.height*.50;
                ui.mouseClicked(a,b,2);ui.mouseDragged(a+38,b-40,2,38,-40);ui.mouseReleased(a+38,b-40,2);go(7);
            }else if(phase==7&&ticks>5){
                var anchorAfter=ui.project(new Point3(x,y,z));check(Math.hypot(anchorBefore[0]-anchorAfter[0],anchorBefore[1]-anchorAfter[1])<.15,"围绕选中路段转动时焦点漂移 "+Arrays.toString(anchorBefore)+" -> "+Arrays.toString(anchorAfter));
                ui.keyPressed(GLFW.GLFW_KEY_T,0,0);ui.keyPressed(GLFW.GLFW_KEY_F,0,0);press("›");press("设施");press("龙门架 / 指路牌");press("在路面点选安装位置");go(8);
            }else if(phase==8&&ticks>5){
                aim(new Point3(x-12,y,z));check(Math.abs(Double.parseDouble(box("里程").getValue())-14)<.1,"安装点不在点击里程");
                box("主文字").setValue("西河大道");box("副文字").setValue("XIHE ROAD");go(25);
            }else if(phase==25&&ticks>5){shot("sr3-feedback-gantry-pick.png");press("预览设施");go(9);
            }else if(phase==9&&ui.taperReady()){press("确认变更");go(10);
            }else if(phase==10&&ticks>7&&ui.message().equals("变更已保存")){
                var g=CityEditor.surface(road).segment().edge().gantries().get(0);fixture=g.id();
                ui.locateJob(new Point3(x-12,y+7,z));press("‹");press("选择");go(11);
            }else if(phase==11&&ticks>6){
                aim(new Point3(x-12.39,y+9,z+2));
                var g=CityEditor.surface(road).segment().edge().gantries().get(0);
                var anchor=g.anchor();station=new Point3(anchor.x(),anchor.y()+g.clearance()*.5,anchor.z());
                anchorBefore=ui.project(station);
                double a=ui.width*.5,b=ui.height*.5;
                ui.mouseClicked(a,b,2);ui.mouseDragged(a+18,b-23,2,18,-23);ui.mouseReleased(a+18,b-23,2);go(27);
            }else if(phase==27&&ticks>5){
                var pos=ui.project(station);
                check(Math.hypot(anchorBefore[0]-pos[0],anchorBefore[1]-pos[1])<.15,"旋转龙门架时架位焦点漂移");
                double a=ui.width*.5,b=ui.height*.5;
                ui.mouseClicked(a,b,2);ui.mouseDragged(a-18,b+23,2,-18,23);ui.mouseReleased(a-18,b+23,2);go(28);
            }else if(phase==28&&ticks>5){
                press("在路面移动架位");go(12);
            }else if(phase==12&&ticks>4){
                aim(new Point3(x+3,y,z));check(Math.abs(Double.parseDouble(box("里程").getValue())-29)<.2,"已建设施定位错误");
                press("预览修改");go(13);
            }else if(phase==13&&ui.taperReady()){press("确认变更");go(14);
            }else if(phase==14&&ticks>8&&ui.message().equals("变更已保存")){
                var server=mc.getSingleplayerServer();
                var g=server.submit(()->GraphStorage.in(server.overworld()).graph.segment(road).edge().gantries().get(0)).join();
                check(g.id().equals(fixture)&&g.text().equals("西河大道")&&Math.abs(g.anchor().x()-x-3)<.2,"移动设施丢失身份、文字或位置");
                station=g.anchor();ui.locateJob(new Point3(station.x(),y+6.5,z));go(15);
            }else if(phase==15&&ticks>5){
                var cam=mc.gameRenderer.getMainCamera();double a=ui.width*.5,b=ui.height*.5;
                ui.mouseClicked(a,b,2);ui.mouseDragged(a,b,2,(-90-cam.getYRot())/.35,(7-cam.getXRot())/.35);ui.mouseReleased(a,b,2);go(16);
            }else if(phase==16&&ticks>5){
                ui.locateJob(new Point3(station.x(),y+6.5,z));ui.mouseScrolled(ui.width*.5,ui.height*.5,5);go(17);
            }else if(phase==17&&ticks>7){
                shot("sr3-feedback-sign-front.png");double a=ui.width*.5,b=ui.height*.5;ui.mouseClicked(a,b,2);ui.mouseDragged(a,b,2,180/.35,0);ui.mouseReleased(a,b,2);ui.locateJob(new Point3(station.x(),y+6.5,z));go(18);
            }else if(phase==18&&ticks>6){
                shot("sr3-feedback-sign-back.png");ui.locateJob(new Point3(x+7,y,z));ui.keyPressed(GLFW.GLFW_KEY_T,0,0);press("选择");go(20);
            }else if(phase==20&&ticks>5){
                aim(new Point3(x+8,y,z));press("›");press("设施");press("龙门架 / 指路牌");press("新建龙门架");press("指路龙门架");press("限速牌");go(21);
            }else if(phase==21&&ticks>6){
                shot("sr3-feedback-font.png");press("车道指示");press("路口预告");press("设备框架");press("指路龙门架");
                box("里程").setValue("44");press("预览设施");go(22);
            }else if(phase==22&&ui.taperReady()){press("确认变更");go(23);
            }else if(phase==23&&ui.message().equals("变更已保存")&&ticks>5){
                var surface=CityEditor.surface(road);
                check(!surface.speedSymbols.isEmpty()&&surface.segment().edge().gantries().stream().anyMatch(g->g.kind()==Gantries.Kind.SPEED&&g.text().isEmpty()),"空文字限速牌没有图案");
                var center=surface.ribbon().station(44).center();ui.locateJob(new Point3(center.x(),center.y()+6.7,center.z()+2));go(26);
            }else if(phase==26&&ticks>6){
                var cam=mc.gameRenderer.getMainCamera();double a=ui.width*.5,b=ui.height*.5;ui.mouseClicked(a,b,2);ui.mouseDragged(a,b,2,(-90-cam.getYRot())/.35,(7-cam.getXRot())/.35);ui.mouseReleased(a,b,2);
                var surface=CityEditor.surface(road);var speed=surface.segment().edge().gantries().stream().filter(g->g.kind()==Gantries.Kind.SPEED).findFirst().orElseThrow();
                var target=Gantries.symbols(speed,surface.ribbon(),surface.segment().edge().profile()).get(0).a();
                ui.mouseScrolled(a,b,4);ui.locateJob(new Point3(target.x(),target.y()-1.6,target.z()));go(24);
            }else if(phase==24&&ticks>7){
                checkSpeedBoardPixels(mc);shot("sr3-feedback-empty-speed.png");
                ui.keyPressed(GLFW.GLFW_KEY_T,0,0);ui.locateJob(new Point3(x,y-4,z+64));ui.mouseScrolled(ui.width*.5,ui.height*.5,-12);
                ui.locateJob(new Point3(x,y-4,z+64));press("绘制");press("直线");go(30);
            }else if(phase==30&&ticks>10){
                curvePoints=new Point3[]{new Point3(x-16,y-4,z+62),new Point3(x-8,y-4,z+63),new Point3(x,y-4,z+65),new Point3(x+8,y-4,z+66),new Point3(x+16,y-4,z+65)};
                for(var at:curvePoints)aim(at);
                check(!ui.prepared()&&ui.message().contains("5 个点"),"左键经过点提前完成或丢点 "+ui.message());
                ui.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);go(31);
            }else if(phase==31&&ui.prepared()&&ticks>4){
                check(ui.message().contains("1 条道路"),"自由曲线出现内部路口 "+ui.message());
                var end=ui.project(curvePoints[4]);var to=ui.project(new Point3(x+18,y-4,z+66));
                ui.mouseClicked(end[0],end[1],0);ui.mouseDragged(to[0],to[1],0,to[0]-end[0],to[1]-end[1]);ui.mouseReleased(to[0],to[1],0);go(32);
            }else if(phase==32&&ui.prepared()&&ticks>5){
                check(ui.jobEnd().distance(new Point3(x+18,y-4,z+66))<.15,"绘制模式拖动终点未生效 "+ui.jobEnd());
                shot("sr3-round2-free.png");press("建造");go(33);
            }else if(phase==33&&ui.message().contains("已建成")&&ticks>6){
                ui.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                ui.locateJob(new Point3(x,y-4,z+84));go(34);
            }else if(phase==34&&ticks>5){
                aim(new Point3(x-12,y-4,z+84));aim(new Point3(x,y-4,z+83));
                var end=new Point3(x+12,y-4,z+84);aim(end);aim(end);go(35);
            }else if(phase==35&&ui.prepared()&&ticks>5){
                check(ui.message().contains("1 条道路"),"双击未完成自由曲线");press("取消");press("横截面");
                initialBands=ui.draftProfile().bands().size();
                double scale=ui.height/506d;double px=40*scale,py=190*scale;
                for(int i=0;i<2;i++){ui.mouseClicked(px,py,0);ui.mouseReleased(px,py,0);}
                check(ui.draftProfile().bands().size()==initialBands+1,"双击组件未添加");
                paletteFrom=new double[]{40*scale,122*scale};paletteTo=new double[]{220*scale,200*scale};
                ui.mouseClicked(paletteFrom[0],paletteFrom[1],0);ui.mouseDragged(paletteTo[0],paletteTo[1],0,paletteTo[0]-paletteFrom[0],paletteTo[1]-paletteFrom[1]);go(36);
            }else if(phase==36&&ticks>5){
                shot("sr3-round2-drop.png");ui.mouseReleased(paletteTo[0],paletteTo[1],0);
                var bands=ui.draftProfile().bands();
                check(bands.size()==initialBands+2&&bands.get(0).kind()==CrossSection.Kind.MOTOR,"拖入组件没有插在首位");
                var id=bands.get(0).id();double scale=ui.height/506d;
                double left=217,right=ui.logicalWidth()-222;
                double ax=(left+(right-left)*bands.get(0).width()/ui.draftProfile().width()/2)*scale,bx=(right-1)*scale,by=212*scale;
                ui.mouseClicked(ax,by,0);ui.mouseDragged(bx,by,0,bx-ax,0);ui.mouseReleased(bx,by,0);
                check(ui.draftProfile().bands().get(bands.size()-1).id().equals(id),"已有组件拖动没有保留身份和顺序");
                go(37);
            }else if(phase==37&&ticks>8){
                double scale=ui.height/506d;
                for(int index:new int[]{1,3})for(int click=0;click<2;click++){
                    double px=40*scale,py=(122+index*34)*scale;ui.mouseClicked(px,py,0);ui.mouseReleased(px,py,0);
                }
                check(ui.draftProfile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.BUS),"公交道未加入断面");
                var walk=ui.draftProfile().bands().stream().filter(b->b.kind()==CrossSection.Kind.WALK).findFirst().orElseThrow();
                check(walk.height()==.15,"新建人行道默认高度错误");
                box("组件宽度").setValue("3.2");press("路侧设施");go(41);
            }else if(phase==41&&ticks>6){
                check(ui.draftProfile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.WALK&&Math.abs(b.width()-3.2)<1e-6),"翻页丢失宽度");
                shot("sr3-third-section-furniture.png");press("基本参数");go(42);
            }else if(phase==42&&ticks>6){
                shot("sr3-third-section-bands.png");press("返回");
                press("自动");press("桥梁");press("返回");press("隧道");press("返回");
                press("自动立交");press("A · 既有主路");press("4 向立交");press("5 向立交");press("6 向立交");
                aim(new Point3(x,y-4,z));go(40);
            }else if(phase==40&&!ui.interchangePreview.isEmpty()&&ticks>5){
                check(ui.interchangePreview.size()>3,"模板预览缺少道路");shot("sr3-third-template.png");
                press("›");press("设施");press("‹");press("绘制");
                lightPoint=new Point3(x-8,y,z+2);ui.locateJob(lightPoint);
                var server=mc.getSingleplayerServer();server.submit(()->{server.overworld().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);server.overworld().setDayTime(6000L);}).join();
                double a=ui.width*.5,b=ui.height*.5;var cam=mc.gameRenderer.getMainCamera();
                ui.mouseClicked(a,b,2);ui.mouseDragged(a,b,2,0,(38-cam.getXRot())/.35);ui.mouseReleased(a,b,2);ui.locateJob(lightPoint);go(38);
            }else if(phase==38&&ticks>12){
                obliqueLight=sampleLight(mc);shot("sr3-light-38.png");ui.keyPressed(GLFW.GLFW_KEY_T,0,0);ui.locateJob(lightPoint);go(39);
            }else if(phase==39&&ticks>12){
                topLight=sampleLight(mc);shot("sr3-light-90.png");
                Files.writeString(Path.of("feedback-road-light.txt"),"38deg="+obliqueLight+" 90deg="+topLight);
                check(Math.abs(topLight-obliqueLight)<=15,"同一路面转到俯视明显变暗 "+obliqueLight+" -> "+topLight);
                ui.onClose();check(mc.getCameraEntity()==mc.player,"退出未恢复玩家视角");
                Files.writeString(Path.of("feedback-client-result"+(firstPerson?"-firstperson":"-vanilla")+".txt"),"PASS "+world+" FirstPerson="+firstPerson+" frames="+frames+" maxPoseError="+maxJitter+" road and gantry orbit <0.15 px; Space and Shift; placement 14 m -> 29 m via direct selection; signed board; blank speed limit symbols; player view restored"+QA_RESULT);
                phase=-1;mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("feedback-client-result"+(firstPerson?"-firstperson":"-vanilla")+".txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
    private static void checkSpeedBoardPixels(Minecraft mc){
        try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            int red=0,blue=0;
            for(int py=pixels.getHeight()/4;py<3*pixels.getHeight()/4;py++){
                for(int px=pixels.getWidth()/3;px<2*pixels.getWidth()/3;px++){
                    int color=pixels.getPixelRGBA(px,py);
                    int r=color&255,g=(color>>>8)&255,b=(color>>>16)&255;
                    if(r>65&&r>g*2&&r>b*2)red++;
                    if(b>55&&b>r*2&&b>g*1.35)blue++;
                }
            }
            check(red>20&&blue>20,"没有在限速牌正面看到红蓝图案 "+red+" / "+blue);
        }
    }
    private FeedbackClientSmoke(){}
}

