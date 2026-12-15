package com.sora.splineroads.graph;

import java.util.*;

/** Survey the actual open nose between two sampled road edges and build an ordinary solid asphalt slab. */
public final class SignPavement {
    record EdgePoint(Point3 point,double meter){}
    private static final Point3 DOWN=new Point3(0,-RoadEnvelope.THICKNESS,0),ZERO=new Point3(0,0,0);

    /** These positions are on the rendered straight span, not a normalized interpolated road frame. */
    private static Point3 edge(RampMouths.Alignment route,double meter,int side){
        var rows=route.path().stations();int lo=0,hi=rows.size()-1;
        while(hi-lo>1){int mid=(lo+hi)/2;if(rows.get(mid).length()>meter)hi=mid;else lo=mid;}
        var a=rows.get(lo);var b=rows.get(hi);double t=Math.max(0,Math.min(1,(meter-a.length())/Math.max(1e-8,b.length()-a.length())));
        double half=route.profile().width()/2;
        return a.at(side*half).mix(b.at(side*half),t);
    }
    /** The nose search repeatedly surveys the same rendered side of the host. */
    private static final class HostEdge {
        private final List<RoadRibbon.Station> stations;
        private final RampMouths.Alignment alignment;
        private final Point3[] points;
        private int previous = -1;

        HostEdge(RampMouths.Alignment host, int side) {
            alignment=host;stations = host.path().stations();
            points = new Point3[stations.size()];
            double lateral = side * host.profile().width() / 2;
            for (int i = 0; i < points.length; i++) points[i] = stations.get(i).at(lateral);
        }

        private double fraction(int i, Point3 point) {
            var p = points[i - 1];
            var q = points[i];
            double dx = q.x() - p.x(), dz = q.z() - p.z();
            double n = dx * dx + dz * dz;
            if (n < 1e-12) return Double.NaN;
            return Math.max(0, Math.min(1, ((point.x() - p.x()) * dx + (point.z() - p.z()) * dz) / n));
        }

        EdgePoint nearest(Point3 point) {
            double best = Double.POSITIVE_INFINITY, meter = 0, bound = best;
            Point3 found = null;
            if (previous >= 1) {
                var at = points[previous - 1].mix(points[previous], fraction(previous, point));
                bound = Math.nextUp(Math.hypot(point.x() - at.x(), point.z() - at.z()));
            }
            for (int i = 1; i < points.length; i++) {
                double t = fraction(i, point);
                if (Double.isNaN(t)) continue;
                var at = points[i - 1].mix(points[i], t);
                double dx = point.x() - at.x(), dz = point.z() - at.z();
                // The actual projection on the previous span gives an upper bound.
                // Scan in the original order so equal distances keep the first span.
                if (Math.abs(dx) > bound || Math.abs(dz) > bound) continue;
                double distance = Math.hypot(dx, dz);
                if (distance < best) {
                    best = distance;
                    bound = Math.nextUp(best);
                    previous = i;
                    found = at;
                    double start = stations.get(i - 1).length();
                    meter = start + (stations.get(i).length() - start) * t;
                }
            }
            return new EdgePoint(found, meter);
        }
    }
    private static int innerSide(RampMouths.Alignment route,double meter,HostEdge host){
        var a=edge(route,meter,-1);var b=edge(route,meter,1);
        // While a Y branch still straddles the continuing ramp's edge the
        // *outside* lip can be closer to that edge. Switching lips there makes
        // a self-intersecting sign footing. Follow the side facing the through
        // centreline until the branch clears the shared lane.
        if(host.alignment.laneConnector()&&route.pieces().get(0).edge().freeRamp()!=null){
            var path=host.alignment.path();
            return RampMouths.project(path,a).distance()<RampMouths.project(path,b).distance()?-1:1;
        }
        return a.distance(host.nearest(a).point())<b.distance(host.nearest(b).point())?-1:1;
    }
    private static Point3 rampEdge(List<RampMouths.Alignment> chain,double meter,RampMouths.Mouth mouth,HostEdge host){
        for(int i=0;i<chain.size();i++){
            var route=chain.get(i);double length=route.path().length();
            if(meter<=length||i+1==chain.size()){
                double station=mouth.start()?meter:length-meter;
                return edge(route,station,innerSide(route,station,host));
            }
            meter-=length;
        }
        throw new IllegalArgumentException("Empty exit alignment");
    }
    private static double gap(List<RampMouths.Alignment> chain,double meter,RampMouths.Mouth mouth,HostEdge host){
        var p=rampEdge(chain,meter,mouth,host);var h=host.nearest(p);var row=mouth.host().station(h.meter());
        return mouth.side()*((p.x()-h.point().x())*row.rightX()+(p.z()-h.point().z())*row.rightZ());
    }
    static EdgePoint nearestEdge(RampMouths.Alignment route,int side,Point3 point){return new HostEdge(route,side).nearest(point);}
    static Point3 nearestHostEdge(RampMouths.Mouth mouth,Point3 rampPoint){return nearestEdge(mouth.host(),mouth.side(),rampPoint).point();}
    // Candidates for a single template nose repeatedly measure the same
    // prefix. A fork changes the chain, and the origin can change the side.
    // Keep the original sample positions (including the bisection) exact.
    static final class NoseSurvey {
        private final Map<List<RampMouths.Alignment>,Map<Integer,Map<Double,Double>>> gaps=new IdentityHashMap<>();
        private double measure(List<RampMouths.Alignment> chain,double meter,RampMouths.Mouth mouth,HostEdge host){
            return gaps.computeIfAbsent(chain,k->new HashMap<>()).computeIfAbsent(mouth.side(),k->new HashMap<>())
                    .computeIfAbsent(meter,k->gap(chain,k,mouth,host));
        }
    }
    static List<Gantries.PadFace> survey(RampMouths.Mouth mouth,List<RampMouths.Alignment> chain,double position,Point3 origin){
        return survey(mouth,chain,position,origin,null);
    }
    static List<Gantries.PadFace> survey(RampMouths.Mouth mouth,List<RampMouths.Alignment> chain,double position,Point3 origin,NoseSurvey survey){
        // A shared stem can start on the other side of a gently bending host.
        // The physical empty strip at the pole decides the surveyed road edge.
        int side=RampMouths.project(mouth.host().path(),origin).lateral()<0?-1:1;
        mouth=new RampMouths.Mouth(mouth.ramp(),mouth.host(),mouth.start(),side,mouth.hostMeter(),mouth.opening(),mouth.nose());
        var host=new HostEdge(mouth.host(),side);
        double length=chain.stream().mapToDouble(a->a.path().length()).sum();
        double end=Math.min(length,position+1.5),begin=Math.max(0,mouth.nose()-4);
        var opening=mouth;
        java.util.function.DoubleUnaryOperator spaceAt=survey==null?d->gap(chain,d,opening,host):d->survey.measure(chain,d,opening,host);
        double previous=begin,previousGap=spaceAt.applyAsDouble(begin);boolean found=previousGap>1e-7;
        for(double d=begin+.5;!found&&d<=end+1e-7;d+=.5){
            double current=Math.min(d,end),space=spaceAt.applyAsDouble(current);
            if(space>1e-7){
                double lo=previous,hi=current;
                for(int k=0;k<36;k++){double mid=(lo+hi)/2;if(spaceAt.applyAsDouble(mid)>0)hi=mid;else lo=mid;}
                begin=(lo+hi)/2;found=true;
            }
            previous=current;previousGap=space;
        }
        if(!found||end<=begin+.2)return List.of();
        var ramp=new ArrayList<Point3>();ramp.add(rampEdge(chain,begin,mouth,host));double offset=0;
        for(var route:chain){
            double positionInRoute=Math.max(0,Math.min(route.path().length(),position-offset));
            int rampSide=innerSide(route,mouth.start()?positionInRoute:route.path().length()-positionInRoute,host);
            var samples=route.path().stations();
            for(int i=0;i<samples.size();i++){
                var row=samples.get(mouth.start()?i:samples.size()-1-i);
                double station=offset+(mouth.start()?row.length():route.path().length()-row.length());
                if(station>begin+1e-7&&station<end-1e-7)addDistinct(ramp,row.at(rampSide*route.profile().width()/2));
            }
            offset+=route.path().length();
        }
        addDistinct(ramp,rampEdge(chain,end,mouth,host));
        var first=host.nearest(ramp.get(0));var last=host.nearest(ramp.get(ramp.size()-1));
        var outline=new ArrayList<>(ramp);addDistinct(outline,last.point());
        var rows=mouth.host().path().stations();boolean forward=last.meter()>first.meter();
        for(int j=0;j<rows.size();j++){
            var row=rows.get(forward?rows.size()-1-j:j);
            if(row.length()>Math.min(first.meter(),last.meter())+1e-7&&row.length()<Math.max(first.meter(),last.meter())-1e-7)
                addDistinct(outline,row.at(mouth.side()*mouth.host().profile().width()/2));
        }
        addDistinct(outline,first.point());
        if(outline.get(0).distance(outline.get(outline.size()-1))<1e-7)outline.remove(outline.size()-1);
        return triangulate(outline).stream().map(f->new Gantries.PadFace(f.a().sub(origin),f.b().sub(origin),f.c().sub(origin))).toList();
    }
    private static void addDistinct(List<Point3> points,Point3 p){if(points.isEmpty()||points.get(points.size()-1).distance(p)>1e-7)points.add(p);}
    private static boolean sameXZ(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z())<1e-7;}
    private static double side(Point3 a,Point3 b,Point3 c){return (b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());}
    /** Ear clipping retains all surveyed boundary heights, even when consecutive vertices align in XZ. */
    private static List<Gantries.PadFace> triangulate(List<Point3> source){
        var points=new ArrayList<>(source);var result=new ArrayList<Gantries.PadFace>();
        double area=0;for(int i=0;i<points.size();i++)area+=side(points.get(0),points.get(i),points.get((i+1)%points.size()));
        if(area>0)Collections.reverse(points);
        while(points.size()>3){
            boolean removed=false;
            for(int i=0;i<points.size();i++){
                var a=points.get((i+points.size()-1)%points.size());var b=points.get(i);var c=points.get((i+1)%points.size());
                if(side(a,b,c)>=-1e-10)continue;
                boolean inside=false;
                // Keep vertices on an ear edge as well. A sampled straight host
                // has many collinear boundary points; swallowing those points
                // leaves a zero-area tail and used to discard the entire pad.
                // The two nose edges can share XZ while retaining distinct Y
                // samples. Those coincident endpoints do not obstruct an ear.
                for(var p:points)if(p!=a&&p!=b&&p!=c&&!sameXZ(p,a)&&!sameXZ(p,b)&&!sameXZ(p,c)
                        &&side(a,b,p)<=1e-9&&side(b,c,p)<=1e-9&&side(c,a,p)<=1e-9){inside=true;break;}
                if(inside)continue;
                result.add(new Gantries.PadFace(a,b,c));points.remove(i);removed=true;break;
            }
            if(!removed)return List.of();
        }
        if(points.size()==3&&side(points.get(0),points.get(1),points.get(2))<-1e-10)result.add(new Gantries.PadFace(points.get(0),points.get(1),points.get(2)));
        return result;
    }
    public static double height(Gantries.Gantry sign,Point3 point){
        var local=point.sub(sign.anchor());
        if(sign.post()!=null)for(var face:sign.post().pavement()){
            var deck=face.deck(ZERO);if(deck.containsXZ(local))return sign.anchor().y()+deck.yAt(local);
        }
        return sign.anchor().y();
    }
    /** A third adjacent branch can already pave the first part of a shared
     * nose. Keep its exact deck and build only the remaining empty area. */
    static List<Gantries.PadFace> uncovered(List<Gantries.PadFace> faces,Point3 origin,DeckClipIndex existing){
        var result=new ArrayList<Gantries.PadFace>();
        for(var face:faces){
            var source=face.deck(origin);var nearby=new ArrayList<RoadEnvelope.Deck>();
            existing.collect(source.a(),source.b(),source.c(),source.c(),nearby);
            List<RoadEnvelope.Deck> pieces=List.of(source);
            for(var road:nearby){
                var next=new ArrayList<RoadEnvelope.Deck>();
                for(var part:pieces){
                    if(RoadEnvelope.check(part,road)==null){next.add(part);continue;}
                    // This is a solid slab, not coplanar paint. A fitted mouth
                    // can differ from the survey by micrometres in height;
                    // remove its occupied footprint without changing either
                    // road plane or relaxing the final clearance check.
                    var cut=new RoadEnvelope.Deck(onPlane(road.a(),part),onPlane(road.b(),part),onPlane(road.c(),part),0,-1);
                    next.addAll(RoadEnvelope.subtract(part,cut));
                }
                pieces=next;if(pieces.isEmpty())break;
            }
            for(var part:pieces)result.add(new Gantries.PadFace(part.a().sub(origin),part.b().sub(origin),part.c().sub(origin)));
        }
        return List.copyOf(result);
    }
    private static Point3 onPlane(Point3 point,RoadEnvelope.Deck plane){return new Point3(point.x(),plane.yAt(point),point.z());}
    static boolean supports(List<Gantries.PadFace> faces,Point3 origin,double rightX,double rightZ){
        for(int x:new int[]{-1,1})for(int z:new int[]{-1,1}){
            var p=new Point3((rightX*x+rightZ*z)*.205,0,(rightZ*x-rightX*z)*.205);
            if(faces.stream().noneMatch(f->f.deck(ZERO).containsXZ(p)))return false;
        }
        return !faces.isEmpty();
    }
    public static List<RoadFixtures.Part> parts(Gantries.Gantry sign){
        if(sign.post()==null||sign.post().pavement().isEmpty())return List.of();
        var parts=new ArrayList<RoadFixtures.Part>();var origin=sign.anchor();
        for(var face:sign.post().pavement()){
            var a=origin.add(face.a());var b=origin.add(face.b());var c=origin.add(face.c());double width=Math.hypot(b.x()-a.x(),b.z()-a.z());
            if(width<1e-9)continue;
            parts.add(new RoadFixtures.Part(a.mix(b,.5).add(DOWN),c.add(DOWN),width,RoadEnvelope.THICKNESS,0xffffffff,true,true,
                b.sub(a).mul(1/width),ZERO).withSurface(RoadFixtures.Surface.ROAD_PAVEMENT));
        }
        return List.copyOf(parts);
    }
    private SignPavement(){}
}
