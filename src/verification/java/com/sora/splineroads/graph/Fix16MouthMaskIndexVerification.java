package com.sora.splineroads.graph;
import java.util.*;
/** Same ordered exact clipping, with a conservative per-strip owner broad phase. */
public final class Fix16MouthMaskIndexVerification {
 private static int checks;
 private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
 private static Point3 move(Point3 p,double x,double y,double z){return new Point3(p.x()+x,p.y()+y,p.z()+z);}
 private static RoadEnvelope.Deck shifted(RoadEnvelope.Deck d,double x,double y,double z){return new RoadEnvelope.Deck(move(d.a(),x,y,z),move(d.b(),x,y,z),move(d.c(),x,y,z),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact());}
 private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
 private static void scene(double coordinate,double grade,String section,int seed){
  var rows=new ArrayList<RoadRibbon.Station>();for(int i=0;i<4;i++)rows.add(new RoadRibbon.Station(new Point3(coordinate,64+i*8*grade,coordinate+i*8),1,0,i*8,1,null,grade*.4));
  var path=new RoadRibbon(rows);var profile=profile(section);var physical=RoadEnvelope.decks(path,profile,5);
  var owners=new LinkedHashMap<Integer,List<RoadEnvelope.Deck>>();
  for(int strip=1;strip<rows.size();strip++){
   var group=new ArrayList<RoadEnvelope.Deck>();
   for(var face:physical){
    group.add(face);group.add(shifted(face,0,.2,0));group.add(shifted(face,300,0,100));group.add(shifted(face,0,0,8));
   }
   group.add(physical.get(0));group.add(physical.get(0)); // Duplicate owners retain their original multiplicity.
   Collections.shuffle(group,new Random(seed+strip));owners.put(strip,List.copyOf(group));
  }
  owners.put(-1,List.of(physical.get(0)));owners.put(rows.size(),List.of(physical.get(0)));
  var expected=unindexed(path,profile,physical,owners);var actual=RampMouthSurface.renderMasks(path,profile,physical,owners);
  check(expected.keySet().equals(actual.keySet()),"mask strip set");
  for(var entry:expected.entrySet()){
   var list=actual.get(entry.getKey());check(entry.getValue().size()==list.size(),"mask face count");
   for(int i=0;i<list.size();i++)check(entry.getValue().get(i).equals(list.get(i)),"exact ordered Deck "+section+"/"+grade+"/"+coordinate+"/"+seed+"/"+entry.getKey()+"/"+i);
  }
  check(actual.get(1).size()>owners.get(1).size(),"fixture exercises lifted shared fragments");
 }
 public static int run(){checks=0;
  for(double coordinate:new double[]{0,56132.5})for(double grade:new double[]{0,.02})for(String section:new String[]{"r1","r2_shoulder"})for(int seed:new int[]{0,17})scene(coordinate,grade,section,seed);
  var p=profile("r1");var path=RoadRibbon.fromPoints(List.of(new Point3(0,64,0),new Point3(0,64,8)));
  check(RampMouthSurface.renderMasks(path,p,RoadEnvelope.decks(path,p,5),Map.of()).isEmpty(),"empty owners");return checks;
 }
 public static void main(String[] args){System.out.println("Fix16 mouth mask index verification passed: "+run()+" checks");}
    private static Map<Integer,List<RoadEnvelope.Deck>> unindexed(RoadRibbon path,CrossSection profile,
            List<RoadEnvelope.Deck> physical,Map<Integer,List<RoadEnvelope.Deck>> owners){
        if(owners.isEmpty())return owners;
        var result=new HashMap<Integer,List<RoadEnvelope.Deck>>();var rows=path.stations();
        var fragments=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        for(var face:physical)for(var owner:owners.getOrDefault(face.strip(),List.of())){
            if(!RoadEnvelope.coplanarOverlap(face,owner))continue;
            addTriangles(fragments.computeIfAbsent(face.strip(),k->new ArrayList<>()),RoadEnvelope.overlap(face,owner),face);
        }
        for(var entry:owners.entrySet()){
            int strip=entry.getKey();if(strip<1||strip>=rows.size())continue;
            // Keep the ordinary coplanar masks, including transfer areas already
            // removed from the physical deck. Extra lifted masks are restricted
            // to the exact fragments which a host physically owns.
            var a=rows.get(strip-1);var b=rows.get(strip);var masks=new ArrayList<>(entry.getValue());double left=-profile.width()/2;
            var index=new DeckClipIndex(fragments.getOrDefault(strip,List.of()));
            for(var band:profile.bands()){
                double right=left+band.width(),middle=(left+right)/2;var fa=path.band(a,middle);var fb=path.band(b,middle);var rise=new Point3(0,band.height(),0);
                var al=fa.at(left).add(rise);var ar=fa.at(right).add(rise);var bl=fb.at(left).add(rise);var br=fb.at(right).add(rise);
                for(var face:List.of(new RoadEnvelope.Deck(al,ar,br,0,strip),new RoadEnvelope.Deck(al,br,bl,0,strip))){
                    var local=new ArrayList<RoadEnvelope.Deck>();index.collect(face.a(),face.b(),face.c(),face.c(),local);
                    for(var owner:local){var shared=RoadEnvelope.overlap(face,owner);if(RoadEnvelope.hasArea(shared))addTriangles(masks,shared,face);}
                }
                left=right;
            }
            if(!masks.isEmpty())result.put(strip,List.copyOf(masks));
        }
        return Map.copyOf(result);
    }
    private static boolean sameClippedVertex(Point3 a,Point3 b){
        // A triangle clip can reconstruct one corner through three successive
        // half-planes. Include both endpoints' accumulated rounding intervals.
        double resolution=8*(Math.max(Math.ulp(a.x()),Math.ulp(b.x()))+Math.max(Math.ulp(a.z()),Math.ulp(b.z())));
        return Math.hypot(b.x()-a.x(),b.z()-a.z())<=resolution;
    }
    private static List<Point3> cleanPolygon(List<Point3> polygon){
        if(polygon.size()<2)return polygon;
        var result=new ArrayList<Point3>();
        for(var p:polygon)if(result.isEmpty()||!sameClippedVertex(result.get(result.size()-1),p))result.add(p);
        if(result.size()>1&&sameClippedVertex(result.get(0),result.get(result.size()-1)))result.remove(result.size()-1);
        return result;
    }
    private static void addTriangles(List<RoadEnvelope.Deck> result,List<Point3> polygon,RoadEnvelope.Deck source){
        polygon=cleanPolygon(polygon);
        for(int i=2;i<polygon.size();i++){
            var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),source.clearance(),source.strip(),source.thickness(),source.plantingSeat(),source.pier(),source.contact());
            if(Math.abs(face.area())>1e-10)result.add(face);
        }
    }
}
