package com.sora.splineroads.graph;

import java.util.*;

/** Regression checks for open retaining walls, kept independent of the Minecraft runtime. */
public final class CutWallVerification {
    private static int checks;
    private static void require(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
        checks++;
    }
    private static RoadGraph.Segment road(Point3 from,Point3 to){
        var a=new RoadGraph.Node(UUID.randomUUID(),from);var b=new RoadGraph.Node(UUID.randomUUID(),to);
        var curve=RoadCurve.line(from,to);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),
                curve.out(),curve.in(),CrossSection.TWO_LANE,6,RoadGraph.Structure.AUTO));
    }
    public static int run(){
        checks=0;
        var road=road(new Point3(0,60,0),new Point3(48,60,0));
        var depths=new double[48];Arrays.fill(depths,2);depths[24]=64;
        var heights=RoadCut.openWallHeights(road.ribbon(),depths,0);
        require(Arrays.stream(heights).allMatch(v->v<=8&&v>=2.5),"open walls keep their local soil cover below the eight-metre limit");
        require(heights[24]==8&&heights[23]==7&&heights[22]==6,"a high mountain produces a gradual crest instead of a nine-metre-high plateau");
        require(heights[12]==2.5,"a distant mountain must not raise the low road edge");
        for(int i=1;i<heights.length;i++)require(Math.abs(heights[i]-heights[i-1])<=1+1e-8,"the crest rises at most one metre per survey metre");

        var descending=road(new Point3(0,60,0),new Point3(20,56,0));
        var slope=descending.ribbon();var bank=new double[20];
        for(int i=0;i<bank.length;i++)bank[i]=62-slope.station(i+.5).center().y();
        var crest=RoadCut.openWallHeights(slope,bank,0);
        for(int i=0;i<bank.length;i++)require(Math.abs(slope.station(i+.5).center().y()+crest[i]-62.5)<1e-8,
                "a descending approach retains a level terrain crest");

        var saved=new RoadCut.Layout(true,List.of(new RoadCut.Span(0,12,65,64,3,false),new RoadCut.Span(12,24,12,12,12,true)));
        var edge=road.edge().withExcavation(saved);
        var oldParts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(oldParts,road.ribbon(),edge.withExcavation(new RoadCut.Layout(true,List.of(saved.spans().get(0)))));
        require(oldParts.stream().flatMap(p->p.top().stream()).anyMatch(p->p.y()==124),
                "legacy walls keep the height of their persisted collision until an explicit structure rebuild");
        var refreshed=edge.withExcavation(new RoadCut.Layout(true,List.of(new RoadCut.Span(0,12,65,8,3,false),saved.spans().get(1))));
        require(refreshed.excavation().spans().get(0).clearance()==65,"lowering the wall must not shorten the excavation clearance");
        require(refreshed.excavation().spans().get(1).equals(saved.spans().get(1)),"a genuine covered tunnel retains its full structural height");
        var parts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(parts,road.ribbon(),refreshed.withExcavation(new RoadCut.Layout(true,List.of(refreshed.excavation().spans().get(0)))));
        require(parts.size()==2&&parts.stream().flatMap(p->p.top().stream()).allMatch(p->p.y()<=68+1e-8),
                "rebuilt open walls stop at the eight-metre crest");
        require(parts.stream().flatMap(p->p.collision().stream()).allMatch(d->Math.max(d.a().y(),Math.max(d.b().y(),d.c().y()))<=68+1e-8),
                "collision must not retain an invisible tall legacy wall");
        var cavities=RoadCut.interiors(road.ribbon(),refreshed);
        require(cavities.stream().anyMatch(c->c.ceiling().a().y()==125),"a high open excavation still clears the full mountain inside the corridor");

        var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_LINK,List.of(
                new RoadForm.Row(new Point3(0,0,0),0,1,road.edge().profile().width()),
                new RoadForm.Row(new Point3(48,0,0),0,1,road.edge().profile().width())),List.of());
        var accessParts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(accessParts,road.ribbon(),road.edge().withForm(form).withExcavation(
                new RoadCut.Layout(true,List.of(new RoadCut.Span(0,12,12,12,0,false)))));
        require(accessParts.stream().flatMap(p->p.top().stream()).allMatch(p->p.y()==72),
                "an access link retains the support measured below its host road slab");
        return checks;
    }
    public static void main(String[] args){System.out.println("Cut wall checks: "+run());}
    private CutWallVerification(){}
}
