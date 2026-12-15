package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A fixed camera and colored walls make reflected scenery easy to identify on a real deck. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class WetPavementSmoke {
    private static int phase, ticks;
    private static CompletableFuture<Void> setup;
    private static boolean configuredOptics;
    private static double dryContrast,openContrast,underContrast,upperContrast,tunnelContrast;
    private static void shelterScenes(net.minecraft.server.level.ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);int y=level.getSeaLevel()+6;
        var high=JunctionWorldTests.street(player.getUUID(),.5,y+14,.5,.5,y+14,58.5);
        // Dedicated upper deck without voxel pillars: its SR triangles alone must shelter the lower level.
        var change=new EditHistory.Change(UUID.randomUUID(),java.util.List.of(),java.util.List.of(high));
        EditorServer.applyChange(player,store,store.graph.revision(),change,java.util.List.of(SpatialRoads.Geometry.of(high)));
        EditorServer.checkpoint(player,change);
        for(int cx=2;cx<=6;cx++)for(int cz=-1;cz<=4;cz++)level.getChunk(cx,cz);
        var base=JunctionWorldTests.street(player.getUUID(),64.5,y,.5,64.5,y,58.5);var e=base.edge();
        var bore=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,RoadGraph.Structure.TUNNEL));
        EditorServer.finish(player,EditorServer.candidate(player,store,SpatialRoads.Geometry.of(bore)),store,new CompoundTag());
        wall(level,0,y+14,11);wall(level,64,y,5);
    }
    private static void wall(net.minecraft.server.level.ServerLevel level,int x,int y,int height){
        for(int i=-4;i<=4;i++)for(int j=0;j<height;j++){
            var block=(i+4)/3==0?Blocks.RED_CONCRETE:(i+4)/3==1?Blocks.SEA_LANTERN:Blocks.BLUE_CONCRETE;
            level.setBlock(new BlockPos(x+i,y+j,33),block.defaultBlockState(),3);
        }
    }
    private static void camera(Minecraft mc,int x,int dy){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.execute(()->{var level=server.overworld();var p=server.getPlayerList().getPlayer(id);
            p.teleportTo(level,x+2.1,level.getSeaLevel()+6+dy+.35,8,0,9);});
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) throws Exception {
        if (!Boolean.getBoolean("sr.wetPavementSmoke") || event.phase!=TickEvent.Phase.END || phase<0) return;
        var mc=Minecraft.getInstance();
        if (++ticks>2700) throw new IllegalStateException("Wet pavement timed out at "+phase);
        if (phase==0 && mc.screen!=null && mc.getOverlay()==null && ticks>25) {
            var name="SR-Pavement-"+UUID.randomUUID();
            mc.options.pauseOnLostFocus=false;
            mc.options.hideGui=true;
            mc.options.renderDistance().set(5);
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            phase++;ticks=0;
            mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(21,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        } else if(phase==1 && mc.player!=null && mc.screen==null && mc.player.onGround()){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            setup=server.submit(()->{
                var player=server.getPlayerList().getPlayer(id);var level=player.serverLevel();player.setGameMode(GameType.SPECTATOR);
                long daytime=8000;
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);
                level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false,server);
                level.setDayTime(daytime);level.setWeatherParameters(60000,0,false,false);
                int x=0,y=level.getSeaLevel()+6,z=0;
                for(int cx=-1;cx<=1;cx++)for(int cz=-1;cz<=4;cz++)level.getChunk(cx,cz);
                var seg=JunctionWorldTests.street(id,x+.5,y,z+.5,x+.5,y,z+58.5);
                var store=GraphStorage.in(level);
                EditorServer.finish(player,EditorServer.candidate(player,store,SpatialRoads.Geometry.of(seg)),store,new CompoundTag());
                wall(level,x,y,11);
                player.teleportTo(level,x+2.1,y+.35,z+8,0,9);
            });phase++;ticks=0;
        } else if(phase==2 && setup.isDone() && ticks>140){
            setup.join();
            if(Boolean.getBoolean("sr.feedback4Shader")){
                var iris=Class.forName("net.irisshaders.iris.Iris");
                if(((java.util.Optional<?>)iris.getMethod("getCurrentPack").invoke(null)).isEmpty())throw new IllegalStateException("No active shader pack");
                var pack=String.valueOf(iris.getMethod("getCurrentPackName").invoke(null));
                configuredOptics=pack.contains("Harenohi-2.1");
                System.out.println("PAVEMENT SHADER "+pack);
            }
            dryContrast=capture(mc,"dry");
            var server=mc.getSingleplayerServer();
            server.execute(()->server.overworld().setWeatherParameters(0,60000,true,false));
            phase++;ticks=0;
        } else if(phase==3 && ticks>640 && mc.level.getRainLevel(1)>.98){
            openContrast=capture(mc,"rain");
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            setup=server.submit(()->shelterScenes(server.getPlayerList().getPlayer(id)));
            phase++;ticks=0;
        } else if(phase==4 && setup.isDone() && ticks>110){
            setup.join();
            if(configuredOptics)com.sora.splineroads.editor.client.ShelterBoundaryProbe.verify(mc);
            underContrast=capture(mc,"under-deck");camera(mc,0,14);phase++;ticks=0;
        } else if(phase==5 && ticks>100){
            upperContrast=capture(mc,"upper-deck");camera(mc,64,0);phase++;ticks=0;
        } else if(phase==6 && ticks>100){
            tunnelContrast=capture(mc,"inside-tunnel");
            if(configuredOptics&&!Boolean.getBoolean("sr.captureBaseline")&&
                    (openContrast-dryContrast<12||upperContrast<12||Math.abs(underContrast)>9||Math.abs(tunnelContrast)>9))
                throw new IllegalStateException("Wet/dry reflected lamp contrast "+dryContrast+" / "+openContrast+" / "+underContrast+" / "+upperContrast+" / "+tunnelContrast);
            phase=-1;System.out.println("PAVEMENT VIEWS COMPLETE");mc.stop();
        }
    }
    private static double capture(Minecraft mc,String weather)throws Exception{
        try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            pixels.writeToFile(Path.of("round18-"+weather+".png"));
            if(!configuredOptics)return 0;
            // Both regions are bare asphalt, below the wall. Global rain darkening cannot
            // increase their difference unless the lamps appear in the road reflection.
            double contrast=green(pixels,605,623)-green(pixels,555,575);
            System.out.printf(java.util.Locale.ROOT,"PAVEMENT %s lamp reflection contrast %.2f%n",weather,contrast);
            return contrast;
        }
    }
    private static double green(com.mojang.blaze3d.platform.NativeImage pixels,int left,int right){
        int x0=left*pixels.getWidth()/1200,x1=right*pixels.getWidth()/1200;
        int y0=366*pixels.getHeight()/700,y1=394*pixels.getHeight()/700;
        long sum=0;
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++)sum+=pixels.getPixelRGBA(x,y)>>8&255;
        return sum/(double)((x1-x0)*(y1-y0));
    }
}
