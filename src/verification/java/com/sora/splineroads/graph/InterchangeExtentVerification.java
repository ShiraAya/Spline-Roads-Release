package com.sora.splineroads.graph;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Trim only the unused through-road tails, keeping every authored ramp and toll link. */
public final class InterchangeExtentVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static List<InterchangeLayout.Leg> source()throws IOException{
        try(var in=new DataInputStream(new GZIPInputStream(InterchangeLayout.class.getResourceAsStream("/data/splineroads/interchanges/double_trumpet.srt")))){
            check(in.readInt()==0x53524931,"double trumpet source header changed");
            for(int n=in.readInt();n>0;n--){in.readFloat();in.readFloat();}
            var legs=new ArrayList<InterchangeLayout.Leg>();
            for(int n=in.readInt();n>0;n--){
                String name=in.readUTF();boolean ramp=in.readBoolean();in.readInt();in.readInt();var knots=new ArrayList<InterchangeLayout.Knot>();
                for(int count=in.readInt();count>0;count--)knots.add(new InterchangeLayout.Knot(new Point3(in.readFloat(),in.readFloat(),in.readFloat()),Math.max(.05,2*in.readFloat())));
                legs.add(new InterchangeLayout.Leg(name,ramp,knots));
            }
            return legs;
        }
    }
    public static int run(){
        checks=0;
        try{
            var original=source();var shortened=new ArrayList<>(original);
            var trim=InterchangeLayout.class.getDeclaredMethod("shortenUnusedEnds",List.class);trim.setAccessible(true);trim.invoke(null,shortened);
            double removed=0;int trimmed=0,unchanged=0;
            for(int i=0;i<original.size();i++){
                var before=original.get(i);var after=shortened.get(i);
                if(!before.name().equals("主路 1")&&!before.name().equals("主路 2")){
                    check(before==after,"unused-end trimming changed a ramp, terminal taper or central toll connector");unchanged++;continue;
                }
                check(before.knots().get(0).equals(after.knots().get(0)),"trimming moved the connected outer mouth");
                var tip=after.knots().get(after.knots().size()-1);double extension=Math.hypot(tip.point().x(),tip.point().z());
                check(extension>=64&&extension<=100,"empty through-road tail was retained or trimmed into the crossing");
                check(Math.abs(tip.point().y()-before.knots().get(1).point().y())<1e-9&&tip.width()==before.knots().get(1).width(),"tail trim changed its height or selected section");
                var axis=after.knots().get(1).point().sub(after.knots().get(0).point());double length=Math.hypot(axis.x(),axis.z());
                var tangent=new Point3(axis.x()/length,0,axis.z()/length);
                for(var ramp:original)if(ramp.ramp())for(var knot:List.of(ramp.knots().get(0),ramp.knots().get(ramp.knots().size()-1))){
                    var delta=knot.point().sub(after.knots().get(0).point());double across=Math.abs(delta.z()*tangent.x()-delta.x()*tangent.z());
                    if(across>(after.knots().get(0).width()+knot.width())/2||Math.abs(knot.point().y()-tip.point().y())>.01)continue;
                    double along=delta.x()*tangent.x()+delta.z()*tangent.z();
                    check(along>=-1e-7&&along<=length+1e-7,"tail trim discarded an actual ramp terminal");
                }
                removed+=before.knots().get(0).point().distance(before.knots().get(1).point())-length;trimmed++;
            }
            check(trimmed==2&&unchanged==original.size()-2,"tail regression did not inspect the whole double trumpet");
            check(removed>1000,"the two unused half-kilometre tails remain");
            System.out.printf(Locale.ROOT,"Double trumpet tails: %d trimmed, %.3f m removed, %d unchanged legs, %d checks%n",trimmed,removed,unchanged,checks);
            return checks;
        }catch(ReflectiveOperationException|IOException e){throw new AssertionError(e);}
    }
    public static void main(String[] args){run();}
    private InterchangeExtentVerification(){}
}
