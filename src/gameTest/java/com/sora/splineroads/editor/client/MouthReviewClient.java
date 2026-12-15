package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.MouthReview;
import com.sora.splineroads.editor.MouthReviewRamp;
import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.lwjgl.glfw.GLFW;
import java.nio.file.*;
import java.util.function.Consumer;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** ./gradlew runClient -PmouthReview=boards then -PmouthReview=reopen */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class MouthReviewClient {
    private static final String mode=System.getProperty("sr.mouthReview","");
    private static final String world=mode.startsWith("replay-")?mode.substring(7):mode.startsWith("manual")?"SR-manual-"+UUID.randomUUID():"SR-board-review";
    private static int phase,ticks,site=mode.startsWith("manual")?1:0;
    private static void server(Minecraft mc,Consumer<ServerPlayer> action){
        var integrated=mc.getSingleplayerServer();var id=mc.player.getUUID();
        integrated.submit(()->action.accept(integrated.getPlayerList().getPlayer(id))).join();
    }
    private static void next(){ticks=0;phase++;}
    private static void shot(Minecraft mc,String name)throws Exception{
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(name+".png"));}
    }
    private static EditorScreen editor;
    private static MouthReviewRamp.Site road;
    private static CompletableFuture<MouthReviewRamp.Site> setup;
    private static UUID alignment;
    private static void click(Point3 point){
        var xy=editor.project(point);editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static void press(String name){
        var button=editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(name))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException(name+" / "+editor.message()));
        double scale=editor.height/506.0,x=(button.getX()+button.getWidth()*.5)*scale,y=(button.getY()+button.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);
    }
    private static void camera(Point3 focus,float yaw,float pitch,double distance)throws Exception{
        var type=EditorScreen.class;
        var y=type.getDeclaredField("yaw");y.setAccessible(true);y.setFloat(editor,yaw);
        var p=type.getDeclaredField("pitch");p.setAccessible(true);p.setFloat(editor,pitch);
        var z=type.getDeclaredField("zoom");z.setAccessible(true);z.setDouble(editor,distance);
        editor.locateJob(focus);
    }
    private static void begin(Minecraft mc){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();int n=site;
        setup=server.submit(()->MouthReviewRamp.install(server.getPlayerList().getPlayer(id),n%2==1,n<2,n%2==1,n));
        phase=10;ticks=0;
    }
    private static boolean finished;
    private static java.util.List<MouthReviewRamp.Probe> probes;
    private static void manual(Minecraft mc)throws Exception{
        if(phase==19){
            if(ticks%120!=1)return;
            server(mc,p->finished=MouthReviewRamp.finished(p));
            if(!finished)return;
            server(mc,p->probes=MouthReviewRamp.probe(p));editor=new EditorScreen(mc);mc.setScreen(editor);
            if(probes.size()>4){
                // One location on each level. The complete probe list was verified above.
                var highest=probes.stream().max(java.util.Comparator.comparingDouble(v->v.at().y())).orElseThrow();
                var first=probes.get(0);var last=probes.get(probes.size()-1);
                // Match the same approach on the two sites, avoiding the far
                // cap where the restored player can occupy the camera target.
                double halfway=(first.at().z()+last.at().z())*.5;
                var paired=probes.stream().filter(v->v.at().z()>halfway&&Math.abs(v.at().y()-first.at().y())<.05)
                        .findFirst().orElse(last);
                probes=java.util.stream.Stream.of(first,highest,paired).distinct().toList();
                press("自动立交");
            }
            next();return;
        }
        if(phase==20){
            var probe=probes.get(site);
            camera(probe.at(),29,61,74);next();return;
        }
        if(phase==21){
            var probe=probes.get(site);
            if(ticks<180)return;
            var surface=CityEditor.surface(probe.road());
            if(surface==null||ticks<600&&CityEditor.streamPending>0)return;
            var region=surface.region;
            if(region==null)return;
            if(editor.batchStaticRoads()||region.batched){
                if(region.mesh==null||region.work!=null||region.needsBuild()||region.lastVisibleFrame==0
                    ||region.drawPaint&&region.markings==null||region.lighting==null||region.lighting.dirty())return;
            }else if(surface.mesh==null||surface.checkedEpoch!=com.sora.splineroads.editor.ContinuousCollision.renderEpoch(mc.level))return;
            if(ticks<420&&CityEditor.pendingColdRegionBuilds!=0)return;
            System.out.println("SR-REPLAY shot="+site+" motor="+probe.at()+" pending="+CityEditor.pendingColdRegionBuilds);
            shot(mc,mode+"-"+site);
            if(site==probes.size()-1){
                System.out.println("SR-REPLAY PASS "+mode);phase=-1;editor.onClose();mc.stop();return;
            }
            site=Math.min(probes.size()-1,site+Math.max(1,probes.size()/4));phase=20;ticks=0;return;
        }
        if(editor!=null&&(ticks==1||ticks%100==0))System.out.println("SR-MANUAL case="+site+" phase="+phase+" stage="+editor.freeRampSession().stage()+" "+editor.message());
        if(phase==10&&setup.isDone()){
            road=setup.join();
            editor=new EditorScreen(mc);mc.setScreen(editor);
            camera(road.lane(),0,74,65);next();
        }else if(phase==11&&ticks>85&&CityEditor.surface(road.id())!=null){
            press("匝道");press("单车道");
            if(road.arrival())camera(road.end().mix(road.lane(),.35),0,77,165);
            next();
        }else if(phase==12&&ticks>20){
            click(road.arrival()?road.end():road.lane());
            System.out.println("SR-MANUAL start="+editor.freeRampSession().start());
            if(editor.freeRampSession().start()==null)throw new AssertionError("start missing "+road);
            camera(road.mid(),0,74,65);next();
        }else if(phase==13&&ticks>35){
            click(road.mid());editor.locateJob(road.arrival()?road.lane():road.end());next();
        }else if(phase==14&&ticks>35){
            click(road.arrival()?road.lane():road.end());
            if(!editor.freeRampSession().tuning())editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
            System.out.println("SR-MANUAL end="+editor.freeRampSession().end()+" waypoints="+editor.freeRampSession().waypoints());
            if(!editor.freeRampSession().tuning())throw new AssertionError(editor.message());
            var attach=road.arrival()?editor.freeRampSession().end():editor.freeRampSession().start();
            if(attach.hostRoadId()==null)throw new AssertionError("missing lane "+road);
            alignment=editor.freeRampSession().alignmentId();camera(road.focus(),0,70,78);next();
        }else if(phase==15&&ticks>52){
            System.out.println("SR-MANUAL preflight "+editor.message());shot(mc,"manual-"+site+"-preview");editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
        }else if(phase==16&&!editor.busy()&&ticks>15){
            var dialog=EditorScreen.class.getDeclaredField("terrainDialog");dialog.setAccessible(true);
            if(Boolean.TRUE.equals(dialog.get(editor))){press("确认建造");ticks=0;return;}
            if(editor.message().contains("已暂停")||editor.message().contains("净空不足"))throw new AssertionError(editor.message());
            if(CityEditor.surfaces().stream().noneMatch(x->x.segment().edge().alignment().equals(alignment))){
                if(ticks>2100)throw new AssertionError(editor.message());
                return;
            }
            if(editor.freeRampSession().stage()!=FreeRampSession.Stage.PICK_START)return;
            camera(road.focus(),0,72,56);next();
        }else if(phase==17&&ticks>150){
            shot(mc,"manual-"+site+"-built");
            server(mc,p->MouthReviewRamp.verify(p,alignment,site<2));editor.onClose();next();
        }else if(phase==18&&ticks>30){
            if(site==0){System.out.println("SR-MANUAL PASS");phase=-1;mc.stop();return;}
            site=(site+1)%4;begin(mc);
        }
    }
    private static java.util.List<com.sora.splineroads.graph.Gantries.Inscription> labels;
    private static void ink(){
        var font=EditorStyle.font();
        for(var s:labels){
            var label=SignTextLayout.measure(font,EditorStyle.styled(s.text()).getVisualOrderText());
            float scale=(float)Math.min(s.width()/label.inkWidth(),s.height()/label.inkHeight());
            var bounds=new SignTextLayout.Bounds();
            font.drawInBatch(label.glyphs(),label.x(),label.y(),-1,false,new org.joml.Matrix4f().scale(scale),
                    type->bounds,net.minecraft.client.gui.Font.DisplayMode.NORMAL,0,0);
            if(Math.max(-bounds.left,bounds.right)>s.width()/2+1e-6||Math.max(-bounds.top,bounds.bottom)>s.height()/2+1e-6
                    ||Math.abs(bounds.left+bounds.right)>1e-6||Math.abs(bounds.top+bounds.bottom)>1e-6)
                throw new AssertionError("off-center or overflowing font quads "+s.text());
        }
        System.out.println("BOARD-INK site="+site+" verified="+labels.size()+" centered font runs");
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(mode.isEmpty()||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        boolean reopen=mode.equals("reopen");
        try{
            if(ticks>(phase==19?12000:2400))throw new AssertionError("timeout phase="+phase);
            if(phase>=10){manual(mc);return;}
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                mc.options.renderDistance().set(mode.startsWith("replay-")?12:mode.startsWith("manual")?9:6);mc.options.simulationDistance().set(5);next();
                if(reopen||mode.equals("tour")||mode.startsWith("replay-")){mc.createWorldOpenFlows().loadLevel(mc.screen,world);return;}
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen screen){
                for(var child:screen.children())if(child instanceof Button b&&b.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t&&t.getKey().equals("gui.proceed")){b.onPress();return;}
            }else if(phase==1&&mc.level!=null&&mc.player!=null&&mc.screen==null&&ticks>45){
                if(mode.startsWith("manual")){begin(mc);return;}
                if(mode.startsWith("replay-")){
                    phase=19;ticks=0;return;
                }
                if(mode.equals("boards"))server(mc,MouthReview::install);
                mc.options.hideGui=true;
                server(mc,p->{p.serverLevel().setDayTime(6000);labels=MouthReview.aim(p,site);});next();
            }else if(phase==2&&ticks>188){
                ink();shot(mc,mode+"-"+site);
                if(site==0&&!mode.equals("tour"))server(mc,p->MouthReview.edit(p,reopen));
                next();
            }else if(phase==3&&ticks>32){
                if(site==0)shot(mc,mode+"-edited");
                if(++site==5){
                    System.out.println("BOARD-PASS "+mode);phase=-1;mc.stop();return;
                }
                server(mc,p->labels=MouthReview.aim(p,site));phase=2;ticks=0;
            }
        }catch(Throwable t){t.printStackTrace();try{shot(mc,mode+"-error");}catch(Exception ignored){}phase=-1;mc.stop();}
    }
}
