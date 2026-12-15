package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Visible lane ownership, one-way furniture and authored ramp nose signs. */
public final class FreeRampVisualVerification {
    private static final UUID OWNER=new UUID(31,3002);
    private static int checks;
    private record Scene(RoadGraph graph,FreeRampDraft draft,UUID host){}
    public static void main(String[] args){run();}
    public static int run(){
        checks=0;oneWayFacilities();arrowPhaseAndDirection();mouthPaintOwnership();
        for(int lanes:new int[]{1,2})for(boolean reverse:new boolean[]{false,true})noseSign(lanes,reverse);
        nativeForkSign();nativeMouthGuides();finishedNoseSurfaces();narrowParallelExitSigns();largeSignsWithoutCompactMarkers();checks+=FreeformDividerVerification.run();
        System.out.println("FreeRampVisualVerification: "+checks+" checks passed");return checks;
    }
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static CrossSection reversed(CrossSection source){
        var bands=source.bands().stream().map(b->new CrossSection.Band(b.id(),b.kind(),switch(b.direction()){
            case FORWARD->CrossSection.Flow.REVERSE;case REVERSE->CrossSection.Flow.FORWARD;case NONE,BOTH->b.direction();
        },b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile())).toList();
        return new CrossSection(source.id()+"_reverse",source.version(),bands,source.dashedCenter(),source.markings(),source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.ELEVATED));
    }
    private static RoadGraph.Segment straight(CrossSection p){return road(new Point3(0,64,0),new Point3(100,64,0),p);}
    private static List<RoadGraph.Segment> roads(RoadGraph graph){return graph.edges().stream().map(e->graph.segment(e.id())).toList();}
    private static void apply(RoadGraph graph,FreeRampPlanner.Plan plan){graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);}
    private static void oneWayFacilities(){
        for(int n=1;n<=4;n++){
            var one=profile("o"+n+"_one");var r=straight(one);var lights=StreetLights.candidates(r,0,0);
            require(one.lighting().side()==StreetLights.Side.RIGHT,"ordinary one-way default is traffic-right: "+n);
            require(!lights.isEmpty()&&lights.stream().allMatch(l->l.foot().z()>0),"one-way lamps occupy only one verge: "+n);
            var reverse=reversed(one);reverse=reverse.withLighting(StreetLights.defaults(reverse));var backward=StreetLights.candidates(straight(reverse),0,0);
            require(!backward.isEmpty()&&backward.stream().allMatch(l->l.foot().z()<0),"reverse one-way defaults to opposite physical verge: "+n);
            var both=StreetLights.candidates(straight(one.withLighting(StreetLights.Config.DEFAULT)),0,0);
            require(both.stream().anyMatch(l->l.foot().z()<0)&&both.stream().anyMatch(l->l.foot().z()>0),"explicit both-side lighting remains editable");
        }
        for(var preset:StandardSections.ALL)if(preset.group().equals("高速")){
            require(preset.section().lighting().side()==StreetLights.Side.OFF,"highways keep their unlit default");
            require(StreetLights.candidates(straight(preset.section()),0,0).isEmpty(),"highway default generates no lamp");
        }
        require(profile("o4_yellow").lighting().side()==StreetLights.Side.BOTH,"two-way lighting unchanged");
    }
    private static double faceArea(Point3 a,Point3 b,Point3 c){return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))/2;}
    private static boolean inside(Gantries.PadFace f,Point3 p){return Math.abs(faceArea(f.a(),f.b(),p)+faceArea(f.b(),f.c(),p)+faceArea(f.c(),f.a(),p)-faceArea(f.a(),f.b(),f.c()))<1e-8;}
    private static double paintArea(List<RoadPaint.Strip> strips){
        double area=0;for(var p:strips){var a=p.a().at(p.left());var b=p.a().at(p.right());var c=p.b().at(p.right());var d=p.b().at(p.left());area+=faceArea(a,b,c)+faceArea(a,c,d);}return area;
    }
    private static double paintArea(JunctionFaces faces){return faces.quads().stream().filter(q->q.layer()==JunctionFaces.Layer.PAINT).mapToDouble(q->faceArea(q.a(),q.b(),q.c())+faceArea(q.a(),q.c(),q.d())).sum();}
    private static List<RoadPaint.Strip> arrows(RoadGraph.Segment r){return RoadPaint.directionArrows(r,r.ribbon(),List.of());}
    private static void arrowPhaseAndDirection(){
        for(int n:new int[]{1,2,3})for(boolean reverse:new boolean[]{false,true}){
            var p=profile("o"+n+"_one");if(reverse)p=reversed(p);var r=straight(p);var symbols=arrows(r);
            require(!symbols.isEmpty(),"one-way travel arrows are generated in every direction and lane count");
            double scale=Math.min(1,(LaneTapers.lanes(p).get(0).width()-.5)/3.8),tip=16+(reverse?-1:1)*2.65*scale;
            var tips=symbols.stream().flatMap(s->java.util.stream.Stream.of(s.a(),s.b())).filter(s->Math.hypot(s.rightX(),s.rightZ())<1e-7&&Math.abs(s.center().x()-tip)<1e-5).toList();
            require(tips.size()==n,"arrow heads point with actual traffic in every lane");
            var first=road(new Point3(0,64,0),new Point3(16,64,0),p);var second=road(new Point3(16,64,0),new Point3(100,64,0),p);
            second=new RoadGraph.Segment(second.start(),second.end(),second.edge().withPaintPhase(16));
            var survivors=arrows(second);require(arrows(first).isEmpty()&&!survivors.isEmpty(),"a construction cut through a glyph suppresses both incomplete halves");
            require(Math.abs(paintArea(survivors)-paintArea(symbols.stream().filter(s->s.a().length()>40).toList()))<1e-7,"unclipped symbols retain their authored phase and complete area");
            var blocked=RoadPaint.directionArrows(r,r.ribbon(),List.of(new RoadPaint.DividerSpan(12,21)));
            require(blocked.stream().noneMatch(s->s.a().length()<24&&s.b().length()>8),"crossing paint window removes complete arrow");
        }
        var two=straight(profile("o4_yellow"));require(arrows(two).isEmpty(),"ordinary two-way roads do not receive one-way travel symbols");
    }
    private static void mouthPaintOwnership(){
        var road=straight(profile("o2_one"));var path=road.ribbon();
        var line=RoadPaint.lines(road.edge().profile()).stream().filter(l->RoadPaint.dividerFlow(road.edge().profile(),l.key())!=CrossSection.Flow.NONE).findFirst().orElseThrow();
        var paint=RoadPaint.strips(path,road.edge().profile(),0).stream().filter(s->Math.abs((s.left()+s.right())/2-line.x())<1e-7).toList();
        var branch=road(new Point3(0,64,1),new Point3(100,64,1),profile("o2_one"));
        var opening=RoadEnvelope.decks(branch.ribbon(),branch.edge().profile(),5);
        require(Math.abs(paintArea(new JunctionFaces(path,road.edge().profile(),paint,Map.of(),opening))-paintArea(paint))<1e-7,
            "host retains same-flow lane divider through an overlapping subordinate mouth");
        var ownership=new HashMap<Integer,List<RoadEnvelope.Deck>>();for(int i=1;i<path.stations().size();i++)ownership.put(i,opening);
        require(paintArea(new JunctionFaces(path,road.edge().profile(),paint,ownership,List.of()))<1e-7,
            "subordinate branch divider still yields to higher-priority host pavement");
        var edgeLine=RoadPaint.lines(road.edge().profile()).stream().filter(l->l.key().startsWith("outer:")&&l.x()>0).findFirst().orElseThrow();
        var outside=RoadPaint.strips(path,road.edge().profile(),0).stream().filter(s->Math.abs((s.left()+s.right())/2-edgeLine.x())<1e-7).toList();
        require(paintArea(new JunctionFaces(path,road.edge().profile(),outside,Map.of(),opening))<1e-7,"shared solid outer edge opens while the internal divider remains");
    }
    private static TerminalSpec free(Point3 p){return new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,p,null);}
    private static TerminalSpec terminal(RoadGraph.Segment host,double meter,TerminalKind kind){
        var lanes=LaneTapers.lanes(host.edge().profile());var lane=lanes.get(lanes.size()-1);
        return new TerminalSpec(kind,host.edge().id(),host.edge().alignment(),meter,lane.id(),1,TaperMode.AUXILIARY,32,14,host.ribbon().station(meter).at(lane.center()),null);
    }
    private static Scene scene(int lanes,boolean reverse,boolean fork){
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile(fork?"r2":"o6_green"));
        var socket=terminal(host,100,fork?TerminalKind.RAMP_FORK:TerminalKind.LANE_TAPER);var open=free(new Point3(400,64,140));
        var draft=new FreeRampDraft(UUID.randomUUID(),reverse?open:socket,reverse?socket:open,
            List.of(new RampWaypoint(new Point3(240,64,100),ElevationMode.LOCKED_Y,1)),profile("r"+lanes),RoadGraph.Structure.ELEVATED,5,false,reverse);
        var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);return new Scene(graph,plan.draft(),host.edge().alignment());
    }
    private static Gantries.Gantry ownedSign(Scene scene){
        var signs=roads(scene.graph()).stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.id().equals(InterchangeSigns.freeRampSignId(scene.draft().alignmentId()))).toList();
        require(signs.size()==1,"exactly one generated sign belongs to the free-ramp departure nose");return signs.get(0);
    }
    private static void noseSign(int lanes,boolean reverse){
        var scene=scene(lanes,reverse,false);var sign=ownedSign(scene);var list=roads(scene.graph());
        require(sign.kind()==Gantries.Kind.FORK&&sign.post()!=null&&!sign.post().pavement().isEmpty(),"free ramp uses the original fork sign with a paved foot");
        var owner=list.stream().filter(r->r.edge().gantries().contains(sign)).findFirst().orElseThrow();
        require(owner.edge().alignment().equals(scene.host()),"free ramp nose sign belongs to its actual incoming mainline");
        require(!sign.reverse()&&sign.post().rightZ()>.99,"A-to-B and B-to-A draft orders face the same physical approach correctly");
        require(sign.routes().size()==1&&sign.routes().get(0).side()==1,"exit panel follows the real departure side");
        require(InterchangeSigns.decorateFreeRamps(list,scene.draft().alignmentId()).equals(list),"decorating a free ramp twice does not duplicate or move its sign");
        var support=SignPavement.parts(sign);require(!support.isEmpty(),"nose post has a solid asphalt foundation");
        for(var foot:Gantries.supportFeet(sign,owner.ribbon(),owner.edge().profile())){
            var local=foot.sub(sign.anchor());require(sign.post().pavement().stream().anyMatch(p->inside(p,local)),"nose pole is supported by its paved triangle fan");
        }
        var decks=finishedPavement(list);
        boolean collision=Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false).stream().flatMap(p->p.collision().stream()).anyMatch(p->decks.stream().anyMatch(d->RoadEnvelope.check(p,d)!=null));
        require(!collision,"automatic nose sign does not intersect final fitted adjacent road decks");
        var key=SignText.fields(sign,owner.edge().profile()).stream().filter(f->f.key().endsWith("/MAIN")).findFirst().orElseThrow().key();
        var edited=SignText.update(sign,SignText.validate(SignText.fields(sign,owner.edge().profile()),Map.of(key,"用户填写目的地")));
        var changed=new RoadGraph.Segment(owner.start(),owner.end(),owner.edge().withGantries(owner.edge().gantries().stream().map(g->g.id().equals(sign.id())?edited:g).toList()));
        scene.graph().replace(scene.graph().revision(),List.of(owner),List.of(changed),OWNER,true);
        var replan=FreeRampPlanner.plan(scene.graph(),OWNER,scene.draft().withWaypoints(List.of(new RampWaypoint(new Point3(245,64,105),ElevationMode.LOCKED_Y,1))));apply(scene.graph(),replan);
        var reedited=ownedSign(scene);
        require(SignText.fields(reedited,owner.edge().profile()).stream().anyMatch(f->f.key().equals(key)&&f.value().equals("用户填写目的地")),"dragging an authored ramp preserves filled sign text");
        var selected=roads(scene.graph()).stream().filter(r->r.edge().alignment().equals(scene.draft().alignmentId())).toList();var removal=FreeRampPlanner.remove(scene.graph(),selected);
        scene.graph().replace(scene.graph().revision(),removal.before(),removal.after(),OWNER,true);
        require(roads(scene.graph()).stream().flatMap(r->r.edge().gantries().stream()).noneMatch(g->g.id().equals(sign.id())),"deleting the alignment removes its owned nose sign");
        scene.graph().replace(scene.graph().revision(),removal.after(),removal.before(),OWNER,true);
        require(ownedSign(scene).equals(reedited),"undo restores the same sign and player text");
    }
    private static Scene incomingScene(boolean reverse){
        var host=road(new Point3(0,64,0),new Point3(500,64,0),profile("o6_green"));
        var socket=terminal(host,400,TerminalKind.LANE_TAPER);var open=free(new Point3(100,64,140));
        var draft=new FreeRampDraft(UUID.randomUUID(),reverse?socket:open,reverse?open:socket,
            List.of(new RampWaypoint(new Point3(260,64,100),ElevationMode.LOCKED_Y,1)),profile("r2"),RoadGraph.Structure.ELEVATED,5,false,reverse);
        var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);return new Scene(graph,plan.draft(),host.edge().alignment());
    }
    private static void nativeMouthGuides(){
        for(var mode:TaperMode.values())for(boolean reverse:new boolean[]{false,true})for(boolean departure:new boolean[]{false,true}){
            var original=departure?scene(2,reverse,false):incomingScene(reverse);var draft=original.draft();
            boolean starts=departure!=reverse;
            var terminal=starts?draft.startTerminal():draft.endTerminal();
            terminal=terminal.withTaperMode(mode);
            draft=starts?draft.withStartTerminal(terminal):draft.withEndTerminal(terminal);
            var plan=FreeRampPlanner.plan(original.graph(),OWNER,draft);if(!plan.before().isEmpty()||!plan.after().isEmpty())apply(original.graph(),plan);
            var all=roads(original.graph());var gore=new RampGore.Layout(all);
            var mouth=gore.geometry().mouths().stream().filter(m->m.ramp().pieces().get(0).edge().alignment().equals(original.draft().alignmentId())&&m.start()==starts).findFirst().orElseThrow();
            var ink=all.stream().flatMap(r->gore.parts(r.edge().id()).stream()).filter(p->p.surface()==RoadFixtures.Surface.ROAD_MARKING)
                .flatMap(p->{var top=p.top();return java.util.stream.Stream.of(new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,0),new RoadEnvelope.Deck(top.get(0),top.get(2),top.get(3),0,0));}).toList();
            require(mouth.nose()>6,"native fork has a real shared mouth to mark");
            int painted=0,gaps=0;
            for(double d=.25;d<Math.min(6,mouth.nose()-2);d+=.5){
                var at=mouth.hostAt(d);var host=mouth.host().owner(at.length());var row=host.ribbon().station(mouth.host().localMeter(at.length()));
                var point=row.at(RampMouths.motorEdge(host.edge().profile(),mouth.side()));boolean present=ink.stream().anyMatch(f->{double hit=f.ray(point.add(new Point3(0,.2,0)),new Point3(0,-1,0));return hit>=0&&hit<.4;});
                boolean on=d%3<1.5;
                require(present==on,"free-ramp mouth has one readable dashed guide: "+mode+" reverse="+reverse+" departure="+departure+" d="+d+" present="+present);
                if(on)painted++;else gaps++;
            }
            require(painted>0&&gaps>0,"native shared mouth exercises both guide dashes and gaps");
        }
    }
    private static void nativeForkSign(){
        var scene=scene(1,false,true);var sign=ownedSign(scene);
        require(sign.routes().size()==2,"ramp-to-ramp fork preserves both outgoing destination panels");
        require(sign.routes().stream().map(GuideSigns.Branch::side).collect(java.util.stream.Collectors.toSet()).equals(Set.of(-1,1)),"ramp fork panels distinguish the two physical branches");
    }
    private static List<RoadEnvelope.Deck> finishedPavement(List<RoadGraph.Segment> roads){
        var nodes=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:roads)for(var n:List.of(road.start(),road.end()))nodes.computeIfAbsent(n.id(),k->new ArrayList<>()).add(road);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> near=n->nodes.getOrDefault(n,List.of());
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads){
            var path=RampMouthSurface.apply(road.ribbon(),road,near,RoadGraph.Segment::ribbon);
            result.addAll(RampMouthSurface.conform(RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance()),path,road,
                near,RoadGraph.Segment::ribbon,r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),r.edge().clearance())));
        }
        return result;
    }
    /** Real gate regression: the final quarter-metre mouth samples slightly
     * change the XZ curb edge, even when the authored grade is nearly level. */
    private static void finishedNoseSurfaces(){
        for(int count:new int[]{1,2})for(boolean reverse:new boolean[]{false,true}){
            var host=road(new Point3(-100,66.4,0),new Point3(300,66.4,0),profile("o6_green"));
            var socket=terminal(host,200,TerminalKind.LANE_TAPER);var open=free(new Point3(250,56,120));
            var bands=new ArrayList<CrossSection.Band>();
            bands.add(new CrossSection.Band("left",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
            for(int i=0;i<count;i++)bands.add(new CrossSection.Band("f"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
            bands.add(new CrossSection.Band("right",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5,0,"splineroads:road/asphalt"));
            var ramp=new CrossSection("nose_surface_"+count,1,bands,false,Map.of(),CrossSection.RoadClass.RAMP);
            var draft=new FreeRampDraft(UUID.randomUUID(),reverse?open:socket,reverse?socket:open,List.of(),ramp,RoadGraph.Structure.AUTO,5,true,reverse);
            var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);
            var scene=new Scene(graph,plan.draft(),host.edge().alignment());var sign=ownedSign(scene);var roads=roads(graph);
            var owner=roads.stream().filter(r->r.edge().gantries().contains(sign)).findFirst().orElseThrow();
            var contacts=Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false).stream().flatMap(p->p.collision().stream()).toList();
            var pavement=finishedPavement(roads);
            require(contacts.stream().noneMatch(a->pavement.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null)),
                "nose slab and frame clear the final resampled mouth: lanes="+count+" reverse="+reverse);
            require(SignPavement.parts(sign).stream().allMatch(p->p.solid()&&p.visible()),"nose correction keeps its physical paved support");
        }
        // The native client smoke uses a one-way highway at one elevation.
        // Empty editable legends still leave the native plate and direction symbol visible.
        var host=road(new Point3(-100,64,80),new Point3(140,64,80),profile("h3_one"));
        var draft=new FreeRampDraft(UUID.randomUUID(),terminal(host,65,TerminalKind.LANE_TAPER),free(new Point3(85,64,145)),
            List.of(new RampWaypoint(new Point3(38,64,116),ElevationMode.AUTO,1)),profile("r1"),RoadGraph.Structure.AUTO,6.25,true,false);
        var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);
        var scene=new Scene(graph,plan.draft(),host.edge().alignment());var sign=ownedSign(scene);
        var owner=roads(graph).stream().filter(r->r.edge().gantries().contains(sign)).findFirst().orElseThrow();
        require(!Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false).isEmpty(),"native highway nose renders its frame with initially empty editable text");
        var pavement=finishedPavement(roads(graph));
        require(sign.clearance()>=draft.clearance()&&Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false).stream()
            .flatMap(p->p.collision().stream()).noneMatch(a->pavement.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null)),
            "overhanging nose panel also honors a greater outgoing ramp clearance");
    }
    /** An ordinary 2+2 elevated exit matching the screenshot stays almost parallel. A full
     * mast fits the narrow separator, but one fixed offset used to miss it. */
    private static void narrowParallelExitSigns(){
        for(double lateral:new double[]{11.95,12,12.1,12.3})for(boolean reverse:new boolean[]{false,true}){
            var host=road(new Point3(0,64,0),new Point3(600,64,0),profile("o4_rail"));
            var socket=terminal(host,100,TerminalKind.LANE_TAPER);var open=free(new Point3(500,64,lateral));
            var draft=new FreeRampDraft(UUID.randomUUID(),reverse?open:socket,reverse?socket:open,
                    List.of(new RampWaypoint(new Point3(260,64,lateral),ElevationMode.LOCKED_Y,1)),
                    profile("r1"),RoadGraph.Structure.ELEVATED,5,false,reverse);
            var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);
            var scene=new Scene(graph,plan.draft(),host.edge().alignment());var sign=ownedSign(scene);var all=roads(graph);
            var owner=all.stream().filter(r->r.edge().gantries().contains(sign)).findFirst().orElseThrow();
            require(sign.kind()==Gantries.Kind.FORK&&sign.routes().size()==1,"narrow ordinary departure uses its existing large single-destination FORK");
            require(owner.edge().alignment().equals(host.edge().alignment()),"narrow exit sign is owned by its real approach mainline");
            var frame=Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false);
            require(frame.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36&&p.height()>3),
                    "narrow exit must retain the full-size green board, not substitute a small plate");
            for(int x:new int[]{-1,1})for(int z:new int[]{-1,1}){
                double rx=sign.post().rightX(),rz=sign.post().rightZ();
                var corner=new Point3((rx*x+rz*z)*.20,0,(rz*x-rx*z)*.20);
                require(sign.post().pavement().stream().anyMatch(f->inside(f,corner)),"all four actual 0.40m mast-base corners have surveyed support");
            }
            var pavement=finishedPavement(all);
            require(frame.stream().flatMap(p->p.collision().stream()).noneMatch(a->pavement.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null)),
                    "narrow-gap fallback retains final mouth pavement and vertical-clearance checks");
            require(InterchangeSigns.decorateFreeRamps(all,draft.alignmentId()).equals(all),"narrow-gap sign placement is stable on repeat planning");
            var gore=new RampGore.Layout(all);
            require(all.stream().flatMap(r->gore.parts(r.edge().id()).stream()).noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD),
                    "the separator must not add a second compact sign");
        }
        var host=road(new Point3(0,64,0),new Point3(600,64,0),profile("o4_rail"));
        var draft=new FreeRampDraft(UUID.randomUUID(),terminal(host,100,TerminalKind.LANE_TAPER),free(new Point3(500,64,11.9)),
                List.of(new RampWaypoint(new Point3(260,64,11.9),ElevationMode.LOCKED_Y,1)),profile("r1"),RoadGraph.Structure.ELEVATED,5,false,false);
        var graph=RoadGraph.restore(1,List.of(host));var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);
        require(roads(graph).stream().flatMap(r->r.edge().gantries().stream()).noneMatch(g->g.id().equals(InterchangeSigns.freeRampSignId(draft.alignmentId()))),
                "a genuinely narrower-than-footing gap must still reject the large mast instead of clipping it into traffic");
    }
    private static void largeSignsWithoutCompactMarkers(){
        for(boolean reverse:new boolean[]{false,true}){
            var scene=scene(1,reverse,false);var roads=roads(scene.graph());var layout=new RampGore.Layout(roads);
            var parts=roads.stream().flatMap(r->layout.parts(r.edge().id()).stream()).toList();
            require(parts.stream().noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e),
                    "a departure must not receive the mistakenly introduced compact blue nose marker");
            var sign=ownedSign(scene);var owner=roads.stream().filter(r->r.edge().gantries().contains(sign)).findFirst().orElseThrow();
            require(sign.kind()==Gantries.Kind.FORK,"the existing large FORK is the departure sign");
            require(Gantries.frameParts(sign,owner.ribbon(),owner.edge().profile(),false).stream()
                    .anyMatch(p->p.visible()&&p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff1c8a36),
                    "removing the compact marker must retain the existing large green exit board");
        }
    }
    private FreeRampVisualVerification(){}
}
