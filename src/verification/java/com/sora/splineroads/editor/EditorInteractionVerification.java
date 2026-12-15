package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Real draft state, atomic graph history, perspective clipping and road-triangle occlusion. */
public final class EditorInteractionVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void near(double actual,double expected,String message){check(Math.abs(actual-expected)<1e-7,message+": "+actual+" != "+expected);}
    private static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));}
    private static RoadGraph.Segment road(UUID owner,RoadGraph.Node a,RoadGraph.Node b){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
    }
    private static NodeEditDraft.Source source(RoadGraph graph,RoadGraph.Segment road){return new NodeEditDraft.Source(road,graph.versionOf(road.edge().id()));}
    private static void nodes(){
        var owner=UUID.randomUUID();var a=node(0,64,0);var b=node(40,64,0);var c=node(80,64,0);var d=node(120,64,0);
        var ab=road(owner,a,b);var bc=road(owner,b,c);var cd=road(owner,c,d);var all=List.of(ab,bc,cd);
        var graph=new RoadGraph();all.forEach(s->graph.insert(graph.revision(),s));long originalRevision=graph.revision();
        var draft=new NodeEditDraft();
        draft.beginNode(b.id(),List.of(source(graph,ab),source(graph,bc)));
        draft.drag(b.position().add(new Point3(0,1,2)));
        var movedB=b.position().add(new Point3(0,2,3));draft.drag(movedB);draft.finish();
        check(draft.shown(ab).end().position().equals(movedB),"First node drag was lost");
        check(draft.shown(ab).edge().in().equals(ab.edge().in().add(new Point3(0,2,3))),"Repeated mouse events compounded node translation");
        draft.beginNode(c.id(),List.of(source(graph,bc),source(graph,cd)));
        var movedC=c.position().add(new Point3(1,3,-2));draft.drag(movedC);draft.finish();
        var middle=draft.shown(bc);
        check(middle.start().position().equals(movedB)&&middle.end().position().equals(movedC),"Second node drag erased the first shared-edge endpoint");
        check(middle.edge().out().equals(bc.edge().out().add(movedB.sub(b.position()))),"First node tangent was reset");
        check(middle.edge().in().equals(bc.edge().in().add(movedC.sub(c.position()))),"Second node tangent did not follow its endpoint");
        draft.beginHandle(source(graph,bc),true);var handle=middle.edge().out().add(new Point3(0,1,2));draft.drag(handle);draft.finish();
        draft.beginNode(b.id(),List.of(source(graph,ab),source(graph,bc)));
        var again=movedB.add(new Point3(1,0,0));draft.drag(again);draft.finish();
        check(draft.shown(bc).edge().out().equals(handle.add(new Point3(1,0,0))),"A later node drag did not retain the edited control handle");
        check(draft.shown(bc).end().position().equals(movedC),"Moving the first node again reset the second node");
        check(graph.revision()==originalRevision&&graph.segment(bc.edge().id()).equals(bc),"Preview mutated the live graph");
        var packet=NodeEditDraft.write(draft.edits());var decoded=NodeEditDraft.read(packet);
        check(decoded.equals(draft.edits()),"Accumulated node packet did not retain all coordinates and source versions");
        var before=decoded.stream().map(e->graph.segment(e.id())).toList();
        var after=decoded.stream().map(e->NodeEditDraft.apply(graph.segment(e.id()),e)).toList();
        check(after.stream().allMatch(s->s.equals(draft.shown(graph.segment(s.edge().id())))),"Server reconstruction disagreed with the accumulated local preview");
        var change=new EditHistory.Change(UUID.randomUUID(),before,after);var history=new EditHistory();
        graph.replace(graph.revision(),before,after,owner);history.record(owner,change);
        check(graph.node(b.id()).position().equals(again)&&graph.node(c.id()).position().equals(movedC),"Confirmation did not apply the whole draft");
        var undo=history.pending(owner,true);graph.replace(graph.revision(),undo.before(),undo.after(),owner);history.applied(owner,true);
        check(all.stream().allMatch(s->graph.segment(s.edge().id()).equals(s)),"One undo did not restore all moved nodes and controls");
        var redo=history.pending(owner,false);graph.replace(graph.revision(),redo.before(),redo.after(),owner);history.applied(owner,false);
        check(after.stream().allMatch(s->graph.segment(s.edge().id()).equals(s)),"One redo did not restore the complete batch");
        draft.clear();check(draft.empty()&&draft.edits().isEmpty()&&draft.shown(ab)==ab,"Cancel did not discard the complete local batch");
        var cancelGraph=new RoadGraph();all.forEach(s->cancelGraph.insert(cancelGraph.revision(),s));
        draft.beginNode(b.id(),List.of(source(cancelGraph,ab),source(cancelGraph,bc)));draft.drag(movedB);draft.finish();
        draft.beginNode(c.id(),List.of(source(cancelGraph,bc),source(cancelGraph,cd)));draft.drag(movedC);draft.finish();draft.clear();
        check(all.stream().allMatch(s->cancelGraph.segment(s.edge().id()).equals(s)),"Cancelling an unconfirmed multi-node batch changed the graph");
        draft.beginNode(b.id(),List.of(source(cancelGraph,ab),source(cancelGraph,bc)));draft.drag(movedB);draft.finish();
        draft.beginNode(b.id(),List.of(source(cancelGraph,ab),source(cancelGraph,bc)));draft.drag(b.position());draft.finish();
        check(draft.empty(),"Dragging all nodes back to their originals left a stale preview");
    }
    private static List<RoadEnvelope.Deck> slab(double x0,double x1,double z0,double z1,double y,double slope){
        var a=new Point3(x0,y+slope*x0,z0);var b=new Point3(x1,y+slope*x1,z0);var c=new Point3(x1,y+slope*x1,z1);var d=new Point3(x0,y+slope*x0,z1);
        return List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0));
    }
    private static boolean inside(List<MarkingVisibility.Range> ranges,double t){return ranges.stream().anyMatch(r->t>r.from()+1e-8&&t<r.to()-1e-8);}
    private static boolean rayVisible(Point3 eye,Point3 p,List<RoadEnvelope.Deck> faces){
        var delta=p.sub(eye);double distance=delta.distance(new Point3(0,0,0));var ray=delta.mul(1/distance);
        for(var face:faces)if(face.ray(eye,ray)<distance-1e-4)return false;
        return true;
    }
    private static void visibility(){
        var eye=new Point3(0,10,0);var front=new Point3(0,-1,0);var a=new Point3(-6,0,0);var b=new Point3(6,0,0);
        var overpass=slab(-1,1,-1,1,5,0);var mask=new MarkingVisibility(eye,front,overpass);var visible=mask.visible(a,b);
        check(visible.size()==2,"A bridge must split the visible marking at both actual pavement edges");
        near(visible.get(0).to(),1.0/3,"Incorrect near bridge silhouette");near(visible.get(1).from(),2.0/3,"Incorrect far bridge silhouette");
        check(mask.visible(new Point3(-.5,0,0),new Point3(.5,0,0)).isEmpty(),"Selection penetrated an elevated deck");
        check(mask.visible(new Point3(-.5,8,0),new Point3(.5,8,0)).equals(List.of(new MarkingVisibility.Range(0,1))),"Lower road incorrectly occluded the foreground marking");
        var own=slab(-10,10,-10,10,0,0);
        check(new MarkingVisibility(eye,front,own).visible(a.add(new Point3(0,RoadPaint.SURFACE_LIFT,0)),b.add(new Point3(0,RoadPaint.SURFACE_LIFT,0))).size()==1,"The marking's own road hid its paint");
        var narrow=new MarkingVisibility(eye,front,slab(-.003,.004,-1,1,5,0)).visible(a,b);
        check(narrow.size()==2&&narrow.get(1).from()-narrow.get(0).to()<.002,"A subpixel bridge edge was lost by boundary sampling");
        var random=new Random(91024);
        for(int scene=0;scene<80;scene++){
            var view=new Point3(random.nextDouble()*10-5,10+random.nextDouble()*12,random.nextDouble()*12-6);
            var surfaces=slab(-1-random.nextDouble()*2,1+random.nextDouble()*2,-4,4,3+random.nextDouble()*4,.25-random.nextDouble()*.5);
            var direct=new MarkingVisibility(view,surfaces);var indexed=new MarkingVisibility(view,new Point3(0,0,0).sub(view),surfaces);
            var start=new Point3(-10,0,-1);var end=new Point3(10,0,1);var ranges=direct.visible(start,end);var indexedRanges=indexed.visible(start,end);
            check(ranges.equals(indexedRanges),"Projected visibility index changed the exact clipping result");
            for(int i=0;i<200;i++){
                double t=(i+.371)/200;boolean expected=rayVisible(view,start.mix(end,t),surfaces);
                check(inside(ranges,t)==expected,"Visible interval disagreed with the actual pavement ray at scene "+scene+", t="+t);
            }
        }
        var delta=new Point3(29_999_990,230,-29_999_990);var far=overpass.stream().map(d->new RoadEnvelope.Deck(d.a().add(delta),d.b().add(delta),d.c().add(delta),0,0)).toList();
        var translated=new MarkingVisibility(eye.add(delta),front,far).visible(a.add(delta),b.add(delta));
        check(translated.equals(visible),"Visibility lost precision near the world border");
        var owner=UUID.randomUUID();var lower=road(owner,node(-60,64,0),node(60,64,0));var upper=road(owner,node(0,76,-60),node(0,76,60));
        var spatial=new SpatialRoads();spatial.install(lower);spatial.install(upper);
        try{
            var camera=new Point3(0,100,0);var view=MarkingVisibility.collect(spatial,camera,front,-20,-2,20,2,id->true);
            var lo=new Point3(-2,64+RoadPaint.SURFACE_LIFT,0);var hi=new Point3(2,64+RoadPaint.SURFACE_LIFT,0);
            check(view.visible(lo,hi).isEmpty(),"The live SpatialRoads solid surface did not occlude a lower-road divider");
            var hiddenLayer=MarkingVisibility.collect(spatial,camera,front,-20,-2,20,2,id->!id.equals(upper.edge().id()));
            check(!hiddenLayer.visible(lo,hi).isEmpty(),"A deliberately hidden render layer still blocked selection");
        }finally{spatial.close();}
    }
    private static void clipping(){
        var a=new double[]{0,10,2};var b=new double[]{100,30,10};
        var result=MarkingVisibility.withinBox(a,b,25,0,75,40);
        near(result.from(),.0625,"Perspective start fraction");near(result.to(),.375,"Perspective end fraction");
        check(MarkingVisibility.withinBox(a,b,0,60,100,70)==null,"Screen line outside the box was selected");
        check(MarkingVisibility.withinBox(new double[]{50,0,2},new double[]{50,100,2},40,20,60,80).equals(new MarkingVisibility.Range(.2,.8)),"Vertical box boundary clipping failed");
        check(MarkingVisibility.withinBox(null,b,0,0,100,40)==null,"A point behind the camera was accepted");
        var reverse=MarkingVisibility.withinBox(b,a,25,0,75,40);near(1-reverse.to(),result.from(),"Reverse clipping start");near(1-reverse.from(),result.to(),"Reverse clipping end");
    }
    private static void placement(){
        var offset=new Point3(0,0,0);var p=new Point3(4,20,7);var q=new Point3(7,20,3);
        offset=TemplateDrag.move(offset,p,q,false,99);check(offset.equals(new Point3(3,0,-4)),"Planar drag changed template height");
        offset=TemplateDrag.move(offset,null,null,true,2.5);check(offset.equals(new Point3(3,2.5,-4)),"Ctrl height drag reset the previous planar translation");
        offset=TemplateDrag.move(offset,new Point3(100,22.5,100),new Point3(101,22.5,99),false,0);
        check(offset.equals(new Point3(4,2.5,-5)),"Releasing Ctrl jumped back to the first drag anchor");
        offset=TemplateDrag.move(offset,null,null,true,-1);check(offset.equals(new Point3(4,1.5,-5)),"Second Ctrl drag did not accumulate");
        check(TemplateDrag.move(offset,null,q,false,0).equals(offset),"An unavailable view plane erased the accumulated offset");
        var center=new Point3(130,64,90).add(offset);check(center.equals(new Point3(134,65.5,85)),"Mouse release did not preserve all three displacement axes");
    }
    private static void review(){
        var state=new NodeBatchReview();var first=state.begin(11);var job=UUID.randomUUID();
        check(state.phase()==NodeBatchReview.Phase.PREPARING&&!state.ready(),"A pending prepare enabled confirmation");
        check(state.abandon().equals(first)&&!state.active(),"Cancel before the queued reply lost its server draft nonce");
        check(!state.queued(11,job)&&!state.ready(11),"A cancelled prepare reply restored a stale node job");
        var second=state.begin(12);check(!second.equals(first),"Successive previews reused a cancellation nonce");
        check(!state.queued(11,job)&&state.queued(12,job)&&state.job().equals(job),"Current asynchronous node job was lost or replaced by a stale reply");
        check(!state.ready(),"A queued but unplanned batch became confirmable");
        check(state.ready(12)&&state.ready(),"Completed backend preview could not be confirmed");
        state.submit(13);
        check(state.committing()&&state.abandon()==null&&state.committing(),"Escape cancelled a commit already sent to the server");
        state.failed(12);check(state.committing(),"An old error unlocked an in-flight commit");
        state.complete(12);check(state.committing(),"An old success cleared the active transaction");
        state.complete(13);check(!state.active()&&state.job()==null,"Commit acknowledgement retained a stale node transaction");
        var immediate=state.begin(14);check(state.ready(14),"Immediate batch token did not enable node confirmation");
        state.submit(15);state.failed(15);
        check(!state.committing()&&!state.ready()&&state.abandon().equals(immediate),"Failed commit could not be discarded and prepared again");
    }
    public static int run(){checks=0;nodes();visibility();clipping();placement();review();return checks;}
    public static void main(String[] args){System.out.println("editor interaction checks="+run());}
    private EditorInteractionVerification(){}
}
