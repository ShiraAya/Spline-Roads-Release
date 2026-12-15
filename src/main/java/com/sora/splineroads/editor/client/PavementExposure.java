package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.Point3;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.client.multiplayer.ClientLevel;
import java.lang.ref.WeakReference;
import java.util.*;

/** Partition a pavement face at changes of overhead cover. Fully exposed or fully
 * covered faces keep their original vertices. Uses the same columns as Forge precipitation. */
final class PavementExposure {
    interface Face { void draw(Point3 a,Point3 b,Point3 c,Point3 d,boolean covered); }
    private static final Map<Long,Tile> tiles=new HashMap<>();
    private static final Map<Long,Long> revisions=new HashMap<>();
    private static final Map<Long,Integer> users=new HashMap<>();
    private static long revision;
    private record Tile(double[] roof,double min,double max,Object source,long roadRevision){}
    private record Observation(Plane plane,int x0,int x1,int z0,int z1,boolean covered){}
    private static final class ChunkSamples {
        WeakReference<Object> source;
        boolean available;
        long revision,roadRevision;
        final List<Observation> observations=new ArrayList<>();
        ChunkSamples(Object source,long revision,long roadRevision){observe(source,revision,roadRevision);}
        boolean current(Object chunk,long revision,long roadRevision){return this.revision==revision&&this.roadRevision==roadRevision&&available==(chunk!=null)&&source.get()==chunk;}
        void observe(Object chunk,long revision,long roadRevision){source=new WeakReference<>(chunk);available=chunk!=null;this.revision=revision;this.roadRevision=roadRevision;}
    }
    /** Shader pavement remembers the homogeneous patches it actually drew.
     * Arriving terrain only changes its geometry if one of those patches gains
     * or loses overhead cover. Empty/flat chunks leave the original VBO intact. */
    static final class Samples {
        private final Map<Long,ChunkSamples> chunks=new HashMap<>();
        private void record(Plane plane,int x0,int x1,int z0,int z1,boolean covered){
            for(int cz=z0>>4;cz<=z1>>4;cz++)for(int cx=x0>>4;cx<=x1>>4;cx++){
                var sample=chunks.computeIfAbsent(ChunkPos.asLong(cx,cz),key->{
                    users.merge(key,1,Integer::sum);revisions.putIfAbsent(key,revision);
                    var tile=tile(ChunkPos.getX(key),ChunkPos.getZ(key));
                    return new ChunkSamples(tile.source(),revisions.get(key),tile.roadRevision());
                });
                sample.observations.add(new Observation(plane,Math.max(x0,cx<<4),Math.min(x1,(cx<<4)+15),
                        Math.max(z0,cz<<4),Math.min(z1,(cz<<4)+15),covered));
            }
        }
        boolean unchanged(ClientLevel level){
            // Vanilla pavement does not partition for shader cover. Do not query
            // road/terrain columns on that normal rendering path.
            if(chunks.isEmpty())return true;
            return unchanged(key->level.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key)),
                    key->ContinuousCollision.roadRainStamp(level,ChunkPos.getX(key),ChunkPos.getZ(key)),
                    sample->exposure(sample.plane(),sample.x0(),sample.x1(),sample.z0(),sample.z1()));
        }
        private boolean unchanged(java.util.function.LongFunction<Object> source,java.util.function.LongUnaryOperator roadStamp,java.util.function.ToIntFunction<Observation> exposure){
            for(var entry:chunks.entrySet()){
                long key=entry.getKey();var sample=entry.getValue();var current=source.apply(key);
                long revision=revisions.get(key),roadRevision=roadStamp.applyAsLong(key);
                if(sample.current(current,revision,roadRevision))continue;
                // A topology update can leave the same LevelChunk loaded. If a
                // tile was already read this frame, discard its old road tops.
                var cached=tiles.get(key);
                if(cached!=null&&(cached.roadRevision()!=roadRevision||cached.source()!=current))tiles.remove(key);
                for(var patch:sample.observations)if(exposure.applyAsInt(patch)!=(patch.covered()?2:1))return false;
                sample.observe(current,revision,roadRevision);
            }
            return true;
        }
        void close(){for(long key:chunks.keySet()){
            int remaining=users.getOrDefault(key,0)-1;
            if(remaining<=0){users.remove(key);revisions.remove(key);}else users.put(key,remaining);
        }chunks.clear();}
    }
    private static Samples recording;
    static void capture(Samples samples){recording=samples;}
    static void chunkChanged(int x,int z){
        long key=ChunkPos.asLong(x,z);if(revisions.containsKey(key))revisions.put(key,++revision);tiles.remove(key);
    }
    static void beginFrame(){tiles.clear();}

    private static Tile tile(int cx,int cz){
        return tiles.computeIfAbsent(ChunkPos.asLong(cx,cz),key->{
            var world=Minecraft.getInstance().level;var chunk=world.getChunkSource().getChunkNow(cx,cz);
            var values=new double[256];double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            long roadRevision=ContinuousCollision.roadRainStamp(world,cx,cz);
            ContinuousCollision.copyRoadRainTops(world,cx,cz,values);
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                // A supporting full block can extend into its own sloped SR deck by
                // a fractional block. Compare its block Y, and compare SR faces at actual Y.
                double block=chunk==null?Double.NEGATIVE_INFINITY:chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z);
                double road=values[z*16+x]-.14;
                double top=Math.max(block,road);values[z*16+x]=top;min=Math.min(min,top);max=Math.max(max,top);
            }
            return new Tile(values,min,max,chunk,roadRevision);
        });
    }
    static void partition(Point3 a,Point3 b,Point3 c,Point3 d,int repeat,Face sink){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),ex=c.x()-a.x(),ez=c.z()-a.z();
        double det=dx*ez-dz*ex;
        if(Math.abs(det)<1e-9){
            if(!c.equals(d))partition(a,c,d,d,repeat,sink);
            return;
        }
        double dy=b.y()-a.y(),ey=c.y()-a.y();
        var plane=new Plane(a,(dy*ez-dz*ey)/det,(dx*ey-dy*ex)/det);
        if(!c.equals(d)&&Math.abs(plane.y(d.x(),d.z())-d.y())>1e-5){
            partition(a,b,c,c,repeat,sink);partition(a,c,d,d,repeat,sink);return;
        }
        split(c.equals(d)?List.of(a,b,c):List.of(a,b,c,d),plane,repeat,sink);
    }
    private record Plane(Point3 origin,double dx,double dz){
        double y(double x,double z){return origin.y()+(x-origin.x())*dx+(z-origin.z())*dz;}
    }
    private static void split(List<Point3> poly,Plane plane,int repeat,Face sink){
        if(poly.size()<3)return;
        double west=Double.POSITIVE_INFINITY,north=west,east=-west,south=east;
        for(var p:poly){
            west=Math.min(west,p.x());east=Math.max(east,p.x());north=Math.min(north,p.z());south=Math.max(south,p.z());
        }
        if(east-west<1e-8||south-north<1e-8)return;
        int x0=(int)Math.floor(west+1e-8),x1=Math.max(x0,(int)Math.ceil(east-1e-8)-1);
        int z0=(int)Math.floor(north+1e-8),z1=Math.max(z0,(int)Math.ceil(south-1e-8)-1);
        // A standalone repeated UV would give terrain shaders the wrong pixel derivatives:
        // their texture size and mip calculations are expressed in block-atlas coordinates.
        int tilesX=repeat==0?0:Math.floorDiv(x1,repeat)-Math.floorDiv(x0,repeat);
        int tilesZ=repeat==0?0:Math.floorDiv(z1,repeat)-Math.floorDiv(z0,repeat);
        boolean tileCut=tilesX!=0||tilesZ!=0;
        int mask=tileCut?3:exposure(plane,x0,x1,z0,z1);
        if(mask!=3){
            boolean covered=mask==2;var a=poly.get(0);
            if(recording!=null)recording.record(plane,x0,x1,z0,z1,covered);
            if(poly.size()==4){sink.draw(a,poly.get(1),poly.get(2),poly.get(3),covered);return;}
            for(int i=2;i<poly.size();i++)sink.draw(a,poly.get(i-1),poly.get(i),poly.get(i),covered);
            return;
        }
        boolean axisX=tileCut?tilesX>=tilesZ:x1-x0>=z1-z0;
        int cut;
        if(tileCut)cut=repeat*(Math.floorDiv(axisX?x0:z0,repeat)+((axisX?tilesX:tilesZ)+1)/2);
        else cut=axisX?x0+(x1-x0+1)/2:z0+(z1-z0+1)/2;
        var near=new ArrayList<Point3>();var far=new ArrayList<Point3>();
        var a=poly.get(poly.size()-1);
        for(var b:poly){
            double u=(axisX?a.x():a.z())-cut,v=(axisX?b.x():b.z())-cut;
            if(u<0&&v>0||u>0&&v<0){
                var p=a.mix(b,u/(u-v));near.add(p);far.add(p);
            }
            if(v<=0)near.add(b);if(v>=0)far.add(b);a=b;
        }
        split(near,plane,repeat,sink);split(far,plane,repeat,sink);
    }
    private static int exposure(Plane plane,int x0,int x1,int z0,int z1){
        int mask=0;
        for(int cz=z0>>4;cz<=z1>>4;cz++)for(int cx=x0>>4;cx<=x1>>4;cx++){
            var tile=tile(cx,cz);
            int x=Math.max(x0,cx<<4),z=Math.max(z0,cz<<4),endX=Math.min(x1,(cx<<4)+15),endZ=Math.min(z1,(cz<<4)+15);
            double lo=plane.y((plane.dx()>=0?x:endX)+.5,(plane.dz()>=0?z:endZ)+.5);
            double hi=plane.y((plane.dx()>=0?endX:x)+.5,(plane.dz()>=0?endZ:z)+.5);
            if(tile.max()<=lo+.001)mask|=1;
            else if(tile.min()>hi+.001)mask|=2;
            else for(int j=z;j<=endZ&&mask!=3;j++)for(int i=x;i<=endX&&mask!=3;i++){
                boolean covered=tile.roof()[(j&15)*16+(i&15)]>plane.y(i+.5,j+.5)+.001;
                mask|=covered?2:1;
            }
            if(mask==3)return mask;
        }
        return mask;
    }
}
