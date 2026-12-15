package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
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

/** Opt-in integrated client test. Each run owns a freshly named superflat world. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class EditorClientSmoke {
    private static int phase,ticks,wait;
    private static String world;
    private static CompletableFuture<Integer> count;
    private static com.sora.splineroads.graph.RoadGraph.Segment beforeHandle;
    private static EditorScreen editor;
    private static void next(){phase++;wait=0;}
    private static boolean click(String label){
        for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.Button b&&b.active&&b.getMessage().getString().equals(label)){
            double s=editor.height/506.0;editor.mouseClicked((b.getX()+b.getWidth()/2d)*s,(b.getY()+b.getHeight()/2d)*s,0);return true;
        }return false;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.editorSmoke") || e.phase!=TickEvent.Phase.END || phase<0)return;
        var mc=Minecraft.getInstance();
        mc.options.pauseOnLostFocus=false;
        if(phase==1 && mc.level!=null && mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
        ticks++;wait++;
        try{
            if(wait>2400)throw new IllegalStateException("Timed out in phase "+phase);
            if(phase==0 && mc.screen!=null && mc.getOverlay()==null && ticks>30){
                world="SR3-QA-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();
                mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                        access->access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1 && mc.level!=null && mc.screen==null && mc.player!=null && mc.player.onGround() && wait>50){
                editor=new EditorScreen(mc);mc.setScreen(editor);next();
            }else if(phase==2 && wait>15){
                editor.mouseClicked(editor.width*.42,editor.height*.48,0);
                editor.mouseClicked(editor.width*.65,editor.height*.60,0);
                if(editor.draft==null)throw new IllegalStateException("drawing via world picking did not create a ribbon");
                var before=editor.draft;
                editor.mouseClicked(editor.width*.55,editor.height*.45,2);
                editor.mouseDragged(editor.width*.58,editor.height*.47,2,15,-6);
                editor.mouseReleased(editor.width*.58,editor.height*.47,2);
                if(before!=editor.draft)throw new IllegalStateException("rotation invalidated geometry");
                next();
            }else if(phase==3 && wait>25){
                editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
            }else if(phase==4 && wait>20){
                var server=mc.getSingleplayerServer();
                count=server.submit(()->GraphStorage.in(server.overworld()).graph.edges().size());next();
            }else if(phase==5 && count.isDone()){
                if(count.join()!=1)throw new IllegalStateException("native editor submit did not create one edge");
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                next();
            }else if(phase==6 && wait>10){
                Screenshot.grab(mc.gameDirectory,"sr3-editor-"+mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight()+".png",mc.getMainRenderTarget(),message->{});
                int bw=(editor.logicalWidth()-26)/7;double scale=editor.height/506.0;
                editor.mouseClicked((14+5*bw+8)*scale,479*scale,0);
                editor.mouseClicked(editor.width*.36,editor.height*.37,0);
                editor.mouseDragged(editor.width*.66,editor.height*.66,0,10,10);
                editor.mouseReleased(editor.width*.66,editor.height*.66,0);
                if(editor.inspected()==null)throw new IllegalStateException("graphical box selection missed committed road");
                editor.mouseClicked((14+4*bw+9)*scale,479*scale,0);
                next();
            }else if(phase==7 && wait>10){
                double scale=editor.height/506.0;
                editor.mouseClicked((editor.logicalWidth()-94)*scale,423*scale,0);next();
            }else if(phase==8 && wait>10){
                Screenshot.grab(mc.gameDirectory,"sr3-boundary-"+mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight()+".png",mc.getMainRenderTarget(),message->{});
                editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);next();
            }else if(phase==9&&wait>10){
                if(!click("›")||!click("设施")||!click("龙门架 / 指路牌"))throw new IllegalStateException("fixture panel missing");
                for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.EditBox field){
                    if(field.getMessage().getString().equals("主文字"))field.setValue("城市中心");
                    if(field.getMessage().getString().equals("副文字"))field.setValue("Central");
                }
                if(!click("预览设施"))throw new IllegalStateException("facility preview command missing");next();
            }else if(phase==10&&!editor.staged.isEmpty()&&wait>12){
                var s=editor.staged.values().iterator().next();
                if(s.segment().edge().gantries().size()!=1||!s.segment().edge().gantries().get(0).text().equals("城市中心"))throw new IllegalStateException("incorrect staged fixture");
                if(!click("确认变更"))throw new IllegalStateException("facility commit missing");next();
            }else if(phase==11&&wait>10){
                var server=mc.getSingleplayerServer();count=server.submit(()->(int)GraphStorage.in(server.overworld()).graph.edges().stream().flatMap(e1->e1.gantries().stream()).filter(g->g.text().equals("城市中心")&&g.secondary().equals("Central")).count());next();
            }else if(phase==12&&count.isDone()){
                if(count.join()!=1)throw new IllegalStateException("sign not committed by native interface");
                Screenshot.grab(mc.gameDirectory,"sr3-gantry-"+mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight()+".png",mc.getMainRenderTarget(),message->{});next();
            }else if(phase==13&&wait>8){
                if(!click("‹")||!click("选择"))throw new IllegalStateException("box tool missing");
                editor.mouseClicked(editor.width*.36,editor.height*.37,0);editor.mouseDragged(editor.width*.66,editor.height*.66,0,10,10);editor.mouseReleased(editor.width*.66,editor.height*.66,0);
                if(!click("保存所选横截面"))throw new IllegalStateException("selected road section unavailable");
                String name="QA-"+world;
                for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.EditBox box&&box.getMessage().getString().equals("预设名称"))box.setValue(name);
                if(!click("保存"))throw new IllegalStateException("section save unavailable");
                var original=CityEditor.surfaces().iterator().next().segment().edge();
                for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.EditBox box){
                    if(box.getMessage().getString().equals("组件宽度"))box.setValue("1.75");
                    if(box.getMessage().getString().equals("组件材质"))box.setValue("minecraft:bricks");
                }
                if(!click("另存为新版本")||!click("保存"))throw new IllegalStateException("versioned save unavailable");
                var versions=RoadLibrary.list("自定义").stream().filter(v->v.name().equals(name)).toList();
                if(versions.size()!=2||versions.get(0).profile().version()!=2||!versions.get(1).profile().bands().equals(original.profile().bands()))throw new IllegalStateException("wrong saved versions");
                var updated=versions.get(0).profile();var first=updated.bands().get(0);
                if(first.width()!=1.75||!first.material().equals("minecraft:bricks")||!updated.markings().equals(original.profile().markings()))throw new IllegalStateException("custom dimensions or markings lost");
                var disk=net.minecraft.nbt.NbtIo.readCompressed(net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve("splineroads-editor-profile.nbt").toFile());
                var allowed=java.util.Set.of("Name","Profile","ProfileVersion","Bands","DashedCenter","Markings");
                for(var entry:disk.getList("Versions",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                    var record=(net.minecraft.nbt.CompoundTag)entry;
                    if(record.getString("Name").equals(name)&&!allowed.containsAll(record.getAllKeys()))throw new IllegalStateException("non-section data saved to disk");
                }
                Files.write(Path.of("qa-blueprint-source.txt"),java.util.List.of(name,updated.id(),original.id().toString()));
                beforeHandle=CityEditor.surfaces().iterator().next().segment();
                if(!click("返回")||!click("节点"))throw new IllegalStateException("node editor unavailable");
                var xy=editor.project(beforeHandle.edge().out());
                if(xy==null)throw new IllegalStateException("control handle not visible");
                editor.mouseClicked(xy[0],xy[1],0);
                editor.mouseDragged(xy[0],xy[1]+editor.height*.065,0,0,editor.height*.065);
                if(editor.staged.isEmpty())throw new IllegalStateException("drag did not preview stored curve");
                editor.mouseReleased(xy[0],xy[1]+editor.height*.065,0);next();
            }else if(phase==14&&click("确认变更")){next();}
            else if(phase==15&&editor.message().contains("变更已保存")){
                var after=CityEditor.surface(beforeHandle.edge().id());
                if(after==null||after.segment().edge().out().equals(beforeHandle.edge().out())||!after.segment().start().equals(beforeHandle.start())||
                    !after.segment().end().equals(beforeHandle.end())||!after.segment().edge().gantries().equals(beforeHandle.edge().gantries()))
                    throw new IllegalStateException("handle persistence, endpoints or fixture anchors incorrect");
                editor.onClose();if(mc.getCameraEntity()!=mc.player)throw new IllegalStateException("player view was not restored");
                Files.writeString(Path.of("editor-smoke-result.txt"),"PASS native picking, rotation, build, box select, boundary panel, gantry, two local section-only blueprint versions, drag committed control handle with stable fixture anchors, camera restore\nworld="+world+"\n");
                phase=-1;mc.stop();
            }
        }catch(Exception error){
            phase=-1;
            try{Files.writeString(Path.of("editor-smoke-result.txt"),"FAIL "+error+"\nworld="+world+"\n");}catch(Exception ignored){}
            error.printStackTrace();mc.stop();
        }
    }
}
