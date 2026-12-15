package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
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

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class LayerClientSmoke {
    private static EditorScreen editor;
    private static int phase,ticks,built;
    private static boolean queued;
    private static double x,y,z;
    private static String world;
    private static net.minecraft.core.BlockPos cover;
    private static int coveredPixel;
    private static final UUID[] ids=new UUID[3];
    private static void go(int next){phase=next;ticks=0;}
    private static boolean click(String name){
        for(var child:editor.children())if(child instanceof Button button&&button.active&&button.getMessage().getString().equals(name)){
            double scale=editor.height/506.0;
            editor.mouseClicked((button.getX()+button.getWidth()*.5)*scale,(button.getY()+button.getHeight()*.5)*scale,0);return true;
        }
        return false;
    }
    private static void press(String name){if(!click(name))throw new IllegalStateException("missing "+name);}
    private static void field(String name,String value){
        for(var child:editor.children())if(child instanceof EditBox box&&box.getMessage().getString().equals(name)){box.setValue(value);return;}
        throw new IllegalStateException("missing "+name);
    }
    private static void aim(double px,double py,double pz){
        var xy=editor.project(new Point3(px,py,pz));if(xy==null)throw new IllegalStateException("point behind camera");
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static int pixel(Minecraft mc){
        var xy=editor.project(new Point3(x+9,y+10.5,z+14));
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            return image.getPixelRGBA((int)(xy[0]*image.getWidth()/editor.width),(int)(xy[1]*image.getHeight()/editor.height));
        }
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.layerSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>600)throw new IllegalStateException("phase "+phase+" road "+built+" "+(editor==null?"":editor.message()+" job="+editor.jobStatus().getString("Phase")+" "+editor.jobStatus().getString("Message")));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Layers-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                go(1);mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                x=mc.player.getBlockX()+.5;y=mc.player.getBlockY()+2;z=mc.player.getBlockZ()+.5;
                editor=new EditorScreen(mc);mc.setScreen(editor);go(2);
            }else if(phase==2){
                if(!click("精确坐标")){press("+0.0 m  ·  自动");press("精确坐标");}
                double h=y+(built==1?8:0),row=z+(built==2?14:0);
                field("起点 X Y Z",(x-12)+" "+h+" "+row);
                field("终点 X Y Z",(x+12)+" "+(built==2?y+12:h)+" "+row);
                queued=false;press("预览");go(3);
            }else if(phase==3&&editor.prepared()){press("建造");go(4);}
            else if(phase==3&&click("确认建造")){queued=true;go(4);}
            else if(phase==4&&!editor.busy()&&CityEditor.surfaces().size()==built+1
                &&(queued?editor.jobStatus().getString("Phase").equals("DONE"):editor.message().startsWith("已建成"))){
                for(var s:CityEditor.surfaces())if(!java.util.Arrays.asList(ids).contains(s.segment().edge().id()))ids[built]=s.segment().edge().id();
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);built++;
                if(built<3){go(2);return;}
                editor.locateJob(new Point3(x,y+3,z));press("框选");go(5);
            }else if(phase==5&&ticks>12){
                aim(x,y+8,z);if(!editor.selected(ids[1]))throw new IllegalStateException("upper road was not first");
                aim(x,y+8,z);if(!editor.selected(ids[0]))throw new IllegalStateException("lower road was not second");
                press("多层选择");field("最低高度",String.valueOf(y-.1));field("最高高度",String.valueOf(y+.1));
                press("锁定高度范围");press("隐藏其他层");press("半透明透视");
                if(!editor.hideLayer(ids[1])||!editor.eligible(ids[2]))throw new IllegalStateException("incorrect segment-height interval");
                aim(x,y+8,z);if(!editor.selected(ids[0]))throw new IllegalStateException("filtered click selected the elevated road");
                editor.locateJob(new Point3(x+9,y+10.5,z+14));press("框选");go(6);
            }else if(phase==6&&ticks>12){
                aim(x+9,y+10.5,z+14);
                if(!editor.selected(ids[2]))throw new IllegalStateException("high end of the eligible ramp was not pickable");
                var xy=editor.project(new Point3(x+9,y+10.5,z+14));double d=12*editor.height/506.;
                editor.mouseClicked(xy[0]-d,xy[1]-d,0);editor.mouseDragged(xy[0]+d,xy[1]+d,0,2*d,2*d);editor.mouseReleased(xy[0]+d,xy[1]+d,0);
                if(!editor.selected(ids[2])||editor.selected(ids[1]))throw new IllegalStateException("box selection ignored the height filter");
                press("多层选择");go(7);
            }else if(phase==7&&ticks>8){
                press("半透明透视");
                cover=net.minecraft.core.BlockPos.containing(x+9,y+16,z+14);
                if(!mc.getSingleplayerServer().submit(()->{
                    var level=mc.getSingleplayerServer().overworld();
                    if(!level.isEmptyBlock(cover))return false;
                    return level.setBlockAndUpdate(cover,net.minecraft.world.level.block.Blocks.WHITE_CONCRETE.defaultBlockState());
                }).join())throw new IllegalStateException("could not place the occluding block");
                go(8);
            }else if(phase==8&&ticks>16&&mc.level.getBlockState(cover).is(net.minecraft.world.level.block.Blocks.WHITE_CONCRETE)){
                aim(x+9,y+10.5,z+14);if(editor.selected(ids[2]))throw new IllegalStateException("solid terrain did not occlude ordinary picking");
                coveredPixel=pixel(mc);press("半透明透视");aim(x+9,y+10.5,z+14);
                if(!editor.selected(ids[2]))throw new IllegalStateException("x-ray did not reach the covered ramp");
                go(9);
            }else if(phase==9&&ticks>12){
                int exposed=pixel(mc);
                int redChange=(coveredPixel&255)-(exposed&255),blueChange=((coveredPixel>>16)&255)-((exposed>>16)&255);
                if(redChange-blueChange<30)throw new IllegalStateException("no cyan overlay through opaque concrete: "+Integer.toHexString(coveredPixel)+" / "+Integer.toHexString(exposed));
                Screenshot.grab(mc.gameDirectory,"sr3-layers.png",mc.getMainRenderTarget(),msg->{});
                press("解除锁层");if(!editor.eligible(ids[1]))throw new IllegalStateException("upper road stayed locked");
                mc.getSingleplayerServer().submit(()->mc.getSingleplayerServer().overworld().removeBlock(cover,false)).join();
                Files.writeString(Path.of("layer-client-result.txt"),"PASS "+world+" stacked-road depth order, candidate cycling, whole rising ramp picked above range, box selection, hide, x-ray picking and rendered pixel through solid concrete, unlock");
                phase=-1;editor.onClose();mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("layer-client-result.txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
    private LayerClientSmoke(){}
}
