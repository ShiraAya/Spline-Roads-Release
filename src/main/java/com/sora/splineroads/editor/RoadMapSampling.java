package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import java.io.*;
import java.lang.ref.SoftReference;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.*;
import java.util.zip.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Xaero reads immutable per-column tiles. A tile's identity is independent of runtime
 * LevelChunk objects. Both cartographic data and each writer's acknowledged version persist. */
public final class RoadMapSampling {
    static final boolean MEASURE=Boolean.getBoolean("sr.mapSamplingQA");
    private static final ConcurrentHashMap<String,LongAdder> counters=new ConcurrentHashMap<>();
    static void count(String key){if(MEASURE)counters.computeIfAbsent(key,k->new LongAdder()).increment();}
    public static String sampleCounts(){return counters.toString();}
    static volatile Scene current;
    static final class Scene {
        final Level level;
        final Path dir;
        final Map<UUID,CartographicMesh> meshes=new HashMap<>();
        private final Map<UUID,Long> stamps=new HashMap<>();
        private final Map<Long,TreeSet<UUID>> owners=new HashMap<>();
        private final Set<Long> dirty=new HashSet<>();
        final ConcurrentHashMap<Long,Generation> published=new ConcurrentHashMap<>();
        final Map<Long,Long> seenWorld=new ConcurrentHashMap<>(),seenMini=new ConcurrentHashMap<>();
        final AtomicBoolean modified=new AtomicBoolean();
        volatile boolean ready;
        private boolean initial=true;
        Scene(Level level,Path dir){
            this.level=level;this.dir=dir;
            try{Files.createDirectories(dir);
                try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(dir.resolve("writers.bin"))))){
                    readSeen(in,seenWorld);readSeen(in,seenMini);
                }
            }catch(IOException missing){seenWorld.clear();seenMini.clear();}
            // Xaero may scan before the manifest and the cached road meshes finish arriving.
            // Let it see the last complete tile immediately, including during that first scan.
            var old=new HashMap<>(seenMini);old.putAll(seenWorld);
            old.forEach((key,stamp)->published.put(key,new Generation(dir,key,stamp,null)));
        }
        void reconciled(){
            if(initial){published.entrySet().removeIf(e->e.getValue().sources==null);initial=false;}
            ready=true;
        }
        private static void readSeen(DataInputStream in,Map<Long,Long> dest)throws IOException{
            int size=in.readInt();if(size<0||size>4000000)throw new IOException();
            for(int i=0;i<size;i++)dest.put(in.readLong(),in.readLong());
        }
        void save(){
            if(!modified.getAndSet(false))return;
            try{atomic(dir.resolve("writers.bin"),out->{
                for(var map:List.of(seenWorld,seenMini)){
                    var copy=new HashMap<>(map);out.writeInt(copy.size());
                    for(var e:copy.entrySet()){out.writeLong(e.getKey());out.writeLong(e.getValue());}
                }
            });}catch(IOException ex){modified.set(true);}
        }
        void change(UUID id,long stamp,CartographicMesh mesh){
            var old=meshes.remove(id);stamps.remove(id);
            if(old!=null)for(long key:old.chunks()){
                var group=owners.get(key);group.remove(id);if(group.isEmpty())owners.remove(key);dirty.add(key);
            }
            if(mesh==null)return;
            meshes.put(id,mesh);stamps.put(id,stamp);
            for(long key:mesh.chunks()){owners.computeIfAbsent(key,k->new TreeSet<>()).add(id);dirty.add(key);}
        }
        void publish(){
            for(long k:dirty){
                var ids=owners.get(k);if(ids==null){published.remove(k);continue;}
                long stamp=0xcbf29ce484222325L;
                var src=new ArrayList<CartographicMesh>(ids.size());
                for(var id:ids){
                    stamp=RoadMapNetwork.mix(RoadMapNetwork.mix(stamp,id.getMostSignificantBits()),id.getLeastSignificantBits());
                    stamp=RoadMapNetwork.mix(stamp,stamps.get(id));src.add(meshes.get(id));
                }
                var old=published.get(k);
                if(old==null||old.stamp!=stamp||old.sources==null)published.put(k,new Generation(dir,k,stamp,List.copyOf(src)));
            }
            dirty.clear();
        }
    }
    @FunctionalInterface interface FileWriter {void write(DataOutputStream out)throws IOException;}
    static void atomic(Path path,FileWriter writer)throws IOException{
        var tmp=Files.createTempFile(path.getParent(),".sr-",".tmp");
        try{
            try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))){writer.write(out);}
            try{Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException ex){Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(tmp);}
    }
    private static final class Generation {
        final Path file;final long key,stamp;final List<CartographicMesh> sources;
        volatile SoftReference<CartographicMesh.Tile> resident=new SoftReference<>(null);
        Generation(Path dir,long key,long stamp,List<CartographicMesh> sources){
            this.key=key;this.stamp=stamp;this.sources=sources;this.file=dir.resolve("t-"+Long.toUnsignedString(key,36)+".dat");
        }
        CartographicMesh.Tile tile(){
            var result=resident.get();if(result!=null)return result;
            synchronized(this){
                result=resident.get();if(result!=null)return result;
                try(var in=new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(file))))){
                    if(in.readLong()==stamp){result=new CartographicMesh.Tile(in);count("mapTileDiskHit");}
                }catch(IOException miss){/* absent or incomplete cache entry */}
                if(result==null){
                    if(sources==null){
                        result=new CartographicMesh.Tile(key,List.of());resident=new SoftReference<>(result);return result;
                    }
                    result=new CartographicMesh.Tile(key,sources);count("mapTileRasterized");
                    var built=result;
                    try{atomic(file,out->{var zip=new DeflaterOutputStream(out);var data=new DataOutputStream(zip);
                        data.writeLong(stamp);built.write(data);zip.finish();});}catch(IOException ignored){}
                }
                resident=new SoftReference<>(result);return result;
            }
        }
    }
    private static Scene scene(LevelChunk c){var view=current;return view!=null&&view.level==c.getLevel()?view:null;}
    private static Generation generation(LevelChunk c){var view=scene(c);return view==null?null:view.published.get(c.getPos().toLong());}
    public static BlockState readWorld(LevelChunk c,BlockPos p){return read(c,p,true);}
    public static BlockState readMini(LevelChunk c,BlockPos p){return read(c,p,false);}
    private static BlockState read(LevelChunk c,BlockPos p,boolean world){
        var scene=scene(c);long key=c.getPos().toLong();var g=scene==null?null:scene.published.get(key);
        if(scene!=null&&(p.getX()&15)==15&&(p.getZ()&15)==15){
            var seen=world?scene.seenWorld:scene.seenMini;
            if(g!=null){if(!Objects.equals(seen.put(key,g.stamp),g.stamp))scene.modified.set(true);}
            else if(scene.ready&&seen.remove(key)!=null)scene.modified.set(true);
        }
        BlockState state = null;
        if (g != null) {
            var tile = g.tile();
            int column = (p.getZ() & 15) * 16 + (p.getX() & 15);
            var overlay = tile.overlay(column);
            if (overlay != null && p.getY() == Math.max(tile.tops[column],
                    c.getHeight(Heightmap.Types.WORLD_SURFACE, p.getX() & 15, p.getZ() & 15))) {
                state = overlay;
                if (MEASURE) count((world ? "world layer " : "mini layer ") + state.getBlock().getDescriptionId());
            } else state = tile.at(p.getX(), p.getY(), p.getZ());
        }
        if(state!=null){if(MEASURE)count((world?"world ":"mini ")+state.getBlock().getDescriptionId());return state;}
        var actual=c.getBlockState(p);
        return RoadCollisionBlocks.isDeck(actual)||actual.is(RoadCollisionBlocks.DRY_LINING.get())?Blocks.AIR.defaultBlockState():actual;
    }
    public static Object worldChunkClean(java.lang.reflect.Field f,Object target)throws IllegalAccessException{return clean(f,target,true);}
    public static Object miniChunkClean(java.lang.reflect.Field f,Object target)throws IllegalAccessException{return clean(f,target,false);}
    private static Object clean(java.lang.reflect.Field f,Object target,boolean world)throws IllegalAccessException{
        Object actual=f.get(target);
        if(!(target instanceof LevelChunk c)||!Boolean.TRUE.equals(actual))return actual;
        var scene=scene(c);if(scene==null||!scene.ready)return actual;
        long key=c.getPos().toLong();var old=(world?scene.seenWorld:scene.seenMini).get(key);var g=scene.published.get(key);
        if(g==null?old!=null:!Objects.equals(old,g.stamp)){count("xaeroInvalidated");return false;}
        return actual;
    }
    public static int xaeroHeight(LevelChunk c,Heightmap.Types type,int x,int z){
        int value=c.getHeight(type,x,z);var g=generation(c);
        return g==null?value:Math.max(value,g.tile().tops[(z&15)*16+(x&15)]);
    }
    public static int xaeroSection(int value,LevelChunk c){var g=generation(c);return g==null?value:Math.max(value,g.tile().highest);}
    private RoadMapSampling(){}
}
