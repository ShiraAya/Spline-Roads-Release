package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class JunctionFeedbackSmoke {
    private static int phase,ticks,scene,angle;
    private static CompletableFuture<UUID> setup;
    private static Point3 center;
    private static void next(int n){phase=n;ticks=0;}
    private static void camera(Minecraft mc){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();var c=center;
        if(scene==2){server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(server.overworld(),c.x()+16,c.y()+13,c.z(),90,90));next(3);return;}
        boolean overview=angle==0;
        double driverDistance=scene==0?27:34;
        server.execute(()->server.getPlayerList().getPlayer(id).teleportTo(server.overworld(),c.x()+(overview?37:driverDistance),
                c.y()+(overview?29:3),c.z()+(overview?-25:-5),overview?59:90,overview?32:-3));
        next(3);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.junctionFeedbackSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>2400)throw new IllegalStateException("Timed out taking junction picture "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            String name="SR-JunctionFeedback-"+UUID.randomUUID();
            mc.options.hideGui=true;mc.options.renderDistance().set(8);
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next(1);mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.screen==null&&(scene!=0||mc.player.onGround())){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            setup=server.submit(()->{
                var level=server.overworld();var player=server.getPlayerList().getPlayer(id);
                var spawn=level.getSharedSpawnPos();int x=spawn.getX()+170+scene*255,z=spawn.getZ()+5;
                level.getChunk(x>>4,z>>4);
                int y=level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
                center=new Point3(x+.5,y,z+.5);
                player.setGameMode(GameType.SPECTATOR);player.teleportTo(level,x,y+18,z,0,35);
                level.setDayTime(6000);level.setWeatherParameters(60000,0,false,false);
                if(scene==2){
                    var node=new com.sora.splineroads.graph.RoadGraph.Node(UUID.randomUUID(),center);
                    var bus=FourthRoundTests.arm(node,64,0,player.getUUID(),BusSignalWorldTests.profile());
                    FourthRoundTests.commit(player,GraphStorage.in(level),java.util.List.of(),java.util.List.of(bus));
                    return node.id();
                }
                var node=BusSignalWorldTests.build(player,center,scene==1);
                if(scene==1)BusSignalWorldTests.addOldOverlay(player,node);
                return node;
            });next(2);
        }else if(phase==2&&setup.isDone()){
            setup.join();camera(mc);
        }else if(phase==3&&ticks>90){
            var name=scene==2?"round16-bus-pictograms.png":"round16-"+(scene==0?"ordinary":"legacy-bus-overlay")+"-"+(angle==0?"overview":"driver")+".png";
            try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of(name));}
            System.out.println("JUNCTION FEEDBACK VIEW "+name);
            if(scene<2&&++angle<2)camera(mc);
            else if(++scene<=2){angle=0;next(1);}
            else{mc.options.hideGui=false;com.sora.splineroads.editor.client.WorkloadFeedbackSmoke.begin(mc,center);next(4);}
        }else if(phase==4&&com.sora.splineroads.editor.client.WorkloadFeedbackSmoke.step(mc)){
            System.out.println("JUNCTION AND WORKLOAD FEEDBACK PASS");phase=-1;mc.stop();
        }
    }
}
