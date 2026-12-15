package com.sora.splineroads.graph;

import java.util.*;

/** Real channelized-turn construction must not strand a main-junction entry lane. */
public final class ChannelizedLaneDirectionVerification {
    private static final UUID OWNER=new UUID(10,1);
    private static int checks;
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private record Junction(RoadGraph.Node node,List<RoadGraph.Segment> roads,SlipTurns.Choice choice,boolean left){}
    private static Junction junction(int lanes,boolean left,boolean reverse,int corner){
        var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(17,64,-23));
        var roads=new ArrayList<RoadGraph.Segment>();
        int destination=(corner+(left?1:3))%4;
        var directions=List.of(new Point3(150,0,0),new Point3(0,0,150),new Point3(-150,0,0),new Point3(0,0,-150));
        for(int i=0;i<4;i++){
            // A single incoming lane is valid, but the receiving road needs two
            // outgoing lanes because one is physically owned by the bypass.
            int count=i==destination?Math.max(2,lanes):lanes;
            var section=StandardSections.divided(2*count,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
            if(left)section=StandardSections.mirror(section);
            var bands=new ArrayList<>(section.bands());
            bands.add(0,StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
            bands.add(StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
            section=new CrossSection(section.id(),section.version(),bands,section.dashedCenter(),section.markings(),section.roadClass());
            var far=new RoadGraph.Node(UUID.randomUUID(),center.position().add(directions.get(i)));
            var a=reverse?far:center;var b=reverse?center:far;var curve=RoadCurve.line(a.position(),b.position());
            roads.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),section,5)));
        }
        var hub=RoadJunctions.hub(center,roads);require(hub!=null,"test junction has no hub");
        UUID from=roads.get(corner).edge().id(),to=roads.get(destination).edge().id();
        var choice=SlipTurns.choices(hub,roads,left).stream().filter(c->c.from().equals(from)&&c.to().equals(to)).findFirst()
                .orElseThrow(()->new AssertionError("actual bypass planner has no requested corner"));
        return new Junction(center,List.copyOf(roads),choice,left);
    }
    private static List<RoadGraph.Segment> build(Junction junction){
        return SlipTurns.plan(RoadJunctions.hub(junction.node,junction.roads),junction.roads,junction.choice,junction.left,OWNER);
    }
    private static RoadGraph.Node savedNode(List<RoadGraph.Segment> roads,UUID center){
        return roads.stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end())).filter(n->n.id().equals(center)).findFirst().orElseThrow();
    }
    private static List<RoadGraph.Segment> mouths(List<RoadGraph.Segment> roads,UUID center){
        return roads.stream().filter(r->r.start().id().equals(center)||r.end().id().equals(center)).toList();
    }
    private static RoadJunctions.Hub hub(List<RoadGraph.Segment> roads,UUID center){
        return RoadJunctions.hub(savedNode(roads,center),mouths(roads,center));
    }
    private static UUID port(RoadGraph.Segment road,RoadGraph.Node node){return TrafficSignals.port(RoadJunctions.Arm.at(road,node));}
    private static Set<RoadGraph.TurnKey> enabled(RoadJunctions.Hub hub){
        var result=new HashSet<RoadGraph.TurnKey>();for(var turn:hub.turns())result.add(turn.key());return result;
    }
    private static List<RoadEnvelope.Deck> paint(List<RoadGraph.Segment> roads){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads)for(var face:road.edge().form().faces())if(face.layer()==RoadForm.Layer.PAINT){
            var origin=road.start().position();var triangle=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
            if(Math.abs(triangle.area())>1e-10)result.add(triangle);
        }
        return result;
    }
    private static void reachable(Junction original,List<RoadGraph.Segment> built,String label){
        var center=savedNode(built,original.node.id());var hub=hub(built,center.id());
        require(hub!=null,"saved bypass group has no hub: "+label);
        var stranded=new ArrayList<String>();
        for(var road:mouths(built,center.id())){
            var arm=RoadJunctions.Arm.at(road,center);var flow=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            for(var lane:LaneTapers.lanes(road.edge().profile()))if(lane.flow()==flow&&hub.turns().stream().noneMatch(t->
                    t.key().from().equals(TrafficSignals.port(arm))&&t.key().lane().equals(lane.id())))stranded.add(lane.id()+"@"+TrafficSignals.port(arm));
        }
        require(stranded.isEmpty(),"stranded incoming lanes after actual SlipTurns.plan: "+stranded+" "+label);
        var paints=paint(built);
        for(var road:mouths(built,center.id())){
            var arm=RoadJunctions.Arm.at(road,center);var incoming=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            for(var lane:LaneTapers.lanes(road.edge().profile()))if(lane.flow()==incoming){
                var moves=hub.turns().stream().filter(t->t.key().from().equals(TrafficSignals.port(arm))&&t.key().lane().equals(lane.id())).toList();
                require(!moves.isEmpty(),"stranded incoming lane after actual SlipTurns.plan: "+lane.id()+" port="+TrafficSignals.port(arm)+" "+label);
                require(moves.stream().anyMatch(t->t.movement().equals("直行")),"straight movement was lost after reserving a bypass receiving lane: "+lane.id()+" "+label);
                var full=original.roads.stream().filter(r->r.edge().alignment().equals(road.edge().alignment())).findFirst().orElseThrow();
                var fullArm=RoadJunctions.Arm.at(full,original.node);
                double stop=JunctionMarkings.stopDistance(road,arm.starts(),hub.cuts().get(road.edge().id()));
                double scale=Math.min(1,(lane.width()-.5)/3.8);
                // The straight arrowhead is beyond the short empty-direction cross.
                var tip=fullArm.portal(stop+7-2.3*scale).at(lane.center()).add(new Point3(0,lane.height(),0));
                require(paints.stream().anyMatch(f->f.containsXZ(tip)&&Math.abs(f.yAt(tip)-tip.y())<.01),
                        "baked approach has no straight arrowhead for a reachable lane: "+lane.id()+" "+label);
            }
        }
        var from=original.roads.stream().filter(r->r.edge().id().equals(original.choice.from())).findFirst().orElseThrow();
        var to=original.roads.stream().filter(r->r.edge().id().equals(original.choice.to())).findFirst().orElseThrow();
        UUID source=port(from,original.node),destination=port(to,original.node);
        var connector=built.stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&r.start().socket()!=null&&r.end().socket()!=null
                &&built.stream().anyMatch(host->host.edge().alignment().equals(from.edge().alignment())
                    &&(host.start().id().equals(r.start().socket().hostNode())||host.end().id().equals(r.start().socket().hostNode())))).findFirst().orElseThrow();
        String reserved=connector.end().socket().lane();
        require(hub.turns().stream().noneMatch(t->t.key().to().equals(destination)&&t.key().target().equals(reserved)),
                "main intersection enters the receiving lane physically reserved for the bypass: "+label);
        require(hub.turns().stream().noneMatch(t->t.key().from().equals(source)&&t.key().to().equals(destination)),
                "near-side turn was duplicated through the main intersection: "+label);
    }
    private static void one(int lanes,boolean left,boolean reverse,int corner,boolean repaint){
        var original=junction(lanes,left,reverse,corner);
        String label="lanes="+lanes+" left="+left+" reverse="+reverse+" corner="+corner;
        var built=build(original);reachable(original,built,label);
        if(repaint){
            var saved=built.stream().map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withForm(RoadForm.decode(r.edge().form().encode())))).toList();
            var rebuilt=ClassicTurnPaint.rebuild(savedNode(saved,original.node.id()),saved,SlipTurns.flatTerrain());
            reachable(original,rebuilt,label+" saved/rebuilt");
            require(enabled(hub(built,original.node.id())).equals(enabled(hub(rebuilt,original.node.id()))),"repainting changed lane connections: "+label);
            var restored=ClassicTurnPaint.restore(savedNode(rebuilt,original.node.id()),rebuilt);
            require(enabled(hub(restored,original.node.id())).equals(enabled(RoadJunctions.hub(original.node,original.roads))),
                    "removing the independent turn did not restore the ordinary junction connections: "+label);
        }
    }
    private static Junction withRules(Junction source,Map<RoadGraph.TurnKey,Boolean> rules){
        var old=source.node;
        var node=new RoadGraph.Node(old.id(),old.position(),rules,old.socket(),old.signals(),old.curveCut(),old.oneSide(),old.mainPort(),old.furniture());
        var roads=source.roads.stream().map(r->new RoadGraph.Segment(r.start().id().equals(node.id())?node:r.start(),r.end().id().equals(node.id())?node:r.end(),r.edge())).toList();
        return new Junction(node,roads,source.choice,source.left);
    }
    private static List<RoadGraph.Segment> addCorner(Junction original,List<RoadGraph.Segment> existing,int corner){
        return addCorner(original,existing,corner,List.of(0,1,2,3));
    }
    private static List<RoadGraph.Segment> addCorner(Junction original,List<RoadGraph.Segment> existing,int corner,List<Integer> order){
        var node=savedNode(existing,original.node.id());var incoming=mouths(existing,node.id());
        var roads=order.stream().map(incoming::get).toList();var hub=RoadJunctions.hub(node,roads);
        var alignment=original.roads.get(corner).edge().alignment();
        var from=roads.stream().filter(r->r.edge().alignment().equals(alignment)).findFirst().orElseThrow();
        var choice=SlipTurns.choices(hub,roads,original.left).stream().filter(c->c.from().equals(from.edge().id())).findFirst().orElseThrow();
        var previous=existing.stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).toList();
        return SlipTurns.plan(hub,roads,choice,original.left,OWNER,
                id->existing.stream().filter(r->r.start().id().equals(id)||r.end().id().equals(id)).toList(),new HashMap<>(),SlipTurns.flatTerrain(),previous);
    }
    private static void identities(List<RoadGraph.Segment> previous,List<RoadGraph.Segment> planned,int turns,String label){
        // The real server and native preview transfer both store roads by ID.
        // A list containing two distinct curves with one ID loses a bypass.
        var preview=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:planned)preview.put(road.edge().id(),road);
        require(preview.size()==planned.size(),"duplicate road ID overwrites an independent turn in the preview map: "+label);
        require(preview.values().stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&r.start().socket()!=null).count()==turns,
                "preview map lost one of the independent turns: "+label);
        for(var old:previous)if(old.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN){
            var retained=preview.get(old.edge().id());
            require(retained!=null&&retained.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN,
                    "adding a new turn discarded an existing turn's stable ID: "+label);
            require(retained.start().id().equals(old.start().id())&&retained.end().id().equals(old.end().id()),
                    "a new turn reused an existing turn's ID for different sockets: "+label);
        }
        var graph=RoadGraph.restore(1,planned);
        require(graph.edges().size()==planned.size(),"the authoritative graph did not preserve all preview roads: "+label);
        require(graph.edges().stream().filter(e->e.form().kind()==RoadForm.Kind.CLASSIC_TURN).count()==turns,
                "the authoritative graph lost an independent turn: "+label);
    }
    private static void enumerationOrders(){
        // Incident-road enumeration comes from stored UUIDs, not compass order.
        // Exercise every order while preserving the exact requested movements.
        for(boolean left:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var original=junction(3,left,reverse,0);var first=build(original);int second=left?3:1;
            for(int a=0;a<4;a++)for(int b=0;b<4;b++)for(int c=0;c<4;c++)for(int d=0;d<4;d++){
                var order=List.of(a,b,c,d);if(new HashSet<>(order).size()!=4)continue;
                var result=addCorner(original,first,second,order);
                identities(first,result,2,"left="+left+" reverse="+reverse+" incident order="+order);
            }
            var built=addCorner(original,first,second,List.of(3,2,1,0));int count=2;
            for(int corner=1;corner<4;corner++)if(corner!=second){
                var next=addCorner(original,built,corner,List.of(3,2,1,0));
                identities(built,next,++count,"adding turn "+count+" left="+left+" reverse="+reverse);built=next;
            }
        }
    }
    private static void multiple(boolean left,boolean reverse,boolean repaint){
        var original=junction(3,left,reverse,0);var built=addCorner(original,build(original),left?3:1);
        String label="two independent turns left="+left+" reverse="+reverse;
        reachable(original,built,label);
        if(repaint){
            var rebuilt=ClassicTurnPaint.rebuild(savedNode(built,original.node.id()),built,SlipTurns.flatTerrain());
            reachable(original,rebuilt,label+" repainted");
            require(enabled(hub(built,original.node.id())).equals(enabled(hub(rebuilt,original.node.id()))),"two-bypass repaint changed connections");
            var restored=ClassicTurnPaint.restore(savedNode(rebuilt,original.node.id()),rebuilt);
            require(enabled(hub(restored,original.node.id())).equals(enabled(RoadJunctions.hub(original.node,original.roads))),"two-bypass removal changed default connections");
        }
    }
    private static void manualRules(){
        var original=junction(3,false,false,0);var plain=RoadJunctions.hub(original.node,original.roads);
        var off=plain.turns().stream().filter(t->t.movement().equals("直行")).findFirst().orElseThrow();
        var on=plain.options().stream().filter(t->!t.automatic()&&t.movement().equals("直行")&&t.key().from().equals(off.key().from())
                &&t.key().lane().equals(off.key().lane())&&t.key().to().equals(off.key().to())).findFirst().orElseThrow();
        var manual=withRules(original,Map.of(off.key(),false,on.key(),true));
        var altered=RoadJunctions.hub(manual.node,manual.roads);
        require(!enabled(altered).contains(off.key())&&enabled(altered).contains(on.key()),"explicit connection overrides lost priority");
        var expected=enabled(plain);expected.remove(off.key());expected.add(on.key());
        require(enabled(altered).equals(expected),"disabling a single connection unexpectedly reassigned automatic lanes");
        // Choose a user override away from the physically reserved receiving lane.
        var initial=build(original);var reservations=savedNode(initial,original.node.id()).rules().keySet();
        var keptOff=plain.turns().stream().filter(t->!reservations.contains(t.key())).findFirst().orElseThrow();
        var keptOn=plain.options().stream().filter(t->!t.automatic()&&!reservations.contains(t.key())&&t.movement().equals("直行")).findFirst().orElseThrow();
        var edited=withRules(original,Map.of(keptOff.key(),false,keptOn.key(),true));
        var built=build(edited);var saved=hub(built,original.node.id());
        require(!enabled(saved).contains(keptOff.key())&&enabled(saved).contains(keptOn.key()),"bypass construction overwrote an unrelated user lane connection");
        var restored=ClassicTurnPaint.restore(savedNode(built,original.node.id()),built);
        require(savedNode(restored,original.node.id()).rules().equals(edited.node.rules()),"bypass removal changed the user's explicit lane rules");
    }
    public static int run(){
        checks=0;
        for(int lanes=1;lanes<=4;lanes++)for(boolean left:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true})
            one(lanes,left,reverse,(lanes+(left?1:0)+(reverse?2:0))%4,lanes==3);
        for(boolean left:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true})multiple(left,reverse,true);
        enumerationOrders();
        manualRules();
        return checks;
    }
    public static void main(String[] args){
        if(args.length>0&&args[0].equals("baseline")){multiple(false,false,false);System.out.println("Baseline channelized lane check passed");}
        else if(args.length>0&&args[0].equals("identity")){enumerationOrders();System.out.println("Channelized turn identity verification passed: "+checks+" checks");}
        else System.out.println("Channelized lane direction verification passed: "+run()+" checks");
    }
    private ChannelizedLaneDirectionVerification(){}
}
