package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Candidate selection may omit only pairs that the original full scan accepts. */
public final class StreetLightObstacleIndexVerification {
    private static int checks;
    private record Hit(int lamp,RoadEnvelope.Deck obstacle,RoadEnvelope.Violation violation){}
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static Point3 at(double x,double z,double world,double angle,double y){
        return new Point3(world+Math.cos(angle)*x-Math.sin(angle)*z,y,-world+Math.sin(angle)*x+Math.cos(angle)*z);
    }
    private static RoadEnvelope.Deck face(double world,double angle,double x,double z,double length,double width,double y,double rise,double cross,int strip){
        return new RoadEnvelope.Deck(at(x,z,world,angle,y),at(x+length,z,world,angle,y+rise),at(x,z+width,world,angle,y+cross),0,strip,.35);
    }
    private static RoadEnvelope.Deck properties(RoadEnvelope.Deck d,double thickness,double clearance,boolean planting,boolean pier,RoadEnvelope.Contact contact){
        return new RoadEnvelope.Deck(d.a(),d.b(),d.c(),clearance,d.strip(),thickness,planting,pier,contact);
    }
    private static RoadEnvelope.Deck reversed(RoadEnvelope.Deck d){
        return new RoadEnvelope.Deck(d.a(),d.c(),d.b(),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact());
    }
    // This is the original obstructs rule, including the physical sidewalk slab
    // retry. It deliberately does not call the production candidate helper.
    private static RoadEnvelope.Violation exact(RoadEnvelope.Deck lamp,RoadEnvelope.Deck surface,boolean onPaving){
        var first=RoadEnvelope.check(lamp,surface);if(first==null)return null;
        if(onPaving&&surface.contact()==RoadEnvelope.Contact.SIDEWALK){
            var slab=new RoadEnvelope.Deck(surface.a(),surface.b(),surface.c(),0,surface.strip(),surface.thickness());
            return RoadEnvelope.check(lamp,slab);
        }
        return first;
    }
    private static void compare(String label,List<RoadEnvelope.Deck> lights,List<RoadEnvelope.Deck> source){
        var obstacles=List.copyOf(source);var index=new StreetLighting.ObstacleChecks();
        for(boolean onPaving:new boolean[]{false,true}){
            var expected=new ArrayList<Hit>();var actual=new ArrayList<Hit>();var scratch=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<lights.size();i++){
                var lamp=lights.get(i);
                for(var surface:obstacles){var v=exact(lamp,surface,onPaving);if(v!=null)expected.add(new Hit(i,surface,v));}
                for(var surface:index.candidates(lamp,obstacles,scratch)){
                    var v=exact(lamp,surface,onPaving);if(v!=null)actual.add(new Hit(i,surface,v));
                }
            }
            checks++;
            if(!actual.equals(expected))throw new AssertionError(label+" onPaving="+onPaving+" ordered complete conflicts differ\nexpected="+expected+"\nactual="+actual+"\nlights="+lights+"\nobstacles="+obstacles);
            require(index.blocked(lights,obstacles,onPaving)==!expected.isEmpty(),label+" production blocked differs, onPaving="+onPaving);
            require(index.blocked(lights,obstacles,onPaving)==!expected.isEmpty(),label+" repeated cached query differs, onPaving="+onPaving);
        }
        // Equal data in another immutable list is safe without relying on its
        // equality or hashCode as a cache key; it may belong to another road.
        var copy=Collections.unmodifiableList(new ArrayList<>(obstacles));
        require(index.blocked(lights,copy,false)==index.blocked(lights,obstacles,false),label+" equal independent obstacle list differs");
    }
    private static void thresholdsAndBoundaries(){
        double[] epsilon={-1e-7,-1e-8,0,1e-8,1e-7};
        for(double world:new double[]{-30000000,0,42000,30000000})for(double angle:new double[]{0,.37,Math.PI/2})
            for(int count:new int[]{0,1,63,64,65,128})for(double gap:epsilon){
                var lights=List.of(face(world,angle,7.9,-.1,.2,.2,10,0,0,1),face(world,angle,-8.1,7.9,.2,.2,10,.1,-.1,2));
                var obstacles=new ArrayList<RoadEnvelope.Deck>();
                for(int i=0;i<count;i++){
                    double x=(i%16-8)*8+gap,z=(i/16-4)*8-gap;
                    var raw=face(world,angle,x,z,.4,.4,i%3==0?10:40,0,0,i);
                    obstacles.add(properties(raw,.35,i%4==0?5:0,i%11==0,i%13==0,RoadEnvelope.Contact.values()[i%3]));
                }
                if(count>0)obstacles.set(count-1,face(world,angle,8+gap,-.15,.3,.3,10,0,0,99));
                if(count>=64){
                    var duplicate=face(world,angle,7.85,-.15,.4,.4,10,0,0,100);
                    obstacles.set(3,duplicate);obstacles.set(27,duplicate);
                    obstacles.set(59,properties(duplicate,duplicate.thickness(),duplicate.clearance(),false,false,RoadEnvelope.Contact.ORDINARY));
                }
                compare("boundary world="+world+" angle="+angle+" count="+count+" gap="+gap,lights,obstacles);
            }
    }
    private static void contactRules(){
        var base=face(0,0,0,0,4,4,0,0,0,1);
        var lamps=List.of(properties(face(0,0,0,0,4,4,.8,0,0,2),.8,0,false,false,RoadEnvelope.Contact.SIGNAL_POST),
                properties(base,5,0,false,true,RoadEnvelope.Contact.ORDINARY),face(0,0,0,0,4,4,-1,3,1,3));
        var masks=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<130;i++){
            var raw=face(0,0,0,0,4,4,new double[]{0,.8,1,5,20}[i%5],0,0,i);
            masks.add(properties(raw,new double[]{0,.35,2,20}[i%4],i%3==0?5:0,i%7==0,i%11==0,RoadEnvelope.Contact.values()[i%3]));
        }
        compare("contact flags and both headroom directions",lamps,masks);
        var clear=masks.stream().map(d->{var up=new Point3(0,100,0);return new RoadEnvelope.Deck(d.a().add(up),d.b().add(up),d.c().add(up),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact());}).toList();
        require(!new StreetLighting.ObstacleChecks().blocked(lamps,clear,false),"Separated levels must remain unblocked");
        compare("separated full list",lamps,clear);
        compare("empty lamp list",List.of(),masks);
    }
    private static void largeFacesAndReferenceCap(){
        for(double world:new double[]{-30000000,0,30000000}){
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<520;i++)masks.add(face(world,.37,i*80,-32,64,64,i%4==0?10:30,0,0,i));
            masks.add(face(world,.37,-20000,-20000,60000,60000,10,0,0,900));
            masks.add(masks.get(0));masks.add(reversed(masks.get(0)));
            var lamps=List.of(face(world,.37,0,0,.2,.2,10,0,0,1),face(world,.37,41520,0,.1,.1,10,0,0,2),
                    face(world,.37,-100,-100,50000,1000,10,0,0,3),face(world,.37,-1000,10000,10000,1e-8,10,2,-1,4));
            compare("large face/query and bounded index reference fallback world="+world,lamps,masks);
        }
        var spaced=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<128;i++)spaced.add(face(0,0,i*24,0,.4,.4,10,0,0,i));
        var lamp=face(0,0,0,0,.2,.2,10,0,0,1);var scratch=new ArrayList<RoadEnvelope.Deck>();
        require(new StreetLighting.ObstacleChecks().candidates(lamp,List.copyOf(spaced),scratch).size()<8,
                "A local lamp still examines the complete separated 128-obstacle row");
        compare("sparse row keeps exact local conflict",List.of(lamp),spaced);
    }
    private static void randomPairs(){
        var random=new Random(0x51a12b10L);var contacts=RoadEnvelope.Contact.values();
        for(int sample=0;sample<240;sample++){
            double world=switch(sample%4){case 0->-30000000;case 1->30000000;case 2->42000;default->0;};
            double angle=random.nextDouble()*Math.PI*2;
            var lights=new ArrayList<RoadEnvelope.Deck>();var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int j=0;j<6;j++)lights.add(face(world,angle,random.nextDouble()*100-50,random.nextDouble()*12-6,
                    .1+random.nextDouble()*3,.02+random.nextDouble(),10+random.nextDouble()*8,random.nextDouble()-.5,random.nextDouble()-.5,j));
            int count=63+sample%6*32;
            for(int i=0;i<count;i++){
                var raw=face(world,angle+(random.nextDouble()-.5)*.2,random.nextDouble()*120-60,random.nextDouble()*16-8,
                        .01+random.nextDouble()*40,Math.pow(10,random.nextDouble()*5-4),random.nextDouble()*40-10,random.nextDouble()*4-2,random.nextDouble()*2-1,i);
                var face=properties(raw,random.nextDouble()*8,random.nextDouble()*6,i%17==0,i%19==0,contacts[i%3]);
                masks.add((i&1)==0?reversed(face):face);
            }
            if(count>64){masks.set(13,masks.get(7));masks.set(51,masks.get(7));}
            compare("seed=0x51a12b10 sample="+sample,lights,masks);
        }
    }
    public static int run(){
        checks=0;thresholdsAndBoundaries();contactRules();largeFacesAndReferenceCap();randomPairs();
        System.out.println("Street light obstacle index: "+checks+" ordered conflict/blocked checks passed");return checks;
    }
    public static void main(String[] args){run();}
    private StreetLightObstacleIndexVerification(){}
}
