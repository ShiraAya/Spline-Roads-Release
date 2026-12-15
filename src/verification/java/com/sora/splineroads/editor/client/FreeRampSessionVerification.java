package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.editor.FreeRampPlanner;
import java.util.*;

/** Exercises the actual authored state used by mouse, keyboard and persisted re-edit. */
public final class FreeRampSessionVerification {
    private static int checks;
    private static void check(boolean pass,String why){checks++;if(!pass)throw new AssertionError(why);}
    public static void main(String[] args){
        var session=new FreeRampSession();var a=new Point3(0,64,0);var b=new Point3(180,70,30);
        check(session.stage()==FreeRampSession.Stage.PICK_START,"initial stage");
        session.begin(FreeRampSession.free(a));
        check(session.stage()==FreeRampSession.Stage.ROUTING,"start click did not begin routing");
        for(int i=0;i<12;i++)session.append(new RampWaypoint(new Point3(10+i*12,64,6+i*2),i==4?ElevationMode.LOCKED_Y:ElevationMode.AUTO,.75+i*.03));
        check(session.waypoints().size()==12,"old fixed two-point restriction remains");
        session.append(new RampWaypoint(b,ElevationMode.LOCKED_Y,1));session.finishLast();
        check(session.tuning()&&session.waypoints().size()==12&&session.end().freePosition().equals(b),"Enter/double-click must consume last authored point as end");
        var saved=session.draft();session.back();
        check(session.stage()==FreeRampSession.Stage.ROUTING&&session.waypoints().equals(saved.waypoints()),"Escape from tuning must preserve route points");
        session.back();check(session.waypoints().size()==11,"right-click removes exactly one waypoint");
        session.open(saved);check(!session.undo()&&!session.redo(),"opening another authored ramp inherited stale draft history");var survivor=session.waypoints().get(5);session.remove(4);
        check(session.waypoints().get(4).equals(survivor)&&session.waypoints().size()==11,"deleted deformation leaves no hidden waypoint");
        session.insert(4,new RampWaypoint(new Point3(60,90,20),ElevationMode.LOCKED_Y,1.2));
        session.waypoint(4,session.waypoints().get(4).withPosition(new Point3(61,90,20),false));
        check(session.waypoints().get(4).elevationMode()==ElevationMode.LOCKED_Y,"horizontal dragging lost locked height");
        session.waypoint(0,session.waypoints().get(0).withPosition(new Point3(10,67,6),true));
        check(session.waypoints().get(0).elevationMode()==ElevationMode.LOCKED_Y,"vertical drag did not lock height");
        session.profile(FreeRampSession.standardProfile(2));session.clearance(5.75);session.structure(RoadGraph.Structure.ELEVATED);session.reverseFlow(true);session.autoElevation(false);
        var edited=session.draft();var reopened=new FreeRampSession();reopened.open(edited);
        check(reopened.draft().equals(edited),"re-edit lost authored modes, coordinates, profile or settings");
        session.committing();check(session.stage()==FreeRampSession.Stage.COMMITTED,"commit phase missing");
        session.failed();check(session.tuning()&&session.draft().equals(edited),"failed commit lost draft");
        var oldId=session.alignmentId();session.reset();
        check(session.stage()==FreeRampSession.Stage.PICK_START&&session.start()==null&&session.end()==null&&session.waypoints().isEmpty()&&!session.alignmentId().equals(oldId),"reset did not isolate next ramp");
        check(session.profile().roadClass()==CrossSection.RoadClass.RAMP,"new draft lost ramp profile");
        session.begin(FreeRampSession.free(a));session.append(new RampWaypoint(new Point3(20,2,10),ElevationMode.RELATIVE,1));session.finishLast(new Point3(20,66,10));
        check(session.end().freePosition().y()==66&&session.waypoints().isEmpty(),"relative final waypoint was mistaken for world Y");
        session.reset();session.begin(FreeRampSession.free(a));session.append(new RampWaypoint(new Point3(80,66,10),ElevationMode.LOCKED_Y,1));session.finish(FreeRampSession.free(b));
        var beforeDrag=session.draft();session.beginGesture();
        for(int i=1;i<=6;i++)session.waypoint(0,session.waypoints().get(0).withPosition(new Point3(80+i,66+i,10),true));
        session.endGesture();var afterDrag=session.draft();session.refreshPreview(afterDrag);
        check(session.undo()&&session.draft().equals(beforeDrag),"one Ctrl+Z must restore the whole drag, not one mouse event");
        check(session.redo()&&session.draft().equals(afterDrag),"Ctrl+Y did not restore the complete drag");
        session.back();session.back();session.back();
        check(session.start()==null&&session.stage()==FreeRampSession.Stage.PICK_START,"back through all points did not empty draft");
        check(session.undo()&&session.start()!=null&&session.stage()==FreeRampSession.Stage.ROUTING,"undo could not restore last withdrawn start point");
        session.reset();var hostId=UUID.randomUUID();
        var hostTerminal=new TerminalSpec(TerminalKind.LANE_TAPER,hostId,hostId,20,"lane_0",1,TaperMode.AUXILIARY,32,14,a,null);
        session.begin(hostTerminal);
        session.editGesture(()->{session.append(new RampWaypoint(new Point3(0,64,30),ElevationMode.AUTO,1));session.terminal(true,hostTerminal.withKind(TerminalKind.SURFACE_JUNCTION));});
        check(session.undo()&&session.waypoints().isEmpty()&&session.start().equals(hostTerminal),"automatic terminal inference split one click into two undo steps");
        check(session.redo()&&session.waypoints().size()==1&&session.start().kind()==TerminalKind.SURFACE_JUNCTION,"redo did not restore both point and inferred terminal");
        session.terminal(true,hostTerminal);
        check(session.undo()&&session.waypoints().size()==1&&session.start().kind()==TerminalKind.SURFACE_JUNCTION,"manual terminal choice was merged with the preceding point");
        check(session.redo()&&session.start().equals(hostTerminal),"manual terminal choice could not be redone independently");
        session.editGesture(()->{session.finish(FreeRampSession.free(b));session.terminal(true,hostTerminal.withKind(TerminalKind.SURFACE_JUNCTION));});
        check(session.undo()&&session.stage()==FreeRampSession.Stage.ROUTING&&session.start().equals(hostTerminal),"finish and terminal inference were not one undo step");
        session.redo();var beforeInsert=session.draft();
        session.beginGesture();session.insert(0,new RampWaypoint(new Point3(0,64,15),ElevationMode.AUTO,1));session.waypoint(0,new RampWaypoint(new Point3(5,67,15),ElevationMode.LOCKED_Y,1));session.endGesture();
        check(session.undo()&&session.draft().equals(beforeInsert),"inserting and immediately dragging a handle required two undo steps");
        session.reset();session.begin(FreeRampSession.free(a));
        for(int i=0;i<75;i++)session.clearance(5+i*.01);
        int undoCount=0;while(session.undo())undoCount++;
        check(undoCount==50,"draft history must keep exactly the newest 50 operations");
        session.open(edited);session.clearance(8);session.refreshPreview(beforeDrag);
        check(session.draft().equals(beforeDrag)&&!session.undo()&&!session.redo(),"a reply for another alignment mixed separate draft histories");
        session.reset();check(!session.undo()&&!session.redo(),"explicit cancel leaked history into the next draft");
        arrivalDirectionHistory();
        openPortPicking();
        adjacentContinuations();
        centredAndLegacyContinuations();
        System.out.println("FreeRampSessionVerification: "+checks+" checks passed");
    }
    private static void arrivalDirectionHistory(){
        var session=new FreeRampSession();var host=UUID.randomUUID();
        var arrival=new TerminalSpec(TerminalKind.LANE_TAPER,host,host,65,"f0",1,TaperMode.LANE_DROP,32,14,new Point3(65,64,0),null).withOppositeFlow(true);
        session.begin(FreeRampSession.free(new Point3(0,64,25)));session.finish(arrival);
        var before=session.draft();session.reverseFlow(true);
        check(session.reverseFlow()&&!session.end().oppositeFlow(),"reversing travel retained an unavailable opposite-flow departure option");
        check(session.start().equals(before.startTerminal()),"reversing travel copied the other endpoint's arrival option");
        check(session.undo()&&session.draft().equals(before),"one undo must restore travel and arrival direction together");
        check(session.redo()&&session.reverseFlow()&&!session.end().oppositeFlow(),"redo failed to normalize the new departure direction");
        session.terminal(true,arrival);session.reverseFlow(false);
        check(!session.reverseFlow()&&!session.start().oppositeFlow(),"B-to-A reversal retained the old arrival's direction on A departure");
    }
    private static void openPortPicking(){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("h3_one")).findFirst().orElseThrow();
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(100,64,0));
        var line=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND));
        var graph=RoadGraph.restore(1,List.of(road));var index=new FreeRampEndpointPicking.Index(graph,null);
        var lane=LaneTapers.lanes(profile).stream().max(Comparator.comparingDouble(value->Math.abs(value.center()))).orElseThrow();
        var outer=road.ribbon().station(98.5).at(lane.center());
        check(outer.distance(b.position())>3.5,"wide-port fixture did not leave the old centre-radius hit area");
        var hit=index.find(outer,3.5);
        check(hit!=null&&hit.mode()==RoadSnapping.Mode.NODE&&hit.node().equals(b.id())&&hit.band().equals(lane.id())&&hit.point().distance(road.ribbon().station(100).at(lane.center()))<1e-7,"outer lane endcap lost the chosen lane or open node");
        check(index.find(road.ribbon().station(75).at(lane.center()),3.5)==null,"main-road midsection was presented as an open continuation");
        check(index.find(outer.add(new Point3(0,7,0)),3.5)==null,"port picking crossed vertically separated roads");
        check(index.find(outer,3.5,id->false)==null,"port picking bypassed the current layer or visibility filter");
        var node=new RoadGraph.Node(UUID.randomUUID(),new Point3(140,64,0));var extensionCurve=RoadCurve.line(b.position(),node.position());
        var extension=new RoadGraph.Segment(b,node,new RoadGraph.Edge(UUID.randomUUID(),road.edge().owner(),b.id(),node.id(),extensionCurve.out(),extensionCurve.in(),profile,5,RoadGraph.Structure.GROUND));
        var connected=RoadGraph.restore(2,List.of(road,extension));
        check(new FreeRampEndpointPicking.Index(connected,null).find(outer,3.5)==null,"occupied two-edge node stayed available as an open port");
        var reopened=new FreeRampEndpointPicking.Index(connected,extension.edge().alignment()).find(outer,3.5);
        check(reopened!=null&&reopened.node().equals(b.id()),"re-edit did not exclude its own route from open-port detection");
        var socket=new RoadGraph.Node(b.id(),b.position(),Map.of(),new RoadGraph.LaneSocket(a.id(),lane.id(),road.edge().id(),UUID.randomUUID(),1));
        var socketRoad=new RoadGraph.Segment(a,socket,road.edge());
        check(new FreeRampEndpointPicking.Index(RoadGraph.restore(1,List.of(socketRoad)),null).find(outer,3.5)==null,"a lane-attachment socket was offered as an open road end");
    }
    private static FreeRampDraft route(TerminalSpec terminal,Point3 destination,boolean reverse,int count){
        var free=TerminalSpec.free(destination);
        return new FreeRampDraft(UUID.randomUUID(),reverse?free:terminal,reverse?terminal:free,List.of(),
                FreeRampSession.standardProfile(count),RoadGraph.Structure.GROUND,5,false,reverse);
    }
    private static RoadGraph.Segment line(Point3 start,Point3 end,UUID owner,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),start);var b=new RoadGraph.Node(UUID.randomUUID(),end);
        var curve=RoadCurve.line(start,end);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5));
    }
    private static void rejected(RoadGraph graph,UUID owner,FreeRampDraft draft,String reason){
        long revision=graph.revision();
        try{FreeRampPlanner.plan(graph,owner,draft);throw new AssertionError("server accepted invalid continuation: "+reason);}
        catch(IllegalArgumentException expected){
            check(expected.getMessage().contains(reason)&&graph.revision()==revision,"wrong rejection or graph changed: "+expected);
        }
    }
    /** Screenshot 3: one branch already leaves the outer lane of a four-lane end.
     * Repeat at the other end and with both draft travel directions. */
    private static void adjacentContinuations(){
        var owner=UUID.randomUUID();var profile=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow");
        for(int sign:new int[]{1,-1})for(boolean reverse:new boolean[]{false,true}){
            var host=line(new Point3(-100,56,0),new Point3(0,56,0),owner,profile);
            var graph=RoadGraph.restore(1,List.of(host));var node=sign>0?host.end():host.start();var cap=node.position();
            var outer=cap.add(new Point3(0,0,sign*6));var inner=cap.add(new Point3(0,0,sign*2));
            var hit=new FreeRampEndpointPicking.Index(graph,null).find(outer,3.5);
            var terminal=FreeRampGeometry.infer(hit,outer,null,graph);
            var first=route(terminal,cap.add(new Point3(sign*50,0,sign*40)),reverse,1);
            var built=FreeRampPlanner.plan(graph,owner,first);
            graph.replace(graph.revision(),built.before(),built.after(),owner,true);
            var picker=new FreeRampEndpointPicking.Index(graph,null);
            check(picker.pick(outer,3.5,id->true).occupied()&&picker.find(outer,3.5)==null,"occupied lane switched to its neighbour");
            var port=picker.ports().stream().filter(p->p.nodeId().equals(node.id())).findFirst().orElseThrow();
            check(port.handles(true).equals(List.of(inner))&&port.handles(false).size()==2,"visible handles disagree with direction/occupancy");
            check(new FreeRampEndpointPicking.Index(graph,first.alignmentId()).find(outer,3.5)!=null,"own re-edit blocked");
            var next=picker.find(inner.add(new Point3(-sign,0,0)),3.5);
            check(next!=null&&next.node().equals(node.id())&&next.band().equals(sign>0?"lane_2":"lane_1"),"unclaimed inner lane disappeared");
            var selected=FreeRampGeometry.infer(next,inner,null,graph);
            var target=cap.add(new Point3(sign*50,0,-sign*24));var draft=route(selected,target,reverse,1);
            check(selected.kind()==TerminalKind.FREE_NODE&&selected.snapNodeId().equals(node.id()),"inner lane became a taper");
            rejected(graph,owner,route(terminal,target,reverse,1),"已被续接");
            rejected(graph,owner,draft.withReverseFlow(!reverse),"方向");
            rejected(graph,owner,draft.withProfile(FreeRampSession.standardProfile(2)),"连续");
            rejected(graph,owner,route(selected,cap.add(new Point3(sign*40,0,sign*60)),reverse,1),"净空");
            for(int lift:new int[]{0,3,8}){
                var obstacle=line(cap.add(new Point3(sign*22,lift,-35)),cap.add(new Point3(sign*22,lift,35)),owner,profile);
                var roads=new ArrayList<>(graph.edges().stream().map(e->graph.segment(e.id())).toList());roads.add(obstacle);
                var crossing=RoadGraph.restore(1,roads);
                if(lift<8)rejected(crossing,owner,draft,"净空");
                else check(FreeRampGeometry.solve(draft,crossing).valid(),"safe overpass rejected");
            }
            var second=FreeRampPlanner.plan(graph,owner,draft);
            int contacts=0;
            for(var a:second.after())for(var b:built.after()){
                if(!a.edge().alignment().equals(draft.alignmentId())||!b.edge().alignment().equals(first.alignmentId()))continue;
                var mouth=RoadJunctions.localOverlap(a,b);
                for(var f:RoadEnvelope.decks(a.ribbon(),a.edge().profile(),5))for(var g:RoadEnvelope.decks(b.ribbon(),b.edge().profile(),5)){
                    var area=RoadEnvelope.overlap(f,g);if(!RoadEnvelope.hasArea(area))continue;
                    check(mouth.allows(f,g,area),"common paved edge rejected at generated cut");contacts++;
                    var delta=new Point3(0,.2,0);
                    var raised=new RoadEnvelope.Deck(g.a().add(delta),g.b().add(delta),g.c().add(delta),5,g.strip());
                    check(!mouth.allows(f,raised,area),"different deck levels treated as joint pavement");
                }
            }
            check(contacts>0,"fixture lost its paved-edge contact");
            graph.replace(graph.revision(),second.before(),second.after(),owner,true);
            check(new FreeRampEndpointPicking.Index(graph,null).find(inner,3.5)==null,"inner lane remained open after construction");
            rejected(graph,owner,route(selected,target,reverse,1),"已被续接");
            graph.replace(graph.revision(),second.after(),second.before(),owner,true);
            var undone=new FreeRampEndpointPicking.Index(graph,null);
            check(undone.find(inner,3.5)!=null&&undone.find(outer,3.5)==null,"undo did not restore partial occupancy");
            graph.replace(graph.revision(),second.before(),second.after(),owner,true);
            check(new FreeRampEndpointPicking.Index(graph,null).find(inner,3.5)==null,"redo did not claim the second lane");
        }
        var wide=line(new Point3(-100,56,0),new Point3(0,56,0),owner,StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"yellow"));
        var graph=RoadGraph.restore(1,List.of(wide));var at=new Point3(0,56,10);
        var outer=FreeRampGeometry.infer(new FreeRampEndpointPicking.Index(graph,null).find(at,3.5),at,null,graph);
        var both=FreeRampPlanner.plan(graph,owner,route(outer,new Point3(80,56,36),false,2));
        graph.replace(graph.revision(),both.before(),both.after(),owner,true);
        var index=new FreeRampEndpointPicking.Index(graph,null);
        check(index.find(at,3.5)==null&&index.find(new Point3(0,56,6),3.5)==null&&index.find(new Point3(0,56,2),3.5)!=null,
                "two-lane socket did not reserve exactly two physical lanes");
    }
    private static void centredAndLegacyContinuations(){
        var owner=UUID.randomUUID();var center=new Point3(0,56,0);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o3_one")).findFirst().orElseThrow();
        var host=line(new Point3(-100,56,0),center,owner,profile);var graph=RoadGraph.restore(1,List.of(host));
        var middle=FreeRampGeometry.infer(new FreeRampEndpointPicking.Index(graph,null).find(center,3.5),center,null,graph);
        var first=FreeRampPlanner.plan(graph,owner,route(middle,new Point3(50,56,0),false,1));
        graph.replace(graph.revision(),first.before(),first.after(),owner,true);
        var picker=new FreeRampEndpointPicking.Index(graph,null);
        check(picker.find(center,3.5)==null,"centred branch was not reserved");
        var edge=picker.find(center.add(new Point3(0,0,4)),3.5);
        check(edge!=null&&edge.band().equals("lane_2"),"centred single lane blocked the whole three-lane end");
        var side=FreeRampGeometry.infer(edge,edge.point(),null,graph);
        check(!FreeRampPlanner.plan(graph,owner,route(side,new Point3(40,56,35),false,1)).after().isEmpty(),"side continuation failed");

        host=line(new Point3(-100,56,0),center,owner,StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow"));
        graph=RoadGraph.restore(1,List.of(host));var wrong=new Point3(0,56,-2);
        var oldPick=FreeRampGeometry.infer(new FreeRampEndpointPicking.Index(graph,null).find(wrong,3.5),wrong,null,graph);
        var draft=route(oldPick,new Point3(50,56,-24),false,1);
        var saved=FreeRampPlanner.plan(graph,owner,draft);
        check(saved.draft().startTerminal().laneId().equals("lane_2"),"persisted click rather than the actual socket");
        graph.replace(graph.revision(),saved.before(),saved.after(),owner,true);
        var recovered=FreeRampPlanner.storedContinuations(graph,draft,draft);
        check(recovered.startTerminal().laneId().equals("lane_2")&&recovered.startTerminal().freePosition().equals(new Point3(0,56,2)),
                "old opposite-carriageway pointer could not recover its true socket");
    }
    private FreeRampSessionVerification(){}
}
