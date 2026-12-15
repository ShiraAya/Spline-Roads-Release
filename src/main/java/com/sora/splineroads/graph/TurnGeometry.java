package com.sora.splineroads.graph;

import java.util.*;

/** Cross-sections of a channelized corner, measured on the two connected road ribbons. */
final class TurnGeometry {
    record Side(int sign, double edge, LaneTapers.Lane lane, List<CrossSection.Band> verge, double edgeStripe) {
        double width(CrossSection.Kind kind){return verge.stream().filter(b->b.kind()==kind).mapToDouble(CrossSection.Band::width).sum();}
    }
    final int source, target, outside;
    final Side entry, exit;
    final double departure, arrival, lead;
    final RoadRibbon ribbon;
    final Point3 corner;
    final int bendStart;
    private static final double LEAD=18;

    static double reach(RoadJunctions.Hub hub, RoadJunctions.Arm a, RoadJunctions.Arm b){
        return Math.max(hub.cuts().get(a.segment().edge().id()),hub.cuts().get(b.segment().edge().id()))+42;
    }

    static RoadRibbon.Station at(List<RoadJunctions.Arm> chain,double meters){
        for(var arm:chain){
            if(meters<=arm.ribbon().length()+1e-6)return arm.portal(meters);
            meters-=arm.ribbon().length();
        }
        throw new IllegalArgumentException("路口接路过短，请延长接入道路");
    }
    private static Side side(RoadJunctions.Arm arm,RoadJunctions.Arm toward,boolean incoming){
        var row=arm.portal(0);
        int sign=row.rightX()*toward.x()+row.rightZ()*toward.z()>0?1:-1;
        var profile=arm.segment().edge().profile();var bands=new ArrayList<>(profile.bands());
        if(sign<0)Collections.reverse(bands);
        int last=-1;
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.MOTOR||bands.get(i).kind()==CrossSection.Kind.BUS)last=i;
        var verge=List.copyOf(bands.subList(last+1,bands.size()));
        double edge=sign*(profile.width()/2-verge.stream().mapToDouble(CrossSection.Band::width).sum());
        var flow=arm.starts()==incoming?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        var lane=LaneTapers.lanes(profile).stream().filter(l->l.flow().permits(flow))
                .min(Comparator.comparingDouble(l->Math.abs(l.center()-edge))).orElseThrow();
        var edgeLine=RoadPaint.lines(profile).stream().filter(line->Math.abs(line.x()-edge)<.6)
                .min(Comparator.comparingDouble(line->Math.abs(line.x()-edge))).orElse(null);
        double stripe=Double.NaN;
        if(edgeLine!=null&&profile.markings().getOrDefault(edgeLine.key(),edgeLine.standard()).pattern()!=RoadPaint.Pattern.NONE)
            stripe=sign*(edgeLine.x()-edge);
        return new Side(sign,edge,lane,verge,stripe);
    }
    static double seam(List<RoadJunctions.Arm> chain,UUID id){
        double distance=0;
        for(var arm:chain){
            distance+=arm.ribbon().length();
            if((arm.starts()?arm.segment().end():arm.segment().start()).id().equals(id))return distance;
        }
        throw new IllegalArgumentException("独立转向连接节点已改变");
    }
    TurnGeometry(RoadJunctions.Hub hub,List<List<RoadJunctions.Arm>> chains,int from,int to,List<RoadGraph.Segment> old){
        source=from;target=to;
        var a=chains.get(from);var b=chains.get(to);
        var first=a.get(0);var second=b.get(0);
        entry=side(first,second,true);exit=side(second,first,false);
        departure=old.isEmpty()?reach(hub,first,second)+LEAD:seam(a,old.get(0).start().socket().hostNode());
        arrival=old.isEmpty()?reach(hub,first,second):seam(b,old.get(old.size()-1).end().socket().hostNode());
        if(a.stream().mapToDouble(r->r.ribbon().length()).sum()<departure+1 ||
           b.stream().mapToDouble(r->r.ribbon().length()).sum()<arrival+1)
            throw new IllegalArgumentException("独立转向接路过短，请延长相邻道路");
        outside=entry.sign()*(first.starts()?-1:1);
        lead=Math.min(LEAD,Math.max(0,(departure-hub.cuts().get(first.segment().edge().id()))*.40));
        var centers=new ArrayList<Point3>();var normals=new ArrayList<Point3>();var widths=new ArrayList<Double>();
        int count=Math.max(1,(int)Math.ceil(lead));
        for(int i=0;i<=count;i++){
            double t=i/(double)count;var row=at(a,departure-t*lead);double width=4*smooth(t);
            centers.add(row.at(entry.edge()+entry.sign()*width/2));
            normals.add(new Point3(row.rightX(),0,row.rightZ()).mul(first.starts()?-1:1));widths.add(width);
        }

        var p=centers.get(count);var end=at(b,arrival);
        // The receiving lane's outer boundary meets the original verge at the last row.
        var q=end.at(exit.edge()-exit.sign()*exit.lane().width()/2);
        var f=normals.get(count);var g=new Point3(end.rightX(),0,end.rightZ()).mul(second.starts()?1:-1);
        var incoming=new Point3(f.z(),0,-f.x());var outgoing=new Point3(g.z(),0,-g.x());
        double handle=.40*p.distance(q);
        var c1=p.add(incoming.mul(handle));var c2=q.sub(outgoing.mul(handle));
        var curve=new RoadCurve(p,c1,c2,q);
        int bends=Math.max(24,(int)Math.ceil(p.distance(q)));
        for(int k=1;k<=bends;k++){
            double t=k/(double)bends;var tangent=curve.tangent(t);
            double length=Math.hypot(tangent.x(),tangent.z());
            centers.add(curve.at(t));normals.add(new Point3(-tangent.z()/length,0,tangent.x()/length));
            widths.add(4+(exit.lane().width()-4)*smooth(t)+16*t*t*(1-t)*(1-t));
        }
        var rows=new ArrayList<RoadRibbon.Station>();double d=0;
        for(int i=0;i<centers.size();i++){
            if(i>0)d+=centers.get(i).distance(centers.get(i-1));
            rows.add(new RoadRibbon.Station(centers.get(i),normals.get(i).x(),normals.get(i).z(),d,widths.get(i)/5));
        }
        var original=new RoadRibbon(rows);
        var stations=new TreeMap<Double,RoadRibbon.Station>();
        for(var row:rows)stations.put(row.length(),row);
        double mid=original.length()/2;
        for(double delta:new double[]{-3.5,-2,0,2,3.5}){
            double meter=mid+delta;
            stations.put(meter,original.station(meter));
        }
        ribbon=new RoadRibbon(List.copyOf(stations.values()));
        bendStart=ribbon.stations().indexOf(rows.get(count));
        var s=inner(rows.get(count));var e=inner(rows.get(rows.size()-1));
        var delta=e.sub(s);
        double det=incoming.x()*outgoing.z()-incoming.z()*outgoing.x();
        if(Math.abs(det)<.1)throw new IllegalArgumentException("路口转角过小，请调整接路切线");
        double along=(delta.x()*outgoing.z()-delta.z()*outgoing.x())/det;
        corner=s.add(incoming.mul(along)).add(new Point3(0,(e.y()-s.y())*.5,0));
    }
    Point3 inner(RoadRibbon.Station row){return row.at(-outside*2.5);}
    Point3 outer(RoadRibbon.Station row){return row.at(outside*2.5);}
    static double smooth(double t){return t*t*(3-2*t);}
    static Point3 offset(RoadRibbon.Station row,Point3 base,double x,double y){
        return new Point3(base.x()+row.rightX()*x,base.y()+y,base.z()+row.rightZ()*x);
    }
}
