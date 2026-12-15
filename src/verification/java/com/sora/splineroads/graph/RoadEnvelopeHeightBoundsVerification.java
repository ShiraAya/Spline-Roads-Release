package com.sora.splineroads.graph;

import java.util.Objects;
import java.util.Random;

/** Differential checks against the original complete clipping/height predicate. */
public final class RoadEnvelopeHeightBoundsVerification {
    private static int checks;
    private static void require(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static void compare(String label,RoadEnvelope.Deck a,RoadEnvelope.Deck b){
        var expected=RoadEnvelope.checkOverlap(a,b,RoadEnvelope.overlap(a,b));
        var actual=RoadEnvelope.check(a,b);checks++;
        if(!Objects.equals(expected,actual))throw new AssertionError(label+"\nexpected="+expected+"\nactual="+actual
                +"\nvar a="+reproduce(a)+";\nvar b="+reproduce(b)+";");
    }
    private static void pair(String label,RoadEnvelope.Deck a,RoadEnvelope.Deck b){
        compare(label,a,b);compare(label+" reversed",b,a);
    }
    private static String point(Point3 p){
        return "new Point3("+Double.toHexString(p.x())+","+Double.toHexString(p.y())+","+Double.toHexString(p.z())+")";
    }
    private static String reproduce(RoadEnvelope.Deck d){
        return "new RoadEnvelope.Deck("+point(d.a())+","+point(d.b())+","+point(d.c())+","+Double.toHexString(d.clearance())+","+d.strip()
                +","+Double.toHexString(d.thickness())+","+d.plantingSeat()+","+d.pier()+",RoadEnvelope.Contact."+d.contact()+")";
    }
    private static Point3 at(double x,double z,double ox,double oz,double angle,double y){
        return new Point3(ox+Math.cos(angle)*x-Math.sin(angle)*z,y,oz+Math.sin(angle)*x+Math.cos(angle)*z);
    }
    private static RoadEnvelope.Deck face(double ox,double oz,double angle,double length,double width,double y,double rise,double cross,double thickness,double clearance){
        return new RoadEnvelope.Deck(at(0,0,ox,oz,angle,y),at(length,0,ox,oz,angle,y+rise),
                at(0,width,ox,oz,angle,y+cross),clearance,7,thickness);
    }
    private static RoadEnvelope.Deck properties(RoadEnvelope.Deck d,double thickness,double clearance,boolean planting,boolean pier,RoadEnvelope.Contact contact){
        return new RoadEnvelope.Deck(d.a(),d.b(),d.c(),clearance,d.strip(),thickness,planting,pier,contact);
    }
    private static RoadEnvelope.Deck lift(RoadEnvelope.Deck d,double y){
        var offset=new Point3(0,y,0);
        return new RoadEnvelope.Deck(d.a().add(offset),d.b().add(offset),d.c().add(offset),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact());
    }
    private static RoadEnvelope.Deck reversed(RoadEnvelope.Deck d){
        return new RoadEnvelope.Deck(d.a(),d.c(),d.b(),d.clearance(),d.strip(),d.thickness(),d.plantingSeat(),d.pier(),d.contact());
    }
    private static void physicalCases(){
        var lower=face(0,0,0,8,5,0,0,0,20,5);
        var upper=face(0,0,0,8,5,5.35,0,0,.35,100);
        require(RoadEnvelope.check(upper,lower)==null,"Use upper thickness and lower headroom, not the lower slab thickness or upper headroom");
        pair("asymmetric thickness and clearance",upper,lower);
        var thick=properties(upper,.36,100,false,false,RoadEnvelope.Contact.ORDINARY);
        require(RoadEnvelope.check(thick,lower)!=null,"Upper underside may violate clearance despite separated surface heights");
        pair("thick upper slab",thick,lower);
        var crossing=face(0,0,0,8,5,-2,4,2,.01,0);
        require(RoadEnvelope.check(crossing,lower)!=null,"Crossing planes must retain their interior collision");
        pair("intersecting sloped planes",crossing,lower);
        var sidewalk=properties(lower,.35,0,false,false,RoadEnvelope.Contact.SIDEWALK);
        var post=properties(lift(lower,.8),.8,0,false,false,RoadEnvelope.Contact.SIGNAL_POST);
        require(RoadEnvelope.check(post,sidewalk)==null,"Signal post retains its own sidewalk seating exception");
        pair("signal sidewalk seat",post,sidewalk);
        pair("signal below overhead sidewalk",post,lift(sidewalk,1));
        var planting=properties(lower,.35,5,true,false,RoadEnvelope.Contact.ORDINARY);
        var pier=properties(lower,5,0,false,true,RoadEnvelope.Contact.ORDINARY);
        require(RoadEnvelope.check(pier,planting)==null,"Planting seat retains its pier exception");
        require(RoadEnvelope.check(pier,lower)!=null,"Ordinary carriageway cannot receive a pier");
        pair("planting pier exception",planting,pier);pair("ordinary pier collision",lower,pier);
        pair("XZ disjoint before height work",lower,face(100,0,0,8,5,0,2,1,.35,5));
        pair("XZ shared edge",lower,face(8,0,0,8,5,0,0,0,.35,5));
        pair("zero area",lower,face(0,0,0,8,0,40,0,0,.35,5));
        pair("large heights and thickness",lift(upper,1e12),properties(lift(lower,1e12),1e8,5,false,false,RoadEnvelope.Contact.ORDINARY));
    }
    private static void clearanceBoundaries(){
        double[] offsets={-1e-6,-2e-8,-1e-8,-5e-9,0,5e-9,1e-8,2e-8,1e-6,.01,1,10};
        for(double world:new double[]{-30000000,0,30000000})for(double angle:new double[]{0,.37,1.2})
            for(double height:new double[]{-60,0,320})for(double thickness:new double[]{0,.35,8})for(double clearance:new double[]{0,5,20})for(double offset:offsets){
                var lower=face(world,-world,angle,8,5,height,0,0,19,clearance);
                var upper=face(world,-world,angle,8,5,height+thickness+clearance+offset,0,0,thickness,13);
                pair("clearance threshold offset="+offset,upper,lower);
                pair("clearance threshold opposite winding offset="+offset,reversed(upper),lower);
            }
    }
    private static void thinSlopedFaces(){
        for(double world:new double[]{-30000000,0,30000000})for(double angle:new double[]{0,.37,1.19})
            for(double length:new double[]{.0001,1,200})for(double width:new double[]{1e-12,1e-8,1e-6,.001,.1})
            for(double separation:new double[]{-1e-8,0,.35-1e-8,.35,5.35-1e-8,5.35,10,200}){
                var low=face(world,-world,angle,length,width,-60,0,0,.35,5);
                var high=lift(low,separation);
                pair("thin flat width="+width,high,low);
                var slope=face(world,-world,angle,length,width,-60+separation,3,-2,.35,5);
                pair("thin steep width="+width,slope,low);
                pair("thin reversed width="+width,reversed(slope),reversed(low));
            }
    }
    private static void randomPairs(){
        var random=new Random(0x5eed12b0L);var contacts=RoadEnvelope.Contact.values();
        for(int i=0;i<16000;i++){
            double world=switch(i%4){case 0->30000000;case 1->-30000000;case 2->42000;default->0;};
            double angle=random.nextDouble()*Math.PI*2,length=.02+random.nextDouble()*80,width=Math.pow(10,random.nextDouble()*10-8);
            double y=-64+random.nextDouble()*384,thickness=random.nextDouble()*12,clearance=random.nextDouble()*10;
            var a=face(world,-world,angle,length,width,y,random.nextDouble()*8-4,random.nextDouble()*4-2,thickness,clearance);
            double gap=switch(i%5){case 0->0;case 1->.35;case 2->20;case 3->-20;default->random.nextDouble()*40-20;};
            var b=face(world+length*(random.nextDouble()-.5),-world+width*(random.nextDouble()-.5),angle+(random.nextDouble()-.5)*.4,
                    length*(.5+random.nextDouble()),width*(.5+random.nextDouble()),y+gap,random.nextDouble()*8-4,random.nextDouble()*4-2,
                    random.nextDouble()*12,random.nextDouble()*10);
            a=properties(a,a.thickness(),a.clearance(),i%11==0,i%13==0,contacts[i%contacts.length]);
            b=properties(b,b.thickness(),b.clearance(),i%17==0,i%19==0,contacts[(i/3)%contacts.length]);
            if((i&1)==0)b=reversed(b);
            pair("seed=0x5eed12b0 iteration="+i,a,b);
        }
    }
    private static void mixedCoordinateScales(){
        for(double angle:new double[]{0,.19,1.3}){
            var giant=new RoadEnvelope.Deck(at(-30000000,-30000000,0,0,angle,0),at(30000000,-30000000,0,0,angle,0),
                    at(0,30000000,0,0,angle,0),5,3,.35);
            for(double size:new double[]{.0001,.01,1,100})for(double rise:new double[]{.001,1,10})
                for(double offset:new double[]{-1e-6,-1e-8,0,1e-8,1e-6,.01,10}){
                    var tiny=face(.013,-.025,.37,size,size*.7,5.35+offset,rise,rise*.3,.35,3);
                    pair("giant source clips small sloped face size="+size+" offset="+offset,giant,tiny);
                    pair("giant opposite winding size="+size+" offset="+offset,reversed(giant),reversed(tiny));
                }
        }
    }
    public static int run(){
        checks=0;physicalCases();clearanceBoundaries();thinSlopedFaces();mixedCoordinateScales();randomPairs();
        System.out.println("RoadEnvelope height bounds: "+checks+" differential/physical checks passed");return checks;
    }
    public static void main(String[] args){run();}
    private RoadEnvelopeHeightBoundsVerification(){}
}
