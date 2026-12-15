package com.sora.splineroads.graph;

import java.util.*;

/** Compare indexed cycle-clearance contacts with the pre-freeform10 exhaustive
 * calculation, including changed heights, reversed paths and contact edges. */
public final class CycleUnderpassIndexVerification {
    private static int checks;
    private static volatile int consumed;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static List<CycleUnderpass.Core> exhaustive(RoadRibbon path,double left,double right,double lift,List<RoadEnvelope.Deck> obstacles){
        var result=new ArrayList<CycleUnderpass.Core>();
        for(var track:RoadEnvelope.strip(path,left,right,lift,CycleUnderpass.HEADROOM))for(var obstacle:obstacles){
            if(RoadEnvelope.check(track,obstacle)==null)continue;
            double from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY,drop=0;
            for(var point:RoadEnvelope.overlap(track,obstacle)){
                double distance=Gantries.project(path,point);from=Math.min(from,distance);to=Math.max(to,distance);
                drop=Math.max(drop,track.yAt(point)-obstacle.yAt(point)+obstacle.thickness()+CycleUnderpass.HEADROOM+CycleUnderpass.ROOF+.10);
            }
            if(to>from+1e-6&&drop>0)result.add(new CycleUnderpass.Core(Math.max(0,from-.4),Math.min(path.length(),to+.4),drop));
        }
        return result;
    }
    private static void rectangle(List<RoadEnvelope.Deck> out,double x,double z,double y,double width,double length,double grade){
        var a=new Point3(x,y,z);var b=new Point3(x+length,y+grade*length,z);
        var c=new Point3(x+length,y+grade*length,z+width);var d=new Point3(x,y,z+width);
        out.add(new RoadEnvelope.Deck(a,b,c,5,0));out.add(new RoadEnvelope.Deck(a,c,d,5,0));
    }
    private record Fixture(RoadRibbon path,List<RoadEnvelope.Deck> obstacles){}
    private static Fixture fixture(boolean reverse,boolean curved,double offset){
        var points=new ArrayList<Point3>();
        for(int i=0;i<=128;i++)points.add(new Point3(offset+4*i,64+.002*i,offset+(curved?8*Math.sin(i*.035):0)));
        var obstacles=new ArrayList<RoadEnvelope.Deck>();
        for(int i=12;i<120;i+=12){
            var p=points.get(i);double height=i%36==0?p.y()+8:i%36==12?p.y():p.y()-2;
            rectangle(obstacles,p.x()-2,p.z()-15,height,30,4,i%24==0?.18:0);
        }
        // Touching edges, a tiny positive overlap, and a very large diagonal
        // candidate exercise the index's inclusive bounds and wide-face path.
        var p=points.get(64);double z=curved?p.z():offset;
        rectangle(obstacles,p.x(),z+7,p.y(),3,5,0);
        rectangle(obstacles,p.x()+8,z+7-1e-8,p.y(),3,5,0);
        obstacles.add(new RoadEnvelope.Deck(new Point3(offset-100,80,offset-100),new Point3(offset+900,80,offset+900),new Point3(offset+900,80,offset+905),5,0));
        for(int x=0;x<80;x++)for(int q=0;q<30;q++)rectangle(obstacles,offset+x*8,offset+100+q*8,64,3,4,0);
        if(reverse)Collections.reverse(points);
        return new Fixture(RoadRibbon.fromPoints(points),List.copyOf(obstacles));
    }
    private static long candidates(Fixture fixture){
        var index=new DeckClipIndex(fixture.obstacles());long count=0;var nearby=new ArrayList<RoadEnvelope.Deck>();
        for(var face:RoadEnvelope.strip(fixture.path(),4,7,0,CycleUnderpass.HEADROOM)){
            nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);count+=nearby.size();
        }
        return count;
    }
    private static long measured(Fixture fixture,boolean indexed){
        long start=System.nanoTime();
        var result=indexed?CycleUnderpass.hits(fixture.path(),4,7,0,fixture.obstacles()):exhaustive(fixture.path(),4,7,0,fixture.obstacles());
        consumed=result.size();return System.nanoTime()-start;
    }
    private static RoadGraph.Segment road(Point3 from,Point3 to,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),from);var b=new RoadGraph.Node(UUID.randomUUID(),to);var line=RoadCurve.line(from,to);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,6121002),a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void crossingRoles(){
        for(boolean mirrored:new boolean[]{false,true}){
            var bands=new ArrayList<>(StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").bands());
            bands.add(new CrossSection.Band("cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
            var profile=new CrossSection("cycle_crossing",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
            if(mirrored)profile=StandardSections.mirror(profile);
            var host=road(new Point3(0,64,0),new Point3(320,64,0),profile);var chain=RoadJunctions.workSections(host,64);
            double x=-profile.width()/2,cycle=0;
            for(var band:profile.bands()){if(band.kind()==CrossSection.Kind.CYCLE)cycle=x+band.width()/2;x+=band.width();}
            var rampProfile=RampOptions.standardSection().withLighting(StreetLights.Config.OFF);
            var source=road(new Point3(126,64,cycle-5),new Point3(130,64,cycle+5),rampProfile);
            for(var type:List.of(CrossSection.RoadClass.TURN_LANE,CrossSection.RoadClass.RAMP,CrossSection.RoadClass.ORDINARY)){
                var section=new CrossSection("role_"+type,1,rampProfile.bands(),false,Map.of(),type);
                var edge=source.edge().withProfile(section);if(type==CrossSection.RoadClass.ORDINARY)edge=edge.withRampOptions(RampOptions.DEFAULT);
                var branch=new RoadGraph.Segment(source.start(),source.end(),edge);var spans=CycleUnderpass.plan(chain,List.of(branch),List.of());
                if(type==CrossSection.RoadClass.TURN_LANE)check(spans.isEmpty(),"at-grade independent turn excavated the cycle track: mirrored="+mirrored);
                else{
                    check(spans.size()>1,"true ramp lost its continuous cycle underpass: "+type);
                    for(var piece:chain)if(spans.containsKey(piece.edge().id())){
                        var actual=new RoadGraph.Segment(piece.start(),piece.end(),piece.edge().withCycleSpans(spans.get(piece.edge().id())));
                        var path=actual.ribbon();boolean lowered=false;
                        for(var row:path.stations())if(path.band(row,cycle).center().y()<row.center().y()-1e-5)lowered=true;
                        check(lowered,"saved true-ramp span did not lower its real cycle surface");
                    }
                }
            }
        }
    }
    public static int run(){
        checks=0;crossingRoles();
        for(boolean reverse:new boolean[]{false,true})for(boolean curved:new boolean[]{false,true})for(double offset:new double[]{-4096.25,20_000_000.25}){
            var fixture=fixture(reverse,curved,offset);
            var expected=exhaustive(fixture.path(),4,7,0,fixture.obstacles());
            var actual=CycleUnderpass.hits(fixture.path(),4,7,0,fixture.obstacles());
            check(!expected.isEmpty(),"clearance fixture contains no actual conflict");
            check(actual.equals(expected),"indexed cycle contacts changed values/order: reversed="+reverse+" curved="+curved+" offset="+offset);
        }
        var fixture=fixture(false,true,-4096.25);
        long full=(long)RoadEnvelope.strip(fixture.path(),4,7,0,CycleUnderpass.HEADROOM).size()*fixture.obstacles().size(),local=candidates(fixture);
        check(local>0&&local*20<full,"sparse cycle fixture did not reduce candidate pairs");
        for(int i=0;i<4;i++){measured(fixture,false);measured(fixture,true);}
        var exhaustive=new long[7];var indexed=new long[7];
        for(int i=0;i<7;i++){
            if(i%2==0){exhaustive[i]=measured(fixture,false);indexed[i]=measured(fixture,true);}
            else{indexed[i]=measured(fixture,true);exhaustive[i]=measured(fixture,false);}
        }
        Arrays.sort(exhaustive);Arrays.sort(indexed);
        System.out.printf(Locale.ROOT,"CYCLE_INDEX samples=7 warmups=4 exhaustivePairs=%d indexedCandidates=%d exhaustiveMedianMs=%.3f indexedMedianMs=%.3f exactContacts=%d%n",
                full,local,exhaustive[3]/1e6,indexed[3]/1e6,consumed);
        return checks;
    }
    public static void main(String[] args){System.out.println("Cycle underpass index checks="+run());}
    private CycleUnderpassIndexVerification(){}
}
