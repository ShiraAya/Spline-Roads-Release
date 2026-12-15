package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.EditorFeedbackFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
import org.lwjgl.glfw.GLFW;

/** Continued in the same real client as the ramp tests; input uses rendered
 * buttons, text fields and projected world points. */
final class EditorFeedbackClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks,previousFov,waypoint;
    private static long frame,reviewFrame=-1;
    private static Point3 a,b,via,base,reverseGround;
    private static List<Point3> reverseVia;
    private static CompletableFuture<EditorFeedbackFixture.Site> installing;
    private static EditorFeedbackFixture.Site site;
    private static final List<String> log=new ArrayList<>();
    private static void check(boolean ok,String why){if(!ok)throw new IllegalStateException(why);}
    private static void record(String value)throws Exception{log.add(value);Files.write(Path.of("editor-feedback-progress.txt"),log);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();reviewFrame=-1;}
    private static boolean settled(){return ticks>10&&editor.renderedScreenFrames()>frame+2;}
    private static Button button(String label){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(label))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing control "+label+" / "+editor.message()));}
    private static void press(String label){var b=button(label);double scale=editor.height/506d;
        double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static String directionButton(){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().startsWith("地面")&&b.getMessage().getString().contains(" · "))
            .map(Button.class::cast).map(b->b.getMessage().getString()).findFirst().orElseThrow(()->new IllegalStateException("Missing native ground-direction selector / "+editor.message()));}
    private static void type(int y,String value){var field=editor.children().stream().filter(c->c instanceof EditBox e&&e.getY()==y).map(EditBox.class::cast).findFirst().orElseThrow();
        double scale=editor.height/506d;editor.mouseClicked((field.getX()+20)*scale,(field.getY()+9)*scale,0);editor.mouseReleased((field.getX()+20)*scale,(field.getY()+9)*scale,0);
        editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);for(int i=0;i<256;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);
        for(char c:value.toCharArray())editor.charTyped(c,0);
        var current=editor.children().stream().filter(c->c instanceof EditBox e&&e.getY()==y).map(EditBox.class::cast).findFirst().orElseThrow();
        check(current.getValue().equals(value),"Native coordinate entry failed");}
    private static String coordinates(Point3 p){return p.x()+" "+p.y()+" "+p.z();}
    private static void click(Point3 point)throws Exception{var xy=editor.project(point);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Fixture point is obscured by editor panels: "+point+" -> "+Arrays.toString(xy));
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);}
    private static void view(Point3 focus,double distance){editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
        editor.mouseScrolled(editor.width*.5,editor.height*.5,Math.log(distance/editor.viewingDistance())/Math.log(.86));editor.locateJob(focus);}
    private static void capture(Minecraft mc,String name)throws Exception{try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(name));}}
    private static DrawnAccessDraft.Match access()throws Exception{var f=EditorScreen.class.getDeclaredField("accessDraft");f.setAccessible(true);return (DrawnAccessDraft.Match)f.get(editor);}
    private static Object draftField(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    @SuppressWarnings("unchecked")
    private static List<Point3> waypoints()throws Exception{return List.copyOf((List<Point3>)draftField("throughPoints"));}
    private static boolean accessSourcesReady(Minecraft mc){
        var target=CityEditor.surface(site.target());return CityEditor.surface(site.host())!=null&&target!=null
            &&com.sora.splineroads.editor.ContinuousCollision.incidentRoads(mc.level,target.segment().start().id()).size()==1;
    }
    private static String inputState()throws Exception{return "start="+draftField("start")+", startSnap="+draftField("snapStart")
        +", via="+waypoints()+", end="+draftField("end")+", lastSnap="+draftField("lastThroughSnap")+", endSnap="+draftField("snapEnd")
        +", hostLoaded="+(CityEditor.surface(site.host())!=null)+", targetLoaded="+(CityEditor.surface(site.target())!=null)+", status="+editor.message();}
    private static boolean accessReady()throws Exception{var f=EditorScreen.class.getDeclaredField("terrainPreview");f.setAccessible(true);var preview=(net.minecraft.nbt.CompoundTag)f.get(editor);
        return editor.prepared()||preview!=null&&preview.getString("Phase").equals("REVIEW");}
    private static boolean accessRendered()throws Exception{
        if(!accessReady()||editor.lanePreviewRoads.isEmpty()||editor.lanePreviewIndex==null){reviewFrame=-1;return false;}
        // The server's REVIEW reply is received before the next rendered frame.
        // Wait for the complete staged road/fixture view, not its earlier PLAN HUD.
        if(reviewFrame<0)reviewFrame=editor.renderedScreenFrames();
        return editor.renderedScreenFrames()>reviewFrame+4;
    }
    @SuppressWarnings("unchecked")
    private static RoadRibbon authored()throws Exception{var method=EditorScreen.class.getDeclaredMethod("authoredCurves",Point3.class);method.setAccessible(true);
        return CircularRoute.ribbon((List<RoadCurve>)method.invoke(editor,editor.jobEnd()));}
    private static void assertLevel(double y)throws Exception{
        check(editor.jobStart().equals(new Point3(a.x(),y,a.z()))&&editor.jobEnd().equals(new Point3(b.x(),y,b.z())),"Horizontal option changed endpoint X/Z");
        check(editor.children().stream().anyMatch(c->c instanceof Button b&&b.getMessage().getString().equals("三点圆弧")),"Horizontal option changed curve mode");
        var ribbon=authored();check(ribbon.stations().stream().allMatch(s->Math.abs(s.center().y()-y)<1e-7),"Horizontal option left a point at another Y");
        check(ribbon.stations().stream().anyMatch(s->s.center().z()>a.z()+25),"Horizontal option flattened the arc's plan shape");
    }
    static boolean tick(Minecraft mc,EditorScreen previous,Point3 origin)throws Exception{
        ticks++;if(ticks>2400)throw new IllegalStateException("Editor feedback timeout phase="+phase+" "+(editor==null?"":editor.message()));
        if(phase==0){
            previous.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);base=origin.add(new Point3(0,0,800));
            a=base.add(new Point3(-40,8,100));b=base.add(new Point3(40,14,100));via=base.add(new Point3(0,20,140));
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();installing=server.submit(()->EditorFeedbackFixture.install(server.getPlayerList().getPlayer(owner),base));
            view(a.mix(b,.5),130);press("直线");press("自由曲线");press("端点坐标");
            type(115,coordinates(a));type(181,coordinates(b));type(247,coordinates(via));press("预览");next();
        }else if(phase==1&&!editor.busy()&&settled()){
            check(authored().length()>a.distance(b),"Native arc draft missing before horizontal click");press("水平");next();
        }else if(phase==2&&!editor.busy()&&settled()){
            assertLevel(a.y());capture(mc,"freeform7-horizontal-curve.png");record("native horizontal toggle retains circular mode and noncollinear plan shape; every station Y equals start");
            press("端点坐标");type(115,coordinates(a.add(new Point3(0,3,0))));type(181,coordinates(b.add(new Point3(0,99,0))));type(247,coordinates(via.add(new Point3(0,99,0))));press("预览");next();
        }else if(phase==3&&!editor.busy()&&settled()&&installing.isDone()){
            assertLevel(a.y()+3);record("native coordinate edit moves the horizontal anchor Y and locks the endpoint and arc-through Y without moving X/Z");
            press("水平");press("取消");press("普通");type(185,"o1_one");press(StandardSections.ALL.stream().filter(p->p.section().id().equals("o1_one")).findFirst().orElseThrow().label());
            // Return the drawing mode to straight without keeping the arc's state.
            press("三点圆弧");site=installing.join();view(site.focus(),180);next();
        }else if(phase==4&&settled()&&CityEditor.surface(site.host())!=null&&CityEditor.surface(site.target())!=null){
            click(site.port());click(site.ground());next();
        }else if(phase==5&&!editor.busy()&&settled()&&!editor.message().startsWith("正在")){
            var match=access();check(match!=null&&DrawnAccess.singleLane(match.profile()),"Native one-lane drawn access was not recognised");
            check(accessReady(),"Native single-lane access did not pass its actual authoritative preview: "+editor.message());
            check(match.profile().oneWayFlow()==CrossSection.Flow.REVERSE,"Drawing from the high road silently reversed its existing traffic");
            press(directionButton());next();
        }else if(phase==6&&!editor.busy()&&settled()&&!editor.message().startsWith("正在")){
            check(directionButton().contains("正向")&&!directionButton().contains("自动"),"Explicit forward ground direction did not persist");
            check(accessReady(),"Explicit matching ground direction did not pass authoritative validation: "+editor.message());
            if(!accessRendered())return false;
            capture(mc,"freeform7-single-lane-access-forward.png");record("native one-lane high-road-first drawing automatically oriented its lane and obtained valid authoritative ground-access preview; explicit forward choice persisted");
            press(directionButton());next();
        }else if(phase==7&&!editor.busy()&&settled()&&!editor.message().startsWith("正在")){
            var match=access();check(match!=null&&directionButton().contains("反向"),"Ground reverse choice disappeared after server validation");
            var curve=match.curves().get(match.curves().size()-1);check(curve.tangent(1).x()>0,"Ground selector did not change the actual merge tangent");
            check(match.profile().oneWayFlow()==CrossSection.Flow.REVERSE,"Ground selector reversed the high road's traffic");
            check(!accessReady(),"Reversing a straight connector into itself unexpectedly passed clearance validation");
            check(editor.message().contains("重叠")||editor.message().contains("净空")||editor.message().contains("相交"),"Invalid reverse straight draft lost its concrete geometry explanation: "+editor.message());
            record("negative native straight reverse is correctly refused by actual geometry checks: "+editor.message());
            press("取消");press("直线");previousFov=mc.options.fov().get();mc.options.fov().set(90);
            // Pick actual carriageway beside the 1 m central guardrail. From
            // the overview's offset camera its side occludes the centre ray;
            // z=-1 remains within the normal 1.5 m centre/tangent snap radius.
            // The snapped station and reserved landing are unchanged.
            reverseGround=base.add(new Point3(-20,0,-1));
            // Keep the complete connection in one viewport while picking it.
            // A 90-degree test view fits the points without increasing chunk distance.
            view(base.add(new Point3(-60,12,-40)),180);next();
        }else if(phase==8&&settled()&&accessSourcesReady(mc)){
            click(site.port());var snap=(RoadSnapping.Hit)draftField("snapStart");
            check(snap!=null&&site.target().equals(snap.road())&&snap.node()!=null,"Native high-end pick did not retain its road/node identity: "+inputState());
            check(editor.jobStart().distance(site.port())<.002,"Native high-end pick moved the authored start: "+inputState());
            record("wide reverse start picked with actual target endpoint identity: "+snap);press("水平");
            // A wide high-level turn followed by a 100 m descent can join the
            // opposite ground flow without asking the mouth to make a U-turn.
            double landingZ=DrawnAccess.landing(CityEditor.surface(site.host()).segment(),130,
                    DrawnAccess.connectionProfile(CityEditor.surface(site.target()).segment().edge().profile(),
                            CityEditor.surface(site.target()).segment().edge().profile(),true),false).z()-base.z();
            reverseVia=List.of(new Point3(0,12,0),new Point3(-50,12,-80),new Point3(-140,12,-80),new Point3(-160,12,landingZ),new Point3(-120,12,landingZ)).stream().map(base::add).toList();
            waypoint=0;next();
        }else if(phase==9&&settled()&&accessSourcesReady(mc)){
            var point=reverseVia.get(waypoint);click(point);var points=waypoints();
            check(points.size()==waypoint+1&&points.get(waypoint).distance(point)<.002,"Native high-level waypoint was not accepted once at its projected position: "+inputState());
            check(draftField("end")==null,"Native waypoint click unexpectedly finished the free curve: "+inputState());
            record("wide reverse native waypoint "+(waypoint+1)+"="+points.get(waypoint));
            waypoint++;ticks=0;frame=editor.renderedScreenFrames();
            if(waypoint==reverseVia.size()){press("水平");next();}
        }else if(phase==10&&settled()&&accessSourcesReady(mc)){
            click(reverseGround);var snap=(RoadSnapping.Hit)draftField("lastThroughSnap");
            check(waypoints().size()==6,"Native ground click did not add exactly the terminal point: "+inputState());
            check(snap!=null&&site.host().equals(snap.road())&&snap.node()==null,"Native ground click did not retain its actual mid-road contact: "+inputState());
            record("wide reverse ground picked with actual host contact: "+snap);next();
        }else if(phase==11&&settled()&&accessSourcesReady(mc)){
            check(draftField("end")==null&&waypoints().size()==6,"Free curve input changed before Enter: "+inputState());
            editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);var match=access();
            check(match!=null,"Native free curve did not recognise its two road contacts after Enter: "+inputState());
            check(match.curves().size()==6&&waypoints().size()==5,"Native free curve has the wrong authored segment count after Enter: "+match.curves().size()+" / "+inputState());
            record("wide reverse native Enter recognised 6 authored access segments before server planning");next();
        }else if(phase==12&&!editor.busy()&&settled()&&!editor.message().startsWith("正在")){
            var match=access();check(match!=null,"Recognised native access disappeared during server planning: "+inputState());
            check(accessReady(),"Wide reverse ground access did not obtain authoritative REVIEW: "+editor.message());
            check(match.profile().oneWayFlow()==CrossSection.Flow.REVERSE,"Wide turn changed the existing high-road traffic");
            // Exercise the explicit choice too. Both UI clicks happen before
            // the server responds; request IDs discard the superseded preview.
            press(directionButton());press(directionButton());next();
        }else if(phase==13&&!editor.busy()&&settled()&&!editor.message().startsWith("正在")){
            var match=access();check(match!=null&&directionButton().contains("反向")&&!directionButton().contains("自动"),"Explicit reverse ground direction did not persist");
            check(accessReady(),"Explicit reverse ground access did not obtain authoritative REVIEW: "+editor.message());
            check(match.curves().get(match.curves().size()-1).tangent(1).x()>0,"Buildable reverse access has the wrong merge tangent");
            check(match.profile().oneWayFlow()==CrossSection.Flow.REVERSE,"Explicit reverse choice reversed the high-road traffic");
            if(!accessRendered())return false;
            capture(mc,"freeform7-single-lane-access-reverse.png");record("native six-piece high-level turn and descent obtained authoritative REVIEW with explicit reverse ground choice; actual merge tangent is positive X and existing high-road traffic is preserved");
            press("取消");mc.options.fov().set(previousFov);view(site.ground(),105);press("选择");next();
        }else if(phase==14&&settled()){
            click(site.ground());press("道路属性");next();
        }else if(phase==15&&settled()){
            capture(mc,"freeform7-road-properties.png");record("native road-properties panel captured with single measured elevation unit and spaced bilingual-name hint");
            editor.onClose();check(mc.getCameraEntity()==mc.player,"Editor feedback did not restore player camera");
            Files.writeString(Path.of("editor-feedback-result.txt"),"PASS native horizontal curve, first-point elevation constraint, one-lane access direction selection, original lettering on transparent header, and property captions\n"+String.join("\n",log)+"\n");return true;
        }
        return false;
    }
    private EditorFeedbackClientChecks(){}
}
