package com.sora.splineroads.graph;

import java.util.*;

/** Checks the broad phase against the original full scan, not against its own bounds. */
public final class DeckColumnIndexVerification {
    private static int checks;
    private static volatile long consumed;
    private static void check(boolean value,String note){if(!value)throw new AssertionError(note);checks++;}
    private static RoadEnvelope.Deck triangle(double x,double z,double y,double width,double length,boolean reversed){
        var a=new Point3(x,y,z);var b=new Point3(x+width,y+.2,z);var c=new Point3(x,y-.4,z+length);
        return reversed?new RoadEnvelope.Deck(c,b,a,5,0):new RoadEnvelope.Deck(a,b,c,5,0);
    }
    private static List<RoadEnvelope.Deck> touches(Collection<RoadEnvelope.Deck> faces,int x,int z){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var f:faces)if(f.flatOverColumn(x,z)||f.heights(x,z,x+1,z+1)!=null)result.add(f);
        return result;
    }
    private static void compare(List<RoadEnvelope.Deck> source,int x,int z,DeckColumnIndex index){
        var actual=new ArrayList<RoadEnvelope.Deck>();index.collect(x,z,actual);
        check(touches(source,x,z).equals(touches(actual,x,z)),"column candidates changed exact contacts/order at "+x+","+z);
    }
    public static int run(){
        checks=0;
        var faces=new ArrayList<RoadEnvelope.Deck>();var random=new Random(0x5eac01);
        for(int i=0;i<80;i++)faces.add(triangle(random.nextDouble()*70-35,random.nextDouble()*70-35,
                60+random.nextDouble()*20,.01+random.nextDouble()*40,.01+random.nextDouble()*40,(i&1)!=0));
        // Integer chunk edges, sub-block ribbons, reversed winding and overlapping heights.
        faces.add(triangle(-16,-32,65,16,32,false));faces.add(triangle(-16,-32,72,16,32,true));
        faces.add(triangle(15.99,-.005,64,.02,.01,false));
        faces.add(new RoadEnvelope.Deck(new Point3(-32,64,-32),new Point3(32,64,-32),new Point3(-32,64,32),5,0));
        // The oversized fallback is interleaved with normal faces, so relative order matters.
        faces.add(3,triangle(-4096,-4096,62,8192,8192,true));
        var source=List.copyOf(faces);var index=new DeckColumnIndex(source);
        for(int x=-36;x<=36;x+=3)for(int z=-36;z<=36;z+=4)compare(source,x,z,index);
        for(int x:new int[]{-33,-32,-31,-17,-16,-15,-1,0,1,15,16,17,31,32})
            for(int z:new int[]{-33,-32,-16,-1,0,15,16,31,32})compare(source,x,z,index);
        var huge=new DeckColumnIndex(List.of(triangle(-500000,-500000,64,1000000,1000000,false)));
        check(huge.references()==1,"oversized faces must use bounded fallback storage");
        compare(List.of(triangle(-500000,-500000,64,1000000,1000000,false)),0,-1,huge);
        var repeatedWide=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<256;i++)repeatedWide.add(triangle(i*512,0,64,256,256,false));
        var bounded=new DeckColumnIndex(repeatedWide);
        check(bounded.references()<=DeckColumnIndex.MAX_REFERENCES,"the complete index must respect its aggregate reference budget");
        compare(repeatedWide,200*512+4,4,bounded);
        cacheLifecycle();
        return checks;
    }
    private static void cacheLifecycle(){
        var source=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<32;i++)source.add(triangle(i-16,-4,64,2,8,false));
        var old=List.copyOf(source);var edited=old.stream().map(f->new RoadEnvelope.Deck(
                f.a().add(new Point3(0,3,0)),f.b().add(new Point3(0,3,0)),f.c().add(new Point3(0,3,0)),5,0)).toList();
        var output=new ArrayList<RoadEnvelope.Deck>();var cache=new DeckColumnIndex.Cache(2,10000);
        cache.collect(old,0,0,output);var first=List.copyOf(output);output.clear();
        cache.collect(old,0,0,output);
        check(cache.stats().misses()==1&&cache.stats().hits()==1&&output.equals(first),"immutable source reuses its index");
        output.clear();cache.collect(edited,0,0,output);
        check(output.stream().allMatch(f->f.a().y()==67),"road replacement cannot reuse old collision heights");
        output.clear();cache.collect(old,0,0,output);
        check(output.equals(first)&&cache.stats().misses()==2,"undo may reuse only the exact original immutable geometry");
        var replacement=new ArrayList<>(old);output.clear();cache.collect(replacement,0,0,output);
        check(cache.stats().misses()==3&&cache.stats().entries()==2,"equal lists with different identities and cache capacity are respected");
        var anotherWorld=new DeckColumnIndex.Cache();output.clear();anotherWorld.collect(edited,0,0,output);
        check(anotherWorld.stats().misses()==1&&anotherWorld.stats().hits()==0,"world indexes do not share cache entries");
        var tinyBudget=new DeckColumnIndex.Cache(16,1);output.clear();tinyBudget.collect(old,0,0,output);
        check(tinyBudget.stats().entries()==0&&touches(output,0,0).equals(touches(first,0,0)),"over-budget geometry remains correct without being retained");
        tinyBudget.collect(old,1,0,new ArrayList<>());
        check(tinyBudget.stats().misses()==0,"an uncachable source must not rebuild and reject an index on every query");
        var oversized=Collections.nCopies(DeckColumnIndex.MAX_REFERENCES+1,old.get(16));
        var oversizedCache=new DeckColumnIndex.Cache();output.clear();oversizedCache.collect(oversized,0,0,output);
        check(output.size()==oversized.size()&&oversizedCache.stats().misses()==0,"oversized lists bypass index allocation altogether");
        var simple=new DeckColumnIndex.Cache();output.clear();simple.collect(old.subList(0,2),-16,-4,output);
        check(output.equals(old.subList(0,2))&&simple.stats().entries()==0,"small straight-road lists retain the cheap direct path");
    }
    private static List<RoadEnvelope.Deck> curvedRoad(int meters,boolean slope){
        var start=new Point3(-meters/2.0,64,-25);var end=new Point3(meters/2.0,slope?88:64,25);
        var curve=new RoadCurve(start,new Point3(-meters/6.0,64,meters/3.0),
                new Point3(meters/6.0,slope?88:64,-meters/3.0),end);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        return RoadEnvelope.decks(RoadRibbon.of(curve),profile,5);
    }
    private static List<Footprint.Cell> routeColumns(List<RoadEnvelope.Deck> faces){
        var cells=new LinkedHashSet<Footprint.Cell>();
        for(var f:faces){
            var c=f.a().mix(f.b(),.5).mix(f.c(),1.0/3);
            cells.add(new Footprint.Cell((int)Math.floor(c.x()),(int)Math.floor(c.z())));
        }
        return List.copyOf(cells);
    }
    // Mirrors SpatialRoads' exact per-column triangle work, omitting only Minecraft
    // shape object allocation. Bounds, subcell precision and run merging are unchanged.
    private static long contacts(Collection<RoadEnvelope.Deck> faces,int x,int z){
        long hash=1;
        for(var face:faces){
            if(face.flatOverColumn(x,z)){hash=31*hash+Double.doubleToLongBits(face.a().y());continue;}
            if(face.heights(x,z,x+1,z+1)==null)continue;
            int n=Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()))-
                    Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>1e-5?8:4;
            for(int j=0;j<n;j++){
                double z0=z+(double)j/n,z1=z+(j+1.0)/n;int begin=0;double[] span=null;
                for(int i=0;i<=n;i++){
                    var next=i==n?null:face.heights(x+(double)i/n,z0,x+(i+1.0)/n,z1);
                    if(Arrays.equals(span,next))continue;
                    if(span!=null){hash=31*hash+Double.doubleToLongBits(span[0]);hash=31*hash+Double.doubleToLongBits(span[1]);hash=31*hash+begin*31L+i;}
                    begin=i;span=next;
                }
            }
        }
        return hash;
    }
    private static long sweep(List<RoadEnvelope.Deck> source,List<Footprint.Cell> cells,DeckColumnIndex.Cache cache){
        long hash=1;
        for(var cell:cells){
            var candidates=new LinkedHashSet<RoadEnvelope.Deck>();
            if(cache==null)candidates.addAll(source);else cache.collect(source,cell.x(),cell.z(),candidates);
            hash=31*hash+contacts(candidates,cell.x(),cell.z());
        }
        consumed=hash;return hash;
    }
    private static double median(double[] values){Arrays.sort(values);return values[values.length/2];}
    private static void benchmark(){
        System.out.println("meters,graded,source_faces,columns,old_candidates,new_candidates,old_ms,new_ms");
        for(int meters:new int[]{100,1000})for(boolean graded:new boolean[]{false,true}){
            var source=curvedRoad(meters,graded);var cells=routeColumns(source);var cache=new DeckColumnIndex.Cache();
            long oldCount=(long)source.size()*cells.size(),newCount=0;
            for(var c:cells){var candidates=new ArrayList<RoadEnvelope.Deck>();cache.collect(source,c.x(),c.z(),candidates);newCount+=candidates.size();}
            check(sweep(source,cells,null)==sweep(source,cells,cache),"cold-column benchmark contacts must match exactly");
            for(int warm=0;warm<4;warm++){sweep(source,cells,null);sweep(source,cells,cache);}
            double[] oldTimes=new double[7],newTimes=new double[7];
            for(int run=0;run<7;run++){
                long t=System.nanoTime();sweep(source,cells,run%2==0?null:cache);double first=(System.nanoTime()-t)/1e6;
                t=System.nanoTime();sweep(source,cells,run%2==0?cache:null);double second=(System.nanoTime()-t)/1e6;
                oldTimes[run]=run%2==0?first:second;newTimes[run]=run%2==0?second:first;
            }
            System.out.printf(Locale.ROOT,"%d,%s,%d,%d,%d,%d,%.3f,%.3f%n",meters,graded,source.size(),cells.size(),oldCount,newCount,median(oldTimes),median(newTimes));
        }
    }
    public static void main(String[] args){
        System.out.println("Deck column index checks: "+run());
        if(args.length>0&&args[0].equals("benchmark"))benchmark();
    }
    private DeckColumnIndexVerification(){}
}
