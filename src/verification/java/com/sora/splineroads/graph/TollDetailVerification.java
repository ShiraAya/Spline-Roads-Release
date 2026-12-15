package com.sora.splineroads.graph;

import java.util.*;
import static com.sora.splineroads.graph.CrossSection.*;

/** Regression checks for the signed plaza axis, splitter run-out and roadside furniture. */
public final class TollDetailVerification {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static RoadGraph.Segment road(CrossSection profile,double yaw){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-540,60,230));
        var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(Math.cos(yaw)*900,0,Math.sin(yaw)*900)));
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5));
    }
    private static void markings(){
        var lanes=new TollStation.Direction(2,2,1,2);
        for(boolean both:List.of(false,true))for(boolean reverse:List.of(false,true))for(double yaw:new double[]{0,.6435,1.74,3.93}){
            var c=new TollStation.Config("Gate 东山 18",both,reverse,false,false,lanes,lanes,both?3:1,4,5,6);
            var core=TollStation.plan(road(c.section(TollStation.Zone.A),yaw),c).get(1);
            var mid=TollStation.coreCenter(core).center();
            var model=TollFurniture.build(core,core.ribbon());
            check(model.signs().stream().allMatch(s->s.fitInk()&&s.color()==0xffffff),"plaque must use measured white glyphs");
            for(String name:List.of("ETC","人工")){
                int color=name.equals("ETC")?0xff007446:0xff125a9d;
                check(model.parts().stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==color).count()
                    ==model.signs().stream().filter(s->s.text().equals(name)).count(),"one coloured face per lane");
            }
            check(model.parts().stream().filter(p->p.surface()==RoadFixtures.Surface.TOLL_BEACON).count()==(both?32:16),"two opaque lamps on each end of every island");
            for(var parts:List.of(List.of(core),RoadJunctions.workSections(core,1.93))){
                double outer=0,ink=0;
                for(var piece:parts)for(var strip:RoadPaint.strips(piece,piece.ribbon(),piece.ribbon())){
                    double length=strip.a().center().distance(strip.b().center());
                    if(Math.abs(strip.right()-strip.left()-.15)>1e-6){outer+=length;continue;}
                    ink+=length;
                    for(var end:List.of(strip.a(),strip.b())){
                        var p=end.center().sub(mid);
                        double along=p.x()*Math.cos(yaw)+p.z()*Math.sin(yaw);
                        check(Math.abs(along)>=TollMarkings.TIP-1e-6,"divider crosses the hatched nose");
                    }
                }
                check(outer>=55.99,"both edge stripes survive");
                check(ink>0,"exterior approach dashes survive");
            }
        }
    }
    private static void lights(){
        var shared=StandardSections.band("shared",Kind.MOTOR,Flow.BOTH,4);
        var walk=StandardSections.band("walk",Kind.WALK,Flow.NONE,3);
        var config=new StreetLights.Config(StreetLights.Side.BOTH,22,true);
        for(var bands:List.of(List.of(shared),List.of(walk,shared))){
            var profile=new CrossSection("single",1,bands).withLighting(config);
            check(StreetLights.candidates(road(profile,.5),0,0).isEmpty(),"shared single lane");
            check(profile.lighting().equals(config),"saved lighting intact");
        }
        for(var kind:List.of(Kind.MOTOR,Kind.BUS)){
            var profile=new CrossSection("two",1,List.of(shared,StandardSections.band("other",kind,Flow.FORWARD,4))).withLighting(config);
            check(!StreetLights.candidates(road(profile,.5),0,0).isEmpty(),"second physical lane must enable normal lights");
        }
        for(var preset:StandardSections.ALL)if(preset.group().equals("高速"))check(preset.section().lighting().equals(StreetLights.Config.OFF),"unchanged highway default");
        var one=StandardSections.ALL.stream().filter(p->p.section().id().equals("o1_one")).findFirst().orElseThrow();
        check(!StreetLights.candidates(road(one.section(),.45),0,0).isEmpty(),"one-way single stays lit");
    }
    private static void trees(){
        for(var plant:Planting.values())for(int i=0;i<24;i++){
            var foot=new Point3(-17.75+i*9,64,123.5);
            var dir=new Point3(.8,0,.6);
            var old=RoadPlants.model(foot,plant,dir);var now=RoadPlants.sidewalk(foot,plant,dir);
            check(old.stream().filter(RoadFixtures.Part::solid).toList().equals(now.stream().filter(RoadFixtures.Part::solid).toList()),"changed tree contact");
            check(now.equals(RoadPlants.sidewalk(foot,plant,dir)),"non-repeatable crown");
            check(old.equals(now)==(plant==Planting.NONE||plant==Planting.FLOWERS),"only sidewalk trees change");
        }
    }
    public static void main(String[] args){
        markings();lights();trees();
        System.out.println("TollDetailVerification: "+checks+" checks passed");
    }
    private TollDetailVerification(){}
}
