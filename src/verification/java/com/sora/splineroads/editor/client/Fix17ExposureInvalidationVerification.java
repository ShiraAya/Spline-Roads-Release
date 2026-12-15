package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.*;
import net.minecraft.world.level.ChunkPos;

/** Feed deterministic terrain tiles into the real shader partitioner without an OpenGL/world context. */
public final class Fix17ExposureInvalidationVerification {
    private static int checks;
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    @SuppressWarnings("unchecked")
    private static Map<Long,Object> tiles(){
        try{var field=PavementExposure.class.getDeclaredField("tiles");field.setAccessible(true);return (Map<Long,Object>)field.get(null);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void tile(int x,double height,Object source){
        var values=new double[256];Arrays.fill(values,height);tile(x,values,source,0);
    }
    private static void tile(int x,double[] values,Object source,long roadRevision){
        try{
            var type=Class.forName(PavementExposure.class.getName()+"$Tile");double min=Arrays.stream(values).min().orElseThrow(),max=Arrays.stream(values).max().orElseThrow();
            // The four-argument adapter can run this regression against the
            // frozen previous exposure implementation and expose its stale cover.
            Constructor<?> constructor;Object[] args;
            try{constructor=type.getDeclaredConstructor(double[].class,double.class,double.class,Object.class,long.class);args=new Object[]{values,min,max,source,roadRevision};}
            catch(NoSuchMethodException old){constructor=type.getDeclaredConstructor(double[].class,double.class,double.class,Object.class);args=new Object[]{values,min,max,source};}
            constructor.setAccessible(true);tiles().put(ChunkPos.asLong(x,0),constructor.newInstance(args));
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static int exposure(Object observation){
        try{
            var type=observation.getClass();Object[] values=new Object[5];String[] names={"plane","x0","x1","z0","z1"};
            for(int i=0;i<5;i++){var field=type.getDeclaredMethod(names[i]);field.setAccessible(true);values[i]=field.invoke(observation);}
            var method=PavementExposure.class.getDeclaredMethod("exposure",values[0].getClass(),int.class,int.class,int.class,int.class);method.setAccessible(true);
            return (int)method.invoke(null,values);
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static boolean unchanged(PavementExposure.Samples samples,Map<Long,Object> sources,AtomicInteger reads){
        return unchanged(samples,sources,key->0,reads);
    }
    private static boolean unchanged(PavementExposure.Samples samples,Map<Long,Object> sources,LongUnaryOperator roadStamp,AtomicInteger reads){
        try{
            LongFunction<Object> source=sources::get;ToIntFunction<Object> evaluate=observation->{reads.incrementAndGet();return exposure(observation);};
            Method method;Object[] args;
            try{method=PavementExposure.Samples.class.getDeclaredMethod("unchanged",LongFunction.class,LongUnaryOperator.class,ToIntFunction.class);args=new Object[]{source,roadStamp,evaluate};}
            catch(NoSuchMethodException old){method=PavementExposure.Samples.class.getDeclaredMethod("unchanged",LongFunction.class,ToIntFunction.class);args=new Object[]{source,evaluate};}
            method.setAccessible(true);return (boolean)method.invoke(samples,args);
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static int capture(PavementExposure.Samples samples,double rise){
        var faces=new AtomicInteger();PavementExposure.capture(samples);
        try{PavementExposure.partition(new Point3(1,64,1),new Point3(31,64+rise,1),new Point3(31,64+rise,7),new Point3(1,64,7),0,
                (a,b,c,d,covered)->faces.incrementAndGet());}finally{PavementExposure.capture(null);}
        return faces.get();
    }
    private static RoadGraph.Segment road(int id,Point3 a,Point3 b,RoadGraph.Structure structure){
        var start=new RoadGraph.Node(new UUID(173,id*2),a);var end=new RoadGraph.Node(new UUID(173,id*2+1),b);var curve=RoadCurve.line(a,b);
        var protect=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(new UUID(174,id),new UUID(175,id),start.id(),end.id(),curve.out(),curve.in(),
                CrossSection.TWO_LANE,5,structure,RoadGraph.RailPath.NONE,protect,protect));
    }
    @SuppressWarnings("unchecked") private static Map<Object,SpatialRoads> indices(){
        try{var field=ContinuousCollision.class.getDeclaredField("active");field.setAccessible(true);return (Map<Object,SpatialRoads>)field.get(null);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static long rainStamp(long key){return ContinuousCollision.roadRainStamp(null,ChunkPos.getX(key),ChunkPos.getZ(key));}
    private static void roadTiles(Map<Long,Object> sources){
        for(var entry:sources.entrySet()){
            long key=entry.getKey();int x=ChunkPos.getX(key);var values=new double[256];
            ContinuousCollision.copyRoadRainTops(null,x,0,values);
            for(int i=0;i<values.length;i++)values[i]=Math.max(63,values[i]-.14);
            tile(x,values,entry.getValue(),rainStamp(key));
        }
    }
    private static void light(SpatialRoads index,long key){
        try{var method=SpatialRoads.class.getDeclaredMethod("lightChanged",long.class);method.setAccessible(true);method.invoke(index,key);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    /** Vanilla chunks never change. Real SR topology drives these rain columns. */
    private static void roadTopology(){
        PavementExposure.beginFrame();var sources=Map.of(ChunkPos.asLong(0,0),new Object(),ChunkPos.asLong(1,0),new Object());
        var lower=road(1,new Point3(1,64,4),new Point3(31,64,4),RoadGraph.Structure.GROUND);
        var upper=road(2,new Point3(16,72,-80),new Point3(16,72,80),RoadGraph.Structure.ELEVATED);
        var neighbor=road(3,new Point3(40,64,4),new Point3(70,64,4),RoadGraph.Structure.GROUND);
        var distant=road(4,new Point3(400,64,4),new Point3(430,64,4),RoadGraph.Structure.GROUND);
        require(((int)Math.floor(lower.start().position().z())>>6)!=((int)Math.floor(upper.start().position().z())>>6),"Overhead fixture must belong to a different 64m render region");
        try(var index=new SpatialRoads()){
            var active=indices();var old=active.put(null,index);PavementExposure.Samples samples=null;
            try{
                index.install(lower);long geometry=ContinuousCollision.renderGeometryStamp(null,lower.edge().id());roadTiles(sources);
                samples=new PavementExposure.Samples();require(capture(samples,0)==1,"Lower road must initially have one exposed face");
                var reads=new AtomicInteger();require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()==0,"Stable SR rain inputs must not recheck coverage");
                long key=ChunkPos.asLong(0,0),rain=rainStamp(key);light(index,key);
                require(rainStamp(key)==rain,"Light-only packets must not advance the road rain dependency");
                require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()==0,"Light-only packets must not recheck cover patches");

                index.install(upper);roadTiles(sources);
                require(rainStamp(key)!=rain,"Adding an upper SR road must change actual rain dependencies");
                require(ContinuousCollision.renderGeometryStamp(null,lower.edge().id())==geometry,"Upper road fixture must leave the lower road's own render inputs identical");
                require(!unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()>0,"Adding an SR road above a different region must invalidate stale exposed shader partitions without a chunk event");
                samples.close();samples=new PavementExposure.Samples();require(capture(samples,0)>1,"Actual elevated road must produce a partially covered lower road");
                reads.set(0);require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()==0,"Newly captured SR roof partitions must already be current");

                index.remove(upper.edge().id());roadTiles(sources);
                require(ContinuousCollision.renderGeometryStamp(null,lower.edge().id())==geometry,"Removing the upper road must preserve lower-road render inputs");
                require(!unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()>0,"Removing an SR roof must invalidate stale covered shader partitions without a chunk event");
                samples.close();samples=new PavementExposure.Samples();require(capture(samples,0)==1,"Removing the upper road must restore the original exposed face");

                index.install(neighbor);roadTiles(sources);reads.set(0);
                require(ContinuousCollision.renderGeometryStamp(null,lower.edge().id())==geometry,"Non-covering neighbor must retain lower-road geometry");
                require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()>0,"Changed road dependencies with equal cover labels must acknowledge and retain the mesh");
                reads.set(0);require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()==0,"Acknowledged unchanged road cover must perform no further queries");
                index.install(distant);roadTiles(sources);
                require(unchanged(samples,sources,Fix17ExposureInvalidationVerification::rainStamp,reads)&&reads.get()==0,"Distant road topology must not recheck unaffected cover patches");
                var empty=new PavementExposure.Samples();require(empty.unchanged(null),"Shader-off empty samples must not need any world/rain-column access");empty.close();
            }finally{if(samples!=null)samples.close();if(old==null)active.remove(null);else active.put(null,old);PavementExposure.beginFrame();}
        }
    }
    private static void unloadedAndRoof(){
        PavementExposure.beginFrame();var sources=new HashMap<Long,Object>();Object left=new Object();sources.put(ChunkPos.asLong(0,0),left);
        tile(0,63,left);tile(1,Double.NEGATIVE_INFINITY,null);
        var samples=new PavementExposure.Samples();require(capture(samples,0)==1,"Initially open road must retain its single real partition");
        var reads=new AtomicInteger();require(unchanged(samples,sources,reads)&&reads.get()==0,"Stable chunk identities must perform no coverage queries");
        Object ground=new Object();sources.put(ChunkPos.asLong(1,0),ground);tile(1,63,ground);
        require(unchanged(samples,sources,reads)&&reads.get()==1,"Loading flat ground must inspect only its patch and retain geometry");
        reads.set(0);require(unchanged(samples,sources,reads)&&reads.get()==0,"Unchanged coverage must acknowledge the new chunk identity");
        PavementExposure.chunkChanged(1,0);tile(1,63,ground);
        require(unchanged(samples,sources,reads)&&reads.get()==1,"An unchanged full packet that reuses its LevelChunk must preserve geometry");
        reads.set(0);PavementExposure.chunkChanged(1,0);tile(1,70,ground);
        require(!unchanged(samples,sources,reads)&&reads.get()==1,"A same-object full chunk packet revealing a roof must invalidate the exposed mesh");samples.close();

        samples=new PavementExposure.Samples();require(capture(samples,0)>1,"A partially sheltered road must actually partition at the roof edge");
        reads.set(0);require(unchanged(samples,sources,reads)&&reads.get()==0,"Fresh sheltered partitions must be current");
        sources.remove(ChunkPos.asLong(1,0));tile(1,Double.NEGATIVE_INFINITY,null);
        require(!unchanged(samples,sources,reads),"Unloading a previously observed roof must remove stale covered labels");samples.close();
    }
    private static void slope(){
        PavementExposure.beginFrame();var sources=new HashMap<Long,Object>();Object left=new Object(),right=new Object();
        sources.put(ChunkPos.asLong(0,0),left);sources.put(ChunkPos.asLong(1,0),right);tile(0,66,left);tile(1,66,right);
        var samples=new PavementExposure.Samples();require(capture(samples,4)>1,"Sloped pavement must exercise the true per-column cover transition");
        Object replacement=new Object();sources.put(ChunkPos.asLong(1,0),replacement);tile(1,66,replacement);
        var reads=new AtomicInteger();require(unchanged(samples,sources,reads)&&reads.get()>0,"Replacing a chunk with equivalent sloped coverage must preserve all partitions");
        replacement=new Object();sources.put(ChunkPos.asLong(1,0),replacement);tile(1,70,replacement);
        require(!unchanged(samples,sources,reads),"A higher discovered roof must invalidate the uncovered part of the sloped road");samples.close();PavementExposure.beginFrame();
    }
    public static int run(){checks=0;unloadedAndRoof();slope();roadTopology();System.out.println("Fix17 shader cover invalidation: "+checks+" real-partition checks passed; stable/light-only/distant inputs: 0 cover queries; SR roof add/remove across regions updates cover; equal cover retains geometry");return checks;}
    public static void main(String[] args){run();}
    private Fix17ExposureInvalidationVerification(){}
}
