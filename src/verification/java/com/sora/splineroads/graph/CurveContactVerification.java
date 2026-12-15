package com.sora.splineroads.graph;

import java.util.*;

final class CurveContactVerification {
    private static final UUID OWNER=new UUID(0,1);
    private static RoadGraph.Node node(Point3 p){return new RoadGraph.Node(UUID.randomUUID(),p);}
    private static RoadGraph.Segment part(RoadGraph.Node a,RoadGraph.Node b,RoadCurve c,UUID alignment){
        var edge=new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5);
        return new RoadGraph.Segment(a,b,alignment==null?edge:edge.withAlignment(alignment));
    }
    private static RoadGraph.Segment line(Point3 p,Point3 q,boolean reverse){
        var c=RoadCurve.line(reverse?q:p,reverse?p:q);
        return part(node(c.start()),node(c.end()),c,null);
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static int run(){
        var curve=new RoadCurve(new Point3(-70,42,20),new Point3(-27,42,-41),new Point3(30,42,-29),new Point3(67,42,25));
        var split=curve.split(.49);
        var joint=new RoadGraph.Node(UUID.randomUUID(),split.first().end(),Map.of(),null,TrafficSignals.NONE,true);
        var first=part(node(curve.start()),joint,split.first(),null);
        var second=part(joint,node(curve.end()),split.second(),first.edge().alignment());
        var host=List.of(first,second);
        int cases=0;
        for(int side:new int[]{-1,1})for(boolean reverse:new boolean[]{false,true})for(double t:new double[]{.28,.48,.503,.743}){
            var p=curve.at(t);var f=curve.tangent(t);var out=f.left().mul(side/Math.hypot(f.x(),f.z()));
            var far=p.add(out.mul(47));
            var branch=line(p,far,reverse);
            var plan=RoadJunctions.connect(branch,host,!reverse,reverse);
            boolean seam=Math.abs(t-.49)<.02;
            require(plan.junctions().size()==1,"expected one endpoint contact on cubic");
            var n=plan.junctions().get(0);
            require(seam?n.id().equals(joint.id()):n.position().distance(p)<1e-6,"wrong cubic station or work seam");
            require(seam==plan.before().isEmpty(),"eligible work seam must keep both original host segments");
            var connected=new ArrayList<>(plan.after());
            for(var arm:host)if(!plan.before().contains(arm))connected.add(arm);
            var arms=connected.stream().filter(s->s.start().id().equals(n.id())||s.end().id().equals(n.id())).toList();
            require(arms.size()==3&&RoadJunctions.hub(n,arms)!=null,"cubic contact left a short stub or missing hub");
            if(!seam){
                var exact=RoadJunctions.connect(branch,host,false,false);
                require(exact.junctions().size()==1&&exact.junctions().get(0).position().distance(p)<1e-6,"cubic endpoint missed by sampled chords");
            }else{
                var crossing=line(p.sub(out.mul(45)),far,reverse);
                var complete=RoadJunctions.connect(crossing,host);
                require(complete.junctions().equals(List.of(joint))&&complete.before().isEmpty()&&complete.after().size()==2,"through crossing left a duplicate work seam");
                connected=new ArrayList<>(host);connected.addAll(complete.after());
                require(RoadJunctions.hub(joint,connected)!=null,"work seam cannot form four arms");
                var sections=RoadJunctions.workSections(branch,24,true,host);
                var end=reverse?sections.get(sections.size()-1):sections.get(0);
                var planned=RoadJunctions.connect(end,host,!reverse,reverse);
                require(planned.junctions().equals(List.of(joint)),"route work section missed its terminal contact");
            }
            var up=new Point3(0,6,0);
            require(RoadJunctions.connect(line(p.add(up),far.add(up),reverse),host).junctions().isEmpty(),"separated heights joined");
            require(RoadJunctions.connect(line(p.add(out.mul(12)),far,reverse),host).junctions().isEmpty(),"disjoint branch snapped across the gap");
            cases++;
        }
        return cases;
    }
    private CurveContactVerification(){}
}
