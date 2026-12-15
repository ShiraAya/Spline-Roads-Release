package com.sora.splineroads.graph;

import java.nio.file.*;
import java.util.*;

/** Offline graph workload, separate from server ticks, chunk generation and client rendering. */
public final class TopologyScale {
    public static void main(String[] args)throws Exception{
        var result=new ArrayList<String>();result.add("nodes,edges,insert_ms,lookup_ms,single_replace_ms,restore_ms");
        for(int n:new int[]{100,1000,10000}){
            var graph=new RoadGraph();var segments=new ArrayList<RoadGraph.Segment>();
            var owner=UUID.randomUUID();var first=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,65,0));var a=first;
            long start=System.nanoTime();
            for(int i=1;i<n;i++){
                var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(i*16,65,0));var curve=RoadCurve.line(a.position(),b.position());
                var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.AUTO);
                var segment=new RoadGraph.Segment(a,b,edge);graph.insert(graph.revision(),segment);segments.add(segment);a=b;
            }
            long inserted=System.nanoTime();
            for(var s:segments)if(!s.equals(graph.segment(s.edge().id())))throw new AssertionError("Lost edge");
            long looked=System.nanoTime();var pick=segments.get(segments.size()/2);graph.replace(graph.revision(),List.of(pick),List.of(pick),owner);
            long updated=System.nanoTime();var loaded=RoadGraph.restore(graph.revision(),segments);long restored=System.nanoTime();
            if(loaded.nodes().size()!=n||loaded.edges().size()!=n-1)throw new AssertionError("Topology changed after restore");
            result.add(String.format(Locale.ROOT,"%d,%d,%.3f,%.3f,%.3f,%.3f",n,n-1,(inserted-start)/1e6,(looked-inserted)/1e6,(updated-looked)/1e6,(restored-updated)/1e6));
        }
        var path=Path.of(args[0]);Files.createDirectories(path.getParent());Files.write(path,result);for(var line:result)System.out.println(line);
    }
}
