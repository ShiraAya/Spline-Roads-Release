package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.InterchangeWorldTests;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class StreetDetailsClientSmoke {
    private static int step,ticks;
    private static String sandResult,visualResult,worldName;
    private static final com.sora.splineroads.editor.FourthRoundTests.BackgroundCheck queueCheck=new com.sora.splineroads.editor.FourthRoundTests.BackgroundCheck();
    private static CompletableFuture<Boolean> progress;
    private static CompletableFuture<Point3> highway;
    private static CompletableFuture<RoadGraph.Segment> access;
    private static java.util.concurrent.CompletableFuture<Void> oneSide;
    private static Point3 sideScene;
    private static java.util.concurrent.CompletableFuture<Void> turnScene;
    static void camera(Point3 foot,Point3 aim,boolean night){
        var mc=Minecraft.getInstance();var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        mc.options.hideGui=true;
        server.execute(()->{
            var player=server.getPlayerList().getPlayer(id);
            var level=player.serverLevel();level.setDayTime(night?18000:6000);player.setGameMode(GameType.SPECTATOR);
            double dx=aim.x()-foot.x(),dy=aim.y()-foot.y()-player.getEyeHeight(),dz=aim.z()-foot.z();
            player.teleportTo(level,foot.x(),foot.y(),foot.z(),(float)Math.toDegrees(Math.atan2(-dx,dz)),(float)-Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz))));
        });
    }
    private static void toggleShaders(Minecraft mc,boolean enabled) throws ReflectiveOperationException{
        Class.forName("net.irisshaders.iris.Iris").getMethod("toggleShaders",Minecraft.class,boolean.class).invoke(null,mc,enabled);
    }
    private static void portalCamera(RoadGraph.Segment link,boolean outward){
        var path=link.ribbon();
        double portal=link.edge().excavation().spans().stream().filter(RoadCut.Span::roof).findFirst().orElseThrow().from();
        double at=outward?Math.min(path.length()-1,portal+9):Math.max(1,portal-14);
        var flow=outward?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        double offset=LaneTapers.lanes(link.edge().profile()).stream().filter(l->l.flow()==flow).findFirst().orElseThrow().center();
        var foot=path.station(at).at(offset).add(new Point3(0,.15,0));
        var ahead=path.station(at+(outward?-13:15)).at(offset).add(new Point3(0,1.65,0));
        camera(foot,ahead,false);
    }
    private static void crossingCamera(boolean overhead){
        var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(Minecraft.getInstance().level).stream()
                .filter(h->h.node().position().distance(center)<.1).findFirst().orElseThrow();
        var road=CityEditor.surface(hosts.join().get(0)).segment();
        var arm=RoadJunctions.Arm.at(road,hub.node());
        double near=hub.cuts().get(road.edge().id())+3.5;
        var mouth=arm.ribbon().station(arm.starts()?near:arm.ribbon().length()-near);
        if(!overhead)checkMedianPaving(road,hub,mouth,arm.ribbon().station(mouth.length()+(arm.starts()?6:-6)));
        var p=mouth.center();var along=new Point3(arm.x(),0,arm.z());medianCross=p;medianDirection=along;
        if(overhead)camera(p.add(along.mul(.3)).add(new Point3(0,28,0)),p,false);
        else camera(mouth.at(14).sub(along.mul(8)).add(new Point3(0,.5,0)),p.add(along.mul(2)).add(new Point3(0,.35,0)),false);
    }
    private static void checkMedianPaving(RoadGraph.Segment road,RoadJunctions.Hub hub,RoadRibbon.Station crossing,RoadRibbon.Station bed){
        var path=com.sora.splineroads.editor.ContinuousCollision.ribbon(Minecraft.getInstance().level,road.edge().id());
        var surface=new JunctionSurface(path,road.edge().profile(),List.of(),Map.of(),List.of());
        var down=new Point3(0,-1,0);
        for(var row:List.of(crossing,bed)){
            String expected=row==crossing?"splineroads:road/asphalt":"minecraft:grass_block";
            var origin=row.center().add(new Point3(0,2,0));
            boolean found=false;
            for(var q:surface.quads)if(q.layer()==JunctionFaces.Layer.BAND&&q.material().equals(expected)){
                for(var face:List.of(new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0),new RoadEnvelope.Deck(q.a(),q.c(),q.d(),0,0)))
                    if(Math.abs(face.ray(origin,down)-2)<.001)found=true;
            }
            if(!found)throw new IllegalStateException("中央过街铺面材质或标高不符 "+expected+" "+row.center());
        }
        if(hub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.CROSSWALK)
                .map(p->p.a().mix(p.c(),.5)).noneMatch(p->p.distance(crossing.center())<1.5))
            throw new IllegalStateException("中央通道缺少连续的斑马线");
    }
    private static EditorScreen editor;
    private static Point3 center,lampCamera,lampAim,corner,medianCross,medianDirection;
    private static boolean turnDetail,accessDetail;
    private static CompletableFuture<List<UUID>> hosts;
    private static void next(){step++;ticks=0;}
    private static void press(String text){
        for(var c:editor.children())if(c instanceof Button b&&b.active&&b.getMessage().getString().startsWith(text)){
            double scale=editor.height/506.;editor.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);return;
        }
        throw new IllegalStateException("找不到 "+text+" / "+editor.message());
    }
    private static void checkJunctionReturn(){
        var widgets=editor.children().stream().filter(AbstractWidget.class::isInstance)
                .map(AbstractWidget.class::cast).filter(w->w.visible).toList();
        var back=widgets.stream().filter(w->w.getMessage().getString().equals("‹ 返回路口")).findFirst().orElseThrow();
        for(var w:widgets)if(w!=back && w.getX()<back.getX()+back.getWidth() && w.getX()+w.getWidth()>back.getX() &&
                w.getY()<back.getY()+back.getHeight() && w.getY()+w.getHeight()>back.getY())
            throw new IllegalStateException("返回路口与 "+w.getMessage().getString()+" 重叠");
        if(back.getY()+back.getHeight()>48+editor.rightPanelHeight(48))
            throw new IllegalStateException("返回路口超出面板");
    }
    private static void point(Point3 p){
        var xy=editor.project(p);if(xy==null)throw new IllegalStateException("投影失败");
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static RoadJunctions.Turn connection;
    private static void mapPoint(Point3 p){
        var hub=editor.selectedHub();double extent=12;
        for(var t:hub.options())for(var v:List.of(t.a(),t.b()))extent=Math.max(extent,Math.max(Math.abs(v.x()-center.x()),Math.abs(v.z()-center.z())));
        double w=editor.logicalWidth()-242,zoom=Math.min(w-24,342)/(2*(extent+8)),scale=editor.height/506d;
        editor.mouseClicked((10+w/2+(p.x()-center.x())*zoom)*scale,(235+(p.z()-center.z())*zoom)*scale,0);
    }
    private static void capture(String name)throws Exception{
        var mc=Minecraft.getInstance();try(var pixels=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of(name));
            if(Boolean.getBoolean("sr.feedback4Shader")&&pixels.getWidth()==1152&&pixels.getHeight()==720){
                // These regions belong to the two fixed feedback-camera views at this resolution.
                if(name.equals("feedback4-highway-fork.png")){
                    java.util.function.IntPredicate white=c->(c&255)>194&&(c>>8&255)>194&&(c>>16&255)>194&&((c&255)+(c>>8&255)+(c>>16&255))>640;
                    int isolated=countPixels(pixels,612,342,653,365,white);
                    if(isolated>2||countPixels(pixels,588,375,636,407,white)<250)
                        throw new IllegalStateException("高速导流线末端残片或相邻折线缺失 "+isolated);
                    visualResult+=", gore tip pixels "+isolated;
                }else if(name.equals("feedback9-median-crossing-overhead.png")){
                    checkCrossingPixels(pixels);
                }else if(name.endsWith("-throat.png")){
                    checkAccessPaint(pixels,name);
                }else if(name.equals("feedback9-level-corner.png")){
                    java.util.function.IntPredicate grass=c->(c>>8&255)>(c&255)*1.08&&(c>>8&255)>(c>>16&255)*1.35;
                    int left=countPixels(pixels,327,298,348,315,grass),right=countPixels(pixels,895,298,912,315,grass);
                    if(left+right>4)throw new IllegalStateException("降坡两侧仍然透草 "+left+"/"+right);
                    visualResult+=", green curb gap pixels "+left+"/"+right;
                }
            }
        }
    }
    private static int renderedPixel(com.mojang.blaze3d.platform.NativeImage pixels,Point3 p){
        var mc=Minecraft.getInstance();var camera=mc.gameRenderer.getMainCamera();var eye=camera.getPosition();
        var ray=new org.joml.Vector3f((float)(p.x()-eye.x),(float)(p.y()-eye.y),(float)(p.z()-eye.z));
        double depth=ray.dot(camera.getLookVector());
        if(depth<=0)throw new IllegalStateException("画面没有对准待检查的位置 "+p);
        double focal=pixels.getHeight()/(2*Math.tan(Math.toRadians(mc.options.fov().get())/2));
        int x=(int)(pixels.getWidth()*.5-focal*ray.dot(camera.getLeftVector())/depth);
        int y=(int)(pixels.getHeight()*.5-focal*ray.dot(camera.getUpVector())/depth);
        if(x<0||x>=pixels.getWidth()||y<0||y>=pixels.getHeight())throw new IllegalStateException("待检查位置超出画面 "+p);
        return pixels.getPixelRGBA(x,y);
    }
    private static void checkCrossingPixels(com.mojang.blaze3d.platform.NativeImage pixels){
        var side=new Point3(-medianDirection.z(),0,medianDirection.x());
        int inside=0,outside=0,marks=0,total=0;
        for(int a=-8;a<=8;a++)for(int b=-4;b<=4;b++){
            var p=medianCross.add(medianDirection.mul(a*.18)).add(side.mul(b*.25));total++;
            int c=renderedPixel(pixels,p);if(isGreen(c))inside++;
            if((c&255)>200&&(c>>8&255)>197&&(c>>16&255)>193)marks++;
            if(isGreen(renderedPixel(pixels,p.add(medianDirection.mul(6)).add(new Point3(0,.45,0)))))outside++;
        }
        if(inside>4||outside<total/4||marks<4)throw new IllegalStateException("横道中央未贯通或未对准，通道绿色/对照绿带/亮纹 "+inside+"/"+outside+"/"+marks);
        visualResult+=", median green "+inside+"/"+total+", planted control "+outside+", bright stripes "+marks;
    }
    private static boolean isGreen(int c){return (c>>8&255)>(c&255)*1.09&&(c>>8&255)>(c>>16&255)*1.35;}
    // Inspect the original transverse stripe footprint in both driving directions' shared mouth.
    private static void checkAccessPaint(com.mojang.blaze3d.platform.NativeImage pixels,String name){
        var path=access.join().ribbon();var mouth=path.station(0);
        var along=path.station(.5).center().sub(mouth.center());along=along.mul(1/Math.hypot(along.x(),along.z()));
        int largest=0;
        for(double station:new double[]{-.04,-.10,-.16}){
            int white=0;
            for(int i=0;i<100;i++){
                var p=mouth.at((i-49.5)*.10).add(along.mul(station)).add(new Point3(0,.012,0));
                int c=renderedPixel(pixels,p);
                if((c&255)>201&&(c>>8&255)>199&&(c>>16&255)>195)white++;
            }
            largest=Math.max(largest,white);
        }
        if(largest>30)throw new IllegalStateException(name+" 出入点仍有横线 "+largest+"/100");
        visualResult+=", "+name+" transverse white "+largest+"/100";
    }
    private static int countPixels(com.mojang.blaze3d.platform.NativeImage px,int x0,int y0,int x1,int y1,java.util.function.IntPredicate matches){
        int count=0;
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++)if(matches.test(px.getPixelRGBA(x,y)))count++;
        return count;
    }
    private static void captureName(String filename)throws Exception{
        var mc=Minecraft.getInstance();int tested=0,dark=0;
        try(var px=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            px.writeToFile(Path.of(filename));int w=px.getWidth(),h=px.getHeight();
            for(int x=w*39/100;x<w*61/100;x++){
                if(x>w*43/100&&x<w*57/100)continue;
                int reference=(px.getPixelRGBA(x,h*47/100)>>>16)&255;
                for(int y=h*41/100;y<h*47/100;y++){
                    int c=px.getPixelRGBA(x,y),r=c&255,g=c>>8&255,b=c>>16&255;if(b<=r*1.8||b<=g*1.3)continue;
                    for(int j=1;j<=Math.max(4,h/120);j++){tested++;if(((px.getPixelRGBA(x,y+j)>>>16)&255)<reference*.82)dark++;}
                    break;
                }
            }
        }
        if(tested<200||dark>tested*.015)throw new IllegalStateException("路名牌顶边异常暗点 "+dark+"/"+tested+" "+filename);
        visualResult+=", "+filename+" edge "+dark+"/"+tested;
    }
    private static String checkSand()throws Exception{
        var mc=Minecraft.getInstance();int asphalt=0,leaks=0,sand=0;
        try(var pixels=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            pixels.writeToFile(Path.of("street-road-distance.png"));
            for(int dx=-68;dx<=68;dx+=2)for(int dz=-26;dz<=26;dz++){
                boolean control=Math.abs(dz)>=24;
                if(!control&&(Math.abs(dz)<2||Math.abs(dz)>12))continue;
                var xy=editor.project(center.add(new Point3(dx,0,110+dz)));if(xy==null)continue;
                int x=(int)(xy[0]*pixels.getWidth()/editor.width),y=(int)(xy[1]*pixels.getHeight()/editor.height);
                if(x<pixels.getWidth()*.23||x>pixels.getWidth()*.72||y<pixels.getHeight()*.17||y>pixels.getHeight()*.67)continue;
                int c=pixels.getPixelRGBA(x,y),r=c&255,g=(c>>>8)&255,b=(c>>>16)&255;
                boolean warm=r>115&&r>=g*.98&&r<g*1.22&&g>b*1.12;
                if(control){if(warm)sand++;}else{asphalt++;if(warm)leaks++;}
            }
        }
        if(asphalt<100||sand<20||leaks>asphalt*.03)throw new IllegalStateException("远景沙地采样 road="+asphalt+" sand="+sand+" leaks="+leaks);
        return "road="+asphalt+", sand controls="+sand+", sand on road="+leaks;
    }
    @SubscribeEvent public static void run(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.streetDetailsSmoke")||e.phase!=TickEvent.Phase.END||step<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(mc.getWindow().getWidth()<640||mc.getWindow().getHeight()<400){
                long window=mc.getWindow().getWindow();GLFW.glfwRestoreWindow(window);GLFW.glfwSetWindowSize(window,1152,720);
                if(step==90){VisualFeedbackClient.run(mc,center,worldName);return;}
            if(ticks>1400)throw new IllegalStateException("测试窗口无法恢复到截图尺寸");return;
            }
            if(step==90){VisualFeedbackClient.run(mc,center,worldName);return;}
            if(step==73){StreetFurnitureSmoke.tick(mc,editor,center);return;}
            if(step==91){TemplatePlacementSmoke.tick(mc,center);return;}
            if(ticks>1400)throw new IllegalStateException("阶段 "+step+" "+(editor==null?"":editor.message()));
            if(step==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                worldName="SR-StreetDetails-"+UUID.randomUUID();
                Files.writeString(Path.of("street-details-smoke.txt"),"RUNNING "+worldName);
                var settings=new LevelSettings(worldName,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(worldName,settings,new WorldOptions(22,false,false),r->{
                    var dimensions=r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions();
                    var base=((FlatLevelSource)dimensions.overworld()).settings();
                    var layers=List.of(new FlatLayerInfo(1,Blocks.BEDROCK),new FlatLayerInfo(28,Blocks.STONE),
                        new FlatLayerInfo(3,Blocks.DIRT),new FlatLayerInfo(1,Blocks.GRASS_BLOCK));
                    var deep=base.withBiomeAndLayers(layers,Optional.empty(),base.getBiome());
                    return dimensions.replaceOverworldGenerator(r,new FlatLevelSource(deep));
                });
            }else if(step==1&&mc.player!=null&&mc.player.onGround()){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                center=new Point3(mc.player.getBlockX()+.5,mc.player.getBlockY(),mc.player.getBlockZ()+.5);
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                if(Boolean.getBoolean("sr.templatePlacementSmoke")){step=91;ticks=0;return;}
                if(Boolean.getBoolean("sr.visualFeedback")){step=90;ticks=0;return;}
                if(Boolean.getBoolean("sr.accessOnly")){
                    visualResult=Boolean.getBoolean("sr.crossingSmoke")?"PASS median crossing":
                            Boolean.getBoolean("sr.oneSideSmoke")?"PASS single-sided junction":"PASS access markings and tunnel views";
                    if(Boolean.getBoolean("sr.crossingSmoke")){
                        hosts=server.submit(()->InterchangeWorldTests.streetDetailScene(server.getPlayerList().getPlayer(owner),center));step=40;
                    }else if(Boolean.getBoolean("sr.oneSideSmoke")){
                        sideScene=center.add(new Point3(0,0,-150));
                        System.out.println("SR field origin "+center);
                        oneSide=server.submit(()->{
                            var player=server.getPlayerList().getPlayer(owner);
                            InterchangeWorldTests.streetDetailScene(player,center);
                            InterchangeWorldTests.fourthTurnScene(player,center.add(new Point3(220,0,12)));
                            com.sora.splineroads.editor.FourthRoundTests.highwayFork(player,center.add(new Point3(0,0,230)));
                            com.sora.splineroads.editor.FourthRoundTests.oneSideScene(player,sideScene);
                        });step=43;
                    }else step=22;
                    ticks=0;return;
                }
                hosts=server.submit(()->InterchangeWorldTests.streetDetailScene(server.getPlayerList().getPlayer(owner),center));
                editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(center);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
                editor.mouseScrolled(editor.width*.5,editor.height*.5,-4);next();
            }else if(step==43&&oneSide.isDone()){
                oneSide.join();camera(center.add(new Point3(-26,39,42)),center,false);next();
            }else if(step==44&&ticks>65){
                capture("feedback9-crossing-junction.png");
                camera(sideScene.add(new Point3(4,54,22)),sideScene.add(new Point3(0,0,6)),false);next();
            }else if(step==45&&ticks>65){
                var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream()
                        .filter(h->h.node().position().distance(sideScene)<.1).findFirst().orElseThrow();
                if(!hub.node().oneSide())throw new IllegalStateException("客户端显示的路口未启用单边模式");
                capture("feedback9-one-side.png");
                camera(sideScene.add(new Point3(-15,3,11)),sideScene.add(new Point3(1,0,0)),false);next();
            }else if(step==46&&ticks>60){
                capture("feedback9-one-side-median.png");
                var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream()
                        .filter(h->h.node().position().distance(sideScene)<.1).findFirst().orElseThrow();
                var patches=hub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.ARROW&&p.a().z()>sideScene.z()+8&&Math.abs(p.a().x()-sideScene.x())<9)
                        .map(p->p.a().mix(p.c(),.5)).toList();
                if(patches.isEmpty())throw new IllegalStateException("单边路口支路缺少转弯箭头");
                var aim=patches.stream().reduce(new Point3(0,0,0),Point3::add).mul(1d/patches.size());
                camera(aim.add(new Point3(-.8,3.5,4.8)),aim,false);step=60;ticks=0;
            }else if(step==60&&ticks>60){
                capture("feedback10-one-side-turn-seams.png");visualResult+=", single-sided T and turn arrow seams rendered";
                if(Boolean.getBoolean("sr.shaderSwitchQA")){
                    camera(sideScene.add(new Point3(-22,17,23)),sideScene,false);step=61;
                }else step=32;
                ticks=0;
            }else if(step==61&&ticks>70){
                capture("shader-active.png");toggleShaders(mc,false);next();
            }else if(step==62&&ticks>70){
                if(RoadMesh.shaderPackActive())throw new IllegalStateException("Shader still active after toggle");
                capture("shader-disabled.png");toggleShaders(mc,true);next();
            }else if(step==63&&ticks>70){
                if(!RoadMesh.shaderPackActive())throw new IllegalStateException("Shader failed to reactivate");
                capture("shader-reactivated.png");visualResult+=", shader disabled and reactivated";step=32;ticks=0;
            }else if(step==40&&hosts.isDone()&&CityEditor.surface(hosts.join().get(0))!=null){
                crossingCamera(false);next();
            }else if(step==41&&ticks>60){
                capture("feedback9-median-crossing.png");crossingCamera(true);next();
            }else if(step==42&&ticks>60){
                capture("feedback9-median-crossing-overhead.png");step=32;ticks=0;
            }else if(step==2&&hosts.isDone()&&hosts.join().stream().allMatch(id->CityEditor.surface(id)!=null)&&ticks>15){
                if(Boolean.getBoolean("sr.furnitureSmoke")){step=73;ticks=0;return;}
                press("路口");point(center);press("独立近侧转弯");checkJunctionReturn();press("‹ 返回路口");press("路口信号");checkJunctionReturn();
                press("预览信号设置");step=72;ticks=0;
            }else if(step==72&&!editor.busy()&&ticks>8){
                checkJunctionReturn();capture("round17-junction-preview.png");press("+0.0 m");checkJunctionReturn();
                press("‹ 返回路口");press("路口信号");
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);press("环岛");checkJunctionReturn();press("‹ 返回路口");press("逐车道连接图");checkJunctionReturn();step=3;ticks=0;
            }else if(step==3&&!editor.busy()&&ticks>25&&ticks%8==0){
                var hub=editor.selectedHub();
                connection=hub.options().stream().filter(t->!t.enabled()&&t.movement().equals("右转")).findFirst().orElseThrow();
                mapPoint(connection.a());mapPoint(connection.b());
                if(editor.children().stream().noneMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().startsWith("预览变更")))return;
                press("预览变更");next();
            }else if(step==4&&!editor.busy()&&ticks>10){
                capture("street-lane-map.png");press("确认保存");next();
            }else if(step==5&&!editor.busy()&&ticks>15){
                var hub=editor.selectedHub();
                if(hub==null||hub.turns().stream().noneMatch(t->t.key().equals(connection.key())))throw new IllegalStateException("保存后的逐车道连接未生效");
                if(Boolean.getBoolean("sr.crossingSmoke")){
                    mc.setScreen(null);
                    visualResult="PASS lane map preview and saved edit";
                    crossingCamera(false);
                    step=41;ticks=0;return;
                }
                var road=CityEditor.surface(hosts.join().get(5));editor.locateJob(road.segment().curve().at(.5));press("选择");next();
            }else if(step==6&&ticks>15){
                var road=CityEditor.surface(hosts.join().get(5));point(road.segment().curve().at(.5));
                if(hosts.join().subList(4,hosts.join().size()).stream().anyMatch(id->!editor.selected(id)))throw new IllegalStateException("施工段选择 "+editor.message()+" / "+hosts.join().stream().map(editor::selected).toList());
                if(editor.selected(hosts.join().get(0)))throw new IllegalStateException("整路选择串到相邻路口");
                var focus=center.add(new Point3(0,0,110));
                editor.locateJob(focus);editor.mouseScrolled(editor.width*.5,editor.height*.5,-9);editor.locateJob(focus);press("选择");next();
            }else if(step==7&&ticks>25){
                point(center.add(new Point3(0,0,85)));
                if(hosts.join().stream().anyMatch(editor::selected))throw new IllegalStateException("远景拍摄前未清空选择");
                press("绘制");next();
            }else if(step==8&&ticks>50){
                sandResult=checkSand();
                editor.locateJob(center.add(new Point3(1024,0,0)));next();
            }else if(step==9&&ticks>25){
                var pos=mc.getCameraEntity().chunkPosition();
                if(!mc.level.hasChunk(pos.x,pos.z)||!mc.level.hasChunk(pos.x+2,pos.z))return;
                if(mc.player.position().distanceTo(mc.getCameraEntity().position())<800)throw new IllegalStateException("玩家本体随镜头移动");
                capture("camera-remote-terrain.png");mc.setScreen(null);next();
            }else if(step==10&&ticks>20){
                var pos=mc.player.chunkPosition();if(!mc.level.hasChunk(pos.x,pos.z)||!mc.level.hasChunk(pos.x-2,pos.z))return;
                if(Boolean.getBoolean("sr.feedback4Shader")){
                    camera(center.add(new Point3(15,32,-33)),center,false);next();
                }else{Files.writeString(Path.of("street-details-smoke.txt"),"PASS junction edit, saved lane rule, remote terrain, "+sandResult);step=-1;mc.stop();}
            }else if(step==11&&ticks>45){
                capture("feedback4-junction-day.png");
                var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream().filter(v->v.node().position().distance(center)<1).findFirst().orElseThrow();
                var sign=hub.labels().stream().filter(v->v.text().equals("南大街")&&v.height()<.3).findFirst().orElseThrow();
                var front=new Point3(-Math.sin(sign.yaw()),0,Math.cos(sign.yaw()));
                var look=sign.center().add(new Point3(0,-.3,0));
                camera(look.add(front.mul(12)).add(new Point3(0,-2.7,0)),look,false);next();
            }else if(step==12&&ticks>45){
                capture("feedback4-road-sign.png");
                var lamp=hosts.join().stream().map(CityEditor::surface).filter(Objects::nonNull).flatMap(s->s.segment().edge().streetLights().stream()).findFirst().orElseThrow();
                var lens=lamp.parts().stream().filter(p->p.surface()==RoadFixtures.Surface.LAMP).findFirst().orElseThrow();
                var aim=lens.a().mix(lens.b(),.5);
                lampCamera=aim.add(new Point3(.15,-3.5,.15));lampAim=aim;
                var pos=center.add(new Point3(220,0,12));var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                turnScene=server.submit(()->InterchangeWorldTests.fourthTurnScene(server.getPlayerList().getPlayer(id),pos));
                camera(pos.add(new Point3(8,75,21)),pos.add(new Point3(8,0,11.6)),false);next();
            }else if(step==13&&ticks>65&&turnScene.isDone()){
                turnScene.join();var pos=center.add(new Point3(220,0,12));
                if(!turnDetail){
                    capture("feedback4-slip-day.png");
                    var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream().filter(h->h.node().position().distance(pos)<.05).findFirst().orElseThrow();
                    var options=hub.options().stream().filter(t->t.a().x()<pos.x()-8).toList();
                    var inner=options.stream().min(Comparator.comparingDouble(t->Math.abs(t.a().z()-pos.z()))).orElseThrow().key();
                    var enabled=hub.turns().stream().filter(t->inner.from().equals(t.key().from())&&inner.lane().equals(t.key().lane())).toList();
                    if(enabled.isEmpty()||enabled.stream().anyMatch(t->!t.movement().equals("掉头")))throw new IllegalStateException("西进口内侧车道未专用掉头");
                    camera(pos.add(new Point3(-35,17,15)),pos.add(new Point3(-29,0,4)),false);turnDetail=true;ticks=0;
                }else{capture("feedback9-turn-arrow.png");camera(lampCamera,lampAim,true);next();}
            }else if(step==14&&ticks>70){
                var mcWin=mc.getMainRenderTarget();
                try(var pixels=net.minecraft.client.Screenshot.takeScreenshot(mcWin)){
                    pixels.writeToFile(Path.of("feedback4-lamp-night.png"));int value=0;
                    for(int x=-5;x<=5;x++)for(int y=-5;y<=5;y++){
                        int rgb=pixels.getPixelRGBA(pixels.getWidth()/2+x,pixels.getHeight()/2+y);
                        value+=(rgb&255)+((rgb>>8)&255)+((rgb>>16)&255);
                    }
                    value/=363;if(value<125)throw new IllegalStateException("夜间灯面平均亮度 "+value);
                    visualResult="PASS junction editing, remote terrain, "+sandResult+", midnight lamp luminance "+value;
                }
                var id=mc.player.getUUID();var server=mc.getSingleplayerServer();
                highway=server.submit(()->com.sora.splineroads.editor.FourthRoundTests.highwayFork(server.getPlayerList().getPlayer(id),center.add(new Point3(0,0,230))));
                next();
            }else if(step==15&&highway.isDone()){
                var aim=highway.join();camera(aim.add(new Point3(-12,9,4)),aim,false);next();
            }else if(step==16&&ticks>60){
                capture("feedback4-highway-fork.png");
                camera(center.add(new Point3(8,6,16)),center,false);next();
            }else if((step==17||step==18)&&ticks>55){
                if(step==18)captureName("feedback9-name-front.png");
                var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream().filter(v->v.node().position().distance(center)<1).findFirst().orElseThrow();
                var labels=hub.labels().stream().filter(v->v.text().equals("南大街")&&v.height()>.3).sorted(Comparator.comparingDouble(Gantries.Inscription::yaw)).toList();
                if(labels.size()!=2)throw new IllegalStateException("路名牌双面缺失 "+labels.size());
                var name=labels.get(step-17);var aim=name.center().add(new Point3(0,-.12,0));var normal=new Point3(-Math.sin(name.yaw()),0,Math.cos(name.yaw()));
                camera(aim.add(normal.mul(3.6)).add(new Point3(0,-1.5,0)),aim,false);next();
            }else if(step==19&&ticks>50){
                captureName("feedback9-name-back.png");
                var hub=com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream().filter(v->v.node().position().distance(center)<1).findFirst().orElseThrow();
                var patch=hub.paint().stream().filter(v->v.kind()==JunctionMarkings.Kind.WALK&&v.a().x()>center.x()&&v.a().z()>center.z()).findFirst().orElseThrow();
                corner=patch.a().mix(patch.c(),.5);camera(corner.add(new Point3(-5,.6,-5)),corner,false);next();
            }else if(step==20&&ticks>50){capture("feedback9-level-corner.png");camera(corner.add(new Point3(-7,1.8,3)),corner,false);next();
            }else if(step==21&&ticks>50){capture("feedback9-level-corner-side.png");next();
            }else if((step==22||step==25)&&ticks>5){
                var type=step==22?RoadGraph.Structure.ELEVATED:RoadGraph.Structure.TUNNEL;
                var at=center.add(new Point3(-300,0,step==22?180:270));var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
                access=server.submit(()->com.sora.splineroads.editor.FourthRoundTests.ordinaryMedianScene(server.getPlayerList().getPlayer(owner),at,type,true));
                next();
            }else if((step==23||step==26)&&access.isDone()){
                var link=access.join();var aim=link.ribbon().station(link.ribbon().length()*.4).center();
                camera(aim.add(new Point3(-35,39,67)),aim,false);next();
            }else if((step==24||step==27)&&ticks>70&&CityEditor.surface(access.join().edge().id())!=null){
                var path=access.join().ribbon();
                if(!accessDetail){
                    capture(step==24?"feedback9-elevated-access.png":"feedback9-tunnel-access.png");
                    var at=path.station(0);var ahead=path.station(2).center().sub(at.center());
                    var toward=ahead.mul(1/Math.hypot(ahead.x(),ahead.z()));
                    camera(at.at(-8).sub(toward.mul(12)).add(new Point3(0,10,0)),at.center().add(toward.mul(3)),false);
                    accessDetail=true;ticks=0;
                }else{
                    capture(step==24?"feedback9-elevated-throat.png":"feedback9-tunnel-throat.png");accessDetail=false;
                    var mouth=path.station(0).center();
                    if(step==24){
                        camera(mouth.add(new Point3(4,13,29)),mouth.add(new Point3(34,0,0)),false);
                        step=47;
                    }else{
                        camera(mouth.add(new Point3(18,13,13)),mouth.add(new Point3(49,0,0)),false);
                        step=48;
                    }
                    ticks=0;
                }
            }else if(step==47&&ticks>60){
                capture("feedback10-under-bridge-planting.png");
                var link=access.join();var path=link.ribbon();var origin=link.start().position();
                double lastGreen=link.edge().form().faces().stream().filter(f->f.layer()==RoadForm.Layer.LEAVES)
                    .mapToDouble(f->Gantries.project(path,origin.add(f.a()))).max().orElseThrow();
                var ahead=path.station(Math.min(path.length(),lastGreen+5));
                var behind=path.station(Math.max(0,lastGreen-16));
                camera(behind.at(8).add(new Point3(0,10,0)),ahead.center(),false);
                step=49;ticks=0;
            }else if(step==49&&ticks>60){
                capture("feedback10-elevated-median-transition.png");step=25;ticks=0;
            }else if(step==48&&ticks>60){
                capture("feedback10-portal-rails.png");portalCamera(access.join(),false);step=28;ticks=0;
            }else if(step==28&&ticks>60){capture("feedback9-tunnel-mouth.png");portalCamera(access.join(),true);next();
            }else if(step==29&&ticks>60){
                capture("feedback9-tunnel-from-inside.png");
                var link=access.join();var path=link.ribbon();
                var portal=link.edge().excavation().spans().stream().filter(RoadCut.Span::roof).findFirst().orElseThrow().from();
                var lane=LaneTapers.lanes(link.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
                camera(path.station(portal+20).at(lane.center()).add(new Point3(0,.15,0)),path.station(portal+36).at(lane.center()).add(new Point3(0,1.65,0)),false);
                next();
            }else if(step==30&&ticks>60){
                capture("feedback9-tunnel-inbound.png");var path=access.join().ribbon();
                camera(path.station(4).center().add(new Point3(0,.35,0)),path.station(35).center().add(new Point3(0,1.5,0)),false);next();
            }else if(step==31&&ticks>60){capture("feedback9-tunnel-approach.png");next();
            }else if(step==32&&ticks%5==0&&(progress==null||progress.isDone())){
                if(Boolean.getBoolean("sr.accessOnly")||Boolean.getBoolean("sr.crossingSmoke")||progress!=null&&progress.join()){
                    Files.writeString(Path.of("street-details-smoke.txt"),visualResult+(progress==null?"":", background draft and accepted inspection both finished")+", world "+worldName);
                    step=-1;mc.stop();return;
                }
                var id=mc.player.getUUID();var server=mc.getSingleplayerServer();
                progress=server.submit(()->queueCheck.poll(server.getPlayerList().getPlayer(id),center.add(new Point3(0,0,-165))));
            }
        }catch(Exception ex){
            step=-1;try{Files.writeString(Path.of("street-details-smoke.txt"),"FAIL "+ex);}catch(Exception ignored){}mc.stop();
        }
    }
}
