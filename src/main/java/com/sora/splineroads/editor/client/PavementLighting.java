package com.sora.splineroads.editor.client;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

/** Road vertices sharing a block also share its packed light during this render pass. */
final class PavementLighting {
    private static final long[] positions = new long[256];
    private static final int[] lights = new int[256];
    private static final Long2LongOpenHashMap previewChunks=new Long2LongOpenHashMap();
    private static final Long2IntOpenHashMap previewUsers=new Long2IntOpenHashMap();
    private static final Long2LongOpenHashMap worldChunks=new Long2LongOpenHashMap();
    private static final Long2IntOpenHashMap worldUsers=new Long2IntOpenHashMap();
    private static long previewRevision;
    private static long worldRevision;
    private static double shiftX,shiftY,shiftZ;

    /** Packed sky and block light at the exact positions used in a baked mesh. */
    static final class Samples {
        record Refresh(Map<Long,Integer> changed,boolean complete){}
        private final Long2ObjectOpenHashMap<Long2IntOpenHashMap> values = new Long2ObjectOpenHashMap<>();
        private final Long2LongOpenHashMap chunks=new Long2LongOpenHashMap();
        private int size;
        private long refreshingChunk,refreshingRevision;
        private it.unimi.dsi.fastutil.objects.ObjectIterator<it.unimi.dsi.fastutil.longs.Long2IntMap.Entry> refreshing;
        private final ArrayDeque<Long> refreshQueue=new ArrayDeque<>();
        final boolean preview;
        Samples(){this(false);}
        Samples(boolean preview){this.preview=preview;}
        private Long2LongOpenHashMap revisions(){return preview?previewChunks:worldChunks;}
        private Long2IntOpenHashMap users(){return preview?previewUsers:worldUsers;}
        private static long chunk(long position){return net.minecraft.world.level.ChunkPos.asLong(BlockPos.getX(position)>>4,BlockPos.getZ(position)>>4);}
        void record(long position,int light) {
            long key=chunk(position);var local=values.get(key);
            if(local==null){local=new Long2IntOpenHashMap();values.put(key,local);}
            if(!local.containsKey(position)){
                // A later paint capture can grow this same table while its
                // lighting scan is suspended. Rehashing invalidates the saved
                // iterator; restart at the back without acknowledging its old
                // revision or postponing other dirty chunks.
                if(refreshing!=null&&refreshingChunk==key){refreshing=null;refreshQueue.addLast(key);}
                size++;
            }
            local.put(position,light);
            if(!chunks.containsKey(key)){
                users().addTo(key,1);var revisions=revisions();
                if(!revisions.containsKey(key))revisions.put(key,preview?previewRevision:worldRevision);
                chunks.put(key,revisions.get(key));
            }
        }
        int size() { return size; }
        boolean contains(long position){var local=values.get(chunk(position));return local!=null&&local.containsKey(position);}
        int value(long position){var local=values.get(chunk(position));return local==null?0:local.get(position);}
        void close(){refreshing=null;refreshQueue.clear();var users=users();var revisions=revisions();var it=chunks.keySet().iterator();while(it.hasNext()){long key=it.nextLong();int remaining=users.get(key)-1;
            if(remaining<=0){users.remove(key);revisions.remove(key);}else users.put(key,remaining);}chunks.clear();values.clear();size=0;}
        boolean dirty(){var revisions=revisions();var it=chunks.long2LongEntrySet().fastIterator();while(it.hasNext()){var e=it.next();if(e.getLongValue()!=revisions.get(e.getLongKey()))return true;}return false;}
        boolean unchanged(ClientLevel level) {
            var pos = new BlockPos.MutableBlockPos();
            return unchangedChangedChunks(key -> {pos.set(key);return read(level,pos,preview);});
        }
        /** A boundary/light packet only checks the contributing samples in its
         * chunk. A large road region no longer rereads every distant lamp. */
        boolean unchangedChangedChunks(java.util.function.LongToIntFunction readLight){
            var revisions=revisions();var pending=chunks.long2LongEntrySet().fastIterator();
            while(pending.hasNext()){
                var observed=pending.next();long key=observed.getLongKey();if(observed.getLongValue()==revisions.get(key))continue;
                var it=values.get(key).long2IntEntrySet().fastIterator();
                while(it.hasNext()){var entry=it.next();if(readLight.applyAsInt(entry.getLongKey())!=entry.getIntValue())return false;}
                observed.setValue(revisions.get(key));
            }
            return true;
        }
        Map<Long,Integer> refresh(ClientLevel level){
            var pos=new BlockPos.MutableBlockPos();return refreshChangedChunks(key->{pos.set(key);return read(level,pos,preview);});
        }
        Refresh refresh(ClientLevel level,long deadline,int maximumReads){
            var pos=new BlockPos.MutableBlockPos();
            return refreshBounded(key->{pos.set(key);return read(level,pos,preview);},deadline,maximumReads,System::nanoTime);
        }
        /** Resume within a dirty chunk. Chunk arrival can dirty thousands of
         * light samples at once; it must not bypass the region frame budget.
         * A packet arriving during a partial scan is acknowledged only at the
         * revision captured at its start, and therefore gets another pass.
         * Finish one round of chunks before revisiting a continuously changing
         * one, so a busy chunk cannot starve its neighbours. */
        Refresh refreshBounded(java.util.function.LongToIntFunction readLight,long deadline,int maximumReads,
                               java.util.function.LongSupplier clock){
            var changed=new LinkedHashMap<Long,Integer>();int reads=0;
            while(reads<maximumReads&&(reads==0||clock.getAsLong()<deadline)){
                if(refreshing==null){
                    var revisions=revisions();
                    if(refreshQueue.isEmpty()){
                        var pending=chunks.long2LongEntrySet().fastIterator();
                        while(pending.hasNext()){
                            var entry=pending.next();long key=entry.getLongKey();
                            if(entry.getLongValue()!=revisions.get(key))refreshQueue.addLast(key);
                        }
                    }
                    if(refreshQueue.isEmpty())return new Refresh(changed.isEmpty()?Map.of():changed,true);
                    while(!refreshQueue.isEmpty()){
                        long key=refreshQueue.removeFirst();
                        if(chunks.get(key)==revisions.get(key))continue;
                        refreshingChunk=key;refreshingRevision=revisions.get(key);
                        refreshing=values.get(key).long2IntEntrySet().fastIterator();break;
                    }
                    if(refreshing==null)continue;
                }
                while(refreshing.hasNext()&&reads<maximumReads&&(reads==0||clock.getAsLong()<deadline)){
                    var entry=refreshing.next();int light=readLight.applyAsInt(entry.getLongKey());reads++;
                    if(light!=entry.getIntValue()){entry.setValue(light);changed.put(entry.getLongKey(),light);}
                }
                if(!refreshing.hasNext()){chunks.put(refreshingChunk,refreshingRevision);refreshing=null;}
            }
            return new Refresh(changed.isEmpty()?Map.of():changed,refreshing==null&&!dirty());
        }
        /** Keep the complete sample cache current and return just the changed
         * packed values, so existing VBO light attributes can be updated in place. */
        Map<Long,Integer> refreshChangedChunks(java.util.function.LongToIntFunction readLight){
            var changed=new LinkedHashMap<Long,Integer>();var revisions=revisions();var pending=chunks.long2LongEntrySet().fastIterator();
            while(pending.hasNext()){
                var observed=pending.next();long key=observed.getLongKey();if(observed.getLongValue()==revisions.get(key))continue;
                var it=values.get(key).long2IntEntrySet().fastIterator();
                while(it.hasNext()){var entry=it.next();int light=readLight.applyAsInt(entry.getLongKey());
                    if(light!=entry.getIntValue()){entry.setValue(light);changed.put(entry.getLongKey(),light);}}
                observed.setValue(revisions.get(key));
            }
            return changed.isEmpty()?Map.of():changed;
        }
        boolean unchanged(java.util.function.LongToIntFunction readLight) {
            for(var local:values.values()){
                var it=local.long2IntEntrySet().fastIterator();
                while(it.hasNext()){var entry=it.next();if(readLight.applyAsInt(entry.getLongKey())!=entry.getIntValue())return false;}
            }
            var revisions=revisions();var changed=chunks.long2LongEntrySet().fastIterator();while(changed.hasNext()){var e=changed.next();e.setValue(revisions.get(e.getLongKey()));}
            return true;
        }
    }
    private static Samples recording;

    static void capture(Samples samples) {
        recording = samples;
        shiftX=shiftY=shiftZ=0;
        // A hit from the previous mesh's cache must still become a sample of this mesh.
        beginFrame();
    }
    static void preview(Samples samples,net.minecraft.world.phys.Vec3 shift){capture(samples);shiftX=shift.x;shiftY=shift.y;shiftZ=shift.z;}
    static void previewChunkChanged(int x,int z){long key=net.minecraft.world.level.ChunkPos.asLong(x,z);if(previewChunks.containsKey(key))previewChunks.put(key,++previewRevision);}
    static void worldChunkChanged(int x,int z){long key=net.minecraft.world.level.ChunkPos.asLong(x,z);if(worldChunks.containsKey(key))worldChunks.put(key,++worldRevision);}
    static void clearPreviews(){previewChunks.clear();previewUsers.clear();previewRevision++;}

    static void beginFrame() {
        Arrays.fill(lights, -1);
    }

    static int sample(ClientLevel level, double x, double y, double z) {
        long key=position(x,y,z,shiftX,shiftY,shiftZ);
        int bx=BlockPos.getX(key),by=BlockPos.getY(key),bz=BlockPos.getZ(key);
        int slot = ((bz & 15) << 4) | (bx & 15);
        if (lights[slot] >= 0 && positions[slot] == key) return lights[slot];

        int light = read(level,new BlockPos(bx, by, bz),recording!=null&&recording.preview);
        if (recording != null) recording.record(key, light);
        positions[slot] = key;
        lights[slot] = light;
        return light;
    }
    /** Worker emission records lookup positions in RoadMesh, and never asks for
     * a ClientLevel. The owning client thread fills those values before upload. */
    static int sample(double x,double y,double z){
        return RoadMesh.backgroundDrawing()?0:sample(net.minecraft.client.Minecraft.getInstance().level,x,y,z);
    }
    static int readWorld(ClientLevel level,long position){return read(level,BlockPos.of(position),false);}
    static long position(double x,double y,double z,double dx,double dy,double dz){return BlockPos.asLong(Mth.floor(x+dx),Mth.floor(y+dy),Mth.floor(z+dz));}
    static boolean relightSlot(int index,int cursor,int count){return count<=2||Math.floorMod(index-cursor,count)<2;}
    /** Unloaded preview space has no light packet yet. Keep block light intact;
     * sky=15 is still dimmed by the world's night/weather lightmap. Known roofs,
     * underground columns and dimensions without a sky retain their real light. */
    static int previewValue(int packed,boolean skyDimension,boolean loaded,boolean openSky){
        if(skyDimension&&net.minecraft.client.renderer.LightTexture.sky(packed)==0&&(!loaded||openSky))
            return net.minecraft.client.renderer.LightTexture.pack(net.minecraft.client.renderer.LightTexture.block(packed),15);
        return packed;
    }
    private static int read(ClientLevel level,BlockPos pos,boolean preview){
        int packed=LevelRenderer.getLightColor(level,pos);if(!preview)return packed;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        boolean exposed=chunk!=null&&pos.getY()>chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,pos.getX()&15,pos.getZ()&15);
        return previewValue(packed,level.dimensionType().hasSkyLight(),chunk!=null,exposed);
    }

    private PavementLighting() {}
}
