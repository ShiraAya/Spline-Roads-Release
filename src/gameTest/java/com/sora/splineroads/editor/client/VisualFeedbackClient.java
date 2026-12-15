package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.VisualFeedbackScene;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.level.ServerPlayer;

final class VisualFeedbackClient {
    private static final VisualFeedbackScene scene=new VisualFeedbackScene();
    private static final List<String> results=new ArrayList<>();
    private static int stage,ticks;
    private static CompletableFuture<?> pending;
    private static final Path output=Path.of("visual-feedback");
    private static void next(){stage++;ticks=0;System.out.println("VISUAL FEEDBACK stage "+stage);}
    private static void capture(String name)throws Exception{
        var mc=Minecraft.getInstance();
        try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(output.resolve(name+".png"));}
    }
    private static Point3 up(Point3 p,double x,double y,double z){return p.add(new Point3(x,y,z));}
    private static void curveCamera(double at,double x,double y,double z){
        var c=scene.curve.ribbon().station(at).center();StreetDetailsClientSmoke.camera(up(c,x,y,z),c,false);
    }
    private static void night(){
        var path=scene.curve.ribbon();var start=path.station(1).at(1.8);
        StreetDetailsClientSmoke.camera(up(start,-5,.3,-.7),up(path.station(38).at(1.8),0,1.2,0),true);
    }
    private static void log(String message)throws Exception{
        results.add(message);Files.write(output.resolve("measurements.txt"),results);System.out.println("VISUAL FEEDBACK "+message);
    }
    static void run(Minecraft mc,Point3 center,String world)throws Exception{
        Files.createDirectories(output);var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        java.util.function.Supplier<ServerPlayer> player=()->server.getPlayerList().getPlayer(id);
        if(++ticks>6000)throw new IllegalStateException("验收超时 阶段 "+stage);
        if(stage==0){
            log("world="+world);pending=server.submit(()->scene.start(player.get(),center));next();return;
        }
        if(!pending.isDone())return;
        Object response=pending.join();
        switch(stage){
            case 1 -> {pending=server.submit(()->scene.pollSide(player.get()));next();}
            case 2 -> {
                if(response==null){pending=server.submit(()->scene.pollSide(player.get()));return;}
                log(response.toString());log("curve world light blocks="+scene.lightCount());
                if(Boolean.getBoolean("sr.visualRoadOnly")){curveCamera(65,5,9,-8);stage=5;ticks=0;return;}
                var p=scene.tower;StreetDetailsClientSmoke.camera(up(p,-6,3.3,12),up(p,0,-.9,0),false);next();
            }
            case 3 -> {if(ticks>90){capture("01-悬索桥塔顶");var p=scene.tower;StreetDetailsClientSmoke.camera(up(p,-18,13,37),up(p,10,-6,-2),false);next();}}
            case 4 -> {if(ticks>65){capture("02-悬索桥全景");curveCamera(65,5,9,-8);next();}}
            case 5 -> {if(ticks>65){capture("03-弯道近景");curveCamera(65,18,25,-30);next();}}
            case 6 -> {if(ticks>65){capture("04-弯道中景");curveCamera(65,33,51,-65);next();}}
            case 7 -> {if(ticks>65){capture("05-弯道远景");night();next();}}
            case 8 -> {if(ticks>95){capture("06-整段夜景开灯");pending=server.submit(()->scene.lights(player.get(),false));next();}}
            case 9 -> {if(ticks>95){capture("07-同机位关闭光源");pending=server.submit(()->scene.lights(player.get(),true));next();}}
            case 10 -> {if(ticks>95){capture("08-同机位恢复光源");if(Boolean.getBoolean("sr.visualRoadOnly")){log("Finished curved road and night camera captures");mc.stop();next();return;}var p=scene.junction;StreetDetailsClientSmoke.camera(up(p,9,47,28),p,false);next();}}
            case 11 -> {if(ticks>90){capture("09-后台建成单边路口");pending=server.submit(()->scene.startInterchange(player.get()));next();}}
            case 12 -> {pending=server.submit(()->scene.pollInterchange(player.get()));next();}
            case 13 -> {
                if(response==null){pending=server.submit(()->scene.pollInterchange(player.get()));return;}
                log(response.toString());var p=scene.interchange;
                mc.options.renderDistance().set(26);
                StreetDetailsClientSmoke.camera(up(p,0,282,.05),p,false);next();
            }
            case 14 -> {if(ticks>175){capture("10-苜蓿非定向匝道俯视");var p=scene.interchange;StreetDetailsClientSmoke.camera(up(p,0,148,.03),p,false);next();}}
            case 15 -> {if(ticks>115){capture("11-苜蓿非定向匝道中央构造");log("Finished all camera captures");mc.stop();next();}}
        }
    }
}
