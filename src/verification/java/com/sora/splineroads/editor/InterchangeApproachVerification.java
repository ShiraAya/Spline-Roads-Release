package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Surveyed endpoints are measured after fitting, so an extension cannot fold back into a template. */
public final class InterchangeApproachVerification {
    private static int checks,oldBackward;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static double horizontal(Point3 p){return Math.hypot(p.x(),p.z());}
    private static double projection(Point3 p,Point3 direction){return p.x()*direction.x()+p.z()*direction.z();}
    private static void fitted(InterchangeLayout.Style style,int lanes){fitted(style,lanes,CrossSection.RoadClass.HIGHWAY);}
    private static void fitted(InterchangeLayout.Style style,int lanes,CrossSection.RoadClass type){
        var center=new Point3(51,40,-73);var plan=InterchangeLayout.place(style,new UUID(0,1011),center,.23,false);
        var ports=new ArrayList<>(plan.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z()-center.z(),p.position().x()-center.x())));
        var axes=new ArrayList<InterchangeEditor.Axis>();
        var section=StandardSections.divided(lanes,type,"green");
        for(var port:ports){
            var delta=port.position().sub(center);var direction=delta.mul(1/horizontal(delta));
            var begin=new Point3(center.x(),port.position().y(),center.z());
            var end=begin.add(new Point3(direction.x()*128,0,direction.z()*128));
            var main=plan.roads().stream().filter(r->!r.edge().profile().roadClass().connector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),section,tip.widthScale()*main.edge().profile().width(),port.position()));
        }
        var fitted=InterchangeEditor.adapt(plan,center,axes,false);
        if(style==InterchangeLayout.Style.CLOVERLEAF)weavingSeams(fitted);
        for(int i=0;i<ports.size();i++){
            var axis=axes.get(i);var original=ports.get(i);var port=fitted.ports().get(plan.ports().indexOf(original));
            var main=fitted.roads().stream().filter(r->!r.edge().profile().roadClass().connector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();boolean starts=main.start().equals(port);
            var inside=path.station(starts?Math.min(1,path.length()):Math.max(0,path.length()-1)).center();
            var departure=port.position().sub(inside);var arrival=axis.path().stations().get(1).center().sub(axis.path().stations().get(0).center());
            var end=axis.beyond(port.position(),axis.path().length(),48);
            var old=axis.at(Math.max(axis.path().length(),horizontal(axis.port().sub(center)))+48);
            if(projection(old.sub(port.position()),departure)<0)oldBackward++;
            check(projection(end.sub(port.position()),departure)>0,"fitted port extension points back into the template");
            check(axis.meter(end)>=axis.meter(port.position())+47.999,"extension reserve is measured from the old template port");
            var curve=InterchangeEditor.approach(port.position(),end,departure,arrival);var chord=end.sub(port.position());
            double previous=Double.NEGATIVE_INFINITY;
            for(int sample=0;sample<=100;sample++){
                double t=sample/100.;var point=curve.at(t);double at=projection(point.sub(port.position()),chord);
                check(at>=previous-1e-7,"exterior approach reverses direction and forms a loop");previous=at;
                check(projection(curve.tangent(t),chord)>0,"exterior approach has a backward control tangent");
            }
        }
    }
    private static void weavingSeams(InterchangeLayout.Plan fitted){
        int joints=0;
        for(var loop:fitted.roads())if(loop.edge().interchange().name().endsWith(" 环绕"))
            for(var collector:fitted.roads())if(InterchangeLayout.weavingSide(collector.edge().profile())!=0)
                for(var end:List.of(loop.start(),loop.end())){
                    if(!collector.start().id().equals(end.id())&&!collector.end().id().equals(end.id()))continue;
                    var a=loop.ribbon();var b=collector.ribbon();var x=a.station(loop.start().id().equals(end.id())?0:a.length());
                    var y=b.station(collector.start().id().equals(end.id())?0:b.length());
                    check(x.center().distance(y.center())<1e-8,"collector and loop share an ID but not their actual endpoint");
                    check(Math.abs(x.rightX()*y.rightX()+x.rightZ()*y.rightZ())>1-1e-10,"fitted weaving fade rotates one end cap into the adjoining collector");
                    check(Math.abs(x.widthScale()*loop.edge().profile().width()-y.widthScale()*collector.edge().profile().width())<1e-8,
                        "a weaving seam changed width while its local end frame was aligned");joints++;
                }
        check(joints==8,"cloverleaf regression must cover both ends of all four actual weaving loops");
    }
    private static void curvedAndGraded(){
        var curve=new RoadCurve(new Point3(0,20,0),new Point3(30,21,0),new Point3(75,23,20),new Point3(100,24,40));
        var path=RoadRibbon.of(curve);var profile=StandardSections.divided(6,CrossSection.RoadClass.HIGHWAY,"yellow");
        var axis=new InterchangeEditor.Axis(path,profile,profile.width(),new Point3(450,20,0));
        var fitted=axis.at(path.length()+140);var end=axis.beyond(fitted,path.length(),48);
        check(Math.abs(axis.meter(fitted)-(path.length()+140))<1e-7,"surveyed extrapolation mixes horizontal and 3D station units");
        check(Math.abs(axis.meter(end)-axis.meter(fitted)-48)<1e-7,"curved axis extension lost the remaining approach length");
        var departure=new Point3(1,.06,.15);var arrival=new Point3(1,-.04,.15);
        var join=InterchangeEditor.approach(new Point3(0,20,0),new Point3(80,22,12),departure,arrival);
        for(double t:new double[]{0,1}){
            var expected=t==0?departure:arrival;var actual=join.tangent(t);
            check(Math.abs(actual.y()/horizontal(actual)-expected.y()/horizontal(expected))<1e-12,"approach flattened a surveyed end grade");
        }
    }
    private static void freeSkewEnds(){
        // Actual fitted 75-degree, six-lane cloverleaf port from A-mode.
        var port=new Point3(549.9135212395051,66,-66.08350376407006);
        var departure=new Point3(.9988,0,.0485);var oldEnd=new Point3(240,66,0);
        var oldJoin=InterchangeEditor.approach(port,new Point3(port.x()+48,66,0),departure,new Point3(1,0,0));
        check(!InterchangeEditor.approachFits(oldJoin,24),"the skew fixture no longer reproduces the tightly folded legacy approach");
        for(double grade:new double[]{0,.02,-.02})for(boolean lower:List.of(false,true)){
            var tangent=new Point3(departure.x(),grade,departure.z());
            var curve=InterchangeEditor.extendedApproach(port,oldEnd,tangent,48,lower);var chord=curve.end().sub(curve.start());
            check(InterchangeEditor.approachFits(curve,24),"movable end still creates a short lateral return to the discarded source line");
            check(lower||curve.end().y()>=oldEnd.y(),"automatic free-end placement lowered a protected existing endpoint");
            var start=curve.tangent(0);
            check(Math.abs(start.y()/horizontal(start)-tangent.y()/horizontal(tangent))<1e-12,"free endpoint extension changed the fitted template's departure grade");
            for(int i=0;i<=100;i++){
                var delta=curve.at(i/100.).sub(port);
                check(Math.abs(delta.x()*chord.z()-delta.z()*chord.x())/horizontal(chord)<1e-8,"free endpoint extension has a horizontal wave");
            }
        }
    }
    private static void skewTemplateTails(){
        var center=new Point3(0,56,0);var original=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,2075),center,-Math.PI/24,false);
        var ports=new ArrayList<>(original.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z(),p.position().x())));
        var axes=new ArrayList<InterchangeEditor.Axis>();var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
        for(var port:ports){
            var delta=port.position().sub(center);double yaw=Math.abs(delta.x())>Math.abs(delta.z())?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?75:255);
            var begin=new Point3(center.x(),port.position().y(),center.z());var end=begin.add(new Point3(Math.cos(yaw)*240,0,Math.sin(yaw)*240));
            var road=original.roads().stream().filter(r->!r.edge().profile().roadClass().connector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=road.ribbon();var tip=path.station(road.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),profile,tip.widthScale()*road.edge().profile().width(),port.position()));
        }
        var fitted=InterchangeEditor.adapt(original,center,axes,false);var runs=RampMouths.layout(fitted.roads()).alignments();
        for(var port:fitted.ports()){
            var run=runs.stream().filter(a->!a.laneConnector()&&(a.pieces().get(0).start().id().equals(port.id())||a.pieces().get(a.pieces().size()-1).end().id().equals(port.id()))).findFirst().orElseThrow();
            boolean starts=run.pieces().get(0).start().id().equals(port.id());var end=run.fromEnd(starts,0).center();
            var direction=end.sub(run.fromEnd(starts,100).center());double length=horizontal(direction);
            for(int d=0;d<=100;d++){
                var delta=run.fromEnd(starts,d).center().sub(end);
                check(Math.abs(delta.x()*direction.z()-delta.z()*direction.x())/length<1e-7,"short skew fitting left an S bend inside the template before the exterior approach");
            }
        }
    }
    private static CrossSection slowProfile(boolean slow,boolean left){
        var ordinary=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        if(!slow)return left?StandardSections.mirror(ordinary):ordinary;
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("green_left",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(ordinary.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_right",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var profile=new CrossSection("surveyed_slow",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(profile):profile;
    }
    private static void surveyedSlowWidths(){
        for(boolean both:List.of(false,true))for(boolean left:List.of(false,true)){
            var center=new Point3(0,96,0);
            var original=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,3075),center,-Math.PI/24,false,5,left);
            var ports=new ArrayList<>(original.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z(),p.position().x())));
            double ground=ports.stream().mapToDouble(p->p.position().y()).min().orElseThrow();
            var axes=new ArrayList<InterchangeEditor.Axis>();
            for(var port:ports){
                var delta=port.position().sub(center);double yaw=Math.abs(delta.x())>Math.abs(delta.z())?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?75:255);
                var profile=slowProfile(both||port.position().y()<ground+1,left);
                var begin=new Point3(center.x(),port.position().y(),center.z());var end=begin.add(new Point3(Math.cos(yaw)*240,0,Math.sin(yaw)*240));
                var main=original.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
                var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
                axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),profile,tip.widthScale()*main.edge().profile().width(),port.position()));
            }
            var fitted=InterchangeEditor.adapt(original,center,axes,false);
            slowClearance(fitted,ground,both);
            stagedSlowSockets(fitted);
            stagedSlowContacts(fitted);
            var geometry=RampMouths.layout(fitted.roads());
            check(geometry.mouths().size()==16,"restoring the slow section lost an unchanged upper-road ramp mouth");
            int rows=0;var seen=new HashSet<UUID>();
            for(var road:fitted.roads()){
                var profile=road.edge().profile();
                if(!road.edge().laneConnector()&&profile.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE||b.kind()==CrossSection.Kind.WALK))
                    for(var row:road.ribbon().stations()){
                        double x=-profile.width()/2;
                        for(var band:profile.bands()){
                            var a=row.at(x);var b=row.at(x+band.width());x+=band.width();
                            if(!InterchangeWeaving.auxiliary(band))check(Math.abs(horizontal(b.sub(a))-band.width())<1e-6,"site fitting shrank the declared "+band.kind()+" width inside a slow corridor");
                        }
                        rows++;
                    }
                for(var node:List.of(road.start(),road.end()))if(node.socket()!=null&&node.socket().slowCrossing()&&seen.add(node.id())){
                    var hosts=fitted.roads().stream().filter(h->LaneJunctions.attached(node,h)).toList();
                    check(hosts.stream().anyMatch(h->LaneJunctions.sitsOnLane(node,h)),"a full-width slow corridor rejected its real motor mouth");
                    var host=hosts.get(0);var path=host.ribbon();var row=path.station(host.start().id().equals(node.socket().hostNode())?0:path.length());
                    var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(node.socket().lane())).findFirst().orElseThrow();
                    int side=node.socket().side();
                    var wrongWalk=node.moved(row.at(side*(host.edge().profile().width()/2-1.5)).add(new Point3(0,.15,0)));
                    var wrongLane=node.moved(row.at(lane.center()-side*lane.width()).add(new Point3(0,lane.height(),0)));
                    var wrongHeight=node.moved(node.position().add(new Point3(0,.2,0)));
                    for(var wrong:List.of(wrongWalk,wrongLane,wrongHeight))
                        check(hosts.stream().noneMatch(h->LaneJunctions.sitsOnLane(wrong,h)),"native slow-mouth validation accepted a different path or height");
                }
            }
            check(rows>100,"slow-width regression did not reach the fitted core");
            check(seen.size()==(both?16:8),"slow-width regression missed one of the actual ramp mouths");
        }
    }
    private static void slowClearance(InterchangeLayout.Plan plan,double ground,boolean both){
        var roads=plan.roads().stream().filter(s->!s.edge().laneConnector()).toList();
        var decks=new ArrayList<RoadEnvelope.Deck>();var alignments=new IdentityHashMap<RoadEnvelope.Deck,UUID>();
        for(var road:roads)for(var face:RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance())){
            decks.add(face);alignments.put(face,road.edge().alignment());
        }
        var index=new DeckClipIndex(decks);var nearby=new ArrayList<RoadEnvelope.Deck>();int crossings=0;
        for(var face:decks){
            nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
            for(var other:nearby)if(!alignments.get(face).equals(alignments.get(other))){
                check(RoadEnvelope.check(face,other)==null,"upper bicycle floor consumes the lower road's declared clearance");
                if(RoadEnvelope.overlap(face,other).size()>=3)crossings++;
            }
        }
        check(crossings>0,"slow-clearance fixture did not test intersecting main-road decks");
        for(var port:plan.ports())if(port.position().y()<ground+1)
            check(Math.abs(port.position().y()-ground)<1e-8,"cycle clearance moved the lower road");
        double top=plan.ports().stream().mapToDouble(p->p.position().y()).max().orElseThrow();
        check(both?top-ground>=7-1e-8:Math.abs(top-ground-7)<1e-8,
            "cycle clearance lowered a protected upper deck or moved an unaffected one");
    }
    private static void stagedSlowSockets(InterchangeLayout.Plan plan){
        var pieces=new ArrayList<RoadGraph.Segment>();var nodes=new HashMap<UUID,Point3>();
        for(var road:plan.roads()){
            for(var node:List.of(road.start(),road.end())){
                var known=nodes.putIfAbsent(node.id(),node.position());
                check(known==null||known.distance(node.position())<1e-8,"upper lift separated a shared node");
            }
            var path=road.ribbon();
            check(path.station(0).center().distance(road.start().position())<1e-8
                    &&path.station(path.length()).center().distance(road.end().position())<1e-8,
                "upper lift separated the measured path from its shared endpoint");
            var split=RoadJunctions.workSections(road,32,true);
            check(split.get(0).start().equals(road.start())&&split.get(split.size()-1).end().equals(road.end()),
                "measured work cuts moved an authored endpoint");
            for(var part:split){
                // Cycle/curb samples can differ by less than a picometre. A
                // saved section must still rebuild a nondegenerate ribbon.
                check(part.ribbon().length()>0,"measured work section has no valid ribbon");
                var data=part.edge().interchange();
                if(data!=null){
                    check(data.reference().isEmpty()||data.reference().size()==data.knots().size(),
                        "deduplicating measured samples desynchronized reference knots");
                    for(int i=1;i<data.knots().size();i++)check(data.knots().get(i).point().distance(data.knots().get(i-1).point())>1e-7,
                        "measured work section persisted a duplicate center");
                }
            }
            pieces.addAll(split);
        }
        var installed=new ArrayList<RoadGraph.Segment>();int sockets=0;
        for(var road:ConstructionOrder.hostOrder(pieces)){
            for(var node:List.of(road.start(),road.end()))if(node.socket()!=null){
                check(installed.stream().anyMatch(h->LaneJunctions.sitsOnLane(node,h)),
                    "staged preview reached a slow mouth before its actual host lane");sockets++;
            }
            installed.add(road);
        }
        check(sockets>0,"staged slow-route regression did not reach a native socket");
        var anchor=pieces.stream().filter(s->List.of(s.start(),s.end()).stream().anyMatch(n->n.socket()!=null&&n.socket().slowCrossing())).findFirst().orElseThrow();
        var distant=pieces.stream().filter(s->s.edge().alignment().equals(anchor.edge().alignment()))
                .filter(s->List.of(s.start(),s.end()).stream().noneMatch(n->n.id().equals(anchor.start().id())||n.id().equals(anchor.end().id())))
                .findFirst().orElseThrow();
        check(ConstructionOrder.hostOrder(List.of(anchor,distant)).size()==2,
            "an unchanged intermediate section blocked a disconnected edit subset");
    }
    private static SpatialRoads.Geometry pavement(RoadGraph.Segment road){
        var path=road.ribbon();
        return new SpatialRoads.Geometry(road,road,path,RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance()),
                Set.of(),Set.of(),List.of(),List.of(),Map.of());
    }
    /** Exercise the actual native-template collision path as each work piece
     * becomes visible, with no future piece available as a socket shortcut. */
    private static void stagedSlowContacts(InterchangeLayout.Plan plan){
        var incident=new HashMap<UUID,List<SpatialRoads.Geometry>>();var installed=new ArrayList<SpatialRoads.Geometry>();
        for(var road:ConstructionOrder.hostOrder(plan.roads())){
            var current=pavement(road);
            for(var node:List.of(road.start(),road.end()))incident.computeIfAbsent(node.id(),id->new ArrayList<>()).add(current);
            var validation=new SpatialRoads.ValidationSession(node->incident.getOrDefault(node,List.of()),List.of());
            for(var peer:installed){
                checks++;SpatialRoads.checkAdjusted(current,peer,(id,issue,label)->{
                    throw new AssertionError("staged slow pavement: "+label+issue);
                },validation);
            }
            installed.add(current);
        }
        boolean[] missingSocket={false},wrongHeight={false};
        for(var branch:installed)if(branch.segment().edge().laneConnector()){
            var lifted=branch.decks().stream().map(f->new RoadEnvelope.Deck(f.a().add(new Point3(0,.2,0)),f.b().add(new Point3(0,.2,0)),
                    f.c().add(new Point3(0,.2,0)),f.clearance(),f.strip(),f.thickness(),f.plantingSeat(),f.pier(),f.contact())).toList();
            var bad=new SpatialRoads.Geometry(branch.segment(),branch.presented(),branch.ribbon(),lifted,Set.of(),Set.of(),List.of(),List.of(),Map.of());
            for(var host:installed)if(!host.segment().edge().laneConnector()){
                if(!missingSocket[0])SpatialRoads.checkAdjusted(branch,host,(id,issue,label)->missingSocket[0]=true,
                        new SpatialRoads.ValidationSession(node->List.of(),List.of()));
                if(!wrongHeight[0])SpatialRoads.checkAdjusted(bad,host,(id,issue,label)->wrongHeight[0]=true,
                        new SpatialRoads.ValidationSession(node->incident.getOrDefault(node,List.of()),List.of(bad)));
                if(missingSocket[0]&&wrongHeight[0])break;
            }
            if(missingSocket[0]&&wrongHeight[0])break;
        }
        check(missingSocket[0],"same-template identity authorized a slow crossing without its real socket");
        check(wrongHeight[0],"a real slow socket authorized pavement above the walking crossing's motor plane");
    }
    public static int run(){
        checks=0;oldBackward=0;
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.TURBINE))for(int lanes:new int[]{6,8})fitted(style,lanes);
        fitted(InterchangeLayout.Style.CLOVERLEAF,6,CrossSection.RoadClass.ORDINARY);
        curvedAndGraded();freeSkewEnds();skewTemplateTails();surveyedSlowWidths();checks+=ConstructionOrderVerification.run();check(oldBackward>0,"the fitted-port regression fixture does not reproduce the former backward extension");
        System.out.println("Interchange approach checks="+checks+", formerly backward extensions="+oldBackward);return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeApproachVerification(){}
}
