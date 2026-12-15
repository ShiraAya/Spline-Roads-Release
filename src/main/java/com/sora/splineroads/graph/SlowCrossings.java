package com.sora.splineroads.graph;

import java.util.*;

/** Level street turns retain marked crossings. A ramp owns its overlap with a sidewalk. */
public final class SlowCrossings {
    public record Mark(Point3 a,Point3 b,Point3 c,CrossSection.Kind kind){}
    private record Band(CrossSection.Band value,double left,double right){}
    static boolean slow(CrossSection.Band band){return band.kind()==CrossSection.Kind.WALK||band.kind()==CrossSection.Kind.CYCLE;}
    private static List<Band> bands(CrossSection section,LaneTapers.Lane lane){
        return bands(section,lane,false);
    }
    private static List<Band> bands(CrossSection section,LaneTapers.Lane lane,boolean includeCurbs){
        var out=new ArrayList<Band>();double x=-section.width()/2;int side=RampOptions.outerSide(section,lane);
        for(var band:section.bands()){
            double right=x+band.width();
            if((slow(band)||includeCurbs&&band.kind()==CrossSection.Kind.CURB)&&(side<0?right<=lane.center():x>=lane.center()))out.add(new Band(band,x,right));
            x=right;
        }
        return out;
    }
    public static boolean requires(CrossSection section,LaneTapers.Lane lane){return !bands(section,lane).isEmpty();}
    /** Follow only recorded auxiliary-lane inheritance inside this connected host family. */
    public static String continuingLane(String lane,CrossSection host,List<RoadGraph.Segment> family){
        for(var band:host.bands())if(band.kind()==CrossSection.Kind.MOTOR&&band.id().equals(lane))return lane;
        var seen=new HashSet<String>();LaneTapers.Lane inherited=null;
        while(seen.add(lane)){
            for(var band:host.bands())if(band.kind()==CrossSection.Kind.MOTOR&&band.id().equals(lane))
                return inherited==null||band.direction()==inherited.flow()&&Math.abs(band.height()-inherited.height())<1e-7?lane:null;
            if(!lane.startsWith(RampSections.ADDED_PREFIX))return null;
            LaneTapers.Lane receiver=null;
            for(var member:family)for(var span:member.edge().tapers()){
                if(!span.lane().equals(lane)||span.temporary()||span.painted())continue;
                if(span.receiver().equals(LaneTapers.CLOSED_EDGE))return null;
                var profile=member.edge().profile();var slots=LaneTapers.lanes(profile);
                var source=slots.stream().filter(l->l.id().equals(span.lane())).findFirst().orElse(null);
                var next=slots.stream().filter(l->l.id().equals(span.receiver())).findFirst().orElse(null);
                if(source==null||next==null||!LaneTapers.adjacent(source,next)||Math.abs(source.height()-next.height())>=1e-7||
                        inherited!=null&&(source.flow()!=inherited.flow()||Math.abs(source.height()-inherited.height())>=1e-7))return null;
                if(receiver!=null&&(!receiver.id().equals(next.id())||receiver.flow()!=next.flow()||Math.abs(receiver.height()-next.height())>=1e-7))return null;
                receiver=next;
            }
            if(receiver==null)return null;
            inherited=receiver;lane=receiver.id();
        }
        return null;
    }
    private static LaneTapers.Lane connected(RoadGraph.Segment branch,RoadGraph.Segment host){
        for(var n:List.of(branch.start(),branch.end()))if(n.socket()!=null&&n.socket().slowCrossing()&&LaneJunctions.attached(n,host))
            for(var lane:LaneTapers.lanes(host.edge().profile()))if(lane.id().equals(n.socket().lane()))return lane;
        return null;
    }
    /** Compare the ramp with the host motor plane at an ordinary curb. A separate cut determines final surface ownership. */
    public static Map<RoadEnvelope.Deck,RoadEnvelope.Deck> motorPlane(RoadGraph.Segment branch,RoadGraph.Segment host,RoadRibbon path){
        var lane=connected(branch,host);return lane==null?Map.of():motorPlane(host,path,lane.id());
    }
    public static Map<RoadEnvelope.Deck,RoadEnvelope.Deck> motorPlane(RoadGraph.Segment host,RoadRibbon path,String laneId){
        return motorPlane(host,path,laneId,false);
    }
    public static Map<RoadEnvelope.Deck,RoadEnvelope.Deck> motorPlane(RoadGraph.Segment host,RoadRibbon path,String laneId,boolean includeCurbs){
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElse(null);if(lane==null)return Map.of();
        var result=new HashMap<RoadEnvelope.Deck,RoadEnvelope.Deck>();
        for(var band:bands(host.edge().profile(),lane,includeCurbs)){
            double dy=band.value.height()-lane.height();
            if(Math.abs(dy)<1e-7||Math.abs(dy)>.6)continue;
            var actual=RoadEnvelope.strip(path,band.left,band.right,band.value.height(),host.edge().clearance());
            var plane=RoadEnvelope.strip(path,band.left,band.right,lane.height(),host.edge().clearance());
            for(int i=0;i<actual.size();i++){
                var face=actual.get(i);if(band.value.raisedPaving())face=face.withContact(RoadEnvelope.Contact.SIDEWALK);
                result.put(face,plane.get(i));
            }
        }
        return result;
    }
    public static List<RoadEnvelope.Deck> atMotorPlane(List<RoadEnvelope.Deck> faces,Map<RoadEnvelope.Deck,RoadEnvelope.Deck> plane){
        return plane.isEmpty()?faces:faces.stream().map(d->plane.getOrDefault(d,d)).toList();
    }
    /** Cut just the XZ intersection of a raised walk and an attached ramp.
     * overlap(walk, ramp) interpolates on the walk, so the very same masks
     * cut collision, top, underside and exposed walls even with crossfall. */
    public static void cutWalk(Map<Integer,List<RoadEnvelope.Deck>> cuts,List<RoadEnvelope.Deck> source,
                               Map<RoadEnvelope.Deck,RoadEnvelope.Deck> plane,List<RoadEnvelope.Deck> contact){
        if(contact.isEmpty())return;
        var index=new DeckClipIndex(contact);var local=new ArrayList<RoadEnvelope.Deck>();
        for(var walk:source){
            if(walk.contact()!=RoadEnvelope.Contact.SIDEWALK)continue;
            local.clear();index.collect(walk.a(),walk.b(),walk.c(),walk.c(),local);
            var reference=plane.getOrDefault(walk,walk);
            for(var ramp:local){
                if(!RoadEnvelope.coplanarOverlap(reference,ramp))continue;
                var overlap=RoadEnvelope.overlap(walk,ramp);
                for(int i=2;i<overlap.size();i++){
                    // The mask is on the original top. Its thickness is the
                    // actual step down to the matching motor plane.
                    double step=walk.a().y()-reference.a().y();
                    var cut=new RoadEnvelope.Deck(overlap.get(0),overlap.get(i-1),overlap.get(i),0,walk.strip(),step)
                            .withContact(RoadEnvelope.Contact.SIDEWALK);
                    if(Math.abs(cut.area())>1e-10)cuts.computeIfAbsent(walk.strip(),k->new ArrayList<>()).add(cut);
                }
            }
        }
    }
    public static List<Mark> paint(RoadGraph.Segment branch,RoadGraph.Segment host,RoadRibbon path,List<RoadEnvelope.Deck> contact){
        var lane=connected(branch,host);return lane==null?List.of():paint(host,path,contact,lane.id());
    }
    public static List<Mark> paint(RoadGraph.Segment host,RoadRibbon path,List<RoadEnvelope.Deck> contact,String laneId){
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElse(null);if(lane==null||contact.isEmpty())return List.of();
        var result=new ArrayList<Mark>();double from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY;
        for(var face:contact)for(var p:List.of(face.a(),face.b(),face.c())){double at=Gantries.project(path,p);from=Math.min(from,at);to=Math.max(to,at);}
        double phase=host.edge().paintPhase(),start=path.stations().get(0).length();var stations=path.stations();
        final double startAt=from,endAt=to;
        for(var band:bands(host.edge().profile(),lane)){
            boolean bike=band.value.kind()==CrossSection.Kind.CYCLE;
            if(bike&&path.cycleSpans().stream().anyMatch(s->s.band().equals(band.value.id())&&s.from()<=endAt+1&&s.to()>=startAt-1))continue;
            double step=bike?1.25:.85,ink=bike?.45:.42,margin=Math.min(.12,band.value.width()*.10);
            for(double bar=Math.floor((from+phase)/step)*step-phase;bar<=to;bar+=step){
                double lo=Math.max(start,bar),hi=Math.min(path.length(),bar+ink);if(hi<=lo)continue;
                var sub=new ArrayList<RoadRibbon.Station>();sub.add(path.station(lo));
                for(var s:stations)if(s.length()>lo&&s.length()<hi)sub.add(s);sub.add(path.station(hi));
                var patch=new RoadRibbon(sub);
                if(bike){
                    double width=Math.min(.24,(band.right-band.left)*.20);
                    stripes(result,patch,band.left+margin,band.left+margin+width,band.value,contact);
                    stripes(result,patch,band.right-margin-width,band.right-margin,band.value,contact);
                }else stripes(result,patch,band.left+margin,band.right-margin,band.value,contact);
            }
        }
        return List.copyOf(result);
    }
    private static void stripes(List<Mark> out,RoadRibbon patch,double left,double right,CrossSection.Band band,List<RoadEnvelope.Deck> contacts){
        for(var stripe:RoadEnvelope.strip(patch,left,right,band.height(),0))for(var ramp:contacts){
            var polygon=RoadEnvelope.overlap(stripe,ramp);if(polygon.size()<3)continue;
            for(int i=2;i<polygon.size();i++){
                var a=polygon.get(0);var b=polygon.get(i-1);var c=polygon.get(i);
                if(Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))>1e-8)
                    out.add(new Mark(raised(stripe,a),raised(stripe,b),raised(stripe,c),band.kind()));
            }
        }
    }
    private static Point3 raised(RoadEnvelope.Deck deck,Point3 p){return new Point3(p.x(),deck.yAt(p)+.025,p.z());}
    private SlowCrossings(){}
}
