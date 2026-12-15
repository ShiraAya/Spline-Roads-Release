package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** The installed form and its fixture/deck caches must agree after replacement and undo-style restoration. */
public final class NativeAccessLifecycleVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    public static int run(List<RoadGraph.Segment> roads,RoadGraph.Segment target,RoadGraph.Segment host){
        checks=0;
        for(boolean client:new boolean[]{false,true})try(var index=new SpatialRoads(client)){
            index.installAll(roads);index.install(target);var id=host.edge().id();
            var original=index.get(id);var before=index.fixtures(id);var deck=index.solid(id);
            var plain=new RoadGraph.Segment(host.start(),host.end(),host.edge().withForm(null));
            index.install(plain);var replaced=index.fixtures(id);
            check(index.get(id)!=original&&replaced!=before,"replacing a native access kept its previous fixture cache");
            check(replaced.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.LEAVES),"replacing a cut with a full road did not restore its median");
            check(!index.solid(id).equals(deck),"replacing a native opening retained its cut pavement cache");
            var chunks=index.get(id).chunks();index.remove(id);
            check(index.get(id)==null&&chunks.stream().noneMatch(chunk->index.in(chunk).contains(id)),"deleted native access remains in a chunk index");
            index.install(host);
            check(index.fixtures(id).equals(before)&&index.solid(id).equals(deck),"undo-style native access restoration retained replacement geometry");
            check(index.get(id).segment().edge().form().equals(host.edge().form()),"restored native form differs from its authoritative source");
        }
        return checks;
    }
    private NativeAccessLifecycleVerification(){}
}
