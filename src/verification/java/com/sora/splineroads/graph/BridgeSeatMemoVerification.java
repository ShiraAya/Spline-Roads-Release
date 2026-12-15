package com.sora.splineroads.graph;

import java.util.*;

/** Bit-exact original foundation selection versus per-call memoization, using
 * real SPUI seats and the layer/coverage boundaries that must remain strict. */
public final class BridgeSeatMemoVerification {
 private record Query(Point3 head,double width,List<RoadEnvelope.Deck> roads,double rightX,double rightZ,String name){}
 private static long originalTargets,originalClips,oldNanos,newNanos;
 private static int checks;
 private static RoadEnvelope.Deck projected(RoadEnvelope.Deck f){return new RoadEnvelope.Deck(new Point3(f.a().x(),0,f.a().z()),new Point3(f.b().x(),0,f.b().z()),new Point3(f.c().x(),0,f.c().z()),0,-1);}
 private static double original(Query q){
  var head=q.head();var roads=q.roads();var at=new Point3(head.x(),0,head.z());
  var foot=BridgePiers.post(at,q.width(),1,q.rightX(),q.rightZ()).collision().stream().map(BridgeSeatMemoVerification::projected).toList();
  var candidates=roads.stream().filter(RoadEnvelope.Deck::plantingSeat).filter(d->d.containsXZ(head)&&d.yAt(head)<head.y()-.4)
   .sorted(Comparator.comparingDouble((RoadEnvelope.Deck d)->d.yAt(head)).reversed()).toList();
  for(var center:candidates){
   originalTargets++;double target=center.yAt(head),low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
   List<RoadEnvelope.Deck> remaining=foot;
   for(var road:roads){
    if(!road.plantingSeat()||Math.abs(road.yAt(head)-target)>RoadEnvelope.THICKNESS)continue;
    var overlap=new ArrayList<Point3>();for(var f:foot)overlap.addAll(RoadEnvelope.overlap(road,f));
    if(overlap.size()<3)continue;
    for(var p:overlap){low=Math.min(low,p.y());high=Math.max(high,p.y());}
    var cut=projected(road);var next=new ArrayList<RoadEnvelope.Deck>();
    for(var f:remaining){originalClips++;next.addAll(RoadEnvelope.subtract(f,cut));}remaining=next;
   }
   if(remaining.isEmpty()&&high<head.y()-.4&&high-low<=RoadEnvelope.THICKNESS+1e-7)return low;
  }
  return Double.NaN;
 }
 private static void same(Query q){
  long start=System.nanoTime();double a=original(q);oldNanos+=System.nanoTime()-start;
  start=System.nanoTime();double b=BridgePiers.seatHeight(q.head(),q.width(),q.roads(),q.rightX(),q.rightZ());newNanos+=System.nanoTime()-start;checks++;
  if(Double.doubleToLongBits(a)!=Double.doubleToLongBits(b))throw new AssertionError(q.name()+" old="+a+" new="+b);
 }
 private static List<Query> real(){
  var queries=new ArrayList<Query>();var style=InterchangeLayout.Style.SPUI;
  for(double angle:new double[]{0,.37}){
   var plan=InterchangeLayout.place(style,new UUID(0,9301),new Point3(3200.25,64,1800.25),angle,false,5,false,InterchangeLayout.MainRoadOptions.defaults(style));
   var decks=new ArrayList<RoadEnvelope.Deck>();
   for(var road:plan.roads()){
    var form=road.edge().surfaceForm();var path=road.ribbon();
    var actual=form==null?RoadEnvelope.decks(path,road.edge().profile(),5):form.decks(road.start().position(),5,path,road.edge().profile());
    for(var d:actual)if(d.plantingSeat())decks.add(d);
   }
   var index=new DeckClipIndex(decks);
   for(int i=0;i<decks.size();i+=3){
    var deck=decks.get(i);
    for(var position:List.of(deck.a(),deck.a().mix(deck.b(),.5),deck.a().add(deck.b()).add(deck.c()).mul(1d/3))){
     var head=position.add(new Point3(0,8,0));double footing=2.15,rx=-Math.sin(angle),rz=Math.cos(angle);
     var points=BridgePiers.post(head,footing,1,rx,rz).bottom();var local=new ArrayList<RoadEnvelope.Deck>();
     index.collect(points.get(0),points.get(1),points.get(2),points.get(3),local);
     queries.add(new Query(head,footing,List.copyOf(local),rx,rz,"SPUI seat edge "+angle+" triangle="+i+" position="+position));
    }
   }
   for(var road:plan.roads()){
    if(road.edge().structure()!=RoadGraph.Structure.ELEVATED&&!road.edge().laneConnector())continue;
    var path=road.ribbon();double width=road.edge().profile().width();
    for(double distance=12;distance<path.length();distance+=24){
     var row=path.station(distance);double first=width*row.widthScale()/2+1.4;
     for(double lateral:new double[]{0,first,-first,first+2,-first-2,first+6,-first-6,first+10,-first-10}){
      var position=BridgePiers.physicalOffset(row,lateral);var head=new Point3(position.x(),row.center().y()-.65,position.z());
      double footing=lateral==0?1.9:2.15;var points=BridgePiers.post(head,footing,1,row.rightX(),row.rightZ()).bottom();var local=new ArrayList<RoadEnvelope.Deck>();
      index.collect(points.get(0),points.get(1),points.get(2),points.get(3),local);
      queries.add(new Query(head,footing,List.copyOf(local),row.rightX(),row.rightZ(),"SPUI "+angle+" "+road.edge().interchange().name()+" d="+distance+" lateral="+lateral));
     }
    }
   }
  }
  return queries;
 }
 private static List<RoadEnvelope.Deck> rectangle(double x,double z,double width,double length,double height,double grade,boolean seat){
  var a=new Point3(x-width/2,height-grade*length/2,z-length/2);var b=new Point3(x+width/2,height-grade*length/2,z-length/2);
  var c=new Point3(x+width/2,height+grade*length/2,z+length/2);var d=new Point3(x-width/2,height+grade*length/2,z+length/2);
  return List.of(new RoadEnvelope.Deck(a,b,c,5,0,RoadEnvelope.THICKNESS,seat,false),new RoadEnvelope.Deck(a,c,d,5,0,RoadEnvelope.THICKNESS,seat,false));
 }
 public static void main(String[] args){
  var real=real();for(var q:real)same(q);
  System.out.println("Real SPUI footing queries="+real.size()+", original target trials="+originalTargets+", original subtraction calls="+originalClips);
  var tests=new ArrayList<Query>();
  for(int mode=0;mode<8;mode++)for(double height:new double[]{0,64,Math.nextUp(64d)})for(double grade:new double[]{0,.02,.18,.35}){
   var roads=new ArrayList<RoadEnvelope.Deck>(rectangle(0,0,mode%2==0?1.8:4,8,height,grade,true));
   roads.addAll(rectangle(0,0,4,8,height-2,0,true));
   if((mode&2)!=0)roads.addAll(rectangle(0,0,4,8,height+RoadEnvelope.THICKNESS,grade/2,true));
   if((mode&4)!=0){roads.addAll(roads.stream().map(d->new RoadEnvelope.Deck(d.a().add(new Point3(0,Math.ulp(height),0)),d.b().add(new Point3(0,Math.ulp(height),0)),d.c().add(new Point3(0,Math.ulp(height),0)),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact())).toList());Collections.reverse(roads);}
   for(double y:new double[]{height+.35,height+.6,height+8})tests.add(new Query(new Point3(0,y,0),2.15,roads,0,1,"synthetic mode="+mode+" h="+height+" grade="+grade+" head="+y));
  }
  for(var q:tests)same(q);
  boundaries();
  System.out.println("Bridge seat memo verification passed: "+checks+" bit-exact checks; oldMs="+oldNanos/1e6+" newMs="+newNanos/1e6);
 }
 private static void boundaries(){
  for(double zero:new double[]{0d,-0d}){
   var a=new Point3(-4,zero,-4);var b=new Point3(4,zero,-4);var c=new Point3(4,zero,4);var d=new Point3(-4,zero,4);
   var surface=new ArrayList<>(List.of(new RoadEnvelope.Deck(a,b,c,5,0,.35,true,false),new RoadEnvelope.Deck(a,c,d,5,0,.35,true,false)));
   same(new Query(new Point3(0,8,0),2.15,surface,0,1,"signed zero "+Double.doubleToLongBits(zero)));
   // A zero-area extra face has NaN height. Preserve the original !(x > limit)
   // selection semantics as well as the eventual finite/NaN result.
   surface.add(new RoadEnvelope.Deck(a,a,c,5,0,.35,true,false));
   same(new Query(new Point3(0,8,0),2.15,surface,0,1,"degenerate extra surface"));
  }
  for(double upper:new double[]{Math.nextDown(.35),.35,Math.nextUp(.35)}){
   var surfaces=new ArrayList<>(rectangle(0,0,4,8,0,0,true));surfaces.addAll(rectangle(0,0,4,8,upper,0,true));
   same(new Query(new Point3(0,8,0),2.15,surfaces,0,1,"exact layer inclusion "+upper));
   Collections.reverse(surfaces);same(new Query(new Point3(0,8,0),2.15,surfaces,0,1,"reversed exact layer inclusion "+upper));
  }
  var lateSlope=new ArrayList<>(rectangle(0,0,4,8,0,0,true));lateSlope.addAll(rectangle(0,0,4,8,0,.5,true));
  var query=new Query(new Point3(0,8,0),2.15,lateSlope,0,1,"late slope after complete coverage");same(query);
  if(!Double.isNaN(BridgePiers.seatHeight(query.head(),query.width(),query.roads(),query.rightX(),query.rightZ())))throw new AssertionError("late slope was skipped after completing coverage");checks++;
  same(new Query(new Point3(0,8,0),2.15,List.of(),0,1,"empty candidate list"));
 }
}
