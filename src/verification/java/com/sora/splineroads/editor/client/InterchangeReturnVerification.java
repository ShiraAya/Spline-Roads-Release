package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Controlled packet interleaving and exact topology/mesh input checks.
 * Real flight and GL submissions are measured separately in UltraReturnProbe. */
public final class InterchangeReturnVerification {
    private static int checks;
    private static void check(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}
    private static void packets(RoadGraph.Segment a,RoadGraph.Segment b){
        var tasks=new ArrayDeque<Runnable>();var x=a.edge().id();var y=b.edge().id();
        try(var stream=new RoadStream(tasks::addLast)){
            stream.surface(GraphStorage.writeSegment(a),1);stream.surface(GraphStorage.writeSegment(b),1);
            stream.poll();tasks.remove().run();check(stream.poll().surfaces().size()==2,"initial visit");
            stream.remove(x);stream.remove(y);stream.poll();tasks.remove().run();
            check(stream.poll().surfaces().isEmpty(),"unwatched roads must not stay visible");
            stream.surface(GraphStorage.writeSegment(a),1);stream.poll();
            stream.surface(GraphStorage.writeSegment(b),1);tasks.remove().run();
            var first=stream.poll();
            check(first!=null&&first.surfaces().keySet().equals(Set.of(x)),"historical B cancelled a fresh A packet");
            tasks.remove().run();
            check(stream.poll().surfaces().size()==2&&stream.cancelledBatches==0,"returning road starved the queue");
            stream.surface(GraphStorage.writeSegment(a),2);stream.poll();stream.remove(x);
            tasks.remove().run();check(stream.poll()==null,"removed road escaped from a superseded snapshot");
            stream.surface(GraphStorage.writeSegment(a),3);tasks.remove().run();
            check(stream.poll()==null,"superseded removal was published");
            tasks.remove().run();var finalState=stream.poll();
            check(finalState.surfaces().get(x).version()==3&&finalState.surfaces().containsKey(y),"latest packet lost on cancellation");
            check(tasks.isEmpty()&&stream.pending()==0&&stream.cancelledBatches==2,"inconsistent packet backlog");
        }
    }
    private static void replay(List<RoadGraph.Segment> roads){
        var ids=roads.stream().map(r->r.edge().id()).toList();
        try(var replay=new SpatialRoads();var fresh=new SpatialRoads()){
            replay.applyClientBatch(List.of(),roads);
            var first=replay.prepareClientSnapshot(()->false);
            replay.applyClientBatch(ids,List.of());
            var gone=replay.prepareClientSnapshot(()->false,first.clientTopology());
            check(gone.clientRoads().isEmpty()&&gone.clientTopology().chunks().isEmpty(),"cache leaked into collision tracking");
            replay.applyClientBatch(List.of(),roads);
            var again=replay.prepareClientSnapshot(()->false,gone.clientTopology());
            int reused=0;
            for(var id:ids){
                var a=first.clientRoads().get(id);var b=again.clientRoads().get(id);
                check(a.revision()<b.revision(),"a departed road kept its live revision");
                if(a.surface()!=null&&a.surface()==b.surface())reused++;
            }
            check(reused>0,"return did not reuse any clipped cloverleaf faces");
            replay.applyClientBatch(ids,List.of());replay.prepareClientSnapshot(()->false);
            // Only the host arrives. Its authored segment still matches, but
            // departed branches and their gore paint must no longer cut it.
            var hosts=new ArrayList<>(roads.stream().filter(r->!r.edge().profile().roadClass().connector()).toList());
            var edited=hosts.get(0);
            hosts.set(0,new RoadGraph.Segment(edited.start(),edited.end(),edited.edge().withPaintPhase(1.375)));
            replay.applyClientBatch(List.of(),hosts);fresh.installAll(hosts);
            var partial=replay.prepareClientSnapshot(()->false);var oracle=fresh.prepareClientSnapshot(()->false);
            int changed=0;
            for(var id:oracle.clientRoads().keySet()){
                var a=oracle.clientRoads().get(id);var b=partial.clientRoads().get(id);
                check(a.segment().equals(b.segment())&&a.path().equals(b.path())&&a.decks().equals(b.decks()),"stale road shape");
                check(a.paint().equals(b.paint())&&a.gore().equals(b.gore())&&a.fixtures().equals(b.fixtures()),"stale gore or fixtures");
                check(a.surface()==null?b.surface()==null:b.surface()!=null&&a.surface().quads().equals(b.surface().quads()),"stale junction faces");
                if(!first.clientRoads().get(id).gore().equals(b.gore()))changed++;
            }
            check(changed>0,"test did not exercise different neighbours");
            System.out.println("Interchange replay reused="+reused+" changed-hosts="+changed);
        }
    }
    public static int run(){
        checks=0;
        var roads=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,49),new Point3(0,0,0),0,false).roads();
        packets(roads.get(0),roads.get(1));replay(roads);return checks;
    }
    public static void main(String[] args){System.out.println("Interchange return checks="+run());}
    private InterchangeReturnVerification(){}
}
