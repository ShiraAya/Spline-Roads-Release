package com.sora.splineroads.editor;
import com.sora.splineroads.graph.*;
import java.util.*;

/** Survey the same wide crossing with and without the north-east slip. */
public final class SignalSeatVerification {
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,60,z));}
    private static final RoadGraph.Node center=node(359,-87);
    private static final UUID owner=UUID.randomUUID();
    private static CrossSection street(int lanes,boolean slow){return new InterchangeLayout.Options(lanes,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false,slow,slow).profile(false);}
    private static List<RoadGraph.Segment> build(int a,int b,double angle,boolean slow,boolean slip){
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<4;i++){
            var p=street(i%2==0?a:b,slow);var rad=i*Math.PI/2+(i%2==0?0:angle);
            var end=node(359+130*Math.cos(rad),-87+130*Math.sin(rad));var line=RoadCurve.line(center.position(),end.position());
            roads.add(new RoadGraph.Segment(center,end,new RoadGraph.Edge(UUID.randomUUID(),owner,center.id(),end.id(),line.out(),line.in(),p,5)));
        }
        if(!slip)return roads;
        var hub=RoadJunctions.hub(center,roads);var choices=SlipTurns.choices(hub,roads,false);
        return SlipTurns.plan(hub,roads,choices.stream().filter(c->c.label().equals("东 → 北")).findFirst().orElseThrow(),false,owner);
    }
    private static void test(List<RoadGraph.Segment> roads){
        var spatial=new SpatialRoads();
        try{
            spatial.installAll(roads);
            var hub=spatial.hub(center.id());
            var requests=new LinkedHashMap<UUID,TrafficSignals.Mount>();
            for(var arm:TrafficSignals.approaches(hub,id->spatial.get(id).segment()))requests.put(TrafficSignals.port(arm),new TrafficSignals.Mount(requests.size()%2,1));
            var changed=SignalPlacement.fit(spatial,hub,new TrafficSignals(true,20,3,1,0,requests),true);
            if(changed.signals().mounts().size()!=4)throw new AssertionError("Missing signals");
            var solid=new ArrayList<>(hub.deck());
            for(var road:roads)solid.addAll(spatial.solid(road.edge().id()));
            var posts=new ArrayList<RoadEnvelope.Deck>();
            for(var arm:TrafficSignals.approaches(hub,id->spatial.get(id).segment())){
                var port=TrafficSignals.port(arm);var mount=changed.signals().mounts().get(port);
                if(mount.phase()!=requests.get(port).phase()||mount.installation()==null||
                    Math.abs(mount.installation().foot().x()-mount.installation().head().x())>1e-6)
                    throw new AssertionError("Phase or mast alignment changed");
                var r=arm.segment();
                var saved=new RoadGraph.Segment(arm.starts()?changed:r.start(),arm.starts()?r.end():changed,r.edge());
                for(var head:TrafficSignals.heads(saved,saved.ribbon()))if(head.kind()==TrafficSignals.HeadKind.VEHICLE){
                    for(var post:head.pole().collision()){
                        if(solid.stream().anyMatch(f->RoadEnvelope.check(post,f)!=null)||posts.stream().anyMatch(f->RoadEnvelope.check(post,f)!=null))
                            throw new AssertionError("Mast enters pavement or another mast");
                    }
                    posts.addAll(head.pole().collision());
                }
            }
            if(posts.isEmpty())throw new AssertionError("No vehicles covered");
        }finally{spatial.close();}
    }
    private static void island(boolean slow){
        var roads=build(8,8,0,slow,true);
        var turn=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
        var corner=turn.start().position().add(turn.edge().form().islandAnchor());
        var spatial=new SpatialRoads();
        try{
            spatial.installAll(roads);var hub=spatial.hub(center.id());
            var arms=TrafficSignals.approaches(hub,id->spatial.get(id).segment());
            var requests=new LinkedHashMap<UUID,TrafficSignals.Mount>();
            for(var arm:arms)requests.put(TrafficSignals.port(arm),new TrafficSignals.Mount(requests.size()%2,1));
            var changed=SignalPlacement.fit(spatial,hub,new TrafficSignals(true,20,3,1,0,requests),true);
            var incoming=arms.stream().filter(a->a.z()>.99).findFirst().orElseThrow();
            var fit=changed.signals().mounts().get(TrafficSignals.port(incoming)).installation();
            var pole=center.position().add(new Point3(-fit.foot().z(),fit.foot().y(),fit.foot().x()));
            if(pole.distance(corner)>1.2)throw new AssertionError("Mast crosses the triangular island "+pole);
            if(slow)for(var arm:arms){
                var m=changed.signals().mounts().get(TrafficSignals.port(arm));
                if(m.installation().pedestrians().size()!=2)throw new AssertionError("Missing pedestrian head");
                for(var ped:m.installation().pedestrians()){
                    double offset=ped.foot().x()-m.meters();
                    if(ped.foot().z()*ped.front().z()>=0||offset>1.2&&offset<5.2)
                        throw new AssertionError("Pedestrian signal faces away from or obstructs the crossing");
                }
            }
        }finally{spatial.close();}
    }
    private static void blocked(){
        var roads=build(8,8,0,false,false);
        var hub=RoadJunctions.hub(center,roads);
        var arms=roads.stream().map(r->RoadJunctions.Arm.at(r,center)).toList();
        var cover=new RoadEnvelope.Deck(new Point3(0,60,-400),new Point3(800,60,-400),new Point3(359,60,300),5,0);
        try{
            TrafficSignals.fitMount(arms.get(0),2,new TrafficSignals.Mount(0,2),hub,arms,List.of(cover),new ArrayList<>(),null);
            throw new AssertionError("Placed mast on an entirely occupied site");
        }catch(IllegalArgumentException ex){
            if(!ex.getMessage().equals("接入口外没有可安全安装信号灯的位置"))throw ex;
        }
    }
    public static void main(String[] args){
        for(boolean slip:List.of(true,false))for(boolean slow:List.of(true,false))
            for(int a:List.of(8,6,4))for(int b:List.of(8,4))for(double r:new double[]{0,.12,-.15})
                test(build(a,b,r,slow,slip));
        blocked();island(true);island(false);
        System.out.println("SR_SIGNAL 72 junctions, 288 approaches and fully blocked site passed");
    }
    private SignalSeatVerification(){}
}
