package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.multiplayer.ClientLevel;

/** A region replacement crosses the thread boundary only as immutable road and
 * material values, then sealed CPU buffers. Level reads and GL stay on the client.
 * Old buffers remain drawable until the entire replacement is ready. */
final class RegionWork {
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"SplineRoads-road-vertices");thread.setDaemon(true);return thread;
    });
    // Native BufferBuilder storage is retained until GL has consumed it. Bound
    // that ownership window, rather than letting the worker outrun the uploader.
    private static final Semaphore BUFFER_SLOTS=new Semaphore(2);
    private static final java.util.concurrent.atomic.AtomicLong WORK_NANOS=new java.util.concurrent.atomic.AtomicLong();
    static long workerNanos(){return WORK_NANOS.get();}
    private static <T>FutureTask<T> task(Callable<T> work){return new FutureTask<>(()->{
        long started=System.nanoTime();try{return work.call();}finally{WORK_NANOS.addAndGet(System.nanoTime()-started);}
    });}
    record Built(RoadMesh surface,RoadMesh paint,long nanos){}
    final long revision;
    final boolean surfaceNeeded,paintNeeded,interchange;
    final PavementLighting.Samples lighting;
    final PavementExposure.Samples exposure;
    private final AtomicBoolean stop=new AtomicBoolean();
    private final Iterator<CityEditor.Surface> members;
    private final List<CityEditor.RenderRoad> captured=new ArrayList<>();
    private List<CityEditor.RenderRoad> inputs;
    private FutureTask<List<CityEditor.MaterialKey>> materials;
    private Iterator<CityEditor.MaterialKey> unresolved;
    private final Map<CityEditor.MaterialKey,CityEditor.Appearance> appearances=new HashMap<>();
    private FutureTask<Built> vertices;
    private Built built;
    private boolean transferred,closed,bufferSlot;

    RegionWork(Collection<CityEditor.Surface> members,long revision,boolean surfaceNeeded,boolean paintNeeded,
            PavementLighting.Samples previousLighting){
        this.members=members.iterator();this.revision=revision;this.surfaceNeeded=surfaceNeeded;this.paintNeeded=paintNeeded;
        interchange=members.stream().anyMatch(surface->surface.segment().edge().interchange()!=null);
        lighting=new PavementLighting.Samples();
        exposure=surfaceNeeded?new PavementExposure.Samples():null;
    }
    /** A second pass can finish ready work or refill a freed slot in this frame.
     * Never wait for the worker, nor spin on the two native buffer permits. */
    boolean readyToResume(){
        if(!interchange||stop.get())return false;
        if(inputs==null)return true;
        if(materials!=null)return materials.isDone();
        if(vertices!=null)return vertices.isDone();
        return unresolved.hasNext()||BUFFER_SLOTS.availablePermits()>0;
    }
    boolean ownsUploadSlot(){return interchange&&bufferSlot;}
    boolean advance(ClientLevel level,long deadline){
        if(stop.get())return false;
        if(inputs==null){
            int count=0;
            while(members.hasNext()&&count<4&&(count==0||System.nanoTime()<deadline)){
                var surface=members.next();captured.add(surfaceNeeded?CityEditor.captureRoad(surface,level):new CityEditor.RenderRoad(surface.streamedRoad(),List.of()));count++;
            }
            if(members.hasNext())return false;
            inputs=List.copyOf(captured);captured.clear();
            var snapshot=inputs;var cancellation=stop;
            materials=task(()->CityEditor.materialKeys(snapshot,cancellation::get));WORKER.execute(materials);
            return false;
        }
        if(unresolved==null&&vertices==null){
            if(!materials.isDone())return false;
            unresolved=result(materials).iterator();materials=null;
        }
        if(vertices==null){
            int count=0;
            while(unresolved.hasNext()&&count<16&&(count==0||System.nanoTime()<deadline)){
                var key=unresolved.next();appearances.put(key,CityEditor.resolveMaterial(key));count++;
            }
            if(unresolved.hasNext())return false;
            if(!BUFFER_SLOTS.tryAcquire())return false;
            bufferSlot=true;
            var capturedMaterials=Map.copyOf(appearances);var types=CityEditor.materialTypes(capturedMaterials.values());
            var snapshot=inputs;var cancellation=stop;boolean surface=surfaceNeeded,paint=paintNeeded;
            vertices=task(()->emit(snapshot,capturedMaterials,types,cancellation,surface,paint));WORKER.execute(vertices);
            unresolved=null;return false;
        }
        if(built==null){
            if(!vertices.isDone())return false;
            built=result(vertices);
        }
        long started=System.nanoTime();
        try{
            boolean surfaceReady=built.surface()==null||built.surface().uploadComplete();
            if(built.surface()!=null&&!built.surface().advanceUpload(level,lighting,deadline))return false;
            // Once the surface was ready before this call, paint owns its
            // guaranteed first step even if culling spent the frame budget.
            return built.paint()==null||(surfaceReady||System.nanoTime()<deadline)&&built.paint().advanceUpload(level,lighting,deadline);
        }finally{
            long elapsed=System.nanoTime()-started;CityEditor.regionUploadNanos+=elapsed;CityEditor.regionUploadMaxNanos=Math.max(CityEditor.regionUploadMaxNanos,elapsed);
        }
    }
    private static Built emit(List<CityEditor.RenderRoad> roads,Map<CityEditor.MaterialKey,CityEditor.Appearance> appearances,
            Map<net.minecraft.resources.ResourceLocation,net.minecraft.client.renderer.RenderType> types,AtomicBoolean stop,
            boolean surfaceNeeded,boolean paintNeeded){
        long started=System.nanoTime();var first=roads.get(0).road().full().stations().get(0).center();
        var surface=surfaceNeeded?RoadMesh.background(first,stop::get):null;
        var paint=paintNeeded?RoadMesh.background(first,stop::get):null;
        CityEditor.backgroundAppearances(appearances);RoadMesh.backgroundTypes(types);
        try{
            for(var road:roads){if(stop.get())throw new CancellationException();CityEditor.emitRoad(road,surface,paint);}
            if(surface!=null)surface.seal();if(paint!=null)paint.seal();
            if(stop.get())throw new CancellationException();
            return new Built(surface,paint,System.nanoTime()-started);
        }catch(RuntimeException failure){if(surface!=null)surface.close();if(paint!=null)paint.close();throw failure;}
        finally{RoadMesh.backgroundTypes(null);CityEditor.backgroundAppearances(null);}
    }
    Built take(){transferred=true;releaseSlot();return built;}
    private void releaseSlot(){if(bufferSlot){bufferSlot=false;BUFFER_SLOTS.release();}}
    void cancel(){stop.set(true);}
    /** Returns false only while a cancelled CPU task still owns its buffers. */
    boolean release(){
        if(closed)return true;stop.set(true);
        if(vertices!=null&&!vertices.isDone())return false;
        if(built==null&&vertices!=null){
            try{built=result(vertices);}catch(CancellationException expected){}
        }
        if(!transferred){
            if(built!=null){if(built.surface()!=null)built.surface().close();if(built.paint()!=null)built.paint().close();}
            lighting.close();if(exposure!=null)exposure.close();
        }
        releaseSlot();closed=true;return true;
    }
    private static <T>T result(FutureTask<T> task){
        try{return task.get();}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
        catch(ExecutionException failure){
            if(failure.getCause() instanceof CancellationException cancelled)throw cancelled;
            throw new IllegalStateException("道路后台网格生成失败",failure.getCause());
        }
    }
}
