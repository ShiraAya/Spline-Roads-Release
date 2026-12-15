package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Exercises the normal keyboard, client movement and integrated server movement packets. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class SlopeClientSmoke {
    private static int phase,ticks,samples;private static double sx,sy,sz,previousZ,jumpY;
    private static String world;private static CompletableFuture<?> pending;
    private static void next(){phase++;ticks=0;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.slopeSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            if(++ticks>1200)throw new IllegalStateException("timeout at "+phase+" z="+(mc.player==null?0:mc.player.getZ()-sz)+" samples="+samples);
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Movement-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);next();
                mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                    access->access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.level!=null&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen){mc.setScreen(null);
            }else if(phase==1&&mc.level!=null&&mc.screen==null&&mc.player!=null&&mc.player.onGround()&&ticks>60){
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();var spawn=mc.player.blockPosition();sx=spawn.getX()+.5;sy=spawn.getY()+10;sz=spawn.getZ()+.5;
                pending=server.submit(()->{
                    var level=server.overworld();var p=server.getPlayerList().getPlayer(id);
                    var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(sx,sy,sz));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(sx,sy+6.4,sz+64));
                    var c=RoadCurve.line(a.position(),b.position());var edge=new RoadGraph.Edge(UUID.randomUUID(),id,a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.ELEVATED);
                    var store=GraphStorage.in(level);var plan=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(new RoadGraph.Segment(a,b,edge)));EditorServer.finish(p,plan,store,new CompoundTag());
                    p.setGameMode(GameType.SURVIVAL);p.teleportTo(level,sx,sy+1,sz+2,0,0);
                });next();
            }else if(phase==2&&pending.isDone()&&ticks>12){
                pending.join();if(!mc.player.onGround())return;
                previousZ=mc.player.getZ();mc.options.keyUp.setDown(true);next();
            }else if(phase==3||phase==6){
                var rider=phase==6?mc.player.getVehicle():mc.player;
                if(rider==null)throw new IllegalStateException("lost mounted horse");
                if(rider.getZ()-previousZ>.05){
                    double expected=sy+(rider.getBoundingBox().maxZ-sz)*.1;
                    if(Math.abs(expected-rider.getY())>.091)throw new IllegalStateException("keyboard slope mismatch phase="+phase+" pos="+rider.position()+" expected="+expected);
                    samples++;previousZ=rider.getZ();
                }
                if(rider.getZ()-sz>27){
                    mc.options.keyUp.setDown(false);
                    if(phase==3){jumpY=mc.player.getY();mc.options.keyJump.setDown(true);next();}
                    else{
                        var id=mc.player.getUUID();var server=mc.getSingleplayerServer();
                        pending=server.submit(()->{var vehicle=server.getPlayerList().getPlayer(id).getVehicle();if(vehicle==null||vehicle.getZ()-sz<24||
                            Math.abs(vehicle.getY()-(sy+(vehicle.getBoundingBox().maxZ-sz)*.1))>.1)throw new IllegalStateException("server mount differs from client");});next();
                    }
                }
            }else if(phase==4&&ticks>=3){
                mc.options.keyJump.setDown(false);if(mc.player.getY()<jumpY+.3)throw new IllegalStateException("survival player could not jump from slope");
                var id=mc.player.getUUID();var server=mc.getSingleplayerServer();
                pending=server.submit(()->{
                    var level=server.overworld();var p=server.getPlayerList().getPlayer(id);p.teleportTo(level,sx,sy+1,sz+2,0,0);
                    var horse=EntityType.HORSE.create(level);horse.setTamed(true);horse.setAge(0);horse.equipSaddle(net.minecraft.sounds.SoundSource.NEUTRAL);
                    horse.moveTo(sx,sy+1,sz+2,0,0);level.addFreshEntity(horse);p.startRiding(horse,true);
                });next();
            }else if(phase==5&&pending.isDone()&&ticks>15){
                pending.join();if(mc.player.getVehicle()==null)return;previousZ=mc.player.getVehicle().getZ();mc.options.keyUp.setDown(true);next();
            }else if(phase==7&&pending.isDone()){
                pending.join();Files.writeString(Path.of("slope-client-result.txt"),"PASS survival walking, jump, mounted horse and server position; samples="+samples+" world="+world);
                phase=-1;mc.stop();
            }
        }catch(Exception ex){mc.options.keyUp.setDown(false);mc.options.keyJump.setDown(false);phase=-1;try{Files.writeString(Path.of("slope-client-result.txt"),"FAIL "+ex+" world="+world);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
}
