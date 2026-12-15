package com.sora.splineroads.graph;

import java.util.*;

/** Stations span real work seams but never gain fictitious space through a junction. */
public final class TollContinuityVerification {
    private static final UUID OWNER=new UUID(20261208,8);
    private static int checks;
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve curve,UUID alignment){
        var p=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),p,5).withAlignment(alignment));
    }
    private static RoadGraph.Segment line(double x,double length){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+length,64,0));
        return road(a,b,RoadCurve.line(a.position(),b.position()),UUID.randomUUID());
    }
    private static void rejected(Runnable action,String why){boolean failed=false;try{action.run();}catch(IllegalArgumentException expected){failed=true;}check(failed,why);}
    private static TollStation.Config config(RoadGraph.Segment road){return InlineStation.defaults(road).withName("连续道路收费站");}
    private static void inspect(InlineStation.Placement plan,Point3 expectedCenter){
        check(plan.before().size()>1,"station did not consume multiple actual work pieces");
        check(plan.after().stream().map(s->s.edge().id()).distinct().count()==plan.after().size(),"replacement duplicated edge IDs");
        var cores=plan.after().stream().filter(s->s.edge().toll()!=null&&s.edge().toll().zone()==TollStation.Zone.CORE).toList();
        check(!cores.isEmpty(),"station core missing");
        check(Math.abs(cores.stream().mapToDouble(s->s.ribbon().length()).sum()-28)<.1,"station core length is not 28 metres");
        for(var core:cores)check(TollStation.coreCenter(core).center().distance(expectedCenter)<.1,"core center shifted across an authored/work seam");
        var sourceSigns=cores.stream().flatMap(s->TollFurniture.build(s,s.ribbon()).signs().stream()).toList();
        check(sourceSigns.stream().filter(s->s.text().equals("连续道路收费站")).count()==2,"split station duplicated/lost carriageway name boards");
        var cut=cores.stream().flatMap(s->RoadJunctions.workSections(s,3.25).stream()).toList();
        var slicedSigns=cut.stream().flatMap(s->TollFurniture.build(s,s.ribbon()).signs().stream()).toList();
        check(sourceSigns.size()==slicedSigns.size(),"construction cut duplicated/lost station equipment labels");
        for(var slice:cut)check(TollStation.coreCenter(slice).center().distance(expectedCenter)<.1,"further work cut lost composite station coordinates");
        for(var zone:TollStation.Zone.values()){
            var group=plan.after().stream().filter(s->s.edge().toll()!=null&&s.edge().toll().zone()==zone).toList();
            check(group.get(0).edge().toll().from()==0&&group.get(group.size()-1).edge().toll().to()==1,"zone does not cover its complete interval");
            for(int i=1;i<group.size();i++){
                var a=group.get(i-1);var b=group.get(i);var x=a.ribbon().station(a.ribbon().length());var y=b.ribbon().station(0);
                check(a.end().id().equals(b.start().id())&&x.center().distance(y.center())<1e-5,"seam graph node or geometry disconnected");
                check(Math.abs(x.widthScale()*a.edge().profile().width()-y.widthScale()*b.edge().profile().width())<.02,"width jumps at a toll work seam");
            }
        }
    }
    private static void straight(){
        var source=line(0,400);var parts=RoadJunctions.workSections(source,50);var selected=parts.get(3);var cfg=config(selected);
        rejected(()->InlineStation.insert(selected,25.8,cfg),"isolated 50 m piece should be too short");
        var corridor=InlineStation.corridor(parts,selected.edge().id());check(corridor.roads().size()==parts.size(),"usable work seams were treated as road ends");
        double meter=corridor.selectedOffset()+25.8;var plan=InlineStation.insert(corridor,meter,cfg);inspect(plan,source.ribbon().station(meter).center());
        var graph=new RoadGraph();graph.replace(graph.revision(),List.of(),parts,OWNER,false);
        graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,false);
        check(graph.nodes().stream().anyMatch(n->n.id().equals(source.start().id()))&&graph.nodes().stream().anyMatch(n->n.id().equals(source.end().id())),"station replaced original exterior endpoints");
        var limits=InlineStation.limits(corridor,cfg);
        rejected(()->InlineStation.insert(corridor,25.8,cfg),"real end overrun was silently allowed");
        check(limits.nearest(25.8)==limits.first(),"nearest valid center unavailable despite a long continuous road");
        check(InlineStation.insert(corridor,limits.nearest(25.8),cfg).after().stream().anyMatch(s->s.edge().toll()!=null),"nearest legal center does not build");
        var reverseOrder=new ArrayList<>(parts);Collections.reverse(reverseOrder);
        for(var seed:List.of(parts.get(0),parts.get(parts.size()-1))){
            var fromEitherEnd=InlineStation.corridor(reverseOrder,seed.edge().id());
            check(fromEitherEnd.roads().equals(parts),"corridor order depends on selection or collection iteration order");
            check(fromEitherEnd.ribbon().station(fromEitherEnd.selectedOffset()+25.8).center().distance(seed.ribbon().station(25.8).center())<.002,
                    "local selected meter moved when selecting from the opposite end");
        }
    }
    private static void curved(){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(200,64,0));var c=new RoadGraph.Node(UUID.randomUUID(),new Point3(400,64,50));var id=UUID.randomUUID();
        var first=road(a,b,new RoadCurve(a.position(),new Point3(60,64,-35),new Point3(140,64,0),b.position()),id);
        var second=road(b,c,new RoadCurve(b.position(),new Point3(260,64,0),new Point3(340,64,50),c.position()),id);
        var parts=new ArrayList<RoadGraph.Segment>();parts.addAll(RoadJunctions.workSections(first,41));parts.addAll(RoadJunctions.workSections(second,41));
        var corridor=InlineStation.corridor(parts,second.edge().id());double meter=first.ribbon().length()+3;
        inspect(InlineStation.insert(corridor,meter,config(first)),corridor.ribbon().station(meter).center());
        var reverseFirst=road(c,b,new RoadCurve(second.curve().end(),second.curve().in(),second.curve().out(),second.curve().start()),id);
        var reverseSecond=road(b,a,new RoadCurve(first.curve().end(),first.curve().in(),first.curve().out(),first.curve().start()),id);
        var backwards=new ArrayList<RoadGraph.Segment>();backwards.addAll(RoadJunctions.workSections(reverseFirst,41));backwards.addAll(RoadJunctions.workSections(reverseSecond,41));
        var reverseCorridor=InlineStation.corridor(backwards,reverseSecond.edge().id());double reverseMeter=reverseFirst.ribbon().length()-3;
        check(reverseCorridor.roads().size()==backwards.size(),"reverse-authored curved alignment stopped at a work seam");
        inspect(InlineStation.insert(reverseCorridor,reverseMeter,config(reverseSecond)),reverseCorridor.ribbon().station(reverseMeter).center());
    }
    private static void boundaries(){
        var source=line(0,300);var parts=new ArrayList<>(RoadJunctions.workSections(source,50));var seam=parts.get(1).start();
        var end=new RoadGraph.Node(UUID.randomUUID(),seam.position().add(new Point3(0,0,80)));
        parts.add(road(seam,end,RoadCurve.line(seam.position(),end.position()),UUID.randomUUID()));
        var corridor=InlineStation.corridor(parts,source.edge().id());
        check(corridor.roads().size()==1,"inline station crossed a true branching junction");
        check(!InlineStation.limits(corridor,config(source)).available(),"junction falsely enlarged the station area");
        var other=line(1000,500);other=new RoadGraph.Segment(other.start(),other.end(),other.edge().withAlignment(source.edge().alignment()));
        var disconnected=InlineStation.corridor(List.of(source,other),source.edge().id());check(disconnected.roads().size()==1,"disconnected alignment copy counted as usable road");
    }
    private static void parallelResume(){
        var reference=List.of(RoadCurve.line(new Point3(0,64,0),new Point3(300,64,0)));
        check(ParallelRoadGeometry.resume(reference,null,null,null)==null,"empty drawing manufactured an endpoint");
        var range=ParallelRoadGeometry.resume(reference,new Point3(170,72,18),null,null);
        check(Math.abs(range.from()-170d/300)<1e-5&&range.from()==range.to()&&Math.abs(range.lateral()-18)<1e-6&&range.y()==72,"build-success restart lost the committed endpoint, offset or height: "+range);
        var continued=range.moveEndpoint(reference,false,new Point3(250,72,18),false);
        var curves=ParallelRoadGeometry.curves(reference,continued);
        check(curves.get(0).start().distance(new Point3(170,72,18))<.002,"resumed geometry does not meet the last committed endpoint");
    }
    public static int run(){checks=0;straight();curved();boundaries();parallelResume();return checks;}
    public static void main(String[] args){System.out.println("TollContinuityVerification: "+run()+" checks passed");}
    private TollContinuityVerification(){}
}
