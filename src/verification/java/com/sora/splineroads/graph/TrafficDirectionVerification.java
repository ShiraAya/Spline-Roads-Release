package com.sora.splineroads.graph;

import java.util.*;

/** Direction edits must reverse the actual arrows without moving the road or erasing its section. */
public final class TrafficDirectionVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    public static void main(String[] args){
        for(int lanes=1;lanes<=4;lanes++)for(var structure:List.of(RoadGraph.Structure.GROUND,RoadGraph.Structure.ELEVATED,RoadGraph.Structure.TUNNEL)){
            final String id="o"+lanes+"_one";
            var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow().withRoadName("测试路|Test").withSpeedLimit(50);
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(160,70,40));
            var curve=new RoadCurve(a.position(),new Point3(50,64,0),new Point3(130,70,30),b.position());
            var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
            var reversed=TrafficDirections.reverse(road);
            check(TrafficDirections.oneWay(reversed)==CrossSection.Flow.REVERSE,"motor traffic did not reverse");
            check(reversed.start().equals(a)&&reversed.end().equals(b)&&reversed.curve().equals(road.curve()),"direction edit moved road geometry");
            check(reversed.edge().structure()==structure&&reversed.edge().profile().roadName().equals(profile.roadName())&&reversed.edge().profile().speedLimit()==50,"direction edit lost road properties");
            var oldLanes=LaneTapers.lanes(profile);var newLanes=LaneTapers.lanes(reversed.edge().profile());
            for(int i=0;i<oldLanes.size();i++)check(oldLanes.get(i).id().equals(newLanes.get(i).id())&&oldLanes.get(i).center()==newLanes.get(i).center()&&oldLanes.get(i).width()==newLanes.get(i).width(),"lane identity or world offset changed");
            var forward=RoadPaint.directionArrows(road,road.ribbon(),List.of());var backward=RoadPaint.directionArrows(reversed,reversed.ribbon(),List.of());
            check(!forward.isEmpty()&&!backward.isEmpty()&&!forward.equals(backward),"rendered road arrows did not change direction");
            check(TrafficDirections.reverse(reversed).equals(road),"two direction changes are not reversible");
        }
        shared();
        UltraTurnVerification.run();
        bakedAccessArrows();
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(100,64,0));var curve=RoadCurve.line(a.position(),b.position());
        var two=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
        check(TrafficDirections.oneWay(two)==CrossSection.Flow.NONE,"two-way road offered one-way reversal");
        boolean rejected=false;try{TrafficDirections.reverse(two);}catch(IllegalArgumentException expected){rejected=true;}
        check(rejected,"server helper accepted a two-way reversal");
        System.out.println("TrafficDirectionVerification: "+checks+" checks passed");
    }
    private static void shared(){
        var shared=new CrossSection("shared",1,List.of(StandardSections.band("common",CrossSection.Kind.MOTOR,CrossSection.Flow.BOTH,3.5)));
        check(shared.width()==3.5&&LaneTapers.lanes(shared).size()==1&&shared.oneWayFlow()==CrossSection.Flow.NONE,"shared physical lane");
        check(TrafficDirections.reverse(shared).equals(shared),"shared mirror");
        var n=DrawnAccessVerification.node(0,64,0);
        var links=new ArrayList<RoadGraph.Segment>();
        for(var p:List.of(new Point3(-100,64,0),new Point3(100,64,0),new Point3(0,64,100))){
            var link=DrawnAccessVerification.road(n,new RoadGraph.Node(UUID.randomUUID(),p),shared,RoadGraph.Structure.GROUND);
            links.add(link);check(RoadPaint.directionArrows(link,link.ribbon(),List.of()).isEmpty(),"shared road has no automatic arrows");
            check(RoadPaint.previewStrips(link.ribbon(),shared).stream().noneMatch(RoadPaint.Strip::directionArrow),"shared preview");
        }
        var hub=RoadJunctions.hub(n,links);
        for(var link:links){
            var id=link.edge().startPort();
            check(hub.turns().stream().anyMatch(t->t.key().from().equals(id)),"incoming shared");
            check(hub.turns().stream().anyMatch(t->t.key().to().equals(id)),"outgoing shared");
        }
        for(var ground:List.of(CrossSection.TWO_LANE,shared)){
            var cap=DrawnAccess.reservation(ground,shared,false);
            check(cap.directions().stream().allMatch(d->d.access()==1),"both directed reservations");
            var host=DrawnAccessVerification.road(DrawnAccessVerification.node(-130,50,0),DrawnAccessVerification.node(300,50,0),ground,RoadGraph.Structure.GROUND);
            var target=DrawnAccessVerification.road(DrawnAccessVerification.node(135,62,0),DrawnAccessVerification.node(197,62,0),shared,RoadGraph.Structure.ELEVATED);
            var drawn=DrawnAccessVerification.connector(host,130,target,false,false,false);
            var planned=DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
            check(LaneTapers.lanes(DrawnAccessVerification.link(planned).edge().profile()).size()==1,"access width");
        }
    }
    private static void bakedAccessArrows(){
        for(boolean backwards:List.of(false,true))for(boolean below:List.of(false,true)){
            var ground=DrawnAccessVerification.profile("o2_one");var access=DrawnAccessVerification.profile("o1_one");
            var a=DrawnAccessVerification.node(-130,50,0);var b=DrawnAccessVerification.node(300,50,0);
            var host=DrawnAccessVerification.road(backwards?b:a,backwards?a:b,backwards?DrawnAccessVerification.reverse(ground):ground,RoadGraph.Structure.GROUND);
            double station=backwards?300:130;
            var target=DrawnAccessVerification.road(DrawnAccessVerification.node(135,below?38:62,0),DrawnAccessVerification.node(197,below?38:62,0),access,
                    below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
            var drawn=DrawnAccessVerification.connector(host,station,target,backwards,false,false);
            var roads=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
            int painted=0,heads=0;
            for(var road:roads){
                var form=road.edge().form();if(form==null||form.faces().stream().noneMatch(RoadPaint::directionArrow))continue;
                painted++;
                var reversed=TrafficDirections.reverse(road);var changed=reversed.edge().form();
                check(changed.rows().equals(form.rows())&&changed.group().equals(form.group())&&changed.kind()==form.kind()
                        &&Objects.equals(changed.islandAnchor(),form.islandAnchor())&&changed.medianGaps().equals(form.medianGaps())&&changed.priorRules().equals(form.priorRules()),"direction edit moved an access portal or changed its saved boundary metadata");
                check(changed.faces().stream().filter(f->!RoadPaint.directionArrow(f)).toList().equals(form.faces().stream().filter(f->!RoadPaint.directionArrow(f)).toList()),"reversal changed a portal guidance stripe or solid face");
                var oldArrows=form.faces().stream().filter(RoadPaint::directionArrow).toList();var newArrows=changed.faces().stream().filter(RoadPaint::directionArrow).toList();
                check(!newArrows.isEmpty()&&!newArrows.equals(oldArrows),"baked access arrows retained their previous direction");
                check(changed.equals(RoadForm.decode(changed.encode())),"saved access arrows lost their paint provenance");
                check(changed.fixtureContacts(new Point3(0,0,0)).equals(form.fixtureContacts(new Point3(0,0,0))),"arrow provenance changed fixture collision");
                var deck=changed.faces().stream().filter(f->f.layer()==RoadForm.Layer.DECK).map(TrafficDirectionVerification::triangle).toList();
                var protectedPaint=changed.faces().stream().filter(f->f.layer()==RoadForm.Layer.PAINT&&!RoadPaint.directionArrow(f)).map(TrafficDirectionVerification::triangle).toList();
                for(var face:newArrows){
                    check(face.solidDepth()==0&&face.layer()==RoadForm.Layer.PAINT,"direction marker turned an arrow into a solid fixture");
                    var center=face.a().add(face.b()).add(face.c()).mul(1./3);
                    check(deck.stream().anyMatch(d->d.containsXZ(center)&&Math.abs(d.yAt(center)-center.y())<1e-6),"redrawn arrow filled an access cutout");
                    var arrow=triangle(face);
                    check(protectedPaint.stream().noneMatch(d->RoadEnvelope.hasArea(RoadEnvelope.overlap(arrow,d))),"redrawn arrow overwrote portal guidance paint");
                }
                var profile=road.edge().profile();var path=form.ribbon(new Point3(0,0,0),profile.width());
                int sign=profile.oneWayFlow()==CrossSection.Flow.REVERSE?-1:1;
                for(var lane:LaneTapers.lanes(profile)){
                    double scale=Math.min(1,(lane.width()-.5)/3.8);
                    for(double meter=16-road.edge().paintPhase();meter+3<path.length();meter+=48){
                        if(meter<3)continue;
                        var forward=path.station(meter+sign*scale*2).at(lane.center()+scale*.2);
                        var backward=path.station(meter-sign*scale*2).at(lane.center()+scale*.2);
                        if(covers(oldArrows,forward)&&!covers(oldArrows,backward)&&covers(newArrows,backward)&&!covers(newArrows,forward))heads++;
                    }
                }
            }
            check(painted>0&&heads>0,"real access fixture did not reverse an observable arrow head");
        }
    }
    private static RoadEnvelope.Deck triangle(RoadForm.Face face){return new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0);}
    private static boolean covers(List<RoadForm.Face> faces,Point3 p){return faces.stream().map(TrafficDirectionVerification::triangle).anyMatch(d->d.containsXZ(p));}
}
