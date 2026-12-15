package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Each queued ramp prefix must have a real socket, including a multi-piece arrival mouth. */
public final class RampQueueOrderVerification {
    private static final UUID OWNER=new UUID(0,140017);
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static final CrossSection HOST=new CrossSection("queue_host",1,List.of(
            new CrossSection.Band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"),
            new CrossSection.Band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY)
            .withLighting(StreetLights.Config.OFF);
    private static final CrossSection RAMP=new CrossSection("queue_ramp",1,List.of(
            new CrossSection.Band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.RAMP)
            .withLighting(StreetLights.Config.OFF);
    private record Scene(List<RoadGraph.Segment> hosts,LaneJunctions.Target from,LaneJunctions.Target to,RoadGraph.Segment draft){}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,String id,double fraction){
        double scaled=fraction*roads.size();int index=Math.min(roads.size()-1,(int)scaled);var host=roads.get(index);
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(id)).findFirst().orElseThrow();
        return new LaneJunctions.Target(host,lane,scaled-index,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){
        var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());
    }
    private static Scene scene(boolean innerStart){
        var a=RoadJunctions.workSections(road(new Point3(-240,64,0),new Point3(-24,64,0),HOST),64,true);
        var b=RoadJunctions.workSections(road(new Point3(0,64,24),new Point3(0,64,240),HOST),64,true);
        var from=target(a,innerStart?"f1":"f2",.7);var to=target(b,innerStart?"f2":"f1",.3);
        var hosts=new ArrayList<RoadGraph.Segment>(a);hosts.addAll(b);
        return new Scene(List.copyOf(hosts),from,to,road(point(from),point(to),RAMP));
    }
    private static RampRouting.ClearanceSurvey survey(Scene scene){
        record Faces(UUID alignment,List<RoadEnvelope.Deck> faces){}
        var roads=scene.hosts().stream().map(r->new Faces(r.edge().alignment(),RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance()))).toList();
        return (p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var road:roads)for(var face:road.faces()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,road.alignment(),"host",face));
            }
            return new RampRouting.Clearance(0,150,0,true,obstacles);
        };
    }
    private static LinkedHashMap<UUID,RoadGraph.Segment> graph(Collection<RoadGraph.Segment> roads){
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var road:roads)data.put(road.edge().id(),road);return data;
    }
    private static void apply(Map<UUID,RoadGraph.Segment> data,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
        for(var old:before)check(old.equals(data.remove(old.edge().id())),"every queued transaction uses the actual prior road version");
        for(var next:after)check(data.put(next.edge().id(),next)==null,"a queued transaction cannot overwrite an unlisted road");
    }
    private static void strict(Map<UUID,RoadGraph.Segment> data,Collection<RoadGraph.Segment> changed){
        try(var index=new SpatialRoads()){
            index.installAll(data.values());
            for(var road:changed){
                index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));
                check(true,"each real intermediate graph satisfies the unchanged road clearance rules");
            }
        }
    }
    private static LaneJunctions.Choice choice(LaneJunctions.Target target){
        return new LaneJunctions.Choice(target.host().edge().id(),target.lane().id(),0,0,target.host().edge().alignment());
    }
    private static void missingArrivalSocket(Scene scene,List<RoadGraph.Segment> route,RampOptions options){
        var data=graph(scene.hosts());boolean rejected=false;
        for(int i=0;i<route.size()-1;i++){
            var layout=RoadJunctions.connect(route.get(i),data.values(),i==0,false,choice(scene.from()),choice(scene.to()),false,options,route);
            for(var old:layout.before())data.remove(old.edge().id());for(var next:layout.after())data.put(next.edge().id(),next);
            try(var index=new SpatialRoads()){
                index.installAll(data.values());
                try{for(var road:layout.after())index.validate(index.get(road.edge().id()),Set.of(road.edge().id()));}
                catch(RoadEnvelope.Conflict expected){rejected=true;break;}
            }
        }
        check(rejected,"an unconnected future arrival mouth must still be rejected by strict validation");
    }
    private static ConstructionJobs.Job reload(ConstructionJobs.Job job){
        var sections=job.sections.stream().map(GraphStorage::writeSegment).map(GraphStorage::readSegment).toList();
        var restored=new ConstructionJobs.Job(job.id,job.owner,sections,job.revision);
        restored.startPick=job.startPick;restored.endPick=job.endPick;
        EditHistory.readSteps(EditHistory.saveSteps(job.steps),restored.steps);
        restored.readPlanOrder(job.planOrderTag().copy());
        check(restored.nextSectionIndex()==job.nextSectionIndex(),"a saved partial plan resumes at the same geometric work piece");
        check(restored.planOrderTag().equals(job.planOrderTag()),"save and reload preserve every remaining piece and its advance direction");
        return restored;
    }
    private static void sequentialJobs(Scene scene){
        var ordinary=new ConstructionJobs.Job(UUID.randomUUID(),OWNER,scene.hosts(),0);
        var staged=new ConstructionJobs.Job(UUID.randomUUID(),OWNER,List.of(scene.draft(),scene.draft()),0);staged.removalCount=1;
        for(var job:List.of(ordinary,staged))for(int i=0;i<job.sections.size();i++){
            check(job.nextSectionIndex()==i,"ordinary roads and staged edits retain their existing sequential order");
            job.finishSection();job.steps.add(new EditHistory.Change(UUID.randomUUID(),List.of(),List.of()));
        }
    }
    private static void fixture(RampOptions.Exit exit,RampOptions.Entry entry){
        var scene=scene(exit!=RampOptions.Exit.DIRECT);var options=new RampOptions(exit,entry,RampOptions.Connection.DIRECTIONAL);
        var route=RampRouting.fitClearance(scene.draft(),scene.from(),scene.to(),List.of(),options,survey(scene),scene.hosts()).segments();
        check(route.size()>3,"the real route has a mouth extending beyond its last work piece");
        if(exit==RampOptions.Exit.KEEP_LANE)missingArrivalSocket(scene,route,options);
        var data=graph(scene.hosts());var original=Map.copyOf(data);var steps=new ArrayList<RoadJunctions.Layout>();var planned=new HashSet<UUID>();
        var job=new ConstructionJobs.Job(UUID.randomUUID(),OWNER,route,0);job.startPick=choice(scene.from());job.endPick=choice(scene.to());
        boolean split=false;
        while(job.steps.size()<job.sections.size()){
            int cursor=job.steps.size(),i=job.nextSectionIndex();
            check(job.nextSectionIndex()==i,"retrying a preparation does not consume or advance its work piece");
            if(cursor==0)check(i==0,"the departure socket is prepared first");
            if(cursor==1)check(i==job.sections.size()-1,"the arrival socket is prepared before approaching its mouth");
            if(exit==RampOptions.Exit.KEEP_LANE&&cursor==3&&!split){
                var originalPiece=job.sections.get(i);var smaller=RoadJunctions.workSections(originalPiece,originalPiece.ribbon().length()/2,true);
                check(smaller.size()>1,"the targeted budget fixture produces multiple real curved work pieces");
                job.replaceSection(i,smaller);split=true;
                check(job.sections.get(i).start().equals(originalPiece.start())&&job.sections.get(i+smaller.size()-1).end().equals(originalPiece.end()),"budget subdivision retains geometric route order");
                check(job.nextSectionIndex()==i+smaller.size()-1,"tail-side budget pieces are prepared from their already attached end");
                job=reload(job);i=job.nextSectionIndex();
            }else if(cursor==2){job=reload(job);i=job.nextSectionIndex();}
            var source=job.sections.get(i);check(planned.add(source.edge().id()),"each work piece is prepared exactly once");
            var layout=RoadJunctions.connect(source,data.values(),i==0,i+1==job.sections.size(),job.startPick,job.endPick,false,options,job.sections);
            apply(data,layout.before(),layout.after());strict(data,layout.after());steps.add(layout);
            job.finishSection();job.steps.add(new EditHistory.Change(UUID.randomUUID(),layout.before(),layout.after()));
        }
        check(planned.size()==job.sections.size(),"the actual queue schedule prepares every geometric route piece");
        check(job.sections.get(0).start().equals(route.get(0).start())&&job.sections.get(job.sections.size()-1).end().equals(route.get(route.size()-1).end()),"execution order never changes the displayed route endpoints");
        strict(data,data.values());
        for(int cursor=steps.size()-1;cursor>=0;cursor--){
            var step=steps.get(cursor);apply(data,step.after(),step.before());strict(data,step.before());
        }
        check(data.equals(original),"reversing the actual construction order restores the exact original host graph");
        strict(data,data.values());
        if(exit==RampOptions.Exit.KEEP_LANE)sequentialJobs(scene);
        System.out.printf(Locale.ROOT,"queue %s/%s: %d real construction steps and reverse steps pass strict geometry%n",exit,entry,job.sections.size());
    }
    public static int run(){
        checks=0;fixture(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT);fixture(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT);
        fixture(RampOptions.Exit.DIRECT,RampOptions.Entry.MERGE_LANE);System.out.println("Ramp queue order checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private RampQueueOrderVerification(){}
}
