package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.Executor;

/** Controlled worker ordering verifies publication without timing-dependent sleeps. */
public final class AsyncInterchangeVerification {
    private static int checks;
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static final class Worker implements Executor {
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        public void execute(Runnable task){tasks.add(task);}
        void once(){tasks.removeFirst().run();}
    }
    private static void finish(SpatialRoads client,Worker worker){
        for(int i=0;client.deriving()&&i<12;i++){if(!worker.tasks.isEmpty())worker.once();client.epoch();}
        check(!client.deriving(),"coalesced worker did not converge");
    }
    private static void same(SpatialRoads client,Collection<RoadGraph.Segment> roads){
        var sync=new SpatialRoads();for(var road:roads)sync.install(road);
        for(var road:roads){
            var id=road.edge().id();var path=sync.ribbon(id);var lanes=sync.laneMasks(id);var opening=sync.mouthPaint(id);var gore=sync.goreMasks(id);
            var expected=lanes.isEmpty()&&opening.isEmpty()&&gore.isEmpty()?null:
                    new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,sync.get(id).ribbon(),path,sync.railApproaches(road,path).windows()),lanes,opening,gore);
            var actual=client.preparedSurface(id);
            check(Objects.equals(expected==null?null:expected.quads(),actual==null?null:actual.quads()),"worker faces differ from synchronous geometry for "+id);
            check(client.goreMasks(id).equals(gore),"worker masks differ from synchronous geometry");
            check(client.fixtures(id).equals(sync.fixtures(id)),"worker fixtures differ from synchronous geometry");
            check(client.roadsideContacts(id).equals(sync.roadsideContacts(id)),"worker collision contacts differ from synchronous geometry");
        }
    }
    private static Object columnStamp(SpatialRoads index,long chunk){
        try{var method=SpatialRoads.class.getDeclaredMethod("columnStamp",long.class,Set.class);method.setAccessible(true);return method.invoke(index,chunk,index.in(chunk));}
        catch(ReflectiveOperationException error){throw new AssertionError(error);}
    }
    @SuppressWarnings("unchecked") private static Map<UUID,RampGore.Layout> plans(SpatialRoads index){
        try{var field=SpatialRoads.class.getDeclaredField("interchangeGores");field.setAccessible(true);return (Map<UUID,RampGore.Layout>)field.get(index);}
        catch(ReflectiveOperationException error){throw new AssertionError(error);}
    }
    private static void columnStampPolicy(List<RoadGraph.Segment> all){
        var sync=new SpatialRoads();for(var road:all)sync.install(road);
        var local=all.get(0);var id=local.edge().id();var group=local.edge().interchange().group();
        sync.goreMasks(id);var before=plans(sync).get(group);long chunk=sync.get(id).chunks().iterator().next();
        var remote=all.get(all.size()-1);sync.remove(remote.edge().id());
        check(plans(sync).get(group)==before,"synchronous stamp test did not leave a pending group refresh");
        columnStamp(sync,chunk);
        check(plans(sync).get(group)!=before,"server column stamp skipped pending group geometry before validating local columns");
        var fresh=new SpatialRoads();for(var road:all)if(!road.edge().id().equals(remote.edge().id()))fresh.install(road);
        check(sync.goreMasks(id).equals(fresh.goreMasks(id)),"server column stamp retained stale local masks after a group change");
        var worker=new Worker();var client=new SpatialRoads(worker);for(var road:all)client.install(road);
        columnStamp(client,chunk);
        check(worker.tasks.isEmpty()&&client.derivedBuildNanos()==0&&plans(client).isEmpty(),"client collision/weather stamp executed or scheduled geometry work");
        client.epoch();columnStamp(client,chunk);
        check(worker.tasks.size()==1&&client.derivedBuildNanos()==0,"client column query blocked on its queued geometry worker");
        client.close();sync.close();fresh.close();
    }
    private static RoadGraph.Segment ordinary(Point3 a,Point3 b){
        var from=new RoadGraph.Node(UUID.randomUUID(),a);var to=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(from,to,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),from.id(),to.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5));
    }
    private static void independentGroups(){
        var first=InterchangeLayout.place(InterchangeLayout.Style.STACK,new UUID(0,51),new Point3(0,0,0),0,false).roads().stream().limit(8).toList();
        var second=InterchangeLayout.place(InterchangeLayout.Style.STACK,new UUID(0,52),new Point3(4096,0,4096),0,false).roads().stream().limit(8).toList();
        var worker=new Worker();var client=new SpatialRoads(worker);var current=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var r:first){client.install(r);current.put(r.edge().id(),r);}client.epoch();
        for(var r:second){client.install(r);current.put(r.edge().id(),r);}
        var changed=first.get(0);client.remove(changed.edge().id());current.remove(changed.edge().id());
        worker.once();client.epoch();check(client.derivedDiscarded()==1,"a changed first group published stale data");
        worker.once();client.epoch();check(client.derivedAccepted()==1,"second group was starved by the first group's replacement");
        var remote=ordinary(new Point3(20000,0,20000),new Point3(20040,0,20000));
        client.install(remote);client.epoch();check(!client.derivedClient(remote.edge().id()),"unrelated ordinary road was put in an interchange worker");
        // The first group's latest snapshot is running; an unrelated city road must not supersede it.
        long discarded=client.derivedDiscarded();finish(client,worker);check(client.derivedDiscarded()==discarded,"unrelated city streaming cancelled an interchange job");
        same(client,current.values());client.remove(remote.edge().id());client.epoch();check(!client.deriving(),"unrelated road unload scheduled an interchange rebuild");
        client.close();
    }
    public static int run(){
        checks=0;var all=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,49),new Point3(0,0,0),0,false).roads();
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var road:all)roads.put(road.edge().id(),road);
        var worker=new Worker();var client=new SpatialRoads(worker);
        for(var road:all)client.install(road);client.epoch();
        check(worker.tasks.size()==1,"streamed install batch scheduled more than one worker");
        check(client.derivedAccepted()==0&&client.derivedBuildNanos()==0,"epoch built geometry synchronously");
        for(var road:all){var id=road.edge().id();check(client.preparedSurface(id)==null&&client.goreMasks(id).isEmpty(),"pending result fell back to synchronous clipping");client.fixtures(id);}
        check(client.derivedBuildNanos()==0,"fixtures built a layout on the caller thread");
        finish(client,worker);same(client,all);
        var first=all.get(0);var id=first.edge().id();var oldFaces=client.preparedSurface(id);var oldFixtures=client.fixtures(id);
        long epoch=client.epoch();client.install(first);check(client.epoch()==epoch&&!client.deriving(),"duplicate input scheduled geometry work");
        check(client.preparedSurface(id)==oldFaces&&client.fixtures(id)==oldFixtures,"duplicate input discarded prepared results");
        // Two edits arrive while the first generation is still queued.
        var changed=new RoadGraph.Segment(first.start(),first.end(),first.edge().withPaintPhase(first.edge().paintPhase()+1));
        client.install(changed);roads.put(id,changed);client.epoch();
        check(client.preparedSurface(id)==null,"edited source retained obsolete faces");
        var last=all.get(all.size()-1);client.remove(last.edge().id());roads.remove(last.edge().id());
        var changedAgain=new RoadGraph.Segment(first.start(),first.end(),first.edge().withPaintPhase(first.edge().paintPhase()+2));
        client.install(changedAgain);roads.put(id,changedAgain);client.epoch();
        check(worker.tasks.size()==1&&client.derivedBacklog()<=2,"superseded requests grew an unbounded queue");
        worker.once();client.epoch();
        check(client.derivedDiscarded()==1&&client.derivedAccepted()==1,"stale generation was published");
        check(client.preparedSurface(last.edge().id())==null,"unloaded road resurfaced from stale generation");
        finish(client,worker);same(client,roads.values());
        // Close while a replacement is queued, then allow its cancelled task to run.
        client.install(first);client.epoch();client.close();while(!worker.tasks.isEmpty())worker.once();client.epoch();
        check(!client.deriving()&&client.preparedSurface(id)==null,"closed world published or retained prepared geometry");
        var nextWorker=new Worker();var nextWorld=new SpatialRoads(nextWorker);for(var road:all)nextWorld.install(road);nextWorld.epoch();finish(nextWorld,nextWorker);
        check(nextWorld.derivedAccepted()==1,"new world inherited old generation state");
        // Unload a complete group before its first task finishes.
        var unloadWorker=new Worker();var unloaded=new SpatialRoads(unloadWorker);for(var road:all)unloaded.install(road);unloaded.epoch();
        for(var road:all)unloaded.remove(road.edge().id());unloadWorker.once();unloaded.epoch();
        check(unloaded.empty()&&!unloaded.deriving()&&unloaded.derivedAccepted()==0,"unloaded group was resurrected");
        nextWorld.close();unloaded.close();independentGroups();columnStampPolicy(all);return checks;
    }
    public static void main(String[] args){System.out.println("Async interchange checks="+run());}
    private AsyncInterchangeVerification(){}
}
