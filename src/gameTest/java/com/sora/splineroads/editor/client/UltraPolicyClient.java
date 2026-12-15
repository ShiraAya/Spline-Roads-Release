package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Run -PultraClient=policy on a disposable copy of the normal Ultra seed. */
public final class UltraPolicyClient {
    private static final Point3 CENTER=new Point3(512,-60,512);
    private static CompletableFuture<List<RoadGraph.Segment>> fixture;
    private static EditorScreen editor;
    private static int pick;
    private static long frame;

    private static void click(double x,double y){
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);
    }
    private static void press(String name){
        var b=editor.children().stream().filter(c->c instanceof Button button&&button.active
            &&button.getMessage().getString().equals(name)).map(Button.class::cast).findFirst()
            .orElseThrow(()->new IllegalStateException("Missing "+name+" / "+editor.message()));
        double scale=editor.height/506d;
        click((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale);
    }
    private static void open(Minecraft mc)throws Exception{
        editor=new EditorScreen(mc);mc.setScreen(editor);
        for(var name:List.of("yaw","pitch","zoom","pivot")){
            var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);
            switch(name){
                case "yaw" -> f.setFloat(editor,0);
                case "pitch" -> f.setFloat(editor,85);
                case "zoom" -> f.setDouble(editor,97);
                case "pivot" -> f.set(editor,new Vec3(CENTER.x(),CENTER.y(),CENTER.z()+9));
            }
        }
        var camera=EditorScreen.class.getDeclaredMethod("updateCamera");camera.setAccessible(true);camera.invoke(editor);
        press("自动立交");press("样式列表");press("苜蓿叶");frame=editor.renderedScreenFrames();
    }
    private static boolean backdropReady(Minecraft mc){
        // Wait for the visible vanilla terrain as well as the five road surfaces.
        for(int x=-104;x<=104;x+=16)for(int z=-40;z<=56;z+=16)
            if(!mc.levelRenderer.isChunkCompiled(BlockPos.containing(CENTER.x()+x,CENTER.y()-1,CENTER.z()+z)))return false;
        return true;
    }
    public static boolean tick()throws Exception{
        var mc=Minecraft.getInstance();
        if(fixture==null){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            fixture=server.submit(()->{
                var p=server.getPlayerList().getPlayer(id);
                if(GraphStorage.in(p.serverLevel()).graph.edges().size()!=8)throw new IllegalStateException("Use a fresh copy of the Ultra seed");
                p.teleportTo(p.serverLevel(),CENTER.x()-40,CENTER.y(),CENTER.z(),-90,0);
                return UltraPolicyTests.build(p,CENTER);
            });
            return false;
        }
        if(!fixture.isDone())return false;
        var roads=fixture.join();
        for(var road:roads)if(CityEditor.surface(road.edge().id())==null)return false;
        if(editor==null){open(mc);return false;}
        if(editor.renderedScreenFrames()-frame<5)return false;
        if(pick==0&&editor.renderedScreenFrames()-frame<150&&!backdropReady(mc))return false;
        if(pick==4||pick==8){
            try(var shot=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                shot.writeToFile(Path.of(pick==4?"ultra-policy-interchange.png":"ultra-policy-ramp.png"));
            }
            if(pick==4)press("匝道");
        }
        var road=roads.get(pick==8?4:pick%4);
        var path=road.ribbon();var lane=LaneTapers.lanes(road.edge().profile()).get(1);
        var target=path.station(32).at(lane.center());var xy=editor.project(target);
        if(xy==null)throw new IllegalStateException("Offscreen policy pick "+target);
        click(xy[0],xy[1]);
        UltraClient.log("policy pick="+pick+" target="+target+" message="+editor.message());
        if(pick==8){
            var start=editor.freeRampSession().start();
            if(start==null||!road.edge().id().equals(start.hostRoadId()))throw new IllegalStateException("Ordinary road did not snap");
            editor.onClose();return true;
        }
        if(!(pick<4?InterchangeLayout.SLOW_ROAD_HINT:NewRampPolicy.REASON).equals(editor.message())||editor.prepared()||!editor.interchangePreview.isEmpty()
                ||editor.freeRampSession().start()!=null||editor.selected(road.edge().id()))
            throw new IllegalStateException("Restricted selection accepted or reason missing: "+editor.message());
        pick++;frame=editor.renderedScreenFrames();return false;
    }
    private UltraPolicyClient(){}
}
