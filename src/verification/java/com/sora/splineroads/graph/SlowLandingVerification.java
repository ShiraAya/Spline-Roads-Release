package com.sora.splineroads.graph;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.InterchangeOptions;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Verify the physical lane faces and native socket/port ownership after the NBT round trip. */
public final class SlowLandingVerification {
    private static int checks,landings,walkSamples;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static final Set<Style> templates=EnumSet.of(Style.DIRECTIONAL_T,Style.Y,Style.DIAMOND,Style.TURBINE,Style.STACK);
    private static final UUID OWNER=new UUID(0,616);
    private static void policy(){
        var slow=new Options(4,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false,true,true);
        for(var style:Style.values()){
            boolean allowed=templates.contains(style);
            check(style.supportsSlowRoads(true)==allowed,"Template policy "+style);
            check(style.supportsSlowRoads(false)==(style==Style.SPUI||allowed&&style!=Style.DIAMOND),"Retrofit policy "+style);
            var request=new CompoundTag();InterchangeOptions.write(request,slow);
            try{InterchangeOptions.readRoads(request,style);check(allowed,"Accepted legacy request "+style);}
            catch(IllegalArgumentException refused){check(!allowed&&InterchangeLayout.SLOW_ROAD_HINT.equals(refused.getMessage()),"Wrong rejection "+style);}
            var clean=MainRoadOptions.defaults(style);
            InterchangeOptions.writeRoads(request,style,clean);
            check(InterchangeOptions.readRoads(request,style).equals(clean),"Lost old template "+style);
        }
    }
    private static RoadGraph.Segment line(CrossSection profile,double y,UUID group){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,y,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(20,y,0));
        var curve=RoadCurve.line(a.position(),b.position());
        var piece=new Piece(group,Style.STACK,0,"test",List.of(new Knot(a.position(),profile.width()),new Knot(b.position(),profile.width())));
        var edge=new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5);
        return new RoadGraph.Segment(a,b,edge.withInterchange(piece));
    }
    private static RoadEnvelope.Deck triangle(double y,double z){
        return new RoadEnvelope.Deck(new Point3(2,y,z),new Point3(3,y,z),new Point3(2,y,z+.4),5,0);
    }
    private static void boundary(){
        UUID group=UUID.randomUUID();
        var profile=new Options(4,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false,true,false).profile(false);
        var host=line(profile,0,group);double z=profile.width()/2-1.5;
        var floor=triangle(.5,z);
        for(double gap:new double[]{2.49,2.5,2.51}){
            double y=gap+.5+RoadEnvelope.THICKNESS;
            var ramp=line(DiamondLayout.rampProfile(3.5),y,group);
            var roof=triangle(y,z);var ordinary=RoadEnvelope.check(floor,roof);
            check(ordinary!=null&&ordinary.required()==5,"General headroom changed");
            var issue=InterchangeLandings.check(host,host.ribbon(),floor,ramp,roof,ordinary);
            check((issue==null)==(gap>=2.5),"Slow clearance boundary "+gap);
            var other=line(ramp.edge().profile(),y,UUID.randomUUID());
            check(InterchangeLandings.check(host,host.ribbon(),floor,other,roof,ordinary)==ordinary,"Relaxed unrelated ramp");
            var motor=triangle(0,1);var above=triangle(y,1);var original=RoadEnvelope.check(motor,above);
            check(original!=null&&InterchangeLandings.check(host,host.ribbon(),motor,ramp,above,original)==original,"Relaxed motor band");
            var offset=new Point3(0,0,z);
            var shifted=new RoadGraph.Segment(ramp.start().moved(ramp.start().position().add(offset)),
                    ramp.end().moved(ramp.end().position().add(offset)),ramp.edge());
            try{
                var min=InterchangeLandings.verify(List.of(host,shifted));
                check(gap>=2.5&&Math.abs(min-gap)<1e-6,"Wrong as-built minimum "+min);
            }catch(RoadEnvelope.Conflict conflict){check(gap<2.5,"Rejected valid underside");}
        }
    }
    private static void passage(RoadGraph.Segment road){
        var edge=road.edge();if(edge.form()==null||!TrafficSignals.slowPath(edge.profile()))return;
        var path=road.ribbon();var decks=edge.surfaceForm().decks(road.start().position(),edge.clearance(),path,edge.profile());
        var index=new DeckClipIndex(decks);double x=-edge.profile().width()/2;
        for(var band:edge.profile().bands()){
            double left=x;x+=band.width();
            if(band.kind()!=CrossSection.Kind.WALK&&band.kind()!=CrossSection.Kind.CYCLE)continue;
            for(double d=.23;d<path.length();d+=2.71){
                if(edge.form().medianOpening(d,(left+x)/2))continue; // ordinary street junction owns its fill
                var frame=path.station(d);
                check(Math.abs(frame.at(left).distance(frame.at(x))-band.width())<1e-5,"Narrowed "+band.id());
                for(double f:new double[]{.03,.5,.97}){
                    var point=frame.at(left+f*band.width()).add(new Point3(0,band.height(),0));
                    var near=new ArrayList<RoadEnvelope.Deck>();index.collect(point,point,point,point,near);
                    check(near.stream().anyMatch(a->a.containsXZ(point)&&Math.abs(a.yAt(point)-point.y())<1e-4),
                          "Missing saved pavement "+band.id()+" "+point);walkSamples++;
                }
            }
        }
    }
    private static int sockets(Plan plan){
        var roads=plan.roads().stream().map(s->GraphStorage.readSegment(GraphStorage.writeSegment(s))).toList();
        check(roads.equals(plan.roads()),"Serialization changed generated geometry");
        for(var r:roads){
            check(r.edge().cycleSpans().isEmpty(),"Unrequested cycle underpass");
            check(r.edge().profile().bands().stream().noneMatch(InterchangeWeaving::auxiliary),"Extra weaving lane");
            passage(r);
        }
        var model=new RampGore.Layout(roads);int count=0;
        for(var run:model.geometry().alignments())if(run.laneConnector())for(boolean start:List.of(true,false)){
            var node=start?run.pieces().get(0).start():run.pieces().get(run.pieces().size()-1).end();
            var socket=node.socket();if(socket==null)continue;
            var hosts=roads.stream().filter(r->LaneJunctions.attached(node,r)).toList();
            check(hosts.size()==2,"Missing host port at "+node.position());
            var host=hosts.get(0);var profile=host.edge().profile();
            if(!TrafficSignals.slowPath(profile))continue;
            check(socket.side()==0&&!socket.slowCrossing(),"Wrong terminal kind");
            check(hosts.stream().allMatch(r->LaneJunctions.sitsOnLane(node,r)),"Detached socket "+node.position());
            var lane=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(socket.lane())).findFirst().orElseThrow();
            check(lane.equals(DiamondLayout.lane(profile,lane.flow(),0)),"Not the outermost lane");
            var path=host.ribbon();var row=path.station(socket.hostNode().equals(host.start().id())?0:path.length());
            var center=row.at(lane.center()).add(new Point3(0,lane.height(),0));
            check(center.distance(node.position())<1e-5,"Off-centre landing");
            var direction=RampMouths.tangent(run.fromEnd(start,0));
            check((RampMouths.dot(direction,RampMouths.tangent(row))>0)==(lane.flow()==CrossSection.Flow.FORWARD),"Reversed lane");
            var at=run.fromEnd(start,0);double half=run.profile().width()/2;
            check(Math.abs(at.at(-half).distance(at.at(half))-lane.width())<1e-5,"A new lane was added");
            double prior=0;boolean clear=false;
            for(double d=1;d<run.path().length();d++){
                var q=run.fromEnd(start,d);var delta=q.center().sub(center);
                check(Math.abs(delta.x()*direction.z()-delta.z()*direction.x())<1e-5,"Turn before clear "+node.position());
                check(delta.y()>=prior-1e-6,"Descending at landing");
                prior=delta.y();
                if(prior>=InterchangeLandings.rise(profile,lane)-.15){clear=true;break;}
            }
            check(clear,"Missing climb");
            var owner=run.pieces().get(start?0:run.pieces().size()-1);
            var point=run.fromEnd(start,1).center();
            check(model.parts(owner.edge().id()).stream().noneMatch(p->p.a().distance(point)<1.5),"Gore inside direct lane");
            var one=run.fromEnd(start,.1);var two=run.fromEnd(start,.25);
            int inward=lane.center()*(lane.flow()==CrossSection.Flow.FORWARD?1:-1)>0?-1:1;
            check(model.rails(owner.edge().id(),one.at(inward*(half-.2)),two.at(inward*(half-.2)),
                one.at(inward*half),two.at(inward*half)).isEmpty(),"Rail blocks merging lane "+node.position());
            count++;landings++;
        }
        return count;
    }
    private static void template(Style style,int mode){
        boolean mirror=mode==4,left=mode==5;boolean mixed=mode==3||mode==4;
        var options=MainRoadOptions.defaults(style);
        var section=new Options(4,mode==5?CrossSection.RoadClass.HIGHWAY:CrossSection.RoadClass.ORDINARY,
            Divider.YELLOW,false,mode!=1,mode!=0);
        for(var road:InterchangeLayout.mainRoads(style))if(!mixed||road.id().equals(mode==3?"main_1":"main_2"))
            options=options.with(road.id(),section);
        var tag=new CompoundTag();InterchangeOptions.writeRoads(tag,style,options);
        var restored=InterchangeOptions.readRoads(tag,style);
        check(restored.equals(DiamondLayout.normalize(style,options)),"Lost selected components");
        var plan=InterchangeLayout.place(style,OWNER,new Point3(1200,64,-840),mirror?.31:0,mirror,style.defaultLoops(),left,restored);
        int actual=sockets(plan);int expected=style.arms==3?(mixed?mode==3?4:2:6):mixed?4:8;
        check(actual==expected,style+" "+mode+" expected "+expected+" direct sockets, got "+actual);
        double gap=InterchangeLandings.verify(plan.roads());
        check(gap>=2.5-1e-6,"Clearance");
        System.out.printf(Locale.ROOT,"SR_GEOMETRY %s mode=%d sockets=%d clearance=%s%n",style,mode,actual,Double.isFinite(gap)?String.format(Locale.ROOT,"%.4f",gap):"no-crossing");
    }
    private static void rotatedLanding(){
        var options=new Options(6,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false,true,true);
        var plan=InterchangeLayout.place(Style.DIRECTIONAL_T,OWNER,new Point3(-240,112,-1378),.337,false,
                Style.DIRECTIONAL_T.defaultLoops(),false,options);
        int beds=0,advances=0;
        for(var m:RampMouths.layout(plan.roads()).mouths()){
            if(m.host().laneConnector()||!m.host().pieces().get(0).edge().interchange().name().equals("主路 1"))continue;
            var leaves=new ArrayList<RoadEnvelope.Deck>();var markings=new ArrayList<RoadEnvelope.Deck>();
            for(var r:m.host().pieces()){
                var form=r.edge().form();if(form==null)continue;
                var o=r.start().position();
                for(var f:form.faces()){
                    if(f.layer()!=RoadForm.Layer.LEAVES&&f.layer()!=RoadForm.Layer.PAINT)continue;
                    var tri=new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,0);
                    if(Math.abs(tri.area())>1e-9)(f.layer()==RoadForm.Layer.LEAVES?leaves:markings).add(tri);
                }
            }
            double h=m.ramp().profile().width()/2;
            for(int d=0;d<=96;d++){
                var at=m.rampAt(d);
                check(Math.abs(at.at(h).distance(at.at(-h))-4)<1e-4,"Direct landing grew shoulders at "+d);
            }
            for(double d=21.031;d<=68;d+=.125){
                var p=m.rampAt(d).center();
                check(leaves.stream().anyMatch(f->f.containsXZ(p)),"Interior planter seam "+p);
            }
            beds++;
            if(!m.start()){
                int painted=0;
                for(double d=74;d<97;d+=.02){
                    var p=m.hostAt(d).at(m.side()*10.);
                    if(markings.stream().anyMatch(f->f.containsXZ(p)))painted++;
                }
                check(painted>=8,"Missing advance hatching in reserved band");advances++;
            }
        }
        check(beds==4&&advances==2,"Incomplete rotated fixture");
    }
    public static void main(String[] args){
        policy();boundary();rotatedLanding();
        for(var style:templates)for(int mode=0;mode<6;mode++)template(style,mode);
        System.out.printf("Slow interchange checks=%d directLandings=%d slowPavementSamples=%d%n",checks,landings,walkSamples);
    }
    private SlowLandingVerification(){}
}
