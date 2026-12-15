package com.sora.splineroads.graph;

import java.util.*;

/** A channelized nearside turn links two outer motor lanes, bypassing the signalized center. */
public final class SlipTurns {
    public record Choice(UUID from,UUID to,String label){}
    public static List<Choice> choices(RoadJunctions.Hub hub,List<RoadGraph.Segment> roads,boolean left){
        if(hub.node().oneSide()||roads.size()!=3&&roads.size()!=4)return List.of();
        var arms=roads.stream().map(s->RoadJunctions.Arm.at(s,hub.node())).toList();
        var result=new ArrayList<Choice>();
        for(var a:arms)for(var b:arms){
            if(a==b)continue;
            double dot=a.x()*b.x()+a.z()*b.z(),cross=a.z()*b.x()-a.x()*b.z();
            if(Math.abs(dot)>.5+1e-6||(left?-cross:cross)<.5)continue;
            var source=lanes(a,true);var target=lanes(b,false);
            if(source.isEmpty()||target.size()<2)continue;
            result.add(new Choice(a.segment().edge().id(),b.segment().edge().id(),direction(a)+" → "+direction(b)));
        }
        result.sort(Comparator.comparing(Choice::label));return result;
    }
    private static String direction(RoadJunctions.Arm a){
        String[] names={"东","东南","南","西南","西","西北","北","东北"};
        return names[Math.floorMod((int)Math.round(Math.atan2(a.z(),a.x())/(Math.PI/4)),8)];
    }
    private static List<LaneTapers.Lane> lanes(RoadJunctions.Arm arm,boolean arrivingAtHub){
        var flow=arrivingAtHub==arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        return LaneTapers.lanes(arm.segment().edge().profile()).stream().filter(l->l.flow().permits(flow)).toList();
    }
    public static List<RoadGraph.Segment> plan(RoadJunctions.Hub hub,List<RoadGraph.Segment> roads,Choice choice,boolean left,UUID owner){
        return plan(hub,roads,choice,left,owner,node->List.of(),new LinkedHashMap<>());
    }
    static List<RoadJunctions.Arm> chain(RoadJunctions.Arm first,double target,java.util.function.Function<UUID,List<RoadGraph.Segment>> incident){
        var result=new ArrayList<RoadJunctions.Arm>();var used=new HashSet<UUID>();double available=0;
        var group=first.segment().edge().form();
        var arm=first;
        while(used.add(arm.segment().edge().id())){
            result.add(arm);available+=arm.ribbon().length();
            var road=arm.segment();var seam=arm.starts()?road.end():road.start();
            var arms=incident.apply(seam.id());if(arms.size()!=2||seam.socket()!=null)break;
            var next=arms.get(0).edge().id().equals(road.edge().id())?arms.get(1):arms.get(0);
            var continuation=next.edge().form();
            boolean sameGroup=group!=null&&continuation!=null&&continuation.group().equals(group.group())&&continuation.kind()==RoadForm.Kind.CLASSIC_ARM;
            if(available>=target&&!sameGroup||continuation!=null&&!sameGroup)break;
            if(!next.edge().alignment().equals(first.segment().edge().alignment())||!sameGroup&&!next.edge().profile().sameBaseAs(road.edge().profile()))break;
            arm=RoadJunctions.Arm.at(next,seam);
        }
        return result;
    }
    public static List<RoadGraph.Segment> plan(RoadJunctions.Hub hub,List<RoadGraph.Segment> roads,Choice choice,boolean left,UUID owner,
            java.util.function.Function<UUID,List<RoadGraph.Segment>> incident,Map<UUID,RoadGraph.Segment> hosts){
        return plan(hub,roads,choice,left,owner,incident,hosts,flatTerrain(),List.of());
    }
    @FunctionalInterface
    public interface Ground { double top(double x,double z,double roadHeight); }
    public static Ground flatTerrain(){return (x,z,h)->h;}
    public static List<RoadGraph.Segment> plan(RoadJunctions.Hub hub,List<RoadGraph.Segment> roads,Choice choice,boolean left,UUID owner,
            java.util.function.Function<UUID,List<RoadGraph.Segment>> incident,Map<UUID,RoadGraph.Segment> hosts,Ground terrain){
        return plan(hub,roads,choice,left,owner,incident,hosts,terrain,List.of());
    }
    public static List<RoadGraph.Segment> plan(RoadJunctions.Hub hub,List<RoadGraph.Segment> roads,Choice choice,boolean left,UUID owner,
            java.util.function.Function<UUID,List<RoadGraph.Segment>> incident,Map<UUID,RoadGraph.Segment> hosts,Ground terrain,List<RoadGraph.Segment> previous){
        if(choices(hub,roads,left).stream().noneMatch(c->c.from().equals(choice.from())&&c.to().equals(choice.to())))
            throw new IllegalArgumentException("请选择三向或四向路口的近侧转向");
        var approaches=roads.stream().map(s->RoadJunctions.Arm.at(s,hub.node())).toList();
        var from=approaches.stream().filter(a->a.segment().edge().id().equals(choice.from())).findFirst().orElseThrow();
        var to=approaches.stream().filter(a->a.segment().edge().id().equals(choice.to())).findFirst().orElseThrow();
        double reach=TurnGeometry.reach(hub,from,to)+20;
        var chains=new ArrayList<List<RoadJunctions.Arm>>();
        for(var arm:approaches){
            var road=arm.segment();double cut=hub.cuts().get(road.edge().id());
            double crossing=JunctionMarkings.crossingEnd(road,arm.starts(),cut);
            double stop=JunctionMarkings.stopDistance(road,arm.starts(),cut);
            double required=Math.max(crossing+1.5,RoadPaint.approachEnd(stop));
            chains.add(chain(arm,arm==from||arm==to?Math.max(reach,required):required,incident));
        }
        if(previous.isEmpty()&&approaches.stream().anyMatch(a->a.segment().edge().form()!=null&&a.segment().edge().form().classic()))
            throw new IllegalArgumentException("已有独立转向的信息不完整，请重新选择路口");
        var result=NativeTurn.plan(hub,chains,choice,left,owner,terrain,previous,incident);
        for(var turn:previous)hosts.put(turn.edge().id(),turn);
        for(var chain:chains)for(var arm:chain)hosts.put(arm.segment().edge().id(),arm.segment());
        return result;
    }
    /** The auxiliary lane opens from the outer edge, reaches five metres on the bend and returns to the receiving lane width. */
    static RoadRibbon flared(RoadRibbon path,boolean left){
        var result=new ArrayList<RoadRibbon.Station>();var points=new TreeSet<Double>();double length=path.length();
        for(var st:path.stations())points.add(st.length());
        for(int i=1;i<length;i++)points.add((double)i);
        for(double at:points){
            var s=path.station(at);double t=at/length,opening=Math.min(1,at/Math.min(16,length*.3));
            opening*=opening*(3-2*opening);
            double bend=16*t*t*(1-t)*(1-t),width=(.12+3.88*opening)+bend;
            double shift=(left?-1:1)*1.9*opening*(1-t)*(1-t);
            result.add(new RoadRibbon.Station(s.at(shift),s.rightX(),s.rightZ(),at,width/5));
        }
        return new RoadRibbon(result,path.cycleSpans(),path.curbRamps());
    }
    private SlipTurns(){}
}
