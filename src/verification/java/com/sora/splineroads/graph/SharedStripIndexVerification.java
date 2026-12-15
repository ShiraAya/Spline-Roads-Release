package com.sora.splineroads.graph;

import java.util.*;

/** The broad phase must preserve the former all-pairs endpoint contact result. */
public final class SharedStripIndexVerification {
    private static int checks,cases,mouths;
    private static long originalPairs,candidatePairs;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static Set<Integer> allowed(boolean start,boolean end,List<RoadEnvelope.Deck> ramp,Set<Integer> touching){
        if(!start&&!end||touching.isEmpty())return Set.of();
        int last=ramp.stream().mapToInt(RoadEnvelope.Deck::strip).max().orElse(0);
        var result=new HashSet<Integer>();
        if(start)for(int i=1;touching.contains(i);i++)result.add(i);
        if(end)for(int i=last;touching.contains(i);i--)result.add(i);
        return result;
    }
    private static void compare(String label,List<RoadEnvelope.Deck> ramp,List<RoadEnvelope.Deck> main){
        // Keep the former exact nested loop, including every face of a strip.
        var touching=new TreeSet<Integer>();
        for(var a:ramp)for(var b:main){originalPairs++;if(RoadEnvelope.coplanarOverlap(a,b))touching.add(a.strip());}
        var index=new DeckClipIndex(main);var nearby=new ArrayList<RoadEnvelope.Deck>();
        for(var a:ramp){nearby.clear();index.collect(a.a(),a.b(),a.c(),a.c(),nearby);candidatePairs+=nearby.size();}
        for(boolean start:new boolean[]{false,true})for(boolean end:new boolean[]{false,true}){
            var expected=allowed(start,end,ramp,touching);
            check(LaneJunctions.sharedStrips(start,end,ramp,index).equals(expected),label+": indexed contacts changed at "+start+"/"+end);
            check(LaneJunctions.sharedStrips(start,end,ramp,main).equals(expected),label+": list overload changed at "+start+"/"+end);
        }
        cases++;
    }
    private static void rectangle(List<RoadEnvelope.Deck> out,double x0,double z0,double x1,double z1,int strip,double rise,double angle){
        var a=point(x0,z0,rise,angle);var b=point(x1,z0,rise,angle);var c=point(x1,z1,rise,angle);var d=point(x0,z1,rise,angle);
        out.add(new RoadEnvelope.Deck(a,b,c,5,strip));out.add(new RoadEnvelope.Deck(a,c,d,5,strip));
    }
    private static Point3 point(double x,double z,double rise,double angle){
        double a=x*Math.cos(angle)-z*Math.sin(angle)-31.25,b=x*Math.sin(angle)+z*Math.cos(angle)-48;
        return new Point3(a,20+.04*a-.07*b+rise,b);
    }
    private static void boundaries(){
        for(double angle:new double[]{0,.37,Math.PI/2}){
            var ramp=new ArrayList<RoadEnvelope.Deck>();var main=new ArrayList<RoadEnvelope.Deck>();
            for(int i=1;i<=40;i++){
                rectangle(ramp,i-21,-1,i-20,1,i,0,angle);
                // A deliberate interior gap cannot become a new endpoint mouth.
                if(i!=4&&i!=37)rectangle(main,i-21,-.5,i-20,.5,i,0,angle);
                rectangle(main,i*8,12,i*8+2,14,i,0,angle);
                rectangle(main,i-21,-1,i-20,1,i,2,angle);
            }
            compare("banked discontinuous strips angle="+angle,ramp,main);
            Collections.reverse(ramp);Collections.reverse(main);
            compare("reversed face ordering angle="+angle,ramp,main);
        }
        var ramp=new ArrayList<RoadEnvelope.Deck>();rectangle(ramp,-8,-1,8,1,1,0,0);
        for(double gap:new double[]{-1e-6,-1e-8,0,1e-8,1e-6})for(double rise:new double[]{0,9e-6,11e-6,1}){
            var main=new ArrayList<RoadEnvelope.Deck>();rectangle(main,8+gap,-1,16,1,1,rise,0);
            compare("touch/height boundary gap="+gap+" rise="+rise,ramp,main);
        }
        var broad=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<150;i++)rectangle(broad,i*8,20,i*8+2,22,i,0,0);
        rectangle(broad,-10000,-10000,10000,10000,1,0,0);
        compare("bounded broad-face fallback",ramp,broad);
        compare("no host",ramp,List.of());compare("no branch",List.of(),broad);
    }
    private static void longApproach(){
        var main=new ArrayList<RoadEnvelope.Deck>();var ramp=new ArrayList<RoadEnvelope.Deck>();
        for(int i=-9000;i<9000;i++)rectangle(main,i*8,-3,i*8+8,3,i,0,.37);
        main.add(main.get(18000));
        rectangle(main,-10000,-10000,10000,10000,1,2,0);
        for(int i=0;i<5;i++)rectangle(ramp,-24+i*10,-2,-14+i*10,2,i+1,0,.37);
        for(double gap:new double[]{-1e-8,0,1e-8,1e-6})rectangle(ramp,72000+gap,-2,72002,2,6,0,.37);
        for(int pass=0;pass<2;pass++){
            var index=new DeckClipIndex(main);
            for(var face:ramp){
                var direct=new ArrayList<RoadEnvelope.Deck>();var actual=new ArrayList<RoadEnvelope.Deck>();
                DeckClipIndex.collectDirect(face,main,direct);
                index.collect(face.a(),face.b(),face.c(),face.c(),actual);
                check(actual.size()==direct.size(),"long approach candidate count");
                for(int i=0;i<direct.size();i++)check(actual.get(i)==direct.get(i),"candidate order/identity");
            }
            compare("large host including repeated masks",ramp,main);
            Collections.reverse(main);
        }
    }
    private static void spui(double angle,boolean mirror){
        var roads=InterchangeLayout.place(InterchangeLayout.Style.SPUI,new UUID(0,6121008),
                new Point3(-1040,64,2080),angle,mirror,5,false,InterchangeLayout.MainRoadOptions.defaults(InterchangeLayout.Style.SPUI)).roads();
        var layout=RampMouths.layout(roads);
        for(var mouth:layout.mouths()){
            var main=mouth.host().pieces().stream().flatMap(r->LaneTransfers.originalDecks(r,r.ribbon()).stream()).toList();
            var pieces=mouth.ramp().pieces();var tip=pieces.get(mouth.start()?0:pieces.size()-1);
            var ramp=LaneTransfers.originalDecks(tip,tip.ribbon());
            compare("SPUI mouth "+tip.edge().id()+" angle="+angle,ramp,main);mouths++;
        }
    }
    public static int run(){
        checks=cases=mouths=0;originalPairs=candidatePairs=0;
        boundaries();longApproach();spui(0,false);spui(.37,true);
        check(mouths>=8,"SPUI fixture did not exercise its real ramp contacts");
        check(candidatePairs<originalPairs/4,"broad phase did not reduce the real exact-pair workload");
        System.out.println("SHARED_STRIPS_EXACT cases="+cases+" realSpuiMouths="+mouths+" originalPairs="+originalPairs+" conservativeCandidates="+candidatePairs+" checks="+checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private SharedStripIndexVerification(){}
}
