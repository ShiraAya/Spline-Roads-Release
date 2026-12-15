package com.sora.splineroads.graph;

import java.util.*;

/** The saved render/collision faces must obey the same open junction and ramp
 * reservations as the editable graph. Count real overlap, not face metadata. */
public final class DiamondSurfaceVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static List<RoadJunctions.Hub> hubs(List<RoadGraph.Segment> roads){
        var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();var incident=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:roads)for(var node:List.of(road.start(),road.end())){
            nodes.put(node.id(),node);incident.computeIfAbsent(node.id(),id->new ArrayList<>()).add(road);
        }
        var result=new ArrayList<RoadJunctions.Hub>();
        for(var node:nodes.values())if(incident.get(node.id()).size()>=3){
            var hub=RoadJunctions.hub(node,incident.get(node.id()));if(hub!=null)result.add(hub);
        }
        return result;
    }
    private static double overlap(RoadForm.Face face,Point3 origin,List<RoadEnvelope.Deck> deck){
        var a=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
        if(Math.abs(a.area())<1e-9)return 0;
        double area=0;
        for(var b:deck){
            var polygon=RoadEnvelope.overlap(a,b);if(!RoadEnvelope.hasArea(polygon))continue;
            if(polygon.stream().anyMatch(p->Math.abs(a.yAt(p)-b.yAt(p))>.05))continue;
            for(int i=2;i<polygon.size();i++)area+=Math.abs(new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,0).area());
        }
        return area;
    }
    private static double fixtureOverlap(RoadFixtures.Part part,List<RoadEnvelope.Deck> deck){
        double area=0;
        for(var fixture:part.collision())for(var pavement:deck){
            if(RoadEnvelope.check(fixture,pavement)==null)continue;
            var polygon=RoadEnvelope.overlap(fixture,pavement);
            for(int i=2;i<polygon.size();i++)area+=Math.abs(new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,0).area());
        }
        return area;
    }
    private static void crossing(InterchangeLayout.Style style,double angle,boolean mirror){
        var options=InterchangeLayout.MainRoadOptions.defaults(style)
                .with("main_1",new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,false))
                .with("main_3",new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false));
        var plan=InterchangeLayout.place(style,new UUID(0,61210),new Point3(245,64,-307),angle,mirror,5,false,options);
        var hubs=hubs(plan.roads());check(hubs.size()==(style==InterchangeLayout.Style.SPUI?1:2),"missing editable surface junction");
        int formed=0;double retainedArea=0,plantedArea=0,retainedHedgeArea=0;
        var rampDecks=plan.roads().stream().filter(r->r.edge().laneConnector())
                .flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),0).stream()).toList();
        var ramps=new DeckClipIndex(rampDecks);var nearby=new ArrayList<RoadEnvelope.Deck>();
        for(var road:plan.roads())if(road.edge().form()!=null){
            var form=road.edge().surfaceForm();var restored=RoadForm.decode(form.encode());
            check(restored.equals(form),"saved junction/ramp geometry changed after serialization");
            var loaded=new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(restored));
            var fixtures=Streetscape.parts(loaded,loaded.ribbon(),List.of());
            for(var part:fixtures)if(part.surface()==RoadFixtures.Surface.LEAVES)
                for(var face:part.collision())retainedHedgeArea+=Math.abs(face.area());
            for(var hub:hubs)if(hub.cuts().containsKey(road.edge().id())){
                formed++;
                double deckOverlap=0,paintOverlap=0,streetOverlap=0;
                for(var face:restored.faces()){
                    if(face.layer()==RoadForm.Layer.DECK||face.layer()==RoadForm.Layer.WALK)deckOverlap+=overlap(face,road.start().position(),hub.deck());
                    if(face.layer()==RoadForm.Layer.PAINT)paintOverlap+=overlap(face,road.start().position(),hub.deck());
                }
                check(deckOverlap<1e-6,"saved carriageway overlaps the real junction fill by "+deckOverlap+" m2");
                check(paintOverlap<1e-6,"saved straight lane paint crosses the junction by "+paintOverlap+" m2");
                for(var part:fixtures)streetOverlap+=fixtureOverlap(part,hub.deck());
                check(streetOverlap<1e-6,"procedural hedge/curb/rail obstructs the junction by "+streetOverlap+" m2");
            }
            for(var face:restored.faces())if(face.layer()==RoadForm.Layer.DECK)
                retainedArea+=Math.abs(new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0).area());
            for(var face:restored.faces())if(face.layer()==RoadForm.Layer.SOIL&&face.solidDepth()>0&&face.material().equals(RoadForm.PLANTER_SOIL)){
                var origin=road.start().position();var green=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
                double area=Math.abs(green.area());plantedArea+=area;
                check(area>1e-10,"planted slot contains a degenerate face");
                check(overlap(face,origin,restored.decks(origin,0))<1e-7,"planting covers a retained traffic lane");
                for(var hub:hubs)check(overlap(face,origin,hub.deck())<1e-7,"planting crosses the surface junction");
                nearby.clear();ramps.collect(green.a(),green.b(),green.c(),green.c(),nearby);double protectedArea=0;
                for(var ramp:nearby){
                    var polygon=RoadEnvelope.overlap(green,ramp);if(!RoadEnvelope.hasArea(polygon))continue;
                    check(polygon.stream().allMatch(p->{double gap=ramp.yAt(p)-green.yAt(p);return gap>=.82499&&gap<=5.77501;}),
                            "planting fills a ramp landing or a full-height vehicle opening");
                    for(int i=2;i<polygon.size();i++)protectedArea+=Math.abs(new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,0).area());
                }
                check(Math.abs(protectedArea-area)<Math.max(1e-6,area*1e-6),"planting extends beyond the reserved shallow-ramp slot");
            }
        }
        check(formed>=2,"regression did not exercise the saved carriageway at a junction");
        check(retainedArea>1000,"junction trimming erased the lower through road");
        check(plantedArea>300,"the reserved ramp slots remain bare ground instead of low planting");
        check(retainedHedgeArea>100,"junction trimming erased the legitimate approach hedges");
    }
    private static void islandEnds(boolean leftTraffic){
        var style=InterchangeLayout.Style.DIAMOND;
        var options=InterchangeLayout.MainRoadOptions.defaults(style)
                .with("main_1",new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,false));
        var plan=InterchangeLayout.place(style,new UUID(0,15),new Point3(0,64,0),0,false,5,leftTraffic,options);
        var pavement=new ArrayList<RoadEnvelope.Deck>();var paint=new ArrayList<RoadEnvelope.Deck>();var beds=new ArrayList<RoadEnvelope.Deck>();
        for(var road:plan.roads()){
            var piece=road.edge().interchange();
            if(piece==null||piece.order()!=1)continue;
            var form=road.edge().surfaceForm();
            if(form==null){pavement.addAll(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),0));continue;}
            var origin=road.start().position();
            for(var f:form.faces()){
                var faces=switch(f.layer()){case DECK -> pavement;case PAINT -> paint;case SOIL -> beds;default -> null;};
                if(faces!=null)faces.add(new RoadEnvelope.Deck(origin.add(f.a()),origin.add(f.b()),origin.add(f.c()),0,0));
            }
        }
        for(int end:new int[]{-1,1})for(int side:new int[]{-1,1}){
            var vertices=beds.stream().flatMap(f->java.util.stream.Stream.of(f.a(),f.b(),f.c()))
                    .filter(p->p.x()*end>0&&p.z()*side>0).toList();
            double nose=vertices.stream().mapToDouble(p->p.x()*end).max().orElseThrow();
            double landing=vertices.stream().mapToDouble(p->p.x()*end).min().orElseThrow();
            var limits=vertices.stream().mapToDouble(Point3::z).summaryStatistics();
            double center=(limits.getMin()+limits.getMax())/2;
            for(double ahead:new double[]{.01,.05,.25,.5,.75}){
                var p=new Point3(end*(nose+ahead),0,center);
                check(pavement.stream().anyMatch(f->f.containsXZ(p)),"bare ground between pavement and island nose");
            }
            for(double d=landing+.1;d<nose;d+=.49)for(double z:new double[]{limits.getMin()-.025,limits.getMax()+.025}){
                var p=new Point3(end*d,0,z);
                check(paint.stream().anyMatch(f->f.containsXZ(p)),"gap in island curb marking");
            }
            // Inside the closing band, normal parallel lane dividers cannot count as advance paint.
            boolean incoming=(end*side<0)!=leftTraffic;
            var advance=paint.stream().filter(f->List.of(f.a(),f.b(),f.c()).stream()
                    .allMatch(p->p.x()*end>nose+.1&&p.x()*end<nose+32&&Math.abs(p.z()-center)<1.8)).toList();
            check(incoming?!advance.isEmpty():advance.isEmpty(),"advance channelization on wrong end of island");
        }
    }
    public static void main(String[] args){
        crossing(InterchangeLayout.Style.SPUI,0,false);
        crossing(InterchangeLayout.Style.SPUI,.37,true);
        crossing(InterchangeLayout.Style.DIAMOND,.19,false);
        islandEnds(false);islandEnds(true);
        System.out.println("Diamond surface verification passed: "+checks+" checks");
    }
    private DiamondSurfaceVerification(){}
}
