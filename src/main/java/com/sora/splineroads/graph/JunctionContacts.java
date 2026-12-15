package com.sora.splineroads.graph;

import java.util.*;

/** Resolve contacts against authored cubics, including continuous work-section seams. */
final class JunctionContacts {
    static double project(RoadCurve curve,Point3 point,double t,double low,double high){
        for(int i=0;i<8;i++){
            var at=curve.at(t);var tangent=curve.tangent(t);
            double norm=tangent.x()*tangent.x()+tangent.z()*tangent.z();
            if(norm<1e-16)break;
            double step=((point.x()-at.x())*tangent.x()+(point.z()-at.z())*tangent.z())/norm;
            double next=Math.max(low,Math.min(high,t+step));
            if(Math.abs(next-t)<1e-13)break;
            t=next;
        }
        return t;
    }
    static double endpointParameter(Point3 point,RoadCurve curve,List<RoadCurve.Sample> samples){
        // Each sampled cubic is within .0125 m of its chord. The final acceptance is on the 3-D cubic.
        for(int i=1;i<samples.size();i++){
            var first=samples.get(i-1);var last=samples.get(i);var a=first.at();var b=last.at();
            if(point.x()<Math.min(a.x(),b.x())-.013||point.x()>Math.max(a.x(),b.x())+.013
                    ||point.z()<Math.min(a.z(),b.z())-.013||point.z()>Math.max(a.z(),b.z())+.013)continue;
            var delta=b.sub(a);double norm=delta.x()*delta.x()+delta.z()*delta.z();
            if(norm<1e-16)continue;
            double fraction=((point.x()-a.x())*delta.x()+(point.z()-a.z())*delta.z())/norm;
            double t=project(curve,point,first.t()+(last.t()-first.t())*Math.max(0,Math.min(1,fraction)),first.t(),last.t());
            if(curve.at(t).distance(point)<1e-5)return t;
        }
        return Double.NaN;
    }
    static Set<UUID> workSeams(Collection<RoadGraph.Segment> roads){
        if(roads.size()<2)return Set.of();
        var incident=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var r:roads)for(var n:List.of(r.start(),r.end()))incident.computeIfAbsent(n.id(),k->new ArrayList<>(2)).add(r);
        var seams=new HashSet<UUID>();
        for(var entry:incident.entrySet()){
            var arms=entry.getValue();if(arms.size()!=2)continue;
            var a=arms.get(0);var b=arms.get(1);var id=entry.getKey();
            if(!a.edge().alignment().equals(b.edge().alignment())||!ordinary(a)||!ordinary(b))continue;
            boolean start=a.start().id().equals(id);var node=start?a.start():a.end();
            if(node.oneSide()||node.socket()!=null)continue;
            var u=a.curve().tangent(start?0:1).mul(start?1:-1);
            boolean otherStart=b.start().id().equals(id);
            var v=b.curve().tangent(otherStart?0:1).mul(otherStart?1:-1);
            double norm=Math.hypot(u.x(),u.z())*Math.hypot(v.x(),v.z());
            if(norm>1e-8&&u.x()*v.x()+u.z()*v.z()<-.98*norm)seams.add(id);
        }
        return seams;
    }
    private static boolean ordinary(RoadGraph.Segment road){
        var e=road.edge();
        return e.profile().roadClass()==CrossSection.RoadClass.ORDINARY&&e.rail().sources().isEmpty()&&e.toll()==null&&e.form()==null&&e.interchange()==null;
    }
    static RoadGraph.Node nearbySeam(RoadGraph.Segment host,double t,Point3 point,double halfWidth,Set<UUID> seams){
        if(seams.isEmpty())return null;
        RoadGraph.Node best=null;double limit=halfWidth;
        for(boolean start:new boolean[]{true,false}){
            var node=start?host.start():host.end();
            if(!seams.contains(node.id())||node.position().distance(point)>=limit)continue;
            var split=host.curve().split(t);var part=start?split.first():split.second();
            double along=part.start().distance(part.out())+part.out().distance(part.in())+part.in().distance(part.end());
            if(along<limit){best=node;limit=along;}
        }
        return best;
    }
    private JunctionContacts(){}
}
