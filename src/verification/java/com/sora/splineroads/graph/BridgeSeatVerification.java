package com.sora.splineroads.graph;

import java.util.*;

/** Actual foundation footprints, lower pavement heights, protected traffic and the solid central guardrail. */
public final class BridgeSeatVerification {
    private static int checks;
    private static void require(boolean ok,String note){checks++;if(!ok)throw new AssertionError(note);}
    private static CrossSection section(CrossSection.Kind kind,double width){return new CrossSection("seat",1,List.of(
        new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
        new CrossSection.Band("refuge",kind,CrossSection.Flow.NONE,width,0,"splineroads:road/asphalt"),
        new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")));}
    private static RoadRibbon road(double yaw,double grade){return RoadRibbon.fromPoints(List.of(
        new Point3(-40*Math.sin(yaw),64-40*grade,40*Math.cos(yaw)),new Point3(40*Math.sin(yaw),64+40*grade,-40*Math.cos(yaw))));}
    public static int run(){
        checks=0;
        for(double yaw:new double[]{0,.37,Math.PI/2})for(double grade:new double[]{0,.035}){
            var path=road(yaw,grade);var center=path.station(path.length()/2);var head=new Point3(0,76,0);
            for(var kind:List.of(CrossSection.Kind.PLANTING,CrossSection.Kind.MEDIAN,CrossSection.Kind.BARRIER)){
                var profile=section(kind,8);var decks=RoadEnvelope.decks(path,profile,5);
                double lateral=kind==CrossSection.Kind.BARRIER?2.2:0;
                var base=center.at(lateral);head=new Point3(base.x(),76,base.z());
                double floor=BridgePiers.seatHeight(head,1.9,decks);
                require(Double.isFinite(floor),"A complete standard pier fits the wide "+kind+" yaw="+yaw);
                var pier=new BridgePiers.Pier(40,new Point3(head.x(),76,head.z()),floor,center.rightX(),center.rightZ(),2,false);
                var foot=well(pier);
                for(var p:foot.bottom())require(decks.stream().filter(RoadEnvelope.Deck::plantingSeat).anyMatch(d->d.containsXZ(p)&&d.yAt(p)>=floor-1e-8&&d.yAt(p)-floor<=RoadEnvelope.THICKNESS),
                    "Every footing corner is carried by the real lower slab, including grade");
                require(foot.collision().stream().allMatch(a->decks.stream().allMatch(b->RoadEnvelope.check(a.asPier(),b)==null)),"Full foot stays outside all protected lanes and rail reservations");
                var traffic=center.at(8/2+2);require(!Double.isFinite(BridgePiers.seatHeight(new Point3(traffic.x(),76,traffic.z()),1.9,decks)),"Vehicle lane is never a foundation");
                if(kind==CrossSection.Kind.BARRIER)require(!Double.isFinite(BridgePiers.seatHeight(new Point3(0,76,0),1.9,decks)),"The middle guardrail is solid even when its surrounding band is wide");
                var narrow=RoadEnvelope.decks(path,section(kind,1.8),5);
                require(!Double.isFinite(BridgePiers.seatHeight(new Point3(0,76,0),1.9,narrow)),"A narrow "+kind+" does not gain a pier exception");
            }
        }
        var path=road(0,0);var full=RoadEnvelope.decks(path,section(CrossSection.Kind.MEDIAN,4),5);
        var split=new ArrayList<RoadEnvelope.Deck>();
        // Leave a real central opening. All four foot corners alone would pass,
        // so this checks polygon coverage across the entire foundation.
        for(var d:full){
            var holeA=new RoadEnvelope.Deck(new Point3(-.2,64,-.2),new Point3(.2,64,-.2),new Point3(.2,64,.2),0,0);
            var holeB=new RoadEnvelope.Deck(new Point3(-.2,64,-.2),new Point3(.2,64,.2),new Point3(-.2,64,.2),0,0);
            for(var a:RoadEnvelope.subtract(d,holeA))split.addAll(RoadEnvelope.subtract(a,holeB));
        }
        require(!Double.isFinite(BridgePiers.seatHeight(new Point3(0,76,0),1.9,split)),"A hole inside the foot cannot be bridged by checking corners only");
        require(!Double.isFinite(BridgePiers.seatHeight(new Point3(0,64.2,0),1.9,full)),"The lower surface must be below the pier head");
        System.out.println("Bridge safe-strip foundations: "+checks+" checks passed");return checks;
    }
    private static RoadFixtures.Part well(BridgePiers.Pier pier){return pier.parts().stream().filter(p->p.width()==1.9&&p.height()==.35).findFirst().orElseThrow();}
    public static void main(String[]args){run();}
    private BridgeSeatVerification(){}
}
