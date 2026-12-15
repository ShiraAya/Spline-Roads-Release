package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.TollParallelFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import org.lwjgl.glfw.GLFW;

/** Native build-completion continuation, inline station and deferred station viewport. */
final class TollParallelClientChecks {
    private static EditorScreen editor;
    private static TollParallelFixture.Site site;
    private static CompletableFuture<TollParallelFixture.Site> installing;
    private static CompletableFuture<?> serverWork;
    private static CompletableFuture<Integer> count;
    private static int phase,ticks,previousFov;
    private static long frame;
    private static double oldProbe;
    private static Point3 stationFocus;
    private static final List<String> log=new ArrayList<>();
    private static void check(boolean value,String message){if(!value)throw new IllegalStateException(message);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>10&&editor.renderedScreenFrames()>frame+2;}
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static boolean inlineReady()throws Exception{
        var preview=(net.minecraft.nbt.CompoundTag)field("terrainPreview");
        return editor.taperReady()||editor.facilityQueueReady()&&preview!=null&&preview.getString("Phase").equals("REVIEW");
    }
    private static boolean referenceReady(){
        return site.referenceVersions().entrySet().stream().allMatch(e->{var surface=CityEditor.surface(e.getKey());return surface!=null&&surface.version()==e.getValue();});
    }
    private static String referenceState(){
        if(site==null)return "fixture pending";
        long loaded=site.referenceVersions().keySet().stream().filter(id->CityEditor.surface(id)!=null).count();
        return "reference="+loaded+"/"+site.referenceVersions().size()+", stream="+CityEditor.streamPending;
    }
    private static Button button(String label){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(label)).map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing control "+label+" / "+editor.message()));}
    private static void press(Button b){double scale=editor.height/506d,x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void press(String label){press(button(label));}
    private static void type(String title,String value){var box=editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals(title)).map(EditBox.class::cast).findFirst().orElseThrow();
        double s=editor.height/506d;editor.mouseClicked((box.getX()+20)*s,(box.getY()+9)*s,0);editor.mouseReleased((box.getX()+20)*s,(box.getY()+9)*s,0);
        editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);for(int i=0;i<150;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);for(char c:value.toCharArray())editor.charTyped(c,0);}
    private static void click(Point3 p)throws Exception{
        var at=editor.project(p);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(at!=null&&(boolean)inView.invoke(editor,at[0],at[1]),"native fixture point is covered by editor panels: "+p+" -> "+Arrays.toString(at));
        editor.mouseClicked(at[0],at[1],0);editor.mouseReleased(at[0],at[1],0);
    }
    private static void view(Point3 center,double distance){editor.locateJob(center);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);editor.mouseScrolled(editor.width*.5,editor.height*.5,Math.log(distance/editor.viewingDistance())/Math.log(.86));}
    private static void stationView(Point3 center,double distance){
        editor.keyPressed(GLFW.GLFW_KEY_T,0,0);editor.mouseScrolled(editor.width*.5,editor.height*.5,Math.log(distance/editor.viewingDistance())/Math.log(.86));
        // Scrolling anchors against the previous rendered camera. Set the final
        // review pivot afterwards, as the native editor-feedback fixture does.
        editor.locateJob(center);
    }
    private static void capture(Minecraft mc,String name)throws Exception{try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(name));}}
    private static void record(String value)throws Exception{log.add(value);Files.write(Path.of("toll-parallel-progress.txt"),log);}
    static boolean tick(Minecraft mc,EditorScreen previous,Point3 origin)throws Exception{
        ticks++;if(ticks>3000)throw new IllegalStateException("Toll/parallel feedback timeout phase="+phase+" "+(editor==null?"":editor.message())+"; "+referenceState());
        if(phase==0){
            if(mc.screen instanceof EditorScreen current)current.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();var center=origin.add(new Point3(0,0,1400));
            installing=server.submit(()->TollParallelFixture.install(server.getPlayerList().getPlayer(owner),center));
            view(center,140);next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();if(!referenceReady())return false;
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();serverWork=server.submit(()->{oldProbe=TollParallelFixture.probeCost(server.getPlayerList().getPlayer(owner),1);return true;});
            view(site.focus().add(new Point3(0,0,25)),135);
            press(editor.children().stream().filter(c->c instanceof Button b&&b.getY()==214&&b.active).map(Button.class::cast).findFirst().orElseThrow());
            type("平行距离（米，可留空）","");press("平行");next();
        }else if(phase==2&&settled()&&serverWork.isDone()){
            serverWork.join();click(site.reference());
            check(site.referenceVersions().equals(field("parallelVersions")),"native reference selection did not capture the entire streamed alignment: "+referenceState());
            record("native reference selection captured all "+site.referenceVersions().size()+" authoritative work pieces and their exact versions");
            click(site.parallelA());click(site.parallelB());next();
        }else if(phase==3&&settled()&&!editor.busy()){
            check(!editor.message().contains("平行参考道路已变化"),"authoritative reference changed after the exact client snapshot: "+referenceState());
            if(!editor.prepared())return false;
            check(field("parallelRange")!=null,"native auto-distance parallel draft was never configured");press("建造");next();
        }else if(phase==4&&settled()&&!editor.busy()){
            if(editor.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals("确认建造"))){press("确认建造");return false;}
            if(!editor.message().startsWith("已建成"))return false;
            check(field("end")==null&&field("start")!=null,"build reply did not enter continuous drawing");
            check(field("parallelRange")!=null,"EndId reset discarded the next parallel range");
            var target=site.parallelB().add(new Point3(25,0,0));var xy=editor.project(target);check(xy!=null,"continuation point not visible");
            // Drive the actual render -> pick path at the next pointer position. This is
            // the precise path that crashed after reset()+EndId in freeform7.
            editor.render(new GuiGraphics(mc,mc.renderBuffers().bufferSource()),(int)xy[0],(int)xy[1],0);
            check(editor.draft!=null&&editor.jobStart().distance(site.parallelB())<.05,"post-commit render did not restore a connected parallel preview");
            capture(mc,"freeform8-parallel-continue.png");record("native parallel build -> EndId -> reset -> next render/pick retains start, side and height; continuation preview rendered");
            press("取消");view(site.focus(),120);press("选择");next();
        }else if(phase==5&&settled()&&referenceReady()&&CityEditor.streamPending==0){
            click(site.reference());check(editor.inspected()!=null,"native selected short road piece missing: "+editor.message()+"; mode="+field("mode")+"; "+referenceState());
            press("›");press("设施");press("路内收费站");next();
        }else if(phase==6&&settled()){
            var panel=(TollPanel)field("inlinePanel");check(panel.placementHint().contains("可用站中心"),"continuous road did not expose a usable station interval");
            stationFocus=panel.focus();press("预览站区");next();
        }else if(phase==7&&settled()&&!editor.busy()&&inlineReady()){
            check(editor.lanePreviewIndex!=null&&editor.lanePreviewRoads.values().stream().anyMatch(s->s.segment().edge().toll()!=null),"inline station preview has no station models");
            capture(mc,"freeform8-inline-toll-preview.png");record("native inline station preview spans short construction pieces and shows valid station center interval");press("确认变更");next();
        }else if(phase==8&&settled()&&!editor.busy()){
            if(editor.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals("确认建造"))){press("确认建造");return false;}
            if(count==null){var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();count=server.submit(()->TollParallelFixture.stationPieces(server.getPlayerList().getPlayer(owner),stationFocus));return false;}
            if(!count.isDone())return false;if(count.join()==0){count=null;return false;}
            record("native inline station confirm published its real complete station through the server");count=null;
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();serverWork=server.submit(()->TollParallelFixture.probeCost(server.getPlayerList().getPlayer(owner),1e9));
            previousFov=mc.options.fov().get();mc.options.fov().set(90);
            stationView(site.stationA().mix(site.stationB(),.5),170);press("设施");press("独立收费站");next();
        }else if(phase==9&&settled()&&serverWork.isDone()){
            serverWork.join();press("精确输入 A / B 端坐标");
            type("起点 X Y Z",JobPanel.coordinates(site.stationA()));type("终点 X Y Z",JobPanel.coordinates(site.stationB()));press("预览");
            check(editor.jobStart().distance(site.stationA())<.05,"native station A coordinate entry changed the intended point: "+editor.jobStart());
            check(editor.jobEnd().distance(site.stationB())<.05&&editor.jobStart().distance(editor.jobEnd())>179.9,
                    "native station B did not retain the intended 180 m span: "+editor.jobStart()+" -> "+editor.jobEnd());
            record("native independent station coordinate fields retained both world endpoints and the full 180 m span");next();
        }else if(phase==10&&settled()&&field("queuedDraft")!=null){
            check(editor.lanePreviewIndex!=null&&!editor.lanePreviewRoads.isEmpty(),"budget-queued station dropped its geometry preview");
            check(editor.lanePreviewRoads.values().stream().filter(s->s.segment().edge().toll()!=null).flatMap(s->editor.lanePreviewIndex.fixtures(s.segment().edge().id()).stream()).findAny().isPresent(),"budget-queued station retained only the pavement and lost booths");
            capture(mc,"freeform8-queued-toll-preview.png");record("actual terrain-budget queue reply retains station deck, canopy and booths while planning");next();
        }else if(phase==11&&settled()&&editor.prepared()&&!editor.busy()){
            press("建造");next();
        }else if(phase==12&&settled()&&!editor.busy()){
            if(editor.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals("确认建造"))){press("确认建造");return false;}
            var center=site.stationA().mix(site.stationB(),.5);
            if(count==null){var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();count=server.submit(()->TollParallelFixture.stationPieces(server.getPlayerList().getPlayer(owner),center));return false;}
            if(!count.isDone())return false;if(count.join()==0){count=null;return false;}
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();serverWork=server.submit(()->TollParallelFixture.probeCost(server.getPlayerList().getPlayer(owner),oldProbe));
            record("budget-queued independent station reached REVIEW and actual build confirmation published it");editor.onClose();next();
        }else if(phase==13&&serverWork.isDone()){
            serverWork.join();mc.options.fov().set(previousFov);
            Files.writeString(Path.of("toll-parallel-result.txt"),"PASS\n"+String.join("\n",log)+"\n");return true;
        }
        return false;
    }
    private TollParallelClientChecks(){}
}
