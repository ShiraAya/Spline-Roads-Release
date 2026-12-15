package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadGraph;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Capture the same exposed diagonal roof in an existing-style world before and after the in-game edit. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class RoofSurfaceSmoke {
    private static int phase,ticks;
    private static CompletableFuture<?> work;
    private static TunnelSurfaceTests.Scene scene;
    private static void next(int value){phase=value;ticks=0;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.roofSurfaceSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>2400)throw new IllegalStateException("Roof capture timed out at "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            String name="SR-RoofSurface-"+UUID.randomUUID();mc.options.hideGui=true;mc.options.renderDistance().set(8);
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next(1);mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            work=server.submit(()->{
                var level=server.overworld();var p=server.getPlayerList().getPlayer(id);var spawn=level.getSharedSpawnPos();
                int x=spawn.getX()+192,z=spawn.getZ()+48;
                level.getChunk(x>>4,z>>4);int y=level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)+1;
                level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0,server);
                level.setDayTime(6000);level.setWeatherParameters(60000,0,false,false);
                p.setGameMode(GameType.SPECTATOR);p.teleportTo(level,x-2,y+16,z+9,-105,26);
                scene=TunnelSurfaceTests.build(p,x,y,z,RoadGraph.Structure.AUTO,true);
                TunnelSurfaceTests.check(p,scene,false);
            });next(2);
        }else if(phase==6&&work.isDone()){
            work.join();System.out.println("ROOF SURFACE PASS");next(-1);mc.stop();
        }else if((phase==2||phase==4)&&work.isDone()){
            work.join();next(phase+1);
        }else if((phase==3||phase==5)&&ticks>=90){
            var name=phase==3?"round16-roof-before.png":"round16-roof-after.png";
            try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of(name));}
            System.out.println("ROOF SURFACE "+name);
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            if(phase==5){
                work=server.submit(()->TunnelSurfaceTests.verifyModes(server.getPlayerList().getPlayer(id),
                        new net.minecraft.core.BlockPos(scene.x()+128,scene.y(),scene.z()+120)));
                next(6);return;
            }
            work=server.submit(()->{var p=server.getPlayerList().getPlayer(id);TunnelSurfaceTests.edit(p,scene);TunnelSurfaceTests.check(p,scene,true);});
            next(4);
        }
    }
    private RoofSurfaceSmoke(){}
}
