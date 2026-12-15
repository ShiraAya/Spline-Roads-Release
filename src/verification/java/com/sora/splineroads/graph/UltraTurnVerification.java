package com.sora.splineroads.graph;

import java.util.*;

/** Reuse exactly the same port IDs for a saved player rule and the derived navigation graph. */
public final class UltraTurnVerification {
    public static List<RoadGraph.Segment> cross(CrossSection profile,Map<RoadGraph.TurnKey,Boolean> rules){
        return arms(Collections.nCopies(4,profile),rules,false);
    }
    static List<RoadGraph.Segment> arms(List<CrossSection> profiles,Map<RoadGraph.TurnKey,Boolean> rules,boolean retainedMedian){
        var node=new RoadGraph.Node(new UUID(1,1),new Point3(0,64,0),rules,null,TrafficSignals.NONE,false,retainedMedian);
        var roads=new ArrayList<RoadGraph.Segment>();
        int i=0;
        for(var profile:profiles){
            var d=List.of(new Point3(96,0,0),new Point3(-96,0,0),new Point3(0,0,96),new Point3(0,0,-96)).get(i);
            var end=new RoadGraph.Node(new UUID(2,++i),node.position().add(d));
            var c=RoadCurve.line(node.position(),end.position());
            roads.add(new RoadGraph.Segment(node,end,new RoadGraph.Edge(new UUID(3,i),new UUID(4,1),node.id(),end.id(),
                    c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND)));
        }
        return List.copyOf(roads);
    }
    private static int checks;
    private static void check(boolean ok,String detail){checks++;if(!ok)throw new AssertionError(detail);}
    private static RoadJunctions.Hub hub(List<RoadGraph.Segment> roads){
        return Objects.requireNonNull(RoadJunctions.hub(roads.get(0).start(),roads));
    }
    private static Set<String> moves(RoadJunctions.Hub h,UUID port,String lane){
        var result=new HashSet<String>();
        for(var t:h.turns())if(t.key().from().equals(port)&&t.key().lane().equals(lane))result.add(t.movement());
        return result;
    }
    private static List<RoadJunctions.Turn> returns(RoadJunctions.Hub h,UUID port){
        return h.turns().stream().filter(t->t.key().from().equals(port)&&t.movement().equals("掉头")).toList();
    }
    static void run(){
        var p=CrossSection.TWO_LANE;
        var t=arms(Collections.nCopies(3,p),Map.of(),false);
        var h=hub(t);var left=t.get(0).edge().startPort();var right=t.get(1).edge().startPort();
        check(moves(h,right,"reverse").equals(Set.of("直行","右转")),"Screenshot: no exit on the left");
        check(moves(h,left,"reverse").equals(Set.of("直行","左转","掉头")),"Opposite T approach with a left exit");
        var arm=RoadJunctions.Arm.at(t.get(0),t.get(0).start());
        double stop=JunctionMarkings.stopDistance(t.get(0),true,h.cuts().get(t.get(0).edge().id()));
        double scale=3.5/3.8;
        var tip=arm.portal(stop+7-.9*scale).at(-2+1.55*scale);
        check(h.paint().stream().anyMatch(x->x.kind()==JunctionMarkings.Kind.ARROW&&x.a().distance(tip)<1e-6&&x.d().equals(x.a())),
                "Existing left arrow actually missing");
        var u=new RoadGraph.TurnKey(left,"reverse",left,"forward");
        var restricted=hub(arms(Collections.nCopies(3,p),Map.of(u,false),false));
        check(returns(restricted,left).isEmpty(),"Explicit ban was ignored");
        check(!h.paint().isEmpty()&&h.paint().equals(restricted.paint()),"Implicit return changed the left arrow");
        var hand=hub(arms(Collections.nCopies(3,p),Map.of(u,true),false));
        check(!returns(hand,left).isEmpty()&&!hand.paint().equals(h.paint()),"Explicit return lost its authored arrow");
        var four=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow");
        var regular=hub(cross(four,Map.of()));
        check(returns(regular,left).size()==1&&returns(regular,left).get(0).key().equals(new RoadGraph.TurnKey(left,"lane_1",left,"lane_2")),"Wrong inside source or target");
        var dedicated=hub(arms(Collections.nCopies(3,four),Map.of(),false));
        check(returns(dedicated,right).size()==1&&moves(dedicated,right,"lane_1").equals(Set.of("掉头")),"Dedicated return changed");
        var manual=new RoadGraph.TurnKey(left,"lane_0",left,"lane_3");
        var edited=hub(cross(four,Map.of(manual,true)));
        check(returns(edited,left).size()==1&&returns(edited,left).get(0).key().equals(manual),"Player turn duplicated");
        var noLeft=h.turns().stream().filter(x->x.key().from().equals(left)&&x.movement().equals("左转")).findFirst().orElseThrow().key();
        check(returns(hub(arms(Collections.nCopies(3,p),Map.of(noLeft,false),false)),left).isEmpty(),"Disabled left generated a return");
        var closed=new HashMap<RoadGraph.TurnKey,Boolean>();
        for(var road:t.subList(1,3))closed.put(new RoadGraph.TurnKey(road.edge().startPort(),"reverse",left,"forward"),false);
        check(returns(hub(arms(Collections.nCopies(3,p),closed,false)),left).isEmpty(),"Closed receiving column was reused");
        check(returns(hub(cross(StandardSections.mirror(p),Map.of())),left).size()==1,"Mirrored traffic lost its inside lane");
        check(returns(hub(arms(Collections.nCopies(3,p),Map.of(),true)),left).isEmpty(),"Retained median crossed");
        var oneWay=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o1_one")).findFirst().orElseThrow();
        for(var profile:List.of(TrafficDirections.reverse(oneWay),StandardSections.divided(4,CrossSection.RoadClass.HIGHWAY,"yellow"),
                StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"rail"),StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"green"))){
            check(returns(hub(arms(List.of(profile,p,p,p),Map.of(),false)),left).isEmpty(),"Unrelated or blocked approach: "+profile.id());
        }
        System.out.println("UltraTurnVerification: "+checks+" checks passed");
    }
    private UltraTurnVerification(){}
}
