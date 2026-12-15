package com.sora.splineroads.graph;
import java.util.*;
/** CPU-only contact construction benchmark; timings do not measure client FPS. */
public final class TunnelRoofContactBenchmark {
 static TunnelRoofContact.Shell model(double x,double length) {
  var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64.2,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+length,64.2,0));
  var curve=RoadCurve.line(a.position(),b.position());var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,6,RoadGraph.Structure.TUNNEL);
  var path=new RoadGraph.Segment(a,b,edge).ribbon();var spans=new ArrayList<RoadCut.Span>();
  for(int i=0;i<length;i++)spans.add(new RoadCut.Span(i,Math.min(i+1,length),6,6,6,true));
  var parts=new ArrayList<RoadFixtures.Part>();RoadCut.fittings(parts,path,edge.withExcavation(new RoadCut.Layout(true,spans)));return new TunnelRoofContact.Shell(parts,edge.profile().width());
 }
 public static void main(String[] args) {
  var own=model(0,100);var shortPeer=model(100,16);var longPeer=model(100,2000);
  var cases=List.of(List.<TunnelRoofContact.Shell>of(),List.of(shortPeer),List.of(longPeer));
  double[][] times=new double[3][51];int[] faces=new int[3],queries=new int[3];
  for(int round=-100;round<51;round++)for(int shift=0;shift<3;shift++) {
   int c=Math.floorMod(round+shift,3);var neighbors=cases.get(c);int[] calls={0};
   long start=System.nanoTime();var mesh=TunnelRoofContact.generate(own,(x,z,l,h)->{calls[0]++;return new TunnelRoofContact.Cover(Math.ceil(h-1e-7),"minecraft:stone");},neighbors);
   long duration=System.nanoTime()-start;if(round>=0)times[c][round]=duration/1e6;faces[c]=mesh.size();queries[c]=calls[0];
  }
  for(int c=0;c<3;c++){Arrays.sort(times[c]);System.out.printf(Locale.ROOT,"peerParts=%d faces=%d terrainReads=%d median_ms=%.3f p95_ms=%.3f%n",cases.get(c).isEmpty()?0:cases.get(c).get(0).parts().size(),faces[c],queries[c],times[c][25],times[c][48]);}
 }
}
