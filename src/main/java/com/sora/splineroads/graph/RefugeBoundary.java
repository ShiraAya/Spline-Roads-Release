package com.sora.splineroads.graph;

import java.util.*;
import com.sora.splineroads.legacy22.JunctionPaint;

/** Landward sides of a raised island follow the two actual motor-band edges. */
final class RefugeBoundary {
    private record Cut(int first,int second,Point3 at){}
    private record Edge(Point3 a,Point3 b){}
    private final Set<Edge> perimeter=new HashSet<>();
    final List<RoadEnvelope.Deck> tiles=new ArrayList<>();

    static RefugeBoundary surveyed(TurnGeometry turn,List<List<RoadJunctions.Arm>> arms){
        if(turn.entry.width(CrossSection.Kind.WALK)+turn.exit.width(CrossSection.Kind.WALK)
            +turn.entry.width(CrossSection.Kind.CYCLE)+turn.exit.width(CrossSection.Kind.CYCLE)==0)return null;
        var source=edge(arms.get(turn.source),turn.departure-turn.lead,turn.entry.edge());
        var target=edge(arms.get(turn.target),turn.arrival,turn.exit.edge()-turn.exit.sign()*turn.exit.lane().width());
        var cut=intersection(source,target);if(cut==null)return null;
        var rows=turn.ribbon.stations();
        var first=turn.inner(rows.get(turn.bendStart));var last=turn.inner(rows.get(rows.size()-1));
        if(cut.at().distance(turn.corner)<1e-5&&straight(source,cut.first,first,cut.at)&&straight(target,cut.second,last,cut.at))return null;
        var bend=new ArrayList<Point3>();
        for(int i=turn.bendStart;i<rows.size();i++)bend.add(turn.inner(rows.get(i)));
        // A re-sampled host may intersect the tip before the design's tangent endpoint.
        // End each side at the true intersection instead of folding its final triangle back.
        var entry=intersection(source,bend);var exit=intersection(target,bend);
        var boundary=new ArrayList<Point3>();
        if(entry!=null)boundary.add(entry.at);
        for(int i=entry==null?0:entry.second+1;i<=(exit==null?bend.size()-1:exit.second);i++)boundary.add(bend.get(i));
        if(exit!=null)boundary.add(exit.at);
        for(int i=exit==null?target.size()-1:exit.first;i>cut.second;i--)boundary.add(target.get(i));
        boundary.add(cut.at);
        for(int i=cut.first+1;i<=(entry==null?source.size()-1:entry.first);i++)boundary.add(source.get(i));
        return new RefugeBoundary(boundary,cut.at);
    }
    private static boolean straight(List<Point3> path,int begin,Point3 end,Point3 start){
        var d=end.sub(start);double len=Math.hypot(d.x(),d.z());
        for(int i=begin+1;i<path.size();i++)if(Math.abs(cross(d,path.get(i).sub(start)))>len*1e-5)return false;
        return true;
    }
    private static List<Point3> edge(List<RoadJunctions.Arm> chain,double length,double lateral){
        var points=new ArrayList<Point3>();double start=0;boolean forward=chain.get(0).starts();
        for(var arm:chain){
            var path=arm.ribbon();var rows=path.stations();double offset=arm.starts()==forward?lateral:-lateral;
            for(int i=0;i<rows.size();i++){
                var row=rows.get(arm.starts()?i:rows.size()-1-i);
                double at=start+(arm.starts()?row.length():path.length()-row.length());
                if(at>=length-1e-7){
                    points.add(arm.portal(length-start).at(offset));return points;
                }
                var point=row.at(offset);
                if(points.isEmpty()||points.get(points.size()-1).distance(point)>1e-7)points.add(point);
            }
            start+=path.length();
        }return points;
    }
    private static double cross(Point3 a,Point3 b){return a.x()*b.z()-a.z()*b.x();}
    private static Cut intersection(List<Point3> first,List<Point3> second){
        for(int i=0;i+1<first.size();i++){
            var a=first.get(i);var u=first.get(i+1).sub(a);
            Cut nearest=null;double distance=Double.POSITIVE_INFINITY;
            for(int j=0;j+1<second.size();j++){
                var b=second.get(j);var v=second.get(j+1).sub(b);
                double det=cross(u,v);if(Math.abs(det)<1e-10)continue;
                var delta=b.sub(a);double t=cross(delta,v)/det,s=cross(delta,u)/det;
                // Both chords of a near-tangent bend can cross one road-edge segment.
                // Walk from the hub and close the island at the first physical contact.
                if(t>=-1e-8&&t<=1+1e-8&&s>=-1e-8&&s<=1+1e-8&&t<distance){
                    nearest=new Cut(i,j,a.add(u.mul(t)).mix(b.add(v.mul(s)),.5));distance=t;
                }
            }
            if(nearest!=null)return nearest;
        }return null;
    }
    private RefugeBoundary(List<Point3> boundary,Point3 origin){
        // Triangulate locally to preserve precision at remote world positions.
        var vectors=boundary.stream().map(p->ClassicRoads.v(p.sub(origin))).toList();
        for(var triangle:JunctionPaint.triangulate(vectors)){
            var a=ClassicRoads.point(triangle.get(0)).add(origin);var b=ClassicRoads.point(triangle.get(1)).add(origin);var c=ClassicRoads.point(triangle.get(2)).add(origin);
            tiles.add(new RoadEnvelope.Deck(a,b,c,0,0));
            for(var edge:List.of(new Edge(a,b),new Edge(b,c),new Edge(c,a))){
                if(!perimeter.remove(new Edge(edge.b,edge.a)))perimeter.add(edge);
            }
        }
    }
    boolean outer(Point3 a,Point3 b){return perimeter.contains(new Edge(a,b))||perimeter.contains(new Edge(b,a));}
}
