package com.sora.splineroads.editor;
import com.sora.splineroads.graph.*;
import java.util.*;
public final class Fix16GeometryBatchVerification {
 static int checks;
 static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
 static CrossSection profile(String name){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(name)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
 static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile){var c=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1630),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));}
 @SuppressWarnings("unchecked") static int count(SpatialRoads s)throws Exception{var f=SpatialRoads.class.getDeclaredField("sectionKinds");f.setAccessible(true);return ((Map<Long,Integer>)f.get(s)).values().stream().mapToInt(Integer::intValue).sum();}
 static void equivalent(SpatialRoads actual,List<RoadGraph.Segment> roads)throws Exception{
  check(count(actual)==roads.size(),"same-ID replacement corrupted section kind counts");
  check(actual.mapRoadIds().equals(roads.stream().map(r->r.edge().id()).collect(java.util.stream.Collectors.toSet())),"final membership differs");
  try(var expected=new SpatialRoads()){
   expected.installAll(roads);
   for(var road:roads){var id=road.edge().id();check(actual.get(id).segment().equals(road),"authoritative segment was not replaced");
    check(actual.solid(id).equals(expected.solid(id)),"final physical faces differ from a fresh batch for "+id);
    check(actual.ribbon(id).equals(expected.ribbon(id)),"joined frame differs from a fresh batch");
    for(long chunk:actual.get(id).chunks())check(actual.in(chunk).contains(id),"new chunk membership missing");
   }
  }
  for(String name:List.of("pendingLaneDecks","pendingTransfers","pendingAccessJoins")){var f=SpatialRoads.class.getDeclaredField(name);f.setAccessible(true);check(((Collection<?>)f.get(actual)).isEmpty(),"batch left pending "+name);}
  var f=SpatialRoads.class.getDeclaredField("installingBatch");f.setAccessible(true);check(f.getInt(actual)==0,"batch counter did not balance");
 }
 private static void runChecked()throws Exception{
  var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-32,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var c=new RoadGraph.Node(UUID.randomUUID(),new Point3(32,64,0));
  var one=road(a,b,profile("o2_yellow"));var two=road(b,c,profile("o2_yellow"));
  try(var index=new SpatialRoads()){
   index.installAll(List.of(one,two));equivalent(index,List.of(one,two));
   var unchanged=index.get(one.edge().id());index.replaceGeometry(List.of(),List.of(unchanged,unchanged));
   check(index.get(one.edge().id())==unchanged,"unchanged supplied geometry must not be regenerated");equivalent(index,List.of(one,two));
   var wider=new RoadGraph.Segment(one.start(),one.end(),one.edge().withProfile(profile("o6_green")));
   index.replaceGeometry(List.of(),List.of(SpatialRoads.Geometry.of(wider)));equivalent(index,List.of(wider,two));
   index.replaceGeometry(List.of(wider.edge().id()),List.of(SpatialRoads.Geometry.of(one)));equivalent(index,List.of(one,two));
   index.replaceGeometry(List.of(one.edge().id(),two.edge().id()),List.of(SpatialRoads.Geometry.of(two),SpatialRoads.Geometry.of(one)));equivalent(index,List.of(one,two));
   index.replaceGeometry(List.of(one.edge().id()),List.of());equivalent(index,List.of(two));
   var g=SpatialRoads.Geometry.of(one);index.replaceGeometry(List.of(),List.of(g,g));equivalent(index,List.of(one,two));
  }
  System.out.println("PASS geometry batch same-ID/context replacement, membership, pending queues and fresh physical surfaces: "+checks);
 }
 public static int run(){
  checks=0;
  try{runChecked();return checks;}
  catch(RuntimeException failure){throw failure;}
  catch(Exception failure){throw new AssertionError("Geometry batch verification failed",failure);}
 }
 public static void main(String[] args){run();}

}
