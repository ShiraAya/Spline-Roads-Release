package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Regressions for a divider's local ownership, including zero-width lanes at work seams. */
public final class FreeformDividerVerification {
    private static final UUID OWNER=new UUID(39,4040);
    private static int checks;
    public static void main(String[] args){run();}
    public static int run(){
        checks=0;centralPaintSources();closedDirection();opposingArrival();
        System.out.println("FreeformDividerVerification: "+checks+" checks passed");return checks;
    }
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Segment road(CrossSection profile,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(160,64,0));var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),profile,5,structure));
    }
    private static CrossSection divided(int lanes,TerminalDivider divider){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        for(int i=0;i<lanes;i++)bands.add(StandardSections.band("reverse_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));
        if(divider.width>0)bands.add(divider.band("central_divider"));
        for(int i=0;i<lanes;i++)bands.add(StandardSections.band("forward_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        return new CrossSection("divider_regression",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY,
                CrossSection.MedianConversion.BOTH,StreetLights.Config.DEFAULT);
    }
    private static void centralPaintSources(){
        var original=divided(2,TerminalDivider.DOUBLE_YELLOW);
        var lines=RoadPaint.lines(original);
        var central=lines.stream().filter(l->l.standard().pattern().yellow).findFirst().orElseThrow();
        var sameFlow=lines.stream().filter(l->RoadPaint.dividerFlow(original,l.key())!=CrossSection.Flow.NONE).findFirst().orElseThrow();
        // Both overrides deliberately disagree with their default colors:
        // portal cleanup must follow the opposing-lane source, never yellow ink.
        var profile=original.withMarkings(Map.of(central.key(),new RoadPaint.Style(RoadPaint.Pattern.WHITE,.12),
                sameFlow.key(),new RoadPaint.Style(RoadPaint.Pattern.YELLOW,.12)));
        var road=road(profile,RoadGraph.Structure.GROUND);var path=road.ribbon();var clipped=path.trim(3.25,152.5);
        var strips=RoadPaint.strips(road,path,clipped,List.of(new RoadPaint.DividerSpan(25,30)));
        var tagged=strips.stream().filter(RoadPaint.Strip::centralDivider).toList();
        check(!tagged.isEmpty()&&tagged.stream().allMatch(s->s.color()==RoadPaint.WHITE_COLOR),"white opposing divider lost its source after trimming and crossing clipping");
        check(strips.stream().anyMatch(s->s.color()==0xffcc40&&!s.centralDivider()),"yellow same-flow divider was incorrectly classified as a central separator");
        var quads=new JunctionFaces(clipped,profile,strips,Map.of(),List.of(),List.of()).quads();
        var origin=road.start().position();var faces=new ArrayList<RoadForm.Face>();
        for(var q:quads)if(q.layer()==JunctionFaces.Layer.PAINT){
            faces.add(new RoadForm.Face(q.a().sub(origin),q.b().sub(origin),q.c().sub(origin),q.color(),RoadForm.Layer.PAINT,0,q.material()));
            faces.add(new RoadForm.Face(q.a().sub(origin),q.c().sub(origin),q.d().sub(origin),q.color(),RoadForm.Layer.PAINT,0,q.material()));
        }
        var rows=clipped.stations().stream().map(r->new RoadForm.Row(r.center().sub(origin),r.rightX(),r.rightZ(),profile.width())).toList();
        var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_HOST,rows,faces);var restored=RoadForm.decode(form.encode());
        check(restored.equals(form),"central paint provenance failed saved-form serialization");
        check(restored.faces().stream().anyMatch(RoadPaint::centralDivider),"baking or saving erased an opposing divider source");
        check(restored.faces().stream().filter(RoadPaint::centralDivider).allMatch(f->f.color()==RoadPaint.WHITE_COLOR&&f.solidDepth()==0&&RoadPaint.savedPaint(f)),"central paint marker changed color, texture classification or collision depth");
    }
    private static void closedDirection(){
        for(var divider:TerminalDivider.values())for(int count:new int[]{1,2})for(boolean backwards:new boolean[]{false,true})
            for(var structure:List.of(RoadGraph.Structure.GROUND,RoadGraph.Structure.ELEVATED)){
                var profile=divided(count,divider);var original=road(profile,structure);
                var closing=backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
                var remaining=backwards?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
                var lanes=LaneTapers.lanes(profile);var spans=new ArrayList<LaneTapers.Span>();
                for(var lane:lanes)if(lane.flow()==closing){
                    int side=backwards?-1:1;
                    var receiver=lanes.stream().filter(l->l.flow()==closing&&(l.center()-lane.center())*side<0)
                            .min(Comparator.comparingDouble(l->Math.abs(l.center()-lane.center()))).map(LaneTapers.Lane::id).orElse(LaneTapers.CLOSED_EDGE);
                    spans.add(new LaneTapers.Span(UUID.randomUUID(),lane.id(),receiver,backwards?100:40,backwards?60:80,0,1));
                }
                var modified=new RoadGraph.Segment(original.start(),original.end(),original.edge().withTapers(spans));
                var full=modified.ribbon();double from=backwards?4:116,to=backwards?36:148;
                var closed=full.trim(from,to);var at=closed.station((from+to)/2);
                check(LaneTapers.oneWayFlow(profile,at)==remaining,"closed carriageway is effectively one-way");
                for(var lane:lanes)if(lane.flow()==remaining){
                    check(at.at(lane.center()).distance(original.ribbon().station((from+to)/2).at(lane.center()))<1e-7,
                            "shrinking the center separator must preserve the remaining lane center");
                    check(Math.abs(LaneTapers.physicalWidth(lane,at)-lane.width())<1e-7,"remaining lane retains full width");
                }
                for(var ink:RoadPaint.strips(modified,full,closed))
                    check(ink.color()==RoadPaint.WHITE_COLOR,"the one-way remnant cannot contain yellow opposing-traffic centerlines");
                for(var ink:RoadPaint.strips(closed,profile,modified.edge().paintPhase()))
                    check(ink.color()==RoadPaint.WHITE_COLOR,"standalone preview paint also drops the old double yellow");
                if(divider.width>0){
                    check(at.at(-divider.width/2).distance(at.at(divider.width/2))<1e-7,"entire physical center separator disappears with its opposing carriageway");
                }
                var furniture=Streetscape.parts(modified,closed,List.of());
                if(structure==RoadGraph.Structure.GROUND)
                    check(furniture.isEmpty(),"ground remnant retains no central guardrail, hedge, soil or end cap");
                else{
                    check(!furniture.isEmpty(),"outside safety rails must remain on elevated one-way pavement");
                    double seam=at.at(0).z();
                    check(furniture.stream().noneMatch(p->Math.abs((p.a().z()+p.b().z())/2-seam)<.05),"a converted central barrier does not remain at the old divider seam");
                }
                // A construction split in the fully closed portion must keep exactly the same geometry.
                var pieces=RoadJunctions.splitAtMeters(modified,backwards?20:128);
                for(var piece:pieces){
                    double global=piece.edge().paintPhase()+piece.ribbon().length()/2;
                    if(global<from||global>to)continue;
                    var row=piece.ribbon().station(piece.ribbon().length()/2);
                    for(var lane:LaneTapers.lanes(piece.edge().profile()))if(lane.flow()==remaining)
                        check(row.at(lane.center()).distance(full.station(global).at(lane.center()))<1e-7,"divider removal survives work-section splitting");
                }
            }
    }
    private static CrossSection oneWay(int count,boolean backwards,CrossSection.RoadClass roadClass){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        for(int i=0;i<count;i++)bands.add(StandardSections.band("lane_"+i,CrossSection.Kind.MOTOR,
                backwards?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        return new CrossSection("divider_one_way",1,bands,false,Map.of(),roadClass);
    }
    private static List<RoadGraph.Segment> route(RoadGraph graph,UUID id){
        return graph.edges().stream().filter(e->e.alignment().equals(id)).map(e->graph.segment(e.id()))
                .sorted(Comparator.comparingDouble(r->r.edge().paintPhase())).toList();
    }
    private static RoadGraph.Segment at(RoadGraph graph,UUID id,double meter){
        return route(graph,id).stream().filter(r->meter>=r.edge().paintPhase()-1e-7&&meter<=r.edge().paintPhase()+r.ribbon().length()+1e-7).findFirst().orElseThrow();
    }
    private static Map<UUID,RoadGraph.Segment> snapshot(RoadGraph graph){
        var result=new HashMap<UUID,RoadGraph.Segment>();for(var edge:graph.edges())result.put(edge.id(),graph.segment(edge.id()));return result;
    }
    private static void opposingArrival(){
        for(var divider:TerminalDivider.values())for(int count:new int[]{1,2})for(boolean backwards:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true}){
            var host=road(oneWay(2,backwards,CrossSection.RoadClass.ORDINARY),RoadGraph.Structure.GROUND);
            var graph=RoadGraph.restore(1,RoadJunctions.workSections(host,32));var before=snapshot(graph);
            double station=backwards?64:96;int side=backwards?-1:1;
            var picked=LaneTapers.lanes(host.edge().profile()).stream().max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
            var terminal=new TerminalSpec(TerminalKind.LANE_TAPER,host.edge().id(),host.edge().alignment(),station,picked.id(),side,
                    TaperMode.LANE_DROP,24,14,host.ribbon().station(station).at(picked.center()),null,true).withDivider(divider);
            var open=TerminalSpec.free(new Point3(backwards?-30:190,64,backwards?100:-100));
            var draft=new FreeRampDraft(UUID.randomUUID(),reverse?terminal:open,reverse?open:terminal,List.of(),
                    oneWay(count,false,CrossSection.RoadClass.RAMP),RoadGraph.Structure.GROUND,5,false,reverse);
            var plan=FreeRampPlanner.plan(graph,OWNER,draft);graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);draft=plan.draft();
            check((reverse?draft.startTerminal():draft.endTerminal()).divider()==divider,"normalization retains chosen separator");
            var both=at(graph,host.edge().alignment(),backwards?144:16);var single=at(graph,host.edge().alignment(),backwards?16:144);
            var bothFrame=both.ribbon().station(both.ribbon().length()/2);var singleFrame=single.ribbon().station(single.ribbon().length()/2);
            check(LaneTapers.opposingTraffic(both.edge().profile(),bothFrame),"new lanes form two real opposing directions");
            check(LaneTapers.oneWayFlow(single.edge().profile(),singleFrame)==picked.flow(),"far side of incoming ramp remains original one-way road");
            var centers=both.edge().profile().bands().stream().filter(b->b.id().contains("divider")).toList();
            check(centers.size()==(divider.width==0?0:1),"one selected physical separator is generated, with no hidden extra band");
            if(divider.width>0)check(centers.get(0).equals(divider.band(centers.get(0).id())),"chosen separator uses its existing component and material");
            for(var part:route(graph,host.edge().alignment())){
                var path=part.ribbon();
                for(double meter:new double[]{0,path.length()/2,path.length()}){
                    var row=path.station(meter);var old=host.ribbon().station(part.edge().paintPhase()+meter);
                    for(var lane:LaneTapers.lanes(host.edge().profile())){
                        var now=LaneTapers.lanes(part.edge().profile()).stream().filter(l->l.id().equals(lane.id())).findFirst().orElseThrow();
                        check(row.at(now.center()).distance(old.at(lane.center()))<1e-6,"adding separator preserves existing lane: "+divider+" count="+count+" backwards="+backwards+" reverse="+reverse+" piece="+part.edge().paintPhase()+" local="+meter+" lane="+lane.id()+" got="+row.at(now.center())+" expected="+old.at(lane.center()));
                    }
                }
            }
            var built=snapshot(graph);graph.replace(graph.revision(),plan.after(),plan.before(),OWNER,true);
            check(snapshot(graph).equals(before),"one undo removes opposite lanes and their central separator");
            graph.replace(graph.revision(),plan.before(),plan.after(),OWNER,true);
            check(snapshot(graph).equals(built),"one redo restores exactly the chosen central separator");
            var changed=reverse?draft.withStartTerminal(draft.startTerminal().withDivider(divider.next()))
                    :draft.withEndTerminal(draft.endTerminal().withDivider(divider.next()));
            var reedit=FreeRampPlanner.plan(graph,OWNER,changed);graph.replace(graph.revision(),reedit.before(),reedit.after(),OWNER,true);
            var replacement=at(graph,host.edge().alignment(),backwards?144:16);
            var replacementBands=replacement.edge().profile().bands().stream().filter(b->b.id().contains("divider")).toList();
            check(replacementBands.size()==(divider.next().width==0?0:1),"re-edit replaces separator instead of retaining its prior band");
            var deletion=FreeRampPlanner.remove(graph,route(graph,draft.alignmentId()));graph.replace(graph.revision(),deletion.before(),deletion.after(),OWNER,true);
            check(route(graph,host.edge().alignment()).stream().allMatch(r->r.edge().profile().equals(host.edge().profile())&&r.edge().tapers().isEmpty()),
                    "removing the ramp restores original one-way cross section without separator residue");
        }
    }
    private FreeformDividerVerification(){}
}
