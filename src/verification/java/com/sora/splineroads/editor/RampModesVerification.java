package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** End-to-end graph fixtures for the eight requested cross sections and independent ramp modes. */
public final class RampModesVerification {
    private static int checks;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile,UUID owner){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),owner,x.id(),y.id(),c.out(),c.in(),profile,5));
    }
    private static CrossSection profile(int mask){
        var bands=new ArrayList<CrossSection.Band>();
        if((mask&4)!=0)bands.add(new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        if((mask&2)!=0)bands.add(new CrossSection.Band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2,0,"minecraft:stone"));
        if((mask&1)!=0)bands.add(new CrossSection.Band("emergency_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0,"minecraft:stone"));
        bands.add(new CrossSection.Band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,.15,"minecraft:stone"));
        bands.add(new CrossSection.Band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        if((mask&1)!=0)bands.add(new CrossSection.Band("emergency_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0,"minecraft:stone"));
        if((mask&2)!=0)bands.add(new CrossSection.Band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2,0,"minecraft:stone"));
        if((mask&4)!=0)bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        return new CrossSection("ramp_modes_host_"+mask,1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,String laneId,double fraction){
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElseThrow();
        return new LaneJunctions.Target(host,lane,fraction,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){return target.host().ribbon().station(target.host().ribbon().length()*target.parameter()).at(target.lane().center()).add(new Point3(0,target.lane().height(),0));}
    private static void fixture(int mask,boolean reverse,RampOptions.Exit exit,RampOptions.Entry entry){
        fixture(profile(mask),mask,reverse,exit,entry);
    }
    private static void fixture(CrossSection profile,int mask,boolean reverse,RampOptions.Exit exit,RampOptions.Entry entry){
        UUID owner=UUID.randomUUID();
        var a=road(new Point3(-240,64,0),new Point3(-24,64,0),profile,owner);
        var b=road(new Point3(0,24+40,24),new Point3(0,24+40,240),profile,owner);
        if(reverse){a=road(a.end().position(),a.start().position(),profile,owner);b=road(b.end().position(),b.start().position(),profile,owner);}
        var from=target(a,reverse?"r2":"f2",reverse?.30:.70);var to=target(b,reverse?"r2":"f2",reverse?.70:.30);
        var rampProfile=new CrossSection("r1",1,List.of(new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP);
        var draft=road(point(from),point(to),rampProfile,owner);var options=new RampOptions(exit,entry,RampOptions.Connection.DIRECTIONAL);
        options.validate(from,to);var shifted=RampSections.moveEndpoints(draft,from,to,options);
        var route=RampRouting.fit(shifted,from,to,List.of(),options,(p,r,y)->Double.NEGATIVE_INFINITY);
        var start=RampSections.choice(new LaneJunctions.Choice(a.edge().id(),from.lane().id(),0,0),a,options,true);
        var end=RampSections.choice(new LaneJunctions.Choice(b.edge().id(),to.lane().id(),0,0),b,options,false);
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();data.put(a.edge().id(),a);data.put(b.edge().id(),b);
        for(int i=0;i<route.size();i++){
            var result=RoadJunctions.connect(route.get(i),data.values(),i==0,i==route.size()-1,start,end,false,options);
            for(var old:result.before())data.remove(old.edge().id());for(var next:result.after())data.put(next.edge().id(),next);
        }
        int socketCount=0;
        double transferredWidth=LaneTapers.lanes(rampProfile).stream().mapToDouble(LaneTapers.Lane::width).sum();
        for(var r:data.values()){
            var restored=GraphStorage.readSegment(GraphStorage.writeSegment(r));
            check(restored.equals(r),"ramp graph survives save: "+exit+"/"+entry);
            for(var n:List.of(r.start(),r.end()))if(n.socket()!=null){
                socketCount++;check(data.values().stream().anyMatch(h->LaneJunctions.sitsOnLane(n,h)),"socket remains on its actual lane: "+mask+"/"+reverse+"/"+exit+"/"+entry);
            }
            var path=r.ribbon();double x=-r.edge().profile().width()/2;
            for(var band:r.edge().profile().bands()){
                boolean buffer=band.id().startsWith(RampSections.SIDE_BUFFER_PREFIX);
                if(buffer){
                    check(band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS&&band.direction()==CrossSection.Flow.NONE,
                            "synthetic side buffer is never a traffic lane: "+band.id());
                    check(LaneTapers.lanes(r.edge().profile()).stream().noneMatch(l->l.id().equals(band.id())),
                            "synthetic side buffer is not exposed as a lane socket target: "+band.id());
                }
                if(buffer||band.kind()==CrossSection.Kind.WALK||band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.SHOULDER){
                    for(double fraction:new double[]{0,.25,.5,.75,1}){
                        var row=path.station(path.length()*fraction);double width=row.at(x).distance(row.at(x+band.width()));
                        if(buffer){
                            var across=row.at(x+band.width()).sub(row.at(x));double signed=across.x()*row.rightX()+across.z()*row.rightZ();
                            check(Double.isFinite(width)&&Double.isFinite(signed)&&signed>=-1e-7&&width<=transferredWidth+1e-6,
                                    "synthetic side buffer stays within transferred motor width: "+band.id()+" width="+width+" / "+transferredWidth);
                        }else check(Math.abs(width-band.width())<1e-6,"side band keeps width: "+band.id()+"/"+exit+"/"+entry);
                    }
                }
                x+=band.width();
            }
        }
        check(socketCount>=2,"both ramp sockets installed");
        var departureAlignment=a.edge().alignment();
        var downstream=data.values().stream().filter(r->r.edge().alignment().equals(departureAlignment))
                .max(Comparator.comparingDouble(r->Math.max(r.start().position().x(),r.end().position().x()))).orElseThrow();
        if(exit==RampOptions.Exit.DROP_LANE){
            var lane=LaneTapers.lanes(downstream.edge().profile()).stream().filter(l->l.id().equals(from.lane().id())).findFirst().orElseThrow();
            var row=downstream.ribbon().station(reverse?0:downstream.ribbon().length());
            check(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))<1e-7,"whole-lane exit remains removed downstream: "+mask+"/"+reverse+"/"+exit+"/"+entry);
            var active=LaneTapers.lanes(downstream.edge().profile()).stream().filter(l->l.flow()==lane.flow()
                    &&row.at(l.center()-l.width()/2).distance(row.at(l.center()+l.width()/2))>1e-6).toList();
            if(!active.isEmpty()){
                int side=RampOptions.outerSide(downstream.edge().profile(),active.get(0));
                var outside=active.stream().max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
                check(RampOptions.outer(new LaneJunctions.Target(downstream,outside,reverse?0:1,0,0)),"remaining visible outer lane accepts a later direct or auxiliary ramp after its old neighbour disappears");
            }
            if(LaneTapers.lanes(profile).size()==1)try(var spatial=new SpatialRoads()){
                spatial.installAll(data.values());var actual=spatial.ribbon(downstream.edge().id()).station(reverse?0:downstream.ribbon().length());
                check(actual.at(lane.center()-lane.width()/2).distance(actual.at(lane.center()+lane.width()/2))<1e-7,"last same-direction lane can close completely in the installed index");
            }
        }
        var arrivalAlignment=b.edge().alignment();
        var arrivalRoads=data.values().stream().filter(r->r.edge().alignment().equals(arrivalAlignment)).toList();
        if(entry==RampOptions.Entry.MERGE_LANE){
            check(data.values().stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end()))
                    .anyMatch(n->n.socket()!=null&&n.socket().lane().equals(to.lane().id())&&n.position().distance(point(to))<1e-6),
                    "selected-lane arrival owns the original selected lane");
            check(arrivalRoads.stream().flatMap(r->r.edge().tapers().stream()).anyMatch(s->s.temporary()&&s.lane().equals(to.lane().id())),
                    "selected-lane arrival reserves the original lane upstream");
        }else if(entry==RampOptions.Entry.ADD_LANE||entry==RampOptions.Entry.AUXILIARY){
            check(data.values().stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end()))
                    .anyMatch(n->n.socket()!=null&&n.socket().lane().startsWith(RampSections.ADDED_PREFIX)&&n.position().distance(shifted.end().position())<1e-6),
                    "outside-lane arrival owns its added outside lane");
            check(arrivalRoads.stream().flatMap(r->r.edge().tapers().stream()).noneMatch(s->s.temporary()&&s.lane().equals(to.lane().id())),
                    "outside-lane arrival leaves original through lane unreserved");
        }
        if(entry==RampOptions.Entry.ADD_LANE){
            var last=arrivalRoads.stream().max(Comparator.comparingDouble(r->Math.max(r.start().position().z(),r.end().position().z()))).orElseThrow();
            var row=last.ribbon().station(reverse?0:last.ribbon().length());
            var added=LaneTapers.lanes(last.edge().profile()).stream().filter(l->l.id().startsWith(RampSections.ADDED_PREFIX)).findFirst().orElseThrow();
            check(Math.abs(row.at(added.center()-added.width()/2).distance(row.at(added.center()+added.width()/2))-added.width())<1e-7,"additional arrival lane persists to downstream end");
            check(last.edge().tapers().stream().noneMatch(s->s.lane().equals(added.id())&&s.begin()==0&&s.end()==0),"permanent open lane remains editable without no-op reservation");
        }
    }
    private static void routeModes(){
        UUID owner=UUID.randomUUID();var a=road(new Point3(-200,64,0),new Point3(200,64,0),profile(0),owner);
        var b=road(new Point3(0,64,20),new Point3(0,64,300),profile(0),owner);
        var from=target(a,"f2",.3);var to=target(b,"f2",.5);
        var draft=road(point(from),point(to),new CrossSection("r1",1,List.of(new CrossSection.Band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP),owner);
        var signatures=new HashSet<List<Point3>>();
        for(var mode:RampOptions.Connection.values()){
            var via=RampRouting.automaticVia(draft,from,to,mode);check(signatures.add(via),"three horizontal routes are distinct");
            var plan=RampRouting.plan(draft,from,to,List.of(),mode);check(plan.size()==via.size()+1,"automatic plan exposes every editable waypoint");
        }
        var controls=List.of(new Point3(-45,71,32),new Point3(-25,75,75),new Point3(-15,69,115));
        var fit=RampRouting.fit(draft,from,to,controls,RampOptions.DEFAULT,(p,r,y)->Double.NEGATIVE_INFINITY);
        for(var point:controls)check(fit.stream().anyMatch(r->r.start().position().distance(point)<1e-7||r.end().position().distance(point)<1e-7),"manual control point elevation is exact");
    }
    private static void lastLane(){
        for(int mask:new int[]{0,7})for(boolean oneWay:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var original=profile(mask);var flow=reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var bands=original.bands().stream().filter(b->!b.id().equals("f1")&&!b.id().equals("r1")
                    &&(!oneWay||b.kind()!=CrossSection.Kind.MEDIAN&&!(b.kind()==CrossSection.Kind.MOTOR&&b.direction()!=flow))).toList();
            var profile=new CrossSection("last_lane",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
            for(var exit:List.of(RampOptions.Exit.KEEP_LANE,RampOptions.Exit.DROP_LANE))for(var entry:RampOptions.Entry.values())fixture(profile,mask,reverse,exit,entry);
        }
        for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
            var profile=new CrossSection("only_lane",1,List.of(new CrossSection.Band("only",CrossSection.Kind.MOTOR,flow,4,0,"minecraft:stone")));
            var original=road(new Point3(0,64,0),new Point3(80,64,0),profile,UUID.randomUUID());
            var span=new LaneTapers.Span(UUID.randomUUID(),"only",LaneTapers.CLOSED_EDGE,0,80,1,1);
            var closed=new RoadGraph.Segment(original.start(),original.end(),original.edge().withTapers(List.of(span)));
            var faces=RoadEnvelope.decks(closed.ribbon(),profile,5);
            check(Footprint.cells(closed.ribbon(),profile.width(),16384).isEmpty(),"zero-lane pavement has no terrain footprint");
            for(int z=-3;z<=3;z++)check(CollisionColumnRaster.shapes(faces,30,z).isEmpty(),"zero-lane pavement has no phantom collision");
            try(var spatial=new SpatialRoads()){
                spatial.install(closed);spatial.install(original);
                var row=spatial.ribbon(original.edge().id()).station(40);check(Math.abs(row.at(-2).distance(row.at(2))-4)<1e-7,"removing the last-lane closure restores full pavement");
            }
        }
    }
    public static int run(){checks=0;for(int mask=0;mask<8;mask++)for(boolean reverse:new boolean[]{false,true})for(var exit:RampOptions.Exit.values())for(var entry:RampOptions.Entry.values())fixture(mask,reverse,exit,entry);lastLane();routeModes();System.out.println("Ramp modes checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private RampModesVerification(){}
}
