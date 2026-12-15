package com.sora.splineroads.graph;

import java.util.*;

/** Non-directional turns must share the detached right-turn ramps, not open another mainline exit. */
public final class InterchangeIndirectTopologyVerification {
    private static int checks,mouths;
    private static double smallestMainGap,shortestStem,worstCenterError,leastTangentMatch;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static String name(RampMouths.Alignment road){return road.pieces().get(0).edge().interchange().name();}
    private static boolean indirect(RampMouths.Alignment road){return name(road).contains("非定向");}
    private static void hostProfile(RampMouths.Alignment host){
        var points=host.path().stations();double direction=Math.signum(points.get(points.size()-1).center().y()-points.get(0).center().y());
        double previousGrade=0;
        for(int i=1;i<points.size();i++){
            var a=points.get(i-1).center();var b=points.get(i).center();
            double grade=(b.y()-a.y())/Math.hypot(b.x()-a.x(),b.z()-a.z());
            check(direction*grade>=-1e-8,"shared right-turn host reverses its vertical direction");
            check(Math.abs(grade)<=.150001,"level shared stems leave an excessive right-turn grade");
            check(Math.abs(grade-previousGrade)<=.03,"right-turn host has an abrupt grade change beside its common stem");
            previousGrade=grade;
        }
    }
    private static void check(InterchangeLayout.Plan plan){
        var layout=RampMouths.layout(plan.roads());int terminals=0;var hosts=new HashSet<RampMouths.Alignment>();
        for(var road:layout.alignments())if(indirect(road))for(boolean start:new boolean[]{true,false}){
            var found=layout.mouths().stream().filter(m->m.ramp()==road&&m.start()==start).toList();
            check(found.size()==1,"indirect movement has no unique actual shared mouth: "+name(road));
            var mouth=found.get(0);var host=mouth.host();String ownName=name(road),hostName=name(host);
            hosts.add(host);
            check(host.profile().roadClass().connector(),"indirect movement still opens directly on a mainline: "+ownName);
            check(!indirect(host)&&!hostName.startsWith("连续集散道"),"indirect movement chose another indirect/loop host");
            check(ownName.charAt(start?0:2)==hostName.charAt(start?0:2),"shared ramp serves the wrong traffic movement: "+ownName+" / "+hostName);
            var tip=road.fromEnd(start,0);var projection=RampMouths.project(host.path(),tip.center());
            double error=tip.center().distance(projection.station().center());worstCenterError=Math.max(worstCenterError,error);
            check(error<1e-6,"shared mouth is displaced from its actual right-turn host: "+ownName+" error="+error);
            check(Math.abs(tip.widthScale()*road.profile().width()-5)<1e-7,"shared mouth still uses a narrow mainline peel-in");
            check(Math.abs(projection.station().widthScale()*host.profile().width()-5)<1e-7,"shared host lacks its full one-lane section");
            double tangent=Math.abs(RampMouths.dot(RampMouths.tangent(tip),RampMouths.tangent(projection.station())));
            leastTangentMatch=Math.min(leastTangentMatch,tangent);
            check(tangent>.9995,"non-directional mouth has an abrupt heading change: "+ownName);
            double stem=start?mouth.hostMeter():host.path().length()-mouth.hostMeter();shortestStem=Math.min(shortestStem,stem);
            check(stem>=150,"right-turn shared stem is still beside the initial mainline peel-in");
            double mainGap=Double.POSITIVE_INFINITY;
            for(var main:layout.alignments())if(!main.profile().roadClass().connector()){
                var at=RampMouths.project(main.path(),tip.center());
                double gap=at.distance()-(main.profileAt(at.station().length()).width()*at.station().widthScale()+5)/2;
                mainGap=Math.min(mainGap,gap);
            }
            smallestMainGap=Math.min(smallestMainGap,mainGap);
            check(mainGap>=12,"shared mouth has not physically separated from the mainline pavement: "+ownName+" gap="+mainGap);
            check(mouth.nose()>8&&mouth.nose()<96,"new fork/merge does not finish inside its level shared stem: "+ownName+" nose="+mouth.nose());
            // The first samples occupy the same physical surface and preserve the
            // host grade; the flyover must not start climbing while still overlapping it.
            for(double d=0;d<=mouth.nose()-1;d+=2){
                var branch=mouth.rampAt(d);var parent=mouth.hostAt(d);
                check(Math.abs(branch.center().y()-parent.center().y())<1e-7,"shared stem separates vertically before its gore nose");
            }
            terminals++;mouths++;
        }
        hosts.forEach(InterchangeIndirectTopologyVerification::hostProfile);
        check(terminals==4,"each half-clover layout needs two indirect movements and four real shared mouths");
    }
    public static int run(){
        checks=0;mouths=0;smallestMainGap=shortestStem=Double.POSITIVE_INFINITY;worstCenterError=0;leastTangentMatch=1;int layouts=0;
        var options=List.of(new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false),
            new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false),
            new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
        for(int mask:new int[]{3,5,6,9,10,12})for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true}){
            var selected=options.get(layouts%options.size());
            var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVER_INDIRECT,new UUID(0,1027),new Point3(73,41,-89),.37,mirror,mask,left,selected);
            check(plan);layouts++;
        }
        System.out.printf(Locale.ROOT,"Indirect topology: %d layouts, %d actual shared mouths, main pavement gap %.6f m, common stem %.6f m, center error %.9f m, tangent dot %.9f, %d checks%n",layouts,mouths,smallestMainGap,shortestStem,worstCenterError,leastTangentMatch,checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeIndirectTopologyVerification(){}
}
