package com.sora.splineroads.graph;

import java.util.*;

/** Bearings, shafts and native median seats must share the same rotated footprint. */
public final class BridgeOrientationVerification {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static int run(){
        int checked=0;
        var profile=new CrossSection("pier_rotation",1,List.of(
                StandardSections.band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4),
                StandardSections.band("median",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3),
                StandardSections.band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)));
        for(double yaw:new double[]{0,.17,.37,Math.PI/4,1.27,Math.PI/2,2.4}){
            double rx=-Math.sin(yaw),rz=Math.cos(yaw);
            var origin=new Point3(102.35,8,-71.27);
            var forward=new Point3(rz,0,-rx);
            var path=RoadRibbon.of(RoadCurve.line(origin.sub(forward.mul(20)),origin.add(forward.mul(20))));
            var deck=RoadEnvelope.decks(path,profile,5);
            double seat=BridgePiers.seatHeight(origin.add(new Point3(0,12,0)),1.9,deck,rx,rz);
            check(Math.abs(seat-origin.y())<1e-7,"rotated footing must fit the same narrow median at yaw "+yaw);checked++;
            for(boolean single:new boolean[]{false,true})for(boolean portal:new boolean[]{false,true}){
                if(single&&portal)continue;
                var pier=new BridgePiers.Pier(20,origin.add(new Point3(0,12,0)),origin.y(),rx,rz,6,single,portal?origin.y()+.2:null);
                for(var part:pier.parts()){
                    if(Math.abs(part.a().distance(part.b())-part.width())>1e-8)continue;
                    var center=part.a().mix(part.b(),.5);
                    for(var p:part.bottom()){
                        var d=p.sub(center);double across=d.x()*rx+d.z()*rz,along=d.x()*rz-d.z()*rx;
                        check(Math.abs(Math.abs(across)-part.width()/2)<1e-7&&Math.abs(Math.abs(along)-part.width()/2)<1e-7,
                                "shaft or foot retained world axes at yaw "+yaw);
                        checked++;
                    }
                    double covered=0;for(var face:part.collision())covered+=Math.abs((face.b().x()-face.a().x())*(face.c().z()-face.a().z())
                            -(face.b().z()-face.a().z())*(face.c().x()-face.a().x()))/2;
                    check(Math.abs(covered-part.width()*part.width())<1e-7,"rotated support collision lost its square footprint");checked++;
                }
            }
        }
        return checked;
    }
    public static void main(String[] args){System.out.println("Bridge orientation checks: "+run());}
    private BridgeOrientationVerification(){}
}
