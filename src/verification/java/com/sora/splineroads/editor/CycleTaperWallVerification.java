package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Reproduces the wall cap projecting 1.147 mm across a real cycle/taper work seam. */
public final class CycleTaperWallVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static CrossSection.Band band(String id,CrossSection.Kind kind,CrossSection.Flow flow,double width,double height){return new CrossSection.Band(id,kind,flow,width,height,"minecraft:stone");}
    private static CrossSection profile(){return new CrossSection("cycle_taper_wall",1,List.of(
            band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15),band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2,0),
            band("emergency_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),
            band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,.15),band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),
            band("emergency_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2,0),band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15)))
            .withLighting(StreetLights.Config.OFF);}
    private static Point3 point(double x,double angle){return new Point3(8192.25+x*Math.cos(angle),-51.75+x*.02,-4096.75+x*Math.sin(angle));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,UUID alignment,CrossSection profile){
        var curve=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,140016),a.id(),b.id(),curve.out(),curve.in(),profile,5).withAlignment(alignment));
    }
    private static CycleUnderpass.Span cycle(boolean reverse,double offset){
        double start=-46.2180364427779,from=13.54758855722227,to=31.535195473670086,end=72.9;
        return reverse?new CycleUnderpass.Span("cycle_l",-13,-11,offset-end,offset-to,offset-from,offset-start,5.1):
                new CycleUnderpass.Span("cycle_r",11,13,start+offset,from+offset,to+offset,end+offset,5.1);
    }
    private static void fixture(boolean reverse,double angle){
        var profile=profile();var alignment=UUID.randomUUID();var seam=new RoadGraph.Node(UUID.randomUUID(),point(0,angle),Map.of(),null,TrafficSignals.NONE,true);
        var a=new RoadGraph.Node(UUID.randomUUID(),point(-35.1,angle));var b=new RoadGraph.Node(UUID.randomUUID(),point(18.9,angle));
        var before=reverse?road(seam,a,alignment,profile):road(a,seam,alignment,profile);
        var after=reverse?road(b,seam,alignment,profile):road(seam,b,alignment,profile);
        double beforeLength=before.ribbon().length(),afterLength=after.ribbon().length();
        before=new RoadGraph.Segment(before.start(),before.end(),before.edge().withCycleSpans(List.of(cycle(reverse,reverse?0:beforeLength))));
        var taper=new LaneTapers.Span(UUID.randomUUID(),reverse?"r2":"f2",reverse?"r1":"f1",reverse?afterLength:0,reverse?0:afterLength,0,afterLength/32);
        after=new RoadGraph.Segment(after.start(),after.end(),after.edge().withTapers(List.of(taper)).withCycleSpans(List.of(cycle(reverse,reverse?afterLength:0))));
        int walls=0;
        try(var index=new SpatialRoads()){
            index.installAll(List.of(before,after));
            for(var road:List.of(before,after)){
                var geometry=index.get(road.edge().id());
                for(var part:geometry.fixtures())if(part.surface()==RoadFixtures.Surface.CONCRETE&&Math.abs(part.width()-.2)<1e-8){
                    walls++;check(part.startRight()!=null&&part.endRight()!=null,"cycle walls carry the road's two real end frames");
                    var corners=part.bottom();
                    for(int k=0;k<4;k+=2){var delta=corners.get(k+1).sub(corners.get(k));
                        check(Math.abs(delta.x()*Math.cos(angle)+delta.z()*Math.sin(angle))<1e-8,"wall thickness remains within its work section end plane");}
                }
                index.validate(geometry,Set.of(road.edge().id()));checks++;
            }
        }
        check(walls>10,"the test exercises a real graded cycle passage with taper walls");
    }
    public static int run(){checks=0;for(boolean reverse:new boolean[]{false,true})for(double angle:new double[]{0,.71})fixture(reverse,angle);System.out.println("Cycle taper wall checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private CycleTaperWallVerification(){}
}
