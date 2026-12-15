package com.sora.splineroads.graph;

import java.util.*;

/** Partition a surveyed surface on its original station scale and retain its world coordinates. */
final class RoadFormSplit {
    private record Vertex(Point3 point,double meter){}

    static RoadForm within(RoadGraph.Segment source,RoadRibbon derivedPath,double from,double to,Point3 childOrigin){
        var form=source.edge().form();
        // A derived width is reapplied after splitting; never bake it back into
        // the authored portal rows or the next edit would apply it twice.
        var base=FreeRampHostShape.baseProfile(source.edge().profile());
        var path=form.ribbon(source.start().position(),base.width());
        var offset=source.start().position().sub(childOrigin);
        var rows=new ArrayList<RoadForm.Row>();
        for(var st:path.trim(from,to).stations()){
            var w=st.widening();
            rows.add(new RoadForm.Row(st.center().sub(childOrigin),st.rightX(),st.rightZ(),
                st.widthScale()*base.width(),w,w==null?0:w.shift()));
        }
        var gaps=new ArrayList<RoadForm.MedianGap>();
        for(var gap:form.medianGaps()){
            if(gap.from()<to&&gap.to()>from)
                gaps.add(new RoadForm.MedianGap(gap.from()-from,gap.to()-from,gap.low(),gap.high()));
        }
        var faces=new ArrayList<RoadForm.Face>();
        var stations=new HashMap<Point3,Double>();
        for(var face:form.faces()){
            var polygon=new ArrayList<Vertex>(3);
            for(var p:List.of(face.a(),face.b(),face.c())){
                double at=stations.computeIfAbsent(p,k->Gantries.project(path,k.add(source.start().position())));
                polygon.add(new Vertex(p,at));
            }
            // A vertical end face exactly on the cut belongs to the downstream section.
            if(to<path.length()&&polygon.stream().allMatch(v->v.meter()>=to))continue;
            if(from>0)polygon=clip(polygon,from,true);
            if(to<path.length())polygon=clip(polygon,to,false);
            for(int i=2;i<polygon.size();i++){
                var a=polygon.get(0).point();var b=polygon.get(i-1).point();var c=polygon.get(i).point();
                if(!a.equals(b)&&!b.equals(c)&&!a.equals(c))
                    faces.add(new RoadForm.Face(a.add(offset),b.add(offset),c.add(offset),face.color(),face.layer(),face.solidDepth(),face.material()));
            }
        }
        return new RoadForm(form.group(),form.kind(),rows,RoadPaint.completeFaces(form.faces(),faces),form.islandAnchor()==null?null:form.islandAnchor().add(offset),gaps,form.priorRules());
    }

    private static ArrayList<Vertex> clip(List<Vertex> input,double cut,boolean after){
        var output=new ArrayList<Vertex>();
        if(input.isEmpty())return output;
        var prev=input.get(input.size()-1);
        for(var cur:input){
            if((prev.meter()<cut&&cur.meter()>cut)||(prev.meter()>cut&&cur.meter()<cut)){
                double fraction=(cut-prev.meter())/(cur.meter()-prev.meter());
                output.add(new Vertex(prev.point().mix(cur.point(),fraction),cut));
            }
            if(after?cur.meter()>=cut:cur.meter()<=cut)output.add(cur);
            prev=cur;
        }
        return output;
    }
    private RoadFormSplit(){}
}
