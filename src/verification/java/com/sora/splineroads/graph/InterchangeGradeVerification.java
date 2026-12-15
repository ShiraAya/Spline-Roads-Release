package com.sora.splineroads.graph;

import java.util.*;

/** Whole-route elevation shape, including the joins between work sections. */
public final class InterchangeGradeVerification {
    private static int checks,routes;
    private static double maximumGrade,maximumChange,maximumRate;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void route(List<RoadGraph.Segment> roads){
        roads.sort(Comparator.comparingDouble(r->r.edge().paintPhase()));
        var points=new ArrayList<Point3>();
        for(var road:roads)for(var station:road.ribbon().stations())
            if(points.isEmpty()||points.get(points.size()-1).distance(station.center())>1e-8)points.add(station.center());
        String name=roads.get(0).edge().interchange().name();
        double first=points.get(0).y(),last=points.get(points.size()-1).y(),high=Double.NEGATIVE_INFINITY,total=0;
        int previousSign=0,reversals=0;double previousGrade=Double.NaN,walked=0;
        var stations=new ArrayList<RoadRibbon.Station>();
        for(int i=0;i<points.size();i++){
            var point=points.get(i);high=Math.max(high,point.y());
            if(i==0){stations.add(new RoadRibbon.Station(point,1,0,0));continue;}
            var previous=points.get(i-1);double run=Math.hypot(point.x()-previous.x(),point.z()-previous.z());
            walked+=run;stations.add(new RoadRibbon.Station(point,1,0,walked));
            double delta=point.y()-previous.y(),grade=delta/run;total+=Math.abs(delta);
            maximumGrade=Math.max(maximumGrade,Math.abs(grade));
            check(Math.abs(grade)<=.150001,"ramp grade exceeds 15%: "+name);
            int sign=Math.abs(delta)<1e-7?0:delta>0?1:-1;
            if(sign!=0){if(previousSign!=0&&sign!=previousSign)reversals++;previousSign=sign;}
            if(Double.isFinite(previousGrade)){
                double change=Math.abs(grade-previousGrade);
                maximumChange=Math.max(maximumChange,change);
                check(change<=.03,"abrupt grade change at a vertical curve or work seam: "+name);
            }
            previousGrade=grade;
        }
        // Measure a physical length, independent of where the 80 m work cuts
        // happen to split an otherwise straight sampled chord.
        var path=new RoadRibbon(stations);
        for(double meter=10;meter<walked-10;meter+=2){
            double before=(path.station(meter).center().y()-path.station(meter-10).center().y())/10;
            double after=(path.station(meter+10).center().y()-path.station(meter).center().y())/10;
            double rate=Math.abs(after-before)/10;maximumRate=Math.max(maximumRate,rate);
            check(rate<=.006,"ramp changes its grade too rapidly over a fixed road length: "+name);
        }
        check(reversals<=1,"ramp contains repeated hills or a dip before its bridge crest: "+name);
        check(total<=(high-first)+(high-last)+1e-5,"ramp descends and climbs again between its mouths: "+name);
        check(points.get(0).y()>=40-1e-7&&points.get(points.size()-1).y()>=40-1e-7,"ramp endpoint went underground");
        routes++;
    }
    public static int run(){
        checks=0;routes=0;maximumGrade=0;maximumChange=0;maximumRate=0;
        for(var style:List.of(InterchangeLayout.Style.TURBINE,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(int mask:style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(style.defaultLoops()))
                for(int variant=0;variant<4;variant++){
                    boolean left=(variant&1)!=0,mirror=(variant&2)!=0;
                    var options=new InterchangeLayout.Options(variant==0?2:variant==3?8:6,
                        variant==0?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY,
                        variant==3?InterchangeLayout.Divider.GREEN:InterchangeLayout.Divider.YELLOW,false);
                    var plan=InterchangeLayout.place(style,new UUID(0,1010),new Point3(73,40,-91),.37,mirror,mask,left,options);
                    var groups=new LinkedHashMap<UUID,List<RoadGraph.Segment>>();
                    for(var road:plan.roads()){
                        String name=road.edge().interchange().name();
                        if(!road.edge().profile().roadClass().connector())continue;
                        if(style==InterchangeLayout.Style.TURBINE?!name.endsWith(left?" 右转":" 左转"):!name.contains("非定向"))continue;
                        groups.computeIfAbsent(road.edge().alignment(),k->new ArrayList<>()).add(road);
                    }
                    check(groups.size()==(style==InterchangeLayout.Style.TURBINE?4:2),"vertical-profile fixtures omitted a fitted route");
                    groups.values().forEach(InterchangeGradeVerification::route);
                }
        System.out.printf(Locale.ROOT,"Interchange vertical profiles: %d complete ramps, grade %.6f, adjacent grade change %.6f, grade rate %.6f /m, %d checks%n",routes,maximumGrade,maximumChange,maximumRate,checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeGradeVerification(){}
}
