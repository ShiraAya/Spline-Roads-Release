package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Compare the former batch flush order with the production deferred access
 * flush on the same actual geometry. The reference calls the unchanged private
 * derivations; no simplified deck, socket or junction implementation is used. */
public final class AccessJoinBatchVerification {
    private static int checks,accessBatches,transferBatches;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    @SuppressWarnings("unchecked") private static <T>T field(Object target,String name)throws Exception{
        var f=target.getClass().getDeclaredField(name);f.setAccessible(true);return (T)f.get(target);
    }
    private static void field(Object target,String name,Object value)throws Exception{
        var f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    @SuppressWarnings("unchecked") private static <T>T call(Object target,String name,Class<?>[] types,Object...args)throws Exception{
        var method=target.getClass().getDeclaredMethod(name,types);method.setAccessible(true);
        try{return (T)method.invoke(target,args);}catch(InvocationTargetException failure){
            if(failure.getCause() instanceof Exception e)throw e;
            if(failure.getCause() instanceof Error e)throw e;
            throw failure;
        }
    }
    private static void node(SpatialRoads index,RoadGraph.Node node)throws Exception{
        call(index,"refreshNode",new Class<?>[]{RoadGraph.Node.class},node);
    }
    /** Verbatim scheduling of finishInstallBatch before access-join deferral.
     * Keep access joins AFTER leaving the batching section in this oracle. */
    private static void legacyFinish(SpatialRoads index)throws Exception{
        int remaining=AccessJoinBatchVerification.<Integer>field(index,"installingBatch")-1;
        field(index,"installingBatch",remaining);if(remaining!=0)return;
        field(index,"batchSocketHosts",new HashMap<UUID,Boolean>());
        try{
            field(index,"installingBatch",1);
            try{
                Map<UUID,Object> pending=field(index,"pendingNodes");var nodes=List.copyOf(pending.values());pending.clear();
                RailApproachIndex railway=field(index,"railApproaches");AtomicLong serial=field(index,"serial");
                for(var item:nodes){
                    RoadGraph.Node n=call(item,"node",new Class<?>[]{});
                    Set<UUID> alignments=call(item,"alignments",new Class<?>[]{});
                    for(var alignment:alignments)railway.junctionChanged(index,index.incident(n.id()),alignment,serial);
                    node(index,n);
                    if(n.curveCut())for(var id:index.incident(n.id())){
                        var arm=RoadJunctions.Arm.at(index.get(id).segment(),n);
                        List<RoadGraph.Segment> chain=call(index,"approachChain",new Class<?>[]{RoadJunctions.Arm.class},arm);
                        var last=chain.get(chain.size()-1);var far=arm.starts()?last.end():last.start();
                        if(!far.id().equals(n.id())&&index.incident(far.id()).size()>=3)node(index,far);
                    }
                }
                List<RoadGraph.Segment> pendingChanges=field(index,"pendingTransferChanges");
                var changed=List.copyOf(pendingChanges);pendingChanges.clear();var scanned=new HashSet<UUID>();
                for(var road:changed)call(index,"refreshTransferDependents",new Class<?>[]{RoadGraph.Segment.class,Set.class},road,scanned);
            }finally{field(index,"installingBatch",0);}
            Collection<UUID> joins=field(index,"pendingAccessJoins");if(!joins.isEmpty())accessBatches++;
            call(index,"refreshAccessJoins",new Class<?>[]{Collection.class},List.of());
            Set<UUID> pendingDecks=field(index,"pendingLaneDecks");var affected=new TreeSet<>(pendingDecks);pendingDecks.clear();
            Set<UUID> pendingAlignments=field(index,"pendingLaneAlignments");Map<UUID,Set<UUID>> alignments=field(index,"alignments");
            for(var alignment:pendingAlignments)affected.addAll(alignments.getOrDefault(alignment,Set.of()));pendingAlignments.clear();
            for(var id:affected)call(index,"refreshLaneDeck",new Class<?>[]{UUID.class},id);
            Set<UUID> pendingTransfers=field(index,"pendingTransfers");var transfers=List.copyOf(pendingTransfers);pendingTransfers.clear();
            if(!transfers.isEmpty())transferBatches++;
            for(var alignment:transfers)call(index,"refreshTransfers",new Class<?>[]{UUID.class},alignment);
        }finally{field(index,"batchSocketHosts",null);}
    }
    private static void legacyApply(SpatialRoads index,Collection<UUID> removed,Collection<RoadGraph.Segment> added)throws Exception{
        field(index,"installingBatch",AccessJoinBatchVerification.<Integer>field(index,"installingBatch")+1);
        try{for(var id:removed)index.remove(id);for(var road:added)index.install(road);}
        finally{legacyFinish(index);}
    }
    private static void equivalent(String label,SpatialRoads actual,SpatialRoads expected)throws Exception{
        check(actual.mapRoadIds().equals(expected.mapRoadIds()),label+": membership differs");
        for(var id:actual.mapRoadIds()){
            check(actual.get(id).equals(expected.get(id)),label+": canonical geometry/coverage differs for "+id);
            check(actual.ribbon(id).equals(expected.ribbon(id)),label+": joined frames differ for "+id);
            check(actual.solid(id).equals(expected.solid(id)),label+": ordered physical triangles differ for "+id);
            check(actual.laneMasks(id).equals(expected.laneMasks(id)),label+": ordered lane masks differ for "+id);
            check(actual.mouthPaint(id).equals(expected.mouthPaint(id)),label+": mouth paint differs for "+id);
        }
        check(AccessJoinBatchVerification.<Map<?,?>>field(actual,"hubs").equals(field(expected,"hubs")),label+": junction cuts/turns/decks/paint differ");
        for(String name:List.of("transferMasks","transferHostAlignments","transferBranchAlignments","passages","crossingSections"))
            check(AccessJoinBatchVerification.<Object>field(actual,name).equals(field(expected,name)),label+": dependencies differ: "+name);
        for(var index:List.of(actual,expected)){
            for(String name:List.of("pendingLaneDecks","pendingLaneAlignments","pendingTransfers","pendingTransferChanges","pendingAccessJoins"))
                check(AccessJoinBatchVerification.<Collection<?>>field(index,name).isEmpty(),label+": queue remains: "+name);
            check(AccessJoinBatchVerification.<Map<?,?>>field(index,"pendingNodes").isEmpty(),label+": pending nodes remain");
            check(AccessJoinBatchVerification.<Integer>field(index,"installingBatch")==0,label+": batch counter unbalanced");
            check(field(index,"batchSocketHosts")==null,label+": temporary socket cache survived mutation");
        }
    }
    private static void change(String label,SpatialRoads actual,SpatialRoads reference,Collection<UUID> removed,List<RoadGraph.Segment> added)throws Exception{
        long before=System.nanoTime();legacyApply(reference,removed,added);long legacy=System.nanoTime()-before;
        before=System.nanoTime();actual.applyAll(removed,added);long current=System.nanoTime()-before;
        equivalent(label,actual,reference);
        System.out.printf(Locale.ROOT,"ACCESS_BATCH_EXACT scene=%s roads=%d legacyMs=%.3f deferredMs=%.3f%n",label,actual.mapRoadIds().size(),legacy/1e6,current/1e6);
    }
    private static void spui(double angle,boolean mirror)throws Exception{
        var roads=InterchangeLayout.place(InterchangeLayout.Style.SPUI,new UUID(0,6121009),new Point3(3500,64,-2500),
                angle,mirror,5,false,InterchangeLayout.MainRoadOptions.defaults(InterchangeLayout.Style.SPUI)).roads();
        String label="spui-"+angle;
        try(var actual=new SpatialRoads();var reference=new SpatialRoads()){
            change(label+"-install",actual,reference,List.of(),roads);
            var target=roads.stream().filter(r->r.edge().form()!=null&&r.edge().surfaceForm().kind()==RoadForm.Kind.ACCESS_HOST).findFirst().orElseThrow();
            change(label+"-remove-host",actual,reference,List.of(target.edge().id()),List.of());
            change(label+"-restore-host",actual,reference,List.of(),List.of(target));
            var reversed=new ArrayList<>(roads);Collections.reverse(reversed);
            change(label+"-reverse-rebuild",actual,reference,roads.stream().map(r->r.edge().id()).toList(),reversed);
        }
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,UUID alignment){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,6121010),a.id(),b.id(),curve.out(),curve.in(),profile,5).withAlignment(alignment));
    }
    private static void innerTransfer()throws Exception{
        var profile=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var lane=LaneTapers.lanes(profile).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).min(Comparator.comparingDouble(l->Math.abs(l.center()))).orElseThrow();
        var nodes=new ArrayList<RoadGraph.Node>();for(double x:new double[]{-160,-32,0,32,160})
            nodes.add(new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64,0),Map.of(),null,TrafficSignals.NONE,x!=160&&x!=-160));
        var hosts=new ArrayList<RoadGraph.Segment>();var alignment=UUID.randomUUID();
        for(int i=1;i<nodes.size();i++)hosts.add(road(nodes.get(i-1),nodes.get(i),profile,alignment));
        var socket=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,lane.center()),Map.of(),
                new RoadGraph.LaneSocket(nodes.get(2).id(),lane.id(),hosts.get(1).edge().endPort(),hosts.get(2).edge().startPort(),0));
        var ramp=new CrossSection("batch_inner_transfer",1,List.of(new CrossSection.Band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,lane.width(),0,"minecraft:stone")),false,Map.of(),CrossSection.RoadClass.RAMP);
        var mid=new RoadGraph.Node(UUID.randomUUID(),new Point3(60,72,lane.center()),Map.of(),null,TrafficSignals.NONE,true);
        var end=new RoadGraph.Node(UUID.randomUUID(),new Point3(100,72,28));var branchAlignment=UUID.randomUUID();
        var route=List.of(road(socket,mid,ramp,branchAlignment),road(mid,end,ramp,branchAlignment));
        var all=new ArrayList<>(hosts);all.addAll(route);
        try(var actual=new SpatialRoads();var reference=new SpatialRoads()){
            change("inner-transfer-install",actual,reference,List.of(),all);
            check(!AccessJoinBatchVerification.<Map<?,?>>field(actual,"transferMasks").isEmpty(),"inner peel fixture did not transfer any real host pavement");
            change("inner-transfer-delete",actual,reference,route.stream().map(r->r.edge().id()).toList(),List.of());
            check(AccessJoinBatchVerification.<Map<?,?>>field(actual,"transferMasks").isEmpty(),"deleted inner peel left transfer masks");
            change("inner-transfer-restore",actual,reference,List.of(),route);
        }
    }
    public static int run(){
        checks=accessBatches=transferBatches=0;
        try{spui(0,false);spui(.37,true);innerTransfer();}
        catch(RuntimeException|Error failure){throw failure;}catch(Exception failure){throw new AssertionError("Access batch verification failed",failure);}
        check(accessBatches>=4,"SPUI fixture did not exercise access-join flushing");
        check(transferBatches>=3,"fixture did not exercise transfer dependency recomputation");
        System.out.println("ACCESS_BATCH_PASS checks="+checks+" accessBatches="+accessBatches+" transferBatches="+transferBatches);
        return checks;
    }
    public static void main(String[] args){run();}
    private AccessJoinBatchVerification(){}
}
