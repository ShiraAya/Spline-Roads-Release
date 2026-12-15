package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class AreaPlantingSmoke {
    private static int phase,ticks;
    private static EditorScreen ui;
    private static void next(){phase++;ticks=0;}
    private static Button button(String label,boolean toolbar){
        return ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(b->b.getMessage().getString().equals(label)&&(b.getY()>459)==toolbar).findFirst()
            .orElseThrow(()->new IllegalStateException("Missing "+label));
    }
    private static void press(String label,boolean toolbar){
        var b=button(label,toolbar);
        if(!b.active)throw new IllegalStateException("Inactive "+label+" / "+ui.message());
        var scale=ui.height/506d;ui.mouseClicked((b.getX()+b.getWidth()/2d)*scale,(b.getY()+b.getHeight()/2d)*scale,0);
    }
    private static void shot(String file){
        var mc=Minecraft.getInstance();Screenshot.grab(mc.gameDirectory,"area-planting-"+file+".png",mc.getMainRenderTarget(),m->{});
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.plantingSmoke")||e.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>900)throw new IllegalStateException("Planting smoke timeout "+phase+" "+(ui==null?"":ui.message()));
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
            mc.options.guiScale().set(1);mc.resizeDisplay();String name="SR-Planting-"+UUID.randomUUID();
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(42,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
        }
        if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(new Point3(mc.player.getX(),mc.player.getY(),mc.player.getZ()));
            ui.keyPressed(GLFW.GLFW_KEY_T,0,0);press("›",true);
            if(button("植树",true).getX()<=button("标线",true).getX()||button("植树",true).getX()>=button("施工任务",true).getX())throw new IllegalStateException("Tree toolbar order");
            press("植树",true);next();
        }else if(phase==2&&ticks>10){
            if(button("植树",false).active)throw new IllegalStateException("Accepted empty polygon");
            double scale=ui.height/506d;
            for(int[] pt:new int[][]{{68,120},{343,110},{365,265},{210,260},{200,365},{64,356}})ui.mouseClicked(pt[0]*scale,pt[1]*scale,0);
            ui.mouseClicked(64*scale,356*scale,1);ui.mouseClicked(64*scale,356*scale,0);
            press("白桦",false);
            var density=ui.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                .map(net.minecraft.client.gui.components.EditBox.class::cast).filter(b->b.getMessage().getString().equals("每 100 平方米目标株数")).findFirst().orElseThrow();
            density.setValue("0");if(button("植树",false).active)throw new AssertionError("Accepted zero density");
            density.setValue("100.1");if(button("植树",false).active)throw new AssertionError("Accepted excessive density");
            density.setValue("2.75");if(!button("植树",false).active)throw new AssertionError("Rejected fractional density");
            next();
        }else if(phase==3&&ticks>6){
            shot("selected");press("植树",false);next();
        }else if(phase==4&&!ui.busy()&&ticks>10){
            if(!ui.message().startsWith("已种植")||button("植树",false).active)throw new IllegalStateException("Plant command failed: "+ui.message());
            shot("forest");press("撤销",true);next();
        }else if(phase==5&&!ui.busy()&&ticks>5){
            if(!ui.message().equals("已撤销植树"))throw new IllegalStateException("Undo: "+ui.message());
            press("重做",true);next();
        }else if(phase==6&&!ui.busy()&&ticks>5){
            if(!ui.message().equals("已重做植树"))throw new IllegalStateException("Redo: "+ui.message());
            System.out.println("AREA PLANTING PASS: toolbar, six polygon vertices, right click, species, custom density 2.75, invalid densities, planting, undo, redo");
            phase=-1;ui.onClose();mc.stop();
        }
    }
}
