package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Removing the approach beyond a through road can refresh its far T before the side arm's removal. */
public final class BranchStreamVerification {
    private static RoadGraph.Node node(int i,double x,double z){
        return new RoadGraph.Node(new UUID(803,i),new Point3(x,-60,z));
    }
    private static RoadGraph.Segment road(int id,RoadGraph.Node a,RoadGraph.Node b){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(804,id),new UUID(805,1),a.id(),b.id(),curve.out(),curve.in(),
                CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF),5,RoadGraph.Structure.GROUND));
    }
    private static final RoadGraph.Node west=node(2,-40,0),
            tee=new RoadGraph.Node(new UUID(803,3),new Point3(0,-60,0),Map.of(),null,TrafficSignals.NONE,false,true);
    private static final RoadGraph.Segment lead=road(1,node(1,-80,0),west),through=road(2,west,tee),
            east=road(3,tee,node(4,40,0)),side=road(4,tee,node(5,0,40)),mirror=road(5,tee,node(6,0,-40));
    private static final List<RoadGraph.Segment> initial=List.of(lead,through,east,side);

    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static int branch(RoadStream.Snapshot snapshot){
        return snapshot.index().clientRoads().get(through.edge().id()).path().branchSideAtEnd();
    }
    private static RoadStream.Snapshot publish(RoadStream stream,RoadGraph.Segment... expected){
        require(stream.poll()==null,"unexpected prior publication");
        var snapshot=stream.poll();
        require(snapshot!=null&&stream.pending()==0,"batch not published");
        var clean=new SpatialRoads();
        clean.installAll(Arrays.stream(expected).map(s->GraphStorage.readSegment(GraphStorage.writeSegment(s))).toList());
        var reference=clean.prepareClientSnapshot(()->false);
        var actual=snapshot.index();
        require(snapshot.surfaces().keySet().equals(reference.clientRoads().keySet()),"stale renderer membership");
        require(actual.clientTopology().hubs().equals(reference.clientTopology().hubs()),"stale junctions");
        require(actual.clientRoads().keySet().equals(reference.clientRoads().keySet()),"stale roads");
        reference.clientRoads().forEach((id,r)->{
            var a=actual.clientRoads().get(id);
            require(a.segment().equals(r.segment())&&a.path().equals(r.path())&&a.decks().equals(r.decks())
                    &&a.fixtures().equals(r.fixtures())&&a.paint().equals(r.paint()),"stale approach "+id);
        });
        return snapshot;
    }
    public static void main(String[] args){
        for(boolean leadFirst:List.of(true,false))try(var stream=new RoadStream(Runnable::run)){
            for(var s:initial)stream.surface(GraphStorage.writeSegment(s),1);
            var before=publish(stream,lead,through,east,side);
            int original=branch(before);
            require(original!=0,"fixture must have an active one-sided junction");
            // The lead-first order previously crashed in mainBranchSide while refreshing west.
            stream.remove((leadFirst?lead:side).edge().id());
            stream.remove((leadFirst?side:lead).edge().id());
            require(branch(publish(stream,through,east))==0,"branch survived removal");
            require(branch(before)==original,"previous snapshot changed");
            stream.surface(GraphStorage.writeSegment(side),2);
            stream.surface(GraphStorage.writeSegment(lead),2);
            require(branch(publish(stream,lead,through,east,side))==original,"branch lost on return");
            stream.remove(lead.edge().id());
            stream.remove(side.edge().id());
            stream.surface(GraphStorage.writeSegment(mirror),3);
            require(branch(publish(stream,through,east,mirror))==-original,"branch not reversed");
            for(var s:List.of(through,east,mirror))stream.remove(s.edge().id());
            publish(stream);
        }
        System.out.println("Branch stream verified: both removal orders, return, mirrored replacement and full unload");
    }
}
