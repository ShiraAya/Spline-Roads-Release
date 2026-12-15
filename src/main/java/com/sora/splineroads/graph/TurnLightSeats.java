package com.sora.splineroads.graph;

import java.util.*;

/** Cross-sections through the saved paving of all pieces of one channelized junction. */
public final class TurnLightSeats {
    private record Surface(RoadForm.Layer layer,RoadEnvelope.Deck deck){}
    private record Span(double low,double high){}
    private final Map<Long,List<Surface>> tiles=new HashMap<>();
    private static int tile(double x){return (int)Math.floor(x)>>4;}
    private static long key(int x,int z){return (long)x<<32|(z&0xffffffffL);}

    public void add(RoadGraph.Segment road){
        var origin=road.start().position();var form=road.edge().surfaceForm();
        for(var f:form.faces()){
            if(f.layer()!=RoadForm.Layer.WALK&&f.layer()!=RoadForm.Layer.SOIL&&f.layer()!=RoadForm.Layer.DECK)continue;
            if(form.groundMarking(f))continue;
            var a=origin.add(f.a());var b=origin.add(f.b());var c=origin.add(f.c());
            var surface=new Surface(f.layer(),new RoadEnvelope.Deck(a,b,c,0,0));
            if(Math.abs(surface.deck.area())<1e-8)continue;
            for(int x=tile(Math.min(a.x(),Math.min(b.x(),c.x())));x<=tile(Math.max(a.x(),Math.max(b.x(),c.x())));x++)
                for(int z=tile(Math.min(a.z(),Math.min(b.z(),c.z())));z<=tile(Math.max(a.z(),Math.max(b.z(),c.z())));z++)
                    tiles.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(surface);
        }
    }

    /** Keep the designed setback from the actual kerb, including where the connector owns that kerb. */
    Point3 foot(Point3 nominal,Point3 outward,RoadForm.Layer layer,double inset,double width,double lateral){
        double low=-Math.min(Math.abs(lateral)-.25,Math.max(6,width)),high=Math.max(12,width);
        var a=nominal.add(outward.mul(low));var b=nominal.add(outward.mul(high));
        var seen=Collections.newSetFromMap(new IdentityHashMap<Surface,Boolean>());
        var spans=new ArrayList<Span>();
        for(int x=tile(Math.min(a.x(),b.x()));x<=tile(Math.max(a.x(),b.x()));x++)
            for(int z=tile(Math.min(a.z(),b.z()));z<=tile(Math.max(a.z(),b.z()));z++)
                for(var surface:tiles.getOrDefault(key(x,z),List.of())){
                    if(surface.layer!=layer||!seen.add(surface))continue;
                    var s=slice(surface.deck,nominal,outward);
                    if(s!=null&&s.high>=low&&s.low<=high)spans.add(s);
                }
        spans.sort(Comparator.comparingDouble(Span::low));
        // A refuge can form a second strip on the same side. The roadside lamp belongs on the outside verge.
        double target=Double.NaN;
        for(int i=0;i<spans.size();){
            var s=spans.get(i++);double from=s.low,to=s.high;
            while(i<spans.size()&&spans.get(i).low<=to+1e-5)to=Math.max(to,spans.get(i++).high);
            if(layer==RoadForm.Layer.DECK){
                if(to>=low&&to<=high&&from<=1)target=to+inset;
            }else if(to-from>=.38&&from>=low-1e-5&&from<=high)
                target=from+Math.min(inset,(to-from)/2);
        }
        if(!Double.isFinite(target)||target>high)return null;
        var p=nominal.add(outward.mul(target));
        if(layer==RoadForm.Layer.DECK)return p;
        for(var surface:tiles.getOrDefault(key(tile(p.x()),tile(p.z())),List.of())){
            var deck=surface.deck;
            if(surface.layer==layer&&deck.containsXZ(p)&&Math.abs(deck.yAt(p)-nominal.y())<2)
                return new Point3(p.x(),deck.yAt(p),p.z());
        }
        return null;
    }
    /** A sign uses the nearest matching planted strip; it must not drift out to a sidewalk. */
    Point3 nearest(Point3 nominal,Point3 axis,RoadForm.Layer layer,double reach){
        var a=nominal.sub(axis.mul(reach));var b=nominal.add(axis.mul(reach));
        var seen=Collections.newSetFromMap(new IdentityHashMap<Surface,Boolean>());
        var spans=new ArrayList<Span>();
        for(int x=tile(Math.min(a.x(),b.x()));x<=tile(Math.max(a.x(),b.x()));x++)
            for(int z=tile(Math.min(a.z(),b.z()));z<=tile(Math.max(a.z(),b.z()));z++)
                for(var surface:tiles.getOrDefault(key(x,z),List.of())){
                    if(surface.layer!=layer||!seen.add(surface))continue;
                    var span=slice(surface.deck,nominal,axis);
                    if(span!=null&&span.high>=-reach&&span.low<=reach)spans.add(span);
                }
        spans.sort(Comparator.comparingDouble(Span::low));double target=Double.NaN,best=Double.POSITIVE_INFINITY;
        for(int i=0;i<spans.size();){
            var span=spans.get(i++);double from=span.low,to=span.high;
            while(i<spans.size()&&spans.get(i).low<=to+1e-5)to=Math.max(to,spans.get(i++).high);
            if(to-from<.18)continue;
            double pad=Math.min(.24,(to-from)/2),offset=Math.max(from+pad,Math.min(to-pad,0));
            if(Math.abs(offset)<=reach&&Math.abs(offset)<best){target=offset;best=Math.abs(offset);}
        }
        if(!Double.isFinite(target))return null;
        var p=nominal.add(axis.mul(target));
        for(var surface:tiles.getOrDefault(key(tile(p.x()),tile(p.z())),List.of()))
            if(surface.layer==layer&&surface.deck.containsXZ(p)&&Math.abs(surface.deck.yAt(p)-nominal.y())<2)
                return new Point3(p.x(),surface.deck.yAt(p),p.z());
        return null;
    }
    public boolean bears(Point3 foot){
        for(var s:tiles.getOrDefault(key(tile(foot.x()),tile(foot.z())),List.of()))
            if(s.layer!=RoadForm.Layer.DECK&&s.deck.containsXZ(foot)&&Math.abs(s.deck.yAt(foot)-foot.y())<.025)return true;
        return false;
    }
    private static Span slice(RoadEnvelope.Deck face,Point3 origin,Point3 direction){
        double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        var a=face.c();
        for(var b:List.of(face.a(),face.b(),face.c())){
            double ha=(a.x()-origin.x())*direction.z()-(a.z()-origin.z())*direction.x();
            double hb=(b.x()-origin.x())*direction.z()-(b.z()-origin.z())*direction.x();
            if(Math.abs(hb)<1e-8||(ha<0)!=(hb<0)){
                var p=Math.abs(hb)<1e-8?b:a.mix(b,ha/(ha-hb));
                if(Math.abs(p.y()-origin.y())>2)return null;
                double t=(p.x()-origin.x())*direction.x()+(p.z()-origin.z())*direction.z();
                lo=Math.min(lo,t);hi=Math.max(hi,t);
            }
            a=b;
        }
        return hi>lo?new Span(lo,hi):null;
    }
}
