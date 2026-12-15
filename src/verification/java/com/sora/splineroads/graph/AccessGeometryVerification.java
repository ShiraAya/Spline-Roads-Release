package com.sora.splineroads.graph;

import java.util.*;

/** Drawn access retains the user's curve and creates a real, clearance-safe opening in the receiving road. */
final class AccessGeometryVerification {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static void scenario(boolean reverseHost,boolean targetStarts,double side,double grade,boolean below){
        var a=DrawnAccessVerification.node(-130,50-130*grade,0);
        var b=DrawnAccessVerification.node(305,50+305*grade,0);
        var host=DrawnAccessVerification.road(reverseHost?b:a,reverseHost?a:b,
                DrawnAccessVerification.profile("o6_green"),RoadGraph.Structure.GROUND);
        var p=DrawnAccessVerification.profile("o2_yellow");
        var seam=DrawnAccessVerification.node(135,50+135*grade+(below?-12:12),side);
        var far=DrawnAccessVerification.node(197,seam.position().y()+62*grade,side);
        var target=DrawnAccessVerification.road(targetStarts?seam:far,targetStarts?far:seam,p,
                below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
        double station=host.ribbon().length()*(reverseHost?305:130)/435;
        var landing=DrawnAccess.landing(host,station,p,reverseHost!=!targetStarts);
        var ground=new RoadGraph.Node(UUID.randomUUID(),landing);
        var out=landing.add(new Point3(48,48*grade,0));
        var in=seam.position().sub(new Point3(48,48*grade,0));
        var curve=new RoadCurve(landing,out,in,seam.position());
        if(!targetStarts)curve=new RoadCurve(curve.end(),curve.in(),curve.out(),curve.start());
        var drawn=DrawnAccessVerification.road(targetStarts?ground:seam,targetStarts?seam:ground,curve,p,RoadGraph.Structure.AUTO);
        var roads=DrawnAccess.plan(List.of(host),host,station,target,seam.id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var link=DrawnAccessVerification.link(roads);var path=link.ribbon();
        check(link.curve().equals(drawn.curve()),"drawn access was replaced by the old automatic route");
        check((targetStarts?link.end():link.start()).equals(seam),"access seam lost the selected target node");
        var at=path.station(targetStarts?path.length():0);
        check(at.center().distance(seam.position())<1e-6&&Math.abs(at.widthScale()-1)<1e-6,"full native section does not reach the selected end");
        var tangent=curve.tangent(targetStarts?1:0);var bearing=target.curve().tangent(targetStarts?0:1);
        double tl=tangent.distance(new Point3(0,0,0)),bl=bearing.distance(new Point3(0,0,0));
        check(tangent.mul(1/tl).distance(bearing.mul(1/bl))<1e-6,"drawn endpoint tangent changed");
        var lanes=LaneTapers.lanes(link.edge().profile());
        check(lanes.size()==2&&lanes.stream().map(LaneTapers.Lane::flow).distinct().count()==2,"access direction count changed");
        var linkDecks=DrawnAccessVerification.decks(link);
        check(!linkDecks.isEmpty(),"native ACCESS_LINK has no pavement");
        for(var receiving:roads)if(receiving.edge().form()==null||receiving.edge().form().kind()!=RoadForm.Kind.ACCESS_LINK)
            for(var upper:DrawnAccessVerification.decks(receiving))for(var lower:linkDecks){
                var collision=RoadEnvelope.check(upper,lower);
                check(collision==null,"receiving road did not open around the drawn access: side="+side+", below="+below+", "+collision);
            }
        var targetDecks=DrawnAccessVerification.decks(target);
        for(var l:linkDecks)for(var t:targetDecks){
            var overlap=RoadEnvelope.overlap(l,t);
            check(!RoadEnvelope.hasArea(overlap)||overlap.stream().allMatch(v->v.distance(seam.position())<p.width()/2+.2),
                    "drawn access folds into the existing target road beyond its common endpoint");
        }
        var saved=RoadForm.decode(link.edge().form().encode());
        var restored=saved.ribbon(link.start().position(),p.width());
        for(double f:new double[]{0,.2,.5,.8,1})check(path.station(f*path.length()).center().distance(restored.station(f*restored.length()).center())<1e-7,
                "saved access alignment changed");
    }
    private static void mouthCurbClearance(boolean below){
        var host=DrawnAccessVerification.road(DrawnAccessVerification.node(0,40,0),DrawnAccessVerification.node(305,40,0),
                DrawnAccessVerification.profile("o6_green"),RoadGraph.Structure.GROUND);
        var port=DrawnAccessVerification.node(220,below?30:50,26);
        var target=DrawnAccessVerification.road(port,DrawnAccessVerification.node(275,port.position().y(),26),
                DrawnAccessVerification.profile("o2_yellow"),below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
        var ground=new RoadGraph.Node(UUID.randomUUID(),DrawnAccess.landing(host,130,target.edge().profile(),false));
        var c=new RoadCurve(ground.position(),ground.position().add(new Point3(35,0,0)),port.position().sub(new Point3(35,0,0)),port.position());
        var drawn=DrawnAccessVerification.road(ground,port,c,target.edge().profile(),RoadGraph.Structure.AUTO);
        var roads=DrawnAccess.plan(List.of(host),host,130,target,port.id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var link=DrawnAccessVerification.link(roads);var row=link.ribbon().station(0);var forward=new Point3(row.rightZ(),0,-row.rightX());
        var index=new com.sora.splineroads.editor.SpatialRoads();
        try{
            for(var r:roads)index.install(r);index.install(target);
            var obstacles=new ArrayList<RoadEnvelope.Deck>();
            for(var r:roads)if(r.edge().alignment().equals(host.edge().alignment())){
                obstacles.addAll(DrawnAccessVerification.decks(r));
                obstacles.addAll(index.fixtures(r.edge().id()).stream().flatMap(p->p.collision().stream()).toList());
                if(r.edge().form()!=null)obstacles.addAll(r.edge().form().fixtureContacts(r.start().position()));
            }
            for(double along:new double[]{-.1,0,.1})for(var lane:LaneTapers.lanes(link.edge().profile()))
                for(double lateral:new double[]{-.35,0,.35}){
                    var p=row.at(lane.center()+lateral*lane.width()).add(forward.mul(along));
                    // The body straddles the seam even when its centre is already on the drawn road.
                    for(var obstacle:obstacles){
                        var heights=obstacle.heights(p.x()-.25,p.z()-.25,p.x()+.25,p.z()+.25);
                        check(heights==null||heights[1]<=p.y()+.22+1e-7||heights[0]-obstacle.thickness()>=p.y()+5,
                                "old ground median/curb blocks the drawn access mouth: below="+below+", along="+along+
                                        ", lane="+lane.id()+", lateral="+lateral+", point="+p+", obstacle="+obstacle);
                    }
                }
        }finally{index.close();}
    }
    static int run(){
        checks=0;
        for(boolean reverse:List.of(false,true))for(boolean first:List.of(false,true))for(boolean below:List.of(false,true))
            scenario(reverse,first,0,below?.02:-.02,below);
        // The former offset-portal regression now verifies an explicitly drawn curve, including its real pavement edges.
        scenario(false,true,26,0,true);
        scenario(true,false,-26,0,false);
        mouthCurbClearance(false);mouthCurbClearance(true);
        return checks;
    }
    public static void main(String[] args){System.out.println("Native access geometry checks="+run());}
    private AccessGeometryVerification(){}
}
