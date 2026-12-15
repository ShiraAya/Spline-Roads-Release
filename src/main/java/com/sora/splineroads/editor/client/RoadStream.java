package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.SpatialRoads;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.nbt.CompoundTag;

/** Ordered client road actor. Packets transfer their private NBT value; decoding,
 * topology, mouth clipping, fixtures and renderer memberships never run in a
 * packet callback. The worker owns its index for its entire lifetime. */
final class RoadStream implements AutoCloseable {
    private static final int PACKETS_PER_BATCH=96;
    private record Update(UUID id,CompoundTag data,long version){}
    private record Prior(Map<UUID,CityEditor.Surface> surfaces,Map<Long,CityEditor.Region> regions,SpatialRoads.ClientTopology topology){}
    record Snapshot(SpatialRoads index,Map<UUID,CityEditor.Surface> surfaces,
            Map<Long,CityEditor.Region> regions,List<CityEditor.Region> interchanges,Set<CityEditor.Surface> dynamic,
            StaticVisibilityIndex<CityEditor.Region> visibility,List<CityEditor.Surface> retiredSurfaces,
            List<CityEditor.Region> retiredRegions,List<CityEditor.Region> replacements,int updates,long nanos){}
    private final Executor worker;
    private final ExecutorService ownedWorker;
    private final java.util.concurrent.atomic.AtomicLong elapsedWorker=new java.util.concurrent.atomic.AtomicLong();
    RoadStream(){this(Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"SplineRoads-road-stream");thread.setDaemon(true);return thread;
    }),true);}
    RoadStream(Executor executor){this(executor,false);}
    private RoadStream(Executor executor,boolean owned){worker=executor;ownedWorker=owned?(ExecutorService)executor:null;}
    // Only the client thread reads or changes the queue/future/published fields.
    private final LinkedHashMap<UUID,Update> pending=new LinkedHashMap<>();
    // Authoritative IDs entering the worker, including any unfinished batch.
    // Historical IDs must not cancel unrelated work on every return flight.
    private final Set<UUID> issued=new HashSet<>();
    private final Set<UUID> removing=new HashSet<>();
    private FutureTask<Snapshot> running;
    private AtomicBoolean cancelled;
    private Snapshot published;
    private boolean closed;
    private int inFlight;
    long cancelledBatches,workerNanos;
    // Only the single worker touches the authored state and version map.
    private SpatialRoads working;
    private final Map<UUID,Long> versions=new HashMap<>();

    void surface(CompoundTag value,long version){
        if(closed)return;
        UUID id=value.getUUID("Id");
        if(cancelled!=null&&(issued.contains(id)||removing.contains(id)))cancelled.set(true);
        pending.put(id,new Update(id,value,version));
    }
    void remove(UUID id){
        if(closed)return;
        if(cancelled!=null&&issued.contains(id))cancelled.set(true);
        pending.put(id,new Update(id,null,0));
    }
    int pending(){return pending.size()+inFlight;}

    /** Constant-time result hand-off. Retired GL objects are released separately
     * under the renderer's deadline, never by the worker. */
    Snapshot poll(){
        if(closed)return null;
        Snapshot ready=null;
        if(running!=null&&running.isDone()){
            try{
                var result=running.get();
                if(!cancelled.get()){published=result;ready=result;}else cancelledBatches++;
            }catch(CancellationException cancelledWork){cancelledBatches++;}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
            catch(ExecutionException failure){
                if(failure.getCause() instanceof CancellationException)cancelledBatches++;
                else throw new IllegalStateException("道路后台加载失败",failure.getCause());
            }
            running=null;cancelled=null;inFlight=0;removing.clear();
        }
        if(running==null&&!pending.isEmpty()){
            var batch=new ArrayList<Update>(Math.min(PACKETS_PER_BATCH,pending.size()));
            for(var it=pending.values().iterator();it.hasNext()&&batch.size()<PACKETS_PER_BATCH;){
                var update=it.next();batch.add(update);it.remove();
                if(update.data()==null){issued.remove(update.id());removing.add(update.id());}
                else issued.add(update.id());
            }
            var prior=published==null?null:new Prior(published.surfaces(),published.regions(),published.index().clientTopology());
            var stop=new AtomicBoolean();cancelled=stop;inFlight=batch.size();
            running=new FutureTask<>(()->{
                long started=System.nanoTime();try{return prepare(batch,prior,stop);}finally{elapsedWorker.addAndGet(System.nanoTime()-started);}
            });worker.execute(running);
        }
        workerNanos=elapsedWorker.get();
        return ready;
    }
    private Snapshot prepare(List<Update> batch,Prior prior,AtomicBoolean stop){
        long started=System.nanoTime();
        if(working==null)working=new SpatialRoads();
        // Finish each authoritative update before honoring cancellation. A
        // cancelled freeze may be discarded; authored state must not lose it.
        var segments=new ArrayList<com.sora.splineroads.graph.RoadGraph.Segment>();
        var removed=new ArrayList<UUID>();
        for(var update:batch){
            if(update.data()==null){removed.add(update.id());versions.remove(update.id());}
            else{
                var segment=GraphStorage.readSegment(update.data());
                if(!segment.edge().id().equals(update.id()))throw new IllegalArgumentException("道路包 ID 不一致");
                segments.add(segment);versions.put(update.id(),update.version());
            }
        }
        working.applyClientBatch(removed,segments);
        if(stop.get())throw new CancellationException();
        var index=working.prepareClientSnapshot(stop::get,prior==null?null:prior.topology());
        var surfaces=new HashMap<UUID,CityEditor.Surface>();var dynamic=new LinkedHashSet<CityEditor.Surface>();
        var regionMembers=new HashMap<Long,Map<UUID,CityEditor.Surface>>();
        var oldSurfaces=prior==null?Map.<UUID,CityEditor.Surface>of():prior.surfaces();
        for(var entry:index.clientRoads().entrySet()){
            if(stop.get())throw new CancellationException();
            var id=entry.getKey();var road=entry.getValue();var old=oldSurfaces.get(id);
            long version=versions.getOrDefault(id,0L);
            var surface=old!=null&&old.version()==version&&old.streamedRoad()==road?old:
                    new CityEditor.Surface(road.segment(),road.full(),version);
            if(surface!=old)surface.prepared(road);
            surfaces.put(id,surface);
            if(!surface.signals.isEmpty()||!surface.signs.isEmpty())dynamic.add(surface);
            regionMembers.computeIfAbsent(CityEditor.regionKey(surface),key->new LinkedHashMap<>()).put(id,surface);
        }
        var regions=new HashMap<Long,CityEditor.Region>();var replacements=new ArrayList<CityEditor.Region>();
        var oldRegions=prior==null?Map.<Long,CityEditor.Region>of():prior.regions();
        for(var entry:regionMembers.entrySet()){
            if(stop.get())throw new CancellationException();
            var old=oldRegions.get(entry.getKey());
            if(old!=null&&old.members.equals(entry.getValue()))regions.put(entry.getKey(),old);
            else{
                var region=new CityEditor.Region(entry.getValue());region.previous=old;replacements.add(region);
                regions.put(entry.getKey(),region);
            }
        }
        var removedSurfaces=new ArrayList<CityEditor.Surface>();
        for(var entry:oldSurfaces.entrySet())if(surfaces.get(entry.getKey())!=entry.getValue())removedSurfaces.add(entry.getValue());
        var removedRegions=new ArrayList<CityEditor.Region>();
        for(var entry:oldRegions.entrySet())if(!regions.containsKey(entry.getKey()))removedRegions.add(entry.getValue());
        var visibility=new StaticVisibilityIndex<CityEditor.Region>();visibility.prepare(regions.values(),region->region.bounds);
        if(stop.get())throw new CancellationException();
        var interchanges=regions.values().stream().filter(r->r.members.values().stream()
                .anyMatch(s->s.segment().edge().interchange()!=null)).toList();
        return new Snapshot(index,Map.copyOf(surfaces),Map.copyOf(regions),interchanges,Set.copyOf(dynamic),visibility,
                List.copyOf(removedSurfaces),List.copyOf(removedRegions),List.copyOf(replacements),batch.size(),System.nanoTime()-started);
    }
    @Override public void close(){
        closed=true;pending.clear();issued.clear();removing.clear();
        if(cancelled!=null)cancelled.set(true);
        if(running!=null)running.cancel(false);
        if(ownedWorker!=null)ownedWorker.shutdown();
    }
}
