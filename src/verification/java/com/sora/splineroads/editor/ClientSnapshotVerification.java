package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Ownership and deletion guards for worker-built client topology snapshots.
 * Native movement/GL throughput is measured separately in PerformanceClientSmoke. */
public final class ClientSnapshotVerification {
    private static int checks;
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    @SuppressWarnings("unchecked") private static <T>T field(Object owner,String name){
        try{var member=owner.getClass().getDeclaredField(name);member.setAccessible(true);return (T)member.get(owner);}
        catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static RoadGraph.Segment road(int id,double x){
        var a=new RoadGraph.Node(new UUID(2501,id*2),new Point3(x,80,0));
        var b=new RoadGraph.Node(new UUID(2501,id*2+1),new Point3(x+40,80,8));var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(2502,id),new UUID(2503,0),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.ELEVATED));
    }
    private static void immutableProducts(){
        try(var working=new SpatialRoads()){
            var a=road(1,0);var b=road(2,256);working.installAll(List.of(a,b));
            var first=working.prepareClientSnapshot(()->false);
            for(var entry:first.clientRoads().entrySet()){
                var id=entry.getKey();var ready=entry.getValue();var source=working.get(id);
                require(ready.segment().equals(source.segment()),"Client snapshot changed authored road data");
                require(ready.path().equals(working.ribbon(id))&&ready.decks().equals(working.solid(id)),"Client snapshot changed complete pavement/collision geometry");
                require(ready.fixtures().equals(working.fixtures(id))&&ready.crossings().equals(working.slowCrossings(id)),"Prepared client omitted fixtures or crossings");
                require(ready.paint().equals(RoadPaint.strips(source.segment(),source.ribbon(),working.ribbon(id),working.railApproaches(source.segment(),working.ribbon(id)).windows())),"Prepared client changed paint");
            }
            var bReady=first.clientRoads().get(b.edge().id());working.remove(a.edge().id());
            var second=working.prepareClientSnapshot(()->false,first.clientTopology());
            require(first.clientRoads().size()==2&&first.get(a.edge().id())!=null,"Worker removal mutated an already published topology");
            require(second.clientRoads().size()==1&&second.get(a.edge().id())==null,"Fresh client snapshot retained a removed road");
            require(second.clientRoads().get(b.edge().id())==bReady,"Unchanged road renderer values lost identity across an unrelated stream update");
            boolean immutable=false;try{first.clientTopology().roads().clear();}catch(UnsupportedOperationException expected){immutable=true;}
            require(immutable,"Published render membership must be immutable");
            boolean cancelled=false;try{working.prepareClientSnapshot(()->true,second.clientTopology());}catch(java.util.concurrent.CancellationException expected){cancelled=true;}
            require(cancelled&&second.clientRoads().size()==1,"Cancelled derivation published or mutated a partial topology");
            first.close();second.close();
        }
    }
    private static void deletionAfterDiscardedSnapshot(){
        try(var working=new SpatialRoads()){
            var a=road(3,-256);var b=road(4,256);var c=road(5,768);working.installAll(List.of(a,b));
            var first=working.prepareClientSnapshot(()->false);first.adoptClient(null);first.initializeVehicles();
            var oldChunks=first.clientTopology().tracking().get(a.edge().id());long oldChunk=oldChunks.iterator().next();
            var mesh=new WorldBoundary.Mesh(0,List.of(),List.of(),Map.of(),Map.of(),oldChunks);
            ClientSnapshotVerification.<Map<UUID,WorldBoundary.Mesh>>field(first,"boundaries").put(a.edge().id(),mesh);
            ClientSnapshotVerification.<Map<UUID,Long>>field(first,"boundaryRenderRevisions").put(a.edge().id(),7L);
            ClientSnapshotVerification.<Map<UUID,Long>>field(first,"boundaryClientRevisions").put(a.edge().id(),7L);
            ClientSnapshotVerification.<Set<UUID>>field(first,"invalidBoundaries").add(a.edge().id());
            first.blockChanged(oldChunk);first.clientChunkChanged(oldChunk);
            var vehicle=first.vehicles;
            ClientSnapshotVerification.<Map<UUID,WorldBoundary.Mesh>>field(vehicle,"surveyed").put(a.edge().id(),mesh);
            var watches=ClientSnapshotVerification.<Map<Long,Map<UUID,WorldBoundary.Mesh>>>field(vehicle,"sources");
            for(long chunk:oldChunks)watches.put(chunk,new HashMap<>(Map.of(a.edge().id(),mesh)));
            working.remove(a.edge().id());
            var discarded=working.prepareClientSnapshot(()->false,first.clientTopology());
            // A completed CPU result can be superseded before the main thread
            // publishes it. The next delta must still compare with `first`.
            working.install(c);var next=working.prepareClientSnapshot(()->false,first.clientTopology());next.adoptClient(first);
            require(next.vehicles==vehicle,"Client hand-off unnecessarily replaced live vehicle observation ownership");
            var dirty=ClientSnapshotVerification.<Set<Long>>field(vehicle,"dirty");
            require(dirty.containsAll(oldChunks),"Deleting the last road in old chunks failed to invalidate existing vehicle tiles");
            require(dirty.containsAll(next.clientTopology().tracking().get(c.edge().id())),"New destination vehicle chunks were not invalidated");
            require(!ClientSnapshotVerification.<Map<UUID,?>>field(vehicle,"surveyed").containsKey(a.edge().id()),"Removed road retained a vehicle terrain survey");
            for(long chunk:oldChunks)require(!watches.containsKey(chunk)||!watches.get(chunk).containsKey(a.edge().id()),"Removed road retained a vehicle terrain watch");
            for(String name:List.of("boundaries","boundaryRenderRevisions","boundaryClientRevisions","renderSnapshots"))
                require(!ClientSnapshotVerification.<Map<UUID,?>>field(next,name).containsKey(a.edge().id()),"Deleted road retained client cache: "+name);
            require(!ClientSnapshotVerification.<Set<UUID>>field(next,"invalidBoundaries").contains(a.edge().id()),"Removed road retained invalid-boundary work");
            for(String name:List.of("actualBlockRevisions","lightRevisions","chunkObservations"))
                require(!ClientSnapshotVerification.<Map<Long,?>>field(next,name).containsKey(oldChunk),"Untracked client chunk retained observations: "+name);
            require(first.clientRoads().containsKey(a.edge().id())&&!next.clientRoads().containsKey(a.edge().id()),"Cache transfer mutated immutable published authored data");
            discarded.close();next.close();first.close();
        }
    }
    private static List<RoadGraph.Segment> connectedFixture(){
        var roads=new ArrayList<RoadGraph.Segment>();var hub=new RoadGraph.Node(new UUID(2600,0),new Point3(0,80,0));
        for(int arm=0;arm<4;arm++){
            double dx=arm==0?1:arm==2?-1:0,dz=arm==1?1:arm==3?-1:0;var previous=hub;
            for(int piece=0;piece<3;piece++){
                var next=new RoadGraph.Node(new UUID(2601+arm,piece),new Point3(dx*(piece+1)*32,80,dz*(piece+1)*32),Map.of(),null,TrafficSignals.NONE,piece<2);
                var curve=RoadCurve.line(previous.position(),next.position());
                var edge=new RoadGraph.Edge(new UUID(2610+arm,piece),new UUID(2620,0),previous.id(),next.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.ELEVATED)
                        .withAlignment(new UUID(2630,arm)).withPaintPhase(piece*32);
                var road=new RoadGraph.Segment(previous,next,edge);
                roads.add(new RoadGraph.Segment(previous,next,edge.withStreetLights(StreetLights.candidates(road,1,1))));previous=next;
            }
        }
        return roads;
    }
    private static void sameTopology(SpatialRoads expected,SpatialRoads actual){
        try(var a=expected.prepareClientSnapshot(()->false);var b=actual.prepareClientSnapshot(()->false)){
            require(a.clientRoads().keySet().equals(b.clientRoads().keySet()),"Batch installation lost or retained an authored road");
            require(a.clientTopology().hubs().equals(b.clientTopology().hubs()),"Batch installation changed final junction faces/signs");
            require(a.clientTopology().tracking().equals(b.clientTopology().tracking()),"Batch installation changed subscribed chunks");
            for(var id:a.clientRoads().keySet()){
                var x=a.clientRoads().get(id);var y=b.clientRoads().get(id);
                require(x.segment().equals(y.segment())&&x.full().equals(y.full())&&x.path().equals(y.path()),"Batch changed authored or connected ribbon "+id);
                require(x.decks().equals(y.decks())&&x.lanes().equals(y.lanes())&&x.opening().equals(y.opening())&&x.gore().equals(y.gore()),"Batch changed collision/lane mouth geometry "+id);
                require(x.fixtures().equals(y.fixtures())&&x.crossings().equals(y.crossings())&&x.paint().equals(y.paint()),"Batch changed road furniture/markings "+id);
            }
        }
    }
    private static void completeBatchTopology(){
        var roads=connectedFixture();
        try(var sequential=new SpatialRoads();var batch=new SpatialRoads()){
            for(var road:roads)sequential.install(road);
            var shuffled=new ArrayList<>(roads);Collections.shuffle(shuffled,new Random(7));batch.installAll(shuffled);sameTopology(sequential,batch);
            // One subscription burst can delete several arms and replace a
            // retained neighbour. Only its final topology should be derived.
            var removed=roads.stream().filter(r->r.edge().id().getMostSignificantBits()>=2612).map(r->r.edge().id()).toList();
            var old=roads.get(2);var end=old.end().moved(old.end().position().add(new Point3(0,0,12)));var curve=RoadCurve.line(old.start().position(),end.position());
            var replacement=new RoadGraph.Segment(old.start(),end,new RoadGraph.Edge(old.edge().id(),old.edge().owner(),old.start().id(),end.id(),curve.out(),curve.in(),old.edge().profile(),5,RoadGraph.Structure.ELEVATED).withAlignment(old.edge().alignment()).withPaintPhase(64));
            for(var id:removed)sequential.remove(id);sequential.install(replacement);
            batch.applyAll(removed,List.of(replacement));sameTopology(sequential,batch);
            sequential.installAll(roads);batch.applyAll(List.of(replacement.edge().id()),roads);sameTopology(sequential,batch);
        }
    }
    private static void segmentedInnerRampBatch(){
        var bands=new ArrayList<CrossSection.Band>();
        for(var lane:List.of("r2","r1","f1","f2"))bands.add(new CrossSection.Band(lane,CrossSection.Kind.MOTOR,
                lane.startsWith("r")?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        var profile=new CrossSection("batch_host",1,bands).withLighting(StreetLights.Config.OFF);
        var ramp=new CrossSection("batch_inner_ramp",1,List.of(new CrossSection.Band("motor",CrossSection.Kind.MOTOR,
                CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP).withLighting(StreetLights.Config.OFF);
        var nodes=new ArrayList<RoadGraph.Node>();
        for(int i=0;i<=10;i++)nodes.add(new RoadGraph.Node(new UUID(2700,i),new Point3(-160+i*32,80,0),Map.of(),null,TrafficSignals.NONE,i>0&&i<10));
        var hosts=new ArrayList<RoadGraph.Segment>();
        for(int i=1;i<nodes.size();i++){
            var a=nodes.get(i-1);var b=nodes.get(i);var line=RoadCurve.line(a.position(),b.position());
            hosts.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(2701,i),new UUID(2702,0),a.id(),b.id(),line.out(),line.in(),profile,5).withAlignment(new UUID(2703,0))));
        }
        var socket=new RoadGraph.Node(new UUID(2710,0),new Point3(0,80,2),Map.of(),
                new RoadGraph.LaneSocket(nodes.get(5).id(),"f1",hosts.get(4).edge().endPort(),hosts.get(5).edge().startPort(),0));
        var middle=new RoadGraph.Node(new UUID(2710,1),new Point3(60,88,2),Map.of(),null,TrafficSignals.NONE,true);
        var end=new RoadGraph.Node(new UUID(2710,2),new Point3(100,88,28));var branchAlignment=new UUID(2712,0);
        var climb=RoadCurve.line(socket.position(),middle.position());
        var bend=new RoadCurve(middle.position(),new Point3(78,88,2),new Point3(88,88,28),end.position());
        var first=new RoadGraph.Segment(socket,middle,new RoadGraph.Edge(new UUID(2711,0),new UUID(2702,0),socket.id(),middle.id(),climb.out(),climb.in(),ramp,5).withAlignment(branchAlignment));
        var last=new RoadGraph.Segment(middle,end,new RoadGraph.Edge(new UUID(2711,1),new UUID(2702,0),middle.id(),end.id(),bend.out(),bend.in(),ramp,5).withAlignment(branchAlignment));
        var branches=new ArrayList<>(RoadJunctions.workSections(first,12,false));branches.addAll(RoadJunctions.workSections(last,12,false));
        require(branches.size()>=8,"Batch fixture must share one inner socket across many ramp work sections");
        var unrelated=road(8,1024);var ordinary=RoadJunctions.workSections(unrelated,5,false);
        var all=new ArrayList<>(hosts);all.addAll(ordinary);all.addAll(branches);
        try(var sequential=new SpatialRoads();var batch=new SpatialRoads()){
            for(var value:all)sequential.install(value);
            var reverse=new ArrayList<>(all);Collections.reverse(reverse);batch.installAll(reverse);
            require(sequential.hasLaneTransfers(hosts.get(0).edge().alignment())&&batch.hasLaneTransfers(hosts.get(0).edge().alignment()),"Batch lost the inner-lane transfer host");
            sameTopology(sequential,batch);
            var removed=branches.stream().map(r->r.edge().id()).toList();
            for(var id:removed)sequential.remove(id);batch.applyAll(removed,List.of());sameTopology(sequential,batch);
            require(!batch.hasLaneTransfers(hosts.get(0).edge().alignment()),"Batch removal retained a stale lane transfer");
            for(var value:branches)sequential.install(value);Collections.reverse(reverse);batch.installAll(reverse);sameTopology(sequential,batch);
        }
    }
    public static int run(){checks=0;immutableProducts();deletionAfterDiscardedSnapshot();completeBatchTopology();segmentedInnerRampBatch();System.out.println("Client snapshot ownership and stale deletion: "+checks+" checks passed");return checks;}
    public static void main(String[] args){run();}
    private ClientSnapshotVerification(){}
}
