package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class SidewalkMaterialSmoke {
    private static int phase,ticks;
    private static CompletableFuture<Void> scene;
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.sidewalkMaterialSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>2000)throw new IllegalStateException("Sidewalk material scene timed out at "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            String name="SR-SidewalkMaterial-"+UUID.randomUUID();mc.options.hideGui=true;mc.options.fov().set(65);mc.options.renderDistance().set(6);
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            phase++;ticks=0;mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            scene=server.submit(()->{
                var level=server.overworld();var p=server.getPlayerList().getPlayer(id);
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);level.setDayTime(6000);level.setWeatherParameters(60000,0,false,false);
                var start=new Point3(32.5,-60,24.5);var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
                bands.add(0,StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,8));
                bands.add(StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,8));
                var road=FourthRoundTests.arm(new RoadGraph.Node(UUID.randomUUID(),start),0,48,id,new CrossSection("sidewalk_shader",1,bands));
                FourthRoundTests.commit(p,GraphStorage.in(level),List.of(),List.of(road));
                p.setGameMode(GameType.SPECTATOR);p.teleportTo(level,41,-52.9,48,0,90);
            });phase++;ticks=0;
        }else if(phase==2&&scene.isDone()&&ticks>160){
            scene.join();boolean shaders=Boolean.getBoolean("sr.feedback4Shader");
            if(shaders){
                var iris=Class.forName("net.irisshaders.iris.Iris");
                if(((Optional<?>)iris.getMethod("getCurrentPack").invoke(null)).isEmpty())throw new AssertionError("No active shader pack");
                System.out.println("SIDEWALK PACK "+iris.getMethod("getCurrentPackName").invoke(null));
            }
            try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                image.writeToFile(Path.of("sidewalk-material.png"));
                int[] hist=new int[256];int n=0;
                for(int y=image.getHeight()/3;y<image.getHeight()*2/3;y++)for(int x=image.getWidth()*4/10;x<image.getWidth()*6/10;x++){
                    hist[image.getPixelRGBA(x,y)>>8&255]++;n++;
                }
                int total=0,low=0,high=0;
                for(int i=0;i<256;i++){
                    if(total<n/20)low=i;if(total<n*19/20)high=i;total+=hist[i];
                }
                System.out.println("SIDEWALK CONTRAST "+low+".."+high+" ("+(high-low)+") "+(shaders?"shader pack":"vanilla"));
                if(high-low<8)throw new AssertionError("Sidewalk has lost its paving pattern");
            }
            phase=-1;mc.stop();
        }
    }
}
