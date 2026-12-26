package com.sora.splineroads.graph;

import java.util.*;

/** Move just a connected endpoint. Keep the remainder as exact de Casteljau subcurves. */
public final class RampEnds {
    private static Point3 move(Point3 p,Point3 delta){return RoadFixtures.offset(p,delta.x(),delta.y(),delta.z());}
    private static boolean occupied(RoadGraph.Segment ramp,RoadRibbon ribbon,double meter,List<RoadEnvelope.Deck> hosts){
        var section=ribbon.station(meter);double half=ramp.edge().profile().width()/2;
        var a=section.at(-half);var b=section.at(half);
        for(var face:hosts)if(RoadEnvelope.coveredLine(a,b,face)!=null)return true;
        return false;
    }
    private static double limit(RoadGraph.Segment ramp,boolean start,List<RoadEnvelope.Deck> hosts){
        var ribbon=ramp.ribbon();double length=ribbon.length();
        // The central third is always part of the authored alignment, including when both ends move.
        double maximum=length/3,previous=0,from=0,to=maximum;
        for(double distance=Math.min(1,maximum);;distance=Math.min(maximum,distance+1)){
            if(!occupied(ramp,ribbon,start?distance:length-distance,hosts)){
                from=previous;to=distance;
                for(int i=0;i<28;i++){
                    double mid=(from+to)/2;
                    if(occupied(ramp,ribbon,start?mid:length-mid,hosts))from=mid;else to=mid;
                }
                break;
            }
            if(distance==maximum)break;
            previous=distance;
        }
        // An edge-only contact still has a finite local joining area as wide as the ramp pavement.
        double reach=Math.min(maximum,Math.max(to,ramp.edge().profile().width()/2));
        double station=start?reach:length-reach;
        var samples=ramp.curve().parameterSamples(.025);var at=ribbon.stations();
        for(int i=1;i<at.size();i++)if(at.get(i).length()>=station){
            double f=(station-at.get(i-1).length())/(at.get(i).length()-at.get(i-1).length());
            return samples.get(i-1).t()+f*(samples.get(i).t()-samples.get(i-1).t());
        }
        throw new IllegalArgumentException("无法定位匝道接入区");
    }
    public static List<RoadGraph.Segment> moveEnd(RoadGraph.Segment original,boolean start,Point3 delta,List<RoadEnvelope.Deck> hosts){
        var endpoint=start?original.start():original.end();var socket=Objects.requireNonNull(endpoint.socket());
        List<RoadGraph.Segment> pieces;
        if(socket.fixedNode()==null)pieces=RoadJunctions.splitAt(original,limit(original,start,hosts));
        else pieces=List.of(original);
        int index=start?0:pieces.size()-1;var near=pieces.get(index);
        var fixed=start?near.end():near.start();
        var changed=new RoadGraph.Node(endpoint.id(),move(endpoint.position(),delta),endpoint.rules(),socket.fixedAt(fixed.id()),endpoint.signals(),endpoint.curveCut(),endpoint.oneSide(),endpoint.mainPort(),endpoint.furniture());
        var c=near.curve();double oldChord=c.start().distance(c.end());
        double scale=Math.min(1,changed.position().distance(fixed.position())/oldChord);
        var out=c.start().mix(c.out(),scale);var in=c.end().mix(c.in(),scale);
        var first=start?changed:fixed;var last=start?fixed:changed;
        if(start)out=move(out,delta);else in=move(in,delta);
        for(int step=0;step<=8;step++){
            double blend=step/8.;var chord=changed.position().mix(fixed.position(),1d/3);
            var updated=near.reshaped(first,last,start?out.mix(chord,blend):out,start?in:in.mix(chord,blend));
            if(folds(updated)&&!ForceBuild.enabled())continue;
            var result=new ArrayList<>(pieces);result.set(index,updated);return List.copyOf(result);
        }
        throw new IllegalArgumentException("平移后匝道接头的路面发生自重叠，请调整接入位置");
    }
    private static boolean folds(RoadGraph.Segment road){
        var faces=RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance());
        for(int i=1;i<faces.size();i++)for(int j=0;j<i;j++)if(RoadEnvelope.check(faces.get(i),faces.get(j))!=null)return true;
        return false;
    }
    private RampEnds(){}
}
