package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Records real native input, server contact and first world draw on the integrated client's monotonic clock. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class EditorTiming {
    private static final boolean ENABLED=Boolean.getBoolean("sr.editorPerf");
    private static int phase,ticks,round;
    private static String world;
    private static EditorScreen editor;
    private static long input,visibleDraft,prepared,visibleRoad;
    private static volatile long confirm,ready;
    private static final List<String> rows=new ArrayList<>(List.of("round,length_m,input_to_first_draft_ms,input_to_full_preview_ms,confirm_to_native_support_ms,confirm_to_first_road_draw_ms"));
    private static void phase(int next){phase=next;ticks=0;}
    private static void fail(Exception ex){
        phase=-1;try{Files.writeString(Path.of("editor-timing-result.txt"),"FAIL "+ex+" world="+world);}catch(Exception ignored){}
        ex.printStackTrace();Minecraft.getInstance().stop();
    }
    @SubscribeEvent public static void frame(RenderLevelStageEvent e){
        if(!ENABLED||editor==null||e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        if(phase==4){
            if(visibleDraft==0&&editor.draft!=null)visibleDraft=System.nanoTime();
            if(prepared==0&&editor.prepared())prepared=System.nanoTime();
        }
        if(phase==5&&visibleRoad==0&&!CityEditor.surfaces().isEmpty())visibleRoad=System.nanoTime();
    }
    @SubscribeEvent public static void server(TickEvent.LevelTickEvent e){
        if(!ENABLED||confirm==0||ready!=0||e.phase!=TickEvent.Phase.END||!(e.level instanceof net.minecraft.server.level.ServerLevel level)
            ||level.dimension()!=Level.OVERWORLD)return;
        var g=GraphStorage.in(level).graph;
        if(g.edges().size()!=1)return;
        var s=g.segment(g.edges().iterator().next().id());var a=s.start().position();var b=s.end().position();
        var entity=EntityType.PIG.create(level);
        try{
            for(double fraction:new double[]{.01,.25,.5,.75,.99}){
                var point=a.mix(b,fraction);entity.setPos(point.x(),point.y()+1,point.z());entity.move(MoverType.SELF,new Vec3(0,-2,0));
                if(!entity.onGround()||Math.abs(entity.getY()-point.y())>1e-4)return;
            }
            ready=System.nanoTime();
        }finally{entity.discard();}
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!ENABLED||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            if(++ticks>1800)throw new IllegalStateException("phase "+phase+" round "+round);
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Timing-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                phase(1);mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                    access->access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.level!=null&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen){mc.setScreen(null);
            }else if(phase==1&&mc.level!=null&&mc.screen==null&&mc.player!=null&&mc.player.onGround()&&ticks>60){
                editor=new EditorScreen(mc);mc.setScreen(editor);phase(2);
            }else if(phase==2&&ticks>10){
                editor.mouseScrolled(editor.width*.5,editor.height*.5,-9);phase(3);
            }else if(phase==3&&ticks>3&&!editor.busy()&&CityEditor.surfaces().isEmpty()){
                var p=mc.player.position();var along=Vec3.directionFromRotation(0,mc.player.getYRot()).scale(50);
                var a=editor.project(new Point3(p.x-along.x,p.y,p.z-along.z));var b=editor.project(new Point3(p.x+along.x,p.y,p.z+along.z));
                visibleDraft=prepared=visibleRoad=0;confirm=ready=0;
                editor.mouseClicked(a[0],a[1],0);input=System.nanoTime();editor.mouseClicked(b[0],b[1],0);
                if(editor.draft==null)throw new IllegalStateException("100 m endpoints were not picked");
                phase(4);
            }else if(phase==4&&prepared!=0&&visibleDraft!=0){
                confirm=System.nanoTime();editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);phase(5);
            }else if(phase==5&&visibleRoad!=0&&ready!=0&&!editor.busy()){
                var s=CityEditor.surfaces().iterator().next();double length=s.segment().start().position().distance(s.segment().end().position());
                if(Math.abs(100-length)>.02)throw new IllegalStateException("length="+length);
                rows.add(String.format(Locale.ROOT,"%d,%.4f,%.3f,%.3f,%.3f,%.3f",round,length,(visibleDraft-input)/1e6,(prepared-input)/1e6,(ready-confirm)/1e6,(visibleRoad-confirm)/1e6));
                Files.write(Path.of("editor-timing.csv"),rows);
                confirm=0;round++;
                if(round==25){
                    Files.writeString(Path.of("editor-timing-result.txt"),"PASS world="+world+" rounds="+round+"; first 5 warmup\n");
                    phase=-1;editor.onClose();mc.stop();return;
                }
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                var t=com.sora.splineroads.editor.EditorNetwork.message("undo");t.putLong("Request",-1);com.sora.splineroads.editor.EditorNetwork.send(t);phase(3);
            }
        }catch(Exception ex){fail(ex);}
    }
}
