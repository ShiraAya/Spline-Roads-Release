package com.sora.splineroads.graph;

import com.sora.splineroads.graph.RoadGraph.Node;
import com.sora.splineroads.graph.RoadGraph.Segment;
import java.util.*;

/** Keep the authored axes of ordinary straight streets when drawing across work sections. */
final class StraightJunctions {
    private static final double TOL=1e-6;

    static boolean linear(Segment road){
        var e=road.edge();
        if(e.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||e.laneConnector()||e.form()!=null
                ||e.interchange()!=null||!e.rail().sources().isEmpty()||e.toll()!=null||!e.tapers().isEmpty())return false;
        var line=RoadCurve.line(road.start().position(),road.end().position());
        return line.out().distance(e.out())<TOL&&line.in().distance(e.in())<TOL;
    }

    private static double cross(Point3 a,Point3 b){return a.x()*b.z()-a.z()*b.x();}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}

    /** A terminal can stop on the near pavement edge (including its raised walk).
     * Continue the branch along its own bearing only as far as the host centreline.
     * Projecting the branch perpendicularly onto a skew street rotates the branch. */
    static Point3 terminal(Segment host,Segment branch,Node end,List<Segment> peers,Set<UUID> seams){
        var at=terminal(host,branch,end);
        if(at!=null||seams.isEmpty())return at;
        // At an oblique T the kerb point and the centreline meeting can
        // belong to opposite sides of a work cut. Measure the uncut line.
        var first=host;var last=host;
        var starts=new HashMap<UUID,Segment>();var ends=new HashMap<UUID,Segment>();
        for(var s:peers){
            if(seams.contains(s.start().id()))starts.put(s.start().id(),s);
            if(seams.contains(s.end().id()))ends.put(s.end().id(),s);
        }
        for(Segment s;(s=ends.remove(first.start().id()))!=null&&continuous(s,first);)first=s;
        for(Segment s;(s=starts.remove(last.end().id()))!=null&&continuous(last,s);)last=s;
        return first==last?null:terminal(reframe(host,first.start(),last.end()),branch,end);
    }
    private static Point3 terminal(Segment host,Segment branch,Node end){
        if(!linear(host)||!linear(branch)||host.edge().alignment().equals(branch.edge().alignment()))return null;
        var p=host.start().position();var u=host.end().position().sub(p);
        var tip=end.position();var v=(branch.start().equals(end)?branch.end():branch.start()).position().sub(tip);
        double det=cross(u,v),len=Math.hypot(u.x(),u.z()),half=host.edge().profile().width()/2;
        if(Math.abs(det)<1e-8*len*Math.hypot(v.x(),v.z())||len<TOL)return null;
        var d=tip.sub(p);double foot=dot(d,u)/(len*len);
        if(foot<0||foot>1||Math.abs(d.y()-foot*u.y())>TOL||Math.abs(cross(u,d))>(half+TOL)*len)return null;
        double at=cross(d,v)/det,along=cross(d,u)/det;
        if(at<=0||at>=1||along>=1||Math.abs(cross(u,d.add(v)))<=(half+TOL)*len)return null;
        var meeting=p.add(u.mul(at));
        if(Math.abs(meeting.y()-tip.y()-v.y()*along)>TOL)return null;
        // A grazing approach must have room for both the existing carriageway
        // and the whole new mouth, not just the end of an infinite projected line.
        double reach=(branch.edge().profile().width()*len*Math.hypot(v.x(),v.z())+2*half*Math.abs(dot(u,v)))/(2*Math.abs(det));
        return Math.min(at,1-at)*len>reach+TOL?meeting:null;
    }

    private static boolean plain(Segment road){
        var e=road.edge();
        return linear(road)&&e.gantries().isEmpty()&&e.cycleSpans().isEmpty()&&e.crossings().isEmpty()
                &&e.leftBoundary().ranges().isEmpty()&&e.rightBoundary().ranges().isEmpty();
    }

    private static boolean free(Node n){
        return n.socket()==null&&!n.oneSide()&&n.rules().isEmpty()&&n.mainPort()==null
                &&n.signals().equals(TrafficSignals.NONE)&&n.furniture().isEmpty();
    }

    private static Segment reframe(Segment source,Node a,Node b){
        if(a.equals(source.start())&&b.equals(source.end()))return source;
        var line=RoadCurve.line(a.position(),b.position());
        var moved=source.reshaped(a,b,line.out(),line.in());
        if(a.equals(source.start()))return moved;
        var shift=a.position().sub(source.start().position());
        double sign=Math.signum(dot(source.end().position().sub(source.start().position()),shift));
        double phase=source.edge().paintPhase()+sign*a.position().distance(source.start().position());
        return new Segment(a,b,moved.edge().withPaintPhase(phase));
    }

    /** Dead ends already present on the map deserve the same deck contact as a new branch.
     * Only free terminal nodes may move. Existing junctions, sockets and work cuts stay put. */
    static List<Segment> terminals(Segment host,List<Segment> roads){
        if(!linear(host)||roads.isEmpty())return roads;
        var joined=new HashSet<UUID>();var seen=new HashSet<UUID>();
        for(var road:roads)for(var node:List.of(road.start(),road.end())){
            if(!seen.add(node.id()))joined.add(node.id());
            if(node.socket()!=null)joined.add(node.socket().hostNode());
        }
        var result=new ArrayList<Segment>(roads.size());
        for(var road:roads){
            var a=road.start();var b=road.end();
            if(plain(road))for(var n:List.of(a,b)){
                if(n.curveCut()||joined.contains(n.id())||!free(n))continue;
                var p=terminal(host,road,n);
                if(p==null||p.distance(n.position())<TOL)continue;
                if(n==a)a=n.moved(p);else b=n.moved(p);
            }
            result.add(reframe(road,a,b));
        }
        return result;
    }

    /** Two untouched, collinear pieces of one surveyed work run, with no
     * user-authored transition to drag to a different point along the road. */
    private static boolean continuous(Segment a,Segment b){
        var s=a.edge();var t=b.edge();
        if(!a.end().equals(b.start())||!a.end().curveCut()||!free(a.end())||!plain(a)||!plain(b)
                ||!s.owner().equals(t.owner())||!s.alignment().equals(t.alignment())||!s.profile().equals(t.profile())
                ||s.structure()!=t.structure()||s.clearance()!=t.clearance()||s.terrainWork()!=t.terrainWork()
                ||!s.leftBoundary().equals(t.leftBoundary())||!s.rightBoundary().equals(t.rightBoundary()))return false;
        var p=a.start().position();var q=a.end().position();var r=b.end().position();
        double left=p.distance(q),length=p.distance(r);
        return left<length&&q.distance(p.mix(r,left/length))<TOL;
    }

    /** Repartition straight work runs in place. Their shared section IDs and
     * ports survive, and both original road axes still pass through the hub. */
    static List<Segment> adjust(Segment proposal,List<Segment> roads,Set<UUID> seams){
        var result=terminals(proposal,roads);
        if(!linear(proposal)||seams.isEmpty())return result;
        var starts=new HashMap<UUID,Segment>();var ends=new HashMap<UUID,Segment>();
        var protectedNodes=new HashSet<UUID>();
        for(var s:result){
            starts.put(s.start().id(),s);ends.put(s.end().id(),s);
            for(var n:List.of(s.start(),s.end()))if(n.socket()!=null)protectedNodes.add(n.socket().hostNode());
        }
        var links=new HashSet<UUID>();
        for(var id:seams)if(!protectedNodes.contains(id)&&starts.containsKey(id)&&ends.containsKey(id)
                &&continuous(ends.get(id),starts.get(id)))links.add(id);
        var moved=new HashMap<UUID,Node>();
        for(var first:result)if(!links.contains(first.start().id())&&links.contains(first.end().id())){
            var nodes=new ArrayList<Node>();nodes.add(first.start());nodes.add(first.end());
            for(var s=first;links.contains(s.end().id());){
                s=starts.get(s.end().id());nodes.add(s.end());
            }
            repartition(first,proposal,nodes,moved);
        }
        if(moved.isEmpty())return result;
        return result.stream().map(r->reframe(r,moved.getOrDefault(r.start().id(),r.start()),
                moved.getOrDefault(r.end().id(),r.end()))).toList();
    }

    private static void repartition(Segment first,Segment crossRoad,List<Node> nodes,Map<UUID,Node> moved){
        var p=nodes.get(0).position();var q=nodes.get(nodes.size()-1).position();
        var a=crossRoad.start().position();var u=q.sub(p);var v=crossRoad.end().position().sub(a);
        double det=cross(u,v),len=Math.hypot(u.x(),u.z()),norm=len*Math.hypot(v.x(),v.z());
        if(norm<TOL||Math.abs(det)<1e-8*norm)return;
        double t=cross(a.sub(p),v)/det,s=cross(a.sub(p),u)/det;
        if(t<=0||t>=1||s< -1e-8||s>1+1e-8||Math.abs(p.y()+t*u.y()-a.y()-s*v.y())>TOL)return;
        // Exact longitudinal extent of the overlap of the two projected strips.
        double radius=(crossRoad.edge().profile().width()*norm+first.edge().profile().width()*Math.abs(dot(u,v)))/(2*Math.abs(det));
        if(Math.min(t,1-t)*len<=radius+TOL)return;
        int lo=-1,hi=-1,nearest=-1;
        double best=Double.POSITIVE_INFINITY;
        for(int i=1;i<nodes.size()-1;i++){
            double at=dot(nodes.get(i).position().sub(p),u)/len;
            double gap=Math.abs(at-t*len);
            if(gap>radius+.5)continue;
            if(lo<0)lo=i;hi=i;
            if(gap<best){nearest=i;best=gap;}
        }
        if(nearest<0)return;
        double left=dot(nodes.get(lo-1).position().sub(p),u)/(len*len);
        double right=dot(nodes.get(hi+1).position().sub(p),u)/(len*len);
        for(int i=lo;i<=hi;i++){
            double at=i==nearest?t:i<nearest?left+(t-radius/len-left)*(i-lo+1)/(nearest-lo+1)
                    :right-(right-t-radius/len)*(hi-i+1)/(hi-nearest+1);
            var n=nodes.get(i);var station=p.mix(q,at);
            if(station.distance(n.position())>TOL)moved.put(n.id(),n.moved(station));
        }
    }
    private StraightJunctions(){}
}
