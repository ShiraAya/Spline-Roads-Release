package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Inspect actual client weather columns, received light, and rendered roofs in an isolated rainy world. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class WeatherClientSmoke {
    private record View(String label, BlockPos base, boolean bridge, boolean outside) {}
    private static int phase, ticks, frame;
    private static CompletableFuture<View[]> setup;
    private static View[] views;
    private static CompletableFuture<java.util.List<TerrainBoundaryViews.View>> boundaries;
    private static final java.util.List<String> boundaryFailures=new java.util.ArrayList<>();

    private static void next(){ phase++; ticks=0; }

    private record Region(int left,int top,int right,int bottom,double maxSoil){}
    private static void checkVerge(String label,com.mojang.blaze3d.platform.NativeImage pixels){
        var region=switch(label){
            case "level-verge"->new Region(380,315,710,680,.015);
            case "grass-at-tunnel-wall"->new Region(0,345,780,680,.0015);
            default->null;
        };
        if(region==null)return;
        int left=region.left()*pixels.getWidth()/1200,right=region.right()*pixels.getWidth()/1200;
        int top=region.top()*pixels.getHeight()/700,bottom=region.bottom()*pixels.getHeight()/700;
        int soil=0,grass=0,stone=0,total=(right-left)*(bottom-top);
        for(int y=top;y<bottom;y++)for(int x=left;x<right;x++){
            int pixel=pixels.getPixelRGBA(x,y);
            int r=pixel&255,g=(pixel>>8)&255,b=(pixel>>16)&255;
            if(r*5>g*6&&g*5>b*6&&r>60)soil++;
            if(g*10>r*11&&g*10>b*13&&g>35)grass++;
            if(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<18&&g>50&&g<210)stone++;
        }
        System.out.printf(java.util.Locale.ROOT,"BOUNDARY PIXELS %s soil=%d/%d (%.4f%%) grass=%d stone=%d%n",
                label,soil,total,soil*100d/total,grass,stone);
        // These color ranges were measured with vanilla daylight. Packs may recolor all three materials.
        if(!Boolean.getBoolean("sr.feedback4Shader") &&
                (total==0||soil>total*region.maxSoil()||grass<total*.15||stone<total*.15))
            boundaryFailures.add(label+" soil="+soil+"/"+total+" grass="+grass+" stone="+stone);
    }

    private static View[] build(ServerPlayer p){
        var level=p.serverLevel();
        var origin=p.blockPosition();
        p.setGameMode(GameType.SPECTATOR);
        level.setWeatherParameters(0,60000,true,false);
        level.setDayTime(16000);
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        var store=GraphStorage.in(level);
        var result=new java.util.ArrayList<View>();
        for(var type:java.util.List.of(RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL,RoadGraph.Structure.ELEVATED)){
            boolean bridge=type==RoadGraph.Structure.ELEVATED;
            var base=origin.offset(-16,0,result.size()*12);
            int x=base.getX(), y=base.getY(), z=base.getZ();
            for(int i=-1;i<=3;i++)for(int j=-1;j<=2;j++)level.getChunk((x>>4)+i,(z>>4)+j);
            // A pond through the middle leaves both portals accessible.
            for(int i=11;i<=28;i++)for(int j=-10;j<=12;j++)for(int dy=0;dy<3;dy++)
                level.setBlock(base.offset(i,dy,j),Blocks.WATER.defaultBlockState(),2);
            int deck=y+(bridge?8:0);
            var line=JunctionWorldTests.street(p.getUUID(),x+.5,deck,z+.5,x+42.5,deck,z+4.5);
            var e=line.edge();
            var road=new RoadGraph.Segment(line.start(),line.end(),new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),e.profile(),6,type));
            var candidate=EditorServer.candidate(p,store,SpatialRoads.Geometry.of(road));
            EditorServer.finish(p,candidate,store,new CompoundTag());
            result.add(new View(type.name().toLowerCase(java.util.Locale.ROOT),base,bridge,false));
            if(!bridge)result.add(new View(type.name().toLowerCase(java.util.Locale.ROOT)+"-exterior",base,false,true));
        }
        return result.toArray(View[]::new);
    }

    private static void camera(Minecraft mc,View view){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.execute(()->{
            var p=server.getPlayerList().getPlayer(id);var pos=view.base();
            double x=pos.getX()+(view.outside()?-7.5:6.5);
            double y=pos.getY()+(view.outside()?9.0:view.bridge()?3.5:.2);
            double z=pos.getZ()+(view.outside()?-9.5:1.2);
            p.teleportTo(server.overworld(),x,y,z,view.outside()?-60:-84.56f,view.outside()?16:0);
        });
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.weatherSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>1800)throw new IllegalStateException("Weather smoke timed out in stage "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            var name="SR-Weather-"+UUID.randomUUID();
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            mc.options.hideGui=true;mc.options.renderDistance().set(6);
            next();mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            setup=server.submit(()->build(server.getPlayerList().getPlayer(id)));next();
        }else if(phase==2&&setup.isDone()){
            views=setup.join();
            if(Boolean.getBoolean("sr.feedback4Shader")){
                var iris=Class.forName("net.irisshaders.iris.Iris");
                var pack=(java.util.Optional<?>)iris.getMethod("getCurrentPack").invoke(null);
                if(pack.isEmpty())throw new IllegalStateException("Weather shader test has no active shader pack");
                System.out.println("WEATHER SHADER "+iris.getMethod("getCurrentPackName").invoke(null));
            }
            camera(mc,views[0]);next();
        }else if(phase==3&&ticks>45&&mc.level.getRainLevel(1)>.9){
            var view=views[frame];var at=view.base().offset(20,view.bridge()?5:2,2);
            int roof=mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING,at.getX(),at.getZ());
            int light=mc.level.getBrightness(LightLayer.BLOCK,at);
            if(roof<view.base().getY()+6||mc.level.isRainingAt(at)||!mc.level.isRainingAt(at.atY(roof+1))||!view.bridge()&&light<8){
                if(ticks<250)return;
                throw new IllegalStateException(view.label()+" roof="+roof+" base="+view.base()+" light="+light+" rain="+mc.level.getRainLevel(1));
            }
            try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of("round14-"+view.label()+".png"));}
            System.out.println("WEATHER VIEW "+view.label()+" roof="+roof+" floor="+view.base().getY()+" laneLight="+light+" rain="+mc.level.getRainLevel(1));
            if(++frame==views.length){
                System.out.println("WEATHER CLIENT PASS");
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                boundaries=server.submit(()->TerrainBoundaryViews.build(server.getPlayerList().getPlayer(id)));
                frame=0;next();
            }else{camera(mc,views[frame]);ticks=0;}
        }else if(phase==4&&boundaries.isDone()){
            boundaries.join().get(frame).camera(mc);next();
        }else if(phase==5&&ticks>70&&mc.level.getRainLevel(1)<.1){
            var view=boundaries.join().get(frame);
            if(!view.ready(mc))return;
            try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                pixels.writeToFile(Path.of("round14-"+view.label()+".png"));
                checkVerge(view.label(),pixels);
            }
            System.out.println("TERRAIN VIEW "+view.label());
            if(++frame==boundaries.join().size()){
                if(!boundaryFailures.isEmpty())throw new IllegalStateException("Visible road/terrain seam: "+boundaryFailures);
                System.out.println("TERRAIN VIEWS PASS");phase=-1;mc.stop();
            }
            else{boundaries.join().get(frame).camera(mc);ticks=0;}
        }
    }
}
