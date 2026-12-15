package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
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
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class EditorReachSmoke {
    private static final int[][] OFFSETS={{0,0},{6,0},{-6,0},{0,8},{0,-8}};
    private static EditorScreen editor;
    private static int stage,ticks,grassY;
    private static String world;
    private static ChunkPos body,remote;
    private static Point3 start,end;
    private static CompletableFuture<String> persisted;
    private static final List<String> log=new ArrayList<>();
    private static void record(String message)throws Exception{
        log.add(message);Files.write(Path.of("editor-reach-smoke.txt"),log);
    }
    private static void next(){stage++;ticks=0;}
    private static void press(String name){
        var button=editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(name))
                .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException(name+" / "+editor.message()));
        double scale=editor.height/506.;
        editor.mouseClicked((button.getX()+button.getWidth()*.5)*scale,(button.getY()+button.getHeight()*.5)*scale,0);
    }
    private static void field(String label,Point3 value){
        var box=editor.children().stream().filter(c->c instanceof EditBox b&&b.getMessage().getString().equals(label))
                .map(EditBox.class::cast).findFirst().orElseThrow();
        box.setValue(value.x()+" "+value.y()+" "+value.z());
    }
    private static boolean received(Minecraft mc,ChunkPos p){
        return mc.level.getChunkSource().getChunk(p.x,p.z,net.minecraft.world.level.chunk.ChunkStatus.FULL,false)!=null;
    }
    private static boolean terrain(Minecraft mc,ChunkPos center,int dx,int dz){
        var pos=new ChunkPos(center.x+dx,center.z+dz);
        if(!received(mc,pos))return false;
        return mc.level.getBlockState(pos.getBlockAt(8,grassY,8)).is(Blocks.GRASS_BLOCK);
    }
    private static void capture(Minecraft mc,String name)throws Exception{
        try(var im=Screenshot.takeScreenshot(mc.getMainRenderTarget())){im.writeToFile(Path.of(name));}
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.editorReachSmoke")||e.phase!=TickEvent.Phase.END||stage<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>1800)throw new IllegalStateException("timeout stage "+stage+" / "+(editor==null?"":editor.message()));
            if(stage==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                mc.options.renderDistance().set(10);
                world="SR11-Reach-"+UUID.randomUUID();record("world="+world);
                var cfg=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(world,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(stage==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
                body=mc.player.chunkPosition();grassY=mc.player.getBlockY()-1;
                if(!terrain(mc,body,0,0))throw new IllegalStateException("body terrain missing before opening");
                remote=new ChunkPos(body.x+48,body.z+3);
                if(received(mc,remote))throw new IllegalStateException("remote chunk already cached");
                editor=new EditorScreen(mc);mc.setScreen(editor);
                editor.locateJob(new Point3(remote.getMiddleBlockX(),grassY+1,remote.getMiddleBlockZ()));editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
                remote=mc.getCameraEntity().chunkPosition();next();
            }else if(stage==2&&ticks>40&&Arrays.stream(OFFSETS).allMatch(d->terrain(mc,remote,d[0],d[1]))){
                if(!mc.player.chunkPosition().equals(body)||received(mc,body))throw new IllegalStateException("remote subscription failed to isolate camera and player");
                record("remote terrain blocks at "+remote+" offsets "+Arrays.deepToString(OFFSETS)+" player "+body+" in "+ticks+" ticks");
                capture(mc,"editor-reach-remote.png");mc.setScreen(null);next();
            }else if(stage==3&&ticks>8&&terrain(mc,body,0,0)&&terrain(mc,body,2,0)&&terrain(mc,body,-2,0)){
                if(mc.getCameraEntity()!=mc.player)throw new IllegalStateException("player camera not restored");
                record("restored player camera and grass at player and both neighboring columns in "+ticks+" ticks");
                start=new Point3(body.getMiddleBlockX()-8.375,grassY+9.125,body.getMiddleBlockZ()+4.625);
                end=start.add(new Point3(32.5,1.75,-7.25));
                editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(start);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
                press("自动");press("桥梁");press("应用设置");press("+0.0 m");
                press("端点坐标");field("起点 X Y Z",start);field("终点 X Y Z",end);press("预览");next();
            }else if(stage==4&&!editor.busy()&&ticks>12){
                if(!editor.jobStart().equals(start)||!editor.jobEnd().equals(end))throw new IllegalStateException("decimal coordinates changed");
                record("entered "+start+" -> "+end);press("水平");end=new Point3(end.x(),start.y(),end.z());next();
            }else if(stage==5&&!editor.busy()&&ticks>15){
                if(!editor.jobStart().equals(start)||!editor.jobEnd().equals(end)||editor.draft==null||
                        editor.draft.stations().stream().anyMatch(s->Math.abs(s.center().y()-start.y())>1e-7))
                    throw new IllegalStateException("flat preview differs from exact coordinates");
                capture(mc,"editor-reach-level.png");press("建造");next();
            }else if(stage==6&&ticks>20&&CityEditor.surfaces().stream().anyMatch(s->s.segment().start().position().equals(start)&&s.segment().end().position().equals(end))){
                var server=mc.getSingleplayerServer();var dimension=mc.level.dimension();
                persisted=server.submit(()->{
                    var store=com.sora.splineroads.editor.GraphStorage.in(server.getLevel(dimension));
                    return store.graph.edges().stream().map(e2->store.graph.segment(e2.id())).filter(s->s.start().position().equals(start)&&s.end().position().equals(end)&&s.edge().structure()==RoadGraph.Structure.ELEVATED)
                            .filter(s->s.ribbon().stations().stream().allMatch(st->Math.abs(st.center().y()-start.y())<1e-7))
                            .map(s->s.edge().id()+" "+s.start().position()+" -> "+s.end().position()).findFirst().orElseThrow();
                });next();
            }else if(stage==7&&persisted.isDone()){record("PASS authoritative elevated road "+persisted.join());stage=-1;mc.stop();}
        }catch(Exception failure){try{record("FAIL stage="+stage+" "+failure);}catch(Exception ignored){}stage=-1;mc.stop();}
    }
}
