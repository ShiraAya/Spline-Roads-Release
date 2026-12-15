package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.NativeDrawingPierFixture;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/** Reproduce the ordinary one-lane slope with real native mouse picks beside existing bridge piers. */
final class DrawingPierClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks;
    private static long frame;
    private static CompletableFuture<NativeDrawingPierFixture.Site> installing;
    private static CompletableFuture<List<RoadGraph.Segment>> reading;
    private static NativeDrawingPierFixture.Site site;
    private static final List<String> log=new ArrayList<>();
    private static void check(boolean value,String why){if(!value)throw new IllegalStateException("Drawing/pier phase="+phase+": "+why);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>20&&editor.renderedScreenFrames()>frame+4;}
    private static void record(String value)throws Exception{log.add(value);Files.write(Path.of("drawing-pier-feedback-progress.txt"),log);}
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static void press(String text){var b=editor.children().stream().filter(c->c instanceof Button v&&v.active&&v.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing drawing control "+text+" / "+editor.message()));
        double scale=editor.height/506d,x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void type(int y,String value){var box=editor.children().stream().filter(c->c instanceof EditBox b&&b.getY()==y).map(EditBox.class::cast).findFirst().orElseThrow();
        double scale=editor.height/506d;editor.mouseClicked((box.getX()+20)*scale,(box.getY()+9)*scale,0);editor.mouseReleased((box.getX()+20)*scale,(box.getY()+9)*scale,0);
        editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);for(int i=0;i<256;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);for(char c:value.toCharArray())editor.charTyped(c,0);}
    private static void camera(Point3 focus,float yaw,float pitch,double distance)throws Exception{
        for(var name:List.of("yaw","pitch")){var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);f.setFloat(editor,name.equals("yaw")?yaw:pitch);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(focus.x(),focus.y(),focus.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static void click(Point3 point)throws Exception{
        var xy=editor.project(point);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Drawing endpoint hidden by panels: "+point);
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static boolean regionReady(CityEditor.Surface surface){
        var region=surface==null?null:surface.region;
        return region!=null&&region.mesh!=null&&region.work==null&&!region.needsBuild()
                &&(!region.drawPaint||region.markings!=null)&&region.lastVisibleFrame>0;
    }
    private static boolean worldReady(Minecraft mc,Point3 focus){
        return mc.level.getChunkSource().getChunkNow((int)Math.floor(focus.x())>>4,(int)Math.floor(focus.z())>>4)!=null
                &&CityEditor.surfaces().stream().anyMatch(s->s.ribbon().station(Gantries.project(s.ribbon(),focus)).center().distance(focus)<24&&regionReady(s));
    }
    // Aim beyond the roadside railing, inside the normal 1.5 m edge-snap
    // radius. A ray aimed only .35 m inward hits the vertical guardrail before
    // reaching the deck, so it is not a native pavement click. Keep the oblique
    // camera: the lower road must remain visible beside the overlapping bridge.
    private static Point3 aim(Point3 edge){return edge.add(new Point3(0,0,-1.35));}
    private static boolean pickReady(Minecraft mc,Point3 expected)throws Exception{
        if(!worldReady(mc,expected))return false;
        var xy=editor.project(aim(expected));if(xy==null)return false;
        var method=EditorScreen.class.getDeclaredMethod("pick",double.class,double.class);method.setAccessible(true);
        var picked=(Point3)method.invoke(editor,xy[0],xy[1]);
        if(picked!=null&&picked.distance(expected)<.03)return true;
        if(ticks>300){
            var cam=mc.gameRenderer.getMainCamera();var origin=cam.getPosition();
            var direction=cam.getNearPlane().getPointOnPlane((float)(2*xy[0]/editor.width-1),(float)(1-2*xy[1]/editor.height)).normalize();
            var obstacle=mc.level.clip(new net.minecraft.world.level.ClipContext(origin,origin.add(direction.scale(510)),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,mc.getCameraEntity()));
            var deck=com.sora.splineroads.editor.ContinuousCollision.pick(mc.level,origin,direction,510);
            throw new IllegalStateException("Loaded native ray does not select the expected edge: expected="+expected+", aim="+aim(expected)+", picked="+picked
                    +", unobstructedDeck="+deck+", obstacle="+obstacle.getType()+"/"+obstacle.getDirection()+"/"+obstacle.getLocation()
                    +", screen="+Arrays.toString(xy)+", start="+field("start")+", end="+field("end")+", camera="+origin+", state="+editor.message());
        }
        return false;
    }
    private static boolean connection(RoadGraph.Segment road){return road.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY
            &&road.edge().laneConnector()&&DrawnAccess.singleLane(road.edge().profile());}
    private static void verifyConnection(Collection<RoadGraph.Segment> roads){
        var access=roads.stream().filter(DrawingPierClientChecks::connection).toList();check(!access.isEmpty(),"Authoritative ordinary one-lane connection is missing");
        var ends=access.stream().flatMap(s->java.util.stream.Stream.of(s.start(),s.end())).filter(n->n.socket()!=null).toList();
        check(ends.stream().anyMatch(n->n.position().distance(site.drawingA())<.03)&&ends.stream().anyMatch(n->n.position().distance(site.drawingB())<.03),
                "Server moved an explicitly selected outer-road endpoint back to its host centreline: "+ends);
    }
    private static void read(Minecraft mc){var server=mc.getSingleplayerServer();reading=server.submit(()->{
        var graph=GraphStorage.in(server.overworld()).graph;return graph.edges().stream().map(e->graph.segment(e.id())).filter(DrawingPierClientChecks::connection).toList();
    });}
    private static void capture(Minecraft mc,String name)throws Exception{try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of("freeform9-"+name+".png"));}}
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        ticks++;if(ticks>12000)throw new IllegalStateException("Drawing/pier native review timed out phase="+phase+" / "+(editor==null?"":editor.message()));
        if(phase==0){
            if(mc.screen instanceof EditorScreen old)old.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var center=origin.add(new Point3(4500,0,-2500));camera(center,180,58,100);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();installing=server.submit(()->NativeDrawingPierFixture.install(server.getPlayerList().getPlayer(owner),center));
            press("普通");type(185,"o1_one");press(StandardSections.ALL.stream().filter(p->p.section().id().equals("o1_one")).findFirst().orElseThrow().label());next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();if(CityEditor.surface(site.upper())==null||CityEditor.surface(site.lower())==null)return false;
            camera(site.drawingA().mix(site.drawingB(),.5),180,58,95);next();
        }else if(phase==2&&settled()&&pickReady(mc,site.drawingA())){
            click(aim(site.drawingA()));
            check(editor.jobStart().distance(site.drawingA())<.03,"First native mouse pick moved its edge: "+editor.jobStart()+" / "+editor.message());next();
        }else if(phase==3&&settled()&&pickReady(mc,site.drawingB())){
            click(aim(site.drawingB()));
            check(editor.jobStart().distance(site.drawingA())<.03&&editor.jobEnd().distance(site.drawingB())<.03,
                    "Native ordinary road picks moved the selected endpoints: "+editor.jobStart()+" -> "+editor.jobEnd()+" / "+editor.message());
            check(field("accessDraft")==null,"Fixture entered the separate end-of-road access tool instead of the reported ordinary drawing path");next();
        }else if(phase==4&&settled()&&!editor.busy()){
            if(!editor.prepared()){
                if(ticks>300)throw new IllegalStateException("Native ordinary grade connection did not pass authoritative preparation: "+editor.message());
                return false;
            }
            var roads=new ArrayList<RoadGraph.Segment>();for(var s:editor.lanePreviewRoads.values())roads.add(s.segment());
            @SuppressWarnings("unchecked") var staged=(Map<UUID,CityEditor.Surface>)field("staged");for(var s:staged.values())roads.add(s.segment());
            verifyConnection(roads);capture(mc,"ordinary-drawing-beside-pier-clear");
            record("Actual native ordinary one-lane mouse picks retained both outer-edge locations in authoritative preparation; nearby existing bridge pier no longer produces a centreline-route false collision");
            press("建造");read(mc);next();
        }else if(phase==5&&settled()&&reading.isDone()){
            if(reading.join().isEmpty()){read(mc);return false;}
            verifyConnection(reading.join());camera(site.drawingA().mix(site.drawingB(),.5),160,18,68);next();
        }else if(phase==6&&settled()&&worldReady(mc,site.drawingA().mix(site.drawingB(),.5))){
            capture(mc,"ordinary-drawing-beside-pier-constructed");record("Native construction committed the same ordinary profile and both selected lane sockets; no host-centre snapping was substituted after preview");
            camera(site.centeredSupport().add(new Point3(0,-3.5,0)),35,10,28);next();
        }else if(phase==7&&settled()&&worldReady(mc,site.centeredSupport())){
            capture(mc,"bridge-pier-centred-seat");camera(site.offsetSupport().add(new Point3(0,-3.5,0)),35,10,28);next();
        }else if(phase==8&&settled()&&worldReady(mc,site.offsetSupport())){
            capture(mc,"bridge-pier-offset-column-centred-cap");record("Actual planned world pier views cover preferred central seating and a required offset shaft whose bearing cap remains centred beneath the deck");
            Files.writeString(Path.of("drawing-pier-feedback-result.txt"),"PASS\n"+String.join("\n",log)+"\n");
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();server.execute(()->NativeDrawingPierFixture.release(server.getPlayerList().getPlayer(owner),site));
            editor.onClose();return true;
        }
        return false;
    }
    private DrawingPierClientChecks(){}
}
