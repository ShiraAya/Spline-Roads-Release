package com.sora.splineroads.graph;

import java.util.*;

/** Explicit ordinary grade contacts, segmented role inheritance and the actual
 * shaft/cap/planting footprints used by the live world checks. */
public final class NativeDrawingPierVerification {
    private static int checks;
    private static void require(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    public static int run(){
        checks=0;
        for(double yaw:new double[]{0,.47,Math.PI/2})for(int side:new int[]{-1,1}){
            var lower=road(point(-150,56,0,yaw),point(150,56,0,yaw),section("o6_green"));
            var upper=road(point(-150,65.99,0,yaw),point(150,65.99,0,yaw),section("o4_green"));
            double run=Math.sqrt(43.6*43.6-9.99*9.99-16);
            var slope=road(point(-20,65.99,side*10,yaw),point(-20+run,56,side*14,yaw),section("o1_one"));
            var from=choice(upper,side);var to=choice(lower,side);
            var connected=RoadJunctions.connect(slope,List.of(upper,lower),true,true,from,to,false);
            var branches=connected.after().stream().filter(s->s.edge().alignment().equals(slope.edge().alignment())).toList();
            require(branches.size()==1,"ordinary exterior grade connection was spuriously split at a centreline crossing");
            var branch=branches.get(0);
            require(branch.start().position().equals(slope.start().position())&&branch.end().position().equals(slope.end().position()),"explicit outer contact silently moved");
            require(branch.start().socket()!=null&&branch.end().socket()!=null,"explicit ordinary grade contact did not create real lane sockets");
            require(branch.edge().profile().equals(slope.edge().profile())&&branch.edge().laneConnector(),"connection changed the authored section or lost its saved role");
            require(Math.abs(branch.ribbon().length()-43.6)<1e-6,"drawn 43.6 m slope changed length on the server");

            // The queued route can have an almost level first work piece.
            var longRoad=road(point(-100,65.99,side*10,yaw),point(100,56,side*14,yaw),section("o1_one"));
            var a=longRoad.start().position();var b=longRoad.end().position();
            longRoad=longRoad.reshaped(longRoad.start(),longRoad.end(),a.mix(b,1d/3).add(new Point3(0,3.33,0)),a.mix(b,2d/3).add(new Point3(0,-3.33,0)));
            var marked=RoadJunctions.gradeLaneRoute(List.of(longRoad),List.of(upper,lower),from,to);
            var pieces=RoadJunctions.workSections(marked.get(0),10);
            require(pieces.size()>10&&pieces.stream().allMatch(s->s.edge().laneConnector()),"background work cuts lost the ordinary connector role");
            var first=pieces.get(0);
            require(Math.abs(first.start().position().y()-first.end().position().y())<.5,"near-level endpoint regression did not exercise a small local grade");
            var endLayout=RoadJunctions.connect(first,List.of(upper,lower),true,false,from,to,false);
            require(endLayout.after().stream().anyMatch(s->s.start().id().equals(first.start().id())&&s.start().socket()!=null
                    &&s.start().position().equals(first.start().position())),"work-piece connection fell back to a hidden centreline snap");
        }
        for(double yaw:new double[]{0,.47})for(int side:new int[]{-1,1})mouthOwnership(yaw,side,false);
        mouthOwnership(0,1,true);
        surveyedMouthOwnership(null);surveyedMouthOwnership(RoadForm.Kind.ACCESS_HOST);surveyedMouthOwnership(RoadForm.Kind.SLIP_HOST);
        surveyedSurfaceContacts();
        mappedMotorSockets();
        outerRefuge();offsetCap();
        System.out.println("Native ordinary grade/pier checks: "+checks);return checks;
    }
    private static void mouthOwnership(double yaw,int side,boolean upperFour){
        var lower=road(point(-80,56,0,yaw),point(80,56,0,yaw),section("o6_green"));
        var upper=road(point(-120,65.99,0,yaw),point(120,65.99,0,yaw),section(upperFour?"o4_green":"o6_green"));
        double lateral=upperFour?4:0,run=Math.sqrt(43.6*43.6-9.99*9.99-lateral*lateral);
        var drawing=road(point(-20,65.99,side*(14-lateral),yaw),point(-20+run,56,side*14,yaw),section("o1_one"));
        var plan=RoadJunctions.connect(drawing,List.of(upper,lower),true,true,choice(upper,side),choice(lower,side),false);
        var branch=plan.after().stream().filter(s->s.edge().alignment().equals(drawing.edge().alignment())).findFirst().orElseThrow();
        java.util.function.Function<UUID,List<RoadGraph.Segment>> incident=id->plan.after().stream()
                .filter(s->s.start().id().equals(id)||s.end().id().equals(id)).toList();
        java.util.function.Function<UUID,List<RoadGraph.Segment>> attached=id->plan.after().stream()
                .filter(s->s.start().socket()!=null&&s.start().socket().hostNode().equals(id)
                        ||s.end().socket()!=null&&s.end().socket().hostNode().equals(id)).toList();
        var authored=branch.ribbon();var presented=RampMouthSurface.apply(authored,branch,incident,RoadGraph.Segment::ribbon);
        require(presented==authored,"two parallel host levels averaged the authored grade or endpoint height");
        var masks=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var original:List.of(upper,lower)){
            var seed=plan.after().stream().filter(s->s.edge().alignment().equals(original.edge().alignment())).findFirst().orElseThrow();
            masks.putAll(LaneTransfers.connected(seed,incident,attached,RoadGraph.Segment::ribbon));
        }
        require(!masks.isEmpty(),"saved ordinary sockets did not restore lane ownership masks");
        var branchFaces=RoadEnvelope.decks(presented,branch.edge().profile(),5);
        var branchIndex=new DeckClipIndex(branchFaces);var near=new ArrayList<RoadEnvelope.Deck>();
        var remaining=new ArrayList<RoadEnvelope.Violation>();var lowerFaces=new ArrayList<RoadEnvelope.Deck>();
        boolean bounded=true,clearanceBounded=true,unselectedPreserved=true,actuallyCut=false;
        for(var host:plan.after())if(!host.edge().alignment().equals(branch.edge().alignment())){
            var cuts=masks.getOrDefault(host.edge().id(),List.of());
            for(var mask:cuts)for(var p:List.of(mask.a(),mask.b(),mask.c())){
                double across=side*(-p.x()*Math.sin(yaw)+p.z()*Math.cos(yaw));
                bounded&=across>=host.edge().profile().width()/2-4.5-1e-7&&across<=host.edge().profile().width()/2+1e-7;
                double along=p.x()*Math.cos(yaw)+p.z()*Math.sin(yaw);
                double parameter=((along+20)*run+(across-(14-lateral))*lateral)/(run*run+lateral*lateral);
                double rampY=65.99-9.99*parameter;
                clearanceBounded&=Math.abs(rampY-p.y())<=5+RoadEnvelope.THICKNESS+2e-7;
            }
            var raw=RoadEnvelope.decks(host.ribbon(),host.edge().profile(),5);var clipped=LaneTransfers.clip(raw,cuts);
            actuallyCut|=area(clipped)<area(raw)-1;
            // The full five unselected motor bands and the median survive.
            double keep=host.edge().profile().width()/2-4.5;
            var protectedFaces=RoadEnvelope.strip(host.ribbon(),side>0?-host.edge().profile().width()/2: -keep,
                    side>0?keep:host.edge().profile().width()/2,0,5);
            unselectedPreserved&=Math.abs(area(LaneTransfers.clip(protectedFaces,cuts))-area(protectedFaces))<1e-5;
            if(host.edge().alignment().equals(lower.edge().alignment()))lowerFaces.addAll(clipped);
            for(var face:clipped){
                near.clear();branchIndex.collect(face.a(),face.b(),face.c(),face.c(),near);
                for(var ramp:near){var issue=RoadEnvelope.check(ramp,face);if(issue!=null)remaining.add(issue);}
            }
        }
        require(bounded&&actuallyCut,"ordinary mouth did not cut precisely the selected outer lane and adjacent shoulder");
        require(clearanceBounded,"ordinary mouth cut an already vertically clear host surface");
        require(unselectedPreserved,"ordinary mouth removed another lane, median or opposite shoulder");
        var clearLower=point(-19,56,side*13,yaw);
        require(lowerFaces.stream().anyMatch(f->f.containsXZ(clearLower)),"upper endpoint deleted the vertically clear lower pavement");
        if(upperFour){
            require(!remaining.isEmpty(),"four-to-six diagonal wrongly removed the next lower motor lane");
            require(remaining.stream().allMatch(v->Math.abs(v.at().z()-9.5)<1e-6&&v.available()>4.66&&v.available()<4.68&&v.required()==5),
                    "four-to-six remaining conflict was not the real 4.67/5 m unselected-lane clearance: "+remaining);
        }else require(remaining.isEmpty(),"valid six-to-six exterior drawing retained a false host overlap: "+remaining);
    }
    private static double area(List<RoadEnvelope.Deck> faces){return faces.stream().mapToDouble(f->Math.abs(f.area())/2).sum();}
    private static void surveyedMouthOwnership(RoadForm.Kind kind){
        var lower=surveyed(road(new Point3(-80,56,0),new Point3(80,56,0),section("o6_green")),2,kind);
        var upper=surveyed(road(new Point3(-120,65.99,0),new Point3(120,65.99,0),section("o6_green")),1,kind);
        double run=Math.sqrt(43.6*43.6-9.99*9.99);
        var drawing=road(new Point3(-20,65.99,17.5),new Point3(-20+run,56,17.5),section("o1_one"));
        var plan=RoadJunctions.connect(drawing,List.of(upper,lower),true,true,choice(upper,1),choice(lower,1),false);
        var branch=plan.after().stream().filter(s->s.edge().alignment().equals(drawing.edge().alignment())).findFirst().orElseThrow();
        require(branch.start().position().equals(drawing.start().position())&&branch.end().position().equals(drawing.end().position()),"surveyed mainline moved an explicit edge");
        java.util.function.Function<UUID,List<RoadGraph.Segment>> incident=id->plan.after().stream().filter(s->s.start().id().equals(id)||s.end().id().equals(id)).toList();
        java.util.function.Function<UUID,List<RoadGraph.Segment>> attached=id->plan.after().stream().filter(s->s.start().socket()!=null&&s.start().socket().hostNode().equals(id)
                ||s.end().socket()!=null&&s.end().socket().hostNode().equals(id)).toList();
        var allMasks=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var original:List.of(upper,lower)){
            var seed=plan.after().stream().filter(s->s.edge().alignment().equals(original.edge().alignment())).findFirst().orElseThrow();
            allMasks.putAll(LaneTransfers.connected(seed,incident,attached,RoadGraph.Segment::ribbon));
        }
        require(!allMasks.isEmpty(),"existing MAIN / native host silently lost its selected-lane transfer: "+kind);
        for(var socket:List.of(branch.start(),branch.end()))require(plan.after().stream().anyMatch(s->LaneJunctions.sitsOnLane(socket,s)),"mapped outer edge failed saved socket validation: "+kind);
        var ramps=RoadEnvelope.decks(branch.ribbon(),branch.edge().profile(),5);var index=new DeckClipIndex(ramps);var near=new ArrayList<RoadEnvelope.Deck>();
        boolean confined=true,physicalClear=true,renderMatches=true,holeKept=true,paintClear=true;
        for(var host:plan.after())if(!host.edge().alignment().equals(branch.edge().alignment())){
            var masks=allMasks.getOrDefault(host.edge().id(),List.of());var source=LaneTransfers.originalDecks(host,host.ribbon());var actual=LaneTransfers.clip(source,masks);
            for(var cut:masks)for(var p:List.of(cut.a(),cut.b(),cut.c()))confined&=p.z()>=11.875-1e-7&&p.z()<=17.5+1e-7;
            for(var face:actual){near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);for(var ramp:near)physicalClear&=RoadEnvelope.check(face,ramp)==null;}
            var form=host.edge().surfaceForm();
            if(form!=null){
                var faces=LaneTransfers.formFaces(form,host.start().position(),masks);
                for(var face:faces)if(face.layer()==RoadForm.Layer.PAINT){
                    var paint=new RoadEnvelope.Deck(host.start().position().add(face.a()),host.start().position().add(face.b()),host.start().position().add(face.c()),0,0);
                    for(var mask:masks)paintClear&=!RoadEnvelope.hasArea(RoadEnvelope.overlap(paint,mask));
                }
                var rendered=new RoadForm(form.group(),form.kind(),form.rows(),faces).decks(host.start().position(),5);
                renderMatches&=Math.abs(area(rendered)-area(actual))<1e-5;
                var hole=new Point3(-9,host.start().position().y(),16.3);
                holeKept&=source.stream().noneMatch(f->f.containsXZ(hole))&&rendered.stream().noneMatch(f->f.containsXZ(hole))&&masks.stream().noneMatch(f->f.containsXZ(hole));
                require(faces.stream().filter(f->f.layer()==RoadForm.Layer.METAL).toList().equals(form.faces().stream().filter(f->f.layer()==RoadForm.Layer.METAL).toList()),"ownership cut removed unrelated saved equipment");
            }
        }
        require(confined,"surveyed ownership used nominal half-width instead of mapped lane boundaries");
        require(physicalClear,"saved surveyed mainline retained a false ordinary-mouth conflict: "+kind);
        require(renderMatches&&holeKept&&paintClear,"native deck/paint rendering filled a hole or disagreed with collision: "+kind);
    }
    private static RoadGraph.Segment surveyed(RoadGraph.Segment road,int order,RoadForm.Kind kind){
        var a=road.start().position();var b=road.end().position();
        var knots=List.of(new InterchangeLayout.Knot(a,28),new InterchangeLayout.Knot(new Point3(-40,a.y(),0),35),
                new InterchangeLayout.Knot(new Point3(40,a.y(),0),35),new InterchangeLayout.Knot(b,28));
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withInterchange(new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.STACK,order,"主路 "+order,knots)));
        if(kind==null)return road;
        var path=road.ribbon();var hole=List.of(new RoadEnvelope.Deck(new Point3(-10,a.y(),16),new Point3(-8,a.y(),16),new Point3(-8,a.y(),16.6),0,0),
                new RoadEnvelope.Deck(new Point3(-10,a.y(),16),new Point3(-8,a.y(),16.6),new Point3(-10,a.y(),16.6),0,0));
        var faces=new ArrayList<RoadForm.Face>();
        for(var deck:LaneTransfers.clip(RoadEnvelope.decks(path,road.edge().profile(),5),hole))
            faces.add(new RoadForm.Face(deck.a().sub(a),deck.b().sub(a),deck.c().sub(a),0x777777,RoadForm.Layer.DECK));
        for(var paint:LaneTransfers.clip(RoadEnvelope.strip(path,12.6,12.7,.01,0),hole))
            faces.add(new RoadForm.Face(paint.a().sub(a),paint.b().sub(a),paint.c().sub(a),0xffffff,RoadForm.Layer.PAINT));
        faces.add(new RoadForm.Face(new Point3(2,1,0),new Point3(2,2,0),new Point3(2,2,1),0x777777,RoadForm.Layer.METAL));
        var rows=path.stations().stream().map(r->new RoadForm.Row(r.center().sub(a),r.rightX(),r.rightZ(),r.widthScale()*28,r.widening(),0)).toList();
        var edge=road.edge().withForm(new RoadForm(UUID.randomUUID(),kind,rows,faces));
        if(kind==RoadForm.Kind.SLIP_HOST)edge=edge.withInterchange(null);
        return new RoadGraph.Segment(road.start(),road.end(),edge);
    }
    private static void surveyedSurfaceContacts(){
        for(var kind:new RoadForm.Kind[]{null,RoadForm.Kind.ACCESS_HOST,RoadForm.Kind.SLIP_HOST}){
            var lower=surveyed(road(new Point3(-80,56,0),new Point3(80,56,0),section("o6_green")),2,kind);
            var upper=surveyed(road(new Point3(-120,65.99,0),new Point3(120,65.99,0),section("o6_green")),1,null);
            double run=Math.sqrt(43.6*43.6-9.99*9.99);
            var drawing=road(new Point3(-20,65.99,17.5),new Point3(-20+run,56,17.5),section("o1_one"));
            var plan=RoadJunctions.connect(drawing,List.of(upper,lower),true,true,choice(upper,1),choice(lower,1),false);
            var saved=plan.after().stream().map(s->s.edge().form()==null?s:new RoadGraph.Segment(s.start(),s.end(),
                    s.edge().withForm(RoadForm.decode(s.edge().form().encode())))).toList();
            require(saved.stream().anyMatch(s->s.curve().parameterSamples(.025).size()>10*s.ribbon().stations().size()),
                    "stored MAIN regression did not separate cubic samples from surveyed rows");
            // These are new, invalid roads through a column or unselected lane.
            // Contact discovery must reach the exact validator without crashing
            // or silently moving them onto the existing pavement's elevation.
            for(var endpoints:List.of(List.of(new Point3(108,59,-8),new Point3(116,59,8)),
                    List.of(new Point3(-64,59,7),new Point3(-56,59,7)))){
                var blocked=road(endpoints.get(0),endpoints.get(1),section("o1_one"));
                var candidate=RoadJunctions.connect(blocked,saved);
                var retained=candidate.after().stream().filter(s->s.edge().alignment().equals(blocked.edge().alignment())).toList();
                require(retained.size()==1&&retained.get(0).start().position().equals(blocked.start().position())
                        &&retained.get(0).end().position().equals(blocked.end().position()),
                        "stored road contact hid a genuine clearance conflict by moving its endpoints");
            }
            // The mapped carriageway is 35 m wide here, so x/z inside its
            // actual outer lane must not be rejected against nominal 28 m.
            var sameLevel=road(new Point3(-20,56,16),new Point3(-20,56,50),section("o1_one"));
            var contact=RoadJunctions.connect(sameLevel,saved).after().stream()
                    .filter(s->s.edge().alignment().equals(sameLevel.edge().alignment())).findFirst().orElseThrow();
            require(contact.start().position().distance(new Point3(-20,56,0))<1e-7,
                    "stored variable-width surface contact ignored its actual surveyed pavement");
        }
    }
    private static void mappedMotorSockets(){
        var base=section("o6_green_walk");var a=new Point3(0,56,0);var b=new Point3(100,56,0);
        var road=road(a,b,base);var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.CLOVERLEAF,1,"主路 1",
                List.of(new InterchangeLayout.Knot(a,base.width()*.75),new InterchangeLayout.Knot(b,base.width()*.75)));
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withInterchange(piece));var frame=road.ribbon().station(0);
        for(int side:new int[]{-1,1}){
            var lanes=LaneTapers.lanes(base);var lane=side<0?lanes.get(0):lanes.get(lanes.size()-1);
            var socket=new RoadGraph.LaneSocket(road.start().id(),lane.id(),road.edge().startPort(),road.edge().startPort(),side,null,true);
            var motor=frame.at(lane.center()).add(new Point3(0,lane.height(),0));
            var node=new RoadGraph.Node(UUID.randomUUID(),motor,Map.of(),socket);
            require(LaneJunctions.sitsOnLane(node,road),"actual native slow mouth rejected mapped motor height/width");
            var outside=frame.at(side*base.width()/2).add(new Point3(0,.5,0));
            require(!LaneJunctions.sitsOnLane(node.moved(outside),road),"slow mouth accepted the exterior walking strip");
            require(!LaneJunctions.sitsOnLane(node.moved(frame.at(lane.center()-side*lane.width()).add(new Point3(0,lane.height(),0))),road),"slow mouth accepted the next unselected motor lane");
            require(!LaneJunctions.sitsOnLane(node.moved(motor.add(new Point3(0,.2,0))),road),"slow mouth accepted the wrong elevation");
        }
    }
    private static void outerRefuge(){
        var profile=new CrossSection("outer_seat",1,List.of(
            StandardSections.band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3),
            StandardSections.band("cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3),
            StandardSections.band("green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3),
            StandardSections.band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)));
        var path=RoadRibbon.of(RoadCurve.line(new Point3(-30,56,0),new Point3(30,56,0)));var row=path.station(30);
        var decks=RoadEnvelope.decks(path,profile,5);double left=-profile.width()/2;
        for(var band:profile.bands()){
            var at=row.at(left+band.width()/2);var head=at.add(new Point3(0,10,0));
            boolean allowed=Double.isFinite(BridgePiers.seatHeight(head,1.9,decks,row.rightX(),row.rightZ()));
            require(allowed==(band.kind()==CrossSection.Kind.PLANTING),"outer planting/slow traffic footprint misclassified: "+band.kind());
            left+=band.width();
        }
        var narrow=new CrossSection("narrow_outer_seat",1,List.of(StandardSections.band("green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.8),
                StandardSections.band("motor",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)));
        require(!Double.isFinite(BridgePiers.seatHeight(row.at(-2).add(new Point3(0,10,0)),1.9,RoadEnvelope.decks(path,narrow,5),0,1)),"narrow outer planting admitted a full footing");
    }
    private static void offsetCap(){
        var centered=new BridgePiers.Pier(12,new Point3(0,65.64,0),56,0,1,7.8,false,null,-0.0);
        require(Double.doubleToLongBits(centered.capOffset())==Double.doubleToLongBits(0.0),"default-valued cap offset retained a negative zero that NBT omits");
        for(double yaw:new double[]{0,.47})for(double lateral:new double[]{-5.5,5.5}){
            var normal=new Point3(-Math.sin(yaw),0,Math.cos(yaw));var axis=new Point3(0,65.64,0);var shaft=axis.add(normal.mul(lateral));
            var pier=new BridgePiers.Pier(12,shaft,56,normal.x(),normal.z(),7.8,false,null,-lateral);
            var cap=pier.parts().stream().filter(p->Math.abs(p.width()-2.1)<1e-9&&Math.abs(p.height()-.8)<1e-9).findFirst().orElseThrow();
            var center=cap.a().mix(cap.b(),.5);
            require(Math.hypot(center.x()-axis.x(),center.z()-axis.z())<1e-7,"offset shaft moved the full cap off the bridge axis");
            var split=new BridgePiers.Layout(true,List.of(pier)).within(5,20,true).piers().get(0);
            require(split.capOffset()==pier.capOffset()&&split.parts().equals(pier.parts()),"work-section split lost the offset cap geometry");
        }
    }
    private static LaneJunctions.Choice choice(RoadGraph.Segment road,int side){return new LaneJunctions.Choice(road.edge().id(),"",side,1,road.edge().alignment());}
    private static Point3 point(double x,double y,double z,double yaw){return new Point3(x*Math.cos(yaw)-z*Math.sin(yaw),y,x*Math.sin(yaw)+z*Math.cos(yaw));}
    private static CrossSection section(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1),start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    public static void main(String[] args){run();}
    private NativeDrawingPierVerification(){}
}
