package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;
import static com.sora.splineroads.graph.JunctionMarkings.*;
import static com.sora.splineroads.graph.RoadJunctions.*;

/** A ring's lane profile is centred on its authored arc. The pavement is
 * additional, on the outside only, and owns the same surfaces as the approach
 * crossings. No centre shift, new traffic lanes or central-island cuts. */
public final class RoundaboutWalks {
    private RoundaboutWalks(){}
    private record Style(double width,double height,String material){}
    private record Edge(Point3 inner,Point3 outer,double height){}
    static final class Port {
        final Map<UUID,List<Point3>> corners=new HashMap<>();
        final List<Patch> paint=new ArrayList<>();
        final List<RoadEnvelope.Deck> deck=new ArrayList<>();
        void triangle(Point3 a,Point3 b,Point3 c,String material,double clearance){
            var face=new RoadEnvelope.Deck(a,b,c,clearance,-2);
            if(Math.abs(face.area())<=1e-8)return;
            paint.add(new Patch(Kind.WALK,a,b,c,c,material));
            deck.add(face.withContact(RoadEnvelope.Contact.SIDEWALK));
        }
        // Match the external fascia of the adjacent approach. Its normal
        // points away from the lane for either winding and either traffic side.
        void outside(Edge a,Edge b){
            var dir=b.outer.sub(a.outer);
            var normal=a.outer.sub(a.inner).add(b.outer.sub(b.inner));
            if(dir.x()*normal.z()-dir.z()*normal.x()>0)
                walkWall(paint,a.outer,a.height,b.outer,b.height);
            else walkWall(paint,b.outer,b.height,a.outer,a.height);
        }
        void strip(Edge a,Edge b,String material,double clearance){
            var sa=new Point3(0,a.height,0);var sb=new Point3(0,b.height,0);
            var p=a.inner.add(sa);var q=b.inner.add(sb);var r=b.outer.add(sb);var s=a.outer.add(sa);
            if(p.distance(q)<1e-7&&r.distance(s)<1e-7)return;
            paint.add(new Patch(Kind.WALK,p,q,r,s,material));
            for(var tile:List.of(new RoadEnvelope.Deck(p,q,r,clearance,-2),new RoadEnvelope.Deck(p,r,s,clearance,-2)))
                if(Math.abs(tile.area())>1e-8)deck.add(tile.withContact(RoadEnvelope.Contact.SIDEWALK));
            outside(a,b);
            if(a.height>0||b.height>0){
                paint.add(new Patch(Kind.CURB,a.inner,b.inner,q,p));
            }
        }
    }
    private record End(Arm ring,Arm feeder,int side,Style style){}
    // A wide feeder can reach past the radial cut computed from the bare
    // motor deck. Keep its crossing fixed. Trim the ring to the first frame
    // beyond the existing sidewalk instead, so their outer edges cannot fold.
    static void trim(List<Arm> arms,Map<UUID,Double> cuts){
        for(int k=0;k<arms.size();k++){
            var arm=arms.get(k);
            if(!Roundabouts.ring(arm.segment().edge().profile()))continue;
            var end=end(arms,k);if(end==null)continue;
            var id=arm.segment().edge().id();var feed=end.feeder;
            var target=feed.portal(cuts.get(feed.segment().edge().id())).at(
                    -end.side*(feed.starts()?1:-1)*feed.nominalHalf());
            double low=cuts.get(id),high=arm.ribbon().length()-1e-4;
            if(high<=low||past(arm,low,target)||!past(arm,high,target))continue;
            for(int i=0;i<30;i++){
                double mid=(low+high)*.5;
                if(past(arm,mid,target))high=mid;else low=mid;
            }
            cuts.put(id,high);
        }
    }
    private static boolean past(Arm arm,double d,Point3 target){
        var row=arm.portal(d);var delta=row.center().sub(target);
        return (delta.x()*row.rightZ()-delta.z()*row.rightX())*(arm.starts()?1:-1)>=.25;
    }
    private static End end(List<Arm> arms,int k){
        var ring=arms.get(k);int out=Roundabouts.left(ring.segment().edge().profile())?-1:1;
        int side=ring.starts()?out:-out;
        var feeder=arms.get(Math.floorMod(k+side,arms.size()));
        if(Roundabouts.ring(feeder.segment().edge().profile()))return null;
        var profile=feeder.segment().edge().profile();
        double x=-profile.width()/2;Style style=null;
        for(var b:profile.bands()){
            if(b.kind()==CrossSection.Kind.WALK&&(2*x+b.width())*side*(feeder.starts()?1:-1)<0){
                style=new Style(b.width(),b.height(),b.material());break;
            }
            x+=b.width();
        }
        return new End(ring,feeder,side,style);
    }
    private static Edge edge(RoadRibbon.Station row,double side,double half,double width,double height){
        return new Edge(row.at(side*half),row.at(side*(half+width)),height);
    }
    /** Inner boundary follows the circulation radius to the approach. A chord
     * between the two ports would shortcut through the outside traffic lane. */
    private static Point3 around(Point3 center,Point3 a,Point3 b,double t){
        var p=a.mix(b,t);double x=p.x()-center.x(),z=p.z()-center.z();
        double r=Math.hypot(a.x()-center.x(),a.z()-center.z())*(1-t)+Math.hypot(b.x()-center.x(),b.z()-center.z())*t;
        double scale=r/Math.max(1e-8,Math.hypot(x,z));
        return new Point3(center.x()+x*scale,p.y(),center.z()+z*scale);
    }
    private static void corner(Port port,Point3 center,End end,Style style,Map<UUID,Double> cuts,Edge start){
        var feeder=end.feeder;var street=feeder.segment().edge();
        double cut=cuts.get(street.id());int side=-end.side*(feeder.starts()?1:-1);
        var paving=JunctionMarkings.paving(feeder,cut,-end.side,null,CrossSection.Kind.WALK);
        Edge finish;
        if(paving!=null)finish=new Edge(paving.inner(),paving.outer(),paving.height());
        else{
            // A bare street has no sidewalk to extend. Turn the landing to
            // face the street at its near edge, without paving over a lane.
            double x=side*feeder.nominalHalf();
            finish=new Edge(feeder.portal(cut).at(x),feeder.portal(Math.min(cut+style.width,feeder.ribbon().length())).at(x),0);
        }
        // Fan the radius into the street's outer cut vertex. A ruled
        // interpolation of inside/outside radii folds across its own landing.
        var prior=start.inner;var kerb=new ArrayList<Point3>();kerb.add(prior);
        var u=prior.add(new Point3(0,start.height,0));
        var v=finish.outer.add(new Point3(0,finish.height,0));
        var w=start.outer.add(new Point3(0,start.height,0));
        // For a bare approach the landing runs along the street side, not
        // across its width. Fan towards the ring's outer edge in that case.
        if(paving!=null)port.triangle(u,v,w,style.material,street.clearance());
        else port.triangle(finish.inner,v,w,style.material,street.clearance());
        port.outside(start,finish);
        for(int k=1;k<=12;k++){
            double t=k/12.;
            var next=k==12?finish.inner:around(center,start.inner,finish.inner,t);
            var top=next.add(new Point3(0,start.height*(1-t)+finish.height*t,0));
            port.triangle(u,top,paving==null?w:v,style.material,street.clearance());
            port.paint.add(new Patch(Kind.CURB,prior,next,top,u));
            kerb.add(next);prior=next;u=top;
        }
        if(end.side<0)Collections.reverse(kerb);
        port.corners.put((end.side>0?end.ring:feeder).segment().edge().id(),kerb);
    }
    public static Map<UUID,Hub> surfaces(List<RoadGraph.Segment> ring,Map<UUID,List<Arm>> arms,
            Function<UUID,Hub> current,Function<UUID,RoadRibbon> ribbon,java.util.function.UnaryOperator<Arm> extend){
        var starts=new HashMap<UUID,End>();var ends=new HashMap<UUID,End>();
        var ports=new HashMap<UUID,Port>();var next=new HashMap<UUID,RoadGraph.Segment>();
        for(var road:ring){
            var id=road.start().id();next.put(id,road);
            if(current.apply(id)==null)continue;
            var local=arms.get(id);
            for(int k=0;k<local.size();k++){
                var arm=local.get(k);
                if(!Roundabouts.ring(arm.segment().edge().profile())||!arm.segment().edge().alignment().equals(road.edge().alignment()))continue;
                var mouth=end(local,k);
                if(mouth!=null)(arm.starts()?starts:ends).put(id,mouth);
            }
            ports.put(id,new Port());
        }
        var out=new HashMap<UUID,Hub>();if(ports.isEmpty())return out;
        var fallback=java.util.stream.Stream.concat(starts.values().stream(),ends.values().stream())
                .filter(e->e.style!=null).min(Comparator.comparingDouble((End e)->e.feeder.portal(0).center().x())
                        .thenComparingDouble(e->e.feeder.portal(0).center().z()).thenComparingInt(End::side)).map(End::style).orElse(null);
        if(fallback!=null){
            var center=Roundabouts.center(ring);
            for(var entry:starts.entrySet()){
                var from=entry.getKey();var a=entry.getValue();var first=next.get(from);
                var run=new ArrayList<RoadGraph.Segment>();double length=0;
                var road=first;
                do{
                    run.add(road);var path=ribbon.apply(road.edge().id());length+=path.length()-path.stations().get(0).length();
                    if(ports.containsKey(road.end().id()))break;
                    road=next.get(road.end().id());
                }while(road!=null&&run.size()<ring.size());
                if(road==null||length<1e-6)continue;
                var to=road.end().id();var b=ends.get(to);if(b==null)continue;
                var one=a.style!=null?a.style:b.style!=null?b.style:fallback;
                var two=b.style!=null?b.style:one;
                double side=Roundabouts.left(first.edge().profile())?-1:1;double walked=0;
                Edge begin=null,prior=null;
                for(var s:run){
                    var path=ribbon.apply(s.edge().id());var owner=ports.get(walked>=length*.5?to:from);
                    for(var row:path.stations()){
                        double t=Math.min(1,(walked+row.length()-path.stations().get(0).length())/length);
                        var e=edge(row,side,s.edge().profile().width()/2,one.width*(1-t)+two.width*t,one.height*(1-t)+two.height*t);
                        if(prior==null)begin=e;
                        else owner.strip(prior,e,t<.5?one.material:two.material,s.edge().clearance());
                        prior=e;
                    }
                    walked+=path.length()-path.stations().get(0).length();
                }
                corner(ports.get(from),center,a,one,current.apply(from).cuts(),begin);
                corner(ports.get(to),center,b,two,current.apply(to).cuts(),prior);
            }
        }
        for(var pair:ports.entrySet()){
            var id=pair.getKey();var hub=current.apply(id);
            if(pair.getValue().corners.isEmpty()&&hub.deck().stream().noneMatch(d->d.contact()==RoadEnvelope.Contact.SIDEWALK))continue;
            var parts=arms.get(id).stream().map(Arm::segment).toList();
            out.put(id,RoadJunctions.withRingWalk(hub.node(),parts,extend,pair.getValue()));
        }
        return out;
    }
}
