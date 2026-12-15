package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Real preview collision gates for auxiliary mouths, independent of host iteration order. */
public final class FreeRampMouthVerification {
    private static final UUID OWNER=new UUID(3002,106);
    private static int checks;
    public static void main(String[] args){run();}
    public static int run(){
        checks=0;
        for(String preset:List.of("o6_green","h6_green","o4_rail"))
            for(int lanes:new int[]{1,2})for(boolean departure:new boolean[]{false,true})
                mouth(preset,lanes,departure);
        nearbyAuxiliaryMouths();borrowedDirectionMouths();laneEndContinuations();unrelatedCrossing();
        System.out.println("FreeRampMouthVerification: "+checks+" checks passed");return checks;
    }
    private static void check(boolean yes,String message){checks++;if(!yes)throw new AssertionError(message);}
    private static CrossSection profile(String id){
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();
    }
    private static CrossSection ramp(int lanes){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        for(int i=0;i<lanes;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("right",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        return new CrossSection("free_mouth_"+lanes,1,bands,false,Map.of(),CrossSection.RoadClass.RAMP);
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static List<RoadGraph.Segment> roads(RoadGraph graph){return graph.edges().stream().map(e->graph.segment(e.id())).toList();}
    private static void laneEndContinuations(){
        for(boolean starts:List.of(false,true))for(boolean departure:List.of(false,true))for(int count:List.of(1,2)){
            var host=road(new Point3(0,64,0),new Point3(160,64,0),profile("o6_green"));var graph=RoadGraph.restore(1,List.of(host));
            var node=starts?host.start():host.end();var row=host.ribbon().station(starts?0:160);
            var flow=starts!=departure?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==flow).reduce((a,b)->b).orElseThrow();
            var end=new TerminalSpec(TerminalKind.FREE_NODE,host.edge().id(),host.edge().alignment(),starts?0:160,lane.id(),0,TaperMode.AUXILIARY,32,14,row.at(lane.center()),node.id());
            var open=TerminalSpec.free(new Point3(starts?-140:300,64,row.at(lane.center()).z()));
            var draft=new FreeRampDraft(UUID.randomUUID(),departure?end:open,departure?open:end,List.of(),ramp(count),RoadGraph.Structure.AUTO,5,false,false);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);
            validate(graph,draft.alignmentId(),"open directional lane continuation / start="+starts+" / departure="+departure+" / lanes="+count,false);
        }
    }
    private static void mouth(String preset,int count,boolean departure){
        var host=road(new Point3(-100,66.4,0),new Point3(300,66.4,0),profile(preset));
        var graph=RoadGraph.restore(1,List.of(host));
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).reduce((a,b)->b).orElseThrow();
        var socket=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),200,lane.id(),1,TaperMode.AUXILIARY,32,14,new Point3(100,66.4,0),null);
        var open=TerminalSpec.free(new Point3(departure?250:-60,56,120));
        var draft=new FreeRampDraft(UUID.randomUUID(),departure?socket:open,departure?open:socket,List.of(),ramp(count),RoadGraph.Structure.AUTO,5,true,false);
        for(double lateral:new double[]{0,30,60}){
            var points=lateral==0?List.<RampWaypoint>of():List.of(new RampWaypoint(new Point3(departure?180:20,61,lateral),ElevationMode.AUTO,1));
            draft=draft.withWaypoints(points);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);
            graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);
            validate(graph,draft.alignmentId(),preset+" / "+count+" lanes / departure="+departure+" / point="+lateral);
        }
    }
    private static void validate(RoadGraph graph,UUID ramp,String description){
        validate(graph,ramp,description,true);
    }
    private static void validate(RoadGraph graph,UUID ramp,String description,boolean requireNoseSign){
        var draft=roads(graph).stream().filter(r->r.edge().alignment().equals(ramp)&&r.edge().freeRamp()!=null)
                .map(r->r.edge().freeRamp()).findFirst().orElseThrow();
        var departure=draft.reverseFlow()?draft.endTerminal():draft.startTerminal();
        if(requireNoseSign&&(departure.kind()==TerminalKind.LANE_TAPER||departure.kind()==TerminalKind.RAMP_FORK)){
            var signId=InterchangeSigns.freeRampSignId(ramp);
            check(roads(graph).stream().flatMap(r->r.edge().gantries().stream()).anyMatch(sign->
                    sign.id().equals(signId)&&sign.kind()==Gantries.Kind.FORK&&!Gantries.hidden(sign)),
                    "valid departure retains its nose sign through clearance validation: "+description);
        }
        var raw=roads(graph).stream().map(SpatialRoads.Geometry::of).toList();
        var byNode=new HashMap<UUID,List<SpatialRoads.Geometry>>();
        for(var g:raw)for(var n:List.of(g.segment().start(),g.segment().end()))byNode.computeIfAbsent(n.id(),k->new ArrayList<>()).add(g);
        try(var spatial=new SpatialRoads()){
            spatial.installAll(roads(graph));
            // A taper can be full-width only before or after its seam. Test
            // both orders explicitly rather than relying on random UUID order.
            for(boolean backwards:new boolean[]{false,true}){
                SpatialRoads.Neighbors near=node->{
                    var list=new ArrayList<>(byNode.getOrDefault(node,List.of()));
                    list.sort(Comparator.comparingDouble(g->g.segment().edge().paintPhase()));
                    if(backwards)Collections.reverse(list);return list;
                };
                for(var g:raw)if(g.segment().edge().alignment().equals(ramp)){
                    try{spatial.validate(g,Set.of(g.segment().edge().id()),near);}
                    catch(IllegalArgumentException ex){throw new AssertionError("valid auxiliary mouth rejected: "+description+" / reverse host order="+backwards,ex);}
                }
                check(true,"connected mouth keeps exact host surface: "+description);
            }
        }
        for(var road:roads(graph))if(road.edge().alignment().equals(ramp))for(var n:List.of(road.start(),road.end()))if(n.socket()!=null)
            check(roads(graph).stream().anyMatch(h->LaneJunctions.sitsOnLane(n,h)),"socket remains on a physical lane after repeated shape edits");
    }
    private static void nearbyAuxiliaryMouths(){
        for(boolean arrival:new boolean[]{false,true})for(int count:new int[]{1,2}){
            var host=road(new Point3(0,66.4,0),new Point3(500,66.4,0),profile("o6_green"));var graph=RoadGraph.restore(1,List.of(host));
            var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).reduce((a,b)->b).orElseThrow();
            var a=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),300,lane.id(),1,TaperMode.AUXILIARY,32,14,new Point3(300,66.4,0),null);
            var open=TerminalSpec.free(new Point3(arrival?150:450,56,150));
            var first=new FreeRampDraft(UUID.randomUUID(),arrival?open:a,arrival?a:open,List.of(),ramp(count),RoadGraph.Structure.AUTO,5,true,false);
            var plan=FreeRampPlanner.plan(graph,OWNER,first);graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);
            double at=arrival?310:290;
            var b=new TerminalSpec(a.kind(),a.hostRoadId(),a.hostAlignmentId(),at,a.laneId(),a.side(),a.taperMode(),a.taperLength(),a.noseGuardLength(),new Point3(at,66.4,0),null);
            var remote=TerminalSpec.free(new Point3(at+(arrival?150:-150),76,150));
            var second=new FreeRampDraft(UUID.randomUUID(),arrival?b:remote,arrival?remote:b,List.of(),ramp(count),RoadGraph.Structure.AUTO,5,true,false);
            var next=FreeRampPlanner.plan(graph,OWNER,second);var change=FreeRampPlanner.follow(graph,next.change(),Set.of(second.alignmentId()));
            graph.replace(graph.revision(),change.before(),change.after(),OWNER,true);
            validate(graph,first.alignmentId(),"existing mouth alongside a new auxiliary lane / "+count+" / "+arrival);
            validate(graph,second.alignmentId(),"new mouth alongside an existing auxiliary lane / "+count+" / "+arrival);
        }
    }
    private static void borrowedDirectionMouths(){
        for(int count:new int[]{1,2})for(boolean backwards:new boolean[]{false,true})for(boolean opposing:new boolean[]{false,true}){
            var flow=backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var section=opposing?FreeRampPlannerVerification.profile(2,CrossSection.RoadClass.HIGHWAY):FreeRampPlannerVerification.twoWayProfile(count);
            if(opposing&&backwards)section=FreeRampPlannerVerification.reverseProfile(section);
            var host=road(new Point3(0,66.4,0),new Point3(320,66.4,0),section);
            var graph=RoadGraph.restore(1,RoadJunctions.workSections(host,64));
            double station=opposing?(backwards?120:200):(backwards?(count==2?256:240):(count==2?64:80));
            var terminal=FreeRampPlannerVerification.terminal(host,station,flow).withOppositeFlow(opposing);
            var open=TerminalSpec.free(new Point3(opposing?(backwards?10:310):(backwards?50:270),66.4,opposing?(backwards?110:-110):(backwards?-110:110)));
            boolean reverse=count==2,first=opposing==reverse;
            var draft=new FreeRampDraft(UUID.randomUUID(),first?terminal:open,first?open:terminal,List.of(),ramp(count),RoadGraph.Structure.AUTO,5,true,reverse);
            for(int edit=0;edit<2;edit++){
                if(edit>0){
                    var end=(first?draft.startTerminal():draft.endTerminal()).withStation(station+(backwards?-8:8));
                    draft=first?draft.withStartTerminal(end):draft.withEndTerminal(end);
                }
                var plan=FreeRampPlanner.plan(graph,OWNER,draft);graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);draft=plan.draft();
                // A complete departure has no same-direction straight fork left to sign.
                // Its pavement, fixtures and sockets still pass the identical strict gate.
                if(!opposing){
                    var signId=InterchangeSigns.freeRampSignId(draft.alignmentId());
                    check(graph.edges().stream().flatMap(e->e.gantries().stream()).noneMatch(g->g.id().equals(signId)),"a whole-direction departure has no fictitious straight/exit sign after build or re-edit");
                }
                validate(graph,draft.alignmentId(),"borrowed "+(opposing?"opposing arrival":"whole-direction departure")+" / lanes="+count+" / backwards="+backwards+" / edit="+edit,false);
            }
        }
    }
    private static void unrelatedCrossing(){
        var host=road(new Point3(-50,66.4,0),new Point3(50,66.4,0),profile("h6_green"));
        var crossing=road(new Point3(0,66.4,-60),new Point3(0,66.4,60),ramp(1));
        boolean blocked=false;
        try(var spatial=new SpatialRoads()){
            spatial.installAll(List.of(host,crossing));
            try{spatial.validate(spatial.get(crossing.edge().id()),Set.of(crossing.edge().id()));}
            catch(RoadEnvelope.Conflict expected){blocked=true;}
        }
        check(blocked,"an unrelated same-height crossing is still rejected by real deck clearance");
    }
    private FreeRampMouthVerification(){}
}
