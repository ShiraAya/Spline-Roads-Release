package com.sora.splineroads.graph;

import java.util.*;

/** A road end can be free on one lane while a neighbouring lane already continues.
 * Centre-node joins and unknown socket types still reserve the entire end. */
public final class ContinuationPort {
    private final RoadGraph.Segment road;
    private final RoadGraph.Node node;
    private final List<RoadGraph.Segment> branches;
    private RoadRibbon.Station row;
    private List<LaneTapers.Lane> lanes;
    private Set<String> occupied;

    private ContinuationPort(RoadGraph.Segment road,RoadGraph.Node node,List<RoadGraph.Segment> branches){
        this.road=road;this.node=node;this.branches=branches;
    }

    public RoadGraph.Segment road(){return road;}
    public RoadGraph.Node node(){return node;}
    public boolean start(){return road.start().id().equals(node.id());}
    public boolean partial(){return !branches.isEmpty();}
    public RoadRibbon.Station row(){
        if(row==null){
            var path=road.ribbon();row=path.station(start()?0:path.length());
        }
        return row;
    }
    public List<LaneTapers.Lane> lanes(){
        if(lanes==null)lanes=LaneTapers.activeLanes(road.edge().profile(),row());
        return lanes;
    }
    public boolean available(LaneTapers.Lane lane){
        if (ForceBuild.enabled()) return true;
        if(occupied==null)occupied=reserved();
        return !occupied.contains(lane.id());
    }

    /** A two-lane socket stores just one lane ID. Project its actual vehicle
     * bands onto the host end frame; paved edge strips are not traffic lanes. */
    private Set<String> reserved(){
        if(branches.isEmpty())return Set.of();
        var used=new HashSet<String>();
        for(var branch:branches){
            var end=attached(branch.start())||branch.start().id().equals(node.id())?branch.start():branch.end();
            var socket=end.socket();var authored=branch.edge().freeRamp();
            var terminal=authored==null?null:end==branch.start()?authored.startTerminal():authored.endTerminal();
            boolean connected=socket==null?end.id().equals(node.id()):
                    socket.side()==0&&socket.firstPort().equals(socket.secondPort())&&LaneJunctions.attached(end,road);
            if(!connected||terminal==null||!node.id().equals(terminal.snapNodeId())||terminal.kind()!=TerminalKind.FREE_NODE
                    ||!road.edge().alignment().equals(terminal.hostAlignmentId())){
                for(var lane:lanes())used.add(lane.id());
                return used;
            }
            if(socket!=null)used.add(socket.lane());
            var path=branch.ribbon();var frame=path.station(end==branch.start()?0:path.length());
            for(var incoming:LaneTapers.activeLanes(branch.edge().profile(),frame)){
                double a=across(frame.at(incoming.center()-incoming.width()/2));
                double b=across(frame.at(incoming.center()+incoming.width()/2));
                for(var host:lanes()){
                    double c=across(row().at(host.center()-host.width()/2));
                    double d=across(row().at(host.center()+host.width()/2));
                    if(Math.min(Math.max(a,b),Math.max(c,d))-Math.max(Math.min(a,b),Math.min(c,d))>1e-5)used.add(host.id());
                }
            }
        }
        return used;
    }
    /** A centred continuation may reuse the host node itself. Only a saved
     * free-node pick with the same ID can be a claim; ordinary joins stay closed. */
    private static boolean centred(RoadGraph.Edge edge,UUID id){
        var draft=edge.freeRamp();if(draft==null)return false;
        var terminal=edge.start().equals(id)?draft.startTerminal():draft.endTerminal();
        return terminal.kind()==TerminalKind.FREE_NODE&&id.equals(terminal.snapNodeId());
    }
    private boolean attached(RoadGraph.Node end){return end.socket()!=null&&end.socket().hostNode().equals(node.id());}
    private double across(Point3 p){
        var d=p.sub(row().center());return d.x()*row().rightX()+d.z()*row().rightZ();
    }
    private static ContinuationPort create(RoadGraph.Segment road,RoadGraph.Node node,List<RoadGraph.Segment> branches){
        if(road==null||node==null||node.socket()!=null||!road.edge().rail().sources().isEmpty()
                ||LaneTapers.lanes(road.edge().profile()).isEmpty())return null;
        var result=new ContinuationPort(road,node,branches);
        if(result.partial()&&result.lanes().stream().noneMatch(result::available))return null;
        return result;
    }
    /** One pass over the editor snapshot. Unoccupied, distant ends stay lazy. */
    public static List<ContinuationPort> index(RoadGraph graph,UUID editing){
        var single=new LinkedHashMap<UUID,RoadGraph.Segment>();var joined=new HashSet<UUID>();
        var branches=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var edge:graph.edges())if(!edge.alignment().equals(editing)){
            var road=graph.segment(edge.id());
            for(var end:List.of(road.start(),road.end())){
                if(centred(edge,end.id()))branches.computeIfAbsent(end.id(),k->new ArrayList<>()).add(road);
                else if(single.putIfAbsent(end.id(),road)!=null)joined.add(end.id());
                if(end.socket()!=null)branches.computeIfAbsent(end.socket().hostNode(),k->new ArrayList<>()).add(road);
            }
        }
        var ports=new ArrayList<ContinuationPort>();
        for(var entry:single.entrySet()){
            var id=entry.getKey();if(joined.contains(id))continue;
            var port=create(entry.getValue(),graph.node(id),branches.getOrDefault(id,List.of()));
            if(port!=null)ports.add(port);
        }
        return List.copyOf(ports);
    }
    /** Recheck against the authoritative graph, including all other drafts. */
    public static ContinuationPort at(UUID id,RoadGraph graph,UUID editing){
        var node=id==null?null:graph.node(id);if(node==null||node.socket()!=null)return null;
        RoadGraph.Segment host=null;var branches=new ArrayList<RoadGraph.Segment>();
        for(var edge:graph.edges())if(!edge.alignment().equals(editing)){
            if(edge.start().equals(id)||edge.end().equals(id)){
                if(centred(edge,id))branches.add(graph.segment(edge.id()));
                else{
                    if(host!=null)return null;
                    host=graph.segment(edge.id());
                }
            }
            var a=graph.node(edge.start()).socket();var b=graph.node(edge.end()).socket();
            if(a!=null&&a.hostNode().equals(id)||b!=null&&b.hostNode().equals(id))branches.add(graph.segment(edge.id()));
        }
        return create(host,node,branches);
    }
}
