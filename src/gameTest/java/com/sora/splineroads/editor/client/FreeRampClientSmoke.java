package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.FreeRampClientFixture;
import com.sora.splineroads.editor.RoadsideClientFixture;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeX11;

/** Opt-in native UI round-trip: actual clicks, camera drag, draft edit, build and undo. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class FreeRampClientSmoke {
    private static int phase,ticks,dragStep,hostViewStep,helpStep;
    private static boolean controlHeld;
    private static boolean draftHistoryChecked;
    private static boolean parallelCleanupRequested;
    private static double hostOverviewZoom;
    private static long modifierDeadline,modifierRetry;
    private static long screenFrameAtPhase;
    private static long captureFrame=-1;
    private static int captureStableFrames;
    private static int originalWindowWidth,originalWindowHeight;
    private static String world;
    private static EditorScreen editor;
    private static Point3 center,a,via,b,parallelStart,parallelEnd,widePortPoint,continuationEnd,continuationLanePoint;
    private static Map<UUID,RoadGraph.Segment> directionBefore=Map.of();
    private static UUID continuationNode;
    private static UUID alignment;
    private static UUID highwayBuiltAlignment;
    private static FreeRampDraft authored;
    private static CompletableFuture<FreeRampDraft> persisted;
    private static CompletableFuture<FreeRampClientFixture.Site> host;
    private static CompletableFuture<Map<String,Point3>> roadside;
    private static Map<String,Point3> roadsideFocus;
    private static BlockPos remoteLightAt;
    private static List<BlockPos> remoteLightPoints=List.of();
    private static CompletableFuture<RoadsideClientFixture.LightProbe> remoteLightProbe;
    private static CompletableFuture<RoadsideClientFixture.LightCanopy> remoteCanopyWork;
    private static CompletableFuture<Boolean> remoteCanopyRestore;
    private static RoadsideClientFixture.LightProbe lastRemoteLight;
    private static RoadsideClientFixture.LightCanopy remoteCanopy;
    private static int remoteLightPhase,remoteLightStableFrames,remoteLightSky=-1;
    private static long remoteLightFrame=-1;
    private static FreeRampClientFixture.Site site;
    private static final List<String> log=new ArrayList<>();
    private static void next(){phase++;ticks=0;captureFrame=-1;captureStableFrames=0;screenFrameAtPhase=editor==null?0:editor.renderedScreenFrames();}
    private static boolean focusedFeedback(String stage){return stage.equals(System.getProperty("sr.feedbackClientStage",""));}
    private static void finishFeedback(Minecraft mc)throws java.io.IOException{
        check(mc.getCameraEntity()==mc.player,"camera not restored after editor feedback close");
        String feedback=System.getProperty("sr.feedbackClientStage","");
        String coverage=feedback.equals("slowbuild")?"DIAGNOSTIC PASS focused slowbuild construction; pre-construction photography omitted; not full native acceptance"
                :feedback.isEmpty()?"PASS full native editor regression and freeform9 feedback":"PASS focused native feedback: "+feedback+"; individual result file identifies completed scenarios";
        Files.writeString(Path.of("free-ramp-client-result.txt"),coverage+"\nworld="+world+"\n"+String.join("\n",log)+"\n");
        phase=-1;mc.stop();
    }
    private static boolean previewVisible(){return editor.prepared()&&!editor.busy()&&editor.roadPreviewVisible();}
    private static boolean screenSettled(){return editor.renderedScreenFrames()>=screenFrameAtPhase+3;}
    private static double roadsideDistance(CityEditor.Surface surface,Point3 focus){
        var path=surface.ribbon();
        return path.station(Gantries.project(path,focus)).center().distance(focus);
    }
    private static List<CityEditor.Surface> roadsideNear(Point3 focus){
        return CityEditor.surfaces().stream().filter(surface->roadsideDistance(surface,focus)<40).toList();
    }
    private static boolean roadsideRegionReady(CityEditor.Surface surface){
        var region=surface==null?null:surface.region;
        return region!=null&&region.mesh!=null&&region.work==null&&!region.needsBuild()
                &&(!region.drawPaint||region.markings!=null)&&region.lastVisibleFrame>0;
    }
    /** Check actual vanilla light delivery at the part of each road shown in the
     * screenshot. A streamed road can arrive before its terrain/light packets. */
    private static List<BlockPos> screenshotLightPoints(CityEditor.Surface surface){
        return roadLightPoints(surface,true);
    }
    private static List<BlockPos> roadLightPoints(CityEditor.Surface surface,boolean visibleOnly){
        var points=new ArrayList<BlockPos>();var path=surface.ribbon();
        double from=path.stations().get(0).length(),to=path.length(),half=surface.segment().edge().profile().width()/2;
        int steps=Math.max(1,(int)Math.ceil((to-from)/8));
        for(int i=0;i<=steps;i++){
            var station=path.station(from+(to-from)*i/steps);
            for(double lateral:new double[]{-half,0,half}){
                var p=station.at(lateral).add(new Point3(0,.5,0));var xy=editor.project(p);
                if(!visibleOnly||xy!=null&&xy[0]>editor.width*.22&&xy[0]<editor.width*.72
                        &&xy[1]>editor.height*.14&&xy[1]<editor.height*.88)
                    points.add(BlockPos.containing(p.x(),p.y(),p.z()));
            }
        }
        return points;
    }
    private static boolean screenshotLightReady(Minecraft mc,List<CityEditor.Surface> roads){
        boolean ready=!roads.isEmpty()&&!mc.level.getLightEngine().hasLightWork();int sampled=0;
        for(var road:roads){
            if(!roadsideRegionReady(road)){ready=false;continue;}
            var region=road.region;
            if(region.lighting==null||region.lighting.dirty()||region.paintLighting!=null&&region.paintLighting.dirty())ready=false;
            var points=screenshotLightPoints(road);sampled+=points.size();
            if(points.stream().anyMatch(p->mc.level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null))ready=false;
        }
        if(!ready||sampled==0){captureStableFrames=0;captureFrame=-1;return false;}
        long frame=editor.renderedScreenFrames();
        if(frame!=captureFrame){captureFrame=frame;captureStableFrames++;}
        return captureStableFrames>=8;
    }
    private static String lightSamples(Minecraft mc,List<BlockPos> points){
        int loaded=0,low=15,high=0,zero=0;
        for(var point:points){
            if(mc.level.getChunkSource().getChunkNow(point.getX()>>4,point.getZ()>>4)!=null)loaded++;
            int sky=LightTexture.sky(LevelRenderer.getLightColor(mc.level,point));
            low=Math.min(low,sky);high=Math.max(high,sky);if(sky==0)zero++;
        }
        return "loaded="+loaded+"/"+points.size()+",sky="+(points.isEmpty()?"none":low+".."+high)+",zero="+zero;
    }
    private static String screenshotLightState(Minecraft mc,List<CityEditor.Surface> roads){
        var details=new ArrayList<String>();
        for(var road:roads){
            if(road==null){details.add("absent road");continue;}
            var region=road.region;var path=road.ribbon();var centers=new ArrayList<BlockPos>();
            double from=path.stations().get(0).length(),to=path.length();int steps=Math.max(1,(int)Math.ceil((to-from)/8));
            for(int i=0;i<=steps;i++){var p=path.station(from+(to-from)*i/steps).center().add(new Point3(0,.5,0));centers.add(BlockPos.containing(p.x(),p.y(),p.z()));}
            details.add(road.segment().edge().profile().id()+" visible["+lightSamples(mc,screenshotLightPoints(road))+"] centres<=8m["+lightSamples(mc,centers)
                    +"] region="+(region==null?"absent":"mesh="+(region.mesh!=null)+",paint="+(region.markings!=null)+",work="+(region.work!=null)
                    +",lightDirty="+(region.lighting==null?"absent":region.lighting.dirty())+",paintLightDirty="+(region.paintLighting!=null&&region.paintLighting.dirty())));
        }
        return "day="+mc.level.getDayTime()+",engineWork="+mc.level.getLightEngine().hasLightWork()+",stableFrames="+captureStableFrames+",roads="+details;
    }
    private static boolean roadsideSettled(Point3 focus){
        if(!screenSettled()||CityEditor.streamPending!=0||CityEditor.pendingRegionBuilds!=0){captureStableFrames=0;captureFrame=-1;return false;}
        var projected=editor.project(focus);
        check(projected!=null&&Math.hypot(projected[0]-editor.width*.5,projected[1]-editor.height*.5)<2,
                "roadside focus moved during camera orbit: "+focus+" / "+Arrays.toString(projected));
        var near=roadsideNear(focus);
        var mc=Minecraft.getInstance();long expected=phase==56?13000:6000;
        if(Math.floorMod(mc.level.getDayTime(),24000)!=expected){captureStableFrames=0;captureFrame=-1;return false;}
        return screenshotLightReady(mc,near);
    }
    private static int clientSky(Minecraft mc,BlockPos at){
        return mc.level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==null?-1:
                LightTexture.sky(LevelRenderer.getLightColor(mc.level,at));
    }
    private static boolean remoteRoadLightMatches(Minecraft mc){
        return lastRemoteLight!=null&&lastRemoteLight.road().stream().allMatch(sample->sample.loaded()&&sample.lightCorrect()
                &&clientSky(mc,sample.at())==sample.sky());
    }
    private static String remoteLightState(Minecraft mc){
        if(remoteLightAt==null)return "not started";
        if(lastRemoteLight==null)return "phase="+remoteLightPhase+",at="+remoteLightAt+",server probe pending";
        var mismatches=lastRemoteLight.road().stream().filter(s->!s.loaded()||!s.lightCorrect()||clientSky(mc,s.at())!=s.sky())
                .limit(8).map(s->s.at().toShortString()+":server="+s.sky()+",client="+clientSky(mc,s.at())+",loaded="+s.loaded()
                        +",lightCorrect="+s.lightCorrect()+",block="+s.block()+",above="+s.above()).toList();
        var target=lastRemoteLight.target();
        return "phase="+remoteLightPhase+",at="+target.at().toShortString()+",server="+target.sky()+",client="+clientSky(mc,target.at())
                +",lightCorrect="+target.lightCorrect()+",normalWatch="+lastRemoteLight.normalWatch()+",cameraWatch="+lastRemoteLight.cameraWatch()
                +",serverLightWork="+lastRemoteLight.lightWork()+",clientLightWork="+mc.level.getLightEngine().hasLightWork()
                +",serverBlock="+target.block()+",serverAbove="+target.above()+",clientBlock="+mc.level.getBlockState(target.at())
                +",clientAbove="+mc.level.getBlockState(target.at().above())+",roadSamples="+lastRemoteLight.road().size()
                +",allRoadMatch="+remoteRoadLightMatches(mc)+",mismatches="+mismatches;
    }
    /** Exercise real remote chunk-light delivery, not an injected light packet.
     * Futures never block either thread; each server task only observes light or
     * changes the 25 roof blocks. The original screenshot waits for restoration. */
    private static boolean remoteLightRoundTrip(Minecraft mc)throws Exception{
        var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        if(remoteLightPhase==0){
            if(!roadsideSettled(roadsideFocus.get("curve-guidance")))return false;
            var point=roadsideFocus.get("remote-light");remoteLightAt=BlockPos.containing(point.x(),point.y(),point.z());
            var highway=roadsideNear(roadsideFocus.get("curve-guidance")).stream()
                    .filter(s->s.segment().edge().profile().id().equals("h4_rail")).findFirst().orElseThrow();
            remoteLightPoints=List.copyOf(roadLightPoints(highway,false));remoteLightPhase=1;
        }
        if(remoteLightPhase==6)return true;
        if(remoteLightPhase==2){
            if(!remoteCanopyWork.isDone())return false;
            remoteCanopy=remoteCanopyWork.join();remoteCanopyWork=null;remoteLightPhase=3;return false;
        }
        if(remoteLightPhase==4){
            if(!remoteCanopyRestore.isDone())return false;
            remoteCanopyRestore.join();remoteCanopyRestore=null;remoteCanopy=null;remoteLightPhase=5;return false;
        }
        if(remoteLightProbe==null){
            var at=remoteLightAt;var points=remoteLightPoints;
            remoteLightProbe=server.submit(()->RoadsideClientFixture.probeLight(server.getPlayerList().getPlayer(owner),at,points));return false;
        }
        if(!remoteLightProbe.isDone())return false;
        lastRemoteLight=remoteLightProbe.join();remoteLightProbe=null;
        check(!lastRemoteLight.normalWatch()&&lastRemoteLight.cameraWatch(),"remote light regression did not use a camera-only chunk: "+remoteLightState(mc));
        var target=lastRemoteLight.target();int sky=target.sky();
        boolean correctLevel=remoteLightPhase==3?sky>=0&&sky<15:sky==15;
        boolean match=target.loaded()&&target.lightCorrect()&&correctLevel&&clientSky(mc,target.at())==sky
                &&!lastRemoteLight.lightWork()&&!mc.level.getLightEngine().hasLightWork()
                &&(remoteLightPhase==3||remoteRoadLightMatches(mc));
        if(!match){remoteLightStableFrames=0;remoteLightFrame=-1;remoteLightSky=-1;return false;}
        long frame=editor.renderedScreenFrames();
        if(remoteLightSky!=sky){remoteLightSky=sky;remoteLightStableFrames=0;remoteLightFrame=-1;}
        if(remoteLightFrame!=frame){remoteLightFrame=frame;remoteLightStableFrames++;}
        if(remoteLightStableFrames<3)return false;
        remoteLightStableFrames=0;remoteLightFrame=-1;remoteLightSky=-1;
        if(remoteLightPhase==1){
            record("remote light initial "+remoteLightState(mc));var at=remoteLightAt;
            remoteCanopyWork=server.submit(()->RoadsideClientFixture.coverLight(server.getPlayerList().getPlayer(owner),at));remoteLightPhase=2;
        }else if(remoteLightPhase==3){
            record("remote light opaque roof "+remoteLightState(mc));var canopy=remoteCanopy;
            remoteCanopyRestore=server.submit(()->{RoadsideClientFixture.uncoverLight(server.overworld(),canopy);return true;});remoteLightPhase=4;
        }else{
            record("remote light restored "+remoteLightState(mc));remoteLightPhase=6;captureStableFrames=0;captureFrame=-1;return true;
        }
        return false;
    }
    private static void cleanupRemoteLight(Minecraft mc){
        var server=mc.getSingleplayerServer();if(server==null)return;
        var canopy=remoteCanopy;
        if(canopy!=null)server.execute(()->RoadsideClientFixture.uncoverLight(server.overworld(),canopy));
        else if(remoteCanopyWork!=null)remoteCanopyWork.thenAccept(value->server.execute(()->RoadsideClientFixture.uncoverLight(server.overworld(),value)));
    }
    private static void roadsideView(Minecraft mc,String name,float yaw,float pitch,double distance){
        // Orbit picking reads the last rendered MainCamera. Locate last so an
        // old world hit or selection cannot rotate this new fixture's pivot.
        rotateView(mc,yaw,pitch);zoomView(distance);editor.locateJob(roadsideFocus.get(name));
    }
    private static void requireCurveViews(){
        var near=roadsideNear(roadsideFocus.get("curve-guidance"));
        for(String id:List.of("o4_rail","h4_rail")){
            var road=near.stream().filter(s->s.segment().edge().profile().id().equals(id)).findFirst().orElseThrow(()->new IllegalStateException("missing native curve fixture "+id));
            check(roadsideRegionReady(road),"curve fixture region is not completely uploaded: "+id);
            var projected=editor.project(road.ribbon().station(road.ribbon().length()/2).center());
            check(projected!=null&&projected[0]>editor.width*.22&&projected[0]<editor.width*.72
                    &&projected[1]>editor.height*.14&&projected[1]<editor.height*.88,
                    "curve fixture is hidden by a panel or outside the native screenshot: "+id+" / "+Arrays.toString(projected));
        }
    }
    private static String roadsideState(Minecraft mc){
        if(roadsideFocus==null)return phase==53?"\nreference "+screenshotLightState(mc,Collections.singletonList(CityEditor.surface(site.host()))):"";
        String name=phase==56?"bridge-lights":phase==57?"curve-guidance":phase==59?"curve-chevron-front":phase==60?"curve-chevron-back":phase==61?"gentle-curve-guidance":"exit-sign";
        var focus=roadsideFocus.get(name);var near=roadsideNear(focus);
        var states=near.stream().map(surface->{var region=surface.region;return surface.segment().edge().profile().id()
                +" distance="+roadsideDistance(surface,focus)+" region="+(region==null?"absent":"mesh="+(region.mesh!=null)
                +",paint="+(region.markings!=null)+",drawPaint="+region.drawPaint+",work="+(region.work!=null)+",needs="+region.needsBuild()+",frame="+region.lastVisibleFrame);}).toList();
        return "\nroadside="+name+", focus="+focus+", projected="+Arrays.toString(editor.project(focus))
                +", camera="+mc.getCameraEntity().position()+", zoom="+editor.viewingDistance()+", renderDistance="+mc.options.getEffectiveRenderDistance()+", streamPending="+CityEditor.streamPending
                +", pendingRegions="+CityEditor.pendingRegionBuilds+", pendingCold="+CityEditor.pendingColdRegionBuilds
                +", visibleRegions="+CityEditor.visibleRegionCount+", surfaces="+CityEditor.surfaces().size()+", nearby="+states
                +"\nlighting "+screenshotLightState(mc,near)+"\nremoteLight "+remoteLightState(mc);
    }
    private static void check(boolean valid,String message){if(!valid)throw new IllegalStateException(message);}
    private static void record(String message)throws Exception{log.add(message);Files.write(Path.of("free-ramp-client-progress.txt"),log);}
    private static void press(String name){press(name,-1);}
    private static void press(String name,int atY){
        var button=editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(name)&&(atY<0||b.getY()==atY)).map(Button.class::cast)
                .findFirst().orElseThrow(()->new IllegalStateException("Missing active control: "+name+" / "+editor.message()));
        double scale=editor.height/506.0,x=(button.getX()+button.getWidth()*.5)*scale,y=(button.getY()+button.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);
    }
    private static void type(int atY,String text){
        var box=editor.children().stream().filter(c->c instanceof EditBox e&&e.getY()==atY).map(EditBox.class::cast).findFirst().orElseThrow();
        double scale=editor.height/506.0,x=(box.getX()+box.getWidth()*.5)*scale,y=(box.getY()+box.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);
        for(int i=0;i<32;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);
        for(char c:text.toCharArray())editor.charTyped(c,0);
        check(box.getValue().equals(text),"native numeric field input failed");
    }
    private static void pressAtY(int y){
        var button=editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getY()==y).map(Button.class::cast).findFirst().orElseThrow();press(button.getMessage().getString(),y);
    }
    private static void typeBox(EditBox box,String text){
        double scale=editor.height/506.0,x=(box.getX()+box.getWidth()*.5)*scale,y=(box.getY()+box.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);
        for(int i=0;i<64;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);
        for(char c:text.toCharArray())editor.charTyped(c,0);check(box.getValue().equals(text),"native numeric input failed");
    }
    private static void xInput(String... arguments)throws Exception{
        var args=new ArrayList<String>();args.add("xdotool");args.addAll(List.of(arguments));
        var command=new ProcessBuilder(args).inheritIO().start();
        if(!command.waitFor(3,java.util.concurrent.TimeUnit.SECONDS)){command.destroyForcibly();throw new IllegalStateException("native X modifier input timed out");}
        check(command.exitValue()==0,"native X input failed: "+String.join(" ",arguments));
    }
    private static void sendControlKey(boolean pressed)throws Exception{
        var window=Minecraft.getInstance().getWindow().getWindow();
        long nativeWindow=GLFWNativeX11.glfwGetX11Window(window);
        check(nativeWindow!=0,"Minecraft has no native X11 window for modifier input");
        // Xvfb does not run a window manager: directly focus the exact GLFW window,
        // then use XTest input. --window key events would bypass real keyboard state.
        xInput("windowfocus","--sync",Long.toUnsignedString(nativeWindow));
        xInput("keyup","Control_L","Control_R");
        if(pressed){controlHeld=true;xInput("keydown","Control_L");}
    }
    private static void controlKey(boolean pressed)throws Exception{
        sendControlKey(pressed);long now=net.minecraft.Util.getMillis();modifierDeadline=now+5000;modifierRetry=now+500;
    }
    private static boolean controlReady(boolean pressed)throws Exception{
        if(net.minecraft.client.gui.screens.Screen.hasControlDown()==pressed){if(!pressed)controlHeld=false;return true;}
        long now=net.minecraft.Util.getMillis();
        check(now<modifierDeadline,"native Ctrl "+(pressed?"press":"release")+" did not reach GLFW before deadline; focused="
                +GLFW.glfwGetWindowAttrib(Minecraft.getInstance().getWindow().getWindow(),GLFW.GLFW_FOCUSED));
        if(now>=modifierRetry){sendControlKey(pressed);modifierRetry=now+500;}
        return false;
    }
    private static void chooseOrdinaryOneWay(){
        press("普通");
        var box=editor.children().stream().filter(c->c instanceof EditBox e&&e.getY()==185).map(EditBox.class::cast).findFirst().orElseThrow();
        double scale=editor.height/506.0;editor.mouseClicked((box.getX()+20)*scale,(box.getY()+9)*scale,0);editor.mouseReleased((box.getX()+20)*scale,(box.getY()+9)*scale,0);
        for(char c:"o1_one".toCharArray())editor.charTyped(c,0);
        var preset=StandardSections.ALL.stream().filter(p->p.section().id().equals("o1_one")).findFirst().orElseThrow();press(preset.label());
        check(editor.draftProfile().id().equals("o1_one"),"native road catalog did not select ordinary one-way preset");
    }
    private static void rotateView(Minecraft mc,float yaw,float pitch){
        double x=editor.width*.5,y=editor.height*.5;
        double dx=(yaw-mc.getCameraEntity().getYRot())/.35,dy=(pitch-mc.getCameraEntity().getXRot())/.35;
        editor.mouseClicked(x,y,2);editor.mouseDragged(x+dx,y+dy,2,dx,dy);editor.mouseReleased(x+dx,y+dy,2);
    }
    private static void zoomView(double distance){
        editor.mouseScrolled(editor.width*.5,editor.height*.5,Math.log(distance/editor.viewingDistance())/Math.log(.86));
    }
    private static Gantries.Gantry nativeNoseSign()throws Exception{
        var id=InterchangeSigns.freeRampSignId(editor.freeRampSession().alignmentId());
        var holders=editor.lanePreviewRoads.values().stream().filter(surface->surface.segment().edge().gantries().stream().anyMatch(g->g.id().equals(id))).toList();
        check(holders.size()==1,"native preview needs exactly one generated nose sign "+id+"; roads="+editor.lanePreviewRoads.size()+", matching hosts="+holders.size());
        var surface=holders.get(0);var edge=surface.segment().edge();
        var sign=edge.gantries().stream().filter(g->g.id().equals(id)).findFirst().orElseThrow();
        double at=Gantries.project(surface.ribbon(),sign.anchor());
        boolean bridge=edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure()==RoadGraph.Structure.AUTO
                &&(edge.supports().raised(at,-1)||edge.supports().raised(at,1));
        var parts=Gantries.frameParts(sign,surface.ribbon(),edge.profile(),bridge);
        var symbols=Gantries.symbols(sign,surface.ribbon(),edge.profile());
        var rendered=editor.lanePreviewIndex==null?List.<RoadFixtures.Part>of():editor.lanePreviewIndex.fixtures(edge.id());
        if(hostViewStep==0)record("native nose sign "+id+" on host "+edge.id()+" ("+edge.profile().id()+"): kind="+sign.kind()+", routes="+sign.routes()
                +", frame parts="+parts.size()+", frame in renderer="+rendered.containsAll(parts)+", direction faces="+symbols.size()
                +", symbols in renderer="+surface.speedSymbols.containsAll(symbols)+", authored inscriptions="+surface.signs.size());
        check(!edge.alignment().equals(editor.freeRampSession().alignmentId()),"nose guide sign was omitted from the actual host-road preview");
        check(sign.kind()==Gantries.Kind.FORK,"generated nose sign has the wrong signboard kind: "+sign.kind());
        // This fixture is a highway exit: its nose confirms the departing branch.
        // Two panels are required only when a connector itself splits into two ramps.
        String expectedRoute="exit:"+editor.freeRampSession().alignmentId();
        check(sign.routes().size()==1&&sign.routes().get(0).id().equals(expectedRoute)
                &&sign.routes().get(0).side()==1&&sign.routes().get(0).form()==GuideSigns.Form.DIRECT,
                "generated highway nose sign has the wrong departure route: expected "+expectedRoute+" / right / DIRECT, actual="+sign.routes());
        check(!parts.isEmpty()&&parts.stream().anyMatch(part->part.visible()&&part.color()==0xff1c8a36),"generated nose sign has no visible green signboard");
        check(editor.lanePreviewIndex!=null&&rendered.containsAll(parts),"native preview renderer is missing generated nose-sign frame or board parts");
        check(!symbols.isEmpty()&&surface.speedSymbols.containsAll(symbols),"native preview renderer is missing generated nose-sign direction symbols");
        // Destinations start empty and can be edited later. Empty inscriptions are not an absent sign.
        return sign;
    }
    private static List<CityEditor.Surface> builtParallel(){
        if(parallelStart==null||parallelEnd==null)return List.of();
        return CityEditor.surfaces().stream().filter(surface->{
            var road=surface.segment();return road.edge().profile().id().equals("o1_one")
                &&Math.abs(road.start().position().y()-parallelStart.y())<.01&&Math.abs(road.end().position().y()-parallelEnd.y())<.01
                &&Math.abs(road.start().position().z()-parallelStart.z())<.01&&Math.abs(road.end().position().z()-parallelEnd.z())<.01;
        }).toList();
    }
    private static void sameAuthored(FreeRampDraft actual,FreeRampDraft expected,String why){
        check(actual!=null&&actual.alignmentId().equals(expected.alignmentId())&&actual.startTerminal().equals(expected.startTerminal())&&actual.endTerminal().equals(expected.endTerminal())
                &&actual.waypoints().equals(expected.waypoints())&&actual.profile().equals(expected.profile())&&actual.structure()==expected.structure()
                &&actual.clearance()==expected.clearance()&&actual.autoElevation()==expected.autoElevation()&&actual.reverseFlow()==expected.reverseFlow(),why);
    }
    private static void click(Point3 point){
        var xy=editor.project(point);check(xy!=null,"point behind camera: "+point);editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static void capture(Minecraft mc,String name)throws Exception{try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(name));}}
    private static EditBox snapHeightField(){
        return editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals("高度 Y（米）")).map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static void recordPreviewTiming(String fixture)throws Exception{
        var timing=editor.freeRampPreviewTiming();check(timing!=null,"complete current-generation preview has no matching request timing");
        check(timing.sentAt()>0&&timing.receivedAt()>=timing.sentAt()&&timing.drawnAt()>=timing.receivedAt(),"preview timing crossed request or generation boundaries");
        record("preview latency ["+fixture+"] request="+timing.request()+" generation="+timing.generation()
                +" send-to-complete-mesh="+(timing.receivedAt()-timing.sentAt())+" ms, send-to-two-rendered-frames="+(timing.drawnAt()-timing.sentAt())
                +" ms, polls="+timing.polls()+" (includes queue/scheduling/poll waiting, not FPS)");
    }
    private static void readSaved(Minecraft mc){
        var server=mc.getSingleplayerServer();persisted=server.submit(()->GraphStorage.in(server.overworld()).graph.edges().stream()
                .filter(edge->edge.alignment().equals(alignment)&&edge.freeRamp()!=null).map(RoadGraph.Edge::freeRamp).findFirst().orElse(null));
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.freeRampClient")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(phase==1&&mc.level!=null&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
            if(ticks>2400&&phase<62)throw new IllegalStateException("timeout in phase "+phase+" / "+(editor==null?"":editor.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                mc.options.renderDistance().set(8);world="SR-FreeRamp-"+UUID.randomUUID();
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                        registry->registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.level!=null&&mc.player!=null&&mc.player.onGround()&&mc.screen==null&&ticks>30){
                center=new Point3(mc.player.getX(),mc.player.getY(),mc.player.getZ());
                a=center.add(new Point3(-12,0,0));via=center.add(new Point3(0,0,6));b=center.add(new Point3(12,0,0));
                editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(center);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
                String feedback=System.getProperty("sr.feedbackClientStage","");
                if(!feedback.isEmpty()){
                    mc.options.renderDistance().set(16);
                    mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
                    phase=switch(feedback){case "toll"->63;case "gantry"->64;case "diamond"->65;case "endpoint"->66;case "bridge"->67;case "slow","slowbuild"->68;case "regression10"->69;default->throw new IllegalArgumentException("Unknown native feedback stage: "+feedback);};
                    ticks=0;record("Focused native feedback starting at "+feedback);
                }
            }else if(phase==2&&ticks>20){press("匝道");record("native freeform toolbar opened");next();}
            else if(phase==3&&ticks>10){
                click(a);click(via);click(b);
                check(editor.freeRampSession().stage()==FreeRampSession.Stage.ROUTING&&editor.freeRampSession().waypoints().size()==2,"empty-space clicks did not append waypoints");
                var xy=editor.project(center);editor.mouseClicked(xy[0],xy[1],1);editor.mouseReleased(xy[0],xy[1],1);
                check(editor.freeRampSession().waypoints().size()==1,"right click did not remove exactly one waypoint");
                click(b);editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
                check(editor.freeRampSession().tuning()&&editor.freeRampSession().waypoints().size()==1,"Enter did not finish draft with authored via point");
                alignment=editor.freeRampSession().alignmentId();record("native routing, undo-point and finish passed");next();
            }else if(phase==4&&previewVisible()&&ticks>8){
                recordPreviewTiming("free nodes");capture(mc,"free-ramp-draft.png");var before=editor.freeRampSession().draft();
                float yaw=mc.getCameraEntity().getYRot();var xy=editor.project(center);
                editor.mouseClicked(xy[0],xy[1],2);editor.mouseDragged(xy[0]+18,xy[1]+7,2,18,7);editor.mouseReleased(xy[0]+18,xy[1]+7,2);
                check(editor.freeRampSession().draft().equals(before)&&mc.getCameraEntity().getYRot()!=yaw,"shared middle-drag camera control changed route or failed to rotate");record("same middle-drag camera controls as ordinary drawing");next();
            }else if(phase==5&&ticks>5){
                if(dragStep==0){
                    var point=editor.freeRampSession().waypoints().get(0).position();var xy=editor.project(point);var previous=editor.draft;
                    editor.mouseClicked(xy[0],xy[1],0);editor.mouseDragged(xy[0]+12,xy[1]+3,0,12,3);
                    check(!editor.freeRampSession().waypoints().get(0).position().equals(point),"native waypoint drag did not update authored point");
                    check(editor.draft!=null&&editor.draft!=previous,"drag shape waited for asynchronous validation instead of following the same input event");
                    editor.mouseReleased(xy[0]+12,xy[1]+3,0);
                    controlKey(true);dragStep=1;ticks=0;return;
                }
                if(dragStep==1){
                    if(!controlReady(true))return;
                    var point=editor.freeRampWaypoint(0);var xy=editor.project(point);editor.mouseClicked(xy[0],xy[1],0);
                    editor.mouseDragged(xy[0],xy[1]-12,0,0,-12);
                    var moved=editor.freeRampSession().waypoints().get(0);
                    check(moved.elevationMode()==ElevationMode.LOCKED_Y&&moved.position().y()>point.y()&&Math.abs(moved.position().x()-point.x())<1e-5&&Math.abs(moved.position().z()-point.z())<1e-5,"Ctrl drag did not move the point vertically in place");
                    check(editor.draft!=null,"Ctrl-height drag lost immediate preview");editor.mouseReleased(xy[0],xy[1]-12,0);
                    controlKey(false);dragStep=2;ticks=0;return;
                }
                if(!controlReady(false))return;
                var absolute=editor.freeRampSession().waypoints().get(0).position();press("点 1 · 锁定 Y");
                var relative=editor.freeRampSession().waypoints().get(0);
                check(relative.elevationMode()==ElevationMode.RELATIVE&&Math.abs(relative.position().y()+center.y()-absolute.y())<.02,"relative-height switch changed world elevation");
                type(176,"0.75");press("设置",175);type(224,"1.25");press("设置",223);
                press("双车道");type(283,"6.25");press("设置",282);press("自动净空纵坡 · 开");press("行车方向 · A → B");
                check(editor.freeRampSession().waypoints().get(0).elevationMode()==ElevationMode.RELATIVE&&editor.freeRampSession().waypoints().get(0).position().y()==.75,"relative offset field became absolute Y");
                record("same-event drag preview, native Ctrl-height drag, relative-height conversion, offset, tension, two lanes, clearance, auto-elevation and direction controls passed");next();
            }else if(phase==6&&previewVisible()&&ticks>8){
                if(!draftHistoryChecked){
                    var ready=editor.freeRampSession().draft();press("›");press("撤销");
                    check(editor.freeRampSession().reverseFlow()!=ready.reverseFlow(),"authoritative preview reply erased local draft undo history");
                    press("重做");sameAuthored(editor.freeRampSession().draft(),ready,"draft redo after preview did not restore complete parameters");press("‹");
                    draftHistoryChecked=true;record("native draft undo/redo survived authoritative preview round-trip");ticks=0;return;
                }
                authored=editor.freeRampSession().draft();capture(mc,"free-ramp-tuning.png");
                var stale=new net.minecraft.nbt.CompoundTag();stale.putBoolean("DraftJobReply",true);stale.putBoolean("FreeRamp",true);
                stale.putLong("Request",editor.freeRampValidationRequest());stale.putString("Phase","REVIEW");
                stale.put("FreeRampDraft",com.sora.splineroads.editor.FreeRampCodec.write(authored));
                stale.put("LanePreviewRoads",new net.minecraft.nbt.ListTag());
                press("确认建造");editor.receive(stale);editor.receive(stale);
                check(editor.busy()&&editor.freeRampSession().stage()==FreeRampSession.Stage.COMMITTED,"late duplicate REVIEW moved an active build back into tuning");
                record("late duplicate ready replies cannot reset the active build or stop its polling");next();
            }else if(phase==7&&!editor.busy()&&ticks>30){readSaved(mc);next();}
            else if(phase==8&&persisted.isDone()&&screenSettled()){
                var saved=persisted.join();sameAuthored(saved,authored,"committed authored draft or parameter metadata differs");
                capture(mc,"free-ramp-built.png");record("atomic native build persisted complete authored draft");press("选择");next();
            }else if(phase==9&&ticks>12){
                var surface=CityEditor.surfaces().stream().filter(s->s.segment().edge().alignment().equals(alignment)).findFirst().orElseThrow();
                click(surface.segment().curve().at(.5));check(editor.inspected()!=null,"native selection missed built ramp");press("编辑匝道");
                sameAuthored(editor.freeRampSession().draft(),authored,"re-edit lost authored point modes or parameters");next();
            }else if(phase==10&&previewVisible()&&ticks>8){
                click(editor.freeRampWaypoint(0));editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);
                check(editor.freeRampSession().waypoints().isEmpty(),"Delete left a hidden authored waypoint");record("native re-edit and Delete passed");
                editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);long accepted=editor.freeRampValidationRequest();
                check(accepted>0,"build intent did not start a validation request");
                for(int i=0;i<4;i++)editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
                check(editor.freeRampValidationRequest()==accepted,"repeated Enter restarted and cancelled the in-flight validation request");
                record("five immediate Enter presses preserve one validation request and one build intent");next();
            }else if(phase==11&&ticks>8){capture(mc,"free-ramp-edited.png");next();}
            else if(phase==12&&!editor.busy()&&ticks>30){readSaved(mc);next();}
            else if(phase==13&&persisted.isDone()){
                check(persisted.join()!=null&&persisted.join().waypoints().isEmpty(),"edited draft was not replaced atomically");
                press("›");press("撤销");next();
            }else if(phase==14&&!editor.busy()&&ticks>25){readSaved(mc);next();}
            else if(phase==15&&persisted.isDone()&&screenSettled()){
                sameAuthored(persisted.join(),authored,"one undo failed to restore original route and authored draft");
                capture(mc,"free-ramp-undo.png");record("one undo restored complete prior freeform route");
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();host=server.submit(()->FreeRampClientFixture.install(server.getPlayerList().getPlayer(owner),center));next();
            }else if(phase==16&&host.isDone()&&ticks>15){
                site=host.join();if(CityEditor.surface(site.host())==null)return;
                press("‹");press("匝道");press("单车道");
                if(editor.freeRampSession().reverseFlow())press("行车方向 · B → A");
                if(!editor.freeRampSession().autoElevation())press("自动净空纵坡 · 关");
                editor.mouseScrolled(editor.width*.5,editor.height*.5,-8);editor.locateJob(site.start());editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==17&&ticks>10){
                click(site.start());check(editor.freeRampSession().start()!=null&&editor.freeRampSession().start().kind()==TerminalKind.LANE_TAPER,"native highway click did not infer lane taper");
                editor.locateJob(site.waypoint());next();
            }else if(phase==18&&ticks>10){
                click(site.waypoint());check(editor.freeRampSession().waypoints().size()==1,"native highway ramp waypoint missing");editor.locateJob(site.end());next();
            }else if(phase==19&&ticks>10){
                click(site.end());editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
                check(editor.freeRampSession().tuning()&&editor.freeRampSession().start().taperMode()==TaperMode.AUXILIARY&&editor.freeRampSession().end().kind()==TerminalKind.FREE_NODE,"native AUX to FREE draft failed");
                press("A 端 · 车道渐变");editor.locateJob(site.focus());next();
            }else if(phase==20&&previewVisible()&&screenSettled()&&ticks>15){
                check(editor.staged.values().stream().anyMatch(s->!s.segment().edge().tapers().isEmpty()),"native host preview omitted the taper");
                boolean gore=editor.lanePreviewIndex!=null&&editor.staged.values().stream().filter(s->s.segment().edge().alignment().equals(editor.freeRampSession().alignmentId()))
                        .anyMatch(s->!editor.lanePreviewIndex.goreMasks(s.segment().edge().id()).isEmpty());
                check(gore,"native host preview omitted the gore");
                var nose=nativeNoseSign();
                if(hostViewStep==0){
                    recordPreviewTiming("highway AUX to FREE");capture(mc,"free-ramp-host-preview.png");hostOverviewZoom=editor.viewingDistance();zoomView(42);rotateView(mc,-65,45);
                    editor.locateJob(nose.anchor().add(new Point3(0,nose.clearance()+1.3,0)));
                    hostViewStep=1;ticks=0;screenFrameAtPhase=editor.renderedScreenFrames();return;
                }
                capture(mc,"free-ramp-host-guide-sign-oblique.png");record("native long-highway AUX to FREE picking, host taper, gore and generated guide sign preview passed");
                zoomView(hostOverviewZoom);editor.locateJob(site.focus());
                var xy=editor.project(site.focus());
                for(int i=0;i<8&&editor.freeRampSession().start()!=null;i++){editor.mouseClicked(xy[0],xy[1],1);editor.mouseReleased(xy[0],xy[1],1);}
                check(editor.freeRampSession().stage()==FreeRampSession.Stage.PICK_START,"right-click all did not return to empty session");next();
            }else if(phase==21&&ticks>18&&screenSettled()){
                check(editor.draft==null&&editor.lanePreviewRoads.isEmpty()&&editor.staged.isEmpty(),"cancelled ramp preview reappeared after old worker/server replies");
                record("right-click all cleared ribbons, geometry and asynchronous replies");press("绘制");chooseOrdinaryOneWay();editor.locateJob(site.start());editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==22&&ticks>8){
                pressAtY(214);press("高度");click(site.start());pressAtY(214);
                var box=editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals("高度 Y（米）")).map(EditBox.class::cast).findFirst().orElseThrow();
                check(Math.abs(Double.parseDouble(box.getValue())-site.start().y())<.05,"height snapping did not read the picked road Y");
                typeBox(box,Double.toString(site.start().y()+6));press("应用吸附规则");pressAtY(214);
                var distance=editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals("平行距离（米，可留空）")).map(EditBox.class::cast).findFirst().orElseThrow();
                typeBox(distance,"12");press("平行");click(site.start());next();
            }else if(phase==23&&ticks>8){
                click(site.start().add(new Point3(0,6,30)));
                check(editor.draft!=null,"fixed-distance parallel tool omitted immediate draft");
                for(var row:editor.draft.stations()){
                    check(Math.abs(row.center().y()-(site.start().y()+6))<1e-6,"height snapping did not flatten every parallel point");
                    check(Math.abs(Math.abs(row.center().z()-(center.z()+80))-12)<.02,"parallel road centerline did not retain the entered 12m distance");
                }
                record("native reference-road picking, world-Y input and fixed 12m parallel drawing passed");next();
            }else if(phase==24&&editor.prepared()&&!editor.busy()&&ticks>8&&screenSettled()){
                capture(mc,"free-ramp-parallel-height-preview.png");parallelStart=editor.jobStart();parallelEnd=editor.jobEnd();press("建造");
                if(editor.children().stream().anyMatch(c->c instanceof Button button&&button.active&&button.getMessage().getString().equals("确认建造")))press("确认建造");next();
            }else if(phase==25&&!editor.busy()&&ticks>12){
                var built=builtParallel();if(built.stream().mapToDouble(surface->surface.ribbon().length()).sum()<parallelStart.distance(parallelEnd)-.05)return;
                check(!built.isEmpty()&&built.stream().allMatch(surface->surface.segment().edge().profile().lighting().side()==StreetLights.Side.RIGHT),"built ordinary one-way road lost one-sided lighting");
                int lamps=0,directionStrips=0;
                for(var surface:built){
                    var road=surface.segment();var path=ContinuousCollision.ribbon(mc.level,road.edge().id());if(path==null)return;
                    var fixtures=ContinuousCollision.fixtures(mc.level,road.edge().id());
                    for(var light:road.edge().streetLights()){
                        lamps++;check(light.foot().z()>road.start().position().z(),"built road placed an actual lamp on the wrong side");
                        check(fixtures.containsAll(light.parts()),"built one-way lamp parts are absent from the actual world renderer");
                    }
                    // This parallel fixture has no junction, rail or toll marking windows.
                    var expected=RoadPaint.directionArrows(road,path,List.of());directionStrips+=expected.size();
                    check(surface.markings(path).containsAll(expected),"built one-way direction arrows are absent from the actual pavement markings");
                }
                check(lamps>0,"built ordinary one-way route generated no streetlights");
                check(directionStrips>0,"built ordinary one-way route generated no direction arrows");
                editor.locateJob(parallelStart.mix(parallelEnd,.4));press("选择");editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
                record("native ordinary one-way parallel road built with "+lamps+" actual right-side lamps and "+directionStrips+" rendered direction strips");next();
            }else if(phase==26&&ticks>8&&screenSettled()){
                capture(mc,"free-ramp-oneway-built-top.png");rotateView(mc,-65,45);next();
            }else if(phase==27&&ticks>8&&screenSettled()){
                capture(mc,"free-ramp-oneway-built-oblique.png");press("匝道");editor.locateJob(parallelStart.mix(parallelEnd,.4));editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==28&&ticks>8&&screenSettled()){
                var at=parallelStart.mix(parallelEnd,.4);click(at);var initial=editor.freeRampSession().start();
                check(initial!=null&&initial.kind()==TerminalKind.LANE_TAPER,"ordinary road did not begin as an inferred taper");click(at.add(new Point3(0,0,15)));
                check(editor.freeRampSession().start().kind()==TerminalKind.SURFACE_JUNCTION&&editor.freeRampSession().waypoints().size()==1,"perpendicular routing did not infer a surface junction");
                press("›");press("撤销");check(editor.freeRampSession().start().equals(initial)&&editor.freeRampSession().waypoints().isEmpty(),"one native undo did not remove both point and inferred terminal change");
                press("重做");check(editor.freeRampSession().start().kind()==TerminalKind.SURFACE_JUNCTION&&editor.freeRampSession().waypoints().size()==1,"native redo did not restore inferred terminal with its point");
                press("A 端 · 地面平交");press("地面平交  ▸");press("自由端点");check(editor.freeRampSession().start().kind()==TerminalKind.FREE_NODE,"manual terminal choice failed");
                press("撤销");check(editor.freeRampSession().start().kind()==TerminalKind.SURFACE_JUNCTION&&editor.freeRampSession().waypoints().size()==1,"manual terminal choice did not retain its own undo step");
                press("重做");check(editor.freeRampSession().start().kind()==TerminalKind.FREE_NODE,"manual terminal redo failed");press("取消草稿");
                record("native inferred terminal and waypoint undo together; manual terminal selection undoes independently");press("‹");press("匝道");
                var source=CityEditor.surface(site.host()).segment();var lane=LaneTapers.lanes(source.edge().profile()).stream()
                        .filter(value->value.flow()==CrossSection.Flow.FORWARD).max(Comparator.comparingDouble(value->Math.abs(value.center()))).orElseThrow();
                continuationNode=source.end().id();widePortPoint=source.ribbon().station(source.ribbon().length()-1.5).at(lane.center());
                continuationLanePoint=source.ribbon().station(source.ribbon().length()).at(lane.center());continuationEnd=continuationLanePoint.add(new Point3(26,0,0));
                check(widePortPoint.distance(source.end().position())>3.5,"wide native endcap fixture is inside the old centre-radius picking area");
                editor.locateJob(source.end().position());editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==29&&ticks>8&&screenSettled()){
                click(widePortPoint);
                check(editor.freeRampSession().start().kind()==TerminalKind.FREE_NODE&&continuationNode.equals(editor.freeRampSession().start().snapNodeId()),"outer-lane click did not pick the wide road's real open node");
                press("A 端 · 节点续接");press("节点续接  ▸");press("节点续接 · 点选开放端口");
                click(CityEditor.surface(site.host()).segment().end().position().add(new Point3(-20,0,0)));
                check(continuationNode.equals(editor.freeRampSession().start().snapNodeId())&&editor.message().contains("不是开放端口"),"explicit continuation mode accepted a main-road midsection");
                click(widePortPoint);check(continuationNode.equals(editor.freeRampSession().start().snapNodeId()),"explicit continuation picker failed on the whole wide endcap");
                editor.locateJob(continuationEnd.add(new Point3(-13,0,0)));next();
            }else if(phase==30&&ticks>8&&screenSettled()){
                click(continuationEnd);editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
            }else if(phase==31&&previewVisible()&&ticks>8&&screenSettled()){
                var route=editor.freeRampSession().alignmentId();
                check(editor.staged.values().stream().filter(surface->surface.segment().edge().alignment().equals(route))
                        .flatMap(surface->java.util.stream.Stream.of(surface.segment().start(),surface.segment().end()))
                        .anyMatch(node->node.socket()!=null&&node.socket().hostNode().equals(continuationNode)
                                &&node.position().distance(continuationLanePoint)<1e-5&&!node.id().equals(continuationNode)),
                        "server preview did not attach the real host node socket at the selected lane centre");
                recordPreviewTiming("wide open-node lane continuation");capture(mc,"freeform4-node-continuation.png");
                record("native wide outer-lane continuation stayed at selected lane centre with a real host socket; midsection rejected");
                press("取消草稿");editor.locateJob(site.waypoint());next();
            }else if(phase==32&&ticks>8&&screenSettled()){
                click(site.waypoint());editor.locateJob(site.start());next();
            }else if(phase==33&&ticks>8&&screenSettled()){
                click(site.start());check(editor.freeRampSession().tuning()&&!editor.freeRampSession().reverseFlow(),"arrival direction fixture did not create an A-to-B ramp");
                press("B 端 · 车道渐变");press("增道 · 主线车道数不变");press("汇入方向 · 与主路同向");
                check(editor.freeRampSession().end().oppositeFlow()&&!editor.freeRampSession().reverseFlow(),"arrival-direction button changed whole-ramp travel or did not set the terminal option");
                for(int i=0;i<3;i++)press("中间 · "+editor.freeRampSession().end().divider().label);
                check(editor.freeRampSession().end().divider()==TerminalDivider.GREEN,"native arrival divider control did not cycle to the selected green median");
                var before=editor.freeRampSession().draft();press("匝道体 · 1 车道");press("行车方向 · A → B");
                check(editor.freeRampSession().reverseFlow()&&!editor.freeRampSession().end().oppositeFlow(),"new departure retained a hidden arrival-only opposite-flow option");
                press("›");press("撤销");sameAuthored(editor.freeRampSession().draft(),before,"one undo did not restore travel and arrival direction together");
                press("‹");press("B 端 · 车道渐变");next();
            }else if(phase==34&&ticks>8&&screenSettled()){
                check(editor.freeRampSession().end().oppositeFlow()&&!editor.freeRampSession().reverseFlow()
                        &&editor.freeRampSession().end().divider()==TerminalDivider.GREEN,"arrival direction or separator changed after async preview refresh");
                capture(mc,"freeform4-arrival-direction.png");record("native borrowed arrival has four selectable central separators; travel reversal and one undo preserve the complete arrival choice");
                press("取消草稿");press("绘制");pressAtY(214);next();
            }else if(phase==35&&ticks>8&&screenSettled()){
                typeBox(snapHeightField(),"71.25");var initialDraft=editor.draft;
                float yaw=mc.getCameraEntity().getYRot(),pitch=mc.getCameraEntity().getXRot();double x=editor.width*.35,y=editor.height*.5;
                editor.mouseClicked(x,y,2);editor.mouseDragged(x+20,y+6,2,20,6);editor.mouseReleased(x+20,y+6,2);
                check(mc.getCameraEntity().getYRot()!=yaw&&snapHeightField().getValue().equals("71.25"),"snap panel blocked outside middle rotation or lost edited field text");
                float turned=mc.getCameraEntity().getYRot();var field=snapHeightField();double scale=editor.height/506.0;
                double insideX=(field.getX()+field.getWidth()*.5)*scale,insideY=(field.getY()+field.getHeight()*.5)*scale;
                editor.mouseClicked(insideX,insideY,2);editor.mouseDragged(insideX+18,insideY+4,2,18,4);editor.mouseReleased(insideX+18,insideY+4,2);
                check(mc.getCameraEntity().getYRot()==turned&&snapHeightField().getValue().equals("71.25"),"snap-panel field middle gesture rotated the camera or changed text");
                double zoom=editor.viewingDistance();editor.mouseScrolled(insideX,insideY,1);check(editor.viewingDistance()==zoom,"field scroll reached the world camera");
                editor.mouseScrolled(x,y,1);check(editor.viewingDistance()<zoom,"snap panel blocked outside viewport zoom");editor.mouseScrolled(x,y,-1);
                editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);check(editor.draft==initialDraft,"left click placed hidden road geometry behind the snap panel");
                rotateView(mc,yaw,pitch);check(snapHeightField().getValue().equals("71.25"),"camera restoration lost pending numeric input");
                check(editor.children().stream().anyMatch(c->c instanceof Button button&&button.getMessage().getString().equals("高度")),"snap panel omitted the renamed Height control");
                record("snap-panel outside middle rotation and wheel zoom preserve input; field middle/scroll and outside left clicks stay isolated");next();
            }else if(phase==36&&ticks>8&&screenSettled()){
                capture(mc,"freeform3-snaps-wide.png");originalWindowWidth=mc.getWindow().getWidth();originalWindowHeight=mc.getWindow().getHeight();
                GLFW.glfwSetWindowSize(mc.getWindow().getWindow(),960,720);next();
            }else if(phase==37&&ticks>8&&screenSettled()&&mc.getWindow().getWidth()==960&&mc.getWindow().getHeight()==720){
                check(snapHeightField().getValue().equals("71.25"),"native narrow resize lost pending height input");
                for(var child:editor.children())if(child instanceof EditBox box&&box.getY()==292)
                    check(box.getX()>=0&&(box.getX()+box.getWidth())*editor.height/506.0<=editor.width,"snap numeric field escaped the narrow viewport");
                capture(mc,"freeform3-snaps-narrow.png");record("snap height/unit captions captured at "+originalWindowWidth+"x"+originalWindowHeight+" and native 960x720 with pending input preserved");
                GLFW.glfwSetWindowSize(mc.getWindow().getWindow(),originalWindowWidth,originalWindowHeight);next();
            }else if(phase==38&&ticks>8&&screenSettled()&&mc.getWindow().getWidth()==originalWindowWidth&&mc.getWindow().getHeight()==originalWindowHeight){
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);press("帮助");press("键鼠操作");next();
            }else if(phase==39&&ticks>8&&screenSettled()){
                String[] pages={"键鼠操作","接头方式","高度与预览","绘制吸附"};
                String[] names={"keyboard","terminals","height-preview","drawing-snaps"};
                capture(mc,"free-ramp-help-"+names[helpStep]+".png");if(helpStep==1)capture(mc,"free-ramp-operation-help.png");
                helpStep++;if(helpStep<pages.length){press(pages[helpStep]);ticks=0;screenFrameAtPhase=editor.renderedScreenFrames();return;}
                press("返回编辑");editor.locateJob(parallelStart.mix(parallelEnd,.4));press("选择");editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==40&&ticks>8&&screenSettled()){
                check(editor.children().stream().anyMatch(c->c instanceof Button button&&button.getMessage().getString().equals("多层选择")),"direction-edit fixture did not enter road-selection mode after locating the camera");
                var originals=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var surface:builtParallel())originals.put(surface.segment().edge().id(),surface.segment());
                directionBefore=Map.copyOf(originals);check(!directionBefore.isEmpty(),"direction-edit fixture has no built road");
                click(parallelStart.mix(parallelEnd,.4));check(editor.inspected()!=null,"native direction selection missed the one-way road");
                press("改变行驶方向");next();
            }else if(phase==41&&editor.prepared()&&!editor.busy()&&ticks>8&&screenSettled()){
                var changed=editor.staged.values().stream().filter(surface->directionBefore.containsKey(surface.segment().edge().id())).toList();
                check(changed.size()==directionBefore.size(),"direction preview did not expand the selected construction sections");
                for(var surface:changed){var road=surface.segment();var old=directionBefore.get(road.edge().id());
                    check(TrafficDirections.oneWay(road)==TrafficDirections.reversed(TrafficDirections.oneWay(old)),"native direction preview did not reverse lane flow");
                    check(road.curve().equals(old.curve())&&road.start().equals(old.start())&&road.end().equals(old.end()),"direction preview moved the road");}
                capture(mc,"freeform4-direction-preview.png");press("确认变更");
                if(editor.children().stream().anyMatch(c->c instanceof Button button&&button.active&&button.getMessage().getString().equals("确认建造")))press("确认建造");next();
            }else if(phase==42&&!editor.busy()&&ticks>12&&screenSettled()){
                var built=builtParallel();if(built.size()!=directionBefore.size()||built.stream().anyMatch(surface->TrafficDirections.oneWay(surface.segment())
                        !=TrafficDirections.reversed(TrafficDirections.oneWay(directionBefore.get(surface.segment().edge().id())))))return;
                for(var surface:built){var road=surface.segment();var old=directionBefore.get(road.edge().id());
                    check(road.curve().equals(old.curve())&&road.start().equals(old.start())&&road.end().equals(old.end()),"committed direction edit moved the road");
                    var arrows=RoadPaint.directionArrows(road,surface.ribbon(),List.of());check(!arrows.isEmpty()&&surface.markings(surface.ribbon()).containsAll(arrows),"new directional arrows missing from built renderer");}
                capture(mc,"freeform4-direction-built.png");record("native selected one-way road reversed through preview and commit with the same geometry and updated pavement arrows");
                press("›");press("撤销");next();
            }else if(phase==43&&!editor.busy()&&ticks>12&&screenSettled()){
                if(!parallelCleanupRequested){
                    var built=builtParallel();if(built.size()!=directionBefore.size()||built.stream().anyMatch(surface->TrafficDirections.oneWay(surface.segment())
                            !=TrafficDirections.oneWay(directionBefore.get(surface.segment().edge().id()))))return;
                    record("one native undo restored the original selected-road travel direction");
                    // The +6m parallel-road fixture crosses the later ramp's protected departure
                    // and cannot provide its configured 6.25m clearance. Retire that fixture
                    // through normal history before testing the original highway route again.
                    press("撤销");parallelCleanupRequested=true;ticks=0;screenFrameAtPhase=editor.renderedScreenFrames();return;
                }
                if(!builtParallel().isEmpty())return;
                check(CityEditor.surface(site.host())!=null,"parallel-fixture cleanup removed the highway host");
                record("one native undo removed the parallel-road fixture before rebuilding the highway ramp with full clearance checks");
                press("‹");press("匝道");press("单车道");
                if(editor.freeRampSession().reverseFlow())press("行车方向 · B → A");
                zoomView(hostOverviewZoom);editor.locateJob(site.start());editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==44&&ticks>8&&screenSettled()){
                click(site.start());editor.locateJob(site.waypoint());next();
            }else if(phase==45&&ticks>8&&screenSettled()){
                click(site.waypoint());editor.locateJob(site.end());next();
            }else if(phase==46&&ticks>8&&screenSettled()){
                click(site.end());editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
                check(editor.freeRampSession().tuning(),"long-highway build fixture did not finish routing");
                highwayBuiltAlignment=editor.freeRampSession().alignmentId();editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
            }else if(phase==47&&!editor.busy()&&ticks>8){
                if(CityEditor.surfaces().stream().noneMatch(surface->surface.segment().edge().alignment().equals(highwayBuiltAlignment)))return;
                check(editor.freeRampSession().stage()==FreeRampSession.Stage.PICK_START,"completed highway ramp did not clear the building state");
                editor.locateJob(site.focus());next();
            }else if(phase==48&&ticks>8&&screenSettled()){
                capture(mc,"freeform4-highway-built.png");record("native long-highway ramp accepted build intent during validation, completed construction and refreshed the editor state");
                press("›");press("撤销");next();
            }else if(phase==49&&!editor.busy()&&ticks>12&&screenSettled()){
                if(CityEditor.surfaces().stream().anyMatch(surface->surface.segment().edge().alignment().equals(highwayBuiltAlignment)))return;
                check(CityEditor.surface(site.host())!=null,"undo of the highway ramp did not restore the original host road");
                record("one native undo removed the complete highway ramp and restored its main road");
                press("‹");press("绘制");chooseOrdinaryOneWay();pressAtY(214);
                var distance=editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals("平行距离（米，可留空）")).map(EditBox.class::cast).findFirst().orElseThrow();
                typeBox(distance,"");press("重选参考");click(site.start());press("取消");
                var road=CityEditor.surface(site.host()).segment();
                parallelStart=road.curve().at(.35).add(new Point3(0,6,30));parallelEnd=parallelStart.add(new Point3(40,0,0));
                editor.locateJob(parallelStart.mix(parallelEnd,.5));zoomView(110);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==50&&ticks>8&&screenSettled()){
                click(parallelStart);click(parallelEnd);
                check(editor.jobStart().distance(parallelStart)<.05&&editor.jobEnd().distance(parallelEnd)<.05,"blank-distance parallel drawing did not preserve its authored short interval");
                next();
            }else if(phase==51&&editor.prepared()&&!editor.busy()&&ticks>8&&screenSettled()){
                var beforeStart=editor.jobStart();var beforeEnd=editor.jobEnd();
                var target=beforeStart.add(new Point3(-6,0,8));var from=editor.project(beforeStart);var to=editor.project(target);
                editor.mouseClicked(from[0],from[1],0);editor.mouseDragged(to[0],to[1],0,to[0]-from[0],to[1]-from[1]);editor.mouseReleased(to[0],to[1],0);
                check(editor.jobStart().distance(target)<.05,"parallel start handle did not move to target");
                check(editor.jobEnd().distance(beforeEnd.add(new Point3(0,0,8)))<.05,"moving parallel start left the other end behind");
                next();
            }else if(phase==52&&editor.prepared()&&!editor.busy()&&ticks>8&&screenSettled()){
                var beforeStart=editor.jobStart();var beforeEnd=editor.jobEnd();
                var target=beforeEnd.add(new Point3(7,0,-4));var from=editor.project(beforeEnd);var to=editor.project(target);
                editor.mouseClicked(from[0],from[1],0);editor.mouseDragged(to[0],to[1],0,to[0]-from[0],to[1]-from[1]);editor.mouseReleased(to[0],to[1],0);
                check(editor.jobEnd().distance(target)<.05,"parallel end handle did not move to target");
                check(editor.jobStart().distance(beforeStart.add(new Point3(0,0,-4)))<.05,"moving parallel end left the other end behind");
                next();
            }else if(phase==53&&editor.prepared()&&!editor.busy()&&ticks>8&&screenSettled()
                    &&screenshotLightReady(mc,Collections.singletonList(CityEditor.surface(site.host())))){
                capture(mc,"freeform5-parallel-and-wordmark.png");record("native short parallel draft kept both endpoints linked through two handle drags and authoritative async preview; reference mesh, paint and light completed: "+screenshotLightState(mc,List.of(CityEditor.surface(site.host()))));
                press("取消");pressAtY(214);press("平行");
                var height=editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals("高度 Y（米）")).map(EditBox.class::cast).findFirst().orElseThrow();
                var road=CityEditor.surface(site.host()).segment();typeBox(height,Double.toString(road.end().position().y()));press("应用吸附规则");
                editor.locateJob(road.end().position().add(new Point3(20,0,0)));next();
            }else if(phase==54&&ticks>8&&screenSettled()){
                var road=CityEditor.surface(site.host()).segment();var edge=road.ribbon().stations().get(road.ribbon().stations().size()-1).at(road.edge().profile().width()/2-.4);
                click(edge);check(editor.jobStart().distance(road.end().position())<.001,"ordinary drawing did not snap the full wide road endcap to its real node");
                record("native ordinary drawing picked the wide road end from its outside lane without enabling lane snapping");
                press("取消");
                // The editor limits camera distance to 60% of its chunk radius.
                // Widen only these visual fixtures; the prior interaction timings stay at eight chunks.
                mc.options.renderDistance().set(16);
                    mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                roadside=server.submit(()->RoadsideClientFixture.install(server.getPlayerList().getPlayer(owner),center.add(new Point3(-80,0,260))));next();
            }else if(phase==55&&roadside.isDone()){
                roadsideFocus=roadside.join();
                roadsideView(mc,"bridge-lights",-55,35,125);
                var server=mc.getSingleplayerServer();server.execute(()->{var level=server.overworld();level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);level.setDayTime(13000);});
                record("native roadside fixtures installed through real structure planning, collision validation, terrain transaction and world commit");next();
            }else if(phase==56&&ticks>40&&roadsideSettled(roadsideFocus.get("bridge-lights"))){
                capture(mc,"freeform5-bridge-lights.png");record("bridge-lights "+screenshotLightState(mc,roadsideNear(roadsideFocus.get("bridge-lights"))));
                roadsideView(mc,"curve-guidance",-25,50,150);
                mc.getSingleplayerServer().execute(()->mc.getSingleplayerServer().overworld().setDayTime(6000));next();
            }else if(phase==57&&ticks>30&&screenSettled()){
                if(!remoteLightRoundTrip(mc)||!roadsideSettled(roadsideFocus.get("curve-guidance")))return;
                requireCurveViews();capture(mc,"freeform5-curve-guidance.png");record("curve-guidance "+screenshotLightState(mc,roadsideNear(roadsideFocus.get("curve-guidance"))));
                roadsideView(mc,"exit-sign",-90,12,30);next();
            }else if(phase==58&&ticks>30&&roadsideSettled(roadsideFocus.get("exit-sign"))){
                capture(mc,"large-exit-sign.png");record("large-exit-sign "+screenshotLightState(mc,roadsideNear(roadsideFocus.get("exit-sign"))));
                record("native actual-world views captured after streamed geometry completed: bridge lights at night, ordinary elevated and highway curve markings/guidance, existing large FORK exit board");
                roadsideView(mc,"curve-chevron-front",-70,6,7);next();
            }else if(phase==59&&ticks>30&&screenSettled()){
                capture(mc,"freeform7-chevron-front.png");record("native front close-up of continuous arrow tip and direction-specific roadside sign");
                roadsideView(mc,"curve-chevron-back",125,12,7);next();
            }else if(phase==60&&ticks>30&&screenSettled()){
                capture(mc,"freeform7-chevron-back.png");record("native rear oblique close-up of both sign supports meeting their board");
                roadsideView(mc,"gentle-curve-guidance",-45,60,210);next();
            }else if(phase==61&&ticks>30&&roadsideSettled(roadsideFocus.get("gentle-curve-guidance"))){
                capture(mc,"gentle-curve-guidance.png");record("native long gentle R150 elevated curve has its own directional guidance boards without acute-bend pavement markings");next();
            }else if(phase==62&&EditorFeedbackClientChecks.tick(mc,editor,center)){
                next();
            }else if(phase==63&&TollParallelClientChecks.tick(mc,editor,center)){
                if(focusedFeedback("toll"))finishFeedback(mc);else next();
            }else if(phase==64&&GantryFeedbackClientChecks.tick(mc,center)){
                if(focusedFeedback("gantry"))finishFeedback(mc);else next();
            }else if(phase==65&&DiamondClientChecks.tick(mc,center)){
                if(focusedFeedback("diamond"))finishFeedback(mc);else next();
            }else if(phase==66&&EndpointClientChecks.tick(mc,center)){
                if(focusedFeedback("endpoint"))finishFeedback(mc);else next();
            }else if(phase==67&&DrawingPierClientChecks.tick(mc,center)){
                if(focusedFeedback("bridge"))finishFeedback(mc);else next();
            }else if(phase==68&&SlowInterchangeClientChecks.tick(mc,center)){
                finishFeedback(mc);
            }else if(phase==69&&Freeform10ClientChecks.tick(mc,center)){
                finishFeedback(mc);
            }
        }catch(Throwable failure){
            if(controlHeld)try{controlKey(false);}catch(Exception ignored){}
            try{cleanupRemoteLight(mc);}catch(Exception ignored){}
            try{Files.writeString(Path.of("free-ramp-client-failure.txt"),"FAIL phase="+phase+" ticks="+ticks+" "+failure+"\n"+(editor==null?"":editor.message())+roadsideState(mc)+"\n"+String.join("\n",log));
                capture(mc,"free-ramp-failure.png");}catch(Exception ignored){}
            failure.printStackTrace();phase=-1;mc.stop();
        }
    }
    private FreeRampClientSmoke(){}
}
