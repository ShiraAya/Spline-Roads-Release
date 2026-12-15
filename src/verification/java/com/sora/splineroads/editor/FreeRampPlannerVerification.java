package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Reproducible graph/storage/transaction checks for the authored free-ramp system. */
public final class FreeRampPlannerVerification {
    private static int checks;
    private static final UUID OWNER=UUID.nameUUIDFromBytes("free-ramp-verification".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    public static void main(String[] args){run();}
    public static int run(){
        checks=0;codecMatrix();terminalPlanMatrix();freeChain();auxiliaryAndDrop();terminalConservation();wholeDirectionDeparture();borrowedBranchSigns();oppositeArrival();arrivalDirectionEdits();throughDependencies();openContinuations();surfaceJunction();noShoulderCenters();forkMerge();sameHostAndEdit();hostFollowing();surfaceHostFollowing();bankedSocket();nestedFollowing();adjacentAuxiliarySockets();propertyPreservation();
        System.out.println("FreeRampPlannerVerification: "+checks+" checks passed");return checks;
    }
    static CrossSection profile(int lanes,CrossSection.RoadClass kind){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        for(int i=0;i<lanes;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("right",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        return new CrossSection("free_test_"+kind+lanes,1,bands,false,Map.of(),kind);
    }
    static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection section){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,start.id(),end.id(),c.out(),c.in(),section,5,RoadGraph.Structure.ELEVATED));
    }
    static TerminalSpec free(Point3 p){return new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,p,null);}
    static TerminalSpec terminal(RoadGraph.Segment host,double station,TerminalKind kind,TaperMode mode){
        var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
        return new TerminalSpec(kind,host.edge().id(),host.edge().alignment(),host.edge().paintPhase()+station,lane.id(),1,mode,32,14,
                host.ribbon().station(station).at(lane.center()),null);
    }
    static FreeRampDraft draft(TerminalSpec a,TerminalSpec b,List<RampWaypoint> points){
        return new FreeRampDraft(UUID.randomUUID(),a,b,points,profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,false);
    }
    static RampWaypoint point(double x,double y,double z){return new RampWaypoint(new Point3(x,y,z),ElevationMode.LOCKED_Y,1);}
    static RoadGraph graph(RoadGraph.Segment... roads){return RoadGraph.restore(Math.max(1,roads.length),List.of(roads));}
    static void apply(RoadGraph graph,FreeRampPlanner.Plan plan){graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);}
    static List<RoadGraph.Segment> route(RoadGraph graph,UUID alignment){return graph.edges().stream().filter(e->e.alignment().equals(alignment)).map(e->graph.segment(e.id())).sorted(Comparator.comparingDouble(s->s.edge().paintPhase())).toList();}
    static Map<UUID,RoadGraph.Segment> snapshot(RoadGraph graph){var map=new HashMap<UUID,RoadGraph.Segment>();for(var e:graph.edges())map.put(e.id(),graph.segment(e.id()));return map;}
    static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static void codecMatrix(){
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(3,CrossSection.RoadClass.HIGHWAY));
        for(var a:TerminalKind.values())for(var b:TerminalKind.values()){
            var first=a==TerminalKind.FREE_NODE?free(new Point3(0,64,50)):terminal(host,100,a,TaperMode.AUXILIARY);
            var last=b==TerminalKind.FREE_NODE?free(new Point3(400,64,50)):terminal(host,350,b,TaperMode.LANE_DROP);
            var d=draft(first,last,List.of(point(220,77,120),new RampWaypoint(new Point3(270,80,160),ElevationMode.AUTO,.7)));
            check(FreeRampCodec.read(FreeRampCodec.write(d)).equals(d),"all 16 terminal contracts must round-trip losslessly: "+a+" / "+b);
        }
        var opposing=terminal(host,300,TerminalKind.LANE_TAPER,TaperMode.LANE_DROP).withOppositeFlow(true);
        for(boolean reverse:new boolean[]{false,true})for(var divider:TerminalDivider.values()){
            var chosen=opposing.withDivider(divider);
            var open=free(new Point3(450,64,-120));
            var d=new FreeRampDraft(UUID.randomUUID(),reverse?chosen:open,reverse?open:chosen,List.of(),profile(2,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            check(FreeRampCodec.read(FreeRampCodec.write(d)).equals(d),"per-terminal opposing flow and chosen separator survive network and saved draft serialization");
            check(chosen.withStation(280).withTaperLength(40).withNoseGuardLength(20).withPosition(new Point3(280,64,-4)).divider()==divider,
                    "editing terminal dimensions preserves the player's chosen separator");
        }
        check(!opposing.withTaperMode(TaperMode.AUXILIARY).oppositeFlow()&&!opposing.withKind(TerminalKind.SURFACE_JUNCTION).oppositeFlow(),"changing away from borrowed arrival clears its flow override");
        var snapped=new TerminalSpec(TerminalKind.FREE_NODE,host.edge().id(),host.edge().alignment(),500,"",0,TaperMode.AUXILIARY,32,14,host.end().position(),host.end().id());
        check(snapped.withKind(TerminalKind.LANE_TAPER).withKind(TerminalKind.FREE_NODE).snapNodeId()==null,"leaving node continuation cannot silently restore a stale snap later");
    }
    private static void terminalPlanMatrix(){
        for(var a:TerminalKind.values())for(var b:TerminalKind.values()){
            boolean surfaceA=a==TerminalKind.SURFACE_JUNCTION,surfaceB=b==TerminalKind.SURFACE_JUNCTION;
            var hostA=road(surfaceA?new Point3(0,64,-200):new Point3(-200,64,0),surfaceA?new Point3(0,64,200):new Point3(200,64,0),profile(a==TerminalKind.RAMP_FORK?1:3,surfaceA?CrossSection.RoadClass.ORDINARY:a==TerminalKind.RAMP_FORK?CrossSection.RoadClass.RAMP:CrossSection.RoadClass.HIGHWAY));
            var hostB=road(surfaceB?new Point3(400,64,-100):new Point3(200,64,100),surfaceB?new Point3(400,64,300):new Point3(600,64,100),profile(b==TerminalKind.RAMP_FORK?1:3,surfaceB?CrossSection.RoadClass.ORDINARY:b==TerminalKind.RAMP_FORK?CrossSection.RoadClass.RAMP:CrossSection.RoadClass.HIGHWAY));
            var roads=new ArrayList<RoadGraph.Segment>();if(a!=TerminalKind.FREE_NODE)roads.add(hostA);if(b!=TerminalKind.FREE_NODE)roads.add(hostB);
            var graph=RoadGraph.restore(Math.max(1,roads.size()),roads);
            var first=a==TerminalKind.FREE_NODE?free(new Point3(0,64,0)):terminal(hostA,200,a,TaperMode.AUXILIARY);
            var last=b==TerminalKind.FREE_NODE?free(new Point3(400,64,110)):terminal(hostB,200,b,TaperMode.AUXILIARY);
            var d=draft(first,last,List.of(point(150,64,160),point(280,64,160)));
            FreeRampPlanner.Plan plan;try{plan=FreeRampPlanner.plan(graph,OWNER,d);}catch(RuntimeException e){throw new AssertionError("terminal plan matrix failed: "+a+" / "+b,e);}
            apply(graph,plan);var branch=route(graph,d.alignmentId());
            check(!branch.isEmpty(),"all independent terminal combinations produce an actual route: "+a+" / "+b);
            for(var node:List.of(branch.get(0).start(),branch.get(branch.size()-1).end()))if(node.socket()!=null)
                check(graph.edges().stream().map(e->graph.segment(e.id())).anyMatch(host->LaneJunctions.sitsOnLane(node,host)),"terminal matrix socket must stay physically attached: "+a+" / "+b);
        }
    }
    private static void freeChain(){
        var graph=new RoadGraph();
        var d=draft(free(new Point3(0,64,0)),free(new Point3(300,64,100)),List.of(point(80,67,30),point(180,70,70)));
        var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);var roads=route(graph,d.alignmentId());
        check(roads.size()>=3,"multiple authored waypoints generate an actual connected segment chain");
        check(roads.stream().allMatch(s->plan.draft().equals(s.edge().freeRamp())),"full authored draft persists on every generated work piece");
        for(var road:roads)check(GraphStorage.readSegment(GraphStorage.writeSegment(road)).equals(road),"world/history segment codec preserves authored free-ramp definition");
        for(int i=1;i<roads.size();i++)check(roads.get(i-1).end().equals(roads.get(i).start()),"adjacent segments share one identical node");
        var installed=snapshot(graph);graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);
        check(graph.edges().isEmpty(),"one undo removes the whole curve chain");
        graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);check(snapshot(graph).equals(installed),"one redo restores exact segment IDs and metadata");
        var edited=new FreeRampDraft(d.alignmentId(),d.startTerminal(),d.endTerminal(),List.of(d.waypoints().get(1)),d.profile(),d.structure(),d.clearance(),false,false);
        var second=FreeRampPlanner.plan(graph,OWNER,edited);apply(graph,second);
        check(route(graph,d.alignmentId()).stream().allMatch(s->s.edge().freeRamp().waypoints().size()==1),"deleted waypoint never returns through generated geometry");
    }
    private static void auxiliaryAndDrop(){
        for(var mode:TaperMode.values()){
            var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(3,CrossSection.RoadClass.HIGHWAY));var graph=graph(host);var original=snapshot(graph);
            var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,mode),free(new Point3(400,64,140)),List.of(point(240,64,110)));
            var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);var branch=route(graph,d.alignmentId()).get(0);
            check(branch.start().socket()!=null,"lane terminal creates a LaneSocket");
            var hosts=route(graph,host.edge().alignment());
            check(hosts.stream().anyMatch(s->LaneJunctions.sitsOnLane(branch.start(),s)),"socket must physically sit on its declared host lane: "+mode);
            check(hosts.stream().anyMatch(s->!s.edge().tapers().isEmpty()),"mode writes authored host taper spans: "+mode);
            if(mode==TaperMode.LANE_DROP){
                var down=hosts.stream().filter(s->s.start().id().equals(branch.start().socket().hostNode())).findFirst().orElseThrow();
                check(activeLanes(down,Math.min(40,down.ribbon().length()/2))==2,"3-lane host conserves lanes as 2+1 after borrowed-lane divergence");
                check(Math.abs(motorWidth(down,Math.min(40,down.ribbon().length()/2))-8)<1e-6,"3-lane host retains eight metres of actual through-lane pavement");
            }
            graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);check(snapshot(graph).equals(original),"one undo restores original unsplit host with no residual tapers");
        }
    }
    private static void terminalConservation(){
        for(int branchCount:List.of(1,2)){
            var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(branchCount,CrossSection.RoadClass.HIGHWAY));
            var graph=graph(host);var original=snapshot(graph);
            var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,TaperMode.LANE_DROP),free(new Point3(400,64,140)),List.of(point(240,64,110)))
                    .withProfile(profile(branchCount,CrossSection.RoadClass.RAMP));
            boolean rejected=false;try{FreeRampPlanner.plan(graph,OWNER,d);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("没有剩余机动车道");}
            check(rejected&&snapshot(graph).equals(original),"a purely one-way road cannot become an empty shoulder-only shell: "+branchCount+" -> "+branchCount);
        }
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(3,CrossSection.RoadClass.HIGHWAY));var graph=graph(host);
        var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,TaperMode.LANE_DROP),free(new Point3(400,64,140)),List.of(point(240,64,110)))
                .withProfile(profile(2,CrossSection.RoadClass.RAMP));
        apply(graph,FreeRampPlanner.plan(graph,OWNER,d));var branch=route(graph,d.alignmentId()).get(0);
        var downstream=route(graph,host.edge().alignment()).stream().filter(s->s.start().id().equals(branch.start().socket().hostNode())).findFirst().orElseThrow();
        check(activeLanes(downstream,40)==1&&Math.abs(motorWidth(downstream,40)-4)<1e-6,"three-lane host sending two lanes to a ramp leaves one physical four-metre lane");
        check(Math.abs(motorWidth(branch,0)-8)<1e-6,"two-lane branch retains eight metres of actual motor-lane pavement at the split");
        check(route(graph,host.edge().alignment()).stream().anyMatch(s->LaneJunctions.sitsOnLane(branch.start(),s)),"multi-lane borrowed branch remains attached to the original outer carriageway");
    }
    static CrossSection twoWayProfile(int count){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        for(int i=0;i<count;i++)bands.add(new CrossSection.Band("r"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,0,"splineroads:road/asphalt"));
        for(int i=0;i<count;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("right",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
        return new CrossSection("free_two_way_"+count,1,bands,false,Map.of(),CrossSection.RoadClass.HIGHWAY);
    }
    static CrossSection reverseProfile(CrossSection original){
        return new CrossSection(original.id()+"_reverse",original.version(),original.bands().stream().map(b->
                new CrossSection.Band(b.id(),b.kind(),b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:b.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:CrossSection.Flow.NONE,b.width(),b.height(),b.material())).toList(),original.dashedCenter(),original.markings(),original.roadClass());
    }
    static TerminalSpec terminal(RoadGraph.Segment host,double station,CrossSection.Flow flow){
        int side=flow==CrossSection.Flow.FORWARD?1:-1;
        var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.flow()==flow).max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
        return new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),station,lane.id(),side,TaperMode.LANE_DROP,32,14,host.ribbon().station(station).at(lane.center()),null);
    }
    static RoadGraph.Segment at(RoadGraph graph,UUID alignment,double station){
        return route(graph,alignment).stream().filter(s->station>=s.edge().paintPhase()-1e-7&&station<=s.edge().paintPhase()+s.ribbon().length()+1e-7).findFirst().orElseThrow();
    }
    static int flowCount(RoadGraph graph,UUID alignment,double station,CrossSection.Flow flow){
        var road=at(graph,alignment,station);var row=road.ribbon().station(station-road.edge().paintPhase());
        return (int)LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==flow&&row.at(l.center()-l.width()/2).distance(row.at(l.center()+l.width()/2))>.1).count();
    }
    private static void wholeDirectionDeparture(){
        for(int count:new int[]{1,2})for(boolean backwards:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true})for(boolean seam:new boolean[]{false,true}){
            var flow=backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var other=backwards?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var section=twoWayProfile(count).withLighting(StreetLights.Config.DEFAULT);
            boolean central=count==2&&!backwards&&!reverse;
            if(central)section=new CrossSection(section.id(),section.version(),section.bands().stream().map(b->b.id().equals("median")
                    ?new CrossSection.Band(b.id(),CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2,0,"minecraft:grass_block"):b).toList(),false,Map.of(),section.roadClass()).withLighting(StreetLights.Config.DEFAULT);
            var host=road(new Point3(0,64,0),new Point3(320,64,0),section);
            var graph=RoadGraph.restore(1,RoadJunctions.workSections(host,64));var before=snapshot(graph);
            var terminal=terminal(host,backwards?(seam?256:240):(seam?64:80),flow);var free=free(new Point3(backwards?50:270,64,backwards?-110:110));
            var d=new FreeRampDraft(UUID.randomUUID(),reverse?free:terminal,reverse?terminal:free,List.of(),profile(count,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);d=plan.draft();
            var signId=InterchangeSigns.freeRampSignId(d.alignmentId());
            check(graph.edges().stream().flatMap(e->e.gantries().stream()).noneMatch(g->g.id().equals(signId)),"taking every same-direction lane has no false straight/exit FORK, including work-section seams");
            double upstream=backwards?288:32,downstream=backwards?32:288;
            check(flowCount(graph,host.edge().alignment(),upstream,flow)==count,"all borrowed lanes remain before the departure");
            check(flowCount(graph,host.edge().alignment(),downstream,flow)==0,"taking every lane of one direction closes it across all downstream work pieces");
            check(flowCount(graph,host.edge().alignment(),downstream,other)==count,"the opposing carriageway is retained as a real one-way road");
            for(var saved:route(graph,host.edge().alignment()))check(GraphStorage.readSegment(GraphStorage.writeSegment(saved)).equals(saved),"whole-direction host tapers survive world save exactly");
            var down=at(graph,host.edge().alignment(),downstream);
            check(LaneTapers.oneWayFlow(down.edge().profile(),down.ribbon().station(downstream-down.edge().paintPhase()))==other,"effective direction is derived from paved lanes rather than closed nominal bands");
            check(!RoadPaint.directionArrows(down,down.ribbon(),List.of()).isEmpty(),"the newly one-way portion receives travel-direction arrows");
            int lampSide=other==CrossSection.Flow.FORWARD?1:-1;var lamps=StreetLights.candidates(down,0,0);
            check(!lamps.isEmpty()&&lamps.stream().allMatch(l->lampSide*l.foot().z()>0&&lampSide*l.inward().z()<-.99),"inherited BOTH lighting follows the traffic-right verge of the remaining carriageway");
            check(lamps.stream().noneMatch(l->l.style()==1),"a newly one-way reach never keeps a central dual-arm lamp");
            var up=at(graph,host.edge().alignment(),upstream);var upstreamLamps=StreetLights.candidates(up,0,0);
            check(upstreamLamps.stream().anyMatch(l->l.inward().z()>.99)&&upstreamLamps.stream().anyMatch(l->l.inward().z()<-.99),"the unaffected two-way reach keeps both lighting sides");
            if(central)check(upstreamLamps.stream().anyMatch(l->l.style()==1),"green median fixture originally has a central dual-arm light");
            for(var choice:List.of(StreetLights.Side.OFF,StreetLights.Side.LEFT,StreetLights.Side.RIGHT)){
                var explicit=new RoadGraph.Segment(down.start(),down.end(),down.edge().withProfile(down.edge().profile().withLighting(new StreetLights.Config(choice,24))));
                var chosen=StreetLights.candidates(explicit,0,0);
                check(choice==StreetLights.Side.OFF?chosen.isEmpty():!chosen.isEmpty()&&chosen.stream().allMatch(l->l.inward().z()*(choice==StreetLights.Side.LEFT?1:-1)>.99),"explicit OFF / LEFT / RIGHT lighting survives local traffic conversion: "+choice);
            }
            requireSockets(graph,"whole-direction departure");
            var built=snapshot(graph);graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);
            check(snapshot(graph).equals(before),"one undo restores every host work section after whole-direction departure");
            graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);check(snapshot(graph).equals(built),"redo restores the exact whole-direction transaction");
            var edited=terminal.withStation(terminal.hostStation()+(backwards?-8:8));
            var edit=FreeRampPlanner.plan(graph,OWNER,reverse?d.withEndTerminal(edited):d.withStartTerminal(edited));apply(graph,edit);
            check(flowCount(graph,host.edge().alignment(),downstream,flow)==0,"sliding a saved departure preserves complete lane conservation");
            check(graph.edges().stream().flatMap(e->e.gantries().stream()).noneMatch(g->g.id().equals(signId)),"sliding a complete departure does not recreate a false FORK");
            requireSockets(graph,"re-edited whole-direction departure");
            var removal=FreeRampPlanner.remove(graph,route(graph,d.alignmentId()));graph.replace(graph.revision(),removal.before(),removal.after(),OWNER,true);
            check(flowCount(graph,host.edge().alignment(),downstream,flow)==count&&flowCount(graph,host.edge().alignment(),downstream,other)==count,"deleting the ramp restores both traffic directions");
        }
        var host=road(new Point3(0,64,0),new Point3(320,64,0),twoWayProfile(1));var graph=graph(host);var before=snapshot(graph);
        var tooWide=draft(terminal(host,80,CrossSection.Flow.FORWARD),free(new Point3(270,64,110)),List.of()).withProfile(profile(2,CrossSection.RoadClass.RAMP));
        boolean rejected=false;try{FreeRampPlanner.plan(graph,OWNER,tooWide);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("车道不足");}
        check(rejected&&snapshot(graph).equals(before),"a two-lane ramp cannot borrow the only one lane of that direction");
        var oneWay=road(new Point3(0,64,0),new Point3(64,64,0),profile(2,CrossSection.RoadClass.HIGHWAY).withLighting(StreetLights.Config.DEFAULT));
        var both=StreetLights.candidates(oneWay,0,0);
        check(both.stream().anyMatch(l->l.inward().z()>.99)&&both.stream().anyMatch(l->l.inward().z()<-.99),"an originally one-way road with explicitly chosen BOTH lighting is unchanged");
    }
    private static void borrowedBranchSigns(){
        for(boolean backwards:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var flow=backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var host=road(new Point3(0,64,0),new Point3(320,64,0),twoWayProfile(2));
            var graph=RoadGraph.restore(1,RoadJunctions.workSections(host,64));
            var terminal=terminal(host,backwards?256:64,flow);var open=free(new Point3(backwards?40:280,64,backwards?-110:110));
            var d=new FreeRampDraft(UUID.randomUUID(),reverse?open:terminal,reverse?terminal:open,List.of(),profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);d=plan.draft();
            var signId=InterchangeSigns.freeRampSignId(d.alignmentId());
            var owner=graph.edges().stream().filter(e->e.gantries().stream().anyMatch(g->g.id().equals(signId))).map(e->graph.segment(e.id())).findFirst().orElse(null);
            check(owner!=null,"a partial borrowed departure at a work-section seam still has a real straight/exit FORK");
            var sign=owner.edge().gantries().stream().filter(g->g.id().equals(signId)).findFirst().orElseThrow();
            var key=SignText.fields(sign,owner.edge().profile()).stream().filter(f->f.key().endsWith("/MAIN")).findFirst().orElseThrow().key();
            var authored=SignText.update(sign,SignText.validate(SignText.fields(sign,owner.edge().profile()),Map.of(key,"玩家目的地")));
            graph.replace(graph.revision(),List.of(owner),List.of(new RoadGraph.Segment(owner.start(),owner.end(),owner.edge().withGantries(owner.edge().gantries().stream().map(g->g.id().equals(signId)?authored:g).toList()))),OWNER,true);
            var shifted=(reverse?d.endTerminal():d.startTerminal()).withStation(terminal.hostStation()+(backwards?-8:8));
            var edit=FreeRampPlanner.plan(graph,OWNER,reverse?d.withEndTerminal(shifted):d.withStartTerminal(shifted));apply(graph,edit);d=edit.draft();
            var kept=graph.edges().stream().flatMap(e->e.gantries().stream()).filter(g->g.id().equals(signId)).findFirst().orElse(null);
            check(kept!=null&&kept.legends().equals(authored.legends()),"moving a partial borrowed departure preserves its actual fork sign and authored text");
            double downstream=backwards?32:288;
            check(flowCount(graph,host.edge().alignment(),downstream,flow)==1,"the partial departure retains one real straight lane");
            var whole=FreeRampPlanner.plan(graph,OWNER,d.withProfile(profile(2,CrossSection.RoadClass.RAMP)));apply(graph,whole);
            check(flowCount(graph,host.edge().alignment(),downstream,flow)==0&&graph.edges().stream().flatMap(e->e.gantries().stream()).noneMatch(g->g.id().equals(signId)),"taking the remaining straight lane atomically removes the obsolete FORK");
            graph.replace(graph.revision(),whole.after(),whole.before(),OWNER,true);
            check(graph.edges().stream().flatMap(e->e.gantries().stream()).anyMatch(g->g.equals(kept)),"undo restores the real partial fork and its exact authored sign");
        }
    }
    private static void oppositeArrival(){
        for(int count:new int[]{1,2})for(boolean backwards:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var flow=backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var other=backwards?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var section=profile(2,CrossSection.RoadClass.HIGHWAY);if(backwards)section=reverseProfile(section);
            var host=road(new Point3(0,64,0),new Point3(320,64,0),section);
            var graph=RoadGraph.restore(1,RoadJunctions.workSections(host,64));var before=snapshot(graph);
            var terminal=terminal(host,backwards?120:200,flow).withOppositeFlow(true);
            var free=free(new Point3(backwards?10:310,64,backwards?110:-110));
            var d=new FreeRampDraft(UUID.randomUUID(),reverse?terminal:free,reverse?free:terminal,List.of(),profile(count,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            check(FreeRampGeometry.canChooseArrivalDirection(terminal,graph,d.alignmentId()),"the single-flow host exposes both arrival choices");
            var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);d=plan.draft();
            var saved=reverse?d.startTerminal():d.endTerminal();
            check(saved.oppositeFlow()&&FreeRampGeometry.canChooseArrivalDirection(saved,graph,d.alignmentId()),"reverse arrival survives normalization and remains editable against its own generated lanes");
            for(var part:route(graph,d.alignmentId()))check(GraphStorage.readSegment(GraphStorage.writeSegment(part)).equals(part),"saved ramp work pieces retain the opposing terminal contract");
            double upstream=backwards?32:288,downstream=backwards?288:32;
            check(flowCount(graph,host.edge().alignment(),downstream,other)==count&&flowCount(graph,host.edge().alignment(),downstream,flow)==2,"reverse arrival adds a real opposing carriageway after the inlet");
            check(flowCount(graph,host.edge().alignment(),upstream,other)==0&&flowCount(graph,host.edge().alignment(),upstream,flow)==2,"the other side of the inlet remains the original one-way road");
            var branch=route(graph,d.alignmentId());var joined=reverse?branch.get(0):branch.get(branch.size()-1);
            var tangent=joined.curve().tangent(reverse?0:1).mul(reverse?-1:1);
            check(tangent.x()*(backwards?1:-1)>0&&Math.abs(tangent.z())<1e-6,"actual vehicle travel enters the new opposing lanes tangentially");
            requireSockets(graph,"reverse arrival");
            for(var road:route(graph,host.edge().alignment()))for(double local:new double[]{0,road.ribbon().length()/2,road.ribbon().length()}){
                var row=road.ribbon().station(local);var original=host.ribbon().station(road.edge().paintPhase()+local);
                for(var old:LaneTapers.lanes(host.edge().profile())){
                    var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(old.id())).findFirst().orElseThrow();
                    check(row.at(lane.center()).distance(original.at(old.center()))<1e-6,"reverse addition never shifts existing traffic lanes");
                }
            }
            var built=snapshot(graph);graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);check(snapshot(graph).equals(before),"one undo removes every opposing lane and inlet work piece");
            graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);check(snapshot(graph).equals(built),"one redo restores the exact opposing-inlet transaction");
            var moved=saved.withStation(saved.hostStation()+(backwards?-8:8));
            var reedit=FreeRampPlanner.plan(graph,OWNER,reverse?d.withStartTerminal(moved):d.withEndTerminal(moved));apply(graph,reedit);
            check(flowCount(graph,host.edge().alignment(),downstream,other)==count,"re-editing an opposing inlet does not duplicate or reverse its lanes");
            requireSockets(graph,"re-edited reverse arrival");
            var removal=FreeRampPlanner.remove(graph,route(graph,d.alignmentId()));graph.replace(graph.revision(),removal.before(),removal.after(),OWNER,true);
            check(flowCount(graph,host.edge().alignment(),downstream,other)==0&&flowCount(graph,host.edge().alignment(),downstream,flow)==2,"deleting the inlet restores the original one-way road");
        }
    }
    private static void arrivalDirectionEdits(){
        for(int count:new int[]{1,2})for(boolean reverse:new boolean[]{false,true}){
            var host=road(new Point3(0,64,0),new Point3(320,64,0),profile(2,CrossSection.RoadClass.HIGHWAY));var graph=graph(host);
            var terminal=terminal(host,200,CrossSection.Flow.FORWARD).withOppositeFlow(true);
            var open=free(new Point3(310,64,-110));
            var draft=new FreeRampDraft(UUID.randomUUID(),reverse?terminal:open,reverse?open:terminal,List.of(),profile(count,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            var initial=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,initial);draft=initial.draft();
            for(boolean opposite:new boolean[]{false,true}){
                var end=(reverse?draft.startTerminal():draft.endTerminal()).withOppositeFlow(opposite);
                var remote=free(new Point3(opposite?310:10,64,opposite?-110:110));
                var changed=reverse?draft.withStartTerminal(end).withEndTerminal(remote):draft.withStartTerminal(remote).withEndTerminal(end);
                var plan=FreeRampPlanner.plan(graph,OWNER,changed);apply(graph,plan);draft=plan.draft();
                var saved=reverse?draft.startTerminal():draft.endTerminal();
                check(saved.oppositeFlow()==opposite&&saved.side()==(opposite?-1:1),"arrival direction changes persist the new physical side rather than the old side");
                check(flowCount(graph,host.edge().alignment(),32,CrossSection.Flow.REVERSE)==(opposite?count:0)
                        &&flowCount(graph,host.edge().alignment(),288,CrossSection.Flow.FORWARD)==(opposite?2:2+count),"switching arrival direction restores old bands before adding the replacement direction");
                requireSockets(graph,"arrival direction toggled on an already built ramp");
            }
        }
    }
    private static void throughDependencies(){
        for(boolean reverseOnly:new boolean[]{false,true}){
            var host=road(new Point3(0,64,0),new Point3(320,64,0),twoWayProfile(1));
            var following=road(host.end().position(),new Point3(400,64,0),reverseOnly?reverseProfile(profile(1,CrossSection.RoadClass.HIGHWAY)):twoWayProfile(1));
            following=new RoadGraph.Segment(host.end(),following.end(),new RoadGraph.Edge(following.edge().id(),OWNER,host.end().id(),following.end().id(),following.edge().out(),following.edge().in(),following.edge().profile(),5,RoadGraph.Structure.ELEVATED));
            var graph=graph(host,following);var before=snapshot(graph);
            var d=draft(terminal(host,80,CrossSection.Flow.FORWARD),free(new Point3(180,64,110)),List.of());
            boolean rejected=false;try{var plan=FreeRampPlanner.plan(graph,OWNER,d);if(reverseOnly)apply(graph,plan);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("下游道路");}
            check(reverseOnly?!rejected:rejected&&snapshot(graph).equals(before),"whole-direction departure checks actual onward traffic instead of rejecting every connected road");
        }
        var host=road(new Point3(0,64,0),new Point3(320,64,0),twoWayProfile(1));var graph=graph(host);
        var dependent=draft(terminal(host,220,CrossSection.Flow.FORWARD).withTaperMode(TaperMode.AUXILIARY),free(new Point3(300,64,100)),List.of());
        apply(graph,FreeRampPlanner.plan(graph,OWNER,dependent));var before=snapshot(graph);
        var first=draft(terminal(host,80,CrossSection.Flow.FORWARD),free(new Point3(180,64,110)),List.of());
        boolean rejected=false;try{FreeRampPlanner.plan(graph,OWNER,first);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("依赖此方向");}
        check(rejected&&snapshot(graph).equals(before),"whole-direction departure cannot strand an existing downstream ramp");
        var twoWay=road(new Point3(0,64,0),new Point3(320,64,0),twoWayProfile(1));var unchanged=graph(twoWay);
        var opposing=draft(free(new Point3(310,64,-110)),terminal(twoWay,200,CrossSection.Flow.FORWARD).withOppositeFlow(true),List.of());
        rejected=false;try{FreeRampPlanner.plan(unchanged,OWNER,opposing);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("单向主路");}
        check(rejected&&unchanged.edges().size()==1,"opposing arrival cannot overwrite an existing opposing carriageway");
    }
    private static void openContinuations(){
        for(boolean atStart:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var host=road(new Point3(0,64,0),new Point3(100,64,0),profile(1,CrossSection.RoadClass.RAMP));var graph=graph(host);
            var node=atStart?host.start():host.end();
            var continuation=new TerminalSpec(TerminalKind.FREE_NODE,host.edge().id(),host.edge().alignment(),atStart?0:100,"",0,TaperMode.AUXILIARY,32,14,node.position(),node.id());
            var open=free(new Point3(atStart?-180:280,64,35));
            boolean first=atStart==reverse;
            var d=new FreeRampDraft(UUID.randomUUID(),first?continuation:open,first?open:continuation,List.of(),profile(1,CrossSection.RoadClass.RAMP),RoadGraph.Structure.ELEVATED,5,false,reverse);
            var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);d=plan.draft();var branch=route(graph,d.alignmentId());
            var joined=first?branch.get(0):branch.get(branch.size()-1);var endpoint=first?joined.start():joined.end();
            check(endpoint.id().equals(node.id())&&endpoint.socket()==null&&!endpoint.oneSide(),"free-node continuation reuses the real port without a T junction or fake socket");
            var tangent=joined.curve().tangent(first?0:1);check(Math.abs(tangent.z())<1e-6&&tangent.x()*(first?(atStart?-1:1):(atStart?1:-1))>0,"continued geometry shares the host endpoint tangent");
            check(FreeRampGeometry.isOpenNode(node.id(),graph,d.alignmentId())&&!FreeRampGeometry.isOpenNode(node.id(),graph,null),"re-editing ignores its own connection while a new road cannot claim the used port");
            check(FreeRampGeometry.preview(d,graph).valid(),"saved continuation previews against its own shared node");
            var moved=open.withPosition(open.freePosition().add(new Point3(0,0,5)));
            var reedit=FreeRampPlanner.plan(graph,OWNER,first?d.withEndTerminal(moved):d.withStartTerminal(moved));apply(graph,reedit);
            check(graph.edges().stream().filter(e->e.start().equals(node.id())||e.end().equals(node.id())).count()==2,"re-editing preserves exactly one continued road at the port");
            var competing=new FreeRampDraft(UUID.randomUUID(),d.startTerminal(),d.endTerminal(),List.of(),d.profile(),d.structure(),5,false,reverse);
            var before=snapshot(graph);boolean rejected=false;
            try{FreeRampPlanner.plan(graph,OWNER,competing);}catch(IllegalArgumentException ex){rejected=ex.getMessage().contains("开放端口");}
            check(rejected&&snapshot(graph).equals(before),"a separately authored road cannot overwrite a connected continuation port");
        }
    }
    private static void surfaceJunction(){
        var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
        bands.add(0,new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var profile=new CrossSection("free_surface",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        var host=road(new Point3(0,64,0),new Point3(400,64,0),profile);var graph=graph(host);
        var d=draft(free(new Point3(200,64,150)),terminal(host,200,TerminalKind.SURFACE_JUNCTION,TaperMode.AUXILIARY),List.of());
        var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);var own=route(graph,d.alignmentId());var node=own.get(own.size()-1).end();
        var arms=graph.edges().stream().map(e->graph.segment(e.id())).filter(s->s.start().id().equals(node.id())||s.end().id().equals(node.id())).toList();
        check(node.oneSide()&&node.socket()==null&&arms.size()==3,"surface terminal becomes a shared one-sided T-junction node");
        var hub=RoadJunctions.hub(node,arms);check(hub!=null,"surface terminal has a real junction surface");
        check(hub.paint().stream().anyMatch(p->p.kind()==JunctionMarkings.Kind.STOP),"surface junction generates an actual stop line");
        check(hub.paint().stream().anyMatch(p->p.kind()==JunctionMarkings.Kind.CROSSWALK),"host sidewalks continue across the surface ramp mouth as a zebra crossing");
        check(arms.stream().allMatch(s->s.edge().tapers().isEmpty()),"surface terminal does not invent motorway taper or gore topology");
    }
    private static void noShoulderCenters(){
        var originalProfile=profile(3,CrossSection.RoadClass.HIGHWAY);
        var bare=new CrossSection("free_bare",1,originalProfile.bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR).toList(),false,Map.of(),CrossSection.RoadClass.HIGHWAY);
        var host=road(new Point3(0,64,0),new Point3(500,64,0),bare);var graph=graph(host);
        var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY),free(new Point3(400,64,140)),List.of(point(240,64,110)));
        var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);
        for(double station:List.of(70d,85d,99d,120d)){
            var segment=route(graph,host.edge().alignment()).stream().filter(s->station>=s.edge().paintPhase()-1e-6&&station<=s.edge().paintPhase()+s.ribbon().length()+1e-6).findFirst().orElseThrow();
            var row=segment.ribbon().station(station-segment.edge().paintPhase());
            for(var lane:LaneTapers.lanes(bare)){
                var changed=LaneTapers.lanes(segment.edge().profile()).stream().filter(l->l.id().equals(lane.id())).findFirst().orElseThrow();
                check(row.at(changed.center()).distance(host.ribbon().station(station).at(lane.center()))<1e-6,"auxiliary lane preserves every old lane center on a host without shoulders");
            }
        }
    }
    private static void forkMerge(){
        var host=road(new Point3(0,64,100),new Point3(500,64,100),profile(1,CrossSection.RoadClass.RAMP));var graph=graph(host);
        var d=draft(free(new Point3(20,64,240)),terminal(host,300,TerminalKind.RAMP_FORK,TaperMode.LANE_DROP),List.of(point(150,64,210)));
        var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);var route=route(graph,d.alignmentId());var end=route.get(route.size()-1).end();
        check(end.socket()!=null,"ramp fork is a lane socket, not an ordinary intersection");
        var down=route(graph,host.edge().alignment()).stream().filter(s->s.start().id().equals(end.socket().hostNode())).findFirst().orElseThrow();
        check(activeLanes(down,down.ribbon().length()/2)==2,"two one-lane ramp inputs continue as two physical lanes");
        check(Math.abs(motorWidth(down,down.ribbon().length()/2)-8)<1e-6,"1+1 ramp merge continues as a full eight-metre two-lane carriageway");
        check(!end.oneSide(),"ramp Y merge does not create a T-junction stop line");
    }
    private static void sameHostAndEdit(){
        var host=road(new Point3(0,64,0),new Point3(650,64,0),profile(3,CrossSection.RoadClass.HIGHWAY));var graph=graph(host);
        var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY),terminal(host,500,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY),List.of(point(270,64,150),point(380,64,150)));
        var plan=FreeRampPlanner.plan(graph,OWNER,d);apply(graph,plan);var own=route(graph,d.alignmentId());
        check(!own.get(0).start().socket().hostNode().equals(own.get(own.size()-1).end().socket().hostNode()),"same-host endpoints are resolved together into two distinct stations");
        var a=d.startTerminal();var moved=new TerminalSpec(a.kind(),a.hostRoadId(),a.hostAlignmentId(),130,a.laneId(),a.side(),a.taperMode(),48,a.noseGuardLength(),a.freePosition(),a.snapNodeId());
        var edited=new FreeRampDraft(d.alignmentId(),moved,d.endTerminal(),d.waypoints(),d.profile(),d.structure(),d.clearance(),false,false);
        var edit=FreeRampPlanner.plan(graph,OWNER,edited);apply(graph,edit);
        check(route(graph,d.alignmentId()).stream().allMatch(s->s.edge().freeRamp().startTerminal().hostStation()==130),"sliding a saved terminal updates authoritative station on all work pieces");
        var deletion=FreeRampPlanner.remove(graph,route(graph,d.alignmentId()));graph.replace(graph.revision(),deletion.before(),deletion.after(),OWNER,true);
        check(route(graph,d.alignmentId()).isEmpty(),"deleting a saved ramp removes all its segments");
        check(route(graph,host.edge().alignment()).stream().allMatch(s->s.edge().tapers().isEmpty()&&s.edge().profile().bands().stream().noneMatch(b->b.id().contains("free_"+d.alignmentId()))),"deletion cleans only the ramp-owned tapers and added host bands");
    }
    private static void hostFollowing(){
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(3,CrossSection.RoadClass.HIGHWAY));var graph=graph(host);
        var d=draft(terminal(host,100,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY),free(new Point3(400,68,140)),List.of(point(240,68,110)));
        apply(graph,FreeRampPlanner.plan(graph,OWNER,d));var before=route(graph,host.edge().alignment());var delta=new Point3(0,2,0);
        var moved=before.stream().map(s->s.reshaped(s.start().moved(s.start().position().add(delta)),s.end().moved(s.end().position().add(delta)),s.edge().out().add(delta),s.edge().in().add(delta))).toList();
        var followed=FreeRampPlanner.follow(graph,new EditHistory.Change(UUID.randomUUID(),before,moved));
        graph.replace(graph.revision(),followed.before(),followed.after(),OWNER,true);var branch=route(graph,d.alignmentId()).get(0);
        check(Math.abs(branch.start().position().y()-66)<1e-3,"moving a host rebuilds the dependent free-ramp endpoint at the new elevation");
        check(branch.edge().freeRamp().waypoints().equals(d.waypoints()),"host following preserves manually authored waypoint heights");
    }
    private static void bankedSocket(){
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(2,CrossSection.RoadClass.RAMP));
        var bank=new FreeRampDraft(host.edge().alignment(),free(host.start().position()),free(host.end().position()),List.of(),host.edge().profile(),host.edge().structure(),5,false,false)
                .withSurfaceFrames(List.of(new FreeRampDraft.SurfaceFrame(0,0,.04),new FreeRampDraft.SurfaceFrame(500,0,.04)));
        host=new RoadGraph.Segment(host.start(),host.end(),host.edge().withFreeRamp(bank));var graph=graph(host);
        var d=draft(terminal(host,100,TerminalKind.RAMP_FORK,TaperMode.LANE_DROP),free(new Point3(400,64,140)),List.of(point(240,64,110)));
        apply(graph,FreeRampPlanner.plan(graph,OWNER,d));var socket=route(graph,d.alignmentId()).get(0).start();
        var hosts=route(graph,host.edge().alignment());
        check(hosts.stream().anyMatch(s->LaneJunctions.sitsOnLane(socket,s)),"banked fork socket accepts the actual lane surface height");
        var wrong=socket.moved(socket.position().add(new Point3(0,.2,0)));
        check(hosts.stream().noneMatch(s->LaneJunctions.sitsOnLane(wrong,s)),"banked fork socket rejects a vertically detached endpoint");
    }
    private static void surfaceHostFollowing(){
        var host=road(new Point3(0,64,0),new Point3(400,64,0),profile(3,CrossSection.RoadClass.ORDINARY));var graph=graph(host);
        var draft=draft(free(new Point3(200,64,150)),terminal(host,200,TerminalKind.SURFACE_JUNCTION,TaperMode.AUXILIARY),List.of());
        apply(graph,FreeRampPlanner.plan(graph,OWNER,draft));var original=snapshot(graph);var before=route(graph,host.edge().alignment());var delta=new Point3(0,2,0);
        var moved=before.stream().map(s->s.reshaped(s.start().moved(s.start().position().add(delta)),s.end().moved(s.end().position().add(delta)),s.edge().out().add(delta),s.edge().in().add(delta))).toList();
        var change=FreeRampPlanner.follow(graph,new EditHistory.Change(UUID.randomUUID(),before,moved));graph.replace(graph.revision(),change.before(),change.after(),OWNER,true);
        var branch=route(graph,draft.alignmentId());var endpoint=branch.get(branch.size()-1).end();
        check(endpoint.position().y()==66&&route(graph,host.edge().alignment()).stream().allMatch(s->s.start().id().equals(endpoint.id())?s.start().equals(endpoint):s.end().equals(endpoint)),"moving a surface host restores one identical junction node for all three arms");
        graph.replace(graph.revision(),change.after(),change.before(),OWNER,true);check(snapshot(graph).equals(original),"one undo restores the complete moved surface junction");
    }
    private static void nestedFollowing(){
        var graph=new RoadGraph();var parent=draft(free(new Point3(0,64,0)),free(new Point3(600,64,0)),List.of());
        apply(graph,FreeRampPlanner.plan(graph,OWNER,parent));var host=route(graph,parent.alignmentId()).get(0);
        var child=draft(terminal(host,160,TerminalKind.RAMP_FORK,TaperMode.AUXILIARY),free(new Point3(480,64,160)),List.of(point(300,64,120)));
        apply(graph,FreeRampPlanner.plan(graph,OWNER,child));var original=snapshot(graph);
        var raised=parent.withStartTerminal(free(new Point3(0,66,0))).withEndTerminal(free(new Point3(600,66,0)));
        var replacement=FreeRampPlanner.plan(graph,OWNER,raised);
        var change=FreeRampPlanner.follow(graph,replacement.change(),Set.of(parent.alignmentId()));
        graph.replace(graph.revision(),change.before(),change.after(),OWNER,true);
        var branch=route(graph,child.alignmentId()).get(0);var finalHosts=route(graph,parent.alignmentId());
        check(Math.abs(branch.start().position().y()-66)<1e-6,"editing a saved parent ramp reattaches its existing fork at the new elevation");
        check(finalHosts.stream().anyMatch(s->LaneJunctions.sitsOnLane(branch.start(),s)),"nested fork has a valid socket after parent segment IDs and split stations change");
        check(branch.edge().freeRamp().waypoints().equals(child.waypoints()),"nested following keeps child authored waypoint intent");
        graph.replace(graph.revision(),change.after(),change.before(),OWNER,true);
        check(snapshot(graph).equals(original),"one undo restores the parent ramp, child fork and original cuts together");
    }
    private static void propertyPreservation(){
        var graph=new RoadGraph();var draft=draft(free(new Point3(0,64,0)),free(new Point3(400,64,0)),List.of());
        apply(graph,FreeRampPlanner.plan(graph,OWNER,draft));var original=route(graph,draft.alignmentId()).get(0);
        var sign=new Gantries.Gantry(UUID.randomUUID(),new Point3(100,64,0),5,Gantries.Kind.SIGN,false,"Destination","Route",128);
        var furnished=new RoadGraph.Segment(original.start(),original.end(),original.edge().withGantries(List.of(sign)));
        graph.replace(graph.revision(),List.of(original),List.of(furnished),OWNER,true);
        var change=FreeRampPlanner.properties(graph,Set.of(draft.alignmentId()),p->p.withRoadName("Airport Link").withSpeedLimit(60));
        graph.replace(graph.revision(),change.before(),change.after(),OWNER,true);var renamed=graph.segment(furnished.edge().id());
        check(renamed.curve().equals(furnished.curve())&&renamed.edge().gantries().equals(List.of(sign)),"road name and limit preserve generated geometry and authored signs");
        check(renamed.edge().profile().roadName().equals("Airport Link")&&renamed.edge().freeRamp().profile().roadName().equals("Airport Link")&&renamed.edge().freeRamp().profile().speedLimit()==60,"ordinary property edits update the saved ramp intent");
        var adminPlan=FreeRampPlanner.plan(graph,UUID.randomUUID(),renamed.edge().freeRamp());
        check(adminPlan.after().stream().filter(s->s.edge().alignment().equals(draft.alignmentId())).allMatch(s->s.edge().owner().equals(OWNER)),"administrator edits preserve the existing ramp owner");
    }
    private static void adjacentAuxiliarySockets(){
        for(boolean arrival:new boolean[]{false,true})for(int count:new int[]{1,2}){
            var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();
            var host=road(new Point3(0,66.4,0),new Point3(700,66.4,0),section);var graph=graph(host);
            var a=terminal(host,300,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY);
            var open=free(new Point3(arrival?150:450,56,150));
            var first=draft(arrival?open:a,arrival?a:open,List.of()).withProfile(profile(count,CrossSection.RoadClass.RAMP)).withAutoElevation(true).withStructure(RoadGraph.Structure.AUTO);
            var firstPlan=FreeRampPlanner.plan(graph,OWNER,first);apply(graph,firstPlan);first=firstPlan.draft();
            var oldSocket=route(graph,first.alignmentId()).stream().flatMap(s->java.util.stream.Stream.of(s.start(),s.end())).filter(n->n.socket()!=null).findFirst().orElseThrow();
            double station=arrival?310:290;
            var b=terminal(host,station,TerminalKind.LANE_TAPER,TaperMode.AUXILIARY);
            var remote=free(new Point3(station+(arrival?150:-150),76,150));
            var second=draft(arrival?b:remote,arrival?remote:b,List.of()).withProfile(profile(count,CrossSection.RoadClass.RAMP)).withAutoElevation(true).withStructure(RoadGraph.Structure.AUTO);
            var secondPlan=FreeRampPlanner.plan(graph,OWNER,second);
            var together=FreeRampPlanner.follow(graph,secondPlan.change(),Set.of(second.alignmentId()));
            graph.replace(graph.revision(),together.before(),together.after(),OWNER,true);
            requireSockets(graph,"overlapping auxiliary tapers after a nearby entry/exit");
            check(graph.node(oldSocket.id()).position().distance(oldSocket.position())<1e-7,"new adjacent auxiliary lane must not move the existing ramp endpoint");
            second=route(graph,second.alignmentId()).get(0).edge().freeRamp();
            check(FreeRampGeometry.dependencies(second).contains(first.alignmentId()),"the new auxiliary lane records its actual generated predecessor");
            var path=CircularRoute.ribbon(route(graph,first.alignmentId()).stream().map(RoadGraph.Segment::curve).toList());
            var middle=path.station(path.length()/2).center().add(new Point3(.2,0,.2));
            var edited=first.withWaypoints(List.of(new RampWaypoint(middle,ElevationMode.AUTO,1)));
            var change=FreeRampPlanner.follow(graph,FreeRampPlanner.plan(graph,OWNER,edited).change(),Set.of(first.alignmentId()));
            graph.replace(graph.revision(),change.before(),change.after(),OWNER,true);
            requireSockets(graph,"re-editing the older auxiliary lane restores its original insertion slot");
            var beforeDelete=snapshot(graph);var removal=FreeRampPlanner.remove(graph,route(graph,first.alignmentId()));
            graph.replace(graph.revision(),removal.before(),removal.after(),OWNER,true);
            check(route(graph,first.alignmentId()).isEmpty()&&!route(graph,second.alignmentId()).isEmpty(),"removing an auxiliary predecessor keeps its dependent ramp");
            requireSockets(graph,"deleting an auxiliary predecessor reattaches the remaining ramp");
            graph.replace(graph.revision(),removal.after(),removal.before(),OWNER,true);
            check(snapshot(graph).equals(beforeDelete),"one undo restores both auxiliary lane contracts and all host work pieces");
        }
    }
    private static void requireSockets(RoadGraph graph,String context){
        var all=graph.edges().stream().map(e->graph.segment(e.id())).toList();var checked=new HashSet<UUID>();
        for(var road:all)for(var node:List.of(road.start(),road.end()))if(node.socket()!=null&&checked.add(node.id())){
            check(all.stream().anyMatch(host->LaneJunctions.sitsOnLane(node,host)),context+": "+node.socket().lane());
            check(!FreeRampGeometry.isOpenNode(node.id(),graph,null),"a lane socket must never be offered as an open continuation node");
        }
    }
    static int activeLanes(RoadGraph.Segment road,double station){
        var row=road.ribbon().station(station);return (int)LaneTapers.lanes(road.edge().profile()).stream().filter(l->row.at(l.center()-l.width()/2).distance(row.at(l.center()+l.width()/2))>.1).count();
    }
    static double motorWidth(RoadGraph.Segment road,double station){
        var row=road.ribbon().station(station);return LaneTapers.lanes(road.edge().profile()).stream().mapToDouble(l->row.at(l.center()-l.width()/2).distance(row.at(l.center()+l.width()/2))).sum();
    }
    private FreeRampPlannerVerification(){}
}
