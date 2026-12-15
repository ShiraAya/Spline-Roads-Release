package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** One-ended collectors must contribute visible merge dashes after both roads are clipped. */
public final class HalfCloverSurfaceVerification {
    private static int checks;
    private static void check(boolean condition,String why){checks++;if(!condition)throw new AssertionError(why);}
    private static double triangle(Point3 a,Point3 b,Point3 c){
        return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))*.5;
    }
    private static double rawArea(List<RoadPaint.Strip> strips){
        double area=0;
        for(var s:strips){
            var a=s.a().at(s.left());var b=s.a().at(s.right());var c=s.b().at(s.right());var d=s.b().at(s.left());
            area+=triangle(a,b,c)+triangle(a,c,d);
        }
        return area;
    }
    private static double visibleArea(SpatialRoads index,RoadGraph.Segment road,List<RoadPaint.Strip> strips){
        var id=road.edge().id();
        var surface=new JunctionFaces(index.ribbon(id),road.edge().profile(),strips,
                index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
        return surface.quads().stream().filter(q->q.layer()==JunctionFaces.Layer.PAINT)
                .mapToDouble(q->triangle(q.a(),q.b(),q.c())+triangle(q.a(),q.c(),q.d())).sum();
    }
    private static double motorInside(CrossSection profile){
        double x=-profile.width()/2,left=Double.POSITIVE_INFINITY,right=Double.NEGATIVE_INFINITY;
        for(var band:profile.bands()){
            if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS){left=Math.min(left,x);right=Math.max(right,x+band.width());}
            x+=band.width();
        }
        return Math.min(-left,right)-.35;
    }
    private static void variant(InterchangeLayout.Style style,boolean mirror,boolean left){
        String label=style+" mirror="+mirror+" left="+left;
        var options=new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false);
        var roads=InterchangeLayout.place(style,new UUID(0,931),new Point3(119,64,-73),.37,mirror,3,left,options).roads();
        try(var index=new SpatialRoads()){
            roads.forEach(index::install);index.epoch();
            var collectors=new LinkedHashMap<UUID,List<RoadGraph.Segment>>();int throughSections=0;
            for(var road:roads){
                String name=road.edge().interchange().name();
                if(name.startsWith("连续集散道 "))collectors.computeIfAbsent(road.edge().alignment(),k->new ArrayList<>()).add(road);
                if(road.edge().profile().roadClass().connector())continue;
                var path=index.ribbon(road.edge().id());double inside=motorInside(road.edge().profile());
                var strips=RoadPaint.strips(road,road.ribbon(),path).stream()
                        .filter(p->Math.abs((p.left()+p.right())*.5)<inside).toList();
                double source=rawArea(strips),visible=visibleArea(index,road,strips);
                check(source>0,"no mainline through paint inspected: "+label);
                check(visible>=source-.0001,"mainline interior divider erased: "+label+" "+name+" "+road.start().position()+" "+visible+" / "+source);
                throughSections++;
            }
            check(throughSections>20,"mainline work cuts were not covered: "+label);
            int singleEnded=0;
            for(var pieces:collectors.values()){
                double smallest=Double.POSITIVE_INFINITY,largest=0,length=0;
                for(var road:pieces){
                    var path=index.ribbon(road.edge().id());length+=path.length();
                    for(var at:path.stations()){
                        double width=at.widthScale()*road.edge().profile().width();smallest=Math.min(smallest,width);largest=Math.max(largest,width);
                    }
                }
                // The paired collector has constant width; the one-ended lanes taper toward the mainline.
                if(largest-smallest<.05)continue;
                singleEnded++;double source=0,visible=0,paintedLength=0;
                for(var road:pieces){
                    var path=index.ribbon(road.edge().id());var profile=road.edge().profile();
                    double inner=(left?1:-1)*(profile.width()/2-.2);
                    var strips=RoadPaint.strips(road,road.ribbon(),path).stream()
                            .filter(p->Math.abs((p.left()+p.right())*.5-inner)<.01).toList();
                    source+=rawArea(strips);visible+=visibleArea(index,road,strips);
                    for(var strip:strips)paintedLength+=strip.b().length()-strip.a().length();
                }
                check(source>1,"one-ended collector has no inner paint: "+label);
                check(visible>source*.6,"both mainline and one-ended collector lost their shared separator: "+label+" "+visible+" / "+source);
                check(paintedLength>length*.25&&paintedLength<length*.75,"collector merge separator is not dashed: "+label);
            }
            check(singleEnded==2,"both one-ended collectors were not inspected: "+label+" count="+singleEnded);
        }
    }
    public static int run(){
        checks=0;
        for(var style:List.of(InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})variant(style,mirror,left);
        return checks;
    }
    public static void main(String[] args){System.out.println("half-clover surface checks="+run());}
    private HalfCloverSurfaceVerification(){}
}
