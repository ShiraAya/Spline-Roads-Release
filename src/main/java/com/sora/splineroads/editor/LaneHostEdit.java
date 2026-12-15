package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

final class LaneHostEdit {
    /** A lane mouth divides the original main road for topology. A move includes both halves of that cut. */
    static Set<UUID> hostPieces(GraphStorage store,Collection<UUID> selected){
        var result=new LinkedHashSet<>(selected);var queue=new ArrayDeque<>(selected);
        while(!queue.isEmpty()){
            var s=store.graph.segment(queue.remove());if(s==null)continue;
            for(var sibling:store.spatial.alignment(s.edge().alignment()))if(result.add(sibling))queue.add(sibling);
            for(var node:List.of(s.start(),s.end()))for(var id:store.spatial.attachedAt(node.id())){
                var branch=store.graph.segment(id);
                for(var endpoint:List.of(branch.start(),branch.end())){
                    if(!LaneJunctions.attached(endpoint,s))continue;
                    for(var other:store.spatial.incident(node.id()))
                        if(LaneJunctions.attached(endpoint,store.graph.segment(other))&&result.add(other))queue.add(other);
                }
            }
        }
        return result;
    }
    static EditHistory.Change follow(GraphStorage store,EditHistory.Change base){
        var oldRoads=new LinkedHashMap<UUID,RoadGraph.Segment>();var newRoads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var old:base.before())oldRoads.put(old.edge().id(),old);
        for(var s:base.after())newRoads.put(s.edge().id(),s);
        var moved=new HashMap<UUID,Point3>();
        for(var s:base.after())for(var node:List.of(s.start(),s.end())){
            var old=store.graph.node(node.id());
            if(old!=null&&!node.position().equals(old.position())){
                var a=old.position();var b=node.position();moved.put(node.id(),new Point3(b.x()-a.x(),b.y()-a.y(),b.z()-a.z()));
            }
        }
        var dependents=new LinkedHashSet<UUID>();for(var host:moved.keySet())dependents.addAll(store.spatial.attachedAt(host));
        dependents.removeAll(oldRoads.keySet());
        for(var id:dependents){
            var original=store.graph.segment(id);if(original.edge().freeRamp()!=null)continue;
            List<RoadGraph.Segment> parts=List.of(original);
            for(boolean start:new boolean[]{true,false}){
                var n=start?original.start():original.end();
                if(n.socket()==null)continue;
                var delta=moved.get(n.socket().hostNode());if(delta==null)continue;
                var hosts=new ArrayList<RoadEnvelope.Deck>();
                for(var h:store.spatial.incident(n.socket().hostNode())){
                    var old=store.graph.segment(h);if(!LaneJunctions.attached(n,old))continue;
                    hosts.addAll(store.spatial.get(h).decks());
                    var changed=newRoads.get(h);if(changed!=null)hosts.addAll(RoadEnvelope.decks(changed.ribbon(),changed.edge().profile(),changed.edge().clearance()));
                }
                var next=new ArrayList<>(parts);int index=start?0:next.size()-1;
                var prior=next.remove(index);next.addAll(index,RampEnds.moveEnd(prior,start,delta,hosts));parts=next;
            }
            oldRoads.put(id,original);for(var s:parts)newRoads.put(s.edge().id(),s);
        }
        return FreeRampPlanner.follow(store.graph,new EditHistory.Change(base.id(),List.copyOf(oldRoads.values()),List.copyOf(newRoads.values())));
    }
    static List<RoadGraph.Segment> dependentRemoval(GraphStorage store,List<RoadGraph.Segment> selected){
        var removed=new LinkedHashMap<UUID,RoadGraph.Segment>();var queue=new ArrayDeque<>(selected);
        for(var s:selected)removed.put(s.edge().id(),s);
        while(!queue.isEmpty()){
            var road=queue.remove();
            for(var station:List.of(road.start(),road.end()))for(var branchId:store.spatial.attachedAt(station.id())){
                if(removed.containsKey(branchId))continue;
                var branch=store.graph.segment(branchId);
                for(var endpoint:List.of(branch.start(),branch.end())){
                    if(!LaneJunctions.attached(endpoint,road))continue;
                    boolean supported=store.spatial.incident(station.id()).stream().filter(id->!removed.containsKey(id))
                        .map(store.graph::segment).anyMatch(host->LaneJunctions.sitsOnLane(endpoint,host));
                    if(!supported){
                        for(var sibling:store.spatial.alignment(branch.edge().alignment()))if(!removed.containsKey(sibling)){
                            var part=store.graph.segment(sibling);removed.put(sibling,part);queue.add(part);
                        }
                        break;
                    }
                }
            }
        }
        // Surface contracts share a junction node rather than a LaneSocket. Their authored
        // host identity still makes deletion transitive, including forks several levels deep.
        boolean changed;
        do{
            changed=false;
            var alignments=removed.values().stream().map(s->s.edge().alignment()).collect(java.util.stream.Collectors.toSet());
            for(var edge:store.graph.edges()){
                var draft=edge.freeRamp();if(draft==null||removed.containsKey(edge.id()))continue;
                boolean lost=false;
                for(var terminal:List.of(draft.startTerminal(),draft.endTerminal())){
                    if(terminal.kind()==TerminalKind.FREE_NODE||terminal.hostAlignmentId()==null||!alignments.contains(terminal.hostAlignmentId()))continue;
                    if(store.spatial.alignment(terminal.hostAlignmentId()).stream().noneMatch(id->!removed.containsKey(id)))lost=true;
                }
                if(lost)for(var sibling:store.spatial.alignment(edge.alignment()))if(!removed.containsKey(sibling)){
                    removed.put(sibling,store.graph.segment(sibling));changed=true;
                }
            }
        }while(changed);
        return List.copyOf(removed.values());
    }
    static void copiedTopology(GraphStorage store,Map<UUID,RoadGraph.Node> copied,Map<UUID,UUID> ports,List<RoadGraph.Segment> after){
        var updated=new HashMap<UUID,RoadGraph.Node>();
        for(var item:copied.entrySet()){
            var old=store.graph.node(item.getKey());var node=item.getValue();var link=old.socket();RoadGraph.LaneSocket socket=null;
            if(link!=null&&copied.containsKey(link.hostNode())){
                var a=ports.get(link.firstPort());var b=ports.get(link.secondPort());var fixed=copied.get(link.fixedNode());
                if(a!=null||b!=null)socket=new RoadGraph.LaneSocket(copied.get(link.hostNode()).id(),link.lane(),a==null?b:a,b==null?a:b,link.side(),fixed==null?null:fixed.id(),link.slowCrossing());
            }
            var rules=new HashMap<RoadGraph.TurnKey,Boolean>();
            for(var entry:old.rules().entrySet()){var t=entry.getKey();var a=ports.get(t.from());var b=ports.get(t.to());
                if(a!=null&&b!=null)rules.put(new RoadGraph.TurnKey(a,t.lane(),b,t.target()),entry.getValue());}
            var incident=store.spatial.incident(old.id());
            var copiedArms=incident.stream().map(store.graph::segment).filter(s->ports.containsKey(s.start().id().equals(old.id())?s.edge().startPort():s.edge().endPort())).toList();
            boolean junction=copiedArms.size()>=3;
            boolean oneSide=old.oneSide()&&junction;
            if(oneSide&&copiedArms.size()!=incident.size()){
                var all=incident.stream().map(store.graph::segment).map(s->RoadJunctions.Arm.at(s,old)).toList();
                var branches=RoadJunctions.sideBranches(old,all);
                oneSide=branches.stream().filter(b->copiedArms.contains(b.segment())).count()==1;
            }
            updated.put(node.id(),new RoadGraph.Node(node.id(),node.position(),junction?rules:Map.of(),socket,
                junction?old.signals().remap(ports):TrafficSignals.NONE,old.curveCut(),oneSide,oneSide&&old.mainPort()!=null?ports.get(old.mainPort()):null,junction?JunctionFurniture.remap(old.furniture(),ports):Map.of()));
        }
        after.replaceAll(s->{
            var edge=s.edge();var form=edge.form();
            if(form!=null&&!form.priorRules().isEmpty()){
                var restored=new HashMap<RoadGraph.TurnKey,Boolean>();
                form.priorRules().forEach((k,v)->{if(ports.containsKey(k.from())&&ports.containsKey(k.to()))
                    restored.put(new RoadGraph.TurnKey(ports.get(k.from()),k.lane(),ports.get(k.to()),k.target()),v);});
                edge=edge.withForm(form.withPriorRules(restored));
            }
            return new RoadGraph.Segment(updated.get(s.start().id()),updated.get(s.end().id()),edge);
        });
    }
    private LaneHostEdit(){}
}
