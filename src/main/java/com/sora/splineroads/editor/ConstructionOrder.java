package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadGraph;
import java.util.*;

/** Dependency ordering shared by native interchange construction and removal. */
final class ConstructionOrder {
    /** Publish host arms before their attached lanes, including a branch used as another branch's host. */
    static List<RoadGraph.Segment> hostOrder(List<RoadGraph.Segment> roads){
        var included=new HashSet<UUID>();var ready=new HashSet<UUID>();
        var distance=socketDistances(roads);
        var connected=new HashMap<UUID,Set<UUID>>();
        for(var s:roads){
            included.add(s.edge().startPort());included.add(s.edge().endPort());
        }
        var pending=new ArrayList<>(roads);var ordered=new ArrayList<RoadGraph.Segment>();
        while(!pending.isEmpty()){
            RoadGraph.Segment next=null;int nearest=Integer.MAX_VALUE;
            for(var s:pending){
                if(!hostReady(s.start().socket(),included,ready)||!hostReady(s.end().socket(),included,ready))continue;
                var joined=connected.getOrDefault(s.edge().alignment(),Set.of());
                // A middle work section cannot prove ownership of a shared
                // mouth until its continuous route reaches the real socket.
                // Grow these alignments from that mouth instead of publishing
                // their unconnected middle sections ahead of the host.
                var depth=distance.get(s.edge().id());
                if(depth!=null&&!socket(s.start())&&!socket(s.end())&&!joined.contains(s.start().id())&&!joined.contains(s.end().id()))continue;
                // Settle available host arms, then prefer the nearest actual
                // mouth. A blocked opposite mouth may depend on this route's
                // interior through another branch; it cannot hold the frontier.
                int priority=depth==null?-1:depth;
                if(priority<nearest){next=s;nearest=priority;}
            }
            if(next==null)throw new IllegalArgumentException("车道接点互相依赖，无法逐段施工");
            ordered.add(next);ready.add(next.edge().startPort());ready.add(next.edge().endPort());pending.remove(next);
            var nodes=connected.computeIfAbsent(next.edge().alignment(),id->new HashSet<>());nodes.add(next.start().id());nodes.add(next.end().id());
        }
        return ordered;
    }
    private static boolean socket(RoadGraph.Node node){return node.socket()!=null;}
    /** Prefer each available mouth before its interior, growing both connected
     * ends inward when their actual host dependencies are already satisfied. */
    private static Map<UUID,Integer> socketDistances(List<RoadGraph.Segment> roads){
        var nodes=new HashMap<UUID,List<RoadGraph.Segment>>();var distance=new HashMap<UUID,Integer>();var pending=new ArrayDeque<RoadGraph.Segment>();
        for(var road:roads){
            for(var node:List.of(road.start(),road.end()))nodes.computeIfAbsent(node.id(),id->new ArrayList<>()).add(road);
            if(road.edge().laneConnector()&&(socket(road.start())||socket(road.end()))){distance.put(road.edge().id(),0);pending.add(road);}
        }
        while(!pending.isEmpty()){
            var road=pending.removeFirst();int next=distance.get(road.edge().id())+1;
            for(var node:List.of(road.start(),road.end()))for(var peer:nodes.get(node.id()))
                if(peer.edge().alignment().equals(road.edge().alignment())&&distance.putIfAbsent(peer.edge().id(),next)==null)pending.addLast(peer);
        }
        return distance;
    }
    private static boolean hostReady(RoadGraph.LaneSocket socket,Set<UUID> included,Set<UUID> ready){
        return socket==null||!included.contains(socket.firstPort())&&!included.contains(socket.secondPort())
                ||ready.contains(socket.firstPort())||ready.contains(socket.secondPort());
    }
    private ConstructionOrder(){}
}
