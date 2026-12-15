package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Ordinary endpoint lane counts meet through one lateral map used by every surface consumer. */
public final class SectionTransitions {
    private record Band(CrossSection.Band source,double left,double right,CrossSection.Flow flow){
        double center(){return (left+right)/2;}
    }
    private record End(CrossSection other,boolean reverse,double distance,List<UUID> sections,RoadRibbon.Station mappedOther){}
    private record Join(boolean start,double distance,double reach,List<RoadRibbon.Lateral> points){}
    private static boolean motor(CrossSection.Band b){return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS;}
    private static CrossSection.Flow reverse(CrossSection.Flow flow){
        return flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:flow==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:flow;
    }
    private static List<Band> bands(CrossSection profile,boolean backwards){
        double x=-profile.width()/2;var result=new ArrayList<Band>();
        for(var band:profile.bands()){
            result.add(new Band(band,backwards?-x-band.width():x,backwards?-x:x+band.width(),backwards?reverse(band.direction()):band.direction()));x+=band.width();
        }
        result.sort(Comparator.comparingDouble(Band::left));return result;
    }
    private static int count(List<Band> bands,CrossSection.Flow flow){return (int)bands.stream().filter(b->motor(b.source())&&b.flow()==flow).count();}
    private static boolean adaptable(RoadGraph.Segment road){
        var e=road.edge();return e.form()==null&&e.interchange()==null&&e.toll()==null&&e.rail().sources().isEmpty()&&e.tapers().stream().noneMatch(span->!span.temporary())
                &&(e.profile().roadClass()==CrossSection.RoadClass.ORDINARY||e.profile().roadClass()==CrossSection.RoadClass.HIGHWAY);
    }
    private static boolean continuous(RoadGraph.Segment road,RoadGraph.Segment other,RoadGraph.Node at,boolean reverse){
        if(!adaptable(other)||!DrawnAccess.sameSpecification(road.edge().profile(),other.edge().profile(),reverse))return false;
        if(!at.curveCut()&&!road.edge().alignment().equals(other.edge().alignment()))return false;
        var one=road.ribbon();var two=other.ribbon();
        var a=one.station(road.start().id().equals(at.id())?0:one.length());
        var b=two.station(other.start().id().equals(at.id())?0:two.length());
        return (reverse?-1:1)*(a.rightX()*b.rightX()+a.rightZ()*b.rightZ())>Math.cos(Math.PI/6);
    }
    private static End end(RoadGraph.Segment original,boolean start,Function<UUID,List<RoadGraph.Segment>> incident){
        var road=original;boolean outward=start;int sign=1;double distance=0;
        var seen=new LinkedHashSet<UUID>();seen.add(road.edge().id());
        double budget=Math.max(128,original.edge().profile().width()*16);
        while(seen.size()<128&&distance<budget){
            var at=outward?road.start():road.end();var arms=incident.apply(at.id());
            if(at.socket()!=null||arms.size()!=2)break;
            var previous=road;
            var other=arms.stream().filter(s->!s.edge().id().equals(previous.edge().id())).findFirst().orElse(null);
            if(other==null||!adaptable(other)||!seen.add(other.edge().id()))break;
            boolean near=other.start().id().equals(at.id()),flips=outward==near;
            sign*=flips?-1:1;
            if(!continuous(road,other,at,flips)){
                // Resolve the narrow side exactly as its real joinEnd does.
                // This is the current tail of the work chain, not the original
                // section, and both raw ribbons retain their base/taper maps.
                var own=road.ribbon();var peer=other.ribbon();
                var currentEnd=own.stations().get(outward?0:own.stations().size()-1);
                var joined=MedianTransitions.join(peer,other.edge().profile(),near,road.edge().profile(),flips,currentEnd);
                var mappedOther=joined.stations().get(near?0:joined.stations().size()-1);
                return new End(other.edge().profile(),sign<0,distance,List.copyOf(seen),mappedOther);
            }
            distance+=other.ribbon().length();road=other;outward=!near;
        }
        return new End(null,false,distance,List.copyOf(seen),null);
    }
    private static double at(RoadRibbon.Station row,double lateral){return row.widening()==null?lateral*row.widthScale():row.widening().offset(lateral);}
    private static int zone(Band band,double min,double max){return band.right()<=min+1e-8?-1:band.left()>=max-1e-8?1:0;}
    /** The wider side sheds its extra outer lanes, while matching paths retain their widths. */
    private static List<RoadRibbon.Lateral> mapping(CrossSection profile,CrossSection other,boolean backwards,RoadRibbon.Station shared){
        var own=bands(profile,false);var target=bands(other,backwards);boolean changed=false;
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            int a=count(own,flow),b=count(target,flow);
            if(a<b||(a==0)!=(b==0))return List.of();
            changed|=a>b;
        }
        if(!changed)return List.of();
        var motor=own.stream().filter(b->motor(b.source())).toList();var otherMotor=target.stream().filter(b->motor(b.source())).toList();
        if(motor.isEmpty()||otherMotor.isEmpty())return List.of();
        double low=motor.get(0).left(),high=motor.get(motor.size()-1).right();
        double otherLow=otherMotor.get(0).left(),otherHigh=otherMotor.get(otherMotor.size()-1).right();
        var values=new TreeMap<Double,Double>();values.put(-profile.width()/2,-other.width()/2);values.put(profile.width()/2,other.width()/2);
        for(var band:own)if(!motor(band.source())){
            int side=zone(band,low,high);
            var peers=own.stream().filter(b->!motor(b.source())&&b.source().kind()==band.source().kind()&&zone(b,low,high)==side).toList();
            var mates=target.stream().filter(b->!motor(b.source())&&b.source().kind()==band.source().kind()&&zone(b,otherLow,otherHigh)==side).toList();
            if(peers.size()==mates.size()&&!mates.isEmpty()){
                var mate=mates.get(peers.indexOf(band));values.put(band.left(),mate.left());values.put(band.right(),mate.right());
            }
        }
        boolean twoWay=count(own,CrossSection.Flow.FORWARD)>0&&count(own,CrossSection.Flow.REVERSE)>0;
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            var lanes=new ArrayList<>(own.stream().filter(b->motor(b.source())&&b.flow()==flow).toList());
            var mates=new ArrayList<>(target.stream().filter(b->motor(b.source())&&b.flow()==flow).toList());
            if(lanes.isEmpty())continue;
            boolean right=twoWay?lanes.stream().mapToDouble(Band::center).average().orElse(0)>0:flow==CrossSection.Flow.FORWARD;
            if(!right){Collections.reverse(lanes);Collections.reverse(mates);}
            for(int i=0;i<lanes.size();i++){
                var lane=lanes.get(i);var mate=mates.get(Math.min(i,mates.size()-1));
                if(i<mates.size()){values.put(lane.left(),mate.left());values.put(lane.right(),mate.right());}
                else {double edge=right?mate.right():mate.left();values.put(lane.left(),edge);values.put(lane.right(),edge);}
            }
        }
        // Preserve the actual neighbour's divider/base mapping. Nominal offsets
        // alone would shift an already aligned auxiliary-lane section twice.
        var points=new ArrayList<RoadRibbon.Lateral>();double previous=-Double.MAX_VALUE;
        for(var value:values.entrySet()){
            double x=(backwards?-1:1)*at(shared,(backwards?-1:1)*value.getValue());
            if(x<previous-1e-7)return List.of(); // Crossed feature orders require a real junction.
            points.add(new RoadRibbon.Lateral(value.getKey(),x));previous=x;
        }
        return List.copyOf(points);
    }
    private static double interpolate(List<RoadRibbon.Lateral> points,double x){
        for(int i=1;i<points.size();i++){
            var b=points.get(i);if(x>b.from())continue;var a=points.get(i-1);
            return a.to()+(b.to()-a.to())*(x-a.from())/(b.from()-a.from());
        }
        return points.get(points.size()-1).to();
    }
    public static RoadRibbon apply(RoadRibbon path,RoadGraph.Segment road,Function<UUID,List<RoadGraph.Segment>> incident){
        if(!adaptable(road))return path;
        var left=end(road,true,incident);var right=end(road,false,incident);
        double total=path.length()+left.distance()+right.distance();var joins=new ArrayList<Join>();
        for(boolean start:new boolean[]{true,false}){
            var end=start?left:right;if(end.other()==null)continue;
            var points=mapping(road.edge().profile(),end.other(),end.reverse(),end.mappedOther());if(points.isEmpty())continue;
            double change=points.stream().mapToDouble(p->Math.abs(p.to()-p.from())).max().orElse(0);
            double reach=Math.min(total*.49,Math.max(16,change*8));
            if(reach>end.distance()+1e-7)joins.add(new Join(start,end.distance(),reach,points));
        }
        if(joins.isEmpty())return path;
        var ticks=new TreeSet<Double>();for(var row:path.stations())ticks.add(row.length());
        double lo=path.stations().get(0).length(),hi=path.length();
        for(var join:joins){
            double end=join.reach()-join.distance();
            for(double d=0;d<Math.min(hi-lo,end);d+=1)ticks.add(join.start()?lo+d:hi-d);
            if(end>0&&end<hi-lo)ticks.add(join.start()?lo+end:hi-end);
        }
        var rows=new ArrayList<RoadRibbon.Station>();double half=road.edge().profile().width()/2;
        for(double d:ticks){
            var row=path.station(d);var knots=new TreeSet<Double>();knots.add(-half);knots.add(half);
            for(var join:joins)for(var p:join.points())knots.add(p.from());
            if(row.widening()!=null)for(var p:row.widening().lateral())knots.add(p.from());
            var mapped=new ArrayList<RoadRibbon.Lateral>();
            for(double lateral:knots){
                double base=at(row,lateral),value=base;
                for(var join:joins){
                    double distance=join.distance()+(join.start()?d-lo:hi-d);
                    double f=Math.max(0,1-distance/join.reach());f=f*f*(3-2*f);
                    value+=(interpolate(join.points(),lateral)-base)*f;
                }
                mapped.add(new RoadRibbon.Lateral(lateral,value));
            }
            double width=mapped.get(mapped.size()-1).to()-mapped.get(0).to();
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),d,width/(2*half),
                    new RoadRibbon.Widening(-half,half,0,0,1,mapped),row.crossGrade()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    /** Include nearby automatic fragments when an endpoint profile changes or is removed. */
    public static Set<UUID> dependents(RoadGraph.Segment changed,Function<UUID,List<RoadGraph.Segment>> incident){
        if(!adaptable(changed))return Set.of();
        var result=new LinkedHashSet<UUID>();boolean unequal=false;
        for(var side:new boolean[]{true,false}){
            var end=end(changed,side,incident);result.addAll(end.sections());
            if(end.other()!=null){
                unequal|=count(bands(changed.edge().profile(),false),CrossSection.Flow.FORWARD)!=count(bands(end.other(),end.reverse()),CrossSection.Flow.FORWARD)
                        ||count(bands(changed.edge().profile(),false),CrossSection.Flow.REVERSE)!=count(bands(end.other(),end.reverse()),CrossSection.Flow.REVERSE);
            }
        }
        // Include the longer side's own continuation, not just its first work section.
        if(unequal){
            var seeds=new ArrayList<>(result);
            for(var id:seeds)for(var node:List.of(changed.start(),changed.end()))for(var candidate:incident.apply(node.id()))
                if(candidate.edge().id().equals(id))for(boolean start:new boolean[]{true,false})result.addAll(end(candidate,start,incident).sections());
        }
        return unequal?Set.copyOf(result):Set.of();
    }
    private SectionTransitions(){}
}
