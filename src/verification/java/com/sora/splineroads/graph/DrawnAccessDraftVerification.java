package com.sora.splineroads.graph;

import java.util.*;

/** The drawing tool uses real terminal identity and each authored endpoint tangent. */
public final class DrawnAccessDraftVerification {
    private static int checks;
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static CrossSection section(int reverse,int forward){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        for(int i=0;i<reverse;i++)bands.add(new CrossSection.Band("reverse"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,2,0,"splineroads:road/asphalt"));
        for(int i=0;i<forward;i++)bands.add(new CrossSection.Band("forward"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("right",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        return new CrossSection("drawn",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
    }
    private static CrossSection reverse(CrossSection profile){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=profile.bands().size()-1;i>=0;i--){var b=profile.bands().get(i);var flow=b.direction();
            if(flow!=CrossSection.Flow.NONE)flow=flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            bands.add(new CrossSection.Band(b.id(),b.kind(),flow,b.width(),b.height(),b.material()));
        }
        return new CrossSection("reversed",1,bands,false,Map.of(),profile.roadClass());
    }
    private static RoadGraph.Segment road(Point3 first,Point3 last,CrossSection profile,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(UUID.randomUUID(),first);var b=new RoadGraph.Node(UUID.randomUUID(),last);var c=RoadCurve.line(first,last);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,215),a.id(),b.id(),c.out(),c.in(),profile,5,structure));
    }
    private static DrawnAccessDraft.Contact port(RoadGraph.Segment road,boolean start,int degree){
        var node=start?road.start():road.end();
        var hit=RoadSnapping.find(node.position(),List.of(road),EnumSet.of(RoadSnapping.Mode.NODE),1.5);
        check(hit!=null&&hit.node().equals(node.id())&&road.edge().id().equals(hit.road()),"Node snapping lost the owning road identity");
        return new DrawnAccessDraft.Contact(hit,road,degree);
    }
    private static DrawnAccessDraft.Contact ground(RoadGraph.Segment road,double meter){
        var row=road.ribbon().station(meter);var hit=new RoadSnapping.Hit(row.center(),RampMouths.tangent(row),null,RoadSnapping.Mode.TANGENT,0,road.edge().id(),"",0);
        return new DrawnAccessDraft.Contact(hit,road,0);
    }
    private static void directions(){
        for(boolean tunnel:new boolean[]{false,true})for(boolean targetStart:new boolean[]{false,true})for(boolean drawFromTarget:new boolean[]{false,true}){
            var profile=section(2,1);var target=road(new Point3(-30,tunnel?-80:80,0),new Point3(30,tunnel?-80:80,0),profile,tunnel?RoadGraph.Structure.EXCAVATION:RoadGraph.Structure.ELEVATED);
            var host=road(new Point3(-220,0,0),new Point3(220,0,0),section(3,3),RoadGraph.Structure.AUTO);
            var elevated=port(target,targetStart,1);var receiving=ground(host,targetStart?100:340);
            var first=drawFromTarget?elevated:receiving;var last=drawFromTarget?receiving:elevated;
            var path=RoadCurve.line(first.hit().point(),last.hit().point());
            boolean backwards=path.tangent(0).x()<0;var drawn=backwards?reverse(profile):profile;
            var result=DrawnAccessDraft.match(drawn,List.of(path),first,last);
            check(result!=null,"A valid high-grade drawing was not recognised");
            check(result.targetAtStart()==drawFromTarget&&result.endpoint().equals(elevated.hit().node()),"Drawing direction changed target node ownership");
            check(result.host().equals(host)&&result.target().equals(target),"Ground and elevated roles were swapped");
            check(result.backwards()==backwards,"Lane directions did not follow the actual authored endpoint tangent");
            check(result.landing().distance(DrawnAccess.landing(host,result.station(),drawn,backwards))<1e-8,"Draft did not use the native directional landing");
            check(DrawnAccessDraft.match(drawn,List.of(path),drawFromTarget?port(target,targetStart,2):receiving,
                drawFromTarget?receiving:port(target,targetStart,2))==null,"An interior graph node was accepted as an elevated dead end");
        }
    }
    private static void endpointTangents(){
        var profile=section(2,1);var target=road(new Point3(-60,12,0),new Point3(0,12,0),profile,RoadGraph.Structure.ELEVATED);
        var host=road(new Point3(-200,0,0),new Point3(200,0,0),section(3,3),RoadGraph.Structure.AUTO);
        var first=port(target,false,1);var last=ground(host,300);
        var a=first.hit().point();var b=last.hit().point();
        // The endpoint approaches from the far side although the overall chord points east.
        var curve=new RoadCurve(a,a.add(new Point3(30,0,0)),b.add(new Point3(30,0,0)),b);
        var result=DrawnAccessDraft.match(profile,List.of(curve),first,last);
        check(result!=null&&result.backwards(),"A curved access used its chord instead of its ground-end tangent");
        boolean rejected=false;
        try{DrawnAccessDraft.match(section(1,1),List.of(curve),first,last);}catch(IllegalArgumentException expected){rejected=true;}
        check(rejected,"A mismatching elevated cross section entered the automatic access path");
        var flat=road(new Point3(-60,0,0),new Point3(0,0,0),profile,RoadGraph.Structure.AUTO);
        check(DrawnAccessDraft.match(profile,List.of(RoadCurve.line(flat.end().position(),b)),port(flat,false,1),last)==null,
            "An ordinary same-level road became an elevated access");
        check(DrawnAccessDraft.match(profile,List.of(curve),first,ground(host,0))==null,"Ground endpoint replaced the required middle-of-road landing");
    }
    private static void oneLaneGroundDirections(){
        var profile=DrawnAccessVerification.profile("o1_one");
        for(boolean tunnel:new boolean[]{false,true})for(boolean targetStart:new boolean[]{false,true})
                for(boolean drawFromTarget:new boolean[]{false,true})for(boolean reverseHost:new boolean[]{false,true})
                for(var desired:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            var target=road(new Point3(-30,tunnel?44:68,0),new Point3(30,tunnel?44:68,0),profile,
                    tunnel?RoadGraph.Structure.EXCAVATION:RoadGraph.Structure.ELEVATED);
            var host=road(new Point3(reverseHost?260:-260,56,0),new Point3(reverseHost?-260:260,56,0),
                    section(2,2),RoadGraph.Structure.GROUND);
            var port=port(target,targetStart,1);double x=targetStart?-150:150;
            double station=reverseHost?260-x:x+260;var contact=ground(host,station);
            var raw=RoadCurve.line(drawFromTarget?port.hit().point():contact.hit().point(),
                    drawFromTarget?contact.hit().point():port.hit().point());
            var first=drawFromTarget?port:contact;var last=drawFromTarget?contact:port;
            var initial=DrawnAccessDraft.match(profile,List.of(raw),first,last,desired);
            check(initial!=null,"Single-lane access was not recognised");
            var moved=DrawnAccess.mouthCurve(raw,!drawFromTarget,host.ribbon().station(station),initial.landing(),false,false);
            var match=DrawnAccessDraft.match(profile,List.of(moved),first,last,desired);
            var curve=match.curves().get(0);int direction=match.profile().oneWayFlow()==CrossSection.Flow.FORWARD?1:-1;
            var highTangent=curve.tangent(drawFromTarget?0:1).mul(direction);
            check(highTangent.x()>0,"Drawing order silently reversed traffic on the existing high road");
            var lowTangent=curve.tangent(drawFromTarget?1:0).mul(direction);
            double along=lowTangent.x()*(reverseHost?-1:1);
            check(desired==CrossSection.Flow.FORWARD?along>0:along<0,"Ground direction button disagreed with the actual endpoint tangent");
            var expected=DrawnAccess.landing(host,station,match.profile(),match.backwards());
            check(expected.distance(match.landing())<1e-8,"Selected ground traffic direction did not select its own lanes");
            var groundNode=new RoadGraph.Node(UUID.randomUUID(),match.landing());
            var a=drawFromTarget?(targetStart?target.start():target.end()):groundNode;
            var b=drawFromTarget?groundNode:(targetStart?target.start():target.end());
            var source=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,215),a.id(),b.id(),
                    moved.out(),moved.in(),profile,5,RoadGraph.Structure.AUTO));
            var planned=DrawnAccess.plan(List.of(host),host,station,target,port.hit().node(),List.of(source),new UUID(0,215),desired);
            var link=DrawnAccessVerification.link(planned);
            check(link.curve().equals(curve),"Server construction did not preserve the direction-selected preview curve");
            check(link.edge().profile().equals(match.profile()),"Server and client chose different one-lane traffic directions");
            check((drawFromTarget?curve.out():curve.in()).equals(drawFromTarget?moved.out():moved.in()),
                    "Changing ground direction moved the high-road control handle");
        }
    }
    private static void asymmetricOneLaneOrientation(){
        var profile=new CrossSection("asymmetric_one",1,List.of(
                new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.12,"minecraft:stone"),
                new CrossSection.Band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,3.5,0,"splineroads:road/asphalt"),
                new CrossSection.Band("shoulder",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt")),false,Map.of())
                .withLighting(new StreetLights.Config(StreetLights.Side.RIGHT,24));
        var backwards=DrawnAccess.connectionProfile(profile,profile,true);
        check(DrawnAccess.sameSpecification(backwards,profile,true),"Reversed one-lane drawing failed to mirror an asymmetric target section");
        check(backwards.bands().get(0).id().equals("shoulder")&&backwards.bands().get(2).id().equals("walk"),"Reversed drawing moved the sidewalk to the wrong world side");
        check(backwards.lighting().side()==StreetLights.Side.LEFT,"Reversed drawing did not keep its lighting on the same physical verge");
        var opposite=DrawnAccess.connectionProfile(profile,TrafficDirections.reverse(profile),false);
        check(opposite.bands().get(0).id().equals("walk")&&opposite.oneWayFlow()==CrossSection.Flow.REVERSE,"Matching an existing reverse lane unnecessarily mirrored the physical section");
    }
    public static int run(){checks=0;directions();endpointTangents();oneLaneGroundDirections();asymmetricOneLaneOrientation();return checks;}
    public static void main(String[] args){System.out.println("Drawn access draft: "+run()+" endpoint, direction and landing checks");}
    private DrawnAccessDraftVerification(){}
}
