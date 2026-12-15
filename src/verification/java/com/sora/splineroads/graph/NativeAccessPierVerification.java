package com.sora.splineroads.graph;

import java.util.*;

/** The user's one-lane access must not turn an untouched green median into
 * carriageway when its saved native surface is rebuilt. */
public final class NativeAccessPierVerification {
    private static int checks;
    private static void require(boolean ok,String note){checks++;if(!ok)throw new AssertionError(note);}
    private static CrossSection section(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p,RoadGraph.Structure structure){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,8801),start.id(),end.id(),c.out(),c.in(),p,5,structure));
    }
    private static double area(List<RoadEnvelope.Deck> decks){return decks.stream().mapToDouble(d->Math.abs(d.area())/2).sum();}
    public static int run(){
        checks=0;int restored=0,formerlyRejected=0;
        for(boolean reverse:List.of(false,true))for(double heading:new double[]{0,.47}){
            double dx=Math.cos(heading),dz=Math.sin(heading);
            var origin=new Point3(-441.84,56,1419.93);
            var host=road(origin.add(new Point3(-200*dx,0,-200*dz)),origin.add(new Point3(300*dx,0,300*dz)),section("o6_green"),RoadGraph.Structure.GROUND);
            var target=road(origin.add(new Point3(65*dx,10,65*dz)),origin.add(new Point3(160*dx,10,160*dz)),section("o1_one"),RoadGraph.Structure.ELEVATED);
            var landing=DrawnAccess.landing(host,200,target.edge().profile(),reverse);
            var start=new RoadGraph.Node(UUID.randomUUID(),landing);var curve=RoadCurve.line(landing,target.start().position());
            var link=new RoadGraph.Segment(start,target.start(),new RoadGraph.Edge(UUID.randomUUID(),host.edge().owner(),start.id(),target.start().id(),curve.out(),curve.in(),target.edge().profile(),5,RoadGraph.Structure.AUTO));
            var changed=DrawnAccess.plan(List.of(host),host,200,target,target.start().id(),List.of(link),host.edge().owner(),
                    reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD);
            for(var part:changed){
                var form=part.edge().form();if(form==null||form.kind()!=RoadForm.Kind.ACCESS_HOST)continue;
                var path=part.ribbon();var raw=form.decks(part.start().position(),5);
                var decks=form.decks(part.start().position(),5,path,part.edge().profile());
                require(Math.abs(area(raw)-area(decks))<Math.max(1e-6,area(raw)*1e-8),"seat annotation changed the actual clipped pavement area");
                if(path.length()<3)continue;
                var row=path.station(path.length()/2);var head=row.center().add(new Point3(0,10,0));
                double floor=BridgePiers.seatHeight(head,1.5,decks,row.rightX(),row.rightZ());
                if(Double.isFinite(floor)){
                    var column=BridgePiers.post(new Point3(head.x(),floor,head.z()),1.5,8.8,row.rightX(),row.rightZ());
                    boolean oldConflict=column.collision().stream().anyMatch(a->raw.stream().anyMatch(b->RoadEnvelope.check(a.asPier(),b)!=null));
                    require(column.collision().stream().allMatch(a->decks.stream().allMatch(b->RoadEnvelope.check(a.asPier(),b)==null)),"existing column in intact median is still rejected");
                    require(!Double.isFinite(BridgePiers.seatHeight(head,1.5,raw,row.rightX(),row.rightZ())),"fixture does not reproduce the missing native support metadata");
                    restored++;if(oldConflict)formerlyRejected++;
                }
                for(var lane:LaneTapers.lanes(part.edge().profile())){
                    var at=row.at(lane.center());var traffic=BridgePiers.post(at,1.5,8.8,row.rightX(),row.rightZ());
                    if(raw.stream().noneMatch(d->d.containsXZ(at)&&Math.abs(d.yAt(at)-at.y())<1e-5))continue;
                    require(traffic.collision().stream().anyMatch(a->decks.stream().anyMatch(b->RoadEnvelope.check(a.asPier(),b)!=null)),"pier in a surviving traffic lane was allowed");
                }
            }
        }
        require(restored>0&&formerlyRejected>0,"did not reproduce and restore a real native-access median seat");
        // A removed square in the median must remain absent, even if the band
        // underneath still supplies a nominal seat reference.
        var path=RoadRibbon.of(RoadCurve.line(new Point3(0,64,-10),new Point3(0,64,10)));
        var profile=section("o6_green");var nominal=RoadEnvelope.decks(path,profile,5);
        var holeA=new RoadEnvelope.Deck(new Point3(-.2,64,-.2),new Point3(.2,64,-.2),new Point3(.2,64,.2),0,0);
        var holeB=new RoadEnvelope.Deck(new Point3(-.2,64,-.2),new Point3(.2,64,.2),new Point3(-.2,64,.2),0,0);
        var cut=new ArrayList<RoadEnvelope.Deck>();
        for(var d:nominal)for(var a:RoadEnvelope.subtract(d,holeA))for(var b:RoadEnvelope.subtract(a,holeB))
            cut.add(new RoadEnvelope.Deck(b.a(),b.b(),b.c(),b.clearance(),b.strip(),b.thickness()));
        var marked=NativeSupportSeats.apply(cut,path,profile,5);
        require(!Double.isFinite(BridgePiers.seatHeight(new Point3(0,75,0),1.5,marked)),"seat annotation filled a real median opening");
        System.out.println("Native access bridge seats: "+checks+" checks passed; restored="+restored+", previously rejected="+formerlyRejected);return checks;
    }
    public static void main(String[] args){run();}
    private NativeAccessPierVerification(){}
}
