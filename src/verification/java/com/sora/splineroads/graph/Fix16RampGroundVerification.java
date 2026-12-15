package com.sora.splineroads.graph;

import java.util.*;

/** A sloping road's own lower soil must not become a higher flat mouth constraint. */
public final class Fix16RampGroundVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static Point3 point(double x,double z,double base,double gx,double gz){return new Point3(x,base+gx*x+gz*z,z);}
    private static List<RoadEnvelope.Deck> plane(double x0,double z0,double x1,double z1,double base,double gx,double gz){
        var a=point(x0,z0,base,gx,gz);var b=point(x1,z0,base,gx,gz);var c=point(x1,z1,base,gx,gz);var d=point(x0,z1,base,gx,gz);
        return List.of(new RoadEnvelope.Deck(a,b,c,5,1),new RoadEnvelope.Deck(a,c,d,5,1));
    }
    public static int run(){
        checks=0;
        for(double angle:new double[]{0,.37,Math.PI/2,Math.PI,4.7}){
            double gx=.02*Math.cos(angle),gz=.02*Math.sin(angle),base=-57;
            var faces=plane(-12,-12,12,12,base,gx,gz);var survey=new RampGround(faces);
            var center=point(-4*Math.cos(angle),-4*Math.sin(angle),base,gx,gz);
            double low=base+Math.min(0,gx)+Math.min(0,gz);
            var sample=survey.at(center,7,center.y());
            check(low>center.y()+.04,"slope fixture needs higher soil ahead of the mouth");
            check(Math.abs(sample.floor(0,0,low)-center.y())<1e-9,"fully covered lower soil was flattened onto the downhill centre");
            check(sample.floor(0,0,low+.001)==low+.001,"soil protruding into a pavement was incorrectly exempted");
            check(sample.floor(12,0,low)==low,"uncovered column was incorrectly exempted");
            check(survey.at(center,7,center.y()-6).floor(0,0,low)==low,"an underpass ignored the host's solid ground");
            check(survey.at(center,7,center.y()+6).floor(0,0,low)==low,"an upper return inherited an unrelated mouth exemption");
            check(new RampGround(List.of()).at(center,7,center.y()).floor(0,0,low)==low,"terrain away from connected hosts changed");
        }
        double y=-57,g=.02;var center=point(-2.6,0,y,g,0);
        var gap=new ArrayList<RoadEnvelope.Deck>(plane(-12,-12,.25,12,y,g,0));gap.addAll(plane(.75,-12,12,12,y,g,0));
        check(new RampGround(gap).at(center,6,center.y()).floor(0,0,y)==y,"a hole within the unit column was ignored");
        var partial=plane(-12,-12,12,.5,y,g,0);
        check(new RampGround(partial).at(center,6,center.y()).floor(0,0,y)==y,"partially covered shoulder terrain was ignored");
        var outside=point(-2.6,13,y,g,0);
        check(new RampGround(plane(-12,-12,12,12,y,g,0)).at(outside,15,outside.y()).floor(0,0,y)==y,"an extrapolated plane outside real pavement was treated as attachment");
        var fold=new ArrayList<RoadEnvelope.Deck>(plane(-12,-12,0,12,y,g,0));fold.addAll(plane(0,-12,12,12,y,.04,0));
        check(new RampGround(fold).at(center,6,center.y()).floor(0,0,y)==y,"a local slope change was incorrectly treated as one plane");
        // Exact world failure, translated into its real large coordinate range.
        var origin=new Point3(88802,0,54000);var world=plane(88780,53990,88820,54010,-57-.02*88802,.02,0);
        var at=new Point3(88799.37797220577,-57.052440555884736,54001.10195606654);
        check(Math.abs(new RampGround(world).at(at,2.75,at.y()).floor((int)origin.x(),(int)origin.z(),-57)-at.y())<1e-8,"world-scale sloping dirt column still blocks its valid road mouth");
        System.out.println("PASS fix16 host slope terrain: full coverage, protrusion/partial/hole/other levels retained; checks="+checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private Fix16RampGroundVerification(){}
}
