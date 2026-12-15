package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Exercise a server light-only update while the client holds a static road VBO. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class RoadLightPacketSmoke {
    private static final BlockPos SAMPLE=new BlockPos(8,-56,8);
    private static final UUID ROAD=UUID.randomUUID();
    private static final boolean ORDINARY_FIXTURE=Boolean.getBoolean("sr.lightFixtureOrdinary");
    private static int stage,ticks,sun,dark,restored,settledFrames;
    private static long settledFrame=-1,settledUploads=-1;
    private static Field regionField;
    private static MeshSnapshot sunnyMeshes,darkMeshes,restoreStartMeshes,restoredMeshes;
    private static void next(){stage++;ticks=0;resetSettled();}
    private static void resetSettled(){settledFrames=0;settledFrame=settledUploads=-1;}
    /** A fixed tick delay no longer proves that CPU emission and every VBO
     * upload finished. Also wait for the renderer to consume light revisions,
     * then observe several distinct completed drawing frames before reading GL. */
    private static boolean settled(){
        var surface=CityEditor.surface(ROAD);var region=surface==null?null:surface.region;
        if(region==null||CityEditor.streamPending!=0||CityEditor.pendingRegionBuilds!=0
                ||region.mesh==null||region.markings==null||region.work!=null||region.needsBuild()
                ||region.lastVisibleFrame==0||region.lighting==null||region.lighting.dirty()
                ||region.paintLighting!=null&&region.paintLighting.dirty()){
            resetSettled();return false;
        }
        long uploads=metric("geometryUploads");
        if(settledUploads!=uploads){settledFrames=0;settledFrame=-1;settledUploads=uploads;}
        if(settledFrame!=region.lastVisibleFrame){settledFrame=region.lastVisibleFrame;settledFrames++;}
        return settledFrames>=4;
    }
    private static String pendingState(){
        var surface=CityEditor.surface(ROAD);var region=surface==null?null:surface.region;
        return "stream="+CityEditor.streamPending+", regions="+CityEditor.pendingRegionBuilds
                +", fixture="+(region==null?"absent":"mesh="+(region.mesh!=null)+", paint="+(region.markings!=null)
                +", work="+(region.work!=null)+", needsBuild="+region.needsBuild());
    }

    private record MeshState(RoadMesh mesh,RoadMesh markings) {}
    private record MeshSnapshot(long geometryUploads,long geometryBytes,long lightUploads,long lightBytes,
                                Map<CityEditor.Region,MeshState> regions) {
        boolean sameMeshes(MeshSnapshot other){
            if(regions.size()!=other.regions.size())return false;
            for(var entry:regions.entrySet()){
                var before=entry.getValue();var after=other.regions.get(entry.getKey());
                if(after==null||before.mesh()!=after.mesh()||before.markings()!=after.markings())return false;
            }
            return true;
        }
        boolean hasMesh(){return regions.values().stream().anyMatch(state->state.mesh()!=null);}
    }
    private static long metric(String name){
        try{var field=RoadMesh.class.getDeclaredField(name);field.setAccessible(true);return field.getLong(null);}
        catch(ReflectiveOperationException missing){return -1;}
    }
    @SuppressWarnings("unchecked") private static MeshSnapshot meshSnapshot()throws Exception{
        if(regionField==null){regionField=CityEditor.class.getDeclaredField("regions");regionField.setAccessible(true);}
        var regions=(Map<Long,CityEditor.Region>)regionField.get(null);
        var snapshot=new IdentityHashMap<CityEditor.Region,MeshState>();
        for(var region:regions.values())snapshot.put(region,new MeshState(region.mesh,region.markings));
        return new MeshSnapshot(metric("geometryUploads"),metric("geometryUploadBytes"),
                metric("lightUploads"),metric("lightUploadBytes"),snapshot);
    }
    private static void verifyReuse(MeshSnapshot before,MeshSnapshot after,String transition){
        if(!Boolean.getBoolean("sr.verifyLightReuse"))return;
        if(before.geometryUploads()<0||after.geometryUploads()<0||before.lightUploads()<0||after.lightUploads()<0)
            throw new IllegalStateException(transition+": candidate light-reuse counters are unavailable");
        if(!before.hasMesh())throw new IllegalStateException(transition+": no uploaded road mesh before the light packet");
        if(before.geometryUploads()!=after.geometryUploads()||!before.sameMeshes(after))
            throw new IllegalStateException(transition+": light-only packet rebuilt road geometry; "+reuseResult(before,after));
        if(after.lightUploads()<=before.lightUploads())
            throw new IllegalStateException(transition+": no auxiliary light upload observed; "+reuseResult(before,after));
    }
    private static String reuseResult(MeshSnapshot before,MeshSnapshot after){
        return "geometryUploads="+before.geometryUploads()+" -> "+after.geometryUploads()
                +", geometryBytes="+before.geometryBytes()+" -> "+after.geometryBytes()
                +", lightUploads="+before.lightUploads()+" -> "+after.lightUploads()
                +", lightBytes="+before.lightBytes()+" -> "+after.lightBytes()
                +", regionMeshes="+before.regions().size()+", identityRetained="+before.sameMeshes(after);
    }

    private static void install(ServerPlayer player){
        var level=player.serverLevel();
        player.setGameMode(GameType.SPECTATOR);player.teleportTo(level,8.45,-44,8.45,180,90);
        level.setDayTime(6000);level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(8,-56,4));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(8,-56,12));
        var line=RoadCurve.line(a.position(),b.position());
        var profile=ORDINARY_FIXTURE?CrossSection.TWO_LANE:
                StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(ROAD,player.getUUID(),a.id(),b.id(),line.out(),line.in(),profile,5));
        var packet=EditorNetwork.message("surface");packet.put("Segment",GraphStorage.writeSegment(road));packet.putLong("Version",1);
        EditorNetwork.tell(player,packet);
    }
    private static void light(Minecraft mc,int sky){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.execute(()->{
            var player=server.getPlayerList().getPlayer(id);
            int section=(SAMPLE.getY()>>4)-player.serverLevel().getChunkSource().getLightEngine().getMinLightSection();
            var mask=new BitSet();mask.set(section);
            var values=new byte[2048];Arrays.fill(values,(byte)(sky*17));
            var buffer=new FriendlyByteBuf(Unpooled.buffer());
            try{
                buffer.writeVarInt(SAMPLE.getX()>>4);buffer.writeVarInt(SAMPLE.getZ()>>4);
                buffer.writeBitSet(mask);buffer.writeBitSet(new BitSet());buffer.writeBitSet(new BitSet());buffer.writeBitSet(new BitSet());
                buffer.writeVarInt(1);buffer.writeByteArray(values);buffer.writeVarInt(0);
                player.connection.send(new ClientboundLightUpdatePacket(buffer));
            }finally{buffer.release();}
        });
    }
    private static int medianBrightness(Minecraft mc){
        var target=mc.getMainRenderTarget();
        int previous=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int width=17;
        var pixels=ByteBuffer.allocateDirect(width*width*4);
        try{
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,target.frameBufferId);
            GL11.glReadPixels(target.width/2-width/2,target.height/2-width/2,width,width,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
        }finally{GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,previous);}
        var values=new int[width*width];
        for(int i=0;i<values.length;i++)values[i]=((pixels.get(i*4)&255)+(pixels.get(i*4+1)&255)+(pixels.get(i*4+2)&255))/3;
        Arrays.sort(values);return values[values.length/2];
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.clientMeshLightSmoke")||event.phase!=TickEvent.Phase.END||stage<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        if(ticks>400)throw new IllegalStateException("路面光照测试超时，阶段 "+stage+"; "+pendingState());
        if(stage==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            mc.options.hideGui=true;mc.options.renderDistance().set(7);mc.options.fov().set(55);
            var name="SR-RoadLight-"+UUID.randomUUID();
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(stage==1&&mc.player!=null&&mc.screen==null&&ticks>30){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();server.execute(()->install(server.getPlayerList().getPlayer(id)));next();
        }else if(stage==2&&ticks>65&&settled()){
            sun=medianBrightness(mc);sunnyMeshes=meshSnapshot();light(mc,1);next();
        }else if(stage==3&&ticks>30&&mc.level.getBrightness(LightLayer.SKY,SAMPLE)==1&&settled()){
            dark=medianBrightness(mc);darkMeshes=meshSnapshot();verifyReuse(sunnyMeshes,darkMeshes,"sun -> dark");
            CityEditor.clearMeshes();next();
        }else if(stage==4&&ticks>10&&settled()){
            if(dark>sun-20||Math.abs(dark-medianBrightness(mc))>2)throw new IllegalStateException("光照变暗后缓存路面颜色未更新");
            restoreStartMeshes=meshSnapshot();light(mc,15);next();
        }else if(stage==5&&ticks>30&&mc.level.getBrightness(LightLayer.SKY,SAMPLE)==15&&settled()){
            restored=medianBrightness(mc);restoredMeshes=meshSnapshot();verifyReuse(restoreStartMeshes,restoredMeshes,"dark -> sun");
            CityEditor.clearMeshes();next();
        }else if(stage==6&&ticks>10&&settled()){
            if(Math.abs(sun-restored)>2||Math.abs(restored-medianBrightness(mc))>2)throw new IllegalStateException("日光恢复后缓存路面仍黑");
            String result="PASS natural road brightness "+sun+" -> "+dark+" -> "+restored+"; matches forced rebuild in both states"
                    +"\nfixture="+(ORDINARY_FIXTURE?"ORDINARY o2_yellow":"RAMP r1")
                    +"\nasync settlement=stream and region work complete; surface and markings uploaded; light revisions consumed; 4 rendered frames"
                    +"\nlight-reuse verification required="+Boolean.getBoolean("sr.verifyLightReuse")
                    +"\nsun -> dark: "+reuseResult(sunnyMeshes,darkMeshes)
                    +"\ndark -> sun: "+reuseResult(restoreStartMeshes,restoredMeshes)+"\n";
            Files.writeString(Path.of("road-light-packet-result.txt"),result);System.out.println(result);stage=-1;mc.stop();
        }
    }
}
