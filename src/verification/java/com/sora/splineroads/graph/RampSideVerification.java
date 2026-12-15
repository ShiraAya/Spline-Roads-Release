package com.sora.splineroads.graph;

import java.util.*;

/** Outer-side identity and existing lane positions survive recentering an expanded profile. */
public final class RampSideVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var from=new RoadGraph.Node(UUID.randomUUID(),a);var to=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(from,to,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1414),from.id(),to.id(),curve.out(),curve.in(),profile,5));
    }
    private static CrossSection profile(boolean twoWay,boolean mirrored,int asymmetric){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,asymmetric<0?18:.5));
        if(twoWay)for(int i=0;i<2;i++)bands.add(StandardSections.band("opposite_"+i,CrossSection.Kind.MOTOR,mirrored?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE,4));
        for(int i=0;i<2;i++)bands.add(StandardSections.band("selected_"+i,CrossSection.Kind.MOTOR,mirrored?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,asymmetric>0?18:.5));
        return new CrossSection("outer_side",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection add(CrossSection profile,LaneTapers.Lane selected,int side,int serial){
        var bands=new ArrayList<>(profile.bands());int index=0;while(!bands.get(index).id().equals(selected.id()))index++;
        bands.add(index+(side>0?1:0),StandardSections.band(RampSections.ADDED_PREFIX+serial,CrossSection.Kind.MOTOR,selected.flow(),selected.width()));
        return new CrossSection(profile.id(),profile.version(),bands).withLighting(StreetLights.Config.OFF);
    }
    private static void repeated(boolean twoWay,boolean mirrored,int asymmetric){
        var original=profile(twoWay,mirrored,asymmetric);var current=original;
        var raw=RoadRibbon.fromPoints(List.of(new Point3(0,64,0),new Point3(160,64,0)));
        var expected=new LinkedHashMap<String,Point3>();for(var lane:LaneTapers.lanes(original))expected.put(lane.id(),raw.station(80).at(lane.center()));
        var flow=mirrored?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;int side=twoWay?1:mirrored?-1:1;
        for(int count=0;count<4;count++){
            var lane=LaneTapers.lanes(current).stream().filter(l->l.flow()==flow).max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
            check(RampOptions.outerSide(current,lane)==side,"asymmetric profile changed the selected carriageway's outside");
            var host=road(new Point3(0,64,0),new Point3(160,64,0),current);
            for(var other:LaneTapers.lanes(current))if(other.flow()==flow)
                check(RampOptions.outer(new LaneJunctions.Target(host,other,.5,0,0))==other.id().equals(lane.id()),"outer-lane validation changed after adding a band");
            var before=RampSections.baseShape(raw,current);var newCenter=before.station(80).at(lane.center()+side*lane.width());
            current=add(current,lane,side,count);expected.put(RampSections.ADDED_PREFIX+count,newCenter);
            var after=RampSections.baseShape(raw,current);
            for(var existing:LaneTapers.lanes(current))check(after.station(80).at(existing.center()).distance(expected.get(existing.id()))<1e-7,"expanding the outside moved existing lane "+existing.id());
        }
        var otherFlow=flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        if(twoWay)for(var lane:LaneTapers.lanes(current))if(lane.flow()==otherFlow)check(RampOptions.outerSide(current,lane)==-side,"the opposite carriageway lost its outside");
    }
    private static void crossing(){
        var p=profile(false,false,0);var selected=LaneTapers.lanes(p).get(1);p=add(p,selected,1,0);
        var host=road(new Point3(0,64,0),new Point3(160,64,0),p);
        var extra=LaneTapers.lanes(p).stream().filter(l->l.id().startsWith(RampSections.ADDED_PREFIX)).findFirst().orElseThrow();
        var anchor=host.ribbon().station(40).at(extra.center());
        var rampProfile=new CrossSection("r1",1,List.of(StandardSections.band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)),false,Map.of(),CrossSection.RoadClass.RAMP);
        var across=road(anchor,anchor.add(new Point3(60,0,-20)),rampProfile);boolean blocked=false;
        try{LaneExitCrossing.check(List.of(across),List.of(host),id->List.of());}catch(LaneExitCrossing.Conflict expected){blocked=true;}
        check(blocked,"expanded lane anchor escaped the crossing check because nominal widthScale replaced its actual boundaries");
        var outside=road(anchor,anchor.add(new Point3(60,0,20)),rampProfile);
        LaneExitCrossing.check(List.of(outside),List.of(host),id->List.of());check(true,"outside branch remains valid");
    }
    public static int run(){checks=0;for(boolean twoWay:new boolean[]{false,true})for(boolean mirrored:new boolean[]{false,true})for(int asymmetric:new int[]{-1,0,1})repeated(twoWay,mirrored,asymmetric);crossing();return checks;}
    public static void main(String[] args){System.out.println("RampSideVerification passed: "+run()+" checks");}
    private RampSideVerification(){}
}
