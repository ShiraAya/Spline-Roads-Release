package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.Executor;
import net.minecraft.nbt.CompoundTag;

/** Queued ordinary drawing and fixture-only changes share the normal editor history. */
public final class LocalEditHistoryVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Segment road(UUID owner,double x){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+32,64,0));var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5));
    }
    private static ConstructionJobs.Job completed(UUID owner,List<RoadGraph.Segment> roads){
        var job=new ConstructionJobs.Job(UUID.randomUUID(),owner,roads,0);job.buildWhenReady(true);
        for(var road:roads)job.steps.add(new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)));
        job.applied=job.steps.size();job.phase=ConstructionJobs.Phase.DONE;return job;
    }
    private static void history(){
        var data=new CompoundTag();data.putInt("Schema",1);var storage=GraphStorage.read(data);var owner=UUID.randomUUID();
        var first=completed(owner,List.of(road(owner,1000),road(owner,1032)));
        var second=completed(owner,List.of(road(owner,0),road(owner,32),road(owner,64)));
        check(first.editRequest==null&&!first.stagedEdit(),"The regression must exercise ordinary streamed drawing");
        // The later nearby road can finish before the older distant construction.
        ConstructionJobs.recordCompletedHistory(storage,second);ConstructionJobs.recordCompletedHistory(storage,first);
        check(storage.history.pending(owner,true).id().equals(second.id),"Undo skipped the most recent drawn road");
        check(first.historyRecorded&&second.historyRecorded,"Ordinary queued roads did not enter history");
        ConstructionJobs.recordCompletedHistory(storage,second);
        var ids=new HashMap<UUID,Long>();storage.history.collect(ids);
        check(ids.size()==2,"One drawn road produced duplicate undo records");
        var restored=new EditHistory();restored.read(storage.history.save());
        check(restored.pending(owner,true).id().equals(second.id),"Save/reload changed queued draw order");
        restored.applied(owner,true);check(restored.pending(owner,true).id().equals(first.id),"Second undo did not reach the earlier road");
        check(restored.pending(owner,false).id().equals(second.id),"Redo lost the complete newer job");
        check(second.previewChange().after().size()==3,"The job lost construction sections needed for a single undo");
        var unfinished=completed(owner,List.of(road(owner,100)));unfinished.phase=ConstructionJobs.Phase.BUILD;unfinished.applied=0;
        ConstructionJobs.recordCompletedHistory(storage,unfinished);
        check(!unfinished.historyRecorded,"Unbuilt preview entered completed history");
        var queued=List.of(first,second,unfinished);
        check(ConstructionJobs.latestUnfinished(queued,owner,storage.history.latestUndoOrder(owner))==unfinished,
                "Undo skipped the newer still-building road for a completed older road");
        var newer=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road(owner,400)));
        storage.history.record(owner,newer);
        check(ConstructionJobs.latestUnfinished(queued,owner,storage.history.latestUndoOrder(owner))==null,
                "An older unfinished job intercepted a newer completed edit");
        unfinished.phase=ConstructionJobs.Phase.CANCELLED;
        check(ConstructionJobs.latestUnfinished(queued,owner,Long.MIN_VALUE)==null,"Cancelled construction still intercepted undo");
    }
    private static final class Worker implements Executor{
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        public void execute(Runnable task){tasks.add(task);}
        void finish(SpatialRoads index){
            for(int i=0;index.deriving()&&i<12;i++){if(!tasks.isEmpty())tasks.removeFirst().run();index.epoch();}
            check(!index.deriving(),"Fixture verification worker failed to finish");
        }
    }
    private static RoadGraph.Segment moved(RoadGraph.Segment road){
        var signs=new ArrayList<>(road.edge().gantries());var first=signs.get(0);
        signs.set(0,first.withPose(new FacilityTransform.Pose(first.pose().offset().add(new Point3(0,20,0)),first.pose().rotation()+1)));
        return new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs));
    }
    private static void fixtures(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,UUID.randomUUID(),new Point3(0,64,0),0,false);
        var original=plan.roads().stream().filter(r->!r.edge().gantries().isEmpty()).findFirst().orElseThrow();
        var worker=new Worker();var index=new SpatialRoads(worker);
        for(var road:plan.roads())index.install(road);index.epoch();worker.finish(index);
        var id=original.edge().id();var before=index.get(id);var face=index.preparedSurface(id);var masks=index.goreMasks(id);long accepted=index.derivedAccepted();
        var after=moved(original);var geometry=SpatialRoads.Geometry.withFixtures(before,after,after);
        check(geometry.ribbon()==before.ribbon()&&geometry.decks()==before.decks(),"Moving a sign regenerated road pavement");
        check(FixtureEdits.onlyFixtures(new EditHistory.Change(UUID.randomUUID(),List.of(original),List.of(after))),"A sign pose was treated as a geometry edit");
        index.validateFixtures(before,geometry);index.replaceFixtures(geometry);index.epoch();
        check(!index.deriving()&&index.derivedAccepted()==accepted,"Moving a sign scheduled a complete interchange rebuild");
        check(index.preparedSurface(id)==face&&index.goreMasks(id)==masks,"Moving a sign discarded the cached road surface");
        check(index.fixtures(id).containsAll(geometry.fixtures()),"Moved fixture disappeared from the installed parts");
        var changedShape=after.reshaped(after.start(),after.end(),after.edge().out().add(new Point3(0,1,0)),after.edge().in());
        check(!FixtureEdits.sameRoadShape(after,changedShape),"Road geometry changes bypassed normal planning");
        index.close();
        // A pose arriving during the initial geometry task must not disappear when that task publishes.
        var secondWorker=new Worker();var pending=new SpatialRoads(secondWorker);
        for(var road:plan.roads())pending.install(road);pending.epoch();pending.install(after);secondWorker.finish(pending);
        check(pending.preparedSurface(id)!=null||face==null,"Initial worker dropped the pose-edited road");
        check(pending.fixtures(id).containsAll(pending.get(id).fixtures()),"Initial worker resurrected the old fixture pose");
        pending.close();
    }
    private static void previewBatch(){
        for(var style:List.of(InterchangeLayout.Style.CLOVER_INDIRECT,InterchangeLayout.Style.TURBINE)){
            var plan=InterchangeLayout.place(style,UUID.randomUUID(),new Point3(0,64,0),0,false);
            var streamed=new SpatialRoads();for(var road:plan.roads())streamed.install(road);
            var complete=new SpatialRoads();complete.installAll(plan.roads());
            for(var road:plan.roads()){
                var id=road.edge().id();
                check(streamed.solid(id).equals(complete.solid(id))&&streamed.laneMasks(id).equals(complete.laneMasks(id)),
                        "Batching template installation changed finished pavement: "+style+" "+id);
            }
            streamed.close();complete.close();
        }
    }
    private static void streamedLighting(){
        var data=new CompoundTag();data.putInt("Schema",1);var storage=GraphStorage.read(data);var owner=UUID.randomUUID();
        var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var joint=new RoadGraph.Node(UUID.randomUUID(),new Point3(60,64,0));
        var far=new RoadGraph.Node(UUID.randomUUID(),new Point3(180,64,0));
        var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.DEFAULT);
        var oldCurve=RoadCurve.line(start.position(),joint.position());
        var old=new RoadGraph.Segment(start,joint,new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),joint.id(),oldCurve.out(),oldCurve.in(),profile,5));
        old=new RoadGraph.Segment(start,joint,old.edge().withStreetLights(StreetLights.candidates(old,0,0)));
        storage.graph.insert(storage.graph.revision(),old);storage.spatial.install(old);
        var curve=RoadCurve.line(far.position(),joint.position());
        var draft=new RoadGraph.Segment(far,joint,new RoadGraph.Edge(UUID.randomUUID(),owner,far.id(),joint.id(),curve.out(),curve.in(),profile,5));
        var aligned=RoadJunctions.continueMarkings(List.of(draft),List.of(old)).get(0);
        var sections=RoadJunctions.workSections(aligned,40);var lights=new ArrayList<Double>();var paint=new ArrayList<Double>();
        for(var section:sections){
            var edit=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(section));
            // Central median lights have their bearing on the road: no terrain lookup is needed here.
            var planned=StreetLighting.plan(null,storage,edit,Map.of(),pos->{throw new AssertionError("Unexpected terrain lookup for central lamp");},sections);
            for(var road:planned.after()){
                road.edge().streetLights().stream().filter(site->site.style()==1).forEach(site->lights.add(site.foot().x()));
                paint.add(road.edge().paintPhase());storage.graph.insert(storage.graph.revision(),road);storage.spatial.install(road);
            }
        }
        lights.sort(Double::compare);
        check(lights.equals(List.of(80d,104d,128d,152d,176d)),"Server per-section lamp planning ignored the unplanned endpoint's installed grid: "+lights);
        check(paint.equals(sections.stream().map(s->s.edge().paintPhase()).toList()),"Server lamp planning changed marking phase");
        storage.spatial.close();
    }
    private static RoadGraph.Segment line(UUID owner,Point3 start,Point3 end,CrossSection profile,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(UUID.randomUUID(),start);var b=new RoadGraph.Node(UUID.randomUUID(),end);
        var curve=RoadCurve.line(start,end);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static void boundedAccessWorkSections(){
        var owner=UUID.randomUUID();var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var host=line(owner,new Point3(-130,64,0),new Point3(420,64,0),profile,RoadGraph.Structure.GROUND);
        var target=line(owner,new Point3(200,54,0),new Point3(250,54,0),profile,RoadGraph.Structure.TUNNEL);
        var start=new RoadGraph.Node(UUID.randomUUID(),DrawnAccess.landing(host,130,profile,false));
        var curve=RoadCurve.line(start.position(),target.start().position());
        var drawn=new RoadGraph.Segment(start,target.start(),new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),target.start().id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
        var roads=DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(drawn),owner);
        var original=new EditHistory.Change(UUID.randomUUID(),List.of(host),roads);
        var work=ConstructionJobs.editWorkSections(original,64);
        check(work.id().equals(original.id())&&work.before().equals(original.before()),"Work partitioning detached the batch from its original replacement transaction");
        check(work.after().size()>roads.size(),"Native access remained one oversized terrain work unit");
        for(var kind:List.of(RoadForm.Kind.ACCESS_HOST,RoadForm.Kind.ACCESS_LINK)){
            var before=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==kind).toList();
            var after=work.after().stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==kind).toList();
            check(!before.isEmpty()&&after.size()>before.size(),"Only one kind of native access road was partitioned: "+kind);
            check(Math.abs(before.stream().mapToDouble(s->s.ribbon().length()).sum()-after.stream().mapToDouble(s->s.ribbon().length()).sum())<1e-4,
                    "Native access work sections lost road length: "+kind);
        }
        check(work.after().stream().allMatch(s->s.ribbon().length()<=64.0001),"An access work section exceeded its planning bound");
        check(work.after().stream().anyMatch(s->s.end().equals(target.start())),"Work partitioning detached the existing tunnel endpoint");
        check(ConstructionJobs.editWorkSections(original,0)==original,"Unrequested partitioning changed an existing edit");
        try{ConstructionJobs.editWorkSections(original,.001);throw new AssertionError("Unbounded work section count was accepted");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("区段预算"),"Wrong work section limit error");}
    }
    public static int run(){checks=0;history();fixtures();previewBatch();streamedLighting();boundedAccessWorkSections();System.out.println("Local fixture and queued history checks="+checks);return checks;}
    public static void main(String[]args){run();}
    private LocalEditHistoryVerification(){}
}
