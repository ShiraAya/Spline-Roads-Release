package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class TollGuardrailSmoke {
    private static int phase,ticks,view;
    private static Point3 start;
    private static CompletableFuture<Void> setup;

    private static RoadGraph.Segment span(ServerPlayer p,RoadGraph.Node a,RoadGraph.Node b,CrossSection profile){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),
                c.out(),c.in(),profile,5,RoadGraph.Structure.ELEVATED));
    }
    private static RoadGraph.Node node(Point3 at){return new RoadGraph.Node(UUID.randomUUID(),at);}
    private static void build(ServerPlayer p){
        var level=p.serverLevel();var spawn=level.getSharedSpawnPos().offset(160,0,20);
        level.getChunkAt(spawn);
        int floor=level.getHeight(Heightmap.Types.WORLD_SURFACE,spawn.getX(),spawn.getZ());
        start=new Point3(spawn.getX()+.5,floor+8,spawn.getZ()+.5);
        p.teleportTo(level,start.x(),start.y()+4,start.z(),0,0);p.setGameMode(GameType.CREATIVE);
        level.setDayTime(5500);level.setWeatherParameters(90000,0,false,false);
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        var cfg=TollStation.Config.DEFAULT;
        var profile=cfg.section(TollStation.Zone.A);
        var a=node(start);var b=node(start.add(new Point3(144,0,0)));
        var roads=new ArrayList<RoadGraph.Segment>();
        roads.add(span(p,node(start.add(new Point3(-38,0,0))),a,profile));
        roads.addAll(TollStation.plan(span(p,a,b,profile),cfg));
        VisualFeedbackScene.build(p,GraphStorage.in(level),roads);
        p.setGameMode(GameType.SPECTATOR);
    }
    private static void camera(ServerPlayer p){
        Point3 eye=view==0?new Point3(-25,12,22):new Point3(42,2.3,14);
        Point3 look=view==0?new Point3(33,0,1):new Point3(59,1,8);
        var dir=look.sub(eye);
        float yaw=(float)Math.toDegrees(Math.atan2(-dir.x(),dir.z()));
        float pitch=(float)Math.toDegrees(Math.atan2(-dir.y(),Math.hypot(dir.x(),dir.z())));
        var at=start.add(eye);
        p.teleportTo(p.serverLevel(),at.x(),at.y()-p.getEyeHeight(),at.z(),yaw,pitch);
    }
    private static void next(int n){phase=n;ticks=0;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e)throws Exception{
        if(e.phase!=TickEvent.Phase.END||!Boolean.getBoolean("sr.tollGuardrailSmoke")||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>2400)throw new IllegalStateException("收费站护栏实拍超时 "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            mc.options.hideGui=true;mc.options.renderDistance().set(8);
            String name="SR-TollGuardrail-"+UUID.randomUUID();
            var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next(1);mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            setup=server.submit(()->{var p=server.getPlayerList().getPlayer(id);build(p);camera(p);});
            next(2);
        }else if(phase==2&&setup.isDone()){
            setup.join();next(3);
        }else if(phase==3&&ticks>105){
            var path=Path.of(view==0?"round15-toll-guardrail-overview.png":"round15-toll-guardrail-detail.png");
            try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(path);}
            System.out.println("TOLL GUARDRAIL VIEW "+path);
            if(++view==2){System.out.println("TOLL GUARDRAIL PASS");next(-1);mc.stop();}
            else{var server=mc.getSingleplayerServer();var id=mc.player.getUUID();server.execute(()->camera(server.getPlayerList().getPlayer(id)));next(3);}
        }
    }
    private TollGuardrailSmoke(){}
}