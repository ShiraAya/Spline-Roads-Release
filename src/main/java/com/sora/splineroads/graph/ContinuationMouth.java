package com.sora.splineroads.graph;

import java.util.*;

/** Adjacent 4 m lanes carry 0.5 m paved edges on the standard ramp. Only the
 * coplanar edge contact at their common port is joint pavement. Test the
 * actual motor strips separately, including across generated curve cuts. */
final class ContinuationMouth {
    private static final double LIMIT=TerminalSpec.DEFAULT_GUARD;
    private record End(double meter,RoadRibbon ribbon,List<RoadEnvelope.Deck> motors,double reach){
        boolean near(double limit){return meter>=-limit&&meter<=ribbon.length()+limit;}
        boolean local(int strip,List<Point3> polygon,double limit){
            var rows=ribbon.stations();
            if(strip<1||strip>=rows.size())return false;
            var a=rows.get(strip-1);var b=rows.get(strip);
            var d=b.center().sub(a.center());double norm=d.x()*d.x()+d.z()*d.z();
            if(norm<1e-10)return false;
            for(var p:polygon){
                var v=p.sub(a.center());
                double t=Math.max(0,Math.min(1,(v.x()*d.x()+v.z()*d.z())/norm));
                if(Math.abs(a.length()+(b.length()-a.length())*t-meter)>limit)return false;
            }
            return true;
        }
    }
    private final End a,b;
    private ContinuationMouth(End a,End b){this.a=a;this.b=b;}

    private static boolean pair(TerminalSpec a,TerminalSpec b){
        return a.kind()==TerminalKind.FREE_NODE&&b.kind()==TerminalKind.FREE_NODE&&a.snapNodeId()!=null
                &&a.snapNodeId().equals(b.snapNodeId())&&!a.laneId().isEmpty()&&!b.laneId().isEmpty()&&!a.laneId().equals(b.laneId());
    }
    static boolean at(TerminalSpec terminal,double distance,FreeRampDraft peer){
        return peer!=null&&distance<=LIMIT&&(pair(terminal,peer.startTerminal())||pair(terminal,peer.endTerminal()));
    }
    private static End end(FreeRampDraft draft,TerminalSpec terminal,RoadRibbon ribbon,double phase,CrossSection profile){
        var frames=draft.surfaceFrames();
        if(frames.isEmpty())return null;
        double meter=(terminal==draft.startTerminal()?0:frames.get(frames.size()-1).station())-phase;
        double reach=frames.get(terminal==draft.startTerminal()?0:frames.size()-1).jointReach();
        for(var band:profile.bands()){
            if(band.kind()!=CrossSection.Kind.SHOULDER&&band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS)return null;
        }
        var lanes=LaneTapers.lanes(profile);if(lanes.isEmpty())return null;
        double low=lanes.get(0).center()-lanes.get(0).width()/2;
        var last=lanes.get(lanes.size()-1);double high=last.center()+last.width()/2;
        // Broad emergency lanes remain protected like the motor pavement.
        double half=profile.width()/2;
        return new End(meter,ribbon,RoadEnvelope.strip(ribbon,Math.min(low,.5-half),Math.max(high,half-.5),0,0),reach);
    }
    static ContinuationMouth between(RoadGraph.Segment a,RoadGraph.Segment b,RoadRibbon path,RoadRibbon other){
        var draft=a.edge().freeRamp();var peer=b.edge().freeRamp();
        if(draft==null||peer==null||draft.alignmentId().equals(peer.alignmentId()))return null;
        if(!at(draft.startTerminal(),0,peer)&&!at(draft.endTerminal(),0,peer))return null;
        return between(draft,path==null?a.ribbon():path,a.edge().paintPhase(),a.edge().profile(),b,other==null?b.ribbon():other);
    }
    private static ContinuationMouth between(FreeRampDraft a,RoadRibbon path,double phase,CrossSection profile,RoadGraph.Segment peer,RoadRibbon other){
        var b=peer.edge().freeRamp();
        for(var one:List.of(a.startTerminal(),a.endTerminal()))for(var two:List.of(b.startTerminal(),b.endTerminal())){
            if(!pair(one,two))continue;
            var first=end(a,one,path,phase,profile);
            var second=end(b,two,other,peer.edge().paintPhase(),peer.edge().profile());
            if(first!=null&&second!=null){
                double range=Math.max(LIMIT,Math.max(first.reach(),second.reach()));
                if(first.near(range)&&second.near(range))return new ContinuationMouth(first,second);
            }
        }
        return null;
    }
    boolean allows(RoadEnvelope.Deck left,RoadEnvelope.Deck right,List<Point3> overlap){
        double limit=Math.max(LIMIT,Math.max(a.reach(),b.reach()));
        if(!a.local(left.strip(),overlap,limit)||!b.local(right.strip(),overlap,limit)||!RoadEnvelope.coplanarOverlap(left,right))return false;
        int i=(left.strip()-1)*2,j=(right.strip()-1)*2;
        for(int x=i;x<i+2;x++)for(int y=j;y<j+2;y++)
            if(RoadEnvelope.hasArea(RoadEnvelope.overlap(a.motors().get(x),b.motors().get(y))))return false;
        return true;
    }

    /** The initial XZ survey cannot distinguish coplanar edges from a crossing.
     * Every deferred pair is retested on the fitted, graded pavement. */
    static Point3 conflict(FreeRampDraft draft,List<RoadCurve> curves,Collection<RoadGraph.Segment> deferred){
        if(deferred.isEmpty())return null;
        double phase=0;
        for(var curve:curves){
            var path=FreeRampGeometry.applySurfaceFrames(RoadRibbon.of(curve,true,true),draft,phase);
            var faces=RoadEnvelope.decks(path,draft.profile(),draft.clearance());
            var index=new DeckClipIndex(faces);var near=new ArrayList<RoadEnvelope.Deck>();
            for(var peer:deferred){
                var other=peer.ribbon();var contact=between(draft,path,phase,draft.profile(),peer,other);
                for(var face:RoadEnvelope.decks(other,peer.edge().profile(),peer.edge().clearance())){
                    near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);
                    for(var candidate:near){
                        var issue=RoadEnvelope.check(candidate,face);
                        if(issue!=null&&(contact==null||!contact.allows(candidate,face,RoadEnvelope.overlap(candidate,face))))
                            return issue.at();
                    }
                }
            }
            phase+=path.length();
        }
        return null;
    }
}
