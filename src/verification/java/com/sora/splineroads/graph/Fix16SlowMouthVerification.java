package com.sora.splineroads.graph;

import java.util.*;

/** Raised slow bands retain their owner and physical height at a ramp socket. */
public final class Fix16SlowMouthVerification {
    private static int checks; private static long sequence;
    private static UUID id(){return new UUID(1633,++sequence);}
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection hostProfile(){return new CrossSection("slow_mouth_host",1,List.of(
            StandardSections.band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),
            new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"))).withLighting(StreetLights.Config.OFF);}
    private static CrossSection rampProfile(){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection section,UUID alignment){
        var x=new RoadGraph.Node(id(),a);var y=new RoadGraph.Node(id(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(id(),id(),x.id(),y.id(),c.out(),c.in(),section,5,RoadGraph.Structure.ELEVATED).withAlignment(alignment));
    }
    private static void provenance(String extra){
        var host=road(new Point3(0,64,0),new Point3(100,64,0),hostProfile(),id());
        var lane=LaneTapers.lanes(host.edge().profile()).get(0);var from=new LaneJunctions.Target(host,lane,0,0,0);
        var start=host.ribbon().station(0).at(lane.center());var draft=road(start,new Point3(60,64,30),rampProfile(),id());
        var faces=RoadEnvelope.decks(host.ribbon(),host.edge().profile(),5);var objects=new ArrayList<RampRouting.Obstacle>();
        for(var face:faces)objects.add(new RampRouting.Obstacle(face.a().y()-5.6,face.a().y()+5.6,host.edge().alignment(),"socket host",face));
        if(!extra.equals("none"))for(var face:faces)if(face.contact()==RoadEnvelope.Contact.SIDEWALK){
            double rise=extra.equals("upper")?3:extra.equals("different_height")?.15:0;
            var dy=new Point3(0,rise,0);var foreign=new RoadEnvelope.Deck(face.a().add(dy),face.b().add(dy),face.c().add(dy),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
            objects.add(new RampRouting.Obstacle(foreign.a().y()-5.6,foreign.a().y()+5.6,extra.equals("foreign_owner")?id():host.edge().alignment(),extra,foreign));
        }
        var raw=RoadEnvelope.decks(draft.ribbon(),draft.edge().profile(),5);
        check(objects.stream().filter(o->extra.equals("none")?o.face().contact()==RoadEnvelope.Contact.SIDEWALK:o.label().equals(extra))
                .anyMatch(o->raw.stream().anyMatch(face->RoadEnvelope.check(face,o.face())!=null)),
                "fixture has a real raised-band conflict before socket ownership: "+extra);
        RampRouting.ClearanceSurvey survey=(p,r,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,
                objects.stream().filter(o->o.face().heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r)!=null).toList());
        boolean rejected=false;
        try{
            var result=RampRouting.fitClearance(draft,from,null,List.of(),RampOptions.DEFAULT,survey,List.of(host));
            check(!result.segments().isEmpty(),"legal raised walking band has a built route");
        }catch(RoadEnvelope.Conflict conflict){rejected=true;}
        check(rejected!=extra.equals("none"),"only the exact selected slow-band owner may share its motor reference plane: "+extra);
        System.out.println("PASS slow mouth source="+extra+" rejected="+rejected);
    }
    public static int run(){checks=0;for(var extra:List.of("none","foreign_owner","different_height","upper"))provenance(extra);return checks;}
    public static void main(String[] args){System.out.println("Fix16 slow mouth: "+run()+" checks");}
    private Fix16SlowMouthVerification(){}
}
