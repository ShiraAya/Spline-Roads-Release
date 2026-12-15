package com.sora.splineroads.graph;

import java.util.*;

/** Common physical-width map for toll pavement, planter borders, collision, and fixtures. */
final class TollLateral {
    private record Span(double left,double right) {}
    static List<RoadRibbon.Lateral> transition(CrossSection source,CrossSection target){
        var targets=new HashMap<String,Span>();double x=-target.width()/2;
        for(var band:target.bands()){
            targets.put(band.id(),new Span(x,x+band.width()));x+=band.width();
        }
        var knots=new TreeMap<Double,Double>();
        knots.put(-source.width()/2,-target.width()/2);
        knots.put(source.width()/2,target.width()/2);
        x=-source.width()/2;
        for(var band:source.bands()){
            var span=targets.get(band.id());
            if(band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS&&span!=null){
                knots.put(x,span.left());knots.put(x+band.width(),span.right());
            }
            x+=band.width();
        }
        return knots.entrySet().stream().map(e->new RoadRibbon.Lateral(e.getKey(),e.getValue())).toList();
    }
    static RoadRibbon.Widening at(List<RoadRibbon.Lateral> target,double fraction,double width,double extra){
        var lateral=target.stream().map(p->new RoadRibbon.Lateral(p.from(),p.from()+(p.to()-p.from())*fraction)).toList();
        return new RoadRibbon.Widening(-width/2,width/2,extra,0,1,lateral);
    }
    private TollLateral(){}
}
