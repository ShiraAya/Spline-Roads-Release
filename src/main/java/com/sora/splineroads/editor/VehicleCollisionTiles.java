package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadJunctions;
import it.unimi.dsi.fastutil.ints.*;
import it.unimi.dsi.fastutil.longs.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.shapes.*;

/** Vehicle physics only reads completed local shapes. Road edits and chunk publication own rasterization. */
final class VehicleCollisionTiles {
    private volatile Long2ObjectMap<Int2ObjectMap<VoxelShape>> tiles=Long2ObjectMaps.emptyMap();
    private final com.sora.splineroads.legacy22.WeakIdentityCache<List<RoadEnvelope.Deck>,Buckets> groups=
        new com.sora.splineroads.legacy22.WeakIdentityCache<>(2048,2_000_000,b->b.references);
    private final Thread owner=Thread.currentThread();
    private final LongLinkedOpenHashSet dirty=new LongLinkedOpenHashSet();
    private final LongOpenHashSet unseen=new LongOpenHashSet();
    private final Long2ObjectMap<byte[]> stamps=new Long2ObjectOpenHashMap<>();
    private final Map<UUID,WorldBoundary.Mesh> surveyed=new HashMap<>();
    private final java.util.concurrent.ConcurrentMap<Long,Map<UUID,WorldBoundary.Mesh>> sources=new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> terrainChanges=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Long> chunkChanges=java.util.concurrent.ConcurrentHashMap.newKeySet();
    long builds,diskHits;
    void discover(Collection<Long> chunks){unseen.addAll(chunks);}
    void changed(Collection<Long> chunks){dirty.addAll(chunks);}
    void changed(long chunk){dirty.add(chunk);}
    void forget(long chunk){stamps.remove(chunk);dirty.add(chunk);}
    void chunkChanged(long chunk){
        chunkChanges.add(chunk);
        var watches=sources.get(chunk);if(watches!=null)terrainChanges.addAll(watches.keySet());
    }
    void terrainChanged(BlockPos pos,long chunk){
        var watches=sources.get(chunk);if(watches==null)return;
        var cell=new com.sora.splineroads.graph.Footprint.Cell(pos.getX(),pos.getZ());
        for(var watch:watches.entrySet()){
            var span=watch.getValue().surveyed().get(cell);
            if(span!=null&&pos.getY()>=span.bottom()&&pos.getY()<=span.top())terrainChanges.add(watch.getKey());
        }
    }
    void removeRoad(UUID id){
        var old=surveyed.remove(id);if(old==null)return;
        for(long key:old.surveyedChunks()){
            var map=sources.get(key);map.remove(id);if(map.isEmpty())sources.remove(key);
        }
    }
    private void watch(UUID id,WorldBoundary.Mesh mesh){
        if(surveyed.get(id)==mesh)return;
        removeRoad(id);surveyed.put(id,mesh);
        for(long key:mesh.surveyedChunks())
            sources.computeIfAbsent(key,k->new java.util.concurrent.ConcurrentHashMap<>()).put(id,mesh);
    }
    VoxelShape at(BlockPos p){
        var tile=tiles.get(ChunkPos.asLong(p.getX()>>4,p.getZ()>>4));
        return tile==null?Shapes.empty():tile.getOrDefault(key(p.getX(),p.getY(),p.getZ()),Shapes.empty());
    }
    private static int key(int x,int y,int z){return y<<8|(z&15)<<4|(x&15);}
    /** A teleport or a wheel crossing the warm-up boundary must see the destination on the very first probe. */
    VoxelShape probe(Level level,SpatialRoads roads,BlockPos p){
        long chunk=ChunkPos.asLong(p.getX()>>4,p.getZ()>>4);
        if(Thread.currentThread()==owner){
            boolean newlyLoaded=!chunkChanges.isEmpty()&&chunkChanges.remove(chunk);
            boolean needed=dirty.remove(chunk);
            if(unseen.remove(chunk)||needed||newlyLoaded){
                var batch=new Publication();prepare(level,roads,chunk,batch);batch.publish();
            }
        }
        return at(p);
    }
    /** Publish complete chunks together so concurrent shape readers never see a partially rebuilt tile. */
    private final class Publication {
        private Long2ObjectOpenHashMap<Int2ObjectMap<VoxelShape>> next;
        void put(long chunk,Int2ObjectMap<VoxelShape> tile){
            if(tile==null&&!tiles.containsKey(chunk))return;
            if(next==null)next=new Long2ObjectOpenHashMap<>(tiles);
            if(tile==null)next.remove(chunk);else next.put(chunk,tile);
        }
        void publish(){if(next!=null)tiles=next;}
    }
    void flush(Level level,SpatialRoads roads){flush(level,roads,true);}
    void flush(Level level,SpatialRoads roads,boolean finishAll){
        if(dirty.isEmpty()&&unseen.isEmpty()&&chunkChanges.isEmpty()&&terrainChanges.isEmpty())return;
        var batch=new Publication();
        for(var it=chunkChanges.iterator();it.hasNext();){
            long key=it.next();it.remove();
            if(!level.hasChunk(ChunkPos.getX(key),ChunkPos.getZ(key))){
                stamps.remove(key);unseen.remove(key);dirty.remove(key);batch.put(key,null);
            }else if(!unseen.contains(key)&&(!roads.in(key).isEmpty()||tiles.containsKey(key)))dirty.add(key);
        }
        for(var it=terrainChanges.iterator();it.hasNext();){
            var id=it.next();it.remove();var road=roads.get(id);
            if(road!=null){roads.invalidateBoundary(id);dirty.addAll(road.chunks());}
        }
        if(finishAll){
            while(!dirty.isEmpty())prepare(level,roads,dirty.removeFirstLong(),batch);
        }else if(!dirty.isEmpty()||!unseen.isEmpty()){
            // Unoccupied scenery needs no Vettura raster. Warm the travel corridor of loaded vehicles only.
            var vehicles=ContinuousCollision.trackedVehicles(level);
            if(!vehicles.isEmpty()){
                var nearby=new LongLinkedOpenHashSet();
                for(var vehicle:vehicles){
                    var center=vehicle.chunkPosition();nearby.add(center.toLong());
                    var speed=vehicle.getDeltaMovement();
                    nearby.add(ChunkPos.asLong((int)Math.floor(vehicle.getX()+speed.x*4)>>4,(int)Math.floor(vehicle.getZ()+speed.z*4)>>4));
                }
                for(int radius=1;radius<=2;radius++)for(var vehicle:vehicles){
                    var c=vehicle.chunkPosition();
                    for(int z=-radius;z<=radius;z++)for(int x=-radius;x<=radius;x++)
                        if(Math.abs(x)==radius||Math.abs(z)==radius)nearby.add(ChunkPos.asLong(c.x+x,c.z+z));
                }
                long deadline=System.nanoTime()+2_000_000;
                for(var it=nearby.iterator();it.hasNext();){
                    long chunk=it.nextLong();boolean changed=dirty.remove(chunk);
                    if(!unseen.remove(chunk)&&!changed)continue;
                    prepare(level,roads,chunk,batch);
                    if(System.nanoTime()>=deadline)break;
                }
            }
        }
        batch.publish();
    }
    private void prepare(Level level,SpatialRoads roads,long chunk,Publication batch){
        unseen.remove(chunk);
        var owners=roads.in(chunk);
        if(owners.isEmpty()||!level.hasChunk(ChunkPos.getX(chunk),ChunkPos.getZ(chunk))){
            stamps.remove(chunk);batch.put(chunk,null);return;
        }
        int west=ChunkPos.getX(chunk)<<4,north=ChunkPos.getZ(chunk)<<4;
        var faces=new TreeSet<>(VehicleTileCache.ORDER);
        var hubs=new HashSet<RoadJunctions.Hub>();
        for(var id:owners){
            var g=roads.get(id);
            collect(faces,roads.solid(id),west,north);collect(faces,g.fittings(),west,north);collect(faces,roads.roadsideContacts(id),west,north);
            var boundary=roads.boundary(level,g);watch(id,boundary);collect(faces,boundary.collision(),west,north);
            roads.gatherHubs(g,hubs);
        }
        for(var hub:hubs){
            collect(faces,hub.deck(),west,north);
            for(var board:hub.boards())collect(faces,board.collision(),west,north);
        }
        byte[] stamp=VehicleTileCache.stamp(faces,level);
        if(Arrays.equals(stamps.get(chunk),stamp))return;
        var file=VehicleTileCache.file(level,west>>4,north>>4);
        var prepared=VehicleTileCache.read(file,stamp,level.getMinBuildHeight(),level.getMaxBuildHeight());
        if(prepared==null){
            var raster=new Raster(west,north,level.getMinBuildHeight(),level.getMaxBuildHeight());
            raster.add(faces);prepared=raster.finish(file,stamp);builds++;
        }else diskHits++;
        // The on-disk raster is a reusable broad phase. Apply the current
        // sidewalk limits on both a cold build and a cache hit before publication.
        if(faces.stream().anyMatch(f->f.contact()==RoadEnvelope.Contact.SIDEWALK)){
            for(var cell:prepared.int2ObjectEntrySet()){
                int k=cell.getIntKey();
                cell.setValue(roads.sidewalk(level,west+(k&15),k>>8,north+((k>>4)&15),cell.getValue()));
            }
        }
        batch.put(chunk,prepared);stamps.put(chunk,stamp);
    }
    private static final class Buckets {
        final Long2ObjectMap<List<RoadEnvelope.Deck>> chunks=new Long2ObjectOpenHashMap<>();
        int references;
        Buckets(List<RoadEnvelope.Deck> source){
            for(var f:source){
                var a=f.a();var b=f.b();var c=f.c();
                int left=(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x())))>>4;
                int right=((int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())))-1)>>4;
                int top=(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z())))>>4;
                int bottom=((int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())))-1)>>4;
                for(int z=top;z<=bottom;z++)for(int x=left;x<=right;x++){
                    chunks.computeIfAbsent(ChunkPos.asLong(x,z),k->new ArrayList<>()).add(f);
                    references++;
                }
            }
        }
    }
    private void collect(Set<RoadEnvelope.Deck> output,List<RoadEnvelope.Deck> input,int west,int north){
        if(input.isEmpty())return;
        var nearby=groups.get(input,Buckets::new).chunks.get(ChunkPos.asLong(west>>4,north>>4));
        if(nearby!=null)output.addAll(nearby);
    }
    private static final int UNIT=4096;
    private static final class Raster {
        final int west,north,minY,maxY;
        final Int2ObjectMap<Int2LongOpenHashMap> cells=new Int2ObjectOpenHashMap<>();
        Raster(int west,int north,int minY,int maxY){this.west=west;this.north=north;this.minY=minY;this.maxY=maxY;}
        void add(Collection<RoadEnvelope.Deck> faces){
            for(var f:faces){
                var a=f.a();var b=f.b();var c=f.c();
                int x0=Math.max(west,(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x()))));
                int x1=Math.min(west+16,(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x()))));
                int z0=Math.max(north,(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z()))));
                int z1=Math.min(north+16,(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z()))));
                if(x0>=x1||z0>=z1)continue;
                var plane=new Plane(f);
                if(Math.abs(plane.area)<1e-12)continue;
                for(int z=z0;z<z1;z++)for(int x=x0;x<x1;x++){
                    int coverage=plane.coverage(x,z,1);
                    if(coverage<0)continue;
                    if(plane.flat&&coverage>0){
                        put(x,z,a.y()-plane.depth,a.y(),-1L);continue;
                    }
                    int step=plane.flat?2:1;
                    for(int iz=0;iz<8;iz+=step)for(int ix=0;ix<8;ix+=step){
                        double sx=x+ix/8.,sz=z+iz/8.,size=step/8.;
                        // The chunk loop already clipped the large cell to the triangle AABB.
                        if(sx>=plane.maxX||sx+size<=plane.minX||sz>=plane.maxZ||sz+size<=plane.minZ)continue;
                        int inside=coverage>0?1:plane.coverage(sx,sz,size);
                        if(inside<0)continue;
                        double lo,hi;
                        if(plane.flat){lo=a.y();hi=lo;}
                        else if(inside>0){
                            double center=a.y()+(sx+size*.5-a.x())*plane.slopeX+(sz+size*.5-a.z())*plane.slopeZ;
                            double span=size*.5*(Math.abs(plane.slopeX)+Math.abs(plane.slopeZ));
                            lo=center-span;hi=center+span;
                        }else{
                            var range=f.heights(sx,sz,sx+size,sz+size);if(range==null)continue;
                            lo=range[0];hi=range[1];
                        }
                        long mask=(step==1?1L:0x303L)<<(iz*8+ix);
                        put(x,z,lo-plane.depth,hi,mask);
                    }
                }
            }
        }
        void put(int x,int z,double bottom,double top,long mask){
            long low=Math.round(bottom*UNIT),high=Math.round(top*UNIT);
            if(high<=low)low=high-1;
            int first=Math.max(minY,(int)Math.floorDiv(low,UNIT)),last=Math.min(maxY-1,(int)Math.floorDiv(high-1,UNIT));
            for(int y=first;y<=last;y++){
                int lo=(int)Math.max(0,low-(long)y*UNIT),hi=(int)Math.min(UNIT,high-(long)y*UNIT);
                var layers=cells.computeIfAbsent(key(x,y,z),k->new Int2LongOpenHashMap(2));
                int interval=lo<<13|hi;layers.put(interval,layers.get(interval)|mask);
            }
        }
        Int2ObjectMap<VoxelShape> finish(java.nio.file.Path file,byte[] stamp){
            var result=new Int2ObjectOpenHashMap<VoxelShape>(cells.size());
            var shared=new HashMap<IntArrayList,Integer>();
            var palette=new ArrayList<int[]>();var shapes=new ArrayList<VoxelShape>();
            var ids=new Int2IntOpenHashMap(cells.size());
            for(var cell:cells.int2ObjectEntrySet()){
                var boxes=new IntArrayList();
                for(var interval:cell.getValue().int2LongEntrySet()){
                    long mask=interval.getLongValue();int lo=interval.getIntKey()>>13,hi=interval.getIntKey()&8191;
                    while(mask!=0){
                        int bit=Long.numberOfTrailingZeros(mask),x=bit%8,z=bit/8;
                        int width=Math.min(8-x,Long.numberOfTrailingZeros(~(mask>>>bit)));
                        long row=(1L<<width)-1,band=row<<bit;mask&=~band;
                        int end=z+1;
                        while(end<8&&(mask&(band<<8))==(band<<8)){band<<=8;mask&=~band;end++;}
                        boxes.add(x*512);boxes.add(lo);boxes.add(z*512);
                        boxes.add((x+width)*512);boxes.add(hi);boxes.add(end*512);
                    }
                }
                int id=shared.computeIfAbsent(boxes,b->{
                    var encoded=b.toIntArray();int next=palette.size();
                    palette.add(encoded);shapes.add(RoadCollisionBlocks.preparedShape(encoded));return next;
                });
                result.put(cell.getIntKey(),shapes.get(id));ids.put(cell.getIntKey(),id);
            }
            VehicleTileCache.write(file,stamp,palette,ids);
            return result;
        }
    }
    private static final class Plane {
        final double[] edgeX=new double[3],edgeZ=new double[3],px=new double[3],pz=new double[3];
        final double area,slopeX,slopeZ,minX,maxX,minZ,maxZ,depth;
        final boolean flat;
        Plane(RoadEnvelope.Deck f){
            var a=f.a();var b=f.b();var c=f.c();
            double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z();
            area=bx*cz-bz*cx;
            slopeX=((b.y()-a.y())*cz-(c.y()-a.y())*bz)/area;
            slopeZ=(bx*(c.y()-a.y())-cx*(b.y()-a.y()))/area;
            var vertices=List.of(a,b,c);double sign=Math.signum(area);
            for(int i=0;i<3;i++){
                var p=vertices.get(i);var q=vertices.get((i+1)%3);
                px[i]=p.x();pz[i]=p.z();edgeX[i]=(p.z()-q.z())*sign;edgeZ[i]=(q.x()-p.x())*sign;
            }
            minX=Math.min(a.x(),Math.min(b.x(),c.x()));maxX=Math.max(a.x(),Math.max(b.x(),c.x()));
            minZ=Math.min(a.z(),Math.min(b.z(),c.z()));maxZ=Math.max(a.z(),Math.max(b.z(),c.z()));
            flat=Math.max(a.y(),Math.max(b.y(),c.y()))-Math.min(a.y(),Math.min(b.y(),c.y()))<1e-9;
            depth=Math.max(1./UNIT,f.thickness());
        }
        // Rectangle separating axes are handled by the AABB test. The three triangle axes remain.
        int coverage(double x,double z,double size){
            double half=size*.5;boolean full=true;
            for(int i=0;i<3;i++){
                double d=(x+half-px[i])*edgeX[i]+(z+half-pz[i])*edgeZ[i];
                double span=half*(Math.abs(edgeX[i])+Math.abs(edgeZ[i]));
                if(d+span<=1e-12)return -1;
                if(d<span)full=false;
            }
            return full?1:0;
        }
    }
}
