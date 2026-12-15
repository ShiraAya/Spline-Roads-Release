package com.sora.splineroads.graph;

import java.util.*;

/** Resolve the common boundary of separately sampled arm ends and the junction fill.
 * Do the booleans near the local origin so remote world coordinates do not amplify
 * the rounding of the very narrow triangles at a skewed corner. */
final class TurnMouthSurface {
    final Point3 origin;
    private final List<RoadEnvelope.Deck> occupied=new ArrayList<>();
    TurnMouthSurface(Point3 origin){this.origin=origin;}
    private RoadEnvelope.Deck plane(TurnSurface owner,RoadForm.Face f){
        var offset=owner.origin.sub(origin);
        return new RoadEnvelope.Deck(f.a().add(offset),f.b().add(offset),f.c().add(offset),0,0);
    }
    private static boolean traversable(RoadForm.Face f){return f.layer()==RoadForm.Layer.WALK||f.layer()==RoadForm.Layer.DECK;}
    void reserveIslands(List<TurnCrosswalks> islands){
        for(var island:islands)for(var tile:island.footprint())
            occupied.add(new RoadEnvelope.Deck(tile.a().sub(origin),tile.b().sub(origin),tile.c().sub(origin),0,0));
    }
    void reserve(TurnSurface approach){
        for(var face:approach.faces)if(traversable(face))occupied.add(plane(approach,face));
    }
    private static boolean hasWidth(RoadEnvelope.Deck d){
        double longest=Math.max(d.a().distance(d.b()),Math.max(d.b().distance(d.c()),d.c().distance(d.a())));
        return Math.abs(d.area())>longest*1e-6;
    }
    void assign(List<TurnSurface> patches,List<TurnSurface> roads){
        // Curb landings own the corner surface before the central asphalt.
        for(var layer:List.of(RoadForm.Layer.WALK,RoadForm.Layer.DECK))for(int i=0;i<roads.size();i++){
            var source=patches.get(i);var out=roads.get(i);
            for(var f:source.faces)if(f.layer()==layer){
                var tile=plane(source,f);List<RoadEnvelope.Deck> pieces=List.of(tile);
                if(!hasWidth(tile))continue;
                for(var other:occupied){
                    if(pieces.isEmpty())break;
                    if(!RoadEnvelope.hasArea(RoadEnvelope.overlap(tile,other)))continue;
                    var cut=new RoadEnvelope.Deck(project(tile,other.a()),project(tile,other.b()),project(tile,other.c()),0,0);
                    var next=new ArrayList<RoadEnvelope.Deck>();
                    for(var piece:pieces)next.addAll(RoadEnvelope.subtract(piece,cut));
                    pieces=next;
                }
                for(var piece:pieces)if(hasWidth(piece)){
                    out.tri(piece.a().add(origin),piece.b().add(origin),piece.c().add(origin),layer,f.color(),f.material(),0);
                    occupied.add(piece);
                }
            }
        }
        for(int i=0;i<roads.size();i++)for(var f:patches.get(i).faces)if(!traversable(f))roads.get(i).faces.add(f);
    }
    private static Point3 project(RoadEnvelope.Deck tile,Point3 p){return new Point3(p.x(),tile.yAt(p),p.z());}
}
