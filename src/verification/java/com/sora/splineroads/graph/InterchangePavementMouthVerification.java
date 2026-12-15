package com.sora.splineroads.graph;

import java.util.*;

/** A no-emergency-lane mouth starts under real pavement and opens without an exposed flat cap. */
public final class InterchangePavementMouthVerification {
    private static int checks,mouths;
    private static double maximumOutside,minimumAdvance;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static String name(RampMouths.Alignment path){return path.pieces().get(0).edge().interchange().name();}
    private static double outside(RampMouths.Mouth mouth,RoadRibbon.Station at){
        double half=mouth.ramp().profile().width()/2;
        return Math.max(mouth.side()*RampMouths.project(mouth.host().path(),at.at(-half)).lateral(),
            mouth.side()*RampMouths.project(mouth.host().path(),at.at(half)).lateral());
    }
    private static void ordinary(InterchangeLayout.Plan plan){
        int count=0,expected=0;var layout=RampMouths.layout(plan.roads());
        for(var route:layout.alignments())if(route.profile().roadClass().connector()&&InterchangeLayout.weavingSide(route.profile())==0)
            for(boolean start:new boolean[]{true,false})if(route.terminal(start)&&route.fromEnd(start,0).widthScale()<.94)expected++;
        for(var mouth:layout.mouths()){
            var tip=mouth.rampAt(0);double width=mouth.ramp().profile().width();
            if(mouth.host().profile().roadClass().connector()||tip.widthScale()*width>3.000001)continue;
            String label=name(mouth.ramp())+"/"+mouth.start();
            check(!RampMouths.emergencyShoulder(mouth),"ordinary fixture gained an emergency lane");
            var decks=new ArrayList<RoadEnvelope.Deck>();
            for(var road:mouth.host().pieces())decks.addAll(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5));
            for(int i=0;i<=12;i++){
                var point=tip.at(-width/2+width*i/12);
                check(decks.stream().anyMatch(d->d.containsXZ(point)&&Math.abs(d.yAt(point)-point.y())<1e-7),
                    "complete ramp end face protrudes beyond the actual host pavement: "+label+" at="+point);
            }
            double first=outside(mouth,tip),last=first;
            double host=mouth.hostAt(0).widthScale()*mouth.host().profile().width()/2;
            maximumOutside=Math.max(maximumOutside,first-host);
            check(first<=host+1e-7,"no-shoulder mouth exposes its initial end cap: "+label);
            var previous=tip.center();
            // Short common exit/entry stems stop blending at their halfway point.
            // Do not extrapolate such a stem past the next genuine ramp junction.
            double transition=Math.min(64,mouth.ramp().path().length()/2);
            for(double meter=.5;meter<=transition;meter+=.5){
                var at=mouth.rampAt(meter);double edge=outside(mouth,at);
                if(meter<=24){
                    var boundary=Math.abs(RampMouths.motorEdge(mouth.host().profile(),mouth.side()));
                    for(double x:new double[]{-width/2,width/2}){
                        var projection=RampMouths.project(mouth.host().path(),at.at(x));
                        check(mouth.side()*projection.lateral()>=boundary*projection.station().widthScale()-1e-5,
                            "Widening consumes a retained motor lane: "+label+" at "+meter);
                    }
                }
                // A fully opened, nearly parallel auxiliary lane has sub-millimetre
                // miter-frame variation. Never accept a cumulative retreat above 5 mm.
                check(edge>=last-.005,"mouth outer edge bulges then turns back during the endpoint transition: "+label+" d="+meter+" previous="+last+" actual="+edge);
                double advance=RampMouths.dot(at.center().sub(previous),mouth.direction());
                minimumAdvance=Math.min(minimumAdvance,advance);
                check(advance>0,"mouth endpoint blend reverses along the host: "+label);
                previous=at.center();last=Math.max(last,edge);
            }
            check(last>first+1,"mouth did not open into a distinct ramp");
            if(transition>=24){
                double fullAt=Math.min(24,mouth.nose()-8);
                check(fullAt>=18,"mouth has no independent full-width approach before its physical fork: "+label);
                var opened=mouth.rampAt(fullAt);double hostEdge=mouth.hostAt(fullAt).widthScale()*mouth.host().profile().width()/2;
                check(opened.widthScale()*width>=width-.05,"no-shoulder approach is still nominally narrow 24 m from its tip: "+label);
                check(outside(mouth,opened)-hostEdge>=width-.65,"full nominal width remains buried inside the main road instead of supplying an early usable lane: "+label);
            }
            count++;mouths++;
        }
        check(count>0&&count==expected,"ordinary geometry omitted a real tapered entry or exit: expected="+expected+", actual="+count);
    }
    private static CrossSection asymmetric(CrossSection.RoadClass roadClass,double shoulderHeight,CrossSection.Flow shoulderFlow){
        return new CrossSection("asymmetric-mouth-proof",1,List.of(
            new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"),
            new CrossSection.Band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("right",CrossSection.Kind.SHOULDER,shoulderFlow,3.5,shoulderHeight,"splineroads:road/asphalt")),false,Map.of(),roadClass);
    }
    private static void actualSide(){
        for(var roadClass:List.of(CrossSection.RoadClass.ORDINARY,CrossSection.RoadClass.HIGHWAY)){
            var level=asymmetric(roadClass,0,CrossSection.Flow.NONE);
            check(InterchangeLayout.mainMouthLateral(level,1,1,10,3)==10,"same-side 3.5 m shoulder did not preserve the authored mouth");
            check(Math.abs(InterchangeLayout.mainMouthLateral(level,-1,1,10,3)-4.5)<1e-9,"opposite-side emergency lane incorrectly protects a narrow verge");
            check(Math.abs(InterchangeLayout.mainMouthLateral(level,1,.5,10,3)-1.5)<1e-9,"narrowed physical shoulder was treated as a full emergency lane");
            check(Math.abs(InterchangeLayout.mainMouthLateral(asymmetric(roadClass,.2,CrossSection.Flow.NONE),1,1,10,3)-1)<1e-9,"raised shoulder was used as traversable host pavement");
            check(Math.abs(InterchangeLayout.mainMouthLateral(asymmetric(roadClass,0,CrossSection.Flow.REVERSE),1,1,10,3)-1)<1e-9,"opposite-flow shoulder was used as the exit's emergency lane");
        }
    }
    public static int run(){
        checks=mouths=0;maximumOutside=Double.NEGATIVE_INFINITY;minimumAdvance=Double.POSITIVE_INFINITY;
        actualSide();int layouts=0;
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(int lanes:new int[]{4,6})for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true}){
                var options=new InterchangeLayout.Options(lanes,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false);
                var plan=InterchangeLayout.place(style,new UUID(0,1043),new Point3(73,41,-89),.37,mirror,style.defaultLoops(),left,options);
                ordinary(plan);layouts++;
            }
        System.out.printf(Locale.ROOT,"Paved ramp mouths: %d layouts, %d complete end faces, maximum initial protrusion %.9f m, minimum forward half-meter step %.6f m, %d checks%n",layouts,mouths,maximumOutside,minimumAdvance,checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private InterchangePavementMouthVerification(){}
}
