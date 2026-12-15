package com.sora.splineroads.graph;
import java.util.*;
public final class FreeRampPerformanceVerification {
 static volatile Object sink;
 static final UUID OWNER=new UUID(123,234);
 static CrossSection profile(CrossSection.RoadClass type,int count){var bs=new ArrayList<CrossSection.Band>();for(int i=0;i<count;i++)bs.add(new CrossSection.Band("lane"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));return new CrossSection("bench"+type+count,1,bs,false,Map.of(),type);}
 static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p){var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),p,5));}
 static void bench(String name,Runnable task,int warm,int count){for(int i=0;i<warm;i++)task.run();var times=new double[count];var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();long start=bean.getThreadAllocatedBytes(Thread.currentThread().getId());for(int i=0;i<count;i++){long t=System.nanoTime();task.run();times[i]=(System.nanoTime()-t)/1e6;}long bytes=bean.getThreadAllocatedBytes(Thread.currentThread().getId())-start;Arrays.sort(times);System.out.printf(java.util.Locale.ROOT,"%s,median_ms=%.3f,p95_ms=%.3f,allocated_KiB=%.1f,iterations=%d%n",name,times[count/2],times[Math.min(count-1,(int)Math.ceil(count*.95)-1)],bytes/1024./count,count);}
 public static void main(String[]args){
  System.out.println("Pure geometry benchmark; does not measure rendering FPS. Warmup precedes each case; medians/p95 are descriptive, no absolute time gate.");
  System.out.println("java="+System.getProperty("java.version")+",vm="+System.getProperty("java.vm.name")+",heap_MiB="+Runtime.getRuntime().maxMemory()/1048576+",available_processors="+Runtime.getRuntime().availableProcessors());
  var p=profile(CrossSection.RoadClass.RAMP,1);var free=new RoadGraph();
  var simple=new FreeRampDraft(UUID.randomUUID(),TerminalSpec.free(new Point3(0,64,0)),TerminalSpec.free(new Point3(250,70,100)),List.of(),p,RoadGraph.Structure.AUTO,5,true,false);
  bench("drag_preview_free_280m_0point",()->sink=FreeRampGeometry.preview(simple,free),40,120);
  var one=new FreeRampDraft(UUID.randomUUID(),TerminalSpec.free(new Point3(0,64,0)),TerminalSpec.free(new Point3(250,70,100)),List.of(new RampWaypoint(new Point3(110,67,70))),p,RoadGraph.Structure.AUTO,5,true,false);
  bench("new_free_280m_1point",()->sink=FreeRampGeometry.solve(one,free),40,120);
  var host=road(new Point3(-200,60,0),new Point3(400,72,0),profile(CrossSection.RoadClass.HIGHWAY,3));var g=RoadGraph.restore(1,List.of(host));
  var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),200.04,"lane2",1,TaperMode.AUXILIARY,32,14,new Point3(0,64,4),null);
  var attach=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(new Point3(230,82,120)),List.of(new RampWaypoint(new Point3(90,65,35))),p,RoadGraph.Structure.AUTO,5,true,false);
  bench("new_lane_guard_280m",()->sink=FreeRampGeometry.solve(attach,g),30,80);
  var dragPoints=new ArrayList<RampWaypoint>();for(int i=1;i<=5;i++)dragPoints.add(new RampWaypoint(new Point3(i*38,64+i*2.5,Math.sin(i*.4)*65)));
  var drag=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(new Point3(230,82,120)),dragPoints,p,RoadGraph.Structure.AUTO,5,true,false);
  bench("drag_preview_lane_guard_280m_5points",()->sink=FreeRampGeometry.preview(drag,g),40,120);
  var drop=attach.withStartTerminal(terminal.withTaperMode(TaperMode.LANE_DROP));
  bench("new_lane_drop_280m",()->sink=FreeRampGeometry.solve(drop,g),40,120);
  var cross1=road(new Point3(0,64,-50),new Point3(0,64,50),profile(CrossSection.RoadClass.HIGHWAY,2));var cross2=road(new Point3(200,70,-50),new Point3(200,70,50),profile(CrossSection.RoadClass.HIGHWAY,2));var roads=RoadGraph.restore(2,List.of(cross1,cross2));
  var mixed=new FreeRampDraft(UUID.randomUUID(),TerminalSpec.free(new Point3(-150,64,0)),TerminalSpec.free(new Point3(350,64,0)),List.of(new RampWaypoint(new Point3(200,64,0),ElevationMode.LOCKED_Y,1)),p,RoadGraph.Structure.AUTO,5,true,false);
  bench("new_mixed_crossings_500m",()->sink=FreeRampGeometry.solve(mixed,roads),20,60);
  var wps=new ArrayList<RampWaypoint>();for(int i=1;i<=500;i++)wps.add(new RampWaypoint(new Point3(i*10,64,Math.sin(i*.03)*30)));
  var many=new FreeRampDraft(UUID.randomUUID(),TerminalSpec.free(new Point3(0,64,0)),TerminalSpec.free(new Point3(5010,64,Math.sin(501*.03)*30)),wps,p,RoadGraph.Structure.AUTO,5,true,false);
  bench("drag_preview_500_waypoints_5km",()->sink=FreeRampGeometry.preview(many,free),5,20);
  bench("new_500_waypoints_5km",()->sink=FreeRampGeometry.solve(many,free),5,20);
  var first=(FreeRampGeometry.Result)sink;System.out.println("last_result_curves="+first.curves().size()+",valid="+first.valid());
 }
}
