package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.UltraEndpointFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import static com.sora.splineroads.editor.UltraEndpointFixture.*;

/** -PultraClient=endpoint in a copy of the SR-Ultra seed. The inner continuation is built exclusively by editor clicks. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class UltraEndpointClient {
    private static int phase,ticks;
    private static long frame,started=System.nanoTime();
    private static CompletableFuture<Site> fixture;
    private static CompletableFuture<String> audit;
    private static Site site;
    private static EditorScreen editor;
    private static UUID alignment;

    private static void log(String line){
        System.out.println("[SR Ultra endpoint] "+line);
        try{Files.writeString(Path.of("ultra-endpoint.log"),line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
    }
    private static void next(){
        phase++;ticks=0;frame=editor==null?0:editor.renderedScreenFrames();started=System.nanoTime();
    }
    private static void check(boolean ok,String reason){if(!ok)throw new IllegalStateException(reason+(editor==null?"":" / "+editor.message()));}
    private static void capture(Minecraft mc,String suffix) throws Exception{
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of("ultra-endpoint-"+suffix+".png"));
        }
    }
    private static void click(double x,double y){
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);
    }
    private static void pick(Point3 p){
        var xy=editor.project(p);check(xy!=null,"Offscreen "+p);
        click(xy[0],xy[1]);log("pick "+p+" -> "+editor.message());
    }
    private static void press(String name){
        var b=editor.children().stream().filter(c->c instanceof Button button&&button.active&&button.getMessage().getString().equals(name))
                .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing "+name+" / "+editor.message()));
        double scale=editor.height/506d;
        click((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale);
        log("press "+name+" -> "+editor.message());
    }
    private static boolean settled(){return ticks>=8&&editor.renderedScreenFrames()>=frame+3;}
    private static boolean present(UUID id){
        return CityEditor.surfaces().stream().anyMatch(s->s.segment().edge().alignment().equals(id)&&s.segment().start().socket()!=null);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!"endpoint".equals(System.getProperty("sr.ultraClient"))||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks%100==1)log("phase="+phase+" ticks="+ticks+(editor==null?"":" "+editor.message()));
            check(System.nanoTime()-started<180_000_000_000L,"Timeout phase "+phase);
            switch(phase){
                case 0 -> {
                    if(mc.screen==null||mc.getOverlay()!=null||ticks<30)return;
                    check(Files.isRegularFile(Path.of("saves/SR-Ultra/level.dat")),"Missing test seed copy");
                    mc.options.renderDistance().set(16);mc.options.simulationDistance().set(5);
                    mc.createWorldOpenFlows().loadLevel(mc.screen,"SR-Ultra");next();
                }
                case 1 -> {
                    if(mc.screen instanceof ConfirmScreen screen){
                        for(var child:screen.children())if(child instanceof Button b&&b.getMessage().getContents() instanceof TranslatableContents t
                                &&t.getKey().equals("gui.proceed")){b.onPress();return;}
                    }
                    if(mc.player==null||mc.level==null||mc.screen!=null||ticks<40)return;
                    var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                    fixture=server.submit(()->UltraEndpointFixture.install(server.getPlayerList().getPlayer(owner)));next();
                }
                case 2 -> {
                    if(!fixture.isDone())return;
                    site=fixture.join();
                    if(CityEditor.surface(site.host())==null||CityEditor.surface(site.crossroad())==null||!present(site.outer()))return;
                    editor=new EditorScreen(mc);mc.setScreen(editor);press("匝道");
                    editor.locateJob(CAP);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
                }
                case 3 -> {
                    if(!settled())return;
                    pick(CAP.add(new Point3(-14,0,2)));
                    check(editor.freeRampSession().start()!=null&&editor.freeRampSession().start().kind()==TerminalKind.LANE_TAPER,"Expected ordinary taper");
                    editor.locateJob(END);next();
                }
                case 4 -> {
                    if(!settled())return;
                    pick(END.add(new Point3(-2,0,0)));
                    check(editor.freeRampSession().tuning()&&editor.freeRampSession().end().kind()==TerminalKind.SURFACE_JUNCTION,"Expected B surface junction");
                    press("A 端 · 车道渐变");press("车道渐变  ▸");press("节点续接 · 点选开放端口");
                    editor.locateJob(CAP);next();
                }
                case 5 -> {
                    // The first frames after locating the cap can still lack the terrain behind the port.
                    if(!settled()||ticks<100||editor.renderedScreenFrames()<frame+15)return;
                    capture(mc,"pick");
                    var previous=editor.freeRampSession().start();
                    pick(OUTER.add(new Point3(-1,0,0)));
                    check(previous.equals(editor.freeRampSession().start())&&editor.message().contains("已被续接"),"Occupied lane was accepted");
                    next();
                }
                case 6 -> {
                    if(!settled())return;
                    capture(mc,"occupied");
                    pick(INNER.add(new Point3(-1,0,0)));
                    var start=editor.freeRampSession().start();
                    check(site.node().equals(start.snapNodeId())&&start.laneId().equals("lane_2"),"Open lane missed");
                    alignment=editor.freeRampSession().alignmentId();next();
                }
                case 7 -> {
                    if(!settled()||editor.busy()||!editor.prepared()||!editor.roadPreviewVisible())return;
                    capture(mc,"review");press("确认建造");next();
                }
                case 8 -> {
                    if(editor.busy()||!present(alignment)||editor.freeRampSession().start()!=null)return;
                    var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                    audit=server.submit(()->UltraEndpointFixture.verify(server.getPlayerList().getPlayer(owner),site,alignment));
                    editor.locateJob(CAP.add(new Point3(11,0,0)));next();
                }
                case 9 -> {
                    if(!audit.isDone()||!settled()||ticks<40)return;
                    var result=audit.join();capture(mc,"built");editor.onClose();log("PASS "+result);phase=-1;mc.stop();
                }
            }
        }catch(Throwable failure){
            failure.printStackTrace();log("FAIL phase="+phase+" "+failure);
            try{capture(mc,"failure");}catch(Exception ignored){}
            phase=-1;mc.stop();
        }
    }
    private UltraEndpointClient(){}
}
