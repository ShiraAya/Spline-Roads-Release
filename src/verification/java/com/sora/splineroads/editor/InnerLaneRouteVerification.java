package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Production inner-lane routing, editing, complete-route topology and strict installed geometry. */
public final class InnerLaneRouteVerification {
    private static final UUID OWNER=new UUID(0,140016);
    private static int checks,fixtures;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static final CrossSection HOST=new CrossSection("inner_host",1,List.of(
            new CrossSection.Band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
    private static final CrossSection RAMP=new CrossSection("inner_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
    private record Scene(List<RoadGraph.Segment> hosts,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft){}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static List<RoadGraph.Segment> pieces(RoadGraph.Segment road,int size){
        if(size==0)return List.of(road);var curves=new ArrayList<RoadCurve>();
        for(int i=0;i<4;i++)curves.add(RoadCurve.line(road.start().position().mix(road.end().position(),i/4d),road.start().position().mix(road.end().position(),(i+1)/4d)));
        return CircularRoute.segments(road,curves);
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,String lane,double fraction){
        double scaled=fraction*roads.size();int index=Math.min(roads.size()-1,(int)scaled);var host=roads.get(index);
        return new LaneJunctions.Target(host,LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(lane)).findFirst().orElseThrow(),scaled-index,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());}
    private static Scene scene(int size,boolean innerStart){
        double total=size==0?216:size*4;
        var a=pieces(road(new Point3(-24-total,64,0),new Point3(-24,64,0),HOST),size);
        var b=pieces(road(new Point3(0,64,24),new Point3(0,64,24+total),HOST),size);
        var from=target(a,innerStart?"f1":"f2",.7);var to=target(b,innerStart?"f2":"f1",.3);
        var hosts=new ArrayList<RoadGraph.Segment>();hosts.addAll(a);hosts.addAll(b);
        return new Scene(List.copyOf(hosts),from,to,road(point(from),point(to),RAMP));
    }
    private static RampRouting.ClearanceSurvey survey(Scene scene,double maximum){
        record Faces(UUID alignment,List<RoadEnvelope.Deck> faces){}
        var roads=scene.hosts().stream().map(r->new Faces(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var road:roads)for(var face:road.faces()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,road.alignment(),"主路",face));
            }
            return new RampRouting.Clearance(0,maximum,0,true,obstacles);
        };
    }
    private static boolean paved(List<RoadEnvelope.Deck> faces,Point3 p){
        for(var face:faces)if(Math.abs(face.ray(p.add(new Point3(0,100,0)),new Point3(0,-1,0))-100)<1e-5)return true;return false;
    }
    private static void validate(Scene scene,List<RoadGraph.Segment> route,RampOptions options,boolean innerStart){
        var from=scene.from();var to=scene.to();
        var start=RampSections.choice(new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0),from.host(),options,true);
        var end=RampSections.choice(new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0),to.host(),options,false);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> incident=node->scene.hosts().stream().filter(h->h.start().id().equals(node)||h.end().id().equals(node)).toList();
        LaneExitCrossing.check(route,scene.hosts(),incident,false,start);LaneExitCrossing.check(route,scene.hosts(),incident,true,end);
        check(true,"both ports clear the other through lanes");
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:scene.hosts())data.put(host.edge().id(),host);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),start,end,false,options,route);
            for(var old:edit.before())data.remove(old.edge().id());for(var next:edit.after())data.put(next.edge().id(),next);
        }
        try(var index=new SpatialRoads()){
            index.installAll(data.values());for(var road:data.values())index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
            check(true,"installed ramp and topology pass strict actual road geometry validation");
            var target=innerStart?from:to;var hostFaces=new ArrayList<RoadEnvelope.Deck>();
            for(var host:data.values())if(host.edge().alignment().equals(target.host().edge().alignment()))hostFaces.addAll(index.get(host.edge().id()).decks());
            var at=point(target);var selected=innerStart?at.add(new Point3(8,0,0)):at.add(new Point3(0,0,-8));
            var neighbour=innerStart?selected.add(new Point3(0,0,4)):selected.add(new Point3(-4,0,0));
            check(!paved(hostFaces,selected),"selected flat pavement is really handed to the rising or falling ramp");
            check(paved(hostFaces,neighbour),"neighbouring through pavement remains present beside the transfer");
        }
    }
    private static void fixture(RampOptions.Exit exit,RampOptions.Entry entry,int size,boolean under){
        fixture(exit,entry,size,under,RampOptions.Connection.DIRECTIONAL);
    }
    private static void fixture(RampOptions.Exit exit,RampOptions.Entry entry,int size,boolean under,RampOptions.Connection connection){
        boolean innerStart=exit!=RampOptions.Exit.DIRECT;var scene=scene(size,innerStart);var options=new RampOptions(exit,entry,connection);
        var draft=RampSections.moveEndpoints(scene.draft(),scene.from(),scene.to(),options);var survey=survey(scene,under?66:150);
        var fitted=RampRouting.fitClearance(draft,scene.from(),scene.to(),List.of(),options,survey,scene.hosts());
        check(!fitted.generatedVia().isEmpty(),"automatic inner route exposes its real control points");
        check(fitted.generatedVia().size()<=254,"automatic handles fit the existing editable Via protocol budget");
        check(fitted.generatedVia().stream().anyMatch(p->under?p.y()<58.65:p.y()>69.35),"inner approach reaches the required crossing layer");
        validate(scene,fitted.segments(),options,innerStart);
        var edited=RampRouting.fitClearance(draft,scene.from(),scene.to(),fitted.generatedVia(),options,survey,scene.hosts());
        check(edited.generatedVia().isEmpty(),"manual controls remain owned by the user");
        for(var point:fitted.generatedVia())check(edited.segments().stream().anyMatch(r->r.start().position().distance(point)<1e-8||r.end().position().distance(point)<1e-8),"round trip keeps every explicit XYZ control");
        validate(scene,edited.segments(),options,innerStart);
        fixtures++;System.out.printf(Locale.ROOT,"inner %s/%s %s %s %s: %d automatic spans, %d editable controls, %d edited spans%n",exit,entry,connection,size==0?"single hosts":size+"m pieces",under?"underpass":"overpass",fitted.segments().size(),fitted.generatedVia().size(),edited.segments().size());
    }
    public static int run(){
        checks=fixtures=0;
        for(int size:new int[]{0,54}){
            fixture(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,size,false);
            fixture(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT,size,false);
            fixture(RampOptions.Exit.DIRECT,RampOptions.Entry.MERGE_LANE,size,false);
        }
        fixture(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,54,true);
        fixture(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT,64,false);
        fixture(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,54,false,RampOptions.Connection.NON_DIRECTIONAL);
        fixture(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,54,false,RampOptions.Connection.LOOP);
        System.out.printf(Locale.ROOT,"Inner lane route fixtures: %d, checks: %d%n",fixtures,checks);return checks;
    }
    public static void main(String[] args){run();}
    private InnerLaneRouteVerification(){}
}
