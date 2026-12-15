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
public final class SignalNightSmoke {
    private static int phase,ticks;
    private static CompletableFuture<TrafficSignals.Head> scene;
    private static final Set<Integer> captured=new HashSet<>();
    private static final Map<Integer,Integer> dimOrPale=new HashMap<>();
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e)throws Exception{
        if(!Boolean.getBoolean("sr.signalNightSmoke")||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>2500)throw new AssertionError("Night signal timed out at "+phase+" "+captured);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
            mc.options.hideGui=true;mc.options.renderDistance().set(5);mc.options.fov().set(60);
            String name="SR-SignalNight-"+UUID.randomUUID();
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            phase++;ticks=0;mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(42,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            scene=server.submit(()->{
                var level=server.overworld();var p=server.getPlayerList().getPlayer(id);
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);level.setDayTime(18000);
                var hub=StationSignalTests.buildWideSignals(p,new Point3(16.5,-60,16.5));
                var store=GraphStorage.in(level);
                var head=hub.cuts().keySet().stream().map(store.graph::segment).flatMap(s->TrafficSignals.heads(s,s.ribbon()).stream())
                        .filter(h->h.kind()==TrafficSignals.HeadKind.VEHICLE).findFirst().orElseThrow();
                var o=head.origin();p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(level,o.x()+head.frontX()*5,o.y()+.72-p.getEyeHeight(),o.z()+head.frontZ()*5,
                        (float)Math.toDegrees(Math.atan2(head.frontX(),-head.frontZ())),0);
                return head;
            });phase++;ticks=0;
        }else if(phase==2&&scene.isDone()&&ticks>80){
            var h=scene.join();long t=mc.level.getGameTime();int state=h.clock().state(h.port(),t);
            if(captured.contains(state)||h.clock().state(h.port(),t-4)!=state||h.clock().state(h.port(),t+4)!=state)return;
            if(Boolean.getBoolean("sr.feedback4Shader")){
                var iris=Class.forName("net.irisshaders.iris.Iris");
                if(((Optional<?>)iris.getMethod("getCurrentPack").invoke(null)).isEmpty())throw new AssertionError("Signal shader pack inactive");
                System.out.println("NIGHT SIGNAL PACK "+iris.getMethod("getCurrentPackName").invoke(null));
            }
            try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                int w=image.getWidth(),height=image.getHeight(),pixels=0;
                for(int y=height/3;y<height*2/3;y++)for(int x=w*47/100;x<w*53/100;x++){
                    int pixel=image.getPixelRGBA(x,y),r=pixel&255,g=pixel>>8&255,b=pixel>>16&255;
                    boolean lit=switch(state){
                        case 0->r>=140&&g<r*.43&&b<r*.43;
                        case 1->g>=140&&r<g*.53&&b<g*.70;
                        default->r>=140&&g>=r*.49&&g<=r*.94&&b<r*.39;
                    };
                    if(lit)pixels++;
                }
                image.writeToFile(Path.of("signal-night-"+state+".png"));
                if(pixels<250)dimOrPale.put(state,pixels);
                System.out.println("NIGHT SIGNAL aspect "+state+" bright pixels "+pixels);
            }
            captured.add(state);if(captured.size()==3){
                if(!dimOrPale.isEmpty())throw new AssertionError("Insufficient bright, saturated lens pixels by aspect "+dimOrPale);
                phase=-1;mc.stop();
            }
        }
    }
}
