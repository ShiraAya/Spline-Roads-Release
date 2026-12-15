package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.FourthRoundTests;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import org.lwjgl.glfw.GLFW;

final class TemplatePlacementSmoke {
    private static EditorScreen ui;
    private static int stage,ticks,repeats;
    private static long originalRequest;
    private static java.util.Set<?> originalBuilders;
    private static long originalCapacity;
    private static java.util.Set<?> builders()throws Exception{
        var field=RoadMesh.class.getDeclaredField("freeBuilders");field.setAccessible(true);
        return java.util.Set.copyOf((java.util.Collection<?>)field.get(null));
    }
    private static long capacity(java.util.Set<?> builders)throws Exception{
        var field=com.mojang.blaze3d.vertex.BufferBuilder.class.getDeclaredField("buffer");field.setAccessible(true);
        long bytes=0;for(var builder:builders)bytes+=((java.nio.ByteBuffer)field.get(builder)).capacity();
        return bytes;
    }
    private static CompletableFuture<Integer> built;

    private static Button button(String prefix){
        return ui.children().stream().filter(c->c instanceof Button).map(c->(Button)c)
                .filter(b->b.getMessage().getString().startsWith(prefix)).max(java.util.Comparator.comparingInt(Button::getX)).orElseThrow(()->new IllegalStateException(prefix+" / "+ui.message()));
    }
    private static void press(String label){
        var b=button(label);if(!b.active)throw new IllegalStateException("按钮未激活 "+label);
        double scale=ui.height/506.;double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;
        ui.mouseClicked(x,y,0);ui.mouseReleased(x,y,0);
    }
    private static long serial()throws Exception{
        var field=EditorScreen.class.getDeclaredField("request");field.setAccessible(true);return field.getLong(ui);
    }
    private static void click(double x,double y,int button){ui.mouseClicked(x,y,button);ui.mouseReleased(x,y,button);}
    private static void next(){stage++;ticks=0;}

    static void tick(Minecraft mc,Point3 center)throws Exception{
        ticks++;
        if(ticks>8400)throw new IllegalStateException("立交等待超时 "+stage+" "+ui.message());
        if(ticks%200==0)System.out.println("TEMPLATE stage="+stage+" "+ui.message());
        if(stage==0){
            ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(center);ui.keyPressed(GLFW.GLFW_KEY_T,0,0);
            press("自动立交");press("A · 既有主路");ui.mouseScrolled(ui.width*.5,ui.height*.5,-14);
            for(var style:InterchangeLayout.Style.choices(4)){
                if(style==InterchangeLayout.Style.SPUI)break;
                press(style.label);
            }
            for(int i=0;i<12;i++)press("旋转 "+(i*15)+"°");
            var angle=EditorScreen.class.getDeclaredField("templateAngle");angle.setAccessible(true);
            if(angle.getInt(ui)!=180)throw new IllegalStateException("模板旋转角度不符");
            next();return;
        }
        double x=ui.width*.5,y=ui.height*.5;
        if(stage==1&&ticks>15){
            click(x,y,0);originalRequest=serial();next();return;
        }
        if(stage==2&&ui.interchangePreview.stream().anyMatch(road->road.mesh!=null)){
            if(ui.interchangePreview.size()!=55)throw new IllegalStateException("预览路段数 "+ui.interchangePreview.size());
            var current=builders();long bytes=capacity(current);
            if(current.isEmpty()||bytes==0)throw new IllegalStateException("模板未分配绘制缓冲");
            if(originalBuilders==null){originalBuilders=current;originalCapacity=bytes;}
            else if(!originalBuilders.equals(current)||originalCapacity!=bytes)throw new IllegalStateException("重复放置时持续分配原生暂存区");
            var first=ui.interchangePreview.get(0);
            for(int i=0;i<64;i++)click(x+(i%4)*2,y,0);
            if(serial()!=originalRequest||ui.interchangePreview.get(0)!=first)throw new IllegalStateException("重复点地面重新分配了预览");
            click(x,y,1);
            if(!ui.interchangePreview.isEmpty()||button("确认建造").active)throw new IllegalStateException("右键未撤销预览");
            for(int i=0;i<5;i++)click(x,y,1);
            if(++repeats<6){stage=1;ticks=0;return;}
            click(x,y,0);next();return;
        }
        if(stage==3&&!ui.interchangePreview.isEmpty()){
            long request=serial();ui.mouseClicked(x,y,0);
            for(int i=1;i<=20;i++)ui.mouseDragged(x+i,y,0,1,0);
            if(serial()!=request||ui.templateShift.length()<.1)throw new IllegalStateException("拖动期间重复预检或模板未移动");
            ui.mouseReleased(x+20,y,0);
            if(serial()!=request+1)throw new IllegalStateException("松手没有唯一的新预检");
            next();return;
        }
        if(stage==4&&button("确认建造").active){
            try(var frame=Screenshot.takeScreenshot(mc.getMainRenderTarget())){frame.writeToFile(Path.of("template-spui-ready.png"));}
            System.out.println("TEMPLATE ready "+ui.message());
            press("确认建造");next();return;
        }
        if(stage==5&&!ui.busy()&&ui.message().startsWith("已提交后台施工")){
            next();return;
        }
        if(stage==6&&ticks%12==0){
            if(built!=null&&!built.isDone())return;
            if(built!=null&&built.join()>=0){
                if(built.join()!=55)throw new IllegalStateException("建造段数 "+built.join());
                String result="PASS 6 placements at 180 degrees, 384 redundant clicks, 36 right clicks, 20 drag events, one confirmed SPUI job, saved 55/55 pieces; reused "+originalBuilders.size()+" native staging buffers totaling "+originalCapacity+" bytes";
                Files.writeString(Path.of("template-spui-result.txt"),result);System.out.println("TEMPLATE "+result);
                next();mc.stop();return;
            }
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
            built=server.submit(()->FourthRoundTests.templateBuilt(server.getPlayerList().getPlayer(owner)));
        }
    }
}

