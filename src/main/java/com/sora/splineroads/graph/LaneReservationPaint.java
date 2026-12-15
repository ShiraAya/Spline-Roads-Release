package com.sora.splineroads.graph;

import java.util.*;

/** A reserved lane remains paved; its closed part owns one continuous border and parallel white hatching. */
final class LaneReservationPaint {
    record Region(List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> masks){}
    /** A native retained-lane exit reserves a carriageway group, not one
     * unrelated triangle per lane. Its outside boundary is the existing painted
     * road edge; RampGore cuts the real branch out and closes the resulting ring. */
    static Region nativeRegion(RoadGraph.Segment road,List<LaneTapers.Span> spans,int side){
        if(spans.isEmpty())return new Region(List.of(),List.of());
        var path=road.ribbon();var slots=LaneTapers.lanes(road.edge().profile());
        double inner=side>0?Double.POSITIVE_INFINITY:Double.NEGATIVE_INFINITY;
        for(var span:spans){
            var lane=slots.stream().filter(l->l.id().equals(span.lane())).findFirst().orElseThrow();
            double boundary=lane.center()-side*lane.width()/2;inner=side>0?Math.min(inner,boundary):Math.max(inner,boundary);
        }
        double outer=RampMouths.motorPaintEdge(road.edge().profile(),side);var primary=spans.get(0);
        double from=Math.max(0,Math.min(primary.from(),primary.to())),to=Math.min(path.length(),Math.max(primary.from(),primary.to()));
        var faces=new ArrayList<RoadEnvelope.Deck>();var masks=new ArrayList<RoadEnvelope.Deck>();
        for(double a=from;a<to-1e-8;){
            double b=Math.min(to,a+.5),ia=outer+(inner-outer)*primary.shift(a),ib=outer+(inner-outer)*primary.shift(b);
            if(Math.max(Math.abs(outer-ia),Math.abs(outer-ib))>1e-8){
                quad(faces,path.station(a).at(ia),path.station(a).at(outer),path.station(b).at(outer),path.station(b).at(ib));
                quad(masks,path.station(a).at(ia-side*.12),path.station(a).at(outer+side*.12),
                        path.station(b).at(outer+side*.12),path.station(b).at(ib-side*.12));
            }
            // Erase the former per-lane reservation, including its border. A
            // reopening group has a different inner taper from those old cells.
            for(var span:spans){
                var lane=slots.stream().filter(l->l.id().equals(span.lane())).findFirst().orElseThrow();
                double edge=lane.center()+side*lane.width()/2;
                double left=edge-side*lane.width()*span.shift(a),right=edge-side*lane.width()*span.shift(b);
                quad(masks,path.station(a).at(left-side*.12),path.station(a).at(edge+side*.12),
                        path.station(b).at(edge+side*.12),path.station(b).at(right-side*.12));
            }
            a=b;
        }
        return new Region(List.copyOf(faces),List.copyOf(masks));
    }
    private static void quad(List<RoadEnvelope.Deck> out,Point3 a,Point3 b,Point3 c,Point3 d){addFace(out,a,b,c);addFace(out,a,c,d);}
    private record Key(long x,long z) implements Comparable<Key>{
        Key(Point3 p){this(Math.round(p.x()*1e8),Math.round(p.z()*1e8));}
        public int compareTo(Key other){int v=Long.compare(x,other.x);return v!=0?v:Long.compare(z,other.z);}
    }
    private record EdgeKey(Key from,Key to){}
    /** Recover only the outside edges of the final triangulated region. This
     * includes newly exposed edges cut by the branch, so no hatch ends float. */
    static List<LaneJunctions.Line> outline(List<RoadEnvelope.Deck> region){
        var edges=new LinkedHashMap<EdgeKey,LaneJunctions.Line>();
        for(var face:PavementSeams.stitch(region)){
            var vertices=List.of(face.a(),face.b(),face.c());
            for(int i=0;i<3;i++){
                var a=vertices.get(i);var b=vertices.get((i+1)%3);var ka=new Key(a);var kb=new Key(b);if(ka.equals(kb))continue;
                var key=ka.compareTo(kb)<0?new EdgeKey(ka,kb):new EdgeKey(kb,ka);
                if(edges.remove(key)==null)edges.put(key,new LaneJunctions.Line(a,b));
            }
        }
        return List.copyOf(edges.values());
    }
    private record V(double meter,double lateral) { V mix(V other,double t){return new V(meter+(other.meter-meter)*t,lateral+(other.lateral-lateral)*t);} }
    private record Patch(double from,double to,List<RoadEnvelope.Deck> faces,List<V> local,double height,int side) {}
    static List<RoadPaint.Strip> apply(RoadGraph.Segment road,RoadRibbon path,List<RoadPaint.Strip> source) {
        if(road.edge().tapers().stream().noneMatch(s->s.temporary()&&s.painted()))return source;
        var patches=new ArrayList<Patch>();var borders=new ArrayList<RoadPaint.Strip>();var lanes=LaneTapers.lanes(road.edge().profile());
        for(var span:road.edge().tapers()){
            if(!span.temporary()||!span.painted())continue;
            var lane=lanes.stream().filter(l->l.id().equals(span.lane())).findFirst().orElseThrow();
            var receiver=LaneTapers.receiver(road.edge().profile(),span);
            int side=lane.center()>receiver.center()?1:-1;double outer=lane.center()+side*lane.width()/2;
            double from=Math.max(path.stations().get(0).length(),Math.min(span.from(),span.to())),to=Math.min(path.length(),Math.max(span.from(),span.to()));
            for(double a=from;a<to-1e-8;){
                double b=Math.min(to,a+.5),ia=outer-side*lane.width()*span.shift(a),ib=outer-side*lane.width()*span.shift(b);
                if(Math.max(Math.abs(outer-ia),Math.abs(outer-ib))>.015){
                    var local=List.of(new V(a,ia),new V(a,outer),new V(b,outer),new V(b,ib));
                    var p=at(path,local.get(0),0);var q=at(path,local.get(1),0);var r=at(path,local.get(2),0);var s=at(path,local.get(3),0);
                    var faces=new ArrayList<RoadEnvelope.Deck>();addFace(faces,p,q,r);addFace(faces,p,r,s);
                    patches.add(new Patch(a,b,faces,local,lane.height(),side));
                    {
                        border(borders,path,a,b,ia,ib,lane.height(),side,outer);
                        border(borders,path,a,b,outer-side*.075,outer-side*.075,lane.height(),side,outer);
                    }
                }
                a=b;
            }
        }
        if(patches.isEmpty())return source;
        var out=new ArrayList<RoadPaint.Strip>();
        for(var stripe:source){
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(var patch:patches)if(stripe.b().length()>patch.from()&&stripe.a().length()<patch.to())masks.addAll(patch.faces());
            if(masks.isEmpty()){out.add(stripe);continue;}
            var p=stripe.a().at(stripe.left());var q=stripe.a().at(stripe.right());var r=stripe.b().at(stripe.right());var s=stripe.b().at(stripe.left());
            for(var face:List.of(new RoadEnvelope.Deck(p,q,r,0,0),new RoadEnvelope.Deck(p,r,s,0,0)))
                for(var part:LaneJunctions.clip(face,masks))triangle(out,part.a(),part.b(),part.c(),stripe.a().length(),stripe.b().length(),stripe.lift(),stripe.color(),stripe.directionArrow(),stripe.centralDivider(),stripe.symbol());
        }
        out.addAll(borders);
        double phase=road.edge().paintPhase(),pitch=2.8,width=.22;
        for(var patch:patches){
            double min=patch.local().stream().mapToDouble(v->coordinate(v,patch.side())+phase).min().orElseThrow();
            double max=patch.local().stream().mapToDouble(v->coordinate(v,patch.side())+phase).max().orElseThrow();
            for(double k=Math.floor(min/pitch)*pitch;k<=max;k+=pitch){
                var polygon=clip(clip(patch.local(),patch.side(),k-phase,true),patch.side(),k+width-phase,false);
                for(int i=2;i<polygon.size();i++)triangle(out,at(path,polygon.get(0),patch.height()),at(path,polygon.get(i-1),patch.height()),at(path,polygon.get(i),patch.height()),patch.from(),patch.to(),RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR);
            }
        }
        return List.copyOf(out);
    }
    private static double coordinate(V v,int side){return v.meter()+side*v.lateral();}
    private static List<V> clip(List<V> input,int side,double cut,boolean above){
        if(input.isEmpty())return input;var out=new ArrayList<V>();var a=input.get(input.size()-1);double va=(coordinate(a,side)-cut)*(above?1:-1);
        for(var b:input){double vb=(coordinate(b,side)-cut)*(above?1:-1);if((va>=0)!=(vb>=0))out.add(a.mix(b,va/(va-vb)));if(vb>=0)out.add(b);a=b;va=vb;}
        return out;
    }
    private static Point3 at(RoadRibbon path,V v,double height){return path.station(v.meter()).at(v.lateral()).add(new Point3(0,height,0));}
    private static void addFace(List<RoadEnvelope.Deck> out,Point3 a,Point3 b,Point3 c){var face=new RoadEnvelope.Deck(a,b,c,0,0);if(Math.abs(face.area())>1e-10)out.add(face);}
    private static double inside(double value,int side,double outer){return side>0?Math.min(value,outer):Math.max(value,outer);}
    private static void border(List<RoadPaint.Strip> out,RoadRibbon path,double a,double b,double left,double right,double height,int side,double outer){
        var p=path.station(a).at(inside(left-.075,side,outer));var q=path.station(a).at(inside(left+.075,side,outer));
        var r=path.station(b).at(inside(right+.075,side,outer));var s=path.station(b).at(inside(right-.075,side,outer));
        triangle(out,p,q,r,a,b,height+RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR);triangle(out,p,r,s,a,b,height+RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR);
    }
    private static void triangle(List<RoadPaint.Strip> out,Point3 a,Point3 b,Point3 c,double from,double to,double lift,int color){
        triangle(out,a,b,c,from,to,lift,color,false,false,"");
    }
    private static void triangle(List<RoadPaint.Strip> out,Point3 a,Point3 b,Point3 c,double from,double to,double lift,int color,boolean directionArrow,boolean centralDivider,String symbol){
        if(Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))<1e-10)return;
        if((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x())>0){var swap=b;b=c;c=swap;}
        var mid=a.mix(b,.5);var delta=b.sub(a);
        out.add(new RoadPaint.Strip(new RoadRibbon.Station(mid,delta.x(),delta.z(),from,1,null,delta.y()),new RoadRibbon.Station(c,0,0,to),-.5,.5,lift,color,directionArrow,centralDivider,symbol));
    }
    private LaneReservationPaint(){}
}
