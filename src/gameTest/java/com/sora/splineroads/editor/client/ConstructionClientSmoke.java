package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class ConstructionClientSmoke {
    private static int phase,wait,frozen,total;
    private static String world;
    private static BlockPos from;
    private static EditorScreen editor;
    private static CompletableFuture<Boolean> serverCheck;
    private static final AtomicInteger newChunks=new AtomicInteger();
    @SubscribeEvent public static void load(ChunkEvent.Load event){
        var pos=event.getChunk().getPos();
        if(from!=null&&event.getLevel() instanceof net.minecraft.server.level.ServerLevel&&event.isNewChunk()&&
            pos.x>=(from.getX()>>4)+2&&pos.x<=(from.getX()>>4)+11&&Math.abs(pos.z-(from.getZ()>>4))<=1)newChunks.incrementAndGet();
    }
    private static void click(String label){
        var b=editor.children().stream().filter(x->x instanceof Button button&&button.active&&button.getMessage().getString().equals(label)).map(x->(Button)x).findFirst()
            .orElseThrow(()->new IllegalStateException("Missing active button "+label));
        double s=editor.height/506.0;editor.mouseClicked((b.getX()+b.getWidth()/2.0)*s,(b.getY()+b.getHeight()/2.0)*s,0);
    }
    private static String xyz(BlockPos p){return p.getX()+" "+p.getY()+" "+p.getZ();}
    private static void next(){phase++;wait=0;}
    private static void check(boolean value,String why){if(!value)throw new IllegalStateException(why);}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.jobSmoke")||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;wait++;
        if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
        try{
            if(wait>2400)throw new IllegalStateException("Timed out in "+phase+" "+(editor==null?"":editor.jobStatus()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&wait>30){
                world="SR3-Construction-"+UUID.randomUUID().toString().substring(0,8);
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),access->access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
            }
            if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null&&wait>30){
                editor=new EditorScreen(mc);mc.setScreen(editor);
                from=new BlockPos(mc.player.getBlockX()+2304,mc.player.getBlockY()+12,mc.player.getBlockZ());
                var server=mc.getSingleplayerServer();serverCheck=server.submit(()->{
                    var level=server.overworld();var at=from.east(5);level.getChunkAt(at);level.setBlockAndUpdate(at,Blocks.CHEST.defaultBlockState());
                    ((ChestBlockEntity)level.getBlockEntity(at)).setItem(8,new ItemStack(Items.DIAMOND,7));return true;
                });next();return;
            }
            if(editor==null)return;var state=editor.jobStatus();var server=mc.getSingleplayerServer();
            switch(phase){
                case 2 -> {if(serverCheck.isDone()){serverCheck.join();click("统一编辑模式");click("待建队列");click("新建任务");
                    var fields=editor.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                    fields.get(0).setValue(xyz(from));fields.get(1).setValue(xyz(from.east(178)));click("排队规划");next();}}
                case 3 -> {if(state.getString("Phase").equals("PLAN")){click("暂停");next();}}
                case 4 -> {if(state.getBoolean("Paused")){frozen=state.getInt("Planned");check(state.getInt("Tickets")==0,"tickets retained while paused");next();}}
                case 5 -> {if(wait>35){
                    check(frozen==state.getInt("Planned"),"pause moved planning cursor");var jobId=state.getUUID("JobId");
                    serverCheck=server.submit(()->{
                        var graph=GraphStorage.in(server.overworld());var tag=graph.save(new CompoundTag());var copy=GraphStorage.read(tag).save(new CompoundTag());
                        return copy.getList("Jobs",Tag.TAG_COMPOUND).stream().map(t->(CompoundTag)t).anyMatch(t->t.getUUID("Id").equals(jobId)&&t.getBoolean("Paused")&&t.getList("Steps",Tag.TAG_COMPOUND).size()==frozen);
                    });next();}}
                case 6 -> {if(serverCheck.isDone()){check(serverCheck.join(),"paused job lost after reading saved graph");click("继续");next();}}
                case 7 -> {if(state.getBoolean("Paused")&&wait>30)throw new IllegalStateException("Plan paused "+state);
                    if(state.getString("Phase").equals("REVIEW")){
                        total=state.getInt("Total");check(total>=3&&state.getInt("Count")==1&&state.getInt("Built")==0,"wrong full plan "+state);
                        click("查看影响范围");next();}}
                case 8 -> {if(state.contains("Deltas")){
                    var row=state.getList("Deltas",Tag.TAG_COMPOUND).getCompound(0);check(BlockPos.of(row.getLong("At")).equals(from.east(5))&&row.getString("From").equals("minecraft:chest"),"incorrect displayed delta");
                    click("返回任务");next();}}
                case 9 -> {if(wait>10){
                    Screenshot.grab(mc.gameDirectory,"sr3-task-manager-"+mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight()+".png",mc.getMainRenderTarget(),msg->{});
                    click("确认建造");next();}}
                case 10 -> {if(state.getBoolean("Paused"))throw new IllegalStateException("Build paused "+state);
                    if(state.getString("Phase").equals("DONE")){
                        check(state.getInt("Built")==total&&newChunks.get()>0,"new terrain generation or commit missing");
                        serverCheck=server.submit(()->GraphStorage.in(server.overworld()).graph.edges().size()==total&&server.overworld().getBlockState(from.east(5)).isAir());next();}}
                case 11 -> {if(serverCheck.isDone()){check(serverCheck.join(),"world differs from job");click("取消 / 回滚");next();}}
                case 12 -> {if(state.getBoolean("Paused"))throw new IllegalStateException("Rollback paused "+state);
                    if(state.getString("Phase").equals("CANCELLED")){
                        serverCheck=server.submit(()->{var l=server.overworld();var chest=(ChestBlockEntity)l.getBlockEntity(from.east(5));
                            return GraphStorage.in(l).graph.edges().isEmpty()&&chest!=null&&chest.getItem(8).is(Items.DIAMOND)&&chest.getItem(8).getCount()==7;});next();}}
                case 13 -> {if(serverCheck.isDone()){check(serverCheck.join(),"rollback did not restore inventory and graph");
                    click("×");click("+0.0 m  ·  自动");click("精确坐标");
                    var fields=editor.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                    fields.get(0).setValue(xyz(from.south(2048)));fields.get(1).setValue(xyz(from.south(2048).east(85)));click("预览");next();}}
                case 14 -> {if(state.getString("Phase").equals("REVIEW")&&state.getInt("Total")==2){
                    check(state.getInt("Built")==0,"automatic routing changed the graph before confirmation");
                    click("取消 / 回滚");next();}}
                case 15 -> {if(state.getString("Phase").equals("CANCELLED")&&state.getInt("Total")==2){
                    Files.writeString(Path.of("construction-client-result.txt"),"PASS manual and automatic routing, pause released tickets, saved cursor restored, new chunks="+newChunks.get()+", sections="+total+", preflight chest delta, build and rollback restored 7 diamonds. world="+world);
                    editor.onClose();phase=-1;mc.stop();}}
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("construction-client-result.txt"),"FAIL "+ex+" world="+world);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
}
