package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Destination is a new integrated server process, using the local blueprint saved in EditorClientSmoke's world. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class BlueprintClientSmoke {
    static EditorScreen editor;static int phase,wait;static String world;static List<String> source;static BlockPos target;
    static CompletableFuture<Boolean> result;
    private static boolean click(String text){
        for(var widget:editor.children())if(widget instanceof Button b&&b.active&&b.getMessage().getString().equals(text)){
            double s=editor.height/506.;editor.mouseClicked((b.getX()+b.getWidth()/2.)*s,(b.getY()+b.getHeight()/2.)*s,0);return true;
        }return false;
    }
    private static void setField(String name,String value){
        for(var widget:editor.children())if(widget instanceof EditBox box&&box.getMessage().getString().equals(name)){box.setValue(value);return;}
        throw new IllegalStateException("missing field "+name);
    }
    private static void preview(boolean choose){
        if(choose){
            if(!click("预设"))throw new IllegalStateException("preset library unavailable");
            for(int i=0;!click(source.get(0)+" v2");i++)if(i>100||!click("下一页"))throw new IllegalStateException("personal section not available");
            if(!click("+0.0 m  ·  自动"))throw new IllegalStateException("height panel unavailable");
        }
        if(!click("精确坐标"))throw new IllegalStateException("coordinate entry unavailable");
        setField("起点 X Y Z",(target.getX()+.5)+" "+target.getY()+" "+(target.getZ()+.5));
        setField("终点 X Y Z",(target.getX()+.5)+" "+target.getY()+" "+(target.getZ()+22.5));
        if(!click("预览"))throw new IllegalStateException("destination preview unavailable");
    }
    private static void next(){phase++;wait=0;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.blueprintSmoke")||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
        try{
            if(++wait>1200)throw new IllegalStateException("phase "+phase+" "+(editor==null?"":editor.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&wait>30){
                source=Files.readAllLines(Path.of("qa-blueprint-source.txt"));world="SR3-Blueprint-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);next();
                mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(44,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
                editor=new EditorScreen(mc);mc.setScreen(editor);target=mc.player.blockPosition().offset(16,8,10);
                var server=mc.getSingleplayerServer();result=server.submit(()->server.overworld().setBlockAndUpdate(target.above(),Blocks.BEDROCK.defaultBlockState()));next();
            }else if(phase==2&&result.isDone()){if(!result.join())throw new IllegalStateException("test bedrock missing");preview(true);next();}
            else if(phase==3&&editor.message().contains("基岩")){
                var server=mc.getSingleplayerServer();result=server.submit(()->{var l=server.overworld();
                    return GraphStorage.in(l).graph.edges().isEmpty()&&l.setBlockAndUpdate(target.above(),Blocks.AIR.defaultBlockState());});next();
            }else if(phase==4&&result.isDone()){if(!result.join())throw new IllegalStateException("preview modified the world");preview(false);next();}
            else if(phase==5&&click("建造")){next();}
            else if(phase==6&&!CityEditor.surfaces().isEmpty()){
                var server=mc.getSingleplayerServer();var actor=mc.player.getUUID();result=server.submit(()->{
                    var graph=GraphStorage.in(server.overworld()).graph;if(graph.edges().size()!=1)return false;
                    var edge=graph.edges().iterator().next();var profile=edge.profile();var band=profile.bands().get(0);
                    return edge.owner().equals(actor)&&edge.gantries().isEmpty()&&!edge.id().toString().equals(source.get(2))
                        &&profile.id().toString().equals(source.get(1))&&profile.version()==2&&band.width()==1.75&&band.material().equals("minecraft:bricks")
                        &&graph.node(edge.start()).position().x()==target.getX()+.5&&graph.node(edge.end()).position().z()==target.getZ()+22.5;
                });next();
            }else if(phase==7&&result.isDone()){
                if(!result.join())throw new IllegalStateException("destination section, geometry or facility count incorrect");
                Files.writeString(Path.of("blueprint-client-result.txt"),"PASS local cross-section v2 from "+source.get(0)+" in a separate server process "+world+
                    "; target bedrock rejected, fresh geometry built at chosen coordinates, custom 1.75 m brick band, zero copied gantries");phase=-1;editor.onClose();mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("blueprint-client-result.txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
}
