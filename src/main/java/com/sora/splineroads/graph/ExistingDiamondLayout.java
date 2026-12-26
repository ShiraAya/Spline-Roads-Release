package com.sora.splineroads.graph;

import java.util.*;

/** A diamond retrofit follows two surveyed, vertically stacked road alignments. */
public final class ExistingDiamondLayout {
    public record Result(List<RoadGraph.Segment> roads,UUID upper,UUID lower,Point3 center,
                         int junctionCount,boolean createdJunction,List<RoadGraph.Node> ports){}
    private record Crossing(RoadGraph.Node node,double meter){}

    public static Result place(List<RoadGraph.Segment> source,Collection<RoadGraph.Segment> context,
                               RoadGraph.Segment first,RoadGraph.Segment second,UUID owner,double range){
        if(!Double.isFinite(range)||range<128||range>4096)
            throw new IllegalArgumentException("菱形立交范围应为 128 至 4096 米");
        if(first.edge().alignment().equals(second.edge().alignment()))
            throw new IllegalArgumentException("请选择上下两条不同的主路");
        var firstPath=DiamondLayout.alignment(source,first.edge().alignment());
        var secondPath=DiamondLayout.alignment(source,second.edge().alignment());
        var probe=first.ribbon().station(first.ribbon().length()/2).center();
        double one=Gantries.project(firstPath.path(),probe),two=Gantries.project(secondPath.path(),probe);
        var oneAt=firstPath.path().station(one);var twoAt=secondPath.path().station(two);
        if(horizontal(oneAt.center(),twoAt.center())>Math.max(4,Math.min(first.edge().profile().width(),second.edge().profile().width())/4)
                ||Math.abs(RampMouths.dot(RampMouths.tangent(oneAt),RampMouths.tangent(twoAt)))<.94)
            throw new IllegalArgumentException("菱形需要上下平行的两条主路，请选择上层高架及其下方道路");
        boolean firstUpper=oneAt.center().y()>twoAt.center().y();
        UUID upperId=(firstUpper?first:second).edge().alignment(),lowerId=(firstUpper?second:first).edge().alignment();
        var upper=firstUpper?firstPath:secondPath;var lower=firstUpper?secondPath:firstPath;
        double middle=firstUpper?two:one;var center=lower.path().station(middle).center();
        if(!ForceBuild.enabled()&&Math.abs(oneAt.center().y()-twoAt.center().y())<6)
            throw new IllegalArgumentException("上下主路高差不足 6 米，无法保留下层道路净空");
        // Check both directions before splitting anything; the landing depends on the actual outside bands.
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            DiamondLayout.landingLane(lower.profileAt(middle),flow);DiamondLayout.lane(upper.profileAt(Gantries.project(upper.path(),center)),flow,0);
        }
        var roads=new ArrayList<>(source);var crossings=crossings(lower,context,middle-range/2,middle+range/2);
        boolean created=crossings.isEmpty();UUID group=UUID.randomUUID();
        if(created){
            // Reuse a nearby construction seam so the new four-arm junction has usable approach lengths.
            double nearest=middle,best=20;
            for(var road:lower.pieces())for(var node:List.of(road.start(),road.end())){
                double d=Gantries.project(lower.path(),node.position()),distance=Math.abs(d-middle);
                if(distance<best&&d>48&&d<lower.path().length()-48){nearest=d;best=distance;}
            }
            middle=nearest;center=lower.path().station(middle).center();
            var junction=addCrossing(roads,lowerId,middle,owner,group);
            lower=DiamondLayout.alignment(roads,lowerId);crossings=List.of(new Crossing(junction,middle));
        }
        double reserve=Math.max(48,lower.profileAt(middle).width()+12);
        double firstLanding=crossings.get(0).meter()-reserve,lastLanding=crossings.get(crossings.size()-1).meter()+reserve;
        // Existing junctions and their user-authored turn/signal/furniture rules remain the same nodes.
        var connected=DiamondLayout.connect(roads,upperId,lowerId,owner,group,InterchangeLayout.Style.SPUI,firstLanding,lastLanding,200);
        boolean slow=source.stream().anyMatch(r->TrafficSignals.slowPath(r.edge().profile()));
        if(created||slow)connected=replanCrossingSupports(connected,upperId,lowerId,group,created?crossings.get(0).node():null,slow);
        var ports=List.of(upper.pieces().get(0).start(),upper.pieces().get(upper.pieces().size()-1).end(),
                lower.pieces().get(0).start(),lower.pieces().get(lower.pieces().size()-1).end());
        connected=InterchangeSigns.decorate(new InterchangeLayout.Plan(connected,ports)).roads();
        return new Result(connected,upperId,lowerId,center,crossings.size(),created,ports);
    }
    /** An existing pier can be inside the shifted lower carriageway or
     * its new cross street. Resurvey only the affected bearing sections. */
    private static List<RoadGraph.Segment> replanCrossingSupports(List<RoadGraph.Segment> roads,UUID upper,UUID lower,
            UUID group,RoadGraph.Node junction,boolean slow){
        var decks=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads){
            var edge=road.edge();var piece=edge.interchange();
            if(slow&&edge.alignment().equals(lower)&&edge.surfaceForm()!=null)
                decks.addAll(edge.surfaceForm().decks(road.start().position(),edge.clearance(),road.ribbon(),edge.profile()));
            else if(piece!=null&&piece.group().equals(group)&&piece.name().equals("主路 3"))
                decks.addAll(RoadEnvelope.decks(road.ribbon(),edge.profile(),edge.clearance()));
        }
        if(junction!=null){
            var incident=roads.stream().filter(s->s.start().id().equals(junction.id())||s.end().id().equals(junction.id())).toList();
            var hub=RoadJunctions.hub(junction,incident);if(hub!=null)decks.addAll(hub.deck());
        }
        var result=new ArrayList<RoadGraph.Segment>();
        for(var road:roads){
            if(!road.edge().alignment().equals(upper)||!supportConflict(road,decks)){result.add(road);continue;}
            // A hand-authored long edge must not discard distant, unaffected columns.
            for(var part:RoadJunctions.workSections(road,64)){
                if(!supportConflict(part,decks)){result.add(part);continue;}
                var old=part.edge().supports();
                var pending=new BridgePiers.Layout(false,List.of(),old.spans(),old.offset(),old.runLength());
                result.add(new RoadGraph.Segment(part.start(),part.end(),part.edge().withSupports(pending)));
            }
        }
        return List.copyOf(result);
    }
    private static boolean supportConflict(RoadGraph.Segment road,List<RoadEnvelope.Deck> decks){
        return road.edge().supports().resolved()&&road.edge().supports().piers().stream().flatMap(p->p.parts().stream())
                .flatMap(p->p.collision().stream()).anyMatch(pier->decks.stream().anyMatch(deck->RoadEnvelope.check(pier,deck)!=null));
    }
    private static List<Crossing> crossings(RampMouths.Alignment lower,Collection<RoadGraph.Segment> context,double from,double to){
        var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
        for(var road:lower.pieces()){nodes.put(road.start().id(),road.start());nodes.put(road.end().id(),road.end());}
        var result=new ArrayList<Crossing>();
        for(var node:nodes.values()){
            double meter=Gantries.project(lower.path(),node.position());if(meter<from||meter>to)continue;
            var incident=context.stream().filter(s->s.start().id().equals(node.id())||s.end().id().equals(node.id())).toList();
            if(incident.size()<3)continue;
            var frame=lower.path().station(meter);var forward=RampMouths.tangent(frame);
            boolean cross=incident.stream().filter(s->!s.edge().alignment().equals(lower.pieces().get(0).edge().alignment()))
                    .anyMatch(s->{var path=s.ribbon();var at=path.station(s.start().id().equals(node.id())?0:path.length());
                        return Math.abs(at.center().y()-frame.center().y())<.5&&Math.abs(RampMouths.dot(RampMouths.tangent(at),forward))<.94;});
            if(cross)result.add(new Crossing(node,meter));
        }
        result.sort(Comparator.comparingDouble(Crossing::meter));return List.copyOf(result);
    }
    private static RoadGraph.Node addCrossing(List<RoadGraph.Segment> roads,UUID alignment,double meter,UUID owner,UUID group){
        var full=DiamondLayout.alignment(roads,alignment);var host=full.owner(meter);double local=full.localMeter(meter);
        RoadGraph.Node node;
        if(local<.01)node=host.start();else if(local>host.ribbon().length()-.01)node=host.end();else{
            var parts=RoadJunctions.splitAtMeters(host,local);roads.remove(host);roads.addAll(parts);node=parts.get(0).end();
        }
        node=new RoadGraph.Node(node.id(),node.position(),node.rules(),node.socket(),node.signals(),false,node.oneSide(),node.mainPort(),node.furniture());
        for(int i=0;i<roads.size();i++){
            var road=roads.get(i);var a=road.start().id().equals(node.id())?node:road.start();var b=road.end().id().equals(node.id())?node:road.end();
            if(a!=road.start()||b!=road.end())roads.set(i,new RoadGraph.Segment(a,b,road.edge()));
        }
        // Use an ordinary two-way cross road, with the same traffic handedness as the lower corridor.
        var profile=new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,true).profile(false);
        var lanes=LaneTapers.lanes(full.profileAt(meter));
        if(lanes.get(0).flow()==CrossSection.Flow.FORWARD)profile=StandardSections.mirror(profile);
        var frame=full.path().station(meter);var right=new Point3(frame.rightX(),0,frame.rightZ());
        double reach=Math.max(96,full.profileAt(meter).width()*2.2);UUID crossId=UUID.randomUUID();
        for(int side:new int[]{-1,1}){
            var outer=new RoadGraph.Node(UUID.randomUUID(),node.position().add(right.mul(side*reach)));
            var a=side<0?outer:node;var b=side<0?node:outer;var curve=RoadCurve.line(a.position(),b.position());
            var knots=List.of(new InterchangeLayout.Knot(a.position(),profile.width()),new InterchangeLayout.Knot(b.position(),profile.width()));
            var piece=new InterchangeLayout.Piece(group,InterchangeLayout.Style.SPUI,2,"主路 3",knots,List.of(),side<0?1:2);
            var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND)
                    .withAlignment(crossId).withInterchange(piece).withPaintPhase(side<0?0:reach);
            roads.add(new RoadGraph.Segment(a,b,edge));
        }
        return node;
    }
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private ExistingDiamondLayout(){}
}
