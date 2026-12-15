package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.SlowInterchangeFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Native A-mode picks, complete preflight, close inspection, commit and disk round trip. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class SlowInterchangeClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks,scenario,view,plannedPieces;
    private static long frame;
    private static final long STAGE_DEADLINE_NANOS=180_000_000_000L;
    private static final boolean BUILD_DIAGNOSTIC="slowbuild".equals(System.getProperty("sr.feedbackClientStage",""));
    private static long stageStartedAt,lastStageReportAt;
    private static CompletableFuture<SlowInterchangeFixture.Site> installing;
    private static CompletableFuture<List<RoadGraph.Segment>> installed;
    private static CompletableFuture<SlowInterchangeFixture.Inspection> saved;
    private static CompletableFuture<String> installationStatus;
    private static String lastInstallationStatus="not requested";
    private static CompletableFuture<String> preflightStatus;
    private static String lastPreflightStatus="not requested";
    private static CompletableFuture<BodyState> bodyRead;
    private static BodyState beforeCloseBody;
    private static int bodyReadyTicks;
    private static boolean inputProbe,inputPending,recoveryInputPending;
    private static int heldInputSamples,recoveryInputSamples,moveTicks;
    private static Point3 controlStart;
    private static SlowInterchangeFixture.Site site;
    private static SlowInterchangeFixture.Inspection inspection;
    private static UUID approvedInspection;
    private static Point3 focus;
    private static int previewReadyFrames;
    private static long previewReadyFrame=-1;
    private static String renderWait="";
    private static Map<UUID,RoadGraph.Segment> builtRoads=Map.of();
    private static final List<String> log=new ArrayList<>();
    private static final NativeTerrainReadiness terrain=new NativeTerrainReadiness();
    private record BodyState(Point3 at,float yaw,float pitch,boolean alive,float health,boolean noGravity,boolean flying,boolean mayfly){}
    private static BodyState body(net.minecraft.world.entity.player.Player player){
        if(player==null)throw new IllegalStateException("Native slow player is absent");
        var abilities=player.getAbilities();
        return new BodyState(new Point3(player.getX(),player.getY(),player.getZ()),player.getYRot(),player.getXRot(),
                player.isAlive(),player.getHealth(),player.isNoGravity(),abilities.flying,abilities.mayfly);
    }
    private static CompletableFuture<BodyState> readBody(Minecraft mc){
        var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        return server.submit(()->body(server.getPlayerList().getPlayer(owner)));
    }
    private static boolean bodyTerrainReady(Minecraft mc){
        var box=mc.player.getBoundingBox();
        for(double x:new double[]{box.minX,box.maxX})for(double z:new double[]{box.minZ,box.maxZ})
            if(mc.level.getChunkSource().getChunkNow((int)Math.floor(x)>>4,(int)Math.floor(z)>>4)==null)return false;
        return true;
    }
    private static String bodyDiagnostic(Minecraft mc){
        return "client="+(mc.player==null?"absent":body(mc.player))+", camera="+(mc.getCameraEntity()==null?"absent":mc.getCameraEntity().getClass().getSimpleName())
                +", screen="+(mc.screen==null?"none":mc.screen.getClass().getSimpleName())+", bodyTerrain="+(mc.player!=null&&mc.level!=null&&bodyTerrainReady(mc))
                +", beforeCloseServer="+beforeCloseBody;
    }
    private static void checkBody(Minecraft mc,BodyState serverBody,String stage){
        var local=body(mc.player);
        check(local.alive()&&serverBody.alive(),stage+" player is not alive: server="+serverBody+" / "+bodyDiagnostic(mc));
        check(local.at().distance(serverBody.at())<.1,stage+" client body diverged from the authoritative server body: server="+serverBody+" / "+bodyDiagnostic(mc));
    }
    private static boolean bodyJumping(Minecraft mc)throws Exception{
        var field=net.minecraft.world.entity.LivingEntity.class.getDeclaredField("jumping");field.setAccessible(true);return field.getBoolean(mc.player);
    }
    private static void checkInputCleared(Minecraft mc,String stage)throws Exception{
        var player=mc.player;var input=player.input;
        check(player.xxa==0&&player.yya==0&&player.zza==0&&!bodyJumping(mc)&&player.autoJumpTime==0,
                stage+" retained body movement/jump state: xxa="+player.xxa+", yya="+player.yya+", zza="+player.zza+", jumping="+bodyJumping(mc)+", autoJumpTime="+player.autoJumpTime);
        check(input.leftImpulse==0&&input.forwardImpulse==0&&!input.up&&!input.down&&!input.left&&!input.right&&!input.jumping&&!input.shiftKeyDown,
                stage+" retained post-keyboard input: left="+input.leftImpulse+", forward="+input.forwardImpulse+", jump="+input.jumping+", shift="+input.shiftKeyDown);
    }
    /** Inject into the real vanilla input instance after KeyboardInput.tick;
     * the production listener runs later, and vanilla physics still runs. */
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void pendingInput(MovementInputUpdateEvent event){
        if(!inputProbe)return;
        var mc=Minecraft.getInstance();if(mc.player==null||event.getEntity()!=mc.player)return;
        boolean recovering=phase==10&&beforeCloseBody!=null&&mc.player.isNoGravity()!=beforeCloseBody.noGravity();
        boolean remote=phase>0&&phase<10&&mc.screen==editor&&heldInputSamples<20;
        if(!recovering&&!remote)return;
        var input=event.getInput();input.leftImpulse=.7f;input.forwardImpulse=.9f;
        input.up=true;input.down=false;input.left=true;input.right=false;input.jumping=true;input.shiftKeyDown=true;
        mc.player.autoJumpTime=1;inputPending=true;recoveryInputPending=recovering;
    }
    private static void releaseInputProbe(Minecraft mc){
        inputProbe=false;inputPending=false;mc.options.keyUp.setDown(false);
    }
    private static String caseName(){return Boolean.getBoolean("sr.slowControl")?"plain-right":scenario==0?"lower-slow-right":"both-slow-left";}
    private static void check(boolean value,String why){if(!value)throw new IllegalStateException("Slow interchange case="+caseName()+" phase="+phase+": "+why);}
    private static void next(){setPhase(phase+1);}
    private static void setPhase(int value){phase=value;ticks=0;frame=editor.renderedScreenFrames();stageStartedAt=System.nanoTime();lastStageReportAt=0;renderWait="Entering stage";}
    private static boolean settled(){return ticks>20&&editor.renderedScreenFrames()>frame+4;}
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static Button button(String text){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing slow interchange control "+text+" / "+editor.message()));}
    private static void press(String text){var b=button(text);double scale=editor.height/506d;double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;
        editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void camera(Point3 focus,float yaw,float pitch,double distance)throws Exception{
        SlowInterchangeClientChecks.focus=focus;previewReadyFrames=0;previewReadyFrame=-1;terrain.reset();
        for(var name:List.of("yaw","pitch")){var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);f.setFloat(editor,name.equals("yaw")?yaw:pitch);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(focus.x(),focus.y(),focus.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static void closeView()throws Exception{var v=inspection.views().get(view);camera(v.focus(),v.yaw(),v.pitch(),v.distance());}
    private static boolean terrainReady(Minecraft mc)throws Exception{
        boolean ready=terrain.ready(mc,editor,focus,SlowInterchangeClientChecks::visible);
        if(!ready)renderWait=terrain.status();return ready;
    }
    private static boolean visible(Point3 point)throws Exception{
        var xy=editor.project(point);if(xy==null||xy[0]<8||xy[0]>editor.width-8||xy[1]<8||xy[1]>editor.height-8)return false;
        var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        if(!(boolean)inView.invoke(editor,xy[0],xy[1]))return false;
        double scale=editor.height/506d,u=xy[0]/scale,v=xy[1]/scale;
        return !(u<445&&v>386)&&!(u<188&&v<240);
    }
    private static boolean previewRendered(Minecraft mc)throws Exception{
        if(!terrainReady(mc)){previewReadyFrames=0;return false;}
        if(!visible(focus)){renderWait="Focused preview target is hidden by editor controls: "+focus;previewReadyFrames=0;return false;}int shown=0;
        for(var surface:editor.interchangePreview){
            var path=surface.ribbon();boolean onscreen=false;
            for(double d=0;d<=path.length();d+=8)if(visible(path.station(d).center())){onscreen=true;break;}
            if(!onscreen)continue;shown++;
            if(surface.mesh==null||!surface.previewComplete||surface.previewLighting==null||surface.previewLighting.dirty()){
                renderWait="Waiting for visible complete preview "+surface.segment().edge().id()+" mesh="+(surface.mesh!=null)
                        +" complete="+surface.previewComplete+" lighting="+(surface.previewLighting!=null)
                        +" dirty="+(surface.previewLighting!=null&&surface.previewLighting.dirty());previewReadyFrames=0;return false;
            }
        }
        if(shown==0){renderWait="No focused preview geometry is visible";previewReadyFrames=0;return false;}
        renderWait="Complete daylight preview pieces="+shown;
        long rendered=editor.renderedScreenFrames();if(rendered!=previewReadyFrame){previewReadyFrame=rendered;previewReadyFrames++;}
        return previewReadyFrames>=4;
    }
    private static boolean worldReady(Minecraft mc)throws Exception{
        if(!terrainReady(mc))return false;
        if(!visible(focus)){renderWait="Focused constructed target is hidden by editor controls: "+focus;return false;}int shown=0;
        for(var road:builtRoads.values()){
            var path=road.ribbon();var nearest=path.station(Gantries.project(path,focus)).center();
            if(nearest.distance(focus)>85||!visible(nearest))continue;
            var surface=CityEditor.surface(road.edge().id());
            if(surface==null||!surface.segment().equals(road)){renderWait="Waiting for authoritative client segment "+road.edge().id()+" present="+(surface!=null);return false;}shown++;
            var region=surface.region;
            if(region!=null&&!editor.batchStaticRoads()&&!region.batched){
                long epoch=com.sora.splineroads.editor.ContinuousCollision.renderEpoch(mc.level);
                if(surface.mesh==null||surface.checkedEpoch!=epoch||surface.checkedSelected!=editor.selected(road.edge().id())){
                    renderWait="Waiting for individual rendered road "+road.edge().id()+" mesh="+(surface.mesh!=null)
                            +" epoch="+surface.checkedEpoch+"/"+epoch+" selected="+surface.checkedSelected+"/"+editor.selected(road.edge().id());return false;
                }
                continue;
            }
            if(region==null||region.mesh==null||region.work!=null||region.needsBuild()||region.lastVisibleFrame==0
                    ||region.drawPaint&&region.markings==null||region.lighting==null||region.lighting.dirty()
                    ||region.paintLighting!=null&&region.paintLighting.dirty()){
                renderWait="Waiting for static rendered road "+road.edge().id()+" region="+(region!=null)
                        +(region==null?"":" mesh="+(region.mesh!=null)+" work="+(region.work!=null)+" rebuild="+region.needsBuild()
                                +" batched="+region.batched+" visibleFrame="+region.lastVisibleFrame+" lighting="+(region.lighting!=null)
                                +" lightDirty="+(region.lighting!=null&&region.lighting.dirty())+" paintDirty="+(region.paintLighting!=null&&region.paintLighting.dirty()));return false;
            }
        }
        renderWait="Complete constructed daylight pieces="+shown;return shown>0;
    }
    private static void click(Point3 point)throws Exception{
        var xy=editor.project(point);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Actual road pick is obscured by a panel: "+point);
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static Set<?> selected()throws Exception{return ((Map<?,?>)field("selection")).keySet();}
    private static Point3 lowerPick(){return site.center().add(new Point3(100*Math.cos(Math.toRadians(75)),0,100*Math.sin(Math.toRadians(75))));}
    private static boolean preview()throws Exception{
        renderWait="Waiting for complete cloverleaf preflight: busy="+editor.busy()+" pieces="+editor.interchangePreview.size()
                +" requested="+field("inspectionRequested")+" clear="+field("inspectionClear");
        if(editor.busy()||editor.interchangePreview.isEmpty()||Boolean.TRUE.equals(field("inspectionRequested")))return false;
        if(editor.interchangePreview.stream().noneMatch(s->s.segment().edge().interchange()!=null&&s.segment().edge().interchange().style()==InterchangeLayout.Style.CLOVERLEAF))return false;
        check(((List<?>)field("issues")).isEmpty(),"Completed slow-route preflight reported a real conflict: "+field("reasons"));
        return Boolean.TRUE.equals(field("inspectionClear"));
    }
    private static void record(String text)throws Exception{System.out.println("[SR native slow] "+text);log.add(text);Files.write(Path.of("slow-interchange-progress.txt"),log);}
    private static String stageState(Minecraft mc)throws Exception{
        if(phase==3&&site!=null){
            if(preflightStatus!=null&&preflightStatus.isDone()){lastPreflightStatus=preflightStatus.join();preflightStatus=null;}
            if(preflightStatus==null){
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                preflightStatus=server.submit(()->SlowInterchangeFixture.preflightStatus(server.getPlayerList().getPlayer(owner)));
            }
        }
        if(phase==6&&site!=null){
            if(installationStatus!=null&&installationStatus.isDone()){lastInstallationStatus=installationStatus.join();installationStatus=null;}
            if(installationStatus==null){
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                var id=approvedInspection;
                installationStatus=server.submit(()->SlowInterchangeFixture.installationStatus(server.getPlayerList().getPlayer(owner),site,plannedPieces,id));
            }
        }
        return "case="+caseName()+" phase="+phase+" view="+view+" seconds="+String.format(Locale.ROOT,"%.3f",(System.nanoTime()-stageStartedAt)/1e9)
                +" ticks="+ticks+" frames="+(editor==null?0:editor.renderedScreenFrames()-frame)+" wait="+renderWait
                +" busy="+(editor!=null&&editor.busy())+" message="+(editor==null?"":editor.message())
                +" installingDone="+(installing!=null&&installing.isDone())+" installedReadDone="+(installed!=null&&installed.isDone())
                +" savedReadDone="+(saved!=null&&saved.isDone())
                +(phase==3?" / authoritative preflight="+lastPreflightStatus:"")
                +(phase==6?" / authoritative installation="+lastInstallationStatus:"")
                +(phase>=9?" / "+bodyDiagnostic(mc):"");
    }
    private static void capture(Minecraft mc,String name)throws Exception{
        if(!name.equals("terrain-review")){
            check(visible(focus),"Native screenshot target is hidden by editor controls: "+focus);
            check(terrainReady(mc),"Native capture attempted before actual terrain was ready: "+terrain.status());
        }
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of("freeform9-slow-"+caseName()+"-"+name+".png"));}
        record(caseName()+": native "+name+" daylight="+mc.level.getDayTime()+", focus="+focus+", screen="+Arrays.toString(editor.project(focus))+", "+renderWait+", "+terrain.status());
    }
    private static void readInstalled(Minecraft mc){var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        var id=approvedInspection;
        installed=server.submit(()->SlowInterchangeFixture.installed(server.getPlayerList().getPlayer(owner),site,plannedPieces,id));}
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        try{return tickScenario(mc,origin);}
        catch(Exception|Error failure){SlowInterchangeFixture.stopConstructionProfile();releaseInputProbe(mc);throw failure;}
    }
    private static boolean tickScenario(Minecraft mc,Point3 origin)throws Exception{
        ticks++;
        long now=System.nanoTime();if(stageStartedAt==0)stageStartedAt=now;
        if(lastStageReportAt==0||now-lastStageReportAt>=10_000_000_000L){record("Stage wait "+stageState(mc));lastStageReportAt=now;}
        if(now-stageStartedAt>STAGE_DEADLINE_NANOS)throw new IllegalStateException("Slow interchange native exceeded its 180 s wall-clock stage deadline: "+stageState(mc));
        if(mc.player==null||mc.level==null||!mc.player.isAlive())check(false,"Player died or left the world during the native editor lifecycle: "+bodyDiagnostic(mc));
        if(phase>0&&phase<10&&mc.screen!=editor)check(false,"Native editor was unexpectedly removed: "+bodyDiagnostic(mc));
        if(ticks>12000)throw new IllegalStateException("Slow interchange native timed out case="+caseName()+" phase="+phase+" / "+(editor==null?"":editor.message())+" / "+renderWait+" / "+bodyDiagnostic(mc));
        if(inputPending){
            checkInputCleared(mc,recoveryInputPending?"During real close recovery":"During remote editing");
            if(recoveryInputPending)recoveryInputSamples++;else heldInputSamples++;
            inputPending=false;
        }
        if(phase==0){
            approvedInspection=null;installationStatus=null;lastInstallationStatus="not requested";
            preflightStatus=null;lastPreflightStatus="not requested";
            if(mc.screen instanceof EditorScreen old)old.onClose();
            // Model opening the editor with movement and a jump already queued.
            // No position, gravity, flight or authoritative state is injected.
            mc.player.xxa=.7f;mc.player.yya=.6f;mc.player.zza=.9f;mc.player.setJumping(true);mc.player.autoJumpTime=1;
            heldInputSamples=0;recoveryInputSamples=0;inputPending=false;inputProbe=true;
            editor=new EditorScreen(mc);mc.setScreen(editor);checkInputCleared(mc,"Editor acquire");
            record(caseName()+": fixture-injected residual movement, jump and queued auto-jump cleared on real editor acquire");
            var center=origin.add(new Point3(5200,0,1800+scenario*2800));camera(center,0,58,220);
            press("自动立交");press("样式列表");press("苜蓿叶");
            if(!Boolean.TRUE.equals(field("adjustEndpoints")))press("自动调整端点 · 关");
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();boolean both=scenario==1;
            installing=server.submit(()->SlowInterchangeFixture.install(server.getPlayerList().getPlayer(owner),center,both,both));next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();if(CityEditor.surface(site.upper().get(site.upper().size()/2))==null){renderWait="Waiting for installed upper source road on the client";return false;}
            click(site.center().add(new Point3(40,10,3)));var ids=selected();
            check(ids.size()==1&&site.upper().stream().anyMatch(ids::contains),"Native click did not select the existing upper main road");camera(lowerPick(),0,58,190);next();
        }else if(phase==2&&settled()){
            if(CityEditor.surface(site.lower().get(site.lower().size()/2+1))==null){renderWait="Waiting for installed lower source road on the client";return false;}
            click(lowerPick());var ids=selected();
            check(ids.size()==2&&site.upper().stream().anyMatch(ids::contains)&&site.lower().stream().anyMatch(ids::contains),"Native clicks did not select the two distinct existing roads");next();
        }else if(phase==3&&settled()&&preview()){
            check(editor.templatePreviewWorker().equals("SplineRoads-template-preview"),
                    "Actual template preview occupied the shared vanilla worker pool: "+editor.templatePreviewWorker());
            record(caseName()+": actual preview worker="+editor.templatePreviewWorker());
            approvedInspection=(UUID)field("inspection");
            check(approvedInspection!=null,"Complete native preflight did not return an inspection ID");
            var roads=editor.interchangePreview.stream().map(s->s.segment()).toList();inspection=SlowInterchangeFixture.verify(roads,site);
            plannedPieces=(int)roads.stream().filter(s->s.edge().interchange()!=null).count();view=0;
            record(caseName()+": actual 75-degree A-mode picks and complete inspection passed; slow mouths="+inspection.slowMouths()+", cycle floor samples="+inspection.cycleFloorSamples()+", continuous work seams="+inspection.cycleSeams()+", separator openings="+inspection.dividerOpenings()+", walk cut samples="+inspection.walkCutSamples());
            if(BUILD_DIAGNOSTIC){
                record(caseName()+": DIAGNOSTIC ONLY: skipping pre-construction photography after the complete original preflight; all construction, saved geometry, built-view and body checks remain active");
                press("确认建造");readInstalled(mc);setPhase(6);
            }else{closeView();next();}
        }else if(phase==4&&settled()&&previewRendered(mc)){
            capture(mc,inspection.views().get(view).name());
            if(++view<inspection.views().size()){closeView();setPhase(4);}
            // Keep the focus +/-32 m terrain probes within the camera's
            // 16-chunk subscription: 390*cos(58 degrees)+32 < 16*16.
            else{camera(site.center(),0,58,390);next();}
        }else if(phase==5&&settled()&&previewRendered(mc)){
            capture(mc,"inspection-clear");press("确认建造");readInstalled(mc);next();
        }else if(phase==6&&settled()){
            if(Boolean.TRUE.equals(field("terrainDialog"))&&!editor.busy()){
                capture(mc,"terrain-review");press("确认建造");record(caseName()+": confirmed the actual terrain review for the cycle underpass excavation");
                ticks=0;frame=editor.renderedScreenFrames();return false;
            }
            if(!installed.isDone()){renderWait="Waiting for authoritative construction-group read";return false;}
            if(installed.join().isEmpty()){renderWait="Construction group not complete; expected pieces="+plannedPieces;readInstalled(mc);return false;}
            SlowInterchangeFixture.verify(installed.join(),site);
            var built=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var road:installed.join())built.put(road.edge().id(),road);builtRoads=Map.copyOf(built);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
            saved=server.submit(()->{
                try{return SlowInterchangeFixture.verifySaved(server.getPlayerList().getPlayer(owner),site);}
                catch(java.io.IOException error){throw new java.io.UncheckedIOException("Slow interchange graph-file save/read failed",error);}
            });next();
        }else if(phase==7&&settled()&&saved.isDone()){
            inspection=saved.join();view=0;closeView();
            if(Boolean.getBoolean("sr.slowControl"))record(caseName()+": real confirmation and atomic graph round trip passed with no slow bands");
            else record(caseName()+": real confirmation replaced every superseded source segment and constructed the complete group; atomic graph-file save/read preserved cycle floors, work seams, native sockets and pedestrian/gore geometry");next();
        }else if(phase==8&&settled()&&worldReady(mc)){
            capture(mc,"constructed-"+inspection.views().get(view).name());
            if(++view<inspection.views().size()){closeView();setPhase(8);return false;}
            bodyRead=readBody(mc);next();
        }else if(phase==9&&bodyRead.isDone()){
            beforeCloseBody=bodyRead.join();checkBody(mc,beforeCloseBody,"Before editor close");
            record(caseName()+": before real editor close, server="+beforeCloseBody+" / "+bodyDiagnostic(mc));
            editor.onClose();bodyReadyTicks=0;next();
        }else if(phase==10){
            // Closing the real editor restores the vanilla cache center, then
            // normal player terrain arrives asynchronously. Observe recovery;
            // do not teleport, fly, or change the body's physics for the test.
            var local=body(mc.player);
            boolean ready=mc.getCameraEntity()==mc.player&&mc.screen==null&&bodyTerrainReady(mc)
                    &&NativeTerrainReadiness.centeredAt(mc,mc.player.blockPosition())
                    &&local.noGravity()==beforeCloseBody.noGravity()&&local.flying()==beforeCloseBody.flying()&&local.mayfly()==beforeCloseBody.mayfly();
            bodyReadyTicks=ready?bodyReadyTicks+1:0;
            if(bodyReadyTicks<20)return false;
            bodyRead=readBody(mc);next();
        }else if(phase==11&&bodyRead.isDone()){
            var after=bodyRead.join();checkBody(mc,after,"After editor close and terrain restoration");
            check(after.at().distance(beforeCloseBody.at())<.1,"Real editor close moved the authoritative player body: before="+beforeCloseBody+", after="+after);
            check(after.noGravity()==beforeCloseBody.noGravity()&&after.flying()==beforeCloseBody.flying()&&after.mayfly()==beforeCloseBody.mayfly(),
                    "Editor lifecycle changed authoritative physics/abilities: before="+beforeCloseBody+", after="+after);
            check(mc.getCameraEntity()==mc.player&&bodyTerrainReady(mc),"Player camera or terrain was lost after close: "+bodyDiagnostic(mc));
            check(NativeTerrainReadiness.centeredAt(mc,mc.player.blockPosition()),"Vanilla terrain meshes did not return to the player after editor close");
            check(mc.player.isNoGravity()==after.noGravity()&&mc.player.getAbilities().flying==after.flying()&&mc.player.getAbilities().mayfly==after.mayfly(),
                    "Editor close did not restore the player's original physics/abilities: server="+after+" / "+bodyDiagnostic(mc));
            record(caseName()+": after real editor close and 20 stable player ticks, server="+after+" / "+bodyDiagnostic(mc));
            check(heldInputSamples>=20,"Native pending-input regression did not exercise the remote hold: samples="+heldInputSamples);
            record(caseName()+": fixture-injected post-keyboard movement/jump/auto-jump suppressed during actual hold; remote samples="+heldInputSamples+", observed recovery samples="+recoveryInputSamples
                    +(recoveryInputSamples==0?" (terrain restoration completed before a held post-keyboard tick was observed)":""));
            inputProbe=false;controlStart=body(mc.player).at();moveTicks=0;mc.options.keyUp.setDown(true);next();
        }else if(phase==12){
            if(++moveTicks<8)return false;
            mc.options.keyUp.setDown(false);
            check(body(mc.player).at().distance(controlStart)>.15,"Ordinary forward control remained blocked after the editor body hold was released: "+bodyDiagnostic(mc));
            bodyReadyTicks=0;next();
        }else if(phase==13){
            var motion=mc.player.getDeltaMovement();
            boolean stopped=mc.player.onGround()&&!mc.options.keyUp.isDown()&&motion.x*motion.x+motion.z*motion.z<.00001;
            bodyReadyTicks=stopped?bodyReadyTicks+1:0;if(bodyReadyTicks<10)return false;
            bodyRead=readBody(mc);next();
        }else if(phase==14&&bodyRead.isDone()){
            var after=bodyRead.join();checkBody(mc,after,"After restored forward input and key release");
            check(after.noGravity()==beforeCloseBody.noGravity()&&after.flying()==beforeCloseBody.flying()&&after.mayfly()==beforeCloseBody.mayfly(),
                    "Restored ordinary input changed player abilities: before="+beforeCloseBody+", after="+after);
            record(caseName()+": fixture forward-key pulse after release moved the actual player "+after.at().distance(controlStart)+" m; key released and body settled before the next scenario, server="+after);
            releaseInputProbe(mc);
            if(!Boolean.getBoolean("sr.slowControl")&&++scenario<2){setPhase(0);return false;}
            String result=BUILD_DIAGNOSTIC?"slow-build-diagnostic-result.txt":"slow-interchange-result.txt";
            String outcome=BUILD_DIAGNOSTIC?"DIAGNOSTIC PASS: pre-construction photography skipped; not full native acceptance":"PASS";
            Files.writeString(Path.of(result),outcome+"\n"+String.join("\n",log)+"\n");return true;
        }
        return false;
    }
    private SlowInterchangeClientChecks(){}
}
