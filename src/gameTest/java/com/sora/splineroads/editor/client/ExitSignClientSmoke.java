package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.RoadsideClientFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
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

/** Fixed authored regression input, actual authoritative editor preview, native
 * Enter construction and streamed-world rendering. No synthesized mesh or light. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class ExitSignClientSmoke {
    private static int phase,ticks,stable;
    private static long frame=-1;
    private static EditorScreen editor;
    private static CompletableFuture<RoadsideClientFixture.ExitSite> installing;
    private static RoadsideClientFixture.ExitSite site;
    private static Gantries.Gantry preview;
    private static CompletableFuture<RoadsideClientFixture.ExitBuilt> inspecting;
    private static RoadsideClientFixture.ExitBuilt built;
    private static CompletableFuture<RoadsideClientFixture.LightProbe> light;
    private static RoadsideClientFixture.LightProbe lastLight;
    private static List<BlockPos> lightPoints=List.of();
    private static final List<String> log=new ArrayList<>();
    private static void check(boolean ok,String why){if(!ok)throw new IllegalStateException(why);}
    private static void record(String message)throws Exception{log.add(message);Files.write(Path.of("exit-sign-progress.txt"),log);}
    private static void next(){phase++;ticks=stable=0;frame=-1;}
    private static void press(String name){
        var button=editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(name))
                .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("No active control "+name+" / "+editor.message()));
        double scale=editor.height/506.0,x=(button.getX()+button.getWidth()*.5)*scale,y=(button.getY()+button.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);
    }
    private static void view(Minecraft mc,Point3 focus){
        double x=editor.width*.5,y=editor.height*.5;
        double dx=(-70-mc.getCameraEntity().getYRot())/.35,dy=(30-mc.getCameraEntity().getXRot())/.35;
        editor.mouseClicked(x,y,2);editor.mouseDragged(x+dx,y+dy,2,dx,dy);editor.mouseReleased(x+dx,y+dy,2);
        editor.mouseScrolled(x,y,Math.log(42/editor.viewingDistance())/Math.log(.86));
        editor.locateJob(focus);
    }
    private static Point3 focus(Gantries.Gantry sign){return sign.anchor().add(new Point3(0,sign.clearance()+.8,0));}
    private static void capture(Minecraft mc,String name)throws Exception{
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(name));}
    }
    private static Gantries.Gantry previewSign()throws Exception{
        var id=InterchangeSigns.freeRampSignId(site.draft().alignmentId());
        var holders=editor.lanePreviewRoads.values().stream().filter(s->s.segment().edge().gantries().stream().anyMatch(g->g.id().equals(id))).toList();
        check(holders.size()==1,"representative narrow ordinary exit has no unique existing large FORK in authoritative preview");
        var surface=holders.get(0);var edge=surface.segment().edge();var sign=edge.gantries().stream().filter(g->g.id().equals(id)).findFirst().orElseThrow();
        var parts=Gantries.frameParts(sign,surface.ribbon(),edge.profile(),false);var symbols=Gantries.symbols(sign,surface.ribbon(),edge.profile());
        check(sign.kind()==Gantries.Kind.FORK&&sign.routes().size()==1,"existing FORK style or single exit route changed");
        check(parts.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36&&p.height()>3),"preview lacks its full-size existing green board");
        check(editor.lanePreviewIndex!=null&&editor.lanePreviewIndex.fixtures(edge.id()).containsAll(parts),"authoritative preview renderer omitted large-sign frame or support");
        check(!symbols.isEmpty()&&surface.speedSymbols.containsAll(symbols),"authoritative preview renderer omitted the existing board's direction arrow");
        var roads=editor.lanePreviewRoads.values().stream().map(CityEditor.Surface::segment).toList();var gore=new RampGore.Layout(roads);
        check(roads.stream().flatMap(r->gore.parts(r.edge().id()).stream()).noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD),"preview still includes the erroneous compact nose sign");
        record("authoritative preview large_fork=1 green_board_height>3 frame_parts="+parts.size()+" direction_faces="+symbols.size()+" compact_markers=0 anchor="+sign.anchor());
        return sign;
    }
    private static int clientSky(Minecraft mc,BlockPos at){
        return mc.level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==null?-1:LightTexture.sky(LevelRenderer.getLightColor(mc.level,at));
    }
    private static boolean installedReady(Minecraft mc){
        if(CityEditor.streamPending!=0||CityEditor.pendingRegionBuilds!=0||mc.level.getLightEngine().hasLightWork())return false;
        var surface=CityEditor.surface(built.owner());if(surface==null)return false;
        var sign=surface.segment().edge().gantries().stream().filter(g->g.id().equals(built.sign().id())).findFirst().orElse(null);
        if(sign==null)return false;
        check(sign.equals(preview)&&sign.equals(built.sign()),"actual streamed-world sign does not equal its authoritative preview");
        var region=surface.region;
        if(region==null||region.mesh==null||region.work!=null||region.needsBuild()||region.lighting==null||region.lighting.dirty()
                ||region.drawPaint&&region.markings==null||region.paintLighting!=null&&region.paintLighting.dirty()||region.lastVisibleFrame<=0)return false;
        var parts=Gantries.frameParts(sign,surface.ribbon(),surface.segment().edge().profile(),false);
        check(ContinuousCollision.fixtures(mc.level,surface.segment().edge().id()).containsAll(parts),"actual streamed renderer is missing large FORK parts");
        check(surface.speedSymbols.containsAll(Gantries.symbols(sign,surface.ribbon(),surface.segment().edge().profile())),"actual streamed renderer is missing the large sign arrow");
        if(lightPoints.isEmpty()){
            var at=sign.anchor();var samples=new LinkedHashSet<BlockPos>();
            samples.add(BlockPos.containing(at.x(),at.y()+sign.clearance()+4,at.z()));
            for(var road:CityEditor.surfaces()){
                var path=road.ribbon();double meter=Gantries.project(path,at);var middle=path.station(meter).center();
                if(middle.distance(at)>30)continue;
                for(double offset:new double[]{-8,0,8}){
                    var point=path.station(Math.max(0,Math.min(path.length(),meter+offset))).center().add(new Point3(0,.6,0));
                    samples.add(BlockPos.containing(point.x(),point.y(),point.z()));
                }
            }
            lightPoints=List.copyOf(samples);check(lightPoints.size()>=4,"too few actual road-light probes around exit");
        }
        var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        if(light==null){var points=lightPoints;light=server.submit(()->RoadsideClientFixture.probeLight(server.getPlayerList().getPlayer(owner),points.get(0),points));return false;}
        if(!light.isDone())return false;
        lastLight=light.join();light=null;
        boolean equal=!lastLight.lightWork()&&lastLight.road().stream().allMatch(p->p.loaded()&&p.lightCorrect()&&clientSky(mc,p.at())==p.sky());
        if(!equal){stable=0;frame=-1;return false;}
        long now=editor.renderedScreenFrames();if(frame!=now){frame=now;stable++;}
        return stable>=8;
    }
    private static String state(Minecraft mc){
        return "phase="+phase+",ticks="+ticks+",editor="+(editor==null?"absent":editor.message())
                +",stream="+CityEditor.streamPending+",regions="+CityEditor.pendingRegionBuilds+",stable="+stable
                +",lights="+(lastLight==null?"pending":lastLight.road().stream().map(p->p.at().toShortString()+":"+p.sky()+"/"+clientSky(mc,p.at())).toList());
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.exitSignClient")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>2400)throw new IllegalStateException("native exit sign timeout "+state(mc));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                mc.options.renderDistance().set(16);
                String worldName="SR-ExitSign-"+UUID.randomUUID();
                var settings=new LevelSettings(worldName,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(worldName,settings,new WorldOptions(22L,false,false),
                        registry->registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.level!=null&&mc.player!=null&&mc.player.onGround()&&mc.screen==null&&ticks>30){
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();var origin=new Point3(mc.player.getX(),mc.player.getY(),mc.player.getZ());
                record("fixture_origin="+origin+" mainline_base="+origin.add(new Point3(0,12,0)));
                installing=server.submit(()->{
                    var level=server.overworld();level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);level.setDayTime(6000);
                    return RoadsideClientFixture.installNarrowExitMainline(server.getPlayerList().getPlayer(owner),origin);
                });next();
            }else if(phase==2&&installing.isDone()){
                site=installing.join();editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(site.focus());editor.keyPressed(GLFW.GLFW_KEY_T,0,0);next();
            }else if(phase==3&&CityEditor.surface(site.host())!=null&&ticks>15){
                press("匝道");
                // A fixed authored input isolates the missing-sign geometry. Normal
                // UI callbacks, server planning, validation and construction follow.
                editor.freeRampSession().open(site.draft());press("单车道");
                check(editor.freeRampSession().draft().equals(site.draft()),"fixed authored narrow-exit geometry changed before preview");
                record("fixture=fixed-authored representative screenshot configuration; main=o4_rail length=600 departure=100 AUXILIARY32/14 ramp=r1 waypoint=(260,12) end=(500,12) elevated clearance=5; not original user world data");next();
            }else if(phase==4&&editor.prepared()&&!editor.busy()&&editor.roadPreviewVisible()&&ticks>15){
                preview=previewSign();view(mc,focus(preview));next();
            }else if(phase==5&&ticks>30&&editor.roadPreviewVisible()){
                capture(mc,"large-exit-sign-preview.png");editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);
                record("native Enter submitted actual construction intent");next();
            }else if(phase==6&&!editor.busy()&&ticks>20){
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();var alignment=site.draft().alignmentId();
                if(inspecting==null){inspecting=server.submit(()->RoadsideClientFixture.inspectNarrowExit(server.getPlayerList().getPlayer(owner),alignment));return;}
                if(!inspecting.isDone())return;built=inspecting.join();inspecting=null;if(built==null)return;
                check(built.sign().equals(preview),"server-installed large sign differs from authoritative preview");
                record("actual-world large_fork=1 original_green_board="+built.boardParts()+" support_corners="+built.supportCorners()+" compact_markers="+built.compactMarkers()+" preview_equal=true");
                press("选择");view(mc,focus(built.sign()));next();
            }else if(phase==7&&ticks>30&&installedReady(mc)){
                capture(mc,"large-exit-sign-built.png");
                record("native streamed renderer frame+arrow complete; original_style=true compact_marker=0; light_samples="+lightPoints.size()+" native_server_client_equal=true stable_frames="+stable+" raw="+state(mc));
                editor.onClose();check(mc.getCameraEntity()==mc.player,"camera was not restored after exit-sign check");
                Files.writeString(Path.of("exit-sign-result.txt"),"PASS representative narrow ordinary exit: fixed authored input, authoritative preview, native Enter, actual world support and streamed large FORK; no compact marker\n"+String.join("\n",log)+"\n");
                phase=-1;mc.stop();
            }
        }catch(Throwable error){
            try{Files.writeString(Path.of("exit-sign-failure.txt"),"FAIL "+state(mc)+"\n"+error+"\n"+String.join("\n",log));capture(mc,"large-exit-sign-failure.png");}catch(Exception ignored){}
            error.printStackTrace();phase=-1;mc.stop();
        }
    }
    private ExitSignClientSmoke(){}
}
