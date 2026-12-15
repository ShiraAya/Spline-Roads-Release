package com.sora.splineroads.graph;

import java.util.*;

/** Keep terrain below a connected sloping pavement relative to its local road level. */
public final class RampGround {
    private static final double HEIGHT_EPS=1e-6;
    private final DeckClipIndex hosts;

    public RampGround(List<RoadEnvelope.Deck> hostPavement){hosts=new DeckClipIndex(hostPavement);}

    public Sample at(Point3 point,double radius,double gradeHeight){
        var nearby=new ArrayList<RoadEnvelope.Deck>();
        hosts.collect(point.add(new Point3(-radius,0,-radius)),point.add(new Point3(radius,0,-radius)),
                point.add(new Point3(radius,0,radius)),point.add(new Point3(-radius,0,radius)),nearby);
        var attached=new ArrayList<RoadEnvelope.Deck>();
        for(var face:nearby)if(Math.abs(face.area())>1e-12&&face.containsXZ(point)&&Math.abs(face.yAt(point)-gradeHeight)<=HEIGHT_EPS)attached.add(face);
        if(attached.isEmpty())return new Sample(gradeHeight,List.of());
        var samePlane=new ArrayList<RoadEnvelope.Deck>();
        for(var face:nearby)if(Math.abs(face.area())>1e-12)for(var reference:attached)
            if(Math.abs(reference.yAt(face.a())-face.a().y())<=HEIGHT_EPS
                    &&Math.abs(reference.yAt(face.b())-face.b().y())<=HEIGHT_EPS
                    &&Math.abs(reference.yAt(face.c())-face.c().y())<=HEIGHT_EPS){samePlane.add(face);break;}
        return new Sample(gradeHeight,List.copyOf(samePlane));
    }

    public record Sample(double gradeHeight,List<RoadEnvelope.Deck> pavement){
        public Sample{pavement=List.copyOf(pavement);}

        public double floor(int x,int z,double terrain){
            if(terrain<=gradeHeight||pavement.isEmpty())return terrain;
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(var face:pavement){
                var heights=face.heights(x,z,x+1,z+1);
                if(heights!=null&&terrain<=heights[0]+HEIGHT_EPS)masks.add(flat(face));
            }
            if(masks.isEmpty())return terrain;
            var a=new Point3(x,0,z);var b=new Point3(x+1,0,z);var c=new Point3(x+1,0,z+1);var d=new Point3(x,0,z+1);
            double uncovered=0;
            for(var triangle:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0)))
                for(var remainder:LaneJunctions.clip(triangle,masks))uncovered+=Math.abs(remainder.area())*.5;
            // Every part of the whole terrain column must already be below this
            // same pavement. A protrusion, uncovered margin or different deck
            // keeps its original height constraint.
            return uncovered<=1e-8?gradeHeight:terrain;
        }

        private static RoadEnvelope.Deck flat(RoadEnvelope.Deck face){
            return new RoadEnvelope.Deck(flat(face.a()),flat(face.b()),flat(face.c()),0,0);
        }
        private static Point3 flat(Point3 point){return new Point3(point.x(),0,point.z());}
    }
}
