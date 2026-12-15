package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class RoadFrameTiming {
    private static int phase,ticks;
    private static long previous;
    private static final List<Long> intervals=new ArrayList<>();
    private static int warmup(){return Boolean.getBoolean("sr.frameOverview")?600:120;}
    @SubscribeEvent public static void frame(RenderLevelStageEvent e){
        if(phase!=2||ticks<warmup()||e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        long now=System.nanoTime();
        if(previous!=0)intervals.add(now-previous);
        previous=now;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) throws Exception {
        if(!Boolean.getBoolean("sr.frameTest")||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();ticks++;mc.options.pauseOnLostFocus=false;
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            mc.options.enableVsync().set(false);mc.options.framerateLimit().set(260);
            String name="SR3-Frames-"+UUID.randomUUID().toString().substring(0,8);
            var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            phase=1;ticks=0;mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&ticks>70){
            var base=mc.player.position();
            boolean worldView=Boolean.getBoolean("sr.worldFrames");
            if(worldView){
                mc.setScreen(null);mc.options.hideGui=true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                var camera=new net.minecraft.world.entity.Marker(net.minecraft.world.entity.EntityType.MARKER,mc.level);
                camera.moveTo(base.x,base.y+40,base.z,0,90);camera.setOldPosAndRot();mc.setCameraEntity(camera);
            }else{var ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(new Point3(base.x,base.y+2,base.z));}
            var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("h4_yellow")).findFirst().orElseThrow();
            var center=new Point3(base.x,base.y+2,base.z);
            String stamp=System.getProperty("sr.frameStamp","");
            if(!stamp.isBlank()){
                var plan=InterchangeLayout.place(InterchangeLayout.Style.valueOf(stamp),mc.player.getUUID(),center,0,false);
                for(var road:plan.roads())install(mc,road);
            }else for(int row=-2;row<=2;row++)for(int col=-2;col<=2;col++){
                var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(col*28-13,0,row*22)));
                var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(26,0,0)));
                var line=RoadCurve.line(a.position(),b.position());
                var edge=new RoadGraph.Edge(UUID.randomUUID(),mc.player.getUUID(),a.id(),b.id(),line.out(),line.in(),section,5,RoadGraph.Structure.AUTO);
                install(mc,new RoadGraph.Segment(a,b,edge));
            }
            if(Boolean.getBoolean("sr.frameSelection")){
                if(!(mc.screen instanceof EditorScreen ui))throw new IllegalArgumentException("frameSelection requires the editor view");
                var picked=CityEditor.surfaces().stream().min(Comparator.comparingDouble(s->
                        s.ribbon().station(s.ribbon().length()*.5).center().distance(center))).orElseThrow();
                // Exercise the production selection path without changing the benchmark road geometry.
                var field=EditorScreen.class.getDeclaredField("selection");field.setAccessible(true);
                @SuppressWarnings("unchecked") var selected=(Map<UUID,Long>)field.get(ui);
                selected.put(picked.segment().edge().id(),picked.version());
                if(!ui.selected(picked.segment().edge().id()))throw new IllegalStateException("benchmark road was not selected");
            }
            phase=2;ticks=0;
        }else if(phase==2&&ticks==30&&Boolean.getBoolean("sr.frameOverview")&&mc.screen instanceof EditorScreen ui){
            ui.mouseScrolled(ui.width*.5,ui.height*.5,-30);
            var base=mc.player.position();ui.locateJob(new Point3(base.x,base.y+2,base.z));
        }else if(phase==2&&ticks>=warmup()+300&&!intervals.isEmpty()){
            Screenshot.grab(mc.gameDirectory,"sr-frame-scene.png",mc.getMainRenderTarget(),ignored->{});
            if(Boolean.getBoolean("sr.frameOverview")){
                try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                    var colors=new java.util.HashSet<Integer>();int grass=0,sky=0,samples=0;
                    for(int x=pixels.getWidth()*3/10;x<pixels.getWidth()*7/10;x+=7)
                        for(int y=pixels.getHeight()/4;y<pixels.getHeight()*3/4;y+=7){
                            int color=pixels.getPixelRGBA(x,y),g=(color>>>8)&255;
                            colors.add(color);samples++;
                            if((color&255)>140&&g>(color&255)&&((color>>>16)&255)>240)sky++;
                            if(g>(color&255)*1.2&&g>((color>>>16)&255)*1.2)grass++;
                        }
                    if(colors.size()<16||grass<8||sky>samples/20)throw new IllegalStateException("远景采样区没有可辨认的地形或道路");
                }
            }
            intervals.sort(null);
            Files.writeString(Path.of("road-frame-timing.txt"),String.format(Locale.ROOT,"frames=%d median_ms=%.3f p95_ms=%.3f mean_fps=%.1f%n",intervals.size(),intervals.get(intervals.size()/2)/1e6,intervals.get(intervals.size()*95/100)/1e6,1e9/intervals.stream().mapToLong(Long::longValue).average().orElseThrow()));
            Files.writeString(Path.of("road-frame-timing.txt"),String.format(Locale.ROOT,
                    "view=%s selection=%s stamp=%s overview=%s resolution=%dx%d%n",
                    Boolean.getBoolean("sr.worldFrames")?"world":"editor",Boolean.getBoolean("sr.frameSelection"),
                    System.getProperty("sr.frameStamp","grid25"),Boolean.getBoolean("sr.frameOverview"),
                    mc.getWindow().getWidth(),mc.getWindow().getHeight()),StandardOpenOption.APPEND);
            phase=3;mc.stop();
        }
    }
    private static void install(Minecraft mc,RoadGraph.Segment road){
        var msg=EditorNetwork.message("surface");msg.putString("Dimension",mc.level.dimension().location().toString());
        msg.put("Segment",GraphStorage.writeSegment(road));CityEditor.receive(msg);
    }

}
