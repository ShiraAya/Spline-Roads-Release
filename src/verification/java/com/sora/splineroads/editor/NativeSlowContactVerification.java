package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** The native client fixture's short surveyed arms and exact slow-band order
 * exercise overlapping divider-opening/cycle sample boundaries away from the
 * origin. Check actual fitted contacts in construction order, including cuts. */
public final class NativeSlowContactVerification {
    private static int checks,pairs,cases;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection profile(boolean slow,boolean left){
        var original=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        if(!slow)return left?StandardSections.mirror(original):original;
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("green_left",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(original.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_right",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var profile=new CrossSection("feedback_slow_true_true",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(profile):profile;
    }
    private static InterchangeLayout.Plan fixture(double degrees,boolean both,boolean left){
        var center=new Point3(5208.5,-48,1791.5);var style=InterchangeLayout.Style.CLOVERLEAF;
        double angle=Math.toRadians((degrees-90)/2);
        var source=InterchangeLayout.place(style,new UUID(0,6121011),center,angle,false,style.defaultLoops(),left);
        var ports=new ArrayList<>(source.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z()-center.z(),p.position().x()-center.x())));
        double ground=ports.stream().mapToDouble(p->p.position().y()).min().orElseThrow();var axes=new ArrayList<InterchangeEditor.Axis>();
        for(var port:ports){
            var delta=port.position().sub(center);boolean upper=port.position().y()>ground+1;
            double yaw=upper?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?degrees:degrees+180);
            var begin=new Point3(center.x(),ground+(upper?10:0),center.z());var end=begin.add(new Point3(Math.cos(yaw)*240,0,Math.sin(yaw)*240));
            var road=source.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=road.ribbon();var tip=path.station(road.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),profile(both||!upper,left),tip.widthScale()*road.edge().profile().width(),port.position()));
        }
        return InterchangeEditor.adapt(source,center,axes,false);
    }
    private static SpatialRoads.Geometry geometry(RoadGraph.Segment road){
        var path=road.ribbon();return new SpatialRoads.Geometry(road,road,path,LaneTransfers.originalDecks(road,path),Set.of(),Set.of(),List.of(),List.of(),Map.of());
    }
    private static void contacts(String label,List<RoadGraph.Segment> roads){
        var incident=new HashMap<UUID,List<SpatialRoads.Geometry>>();var installed=new ArrayList<SpatialRoads.Geometry>();
        for(var road:ConstructionOrder.hostOrder(roads)){
            var current=geometry(road);
            check(current.ribbon().cycleSpans().equals(road.edge().cycleSpans()),label+": crossing sampling lost the authored cycle floors");
            check(current.ribbon().stations().get(0).center().distance(road.start().position())<1e-7,label+": sampling moved the start");
            check(current.ribbon().station(current.ribbon().length()).center().distance(road.end().position())<1e-7,label+": sampling moved the end");
            for(var n:List.of(road.start(),road.end()))incident.computeIfAbsent(n.id(),id->new ArrayList<>()).add(current);
            var validation=new SpatialRoads.ValidationSession(n->incident.getOrDefault(n,List.of()),List.of());
            for(var previous:installed){
                pairs++;SpatialRoads.checkAdjusted(current,previous,(id,issue,description)->{
                    throw new AssertionError(label+": staged native slow contact "+description+issue);
                },validation);
            }
            installed.add(current);
        }
        System.out.println("NATIVE_SLOW_CONTACT scene="+label+" sections="+roads.size()+" exactPairChecks="+pairs);
    }
    private static void scenario(double degrees,boolean both,boolean left){
        var plan=fixture(degrees,both,left);String label=degrees+"-upperSlow="+both+"-left="+left;
        contacts(label,plan.roads());
        var work=new ArrayList<RoadGraph.Segment>();for(var road:plan.roads())work.addAll(RoadJunctions.workSections(road,64,true));
        check(work.size()>plan.roads().size(),"native fixture did not exercise real work cuts");contacts(label+"-64m",work);cases++;
    }
    public static int run(){
        checks=pairs=cases=0;
        for(double degrees:new double[]{75,90})for(boolean both:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})scenario(degrees,both,left);
        System.out.println("NATIVE_SLOW_CONTACT_PASS cases="+cases+" pairChecks="+pairs+" geometryChecks="+checks);return checks+pairs;
    }
    public static void main(String[] args){run();}
    private NativeSlowContactVerification(){}
}
