package com.sora.splineroads.graph;
import java.util.*;
/** Indexing the branch faces must preserve every repeated mask in its
 * original supplier/pavement/face order, and therefore the exact final
 * ordered triangles. The oracle retains the former full Cartesian loop. */
public final class InterchangePavementIndexVerification {
 static long pairs,candidates,retained;static int cases,checks;static boolean duplicate;
 static long mouthPairs,mouthCandidates,mouthOldNanos,mouthNewNanos;static int mouthCases,mouthChecks;
 public static void compareMouth(String label,List<RoadEnvelope.Deck> targets,List<List<RoadEnvelope.Deck>> sources){
  var original=new ArrayList<RoadEnvelope.Deck>();long start=System.nanoTime();
  for(var source:sources)for(var face:source)for(var main:targets){
   mouthPairs++;if(RoadEnvelope.coplanarOverlap(face,main)){original.add(face);break;}
  }
  mouthOldNanos+=System.nanoTime()-start;start=System.nanoTime();
  var index=new DeckClipIndex(targets);var result=new ArrayList<RoadEnvelope.Deck>();
  for(var source:sources)LaneJunctions.appendOverlappingPavement(result,source,index);
  mouthNewNanos+=System.nanoTime()-start;
  mouthChecks++;if(!original.equals(result))throw new AssertionError(label+" ordered mouth pavement changed");
  for(int i=0;i<original.size();i++){mouthChecks++;if(original.get(i)!=result.get(i))throw new AssertionError(label+" mouth identity/order "+i);}
  var nearby=new ArrayList<RoadEnvelope.Deck>();
  for(var source:sources)for(var face:source){nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);mouthCandidates+=nearby.size();}
  mouthCases++;
 }
 public static void mouthReport(){System.out.printf(Locale.ROOT,"MOUTH_PAVEMENT_EXACT cases=%d checks=%d oldPairs=%d candidatePairs=%d oldMs=%.3f indexedMs=%.3f%n",mouthCases,mouthChecks,mouthPairs,mouthCandidates,mouthOldNanos/1e6,mouthNewNanos/1e6);}
 static void check(boolean yes,String label){checks++;if(!yes)throw new AssertionError(label);}
 static Map<Integer,List<RoadEnvelope.Deck>> original(List<RoadEnvelope.Deck> faces,List<List<RoadEnvelope.Deck>> suppliers){
  var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
  for(var supplier:suppliers)for(var pavement:supplier)for(var face:faces){
   pairs++;if(RoadEnvelope.coplanarOverlap(face,pavement))masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(pavement);
  }return masks;
 }
 static Map<Integer,List<RoadEnvelope.Deck>> indexed(List<RoadEnvelope.Deck> faces,List<List<RoadEnvelope.Deck>> suppliers){
  var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();var targets=new DeckClipIndex(faces);var nearby=new ArrayList<RoadEnvelope.Deck>();
  for(var supplier:suppliers)for(var pavement:supplier){
   nearby.clear();targets.collect(pavement.a(),pavement.b(),pavement.c(),pavement.c(),nearby);candidates+=nearby.size();
   for(var face:nearby)if(RoadEnvelope.coplanarOverlap(face,pavement))masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(pavement);
  }return masks;
 }
 static void compare(String label,List<RoadEnvelope.Deck> faces,List<List<RoadEnvelope.Deck>> suppliers){
  compareMouth(label,faces,suppliers);
  var before=original(faces,suppliers);var after=indexed(faces,suppliers);check(before.equals(after),label+" ordered masks");
  for(var entry:before.entrySet()){
   var a=entry.getValue();var b=after.get(entry.getKey());retained+=a.size();
   for(int i=0;i<a.size();i++)check(a.get(i)==b.get(i),label+" exact mask identity/order "+i);
   duplicate|=a.size()>new HashSet<>(a).size();
  }
  var original=new ArrayList<RoadEnvelope.Deck>();var result=new ArrayList<RoadEnvelope.Deck>();
  for(var face:faces){original.addAll(LaneJunctions.clip(face,before.getOrDefault(face.strip(),List.of())));result.addAll(LaneJunctions.clip(face,after.getOrDefault(face.strip(),List.of())));}
  check(original.equals(result),label+" exact ordered triangle list");cases++;
 }
 static List<RoadEnvelope.Deck> rectangle(double x0,double z0,double x1,double z1,int strip,double y){
  var a=new Point3(x0,y,z0);var b=new Point3(x1,y,z0);var c=new Point3(x1,y,z1);var d=new Point3(x0,y,z1);
  return List.of(new RoadEnvelope.Deck(a,b,c,5,strip),new RoadEnvelope.Deck(a,c,d,5,strip));
 }
 static void duplicateAndLevels(){
  var faces=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<40;i++)faces.addAll(rectangle(i*2-40,-2,i*2-38,2,i/2+1,20));
  faces.add(faces.get(39));faces.add(faces.get(40));
  var one=new ArrayList<RoadEnvelope.Deck>();one.addAll(rectangle(-17,-3,13,0,6,20));one.add(one.get(0));
  var two=new ArrayList<RoadEnvelope.Deck>();two.addAll(rectangle(-12,-1,18,3,7,20));two.addAll(rectangle(-1000,-1000,1000,1000,8,22));
  compare("duplicates-wide-different-level",faces,List.of(one,two));
  Collections.reverse(faces);Collections.reverse(one);Collections.reverse(two);compare("reversed-duplicates",faces,List.of(two,one));
 }
 static void spui(double angle){
  var style=InterchangeLayout.Style.SPUI;var roads=InterchangeLayout.place(style,new UUID(0,120911),new Point3(3500,64,-2500),angle,angle!=0,5,false,InterchangeLayout.MainRoadOptions.defaults(style)).roads();
  var sorted=roads.stream().sorted(Comparator.comparing(r->r.edge().id())).toList();
  var decks=new HashMap<UUID,List<RoadEnvelope.Deck>>();for(var road:roads)decks.put(road.edge().id(),LaneTransfers.originalDecks(road,road.ribbon()));
  for(var road:roads){
   var suppliers=sorted.stream().filter(peer->InterchangeLayout.same(road.edge(),peer.edge())&&InterchangeLayout.suppliesPavement(peer.edge(),road.edge())).map(peer->decks.get(peer.edge().id())).toList();
   compare("spui-"+angle+"-"+road.edge().interchange().name(),decks.get(road.edge().id()),suppliers);
  }
 }
 public static int run(){
  pairs=candidates=retained=0;cases=checks=0;duplicate=false;
  duplicateAndLevels();spui(0);spui(.37);check(duplicate,"fixture did not exercise repeated masks");
  System.out.println("PAVEMENT_ORDER_EXACT cases="+cases+" assertions="+checks+" oldPairs="+pairs+" conservativeCandidates="+candidates+" retainedMaskEntries="+retained+" duplicatesPreserved="+duplicate);
  mouthReport();
  return checks;
 }
 public static void main(String[]args){run();}
 private InterchangePavementIndexVerification(){}
}
