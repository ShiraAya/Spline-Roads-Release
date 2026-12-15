package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.RoadGraph;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;

/** Same instrument for Test 3 and Ultra. The test flies a real creative player
 * through vanilla chunk tracking, without pinning chunks or changing view distance.
 * Only the initial camera setup and the saved rejoin pose use a teleport. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class UltraReturnProbe {
    private enum Phase { SETUP, STATIONARY, OUT, FAR, RETURN, ARRIVAL, SAVE, DONE }
    private record Target(UUID id,AABB box,List<AABB> road){}
    private static final class Visit {
        final long entered;
        long chunk,published,drawn,complete;
        Visit(long entered){this.entered=entered;}
    }
    private static final List<Target> targets=new ArrayList<>();
    private static final List<String> rows=new ArrayList<>();
    private static final Map<UUID,Visit> visits=new LinkedHashMap<>();
    private static final List<String> episodes=new ArrayList<>();
    private static final boolean rejoin="rejoin".equals(System.getProperty("sr.ultraClient"));
    private static final String prefix=rejoin?"ultra-rejoin":"ultra-return";
    private static final Field frameId=access(CityEditor.class,"worldBuildFrame");
    private static final Field submissions=access(RoadMesh.class,"submissions");
    private static Phase phase;
    private static int pass,stable,frames;
    private static int missed;
    private static double far;
    private static long began,entered,chunk,packet,snapshot,first,full,stopped,deadline;
    private static long frameStart,centerFull,slowest;
    private static long cancellations,worker,vertices,upload;
    private static boolean settled,empty;
    private static Field access(Class<?> type,String name){
        try{var f=type.getDeclaredField(name);f.setAccessible(true);return f;}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    static void begin(Collection<RoadGraph.Segment> completed){
        began=System.nanoTime();
        var mc=Minecraft.getInstance();int distance=mc.options.getEffectiveRenderDistance();
        for(var road:completed){
            var part=road.edge().interchange();
            if(part==null||part.style()!=InterchangeLayout.Style.CLOVERLEAF)continue;
            var ribbon=road.ribbon();var box=new CityEditor.Surface(road,ribbon,0).bounds;
            var pieces=new ArrayList<AABB>();
            // Test the real path at 8 m intervals, including short final sections.
            // A long segment's enclosing AABB alone can enter the frustum much too early.
            for(double d=0;;d+=8){
                var station=ribbon.station(Math.min(d,ribbon.length()));var p=station.center();
                double half=road.edge().profile().width()*station.widthScale()/2;
                pieces.add(new AABB(p.x()-half,p.y()-1,p.z()-half,p.x()+half,p.y()+1,p.z()+half));
                if(d>=ribbon.length())break;
            }
            targets.add(new Target(road.edge().id(),box,pieces));far=Math.max(far,box.maxX);
        }
        if(targets.isEmpty())throw new IllegalStateException("No built cloverleaf for return test");
        far+=16*(distance+5);
        rows.add("mode,pass,phase,frame,wall_ms,x,y,z,target,chunk_ready,published,submitted,current_mesh,stream_pending,cold_regions,pending_regions,stream_cancelled,stream_ms,vertices_ms,upload_ms,draw_calls");
        episodes.add("mode,pass,segment,entry_wall_ms,chunk_ms,published_ms,submitted_ms,current_mesh_ms,visible_for_ms");
        System.out.println("SR_RETURN_START mode="+prefix+" pieces="+targets.size()+" distance="+distance+" far="+far);
        reset();
        if(rejoin)phase=Phase.STATIONARY;
        else{phase=Phase.SETUP;pose(.28f);}
    }
    private static void pose(float speed){
        var mc=Minecraft.getInstance();var server=Objects.requireNonNull(mc.getSingleplayerServer());var id=mc.player.getUUID();
        server.execute(()->{
            var p=Objects.requireNonNull(server.getPlayerList().getPlayer(id));
            p.teleportTo(p.serverLevel(),0,128,0,90,89.9f);
            p.getAbilities().mayfly=true;p.getAbilities().flying=true;
            p.getAbilities().setFlyingSpeed(speed);p.onUpdateAbilities();
        });
    }
    private static void reset(){
        stable=0;settled=empty=false;entered=chunk=packet=snapshot=first=full=stopped=0;
        visits.clear();missed=0;slowest=centerFull=0;
        cancellations=CityEditor.streamCancelled;worker=CityEditor.streamWorkerNanos;
        vertices=CityEditor.regionWorkerNanos;upload=CityEditor.regionUploadNanos;
        deadline=System.nanoTime()+180_000_000_000L;
    }
    private static double ms(long time,long from){return time==0||from==0?-1:(time-from)/1e6;}
    private static void save()throws Exception{
        Files.write(Path.of(prefix+".csv"),rows);
        Files.write(Path.of(prefix+"-segments.csv"),episodes);
    }
    private static void finishVisit(UUID id,long now){
        var v=visits.remove(id);
        if(v==null)return;
        if(v.drawn==0)missed++;else slowest=Math.max(slowest,v.drawn-v.entered);
        episodes.add(String.format(Locale.ROOT,"%s,%d,%s,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f",prefix,pass,id,ms(v.entered,began),
                ms(v.chunk,v.entered),ms(v.published,v.entered),ms(v.drawn,v.entered),ms(v.complete,v.entered),ms(now,v.entered)));
    }
    static boolean tick()throws Exception{
        if(phase==null)return false;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(System.nanoTime()>deadline){mc.options.keyUp.setDown(false);save();throw new IllegalStateException("Return timed out "+rows.get(rows.size()-1));}
        switch(phase){
            case SETUP -> {if(Math.abs(p.getY()-128)<1&&p.getAbilities().flying)phase=Phase.STATIONARY;}
            case STATIONARY,ARRIVAL -> {
                if(!settled)break;
                save();
                try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of(prefix+"-"+pass+".png"));}
                if(rejoin)phase=Phase.DONE;
                else if(pass==2){phase=Phase.SAVE;pose(.05f);}
                else{pass++;phase=Phase.OUT;reset();}
            }
            case OUT -> {
                p.setYRot(-90);p.setXRot(38);mc.options.keyUp.setDown(true);
                if(p.getX()>=far){mc.options.keyUp.setDown(false);phase=Phase.FAR;}
            }
            case FAR -> {
                if(empty&&Math.abs(p.getDeltaMovement().x)<.08){
                    System.out.println("SR_RETURN_UNLOADED pass="+pass+" x="+p.getX());
                    reset();phase=Phase.RETURN;
                }
            }
            case RETURN -> {
                p.setYRot(90);p.setXRot(38);mc.options.keyUp.setDown(true);
                if(p.getX()<=12){
                    mc.options.keyUp.setDown(false);p.setXRot(89.9f);
                    stopped=System.nanoTime();phase=Phase.ARRIVAL;stable=0;
                }
            }
            case SAVE -> {if(Math.abs(p.getX())<1&&Math.abs(p.getZ())<1&&p.getAbilities().getFlyingSpeed()<=.051f)phase=Phase.DONE;}
            case DONE -> {}
        }
        return phase==Phase.DONE;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void rendered(RenderLevelStageEvent e)throws Exception{
        if(phase!=null&&e.getStage()==RenderLevelStageEvent.Stage.AFTER_SKY)frameStart=System.nanoTime();
        if(phase==null||phase==Phase.DONE||phase==Phase.SAVE||phase==Phase.SETUP||e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
        var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null||mc.screen!=null)return;
        var eye=e.getCamera().getPosition();var frustum=e.getFrustum();
        long now=System.nanoTime(),frame=frameId.getLong(null);frames++;
        // Include this frame's road rendering time. Unlike the final
        // stationary check, this clock starts while the player is moving.
        long start=frameStart>began?frameStart:now;
        boolean measuring=phase!=Phase.OUT&&phase!=Phase.FAR&&!settled;
        int expected=0,loaded=0,data=0,drawn=0,current=0,subscribed=0;
        double range=mc.options.getEffectiveRenderDistance()*16.0;
        for(var target:targets){
            var surface=CityEditor.surface(target.id());
            if(surface!=null)subscribed++;
            if(!frustum.isVisible(target.box())){if(measuring)finishVisit(target.id(),start);continue;}
            boolean seen=false,available=false;
            for(var piece:target.road()){
                var p=piece.getCenter();
                if(Math.hypot(eye.x-p.x,eye.z-p.z)>range||!frustum.isVisible(piece))continue;
                seen=true;
                if(mc.level.getChunkSource().getChunkNow((int)Math.floor(p.x)>>4,(int)Math.floor(p.z)>>4)!=null){available=true;break;}
            }
            if(!seen){if(measuring)finishVisit(target.id(),start);continue;}
            var visit=measuring?visits.computeIfAbsent(target.id(),id->new Visit(start)):null;
            if(visit!=null&&available&&visit.chunk==0)visit.chunk=now;
            expected++;if(available)loaded++;if(surface==null)continue;
            if(visit!=null&&visit.published==0)visit.published=now;
            data++;
            var region=surface.region;
            if(region==null||region.lastVisibleFrame!=frame||region.members.get(target.id())!=surface)continue;
            var ready=region;
            while(ready.mesh==null&&ready.previous!=null)ready=ready.previous;
            if(ready.mesh==null||!ready.members.containsKey(target.id())||((Object[])submissions.get(ready.mesh)).length==0)continue;
            drawn++;if(visit!=null&&visit.drawn==0)visit.drawn=now;
            if(ready==region&&!region.needsBuild()&&region.work==null){
                current++;if(visit!=null&&visit.complete==0)visit.complete=now;
            }
        }
        rows.add(String.format(Locale.ROOT,"%s,%d,%s,%d,%.3f,%.2f,%.2f,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f,%.3f,%d",
                prefix,pass,phase,frames,ms(now,began),eye.x,eye.y,eye.z,expected,loaded,data,drawn,current,CityEditor.streamPending,
                CityEditor.pendingColdRegionBuilds,CityEditor.pendingRegionBuilds,CityEditor.streamCancelled-cancellations,
                (CityEditor.streamWorkerNanos-worker)/1e6,(CityEditor.regionWorkerNanos-vertices)/1e6,(CityEditor.regionUploadNanos-upload)/1e6,RoadMesh.drawCalls));
        if(phase==Phase.FAR){
            empty=subscribed==0&&CityEditor.streamPending==0&&mc.level.getChunkSource().getChunkNow(0,0)==null;
            return;
        }
        if(phase==Phase.OUT||settled)return;
        if(packet==0&&(CityEditor.streamPending>0||subscribed>0))packet=now;
        if(expected==0)return;
        if(entered==0)entered=start;
        if(chunk==0&&loaded>0)chunk=now;
        if(snapshot==0&&data>0)snapshot=now;
        if(first==0&&drawn>0)first=now;
        if(full==0&&current==expected&&loaded==expected)full=now;
        if(phase==Phase.RETURN||e.getCamera().getXRot()<89||Math.abs(mc.player.getDeltaMovement().x)>.08)return;
        if(centerFull==0&&current==expected&&loaded==expected)centerFull=now;
        boolean complete=current==expected&&loaded==expected&&CityEditor.streamPending==0&&CityEditor.pendingRegionBuilds==0;
        stable=complete?stable+1:0;
        if(stable<3)return;
        settled=true;
        for(var id:List.copyOf(visits.keySet()))finishVisit(id,now);
        System.out.printf(Locale.ROOT,"SR_RETURN_PASS mode=%s pass=%d visible=%d subscribed=%d begin_to_entry_ms=%.3f chunk_ms=%.3f actor_observed_ms=%.3f snapshot_ms=%.3f first_ms=%.3f first_full_view_ms=%.3f center_full_ms=%.3f center_stable_ms=%.3f stop_to_stable_ms=%.3f slowest_piece_ms=%.3f missed=%d cancelled=%d%n",
                prefix,pass,expected,subscribed,ms(entered,began),ms(chunk,entered),ms(packet,entered),ms(snapshot,entered),
                ms(first,entered),ms(full,entered),ms(centerFull,entered),ms(now,entered),ms(now,stopped),slowest/1e6,missed,CityEditor.streamCancelled-cancellations);
    }
    private UltraReturnProbe(){}
}
