package com.sora.splineroads.graph;

import java.util.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import com.sora.splineroads.graph.RampMouths.Alignment;

/** Direct grade-separated landings for the five automatic interchange families.
 * Work in the final (possibly surveyed, mirrored and graded) frame, before clipping
 * the host. No cycle underpass or at-grade pedestrian crossing is introduced. */
public final class InterchangeLandings {
    public static final double CLEARANCE=2.5;
    private static final double RUN=76;
    private static double smooth(double f){f=Math.max(0,Math.min(1,f));return f*f*(3-2*f);}
    private static Point3 height(Point3 p,double y){return new Point3(p.x(),y,p.z());}
    private static RoadGraph.Node tip(Alignment run,boolean start){
        return start?run.pieces().get(0).start():run.pieces().get(run.pieces().size()-1).end();
    }
    private static UUID id(Alignment run){return run.pieces().get(0).edge().alignment();}
    static boolean direct(CrossSection profile,LaneTapers.Lane lane){
        int side=RampOptions.outerSide(profile,lane);double x=-profile.width()/2;
        for(var band:profile.bands()){
            x+=band.width();
            if((band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK)
                &&side*(x-band.width()/2-lane.center())>0)return true;
        }
        return false;
    }
    static double rise(CrossSection profile,LaneTapers.Lane lane){
        double top=profile.bands().stream().filter(b->b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.CYCLE)
            .mapToDouble(CrossSection.Band::height).max().orElse(0);
        return CLEARANCE+RoadEnvelope.THICKNESS+top-lane.height()+.15;
    }
    private record Landing(Alignment host,LaneTapers.Lane lane,RoadGraph.Node socket,
                           Point3 direction,double lift,boolean terminal){}
    private record Shift(RoadGraph.Node node,Point3 delta){}
    private static Landing landing(List<RoadGraph.Segment> roads,Alignment host,Alignment ramp,boolean start,boolean terminal){
        var projection=RampMouths.project(host.path(),tip(ramp,start).position());
        double meter=terminal?host.path().length()-RUN:projection.station().length();
        var frame=host.path().station(meter);var profile=host.profileAt(meter);
        if(!TrafficSignals.slowPath(profile))return null;
        var along=RampMouths.tangent(frame);
        boolean forward=RampMouths.dot(along,RampMouths.tangent(ramp.fromEnd(start,0)))>0;
        var flow=forward?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
        var lane=DiamondLayout.lane(profile,flow,0);
        if(!direct(profile,lane))return null;
        var point=frame.at(lane.center()).add(new Point3(0,lane.height(),0));
        var socket=DiamondLayout.socket(roads,id(host),meter,lane.id(),point,0);
        // Allow the motor pavement to resume below a through ramp. At a dead
        // end only the independent walking/cycling clearance is needed.
        double lift=rise(profile,lane);
        if(!terminal)lift=Math.max(lift,DiamondLayout.HEADROOM+.1);
        return new Landing(host,lane,socket,along.mul(start==forward?1:-1),lift,terminal);
    }

    public static Plan prepare(Plan source){
        if(source.roads().stream().noneMatch(s->!s.edge().laneConnector()&&TrafficSignals.slowPath(s.edge().profile())))return source;
        var piece=source.roads().stream().map(s->s.edge().interchange()).filter(Objects::nonNull).findFirst().orElse(null);
        if(piece==null||!piece.style().supportsSlowRoads(true)||DiamondLayout.matches(piece.style()))return source;
        var roads=new ArrayList<>(source.roads());
        // A T/Y feeder formerly tapered to an 11 m throat. Retain the complete
        // cross section right through the two physical lane sockets instead.
        for(int i=0;i<roads.size();i++){
            var s=roads.get(i);var e=s.edge();var p=e.interchange();
            if(p==null||piece.style().arms!=3||!p.name().equals("主路 2")||!TrafficSignals.slowPath(e.profile()))continue;
            var knots=p.knots().stream().map(k->new Knot(k.point(),e.profile().width())).toList();
            var full=new Piece(p.group(),p.style(),p.order(),p.name(),knots,p.reference(),p.terminalFlags());
            roads.set(i,new RoadGraph.Segment(s.start(),s.end(),e.withInterchange(full)));
        }
        var runs=RampMouths.layout(roads).alignments();
        var hosts=runs.stream().filter(r->!r.laneConnector()).toList();
        var ramps=runs.stream().filter(Alignment::laneConnector).toList();
        var counts=new HashMap<UUID,Integer>();
        for(var ramp:ramps)for(boolean start:List.of(true,false))counts.merge(tip(ramp,start).id(),1,Integer::sum);
        var landings=new LinkedHashMap<UUID,Landing>();var shifts=new HashMap<UUID,Shift>();
        var slots=new LinkedHashMap<UUID,List<RoadGraph.Segment>>();int order=runs.size();
        for(var ramp:ramps)for(boolean start:List.of(true,false)){
            var node=tip(ramp,start);
            if(node.socket()!=null||landings.containsKey(node.id()))continue;
            boolean terminal=counts.get(node.id())>1;
            if(terminal&&piece.style().arms!=3)continue; // interior fork of a stack/turbine
            var host=hosts.stream().min(Comparator.comparingDouble(h->RampMouths.project(h.path(),node.position()).distance())).orElseThrow();
            var site=landing(roads,host,ramp,start,terminal);if(site==null)continue;
            landings.put(node.id(),site);
            var slot=slots.computeIfAbsent(id(host),k->new ArrayList<>());
            if(terminal){
                // Opposite turning movements share one raised fork/merge and
                // one socket, just as they share the terminal in the source.
                var point=straight(site,RUN+18,RUN);
                var fork=node.moved(point);shifts.put(node.id(),new Shift(fork,point.sub(node.position())));
                var knots=new ArrayList<Knot>();var profile=DiamondLayout.rampProfile(site.lane().width());
                for(double d=0;d<=RUN+18;d+=2)knots.add(new Knot(straight(site,d,RUN),profile.width()));
                if(!start)Collections.reverse(knots);
                var stem=new Piece(piece.group(),piece.style(),order++,start?"共用汇出 C":"共用汇入 C",knots,List.of(),3);
                var parts=build(start?site.socket():fork,start?fork:site.socket(),stem,ramp.pieces().get(0).edge(),profile,UUID.randomUUID(),true,true,true);
                roads.addAll(parts);slot.addAll(parts);
            }else if(piece.style().arms==4){
                var joint=tip(ramp,!start);
                double run=Math.min(RUN,ramp.path().length()*.78);
                double target=straight(site,run,run).y();
                var delta=new Point3(0,target-joint.position().y(),0);
                shifts.put(joint.id(),new Shift(joint.moved(joint.position().add(delta)),delta));
            }
        }
        for(var ramp:ramps){
            var a=tip(ramp,true);var b=tip(ramp,false);
            if(!landings.containsKey(a.id())&&!landings.containsKey(b.id())&&!shifts.containsKey(a.id())&&!shifts.containsKey(b.id()))continue;
            var edge=ramp.pieces().get(0).edge();var p=edge.interchange();
            var first=landings.get(a.id());var last=landings.get(b.id());
            boolean from=first!=null&&!first.terminal(),to=last!=null&&!last.terminal();
            var site=from?first:to?last:null;
            double len=ramp.path().length();
            var ticks=new TreeSet<Double>();
            for(var row:ramp.path().stations())ticks.add(row.length());
            for(boolean start:List.of(true,false)){
                if(!landings.containsKey(tip(ramp,start).id())&&!shifts.containsKey(tip(ramp,start).id()))continue;
                for(double d=2;d<Math.min(230,len);d+=2){
                    double t=start?d:len-d;
                    if(t-ticks.floor(t)>1e-5&&ticks.ceiling(t)-t>1e-5)ticks.add(t);
                }
            }
            // Both turbine entry points have a short stem between a
            // straight raised landing and a fixed fork. Mixing the tangent
            // with a polyline every two metres left its bends in the deck.
            double run=Math.min(RUN,len*.78);
            RoadCurve turn=null;
            if(site!=null&&p.style()==Style.TURBINE){
                var start=straight(site,run,run);
                var end=height(tip(ramp,!from).position(),start.y());
                var direction=RampMouths.tangent(ramp.fromEnd(!from,0)).mul(from?1:-1);
                double arm=start.distance(end)/3;
                turn=new RoadCurve(start,start.add(site.direction().mul(arm)),end.sub(direction.mul(arm)),end);
                // Use the curvature of the new arc for the shared mesh and
                // parapet, with exact endpoints and no extra climb samples.
                for(var sample:turn.parameterSamples(.002)){
                    double at=run+(len-run)*sample.t();
                    double tick=from?at:len-at;
                    if(tick>0&&tick<len&&tick-ticks.floor(tick)>1e-5&&ticks.ceiling(tick)-tick>1e-5)ticks.add(tick);
                }
            }
            var knots=new ArrayList<Knot>();
            for(double t:ticks){
                var row=ramp.path().station(t);var at=row.center();double width=row.widthScale()*ramp.profile().width();
                if(site!=null){
                    double d=from?t:len-t;
                    double blend=smooth((d-run)/Math.min(70,len-run));
                    var projected=straight(site,Math.min(d,run),run);
                    var line=projected.add(site.direction().mul(Math.max(0,d-run)));
                    var point=turn!=null&&d>run?turn.at((d-run)/(len-run)):line.mix(at,blend);
                    double fade=piece.style().arms==4?1:1-smooth((d-160)/94);
                    double target=projected.y();
                    double y=d<=run?line.y():Math.max(at.y(),at.y()+(target-at.y())*fade);
                    if(piece.style().arms==4)y=d<=run?line.y():target;
                    at=height(point,y);
                    double mouthWidth=site.lane().width()*ramp.profile().width()/CrossSection.RoadClass.RAMP.laneWidth;
                    width=mouthWidth+(width-mouthWidth)*blend;
                }
                if(site==null||piece.style().arms!=4)for(boolean start:List.of(true,false)){
                    var shift=shifts.get(tip(ramp,start).id());if(shift==null)continue;
                    double d=start?t:len-t;
                    double f=1-smooth((d-10)/110);
                    at=at.add(shift.delta().mul(f));
                }
                knots.add(new Knot(at,width));
            }
            var start=from?first.socket():shifts.containsKey(a.id())?shifts.get(a.id()).node():a;
            var end=to?last.socket():shifts.containsKey(b.id())?shifts.get(b.id()).node():b;
            knots.set(0,new Knot(start.position(),knots.get(0).width()));
            knots.set(knots.size()-1,new Knot(end.position(),knots.get(knots.size()-1).width()));
            var next=new Piece(p.group(),p.style(),p.order(),p.name(),knots,List.of(),3);
            // A raised shared fork has the same one-lane cross-section on
            // every incident piece, including the two continuation ends.
            var parts=build(start,end,next,edge,ramp.profile(),id(ramp),
                from||shifts.containsKey(a.id()),to||shifts.containsKey(b.id()),site!=null);
            roads.removeAll(ramp.pieces());roads.addAll(parts);
            if(site!=null)slots.get(id(site.host())).addAll(parts);
        }
        for(var slot:slots.entrySet()){
            var host=DiamondLayout.alignment(roads,slot.getKey());
            var islands=new ArrayList<DiamondIslandPaint>();
            for(var run:RampMouths.layout(slot.getValue()).alignments()){
                var socket=tip(run,true).socket()!=null?tip(run,true).socket():tip(run,false).socket();
                var lane=LaneTapers.lanes(host.profileAt(Gantries.project(host.path(),tip(run,tip(run,true).socket()!=null).position())))
                    .stream().filter(l->l.id().equals(socket.lane())).findFirst().orElseThrow();
                islands.addAll(DiamondIslandPaint.survey(run.pieces(),host,lane.flow(),DiamondLayout.PLANTING_MIN,DiamondLayout.HEADROOM));
            }
            roads=new ArrayList<>(DiamondLayout.reserveGround(roads,slot.getKey(),slot.getValue(),piece.group(),islands));
        }
        roads.sort(Comparator.comparingInt((RoadGraph.Segment s)->s.edge().interchange().order()).thenComparingDouble(s->s.edge().paintPhase()));
        var plan=new Plan(List.copyOf(roads),source.ports());
        verify(plan.roads());return plan;
    }
    private static Point3 straight(Landing site,double d,double run){
        var p=site.socket().position().add(site.direction().mul(d));
        var frame=site.host().path().station(Gantries.project(site.host().path(),p));
        return height(p,frame.at(site.lane().center()).y()+site.lane().height()+site.lift()*smooth(d/run));
    }
    private static List<RoadGraph.Segment> build(RoadGraph.Node a,RoadGraph.Node b,Piece piece,RoadGraph.Edge base,CrossSection profile,UUID alignment,boolean from,boolean to,boolean landing){
        var k=piece.knots();var out=a.position().mix(k.get(1).point(),1./3);var in=b.position().mix(k.get(k.size()-2).point(),1./3);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),base.owner(),a.id(),b.id(),out,in,profile,base.clearance(),base.structure())
            .withAlignment(alignment).withInterchange(piece);
        var road=new RoadGraph.Segment(a,b,edge);double length=road.ribbon().length();
        var tapers=new ArrayList<LaneTapers.Span>();
        for(var band:profile.bands())if(band.kind()==CrossSection.Kind.SHOULDER){
            // A direct stem never opens an auxiliary width, even beyond
            // the clearance station. Restore normal shoulders only on a
            // detached branch or en route to an ordinary opposite mouth.
            if(landing&&from&&to){
                tapers.add(new LaneTapers.Span(UUID.randomUUID(),band.id(),LaneTapers.SHOULDER_EDGE,0,length,0,1,1,1,false,1,1));
                continue;
            }
            double run=landing?Math.min(RUN+36,length-18):0;
            if(from)tapers.add(new LaneTapers.Span(UUID.randomUUID(),band.id(),LaneTapers.SHOULDER_EDGE,run,run+18,0,1,1,1,false,1,0));
            if(to)tapers.add(new LaneTapers.Span(UUID.randomUUID(),band.id(),LaneTapers.SHOULDER_EDGE,length-run,length-run-18,0,1,1,1,false,1,0));
        }
        return RoadJunctions.workSections(new RoadGraph.Segment(a,b,edge.withTapers(tapers)),64,true);
    }

    /** Scope the pedestrian/cycle clearance to the portion of a fitted
     * interchange ramp directly above its own slow bands. In particular
     * neither the neighbouring motor lane nor unrelated construction
     * inherits the reduced value. */
    public static RoadEnvelope.Violation check(RoadGraph.Segment host,RoadRibbon path,RoadEnvelope.Deck floor,
            RoadGraph.Segment branch,RoadEnvelope.Deck roof,RoadEnvelope.Violation ordinary){
        var edge=host.edge();var piece=branch.edge().interchange();
        if(piece==null||!branch.edge().laneConnector()||!TrafficSignals.slowPath(edge.profile())
                ||!InterchangeLayout.same(edge,branch.edge())||!piece.style().supportsSlowRoads(true))return ordinary;
        var polygon=RoadEnvelope.overlap(floor,roof);
        if(!RoadEnvelope.hasArea(polygon))return ordinary;
        for(var p:polygon){
            var row=RampMouths.project(path,p).station();
            double x=-edge.profile().width()/2;
            var axis=new Point3(row.rightX(),0,row.rightZ());
            boolean slow=false;
            for(var band:edge.profile().bands()){
                double left=x;x+=band.width();
                if(band.kind()!=CrossSection.Kind.WALK&&band.kind()!=CrossSection.Kind.CYCLE)continue;
                if(RampMouths.dot(p.sub(row.at(left)),axis)>=-1e-6&&RampMouths.dot(p.sub(row.at(x)),axis)<=1e-6){slow=true;break;}
            }
            if(!slow||roof.yAt(p)<=floor.yAt(p))return ordinary;
        }
        return RoadEnvelope.check(new RoadEnvelope.Deck(floor.a(),floor.b(),floor.c(),CLEARANCE,floor.strip(),floor.thickness()),roof);
    }

    /** Both planes are linear over the clipped triangle intersection. Their
     * minimum separation is attained at a vertex, including between samples. */
    public static double verify(List<RoadGraph.Segment> roads){
        var decks=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads)if(road.edge().laneConnector()&&road.edge().interchange()!=null)
            decks.addAll(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),0));
        var index=new DeckClipIndex(decks);double minimum=Double.POSITIVE_INFINITY;
        var near=new ArrayList<RoadEnvelope.Deck>();
        for(var host:roads){
            var profile=host.edge().profile();if(!TrafficSignals.slowPath(profile))continue;
            var path=host.ribbon();double x=-profile.width()/2;
            for(var band:profile.bands()){
                double left=x;x+=band.width();
                if(band.kind()!=CrossSection.Kind.WALK&&band.kind()!=CrossSection.Kind.CYCLE)continue;
                for(var floor:RoadEnvelope.strip(path,left,x,band.height(),0)){
                    near.clear();index.collect(floor.a(),floor.b(),floor.c(),floor.c(),near);
                    for(var ramp:near){
                        var polygon=RoadEnvelope.overlap(floor,ramp);if(!RoadEnvelope.hasArea(polygon))continue;
                        if(polygon.stream().allMatch(v->ramp.yAt(v)<floor.yAt(v)-floor.thickness()))continue;
                        for(var v:polygon){
                            double gap=ramp.yAt(v)-ramp.thickness()-floor.yAt(v);minimum=Math.min(minimum,gap);
                            if(gap<CLEARANCE-1e-6&&!ForceBuild.enabled())throw new RoadEnvelope.Conflict(new RoadEnvelope.Violation(v,gap,CLEARANCE),"自动立交慢行通道 ");
                        }
                    }
                }
            }
        }
        return minimum;
    }
    private InterchangeLandings(){}
}
