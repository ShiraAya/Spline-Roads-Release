package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Actual saved sockets, canonical decks, render masks and collision raster for an inner peel. */
public final class LaneTransferVerification {
    private static final UUID OWNER=new UUID(0,140015);
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void near(double actual,double expected,String message){check(Math.abs(actual-expected)<2e-6,message+": "+actual+" / "+expected);}
    private static RoadGraph.Node node(Point3 p,boolean cut){return new RoadGraph.Node(UUID.randomUUID(),p,Map.of(),null,TrafficSignals.NONE,cut);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p,UUID alignment,RoadCurve curve){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),p,5).withAlignment(alignment));
    }
    private static double triangle(Point3 a,Point3 b,Point3 c){return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))/2;}
    private static double area(List<RoadEnvelope.Deck> faces){return faces.stream().mapToDouble(f->triangle(f.a(),f.b(),f.c())).sum();}
    private static double floor(List<RoadEnvelope.Deck> faces,double x,double z){
        double hit=Double.POSITIVE_INFINITY;for(var face:faces)hit=Math.min(hit,face.ray(new Point3(x,150,z),new Point3(0,-1,0)));
        return 150-hit;
    }
    private static CrossSection host(){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        bands.add(new CrossSection.Band("shoulder_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2,0,"minecraft:stone"));
        for(String id:List.of("r2","r1","f1","f2"))bands.add(new CrossSection.Band(id,CrossSection.Kind.MOTOR,id.startsWith("r")?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4,0,"minecraft:stone"));
        bands.add(new CrossSection.Band("shoulder_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2,0,"minecraft:stone"));
        bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        return new CrossSection("inner_transfer",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static Point3 position(double x,double z,double rise){return new Point3(x,64+.03*x+rise,z);}
    private static void fixture(boolean reverse,boolean arrival,double rise){
        var profile=host();var ramp=new CrossSection("transfer_ramp",1,List.of(new CrossSection.Band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"minecraft:stone")),false,Map.of(),CrossSection.RoadClass.RAMP);
        var nodes=new ArrayList<RoadGraph.Node>();for(double x:new double[]{-160,-32,0,32,160})nodes.add(node(position(x,0,0),x!=160&&x!=-160));
        var alignment=UUID.randomUUID();var hosts=new ArrayList<RoadGraph.Segment>();
        for(int i=1;i<nodes.size();i++)hosts.add(road(nodes.get(i-1),nodes.get(i),profile,alignment,RoadCurve.line(nodes.get(i-1).position(),nodes.get(i).position())));
        double flow=reverse?-1:1,away=arrival?-flow:flow;String laneId=reverse?"r1":"f1";double lateral=reverse?-2:2;
        var lane=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(laneId)).findFirst().orElseThrow();
        var socket=new RoadGraph.Node(UUID.randomUUID(),position(0,lateral,0),Map.of(),new RoadGraph.LaneSocket(nodes.get(2).id(),laneId,hosts.get(1).edge().endPort(),hosts.get(2).edge().startPort(),0));
        var middle=node(position(away*60,lateral,rise),true);var outside=node(position(away*100,flow*28,rise),false);var rampAlignment=UUID.randomUUID();
        List<RoadGraph.Segment> route;
        if(!arrival)route=List.of(road(socket,middle,ramp,rampAlignment,RoadCurve.line(socket.position(),middle.position())),
                road(middle,outside,ramp,rampAlignment,new RoadCurve(middle.position(),position(away*78,lateral,rise),position(away*88,flow*28,rise),outside.position())));
        else route=List.of(road(outside,middle,ramp,rampAlignment,new RoadCurve(outside.position(),position(away*88,flow*28,rise),position(away*78,lateral,rise),middle.position())),
                road(middle,socket,ramp,rampAlignment,RoadCurve.line(middle.position(),socket.position())));
        var source=hosts.get(away>0?2:1);var target=new LaneJunctions.Target(source,lane,away>0?0:1,0,0);
        var planned=LaneTransfers.plan(route,target,arrival,hosts);double removed=planned.values().stream().mapToDouble(LaneTransferVerification::area).sum();
        check(removed>240&&removed<400,"finite selected-lane transfer across a 32 m work seam");
        double length=LaneTransfers.approachLength(target,route,hosts,!arrival);check(length>60&&length<100,"topology change waits for the entire entrance");
        var coplanar=new ArrayList<RoadGraph.Segment>();
        for(var r:route){
            var a=r.start().moved(position(r.start().position().x(),r.start().position().z(),0));var b=r.end().moved(position(r.end().position().x(),r.end().position().z(),0));
            var out=position(r.edge().out().x(),r.edge().out().z(),0);var in=position(r.edge().in().x(),r.edge().in().z(),0);
            coplanar.add(road(a,b,ramp,rampAlignment,new RoadCurve(a.position(),out,in,b.position())));
        }
        check(LaneTransfers.plan(coplanar,target,arrival,hosts).isEmpty(),"a coplanar mouth does not transfer the host lane");
        var returned=new ArrayList<>(route);var back=node(position(away*128,lateral,rise),false);
        var revisit=arrival?road(back,outside,ramp,rampAlignment,RoadCurve.line(back.position(),outside.position())):
                road(outside,back,ramp,rampAlignment,RoadCurve.line(outside.position(),back.position()));
        if(arrival)returned.add(0,revisit);else returned.add(revisit);
        near(LaneTransfers.plan(returned,target,arrival,hosts).values().stream().mapToDouble(LaneTransferVerification::area).sum(),removed,"a later return cannot acquire another source-lane transfer");
        var guide=LaneTransfers.guide(target,arrival,hosts,60);near(guide.get(0).distance(socket.position()),0,"guide begins at selected socket");
        check(guide.stream().anyMatch(p->Math.abs(p.x()-away*32)<1e-7),"guide retains the real work seam");
        var all=new ArrayList<>(hosts);all.addAll(route);
        try(var index=new SpatialRoads()){
            index.installAll(all);double actual=0;
            for(var h:hosts){
                actual+=area(RoadEnvelope.decks(h.ribbon(),profile,5))-area(index.get(h.edge().id()).decks());
                var path=index.ribbon(h.edge().id());var surface=new JunctionFaces(path,profile,RoadPaint.strips(h,path,path),index.laneMasks(h.edge().id()),index.mouthPaint(h.edge().id()));
                double drawn=surface.quads().stream().filter(q->q.layer()==JunctionFaces.Layer.BAND).mapToDouble(q->triangle(q.a(),q.b(),q.c())+triangle(q.a(),q.c(),q.d())).sum();
                near(drawn,area(index.solid(h.edge().id())),"rendered pavement and collision have identical ownership");
            }
            near(actual,removed,"provisional survey and installed canonical geometry use the same masks");
            var through=new ArrayList<RoadEnvelope.Deck>();for(var h:hosts)through.addAll(index.get(h.edge().id()).decks());
            for(int x=-120;x<=120;x+=8)for(double z:new double[]{-11,-9,-6,-2,2,6,9,11}){
                if(z==lateral)continue;near(floor(through,x+.23,z),64+.03*(x+.23)+(Math.abs(z)>10?.15:0),"neighbour lanes and slow bands remain whole");
            }
            double sample=away*24+.2;check(!Double.isFinite(floor(through,sample,lateral)),"source pavement is actually removed under the slope");
            check(CollisionColumnRaster.shapes(through,(int)Math.floor(sample),(int)Math.floor(lateral+.2)).isEmpty(),"no hidden flat collision remains below the transferred lane");
            boolean conflict=false;try{for(var r:all)index.validate(index.get(r.edge().id()),Set.of(r.edge().id()));}catch(RoadEnvelope.Conflict blocked){conflict=true;}
            check(conflict==(Math.abs(rise)<5.6),"neighbouring lane requires full clearance despite the transfer");
            var serialized=all.stream().map(GraphStorage::writeSegment).map(GraphStorage::readSegment).toList();
            try(var loaded=new SpatialRoads()){
                var reverseOrder=new ArrayList<>(serialized);Collections.reverse(reverseOrder);loaded.installAll(reverseOrder);
                for(var h:hosts)near(area(loaded.get(h.edge().id()).decks()),area(index.get(h.edge().id()).decks()),"saved socket and curves recreate identical pavement");
            }
            if(!reverse&&!arrival&&rise==8){
                var unrelatedStart=node(position(1000,1000,0),false);var unrelatedEnd=node(position(1100,1000,0),false);
                var unrelated=road(unrelatedStart,unrelatedEnd,profile,UUID.randomUUID(),RoadCurve.line(unrelatedStart.position(),unrelatedEnd.position()));
                var data=new net.minecraft.nbt.CompoundTag();data.putInt("Schema",1);data.putLong("Revision",1);var edges=new net.minecraft.nbt.ListTag();
                var reverseOrder=new ArrayList<>(all);Collections.reverse(reverseOrder);for(var r:reverseOrder)edges.add(GraphStorage.writeSegment(r));edges.add(GraphStorage.writeSegment(unrelated));data.put("Edges",edges);
                var store=GraphStorage.read(data);
                var deletion=EditorServer.transferDependencies(store,new EditHistory.Change(UUID.randomUUID(),route,List.of()));
                check(deletion.before().size()==route.size()+hosts.size()&&deletion.after().size()==hosts.size(),"deleting an inner ramp re-evaluates only its host component for terrain ownership");
                for(var h:hosts)check(deletion.before().contains(h)&&deletion.after().contains(h),"host becomes a before=after participant in the same authorized transaction");
                check(deletion.before().stream().noneMatch(r->r.edge().id().equals(unrelated.edge().id())),"unrelated alignments are not recruited as terrain dependencies");
                for(var old:deletion.before())store.spatial.remove(old.edge().id());store.spatial.installAll(deletion.after());
                for(var h:hosts)near(area(store.spatial.get(h.edge().id()).decks()),area(RoadEnvelope.decks(h.ribbon(),profile,5)),"the prepared host geometries restore the deleted ramp's source pavement");
                store.spatial.close();
            }
            try(var preview=index.planningCopy()){
                for(var r:route)preview.remove(r.edge().id());
                for(var h:hosts)near(area(preview.get(h.edge().id()).decks()),area(RoadEnvelope.decks(h.ribbon(),profile,5)),"preview undo restores the host");
                double kept=0;for(var h:hosts)kept+=area(RoadEnvelope.decks(h.ribbon(),profile,5))-area(index.get(h.edge().id()).decks());near(kept,removed,"preview undo cannot mutate the live masks");
            }
            for(var r:route)index.remove(r.edge().id());
            for(var h:hosts){near(area(index.get(h.edge().id()).decks()),area(RoadEnvelope.decks(h.ribbon(),profile,5)),"removing the ramp restores all source pavement");check(index.laneMasks(h.edge().id()).isEmpty(),"undo clears the render cut");}
        }
    }
    public static int run(){checks=0;for(boolean reverse:new boolean[]{false,true})for(boolean arrival:new boolean[]{false,true})for(double rise:new double[]{8,-8})fixture(reverse,arrival,rise);fixture(false,false,4);System.out.println("Lane transfer checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private LaneTransferVerification(){}
}
