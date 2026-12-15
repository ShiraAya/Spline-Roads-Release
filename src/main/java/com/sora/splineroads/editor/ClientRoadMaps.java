package com.sora.splineroads.editor;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

/** Client-local cache shared by the map writers and the DH vector pass. Cache requests and
 * completed IO are tied to a particular world/session, including during dimension changes. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class ClientRoadMaps {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"SR cartography cache");t.setDaemon(true);return t;});
    private static ClientLevel level;
    private static int radius,frameRadius;
    private static Session session;
    private static boolean xaero(){var mods=ModList.get();return mods.isLoaded("xaeroworldmap")||mods.isLoaded("xaerominimap");}
    static void distantView(int chunks){frameRadius=Math.max(frameRadius,Math.max(16,Math.min(2048,chunks)));}
    private static final class Session{
        final UUID world;
        final RoadMapSampling.Scene scene;
        final Map<UUID,Long> wanted=new HashMap<>();
        final Map<UUID,ByteArrayOutputStream> transfers=new HashMap<>();
        final Set<UUID> requests=new LinkedHashSet<>();
        final Set<UUID> outstanding=new HashSet<>();
        Session(UUID world){
            this.world=world;
            var path=Minecraft.getInstance().gameDirectory.toPath().resolve("splineroads-cache/v"+CartographicMesh.FORMAT).resolve(world.toString());
            scene=new RoadMapSampling.Scene(level,path);RoadMapSampling.current=scene;
        }
        Path file(UUID id){return scene.dir.resolve(id+".mesh");}
        boolean valid(UUID id,long stamp){return session==this&&Objects.equals(wanted.get(id),stamp);}
        void complete(UUID id,long stamp,CartographicMesh mesh){
            if(!valid(id,stamp))return;
            scene.change(id,stamp,mesh);outstanding.remove(id);
            changed(id);
        }
        void read(UUID id,long stamp){
            wanted.put(id,stamp);outstanding.add(id);scene.ready=false;
            var path=file(id);
            IO.execute(()->{
                CartographicMesh mesh=null;
                try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))){
                    if(in.readLong()==stamp){int n=in.readInt();if(n>0&&n<=64*1024*1024){
                        byte[] payload=in.readNBytes(n);if(payload.length==n)mesh=CartographicMesh.decode(payload);
                    }}
                }catch(IOException ignored){}
                var cached=mesh;
                Minecraft.getInstance().execute(()->{
                    if(!valid(id,stamp))return;
                    if(cached==null)requests.add(id);
                    else{RoadMapSampling.count("meshDiskHit");complete(id,stamp,cached);}
                });
            });
        }
        void index(ListTag entries){
            for(int i=0;i<entries.size();i++){
                var t=entries.getCompound(i);var id=t.getUUID("Id");
                if(t.contains("Stamp")){
                    long stamp=t.getLong("Stamp");if(!Objects.equals(wanted.get(id),stamp))read(id,stamp);
                }else{
                    wanted.remove(id);outstanding.remove(id);requests.remove(id);transfers.remove(id);
                    scene.change(id,0,null);changed(id);
                }
            }
        }
        void mesh(CompoundTag t){
            var id=t.getUUID("Id");long stamp=t.getLong("Stamp");if(!valid(id,stamp))return;
            int offset=t.getInt("Offset");
            if(offset==0)transfers.put(id,new ByteArrayOutputStream());
            var buf=transfers.get(id);if(buf==null||buf.size()!=offset)return;
            var bytes=t.getByteArray("Bytes");if((long)buf.size()+bytes.length>64L*1024*1024){transfers.remove(id);return;}
            buf.writeBytes(bytes);if(!t.getBoolean("End"))return;
            transfers.remove(id);byte[] payload=buf.toByteArray();var path=file(id);
            IO.execute(()->{
                try{
                    var decoded=CartographicMesh.decode(payload);
                    try{RoadMapSampling.atomic(path,out->{out.writeLong(stamp);out.writeInt(payload.length);out.write(payload);});}
                    catch(IOException ignored){}
                    Minecraft.getInstance().execute(()->{if(valid(id,stamp)){RoadMapSampling.count("meshNetwork");complete(id,stamp,decoded);}});
                }catch(IOException invalid){com.mojang.logging.LogUtils.getLogger().warn("Could not decode road map geometry {}",id,invalid);}
            });
        }
        void tick(){
            if(!requests.isEmpty()){
                var list=new ListTag();var it=requests.iterator();
                while(it.hasNext()&&list.size()<128){var id=it.next();it.remove();if(wanted.containsKey(id))list.add(net.minecraft.nbt.NbtUtils.createUUID(id));}
                var t=EditorNetwork.message("roadMapWant");t.put("Roads",list);EditorNetwork.send(t);
            }
            if(outstanding.isEmpty()){scene.publish();scene.reconciled();}
            if(level.getGameTime()%200==0&&scene.modified.get())scene.save();
        }
    }
    public static boolean receive(CompoundTag t){
        var op=t.getString("Action");
        if(!op.equals("roadMapIndex")&&!op.equals("roadMapMesh"))return false;
        if(level!=Minecraft.getInstance().level)return true;
        if(op.equals("roadMapIndex")){
            var id=t.getUUID("World");if(session==null||!session.world.equals(id)){if(session!=null)session.scene.save();session=new Session(id);}
            session.index(t.getList("Roads",Tag.TAG_COMPOUND));
        }else if(session!=null)session.mesh(t);
        return true;
    }
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event){
        if(event.phase==TickEvent.Phase.START){
            if(DhVersion.selected()==DhVersion.CURRENT) Dh34RoadPass.beginFrame();
            else if(DhVersion.selected()==DhVersion.LEGACY) FarRoadRenderer.beginFrame();
        }
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        if(mc.level!=level){reset();level=mc.level;}
        if(level==null||mc.player==null||mc.getConnection()==null)return;
        int range=Math.max(xaero()?Math.max(16,mc.options.renderDistance().get()+4):0,frameRadius);
        if(range>radius){radius=range;var t=EditorNetwork.message("roadMapHello");t.putInt("Radius",radius);EditorNetwork.send(t);}
        if(session!=null)session.tick();
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e){
        if(e.getLevel() instanceof ClientLevel departing)Minecraft.getInstance().execute(()->{
            if(level==departing){reset();level=null;}
        });
    }
    private static void reset(){
        RoadMapSampling.current=null;
        if(session!=null)session.scene.save();session=null;radius=0;frameRadius=0;
        if(DhVersion.selected()==DhVersion.CURRENT) Dh34RoadPass.reset();
        else if(DhVersion.selected()==DhVersion.LEGACY) FarRoadRenderer.reset();
    }
    private static void changed(UUID id){
        if(DhVersion.selected()==DhVersion.CURRENT) Dh34RoadPass.changed(id);
        else if(DhVersion.selected()==DhVersion.LEGACY) FarRoadRenderer.changed(id);
    }
    public static boolean farRoadsActive(){
        return switch(DhVersion.selected()){
            case CURRENT -> Dh34RoadPass.active();
            case LEGACY -> FarRoadRenderer.active();
            default -> false;
        };
    }
    private ClientRoadMaps(){}
}
