package com.sora.splineroads.editor;

import com.sora.splineroads.editor.client.RampControlEditor;
import com.sora.splineroads.graph.*;
import java.util.*;

/** The ramp's narrow inside shoulder remains shared pavement after subdivision. */
public final class Fix16InsertedHandleVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1618),start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,double t){return new LaneJunctions.Target(host,
            LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals("lane_5")).findFirst().orElseThrow(),t,0,0);}
    private static Point3 at(LaneJunctions.Target target){return target.host().ribbon().station(target.host().ribbon().length()*target.parameter()).at(target.lane().center());}
    private static void fixture(Point3 base){
        var first=RoadJunctions.workSections(road(base.add(new Point3(-336,0,0)),base.add(new Point3(-16,0,0)),profile("o6_rail")),64,true);
        var last=RoadJunctions.workSections(road(base.add(new Point3(0,0,16)),base.add(new Point3(0,0,336)),profile("o6_rail")),64,true);
        var hosts=new ArrayList<>(first);hosts.addAll(last);var from=target(first.get(1),.45);var to=target(last.get(3),.55);
        var options=RampOptions.DEFAULT;var draft=RampSections.moveEndpoints(road(at(from),at(to),profile("r1")),from,to,options);
        try(var index=new SpatialRoads()){
            index.installAll(hosts);
            RampRouting.ClearanceSurvey survey=(p,r,y)->{
                var obstacles=new ArrayList<RampRouting.Obstacle>();
                for(var g:index.query(p.x()-r,p.z()-r,p.x()+r,p.z()+r))for(var face:g.decks()){
                    var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                    obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,
                            g.segment().edge().alignment(),"host",face));
                }
                return new RampRouting.Clearance(-64+RoadEnvelope.THICKNESS+.01,315.99,base.y()-.25,false,obstacles);
            };
            var route=RampRouting.fitClearance(draft,from,to,List.of(),options,survey,hosts).segments();
            var editor=new RampControlEditor(route.stream().map(RoadGraph.Segment::curve).toList(),List.of());
            var path=CircularRoute.ribbon(editor.curves());
            for(double fraction:new double[]{.45,.2,.7}){
                editor.add(path.station(path.length()*fraction).center());var exact=editor.curves();
                route=RampRouting.fitEditedClearance(draft,from,to,editor.points(),exact,options,survey,hosts).segments();
                check(route.stream().map(RoadGraph.Segment::curve).toList().equals(exact),"inserting a handle preserves every exact cubic and the shared inside shoulder");
                for(var c:exact)for(var p:List.of(c.start(),c.out(),c.in(),c.end()))
                    check(Math.abs(p.y()-base.y())<1e-9,"unchanged flat ramp does not acquire a clearance-height spike");
            }
            var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:hosts)data.put(host.edge().id(),host);
            var start=new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0);
            var end=new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0);
            for(int i=0;i<route.size();i++){
                var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),start,end,false,options,route);
                for(var old:edit.before())data.remove(old.edge().id());for(var next:edit.after())data.put(next.edge().id(),next);
            }
            try(var built=new SpatialRoads()){
                built.installAll(data.values());
                for(var piece:data.values())built.validate(built.get(piece.edge().id()),Set.of(piece.edge().id()));
            }
            check(true,"actual installed host and subdivided ramp share a valid mouth");
        }
    }
    public static int run(){
        checks=0;fixture(new Point3(.5,64,.5));fixture(new Point3(74000.5,-59.75,48000.5));
        System.out.println("Fix16 inserted handle checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private Fix16InsertedHandleVerification(){}
}
