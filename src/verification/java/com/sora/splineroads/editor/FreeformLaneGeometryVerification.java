package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Lane-end geometry and real surveyed bridge/tunnel access regressions. */
public final class FreeformLaneGeometryVerification {
    private static final UUID OWNER=UUID.randomUUID();
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection section(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure structure){
        var first=new RoadGraph.Node(UUID.randomUUID(),a);var last=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(first,last,new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),last.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static List<RoadGraph.Segment> apply(RoadGraph graph,FreeRampPlanner.Plan plan){
        graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);
        return graph.edges().stream().filter(e->e.alignment().equals(plan.draft().alignmentId())).map(e->graph.segment(e.id())).sorted(Comparator.comparingDouble(s->s.edge().paintPhase())).toList();
    }
    private static void laneContinuations(){
        for(boolean mirror:List.of(false,true))for(boolean atStart:List.of(false,true))for(boolean departure:List.of(false,true))for(boolean reverse:List.of(false,true))for(int count:List.of(1,2)){
            var profile=mirror?StandardSections.mirror(section("o6_green")):section("o6_green");
            var host=road(new Point3(0,64,0),new Point3(120,64,0),profile,RoadGraph.Structure.ELEVATED);
            var graph=RoadGraph.restore(1,List.of(host));var node=atStart?host.start():host.end();var row=host.ribbon().station(atStart?0:host.ribbon().length());
            var flow=atStart!=departure?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var choices=LaneTapers.lanes(profile).stream().filter(l->l.flow()==flow).toList();
            for(var lane:choices){
                var picked=row.at(lane.center());
                var terminal=new TerminalSpec(TerminalKind.FREE_NODE,host.edge().id(),host.edge().alignment(),atStart?0:120,lane.id(),0,TaperMode.AUXILIARY,32,14,picked,node.id());
                boolean first=departure!=reverse;
                var free=TerminalSpec.free(new Point3(atStart?-120:240,64,picked.z()+(mirror?-20:20)));
                var draft=new FreeRampDraft(UUID.randomUUID(),first?terminal:free,first?free:terminal,List.of(),section("r"+count),RoadGraph.Structure.ELEVATED,5,false,reverse);
                var resolved=FreeRampGeometry.resolve(terminal,graph,reverse,draft.profile(),departure);
                check(resolved.lane().id().equals(lane.id()),"node continuation silently lost the selected lane");
                check(Math.abs(resolved.position().z())>1,"two-way node continuation still lands on the central divider");
                if(count==1)check(resolved.position().distance(picked)<1e-7,"single-lane continuation misses the selected lane center");
                var plan=FreeRampPlanner.plan(graph,OWNER,draft);var route=apply(graph,plan);var branch=first?route.get(0):route.get(route.size()-1);var endpoint=first?branch.start():branch.end();
                check(LaneJunctions.attached(endpoint,host)&&LaneJunctions.sitsOnLane(endpoint,host),"lane continuation has no real host-node/port connection");
                check(endpoint.position().distance(resolved.position())<1e-7,"planner changed the lane-aligned solver endpoint");
                check(!FreeRampGeometry.isOpenNode(node.id(),graph,null)&&FreeRampGeometry.isOpenNode(node.id(),graph,draft.alignmentId()),"used lane continuation port remains available to another draft");
                var shifted=free.withPosition(free.freePosition().add(new Point3(0,0,1)));
                var reedit=FreeRampPlanner.plan(graph,OWNER,first?plan.draft().withEndTerminal(shifted):plan.draft().withStartTerminal(shifted));apply(graph,reedit);
                check(graph.edges().stream().filter(e->e.alignment().equals(draft.alignmentId())).count()==route.size(),"re-edit duplicates continuation work pieces");
                graph.replace(graph.revision(),reedit.after(),reedit.before(),OWNER,true);
                graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);
                check(graph.edges().size()==1&&graph.segment(host.edge().id()).equals(host),"undo did not restore the original open port");
            }
        }
    }
    private static void portalWidening(){
        for(boolean below:List.of(false,true))for(boolean mirror:List.of(false,true)){
            var profile=mirror?StandardSections.mirror(section("o6_green")):section("o6_green");
            var host=road(new Point3(-130,50,0),new Point3(300,50,0),profile,RoadGraph.Structure.GROUND);
            var target=road(new Point3(140,below?38:62,0),new Point3(220,below?38:62,0),section("o2_yellow"),below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
            var landing=DrawnAccess.landing(host,130,target.edge().profile(),false);
            var first=new RoadGraph.Node(UUID.randomUUID(),landing);var curve=RoadCurve.line(first.position(),target.start().position());
            var drawn=new RoadGraph.Segment(first,target.start(),new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),target.start().id(),curve.out(),curve.in(),target.edge().profile(),5,RoadGraph.Structure.AUTO));
            var roads=new ArrayList<>(DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(drawn),OWNER));roads.add(target);
            var graph=RoadGraph.restore(1,roads);
            var selected=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)
                    .filter(s->s.ribbon().length()>12).min(Comparator.comparingDouble(s->Math.abs(s.edge().paintPhase()-120))).orElseThrow();
            double meter=selected.ribbon().length()*.5;var at=selected.ribbon().station(meter);
            var lane=LaneTapers.activeLanes(selected.edge().profile(),at).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD)
                    .max(Comparator.comparingDouble(l->(mirror?-1:1)*l.center())).orElseThrow();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,selected.edge().id(),selected.edge().alignment(),selected.edge().paintPhase()+meter,lane.id(),mirror?-1:1,TaperMode.AUXILIARY,96,14,at.at(lane.center()),null);
            var draft=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(at.center().add(new Point3(160,0,mirror?-85:85))),List.of(),section("r2"),RoadGraph.Structure.AUTO,5,false,false);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);
            int shaped=0;
            for(var after:plan.after())if(after.edge().alignment().equals(host.edge().alignment())&&after.edge().form()!=null){
                var base=FreeRampHostShape.baseProfile(after.edge().profile());
                var saved=after.edge().form();var before=saved.ribbon(after.start().position(),base.width());var path=after.ribbon();
                var oldLanes=LaneTapers.lanes(base);var nowLanes=LaneTapers.lanes(after.edge().profile());
                for(double fraction:List.of(0d,.2,.5,.8,1d)){
                    var original=before.station(before.length()*fraction);var actual=path.station(path.length()*fraction);
                    for(var old:oldLanes){var now=nowLanes.stream().filter(l->l.id().equals(old.id())).findFirst().orElseThrow();
                        check(original.at(old.center()).distance(actual.at(now.center()))<1e-6,"portal widening displaced an existing lane or median");}
                }
                check(after.edge().surfaceForm()!=saved,"surveyed portal geometry ignored the generated bands/tapers");
                var originalDecks=saved.decks(after.start().position(),5);var currentDecks=after.edge().surfaceForm().decks(after.start().position(),5);
                for(var face:originalDecks){var p=face.a().add(face.b()).add(face.c()).mul(1./3);
                    // Interior old driving surface must remain drivable; outside
                    // edge bands intentionally move to make room for the new lane.
                    var row=before.station(Gantries.project(before,p));var closest=oldLanes.stream().min(Comparator.comparingDouble(l->row.at(l.center()).distance(p))).orElseThrow();
                    if(row.at(closest.center()).distance(p)<closest.width()*.4)
                        check(currentDecks.stream().anyMatch(d->Double.isFinite(d.ray(p.add(new Point3(0,1,0)),new Point3(0,-1,0)))),"existing portal through lane lost collision pavement");
                }
                for(double fraction:List.of(.1,.25,.5,.75,.9))for(var old:oldLanes){
                    var row=before.station(before.length()*fraction);var p=row.at(old.center());
                    boolean open=originalDecks.stream().noneMatch(d->Double.isFinite(d.ray(p.add(new Point3(0,1,0)),new Point3(0,-1,0))));
                    if(open)check(currentDecks.stream().noneMatch(d->Double.isFinite(d.ray(p.add(new Point3(0,1,0)),new Point3(0,-1,0)))),"widening filled the existing bridge/tunnel entrance slot");
                }
                var parts=RoadJunctions.splitAtMeters(after,path.length()*.43);
                for(var part:parts){var local=part.ribbon();double phase=part.edge().paintPhase()-after.edge().paintPhase();
                    for(var now:nowLanes)for(double fraction:List.of(0d,.5,1d)){
                        double station=local.length()*fraction;
                        check(local.station(station).at(now.center()).distance(path.station(phase+station).at(now.center()))<.04,"splitting a widened portal applied its lane shift twice");
                    }
                }
                shaped++;
            }
            check(shaped>0,"portal fixture never exercised a saved access surface");
            graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);
            for(var original:roads)check(graph.segment(original.edge().id()).equals(original),"undo changed an authored bridge/tunnel entrance");
        }
    }
    private static void reversedAuxiliaryGeometry(){
        for(boolean saved:List.of(false,true))for(boolean reverse:List.of(false,true))for(boolean departure:List.of(false,true))for(int count:List.of(1,2)){
            var profile=reverse?TrafficDirections.reverse(section("r2")):section("r2");
            var host=road(new Point3(0,64,0),new Point3(320,64,0),profile,RoadGraph.Structure.GROUND);
            if(saved){
                var path=host.ribbon();var origin=host.start().position();
                var rows=path.stations().stream().map(r->new RoadForm.Row(r.center().sub(origin),r.rightX(),r.rightZ(),profile.width())).toList();
                var a=path.station(0);var b=path.station(path.length());double half=profile.width()/2;
                var p=a.at(-half).sub(origin);var q=b.at(-half).sub(origin);var r=b.at(half).sub(origin);var s=a.at(half).sub(origin);
                var faces=List.of(new RoadForm.Face(p,q,r,0x606466,RoadForm.Layer.DECK),new RoadForm.Face(p,r,s,0x606466,RoadForm.Layer.DECK));
                host=new RoadGraph.Segment(host.start(),host.end(),host.edge().withForm(new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_HOST,rows,faces)));
            }
            var graph=RoadGraph.restore(1,List.of(host));var row=host.ribbon().station(160);int side=reverse?-1:1;
            var lane=LaneTapers.lanes(profile).stream().max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),160,lane.id(),side,TaperMode.AUXILIARY,64,14,row.at(lane.center()),null);
            var free=TerminalSpec.free(row.center().add(new Point3((departure?1:-1)*side*130,0,side*60)));
            var draft=new FreeRampDraft(UUID.randomUUID(),departure?terminal:free,departure?free:terminal,List.of(),section("r"+count),RoadGraph.Structure.GROUND,5,false,false);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);int widened=0;
            for(var before:plan.after())if(before.edge().alignment().equals(host.edge().alignment())&&before.edge().profile().bands().stream().anyMatch(v->v.id().startsWith(RampSections.ADDED_PREFIX))){
                var after=TrafficDirections.reverse(before);var first=before.ribbon();var second=after.ribbon();
                for(var at:first.stations())for(var slot:LaneTapers.lanes(before.edge().profile()))for(double offset:List.of(-slot.width()/2,0d,slot.width()/2))
                    check(at.at(slot.center()+offset).distance(second.station(at.length()).at(slot.center()+offset))<1e-7,"reversing a widened one-way road moved an existing or added lane");
                if(saved){
                    var original=before.edge().surfaceForm().faces().stream().filter(f->f.layer()!=RoadForm.Layer.PAINT).toList();
                    var reversed=after.edge().surfaceForm().faces().stream().filter(f->f.layer()!=RoadForm.Layer.PAINT).toList();
                    check(original.equals(reversed),"traffic reversal moved a saved widened access surface");
                }
                widened++;
            }
            check(widened>0,"direction regression never exercised generated auxiliary lanes");
        }
    }
    private static CrossSection divided(String style){
        if(!style.equals("paved"))return section("o4_"+style);
        var source=section("o4_green");var bands=new ArrayList<>(source.bands());
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.PLANTING)
            bands.set(i,new CrossSection.Band("central_median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1.6,.16,"minecraft:smooth_stone"));
        return new CrossSection("paved_median",1,bands);
    }
    private static void portalDirectionSeparation(){
        for(String style:List.of("yellow","rail","green","paved"))for(boolean below:List.of(false,true))for(boolean mirror:List.of(false,true))for(boolean forward:List.of(false,true)){
            var profile=mirror?StandardSections.mirror(divided(style)):divided(style);
            var host=road(new Point3(-130,50,0),new Point3(300,50,0),profile,RoadGraph.Structure.GROUND);
            var target=road(new Point3(140,below?38:62,0),new Point3(220,below?38:62,0),section("o2_yellow"),below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
            var first=new RoadGraph.Node(UUID.randomUUID(),DrawnAccess.landing(host,130,target.edge().profile(),false));var curve=RoadCurve.line(first.position(),target.start().position());
            var drawn=new RoadGraph.Segment(first,target.start(),new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),target.start().id(),curve.out(),curve.in(),target.edge().profile(),5,RoadGraph.Structure.AUTO));
            var roads=new ArrayList<>(DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(drawn),OWNER));roads.add(target);
            var graph=RoadGraph.restore(1,roads);
            var selected=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)
                    .max(Comparator.comparingDouble(s->(forward?1:-1)*s.edge().paintPhase())).orElseThrow();
            double meter=selected.ribbon().length()*(forward?.3:.7);var at=selected.ribbon().station(meter);int side=(forward?1:-1)*(mirror?-1:1);
            var flow=forward?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var lane=LaneTapers.activeLanes(selected.edge().profile(),at).stream().filter(l->l.flow()==flow).max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,selected.edge().id(),selected.edge().alignment(),selected.edge().paintPhase()+meter,lane.id(),side,TaperMode.LANE_DROP,32,14,at.at(lane.center()),null);
            var draft=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(at.center().add(new Point3(forward?160:-160,0,side*85))),List.of(),section("r2"),RoadGraph.Structure.GROUND,5,false,false);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);apply(graph,plan);int cleared=0;long sourcePaint=0,sourceWalls=0;
            for(var after:plan.after())if(after.edge().alignment().equals(host.edge().alignment())&&after.edge().form()!=null){
                var path=after.ribbon();
                if(path.stations().stream().anyMatch(r->LaneTapers.oneWayFlow(after.edge().profile(),r)==CrossSection.Flow.NONE))continue;
                var raw=after.edge().form();var visible=after.edge().surfaceForm();
                sourcePaint+=raw.faces().stream().filter(RoadPaint::centralDivider).count();
                sourceWalls+=raw.faces().stream().filter(RoadForm::centralDividerWall).count();
                check(visible.faces().stream().noneMatch(RoadPaint::centralDivider),"saved bridge/tunnel surface retained a center line after its opposing direction left");
                check(visible.faces().stream().noneMatch(RoadForm::centralDividerWall),"saved bridge/tunnel surface retained a zero-width raised median wall");
                check(raw.equals(RoadForm.decode(raw.encode())),"central-face provenance did not survive stored access geometry");
                cleared++;
            }
            check(cleared>0,"native access fixture did not leave a saved one-way host piece");
            if(style.equals("yellow"))check(sourcePaint>0,"native fixture did not exercise actual saved central paint");
            if(style.equals("paved"))check(sourceWalls>0,"native fixture did not exercise actual saved raised-median walls");
            long rails=roads.stream().filter(s->s.edge().form()!=null).flatMap(s->s.edge().form().faces().stream()).filter(f->f.layer()==RoadForm.Layer.METAL).count();
            long afterRails=graph.edges().stream().filter(e->e.form()!=null).flatMap(e->e.surfaceForm().faces().stream()).filter(f->f.layer()==RoadForm.Layer.METAL).count();
            check(rails>0&&afterRails==rails,"removing the obsolete center divider also removed native portal safety rails");
        }
    }
    public static int run(){checks=0;laneContinuations();portalWidening();reversedAuxiliaryGeometry();portalDirectionSeparation();return checks;}
    public static void main(String[] args){System.out.println("FreeformLaneGeometryVerification: "+run()+" checks passed");}
    private FreeformLaneGeometryVerification(){}
}
