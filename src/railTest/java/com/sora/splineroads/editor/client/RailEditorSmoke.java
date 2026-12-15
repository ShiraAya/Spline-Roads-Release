package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.rail.RailSelection;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.mtr.core.data.*;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mod.packet.PacketUpdateData;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class RailEditorSmoke {
    private static int phase,ticks,index;
    private static EditorScreen editor;private static String world;
    private static CompletableFuture<List<RailSelection.Pair>> fixture;
    private static CompletableFuture<Boolean> check;
    private static CompletableFuture<RailSelection.Pair> crossing;
    private static CompletableFuture<RoadGraph.RailPath> samples;
    private static CompletableFuture<Point3> view;
    private static void press(String text){var b=editor.children().stream().filter(c->c instanceof EditorStyle.Control v&&v.getMessage().getString().equals(text)).map(c->(EditorStyle.Control)c).findFirst().orElseThrow(()->new IllegalStateException("缺少按钮 "+text));b.onPress();}
    private static void next(){phase++;ticks=0;}
    private static void click(int x,int y){double scale=editor.height/506d;editor.mouseClicked(x*scale,y*scale,0);}
    private static boolean selected(String text){return editor.children().stream().anyMatch(c->c instanceof EditorStyle.Control b&&b.getMessage().getString().equals(text)&&b.selected);}
    private static boolean visible(String text){return editor.children().stream().anyMatch(c->c instanceof EditorStyle.Control b&&b.getMessage().getString().equals(text));}
    
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(!Boolean.getBoolean("sr.railSmoke")||event.phase!=TickEvent.Phase.END||phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            if(++ticks>1400)throw new IllegalStateException("timed out phase="+phase+" track="+index+" status="+(editor==null?"":editor.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Rail-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22L,false,false),
                    access->access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.level!=null&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen){mc.setScreen(null);
            }else if(phase==1&&mc.level!=null&&mc.screen==null&&mc.player!=null&&mc.player.onGround()&&ticks>50){
                var origin=mc.player.blockPosition();var server=mc.getSingleplayerServer();
                fixture=server.submit(()->{
                    var level=server.overworld();var node=ForgeRegistries.BLOCKS.getValues().stream().filter(RailSelection::node).findFirst().orElseThrow();var pairs=new ArrayList<RailSelection.Pair>();
                    for(int i=0;i<3;i++){
                        var a=origin.offset(-12,i==2?4:0,(i-1)*8);var b=a.offset(24,0,0);
                        level.setBlockAndUpdate(a,node.defaultBlockState());level.setBlockAndUpdate(b,node.defaultBlockState());
                        var p=new Position(a.getX(),a.getY(),a.getZ());var q=new Position(b.getX(),b.getY(),b.getZ());var styles=new ObjectArrayList<String>();styles.add("default");
                        var rail=Rail.newRail(p,Angle.E,q,Angle.W,Rail.Shape.TWO_RADII,0,styles,80,80,false,false,true,false,true,TransportMode.TRAIN);
                        PacketUpdateData.sendDirectlyToServerRail(new org.mtr.mapping.holder.ServerWorld(level),rail);pairs.add(new RailSelection.Pair(a,b));
                    }return List.copyOf(pairs);
                });next();
            }else if(phase==2&&fixture.isDone()&&ticks>40){
                editor=new EditorScreen(mc);mc.setScreen(editor);next();
            }else if(phase==3&&ticks>8){
                editor.mouseScrolled(editor.width*.5,editor.height*.5,-5);
                for(int i=0;i<3;i++){
                    click(50,135);if(!selected("铁路")||visible("上一页"))throw new IllegalStateException("铁路分类与道路库同时打开");
                    click(i==0?50:130,i==2?135:102);
                    String group=i==0?"普通":i==1?"高速":"预设";
                    if(selected("铁路")||!selected(group)||visible("添加邻轨")||!visible("上一页"))throw new IllegalStateException("从铁路切换后未更新 "+group);
                }
                click(50,135);
                int right=editor.logicalWidth()-227;click(right+153,207);click(right+42,247);next();
            }else if(phase==4&&ticks>8){
                if(index==0){try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of("round16-new-rail-editor.png"));}}
                var pair=fixture.join().get(index);var p=pair.from();var q=pair.to();
                var xy=editor.project(new Point3((p.getX()+q.getX())/2.+.5,p.getY()+.05,(p.getZ()+q.getZ())/2.+.5));
                editor.mouseClicked(xy[0],xy[1],0);next();
            }else if(phase==5&&editor.prepared()&&ticks>6){
                if(index<2){
                    if(index==1&&(!editor.extraRailPreviews.isEmpty()||editor.draftProfile().width()!=14))throw new IllegalStateException("coplanar rails did not become one 14m bed");
                    click(editor.logicalWidth()-227+44,119);index++;phase=4;ticks=0;
                }else{
                    if(editor.extraRailPreviews.size()!=2)throw new IllegalStateException("three independent previews expected");
                    Screenshot.grab(mc.gameDirectory,"sr3-mtr-three-tracks.png",mc.getMainRenderTarget(),m->{});
                    editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
                }
            }else if(phase==6&&ticks>20&&!editor.busy()){
                var server=mc.getSingleplayerServer();
                check=server.submit(()->{var graph=GraphStorage.in(server.overworld()).graph;return graph.edges().size()==3&&graph.edges().stream().allMatch(edge->edge.rail().fittings().fence()==RailFittings.Fence.MESH&&edge.rail().fittings().catenary()&&edge.rail().tracks().size()==1);});next();
            }else if(phase==7&&check.isDone()){
                if(!check.join())throw new IllegalStateException("atomic rail submission failed: "+editor.message());
                press("选择");next();
            }else if(phase==8&&ticks>16){
                var pos=fixture.join().get(0).from().offset(12,0,0);var xy=editor.project(new Point3(pos.getX()+.5,pos.getY()+.02,pos.getZ()+.5));
                editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
                if(!visible("混凝土护栏")||!selected("护栏网"))throw new IllegalStateException("已建铁路材质选择未显示 "+editor.message());
                phase=80;ticks=0;
            }else if(phase==80&&ticks>12){
                try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of("round16-existing-rail-editor.png"));}
                press("混凝土护栏");phase=9;ticks=0;
            }else if(phase==9&&ticks>15&&!editor.busy()){
                editor.keyPressed(GLFW.GLFW_KEY_ENTER,0,0);next();
            }else if(phase==10&&ticks>25&&!editor.busy()){
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                crossing=server.submit(()->{
                    var p=server.getPlayerList().getPlayer(id);var world=p.serverLevel();
                    var saved=GraphStorage.read(GraphStorage.in(world).save(new net.minecraft.nbt.CompoundTag()));
                    long walls=saved.graph.edges().stream().filter(r->r.rail().fittings().fence()==RailFittings.Fence.CONCRETE).count();
                    if(walls!=1||saved.graph.edges().size()!=3)throw new IllegalStateException("已建路基护栏修改未保存 "+walls);
                    var base=world.getSharedSpawnPos().offset(124,0,87);world.getChunkAt(base);
                    base=new BlockPos(base.getX(),world.getHeight(Heightmap.Types.WORLD_SURFACE,base.getX(),base.getZ()),base.getZ());
                    return com.sora.splineroads.editor.RailCrossingFeedbackTests.track(world,base);
                });editor.onClose();next();
            }else if(phase==11&&ticks>40&&crossing.isDone()){
                var pair=crossing.join();var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                samples=server.submit(()->RailSelection.read(id,server.overworld(),pair.from(),pair.to())).thenCompose(f->f);next();
            }else if(phase==12&&samples.isDone()){
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();var rail=samples.join();
                view=server.submit(()->{
                    var p=server.getPlayerList().getPlayer(id);var level=p.serverLevel();
                    var c=com.sora.splineroads.editor.WideRailCrossingWorldTests.buildAndVerify(p,rail);
                    p.setGameMode(GameType.SPECTATOR);level.setWeatherParameters(60000,0,false,false);level.setDayTime(6000);
                    p.teleportTo(level,c.x()-25,c.y()+22,c.z()-28,-42,31);return c;
                });mc.options.hideGui=true;next();
            }else if(phase==13&&view.isDone()&&ticks>105){
                var center=view.join();
                try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of("round16-mtr-crossing.png"));}
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                view=server.submit(()->{
                    var p=server.getPlayerList().getPlayer(id);var level=p.serverLevel();var c=center.add(new Point3(136,0,0));
                    p.setGameMode(GameType.CREATIVE);p.teleportTo(level,c.x(),c.y(),c.z(),0,0);
                    com.sora.splineroads.editor.StationSignalTests.buildWideSignals(p,c);
                    p.setGameMode(GameType.SPECTATOR);p.teleportTo(level,c.x()-25,c.y()+16,c.z()-27,-40,26);
                    return c;
                });next();
            }else if(phase==14&&view.isDone()&&ticks>105){
                var center=view.join();
                try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of("round18-curb-signals.png"));}
                phase=-1;Files.writeString(Path.of("rail-editor-result.txt"),"PASS MTR selection, continuous contact wire and approach paint; wide sidewalks with curb-mounted signals.\nworld="+world+" signalCenter="+center);mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("rail-editor-result.txt"),"FAIL "+ex+" world="+world);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
}
