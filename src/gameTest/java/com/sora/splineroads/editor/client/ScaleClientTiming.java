package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class ScaleClientTiming {
    private static final int meters=Integer.getInteger("sr.scaleMeters",0);
    private enum Work { AIR, CUT, FILL }
    private static final Work work=Work.valueOf(System.getProperty("sr.scaleWork","air").toUpperCase(Locale.ROOT));
    private static final String series=meters+(work==Work.AIR?"":"-"+work.name().toLowerCase(Locale.ROOT));
    private static final List<Double> frames=new ArrayList<>(),mspts=new ArrayList<>();
    private static final AtomicInteger fresh=new AtomicInteger();
    private static int phase,ticks;
    private static long input,review,confirm,lastFrame,startCpu,peakHeap;
    private static String world;
    private static BlockPos from;
    private static EditorScreen editor;
    private static CompletableFuture<Boolean> result;
    private static long cpu(){return ((com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();}
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent e){
        if(meters<=0||phase<2||e.phase!=TickEvent.Phase.END)return;
        long now=System.nanoTime();if(lastFrame!=0)frames.add((now-lastFrame)/1e6);lastFrame=now;
    }
    @SubscribeEvent public static void chunk(ChunkEvent.Load e){
        if(meters<=0||from==null||!(e.getLevel() instanceof net.minecraft.server.level.ServerLevel)||!e.isNewChunk())return;
        var p=e.getChunk().getPos();if(p.x>=(from.getX()>>4)&&p.x<=((from.getX()+meters)>>4)&&Math.abs(p.z-(from.getZ()>>4))<=1)fresh.incrementAndGet();
    }
    private static double p95(List<Double> values){if(values.isEmpty())return 0;var sorted=new ArrayList<>(values);Collections.sort(sorted);return sorted.get((int)Math.ceil(.95*sorted.size())-1);}
    private static void click(String name){
        for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.Button b&&b.active&&b.getMessage().getString().equals(name)){
            double scale=editor.height/506.;editor.mouseClicked((b.getX()+b.getWidth()/2.)*scale,(b.getY()+b.getHeight()/2.)*scale,0);return;
        }
        throw new IllegalStateException("Missing scale fixture control "+name);
    }
    private static void send(String action,CompoundTag job){
        var t=EditorNetwork.message("job");t.putString("Op",action);t.putUUID("JobId",job.getUUID("JobId"));EditorNetwork.send(t);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(meters<=0||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
        try{
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                world="SR3-Scale-"+series+"-"+UUID.randomUUID().toString().substring(0,8);var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                phase=1;mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
                editor=new EditorScreen(mc);mc.setScreen(editor);
                if(work==Work.FILL){
                    click("+0.0 m  ·  自动");click("切换结构");
                }
                editor.openJobs();
                int offset=switch(work){case AIR->10;case CUT->-2;case FILL->2;};
                from=new BlockPos(mc.player.getBlockX()+2304,mc.player.getBlockY()+offset,mc.player.getBlockZ());
                var a=new Point3(from.getX()+.5,from.getY(),from.getZ()+.5);
                input=System.nanoTime();startCpu=cpu();editor.queueJob(a,new Point3(a.x()+meters,a.y(),a.z()));phase=2;
            }else if(phase>=2){
                var s=editor.jobStatus();if(s.getBoolean("Paused"))throw new IllegalStateException(s.getString("ErrorText"));
                if(!s.hasUUID("JobId"))return;
                if(ticks%20==0){
                    var level=mc.getSingleplayerServer();var timing=level.tickTimes;int slot=Math.floorMod(level.getTickCount()-1,timing.length);mspts.add(timing[slot]/1e6);
                    var mem=Runtime.getRuntime();peakHeap=Math.max(peakHeap,mem.totalMemory()-mem.freeMemory());
                    Files.writeString(Path.of("scale-progress-"+series+".txt"),world+" "+s.getString("Phase")+" planned="+s.getInt("Planned")+" built="+s.getInt("Built")+"/"+s.getInt("Total"));
                }
                if(phase==2&&s.getString("Phase").equals("REVIEW")){
                    review=System.nanoTime();
                    int count=s.getInt("Count");
                    if(work==Work.AIR?count!=0:count<meters)throw new IllegalStateException("Unexpected terrain delta count "+count+" for "+work);
                    confirm=System.nanoTime();send("build",s);phase=3;
                }else if(phase==3&&s.getString("Phase").equals("DONE")){
                    long done=System.nanoTime();var server=mc.getSingleplayerServer();var total=s.getInt("Total");
                    result=server.submit(()->{
                        var level=server.overworld();
                        if(GraphStorage.in(level).graph.edges().size()!=total)return false;
                        for(int dx:new int[]{3,meters/2,meters-3}){
                            if(work==Work.CUT&&!level.getBlockState(from.offset(dx,0,0)).isAir())return false;
                            if(work==Work.FILL&&!level.getBlockState(from.offset(dx,-1,0)).is(net.minecraft.world.level.block.Blocks.DIRT))return false;
                        }
                        return true;
                    });
                    double seconds=(done-input)/1e9;String header="distance_m,sections,planned_chunks,new_corridor_chunks,block_deltas,plan_ms,confirm_to_done_ms,total_ms,chunks_per_sec,cpu_sec,peak_heap_mib,frame_p95_ms,mspt_p95_ms";
                    String row=String.format(Locale.ROOT,"%d,%d,%d,%d,%d,%.1f,%.1f,%.1f,%.2f,%.2f,%.1f,%.2f,%.2f",meters,total,s.getInt("Chunks"),fresh.get(),s.getInt("Count"),(review-input)/1e6,(done-confirm)/1e6,seconds*1000,s.getInt("Chunks")/seconds,(cpu()-startCpu)/1e9,peakHeap/(1024.*1024),p95(frames),p95(mspts));
                    Files.write(Path.of("scale-"+series+".csv"),List.of(header,row));phase=4;
                }else if(phase==4&&result.isDone()){
                    if(!result.join()||fresh.get()==0)throw new IllegalStateException("Incomplete server graph or no generated chunks");
                    Files.writeString(Path.of("scale-result-"+series+".txt"),"PASS "+world);phase=-1;editor.onClose();mc.stop();
                }
            }
            if(phase>1&&System.nanoTime()-input>3_600_000_000_000L)throw new IllegalStateException("hourly scale timeout");
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of("scale-result-"+series+".txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
}
