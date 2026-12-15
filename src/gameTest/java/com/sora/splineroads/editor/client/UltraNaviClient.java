package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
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
import static com.sora.splineroads.editor.UltraNaviFixture.*;
import static com.sora.splineroads.editor.UltraTurnAccessTests.*;

/** -PultraClient=navi in a fresh SR-Ultra copy. Only EditorScreen changes the lane rule. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class UltraNaviClient {
    private static int phase,ticks,index;
    private static long frame,started=System.nanoTime();
    private static CompletableFuture<Audit> serverWork;
    private static Audit before;
    private static EditorScreen editor;
    private static void log(String text){
        System.out.println("[SR Ultra Navi] "+text);
        try{Files.writeString(Path.of("ultra-navi.log"),text+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
    }
    private static void go(int n){
        phase=n;ticks=0;frame=editor==null?0:editor.renderedScreenFrames();started=System.nanoTime();
    }
    private static void check(boolean yes,String reason){if(!yes)throw new IllegalStateException(reason+(editor==null?"":" / "+editor.message()));}
    private static void capture(Minecraft mc,String suffix) throws Exception{
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of("ultra-navi-"+suffix+".png"));
        }
    }
    private static void click(double x,double y){editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static double scale(){return editor.height/506d;}
    private static Button button(String label){
        return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.visible&&b.getMessage().getString().equals(label))
                .map(Button.class::cast).findFirst().orElse(null);
    }
    private static void press(String label){
        var b=button(label);check(b!=null,"Missing "+label);
        click((b.getX()+b.getWidth()*.5)*scale(),(b.getY()+b.getHeight()*.5)*scale());
        log("press "+label+" -> "+editor.message());
    }
    private static boolean settled(){return ticks>=10&&!editor.busy()&&editor.renderedScreenFrames()>=frame+3;}
    private static void view(int site){
        editor.locateJob(center(site));press("路口");
    }
    private static void select(int site){
        var xy=editor.project(center(site).add(new Point3(.2,0,.1)));check(xy!=null,"Offscreen hub");
        click(xy[0],xy[1]);var h=editor.selectedHub();
        check(h!=null&&h.node().id().equals(new UUID(site,0)),"Wrong junction "+site);
    }
    private static void source(){
        var h=editor.selectedHub();var p=h.node().position();double extent=12;
        for(var t:h.options())for(var q:List.of(t.a(),t.b()))
            extent=Math.max(extent,Math.max(Math.abs(q.x()-p.x()),Math.abs(q.z()-p.z())));
        var t=h.options().stream().filter(v->v.key().equals(key(2,0,0))).findFirst().orElseThrow();
        int map=editor.logicalWidth()-242;double zoom=Math.min(map-24,342)/(2*(extent+8));
        click(Math.round(10+map/2d+(t.a().x()-p.x())*zoom)*scale(),Math.round(235+(t.a().z()-p.z())*zoom)*scale());
        check(button("左转 ✓")!=null&&button("直行 ✓")!=null&&button("右转 ✓")!=null,"Original lane movements lost");
    }
    private static boolean synced(Minecraft mc,boolean closed){
        return RoadAccess.snapshot(mc.level).map(g->g.turns().stream().anyMatch(t->t.key().equals(key(2,0,0))&&t.enabled()!=closed)).orElse(false);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!"navi".equals(System.getProperty("sr.ultraClient"))||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks%100==1)log("phase="+phase+" ticks="+ticks+(editor==null?"":" "+editor.message()));
            check(System.nanoTime()-started<100_000_000_000L,"Timeout phase "+phase);
            switch(phase){
                case 0 -> {
                    if(mc.screen==null||mc.getOverlay()!=null||ticks<30)return;
                    check(Files.isRegularFile(Path.of("saves/SR-Ultra/level.dat")),"Missing test seed copy");
                    mc.options.renderDistance().set(16);mc.options.simulationDistance().set(5);
                    mc.createWorldOpenFlows().loadLevel(mc.screen,"SR-Ultra");go(1);
                }
                case 1 -> {
                    if(mc.screen instanceof ConfirmScreen screen){
                        for(var c:screen.children())if(c instanceof Button b&&b.getMessage().getContents() instanceof TranslatableContents t
                                &&t.getKey().equals("gui.proceed")){b.onPress();return;}
                    }
                    if(mc.player==null||mc.level==null||mc.screen!=null||ticks<40)return;
                    var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                    serverWork=server.submit(()->install(server.getPlayerList().getPlayer(owner)));go(2);
                }
                case 2 -> {
                    if(!serverWork.isDone())return;
                    before=serverWork.join();
                    if(!synced(mc,false)||SITES.stream().anyMatch(i->CityEditor.surface(edge(i,0))==null))return;
                    if(!UltraNaviAccess.tick(false,edge(2,0),"reverse","forward"))return;
                    log("open revision="+before.revision()+" "+before.movements());
                    editor=new EditorScreen(mc);mc.setScreen(editor);view(SITES.get(index));
                    editor.keyPressed(GLFW.GLFW_KEY_T,0,0);go(3);
                }
                case 3 -> {
                    if(!settled()||ticks<60||editor.renderedScreenFrames()<frame+12)return;
                    select(SITES.get(index));go(4);
                }
                case 4 -> {
                    if(!settled())return;
                    capture(mc,switch(SITES.get(index)){case 1->"tee";case 6->"dedicated";default->"cross-open";});
                    if(++index<SITES.size()){view(SITES.get(index));go(3);return;}
                    press("逐车道连接图");go(5);
                }
                case 5 -> {
                    if(!settled())return;
                    source();check(button("掉头 ✓")!=null,"Expected default return");go(6);
                }
                case 6 -> {
                    if(!settled())return;
                    capture(mc,"lane-open");press("掉头 ✓");press("预览变更");go(7);
                }
                case 7 -> {
                    if(!settled()||!editor.lanePreviewReady()||button("确认保存")==null)return;
                    press("确认保存");go(8);
                }
                case 8 -> {
                    if(!settled()||!synced(mc,true))return;
                    var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                    serverWork=server.submit(()->audit(server.getPlayerList().getPlayer(owner),true));
                    view(2);go(9);
                }
                case 9 -> {
                    if(!settled()||ticks<40||!serverWork.isDone())return;
                    var after=serverWork.join();
                    check(after.revision()>before.revision()&&before.paint().equals(after.paint()),"Paint changed on implicit U-turn ban");
                    log("closed revision="+after.revision()+" paintUnchanged="+after.paint().size()+" "+after.movements());
                    select(2);go(10);
                }
                case 10 -> {
                    if(!settled())return;
                    capture(mc,"cross-closed");press("逐车道连接图");go(11);
                }
                case 11 -> {
                    if(!settled())return;
                    source();check(button("掉头")!=null,"Expected disabled U-turn");go(12);
                }
                case 12 -> {
                    if(!settled())return;
                    capture(mc,"lane-closed");editor.onClose();editor=null;go(13);
                }
                case 13 -> {
                    if(!UltraNaviAccess.tick(true,edge(2,0),"reverse","forward"))return;
                    log("PASS editor-click=true serverRule=false unchangedPaint=true naviBoth=true");phase=-1;mc.stop();
                }
            }
        }catch(Throwable failure){
            failure.printStackTrace();log("FAIL phase="+phase+" "+failure);
            try{capture(mc,"failure");}catch(Exception ignored){}
            phase=-1;mc.stop();
        }
    }
    private UltraNaviClient(){}
}
