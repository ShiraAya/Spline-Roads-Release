package com.sora.splineroads.graph;

import java.util.*;

/** Traffic edits keep the surveyed alignment, lane IDs and all physical band positions. */
public final class TrafficDirections {
    public static CrossSection.Flow oneWay(RoadGraph.Segment road){
        if(!road.edge().rail().sources().isEmpty())return CrossSection.Flow.NONE;
        var nominal=road.edge().profile().oneWayFlow();
        if(nominal!=CrossSection.Flow.NONE)return nominal;
        var flow=CrossSection.Flow.NONE;var path=road.ribbon();
        for(var row:path.stations()){
            var at=LaneTapers.oneWayFlow(road.edge().profile(),row);
            if(at==CrossSection.Flow.NONE||flow!=CrossSection.Flow.NONE&&flow!=at)return CrossSection.Flow.NONE;
            flow=at;
        }
        return flow;
    }
    public static CrossSection.Flow reversed(CrossSection.Flow flow){
        return switch(flow){case FORWARD->CrossSection.Flow.REVERSE;case REVERSE->CrossSection.Flow.FORWARD;case NONE,BOTH->flow;};
    }
    public static CrossSection reverse(CrossSection profile){
        var bands=profile.bands().stream().map(b->new CrossSection.Band(b.id(),b.kind(),reversed(b.direction()),
                b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile())).toList();
        return new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),
                profile.roadClass(),profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    public static RoadGraph.Segment reverse(RoadGraph.Segment road){
        if(oneWay(road)==CrossSection.Flow.NONE)throw new IllegalArgumentException("请选择单向道路；双向段或方向过渡段不能整体反向");
        var edge=road.edge().withProfile(reverse(road.edge().profile()));
        if(edge.form()!=null&&edge.form().faces().stream().anyMatch(RoadPaint::directionArrow))
            edge=edge.withForm(reverseFormArrows(new RoadGraph.Segment(road.start(),road.end(),edge)));
        return new RoadGraph.Segment(road.start(),road.end(),edge);
    }
    /** Rebuild only tagged arrows. Portal cutouts, guidance stripes and all solid
     * faces remain the original saved objects, including their material/depth. */
    private static RoadForm reverseFormArrows(RoadGraph.Segment road){
        var form=road.edge().form();var origin=road.start().position();
        // The raw access form predates auxiliary free-ramp bands. Its arrows
        // belong to that original section; the derived surface maps them later.
        var profile=FreeRampHostShape.baseProfile(road.edge().profile());
        var path=form.ribbon(origin,profile.width());
        var source=new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(profile).withForm(null));
        var faces=new ArrayList<RoadForm.Face>();var deck=new ArrayList<RoadEnvelope.Deck>();var markings=new ArrayList<RoadEnvelope.Deck>();
        for(var face:form.faces()){
            if(RoadPaint.directionArrow(face))continue;
            faces.add(face);
            if(face.layer()==RoadForm.Layer.DECK)deck.add(triangle(face));
            else if(face.layer()==RoadForm.Layer.PAINT)markings.add(triangle(face));
        }
        var pavement=new DeckClipIndex(deck);var protectedPaint=new DeckClipIndex(markings);
        var expected=new HashMap<String,Double>();
        for(var stripe:RoadPaint.directionArrows(source,path,List.of())){
            expected.merge(RoadPaint.material(stripe),RoadPaint.area(stripe),Double::sum);
            var lift=new Point3(0,stripe.lift()-RoadPaint.SURFACE_LIFT,0);
            var a=stripe.a().at(stripe.left()).add(lift).sub(origin);var b=stripe.a().at(stripe.right()).add(lift).sub(origin);
            var c=stripe.b().at(stripe.right()).add(lift).sub(origin);var d=stripe.b().at(stripe.left()).add(lift).sub(origin);
            for(var arrow:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0))){
                if(Math.abs(arrow.area())<1e-12)continue;
                var candidates=new ArrayList<RoadEnvelope.Deck>();pavement.collect(arrow.a(),arrow.b(),arrow.c(),arrow.c(),candidates);
                for(var surface:candidates){
                    var overlap=RoadEnvelope.overlap(arrow,surface);
                    for(int i=2;i<overlap.size();i++){
                        var piece=new RoadEnvelope.Deck(overlap.get(0),overlap.get(i-1),overlap.get(i),0,0);
                        if(Math.abs(piece.area())<1e-12)continue;
                        // Paint follows the saved deck height, including banked
                        // access rows. A hole has no deck and receives no ink.
                        piece=new RoadEnvelope.Deck(on(surface,piece.a()),on(surface,piece.b()),on(surface,piece.c()),0,0);
                        for(var keep:protectedPaint.clip(piece,List.of(),List.of()))if(Math.abs(keep.area())>1e-12)
                            faces.add(new RoadForm.Face(keep.a(),keep.b(),keep.c(),stripe.color(),RoadForm.Layer.PAINT,0,RoadPaint.material(stripe)));
                    }
                }
            }
        }
        var actual=new HashMap<String,Double>();
        for(var face:faces)if(RoadPaint.directionArrow(face))actual.merge(face.material(),RoadPaint.area(face.a(),face.b(),face.c()),Double::sum);
        var incomplete=new HashSet<String>();
        expected.forEach((key,value)->{if(actual.getOrDefault(key,0d)<value-Math.max(1e-8,value*1e-6))incomplete.add(key);});
        faces.removeIf(face->incomplete.contains(face.material()));
        return new RoadForm(form.group(),form.kind(),form.rows(),faces,form.islandAnchor(),form.medianGaps(),form.priorRules());
    }
    private static RoadEnvelope.Deck triangle(RoadForm.Face face){return new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0);}
    private static Point3 on(RoadEnvelope.Deck surface,Point3 p){return new Point3(p.x(),surface.yAt(p),p.z());}
    private TrafficDirections(){}
}
