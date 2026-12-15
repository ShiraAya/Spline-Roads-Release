package com.sora.splineroads.graph;

import java.util.*;

/** The former polygon loop is the oracle, including its original ordering,
 * degeneracy tests and final triangulation. No area-only comparison suffices. */
public final class LaneClipExactVerification {
    private static int checks,cases;
    private static long fullPairs,candidatePairs,oldNanos,lazyNanos,indexedNanos;
    public static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    public static List<RoadEnvelope.Deck> original(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> masks){
        if(masks.isEmpty())return List.of(face);
        var initial=List.of(face.a(),face.b(),face.c());
        List<List<Point3>> pieces=List.of(initial);
        for(var cut:masks){
            var next=new ArrayList<List<Point3>>();
            for(var piece:pieces)next.addAll(RoadEnvelope.subtractPolygon(face,piece,cut));
            pieces=next;if(pieces.isEmpty())break;
        }
        if(pieces.size()==1&&pieces.get(0)==initial)return List.of(face);
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var polygon:pieces)for(int i=2;i<polygon.size();i++){
            var triangle=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
            if(Math.abs(triangle.area())>1e-10)result.add(triangle);
        }
        return result;
    }
    public static void compare(String label,List<RoadEnvelope.Deck> faces,Map<Integer,List<RoadEnvelope.Deck>> masks){
        var snapshot=new HashMap<Integer,List<RoadEnvelope.Deck>>();masks.forEach((strip,values)->snapshot.put(strip,List.copyOf(values)));
        var old=new ArrayList<RoadEnvelope.Deck>();long start=System.nanoTime();
        for(var face:faces)old.addAll(original(face,masks.getOrDefault(face.strip(),List.of())));
        oldNanos+=System.nanoTime()-start;
        var lazy=new ArrayList<RoadEnvelope.Deck>();start=System.nanoTime();
        for(var face:faces)lazy.addAll(LaneJunctions.clip(face,masks.getOrDefault(face.strip(),List.of())));
        lazyNanos+=System.nanoTime()-start;
        start=System.nanoTime();var indexed=LaneJunctions.clipAll(faces,masks);indexedNanos+=System.nanoTime()-start;
        check(old.equals(lazy),label+": allocation optimization changed ordered triangles");
        check(old.equals(indexed),label+": broad phase changed ordered triangles");
        check(snapshot.equals(masks),label+": original masks changed");
        var indexes=new HashMap<Integer,DeckClipIndex>();var near=new ArrayList<RoadEnvelope.Deck>();
        for(var face:faces){
            var cuts=masks.getOrDefault(face.strip(),List.of());fullPairs+=cuts.size();
            if(cuts.size()<24){candidatePairs+=cuts.size();continue;}
            var index=indexes.computeIfAbsent(face.strip(),strip->new DeckClipIndex(cuts));near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);candidatePairs+=near.size();
            int previous=-1;
            for(var cut:near){
                int at=previous+1;while(at<cuts.size()&&cuts.get(at)!=cut)at++;
                check(at<cuts.size(),label+": mask identity, order or duplicate entry changed");previous=at;
            }
        }
        cases++;
    }
    private static List<RoadEnvelope.Deck> rectangle(double x0,double z0,double x1,double z1,double y,int strip){
        var a=new Point3(x0,y,z0);var b=new Point3(x1,y,z0);var c=new Point3(x1,y,z1);var d=new Point3(x0,y,z1);
        return List.of(new RoadEnvelope.Deck(a,b,c,5,strip),new RoadEnvelope.Deck(a,c,d,5,strip));
    }
    public static void boundaries(){
        for(double origin:new double[]{0,-16,60000.25})for(double gap:new double[]{-1e-6,-1e-8,0,1e-8,1e-6})for(double rise:new double[]{0,9e-6,11e-6,1}){
            var faces=rectangle(origin,origin,origin+8,origin+2,-48,1);var cuts=new ArrayList<RoadEnvelope.Deck>();
            cuts.addAll(rectangle(origin+8+gap,origin,origin+16,origin+2,-48+rise,1));
            cuts.addAll(rectangle(origin+2,origin-1,origin+3,origin+3,-48,1));cuts.add(cuts.get(2));
            var point=new Point3(origin,-48,origin);cuts.add(new RoadEnvelope.Deck(point,point,point,5,1));
            for(int i=0;i<32;i++)cuts.addAll(rectangle(origin+24+i*2,origin-3,origin+25+i*2,origin+3,-48,1));
            compare("touch/level "+origin+"/"+gap+"/"+rise,faces,Map.of(1,cuts));
            Collections.reverse(cuts);compare("reversed touch/level "+origin+"/"+gap+"/"+rise,faces,Map.of(1,cuts));
        }
        var faces=new ArrayList<RoadEnvelope.Deck>();faces.addAll(rectangle(-8,-2,8,2,0,1));
        var point=new Point3(-0.0,0,-0.0);faces.add(new RoadEnvelope.Deck(point,point,point,0,1));
        faces.add(new RoadEnvelope.Deck(new Point3(0,0,0),new Point3(1e-10,0,0),new Point3(0,0,1e-10),0,1));
        compare("no masks",faces,Map.of());
        for(int size:new int[]{1,23,24,25}){
            var masks=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<size;i++)masks.add(rectangle(i-10,-1,i-9,3,0,1).get(i&1));
            compare("index threshold "+size,faces,Map.of(1,masks));
        }
        var broad=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<17000;i++)broad.addAll(rectangle(-10000+i*.01,-10000,10000,10000,i==16999?0:8,1));
        compare("bounded index fallback and later coplanar cut",faces,Map.of(1,broad));
    }
    public static void report(){
        System.out.printf(Locale.ROOT,"LANE_CLIP_EXACT cases=%d checks=%d fullMaskPairs=%d candidatePairs=%d originalMs=%.3f lazyMs=%.3f indexedMs=%.3f%n",cases,checks,fullPairs,candidatePairs,oldNanos/1e6,lazyNanos/1e6,indexedNanos/1e6);
    }
    public static void main(String[]args){boundaries();report();}
    private LaneClipExactVerification(){}
}
