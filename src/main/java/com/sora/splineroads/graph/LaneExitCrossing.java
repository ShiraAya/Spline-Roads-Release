package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** A departure cannot acquire an at-grade junction by cutting across a neighbouring through lane. */
public final class LaneExitCrossing {
    public static final class Conflict extends IllegalArgumentException {
        public final Point3 at;
        Conflict(Point3 p,String lane){
            super(String.format(Locale.ROOT,"匝道横穿直行车道 %s（%.2f, %.2f, %.2f），请调整走向或高度",lane,p.x(),p.y(),p.z()));
            at=p;
        }
    }
    private static final double EPS=1e-7;
    private record Host(RoadGraph.Segment road,LaneTapers.Lane source){}
    private static LaneTapers.Lane startLane(RoadGraph.Segment host,Point3 anchor){
        var path=host.ribbon();var frame=path.station(Gantries.project(path,anchor));
        double dx=anchor.x()-frame.center().x(),dz=anchor.z()-frame.center().z();
        double normal=frame.rightX()*frame.rightX()+frame.rightZ()*frame.rightZ();if(normal<1e-12)return null;
        double offset=(dx*frame.rightX()+dz*frame.rightZ())/normal;
        if(Math.abs(dx*frame.rightZ()-dz*frame.rightX())/Math.sqrt(normal)>.06)return null;
        for(var lane:LaneTapers.lanes(host.edge().profile())){
            var a=frame.at(lane.center()-lane.width()/2).sub(frame.center());
            var b=frame.at(lane.center()+lane.width()/2).sub(frame.center());
            double left=(a.x()*frame.rightX()+a.z()*frame.rightZ())/normal,right=(b.x()*frame.rightX()+b.z()*frame.rightZ())/normal;
            if(offset>Math.min(left,right)+EPS&&offset<Math.max(left,right)-EPS && Math.abs(anchor.y()-frame.center().y()-offset*frame.crossGrade()-lane.height())<=.06)return lane;
        }
        return null;
    }
    public static void check(List<RoadGraph.Segment> route,Collection<RoadGraph.Segment> near,Function<UUID,List<RoadGraph.Segment>> incident){
        check(route,near,incident,false,null);
    }
    public static void check(List<RoadGraph.Segment> route,Collection<RoadGraph.Segment> near,Function<UUID,List<RoadGraph.Segment>> incident,boolean arrival,LaneJunctions.Choice choice){
        if (ForceBuild.enabled()) return;
        if(route.isEmpty()||near.isEmpty()||!route.get(0).edge().rail().sources().isEmpty())return;
        var first=arrival?route.get(route.size()-1):route.get(0);var anchor=arrival?first.end():first.start();
        if(!first.edge().laneConnector()&&anchor.socket()==null)return;
        var hosts=new ArrayDeque<Host>();var seen=new HashSet<UUID>();
        for(var host:near){
            if(host.edge().id().equals(first.edge().id())||!host.edge().rail().sources().isEmpty()||
                host.start().id().equals(anchor.id())||host.end().id().equals(anchor.id()))continue;
            LaneTapers.Lane lane;
            if(choice!=null){
                if(!host.edge().id().equals(choice.road()))continue;
                lane=LaneJunctions.find(anchor,List.of(host),choice).lane();
            }else lane=startLane(host,anchor.position());
            if(lane!=null&&seen.add(host.edge().id()))hosts.add(new Host(host,lane));
        }
        if(hosts.isEmpty())return;
        double[] bounds={Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(var branch:route)for(var p:List.of(branch.start().position(),branch.edge().out(),branch.edge().in(),branch.end().position())){
            bounds[0]=Math.min(bounds[0],p.x());bounds[1]=Math.max(bounds[1],p.x());bounds[2]=Math.min(bounds[2],p.z());bounds[3]=Math.max(bounds[3],p.z());
        }
        while(!hosts.isEmpty()){
            var h=hosts.remove();var host=h.road;var path=host.ribbon();
            var lanes=LaneTapers.lanes(host.edge().profile());
            for(var other:lanes)if(!other.id().equals(h.source.id())){
                for(var branch:route)checkLane(host,path,other,branch);
            }
            for(var node:List.of(host.start(),host.end())){
                var p=node.position();double pad=host.edge().profile().width()/2;
                if(p.x()<bounds[0]-pad||p.x()>bounds[1]+pad||p.z()<bounds[2]-pad||p.z()>bounds[3]+pad)continue;
                var adjacent=incident.apply(node.id());if(adjacent.size()!=2)continue;
                var next=adjacent.get(0).edge().id().equals(host.edge().id())?adjacent.get(1):adjacent.get(0);
                if(seen.contains(next.edge().id()))continue;
                boolean flipped=host.start().id().equals(node.id())==next.start().id().equals(node.id());
                for(var candidate:LaneTapers.lanes(next.edge().profile())){
                    if((candidate.flow()==h.source.flow())==flipped||Math.abs(candidate.center()-(flipped?-h.source.center():h.source.center()))>.01)continue;
                    seen.add(next.edge().id());hosts.add(new Host(next,candidate));break;
                }
            }
        }
    }
    private static void checkLane(RoadGraph.Segment host,RoadRibbon hostPath,LaneTapers.Lane lane,RoadGraph.Segment branch){
        var branchPath=branch.ribbon();var source=branchPath.stations();var through=hostPath.stations();
        for(int i=1;i<source.size();i++){
            var a=source.get(i-1);var b=source.get(i);var p=a.center();var q=b.center();double dx=q.x()-p.x(),dz=q.z()-p.z();
            for(int j=1;j<through.size();j++){
                var c=through.get(j-1);var d=through.get(j);var e=c.at(lane.center());var f=d.at(lane.center());
                double hx=f.x()-e.x(),hz=f.z()-e.z(),det=dx*hz-dz*hx;if(Math.abs(det)<EPS)continue;
                double ex=e.x()-p.x(),ez=e.z()-p.z(),t=(ex*hz-ez*hx)/det,u=(ex*dz-ez*dx)/det;
                if(t < -EPS || t>1+EPS || u < -EPS || u>1+EPS)continue;
                var hostStrip=strip(c,d,lane.center()-lane.width()/2,lane.center()+lane.width()/2,lane.height(),host.edge().clearance());
                var ramp=RoadEnvelope.decks(new RoadRibbon(List.of(a,b)),branch.edge().profile(),branch.edge().clearance());
                for(var top:ramp)for(var base:hostStrip)if(RoadEnvelope.check(top,base)!=null){
                    var cross=e.mix(f,Math.max(0,Math.min(1,u)));
                    throw new Conflict(new Point3(cross.x(),cross.y()+lane.height(),cross.z()),lane.id());
                }
            }
        }
    }
    private static List<RoadEnvelope.Deck> strip(RoadRibbon.Station a,RoadRibbon.Station b,double left,double right,double y,double clearance){
        var p=RoadFixtures.offset(a.at(left),0,y,0);var q=RoadFixtures.offset(a.at(right),0,y,0);
        var r=RoadFixtures.offset(b.at(right),0,y,0);var s=RoadFixtures.offset(b.at(left),0,y,0);
        return List.of(new RoadEnvelope.Deck(p,q,r,clearance,0),new RoadEnvelope.Deck(p,r,s,clearance,0));
    }
    private LaneExitCrossing(){}
}
