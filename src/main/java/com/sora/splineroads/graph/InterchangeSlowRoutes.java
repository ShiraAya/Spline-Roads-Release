package com.sora.splineroads.graph;

import java.util.*;

/** Native sockets let automatic interchanges use the ordinary road's walking
 * crossings and persistent cycle underpasses, including after fitting a site. */
public final class InterchangeSlowRoutes {
    private record Terminal(UUID ramp,boolean start,UUID host,int side,String lane,double meter,double initial,double reach,boolean collector){}
    private record CrossingRow(InterchangeLayout.Knot knot,double plane,double weight,double meter){}
    public static InterchangeLayout.Plan prepare(InterchangeLayout.Plan plan){
        var first=plan.roads().stream().map(s->s.edge().interchange()).filter(Objects::nonNull).findFirst().orElse(null);
        if(first!=null&&first.style().supportsSlowRoads(true)&&!DiamondLayout.matches(first.style()))
            return InterchangeLandings.prepare(plan);
        return prepare(InterchangeWeaving.prepare(plan),0);
    }
    private static InterchangeLayout.Plan prepare(InterchangeLayout.Plan plan,int verticalPass){
        if(plan.roads().stream().noneMatch(InterchangeSlowRoutes::slowHost))return plan;
        var roads=new ArrayList<>(plan.roads());var sites=new ArrayList<Terminal>();
        var geometry=RampMouths.layout(roads);
        for(var mouth:geometry.mouths()){
            var host=mouth.host().owner(mouth.hostMeter());var profile=host.edge().profile();
            if(!slowHost(host)||mouth.ramp().pieces().get(0).edge().interchange()==null)continue;
            var tip=mouth.start()?mouth.ramp().pieces().get(0).start():mouth.ramp().pieces().get(mouth.ramp().pieces().size()-1).end();
            if(tip.socket()!=null)continue;
            // A loop welded to a collector keeps that real horizontal endpoint.
            // Its new paved auxiliary band supports the ordinary slow socket;
            // the walking crossing still needs the normal level treatment.
            boolean collector=roads.stream().anyMatch(r->InterchangeLayout.weavingSide(r.edge().profile())!=0
                    &&(r.start().id().equals(tip.id())||r.end().id().equals(tip.id())));
            var lane=LaneTapers.lanes(profile).stream().max(Comparator.comparingDouble(l->mouth.side()*l.center())).orElseThrow();
            if(!SlowCrossings.requires(profile,lane))continue;
            double width=mouth.rampAt(0).widthScale()*mouth.ramp().profile().width();
            double initial=InterchangeLayout.mainMouthLateral(profile,mouth.side(),1,profile.width()/2,width);
            sites.add(new Terminal(mouth.ramp().pieces().get(0).edge().alignment(),mouth.start(),host.edge().alignment(),mouth.side(),lane.id(),mouth.hostMeter(),initial,
                    Math.min(mouth.ramp().path().length()/2,Math.max(96,mouth.nose()+40)),collector));
        }
        if(!sites.isEmpty()){
            var adjusted=new ArrayList<RoadGraph.Segment>();
            for(var run:geometry.alignments()){
                var ends=sites.stream().filter(s->s.ramp().equals(run.pieces().get(0).edge().alignment())).toList();
                if(ends.isEmpty()){adjusted.addAll(run.pieces());continue;}
                var nodes=new HashMap<UUID,RoadGraph.Node>();
                var surveyed=new ArrayList<List<CrossingRow>>();var weights=new TreeMap<Double,Double>();
                for(int k=0;k<run.pieces().size();k++){
                    var road=run.pieces().get(k);var old=road.edge().interchange();var local=old.ribbon(road.start().position(),road.end().position(),road.edge().profile().width());
                    var rows=new ArrayList<CrossingRow>();
                    for(int i=0;i<old.knots().size();i++){
                        var knot=old.knots().get(i);var point=knot.point();double meter=run.offsets().get(k)+local.stations().get(i).length();
                        double plane=point.y(),weight=1;
                        for(var site:ends){
                            double d=site.start()?meter:run.path().length()-meter;
                            double reach=site.reach();if(d>=reach)continue;
                            var host=geometry.alignments().stream().filter(a->a.pieces().get(0).edge().alignment().equals(site.host())).findFirst().orElseThrow();
                            var row=host.path().station(Gantries.project(host.path(),point));var profile=host.profileAt(row.length());
                            var lane=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(site.lane())).findFirst().orElseThrow();
                            double opening=smooth(d/18),edge=Math.abs(RampMouths.motorPaintEdge(profile,site.side()));
                            double lateral=site.initial()+(edge+knot.width()/2-.2-site.initial())*opening;
                            var target=row.at(site.side()*lateral).add(new Point3(0,lane.height(),0));
                            double blend=smooth((d-18)/Math.max(1,Math.min(80,reach)-18));
                            if(!site.collector())point=target.mix(point,blend);
                            var outer=row.at(site.side()*profile.width()/2);var direction=new Point3(row.rightX()*site.side(),0,row.rightZ()*site.side());
                            double beyond=RampMouths.dot(point.sub(outer),direction)-knot.width()/2;
                            // Keep the pedestrian crossing at the original motor
                            // reference level until the complete ramp clears it.
                            double heightBlend=smooth(beyond/8);
                            point=new Point3(point.x(),target.y()+(point.y()-target.y())*heightBlend,point.z());
                            plane=target.y();weight=heightBlend;
                        }
                        rows.add(new CrossingRow(new InterchangeLayout.Knot(point,knot.width()),plane,weight,meter));
                        weights.merge(meter,weight,Math::min);
                    }
                    surveyed.add(rows);
                }
                for(int k=0;k<run.pieces().size();k++){
                    var road=run.pieces().get(k);var old=road.edge().interchange();var knots=new ArrayList<InterchangeLayout.Knot>();
                    for(var row:surveyed.get(k)){
                        var point=row.knot().point();double weight=weights.get(row.meter());
                        var previous=weights.lowerEntry(row.meter());var next=weights.higherEntry(row.meter());
                        if(previous!=null)weight=Math.min(weight,previous.getValue());
                        if(next!=null)weight=Math.min(weight,next.getValue());
                        // Keep both ends of the last intersecting pavement face
                        // level. Beginning the rise at its outside vertex would
                        // tilt the part which still crosses the walking path.
                        if(row.weight()>0&&weight<row.weight())point=new Point3(point.x(),row.plane()+(point.y()-row.plane())*weight/row.weight(),point.z());
                        knots.add(new InterchangeLayout.Knot(point,row.knot().width()));
                    }
                    var piece=new InterchangeLayout.Piece(old.group(),old.style(),old.order(),old.name(),knots,old.reference(),old.terminalFlags());
                    var a=nodes.computeIfAbsent(road.start().id(),id->road.start().moved(knots.get(0).point()));
                    var b=nodes.computeIfAbsent(road.end().id(),id->road.end().moved(knots.get(knots.size()-1).point()));
                    var edge=road.edge().withInterchange(piece);
                    adjusted.add(new RoadGraph.Segment(a,b,edge));
                }
            }
            roads=adjusted;
            for(var site:sites){
                var host=DiamondLayout.alignment(roads,site.host());var part=host.owner(site.meter());double meter=host.localMeter(site.meter());
                RoadGraph.Node seam;
                if(meter<1e-6)seam=part.start();else if(meter>part.ribbon().length()-1e-6)seam=part.end();else{
                    var split=RoadJunctions.splitAtMeters(part,meter);roads.remove(part);roads.addAll(split);seam=split.get(0).end();
                }
                var ports=new ArrayList<UUID>();for(var r:roads)if(r.edge().alignment().equals(site.host())){
                    if(r.start().id().equals(seam.id()))ports.add(r.edge().startPort());if(r.end().id().equals(seam.id()))ports.add(r.edge().endPort());
                }
                var run=DiamondLayout.alignment(roads,site.ramp());var first=run.pieces().get(site.start()?0:run.pieces().size()-1);
                var tip=site.start()?first.start():first.end();
                var node=new RoadGraph.Node(tip.id(),tip.position(),tip.rules(),new RoadGraph.LaneSocket(seam.id(),site.lane(),ports.get(0),ports.get(ports.size()-1),site.side(),null,true),tip.signals(),tip.curveCut(),tip.oneSide(),tip.mainPort(),tip.furniture());
                for(int i=0;i<roads.size();i++){var r=roads.get(i);if(r.start().id().equals(tip.id())||r.end().id().equals(tip.id()))
                    roads.set(i,new RoadGraph.Segment(r.start().id().equals(tip.id())?node:r.start(),r.end().id().equals(tip.id())?node:r.end(),r.edge()));}
            }
        }
        var obstacles=roads.stream().filter(r->r.edge().laneConnector()).toList();
        var decks=obstacles.stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),0).stream()).toList();
        var index=new DeckClipIndex(decks);
        for(int i=0;i<roads.size();i++)if(slowHost(roads.get(i))&&roads.get(i).edge().form()==null)roads.set(i,openSeparators(roads.get(i),index));
        var byId=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:roads)byId.put(r.edge().id(),r);
        for(var run:RampMouths.layout(roads).alignments())if(slowHost(run.pieces().get(0))&&run.pieces().get(0).edge().form()==null){
            var spans=CycleUnderpass.plan(run.pieces(),obstacles,List.of());
            for(var road:run.pieces())byId.put(road.edge().id(),new RoadGraph.Segment(road.start(),road.end(),road.edge().withCycleSpans(spans.getOrDefault(road.edge().id(),List.of()))));
        }
        var result=new InterchangeLayout.Plan(List.copyOf(byId.values()),plan.ports());
        // A cycle underpass on the upper deck occupies real space beneath that
        // deck. Its floor must not consume the lower main road's headroom.
        // Raise the upper template and its attached movements together, then
        // survey the cycle route again. Exterior approaches are fitted only
        // after this plan returns, so their existing far endpoints stay fixed.
        // Existing-corridor diamond connections have no template ports: their
        // saved endpoints and surveyed foundations must stay at their heights.
        var lift=verticalPass<3&&!result.ports().isEmpty()?underpassLift(result.roads()):null;
        return lift==null?result:prepare(lift(result,lift),verticalPass+1);
    }
    private record Lift(double lower,double upper,double amount){}
    private static Lift underpassLift(List<RoadGraph.Segment> roads){
        var mains=roads.stream().filter(r->!r.edge().laneConnector()).toList();
        if(mains.stream().noneMatch(r->!r.edge().cycleSpans().isEmpty()))return null;
        var decks=new ArrayList<RoadEnvelope.Deck>();var owners=new IdentityHashMap<RoadEnvelope.Deck,RoadGraph.Segment>();
        for(var road:mains)for(var face:road.edge().form()==null?RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance()):road.edge().surfaceForm().decks(road.start().position(),road.edge().clearance())){
            decks.add(face);owners.put(face,road);
        }
        var index=new DeckClipIndex(decks);var near=new ArrayList<RoadEnvelope.Deck>();Lift required=null;
        for(var upper:mains){
            if(upper.edge().cycleSpans().isEmpty()||upper.edge().form()!=null)continue;
            var path=upper.ribbon();var bands=new HashSet<String>();
            for(var span:upper.edge().cycleSpans())if(bands.add(span.band())){
                double height=upper.edge().profile().bands().stream().filter(b->b.id().equals(span.band())).findFirst().orElseThrow().height();
                for(var face:RoadEnvelope.strip(path,span.left(),span.right(),height,upper.edge().clearance())){
                    near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);
                    for(var below:near){
                        var lower=owners.get(below);if(lower.edge().alignment().equals(upper.edge().alignment()))continue;
                        var issue=RoadEnvelope.check(face,below);if(issue==null||issue.available()<0)continue;
                        var at=issue.at();double top=face.yAt(at),bottom=below.yAt(at);
                        if(top<=bottom+1e-7)continue;
                        double high=path.station(Gantries.project(path,at)).center().y();
                        var lowerPath=lower.ribbon();double low=lowerPath.station(Gantries.project(lowerPath,at)).center().y();
                        // Only a floor actually lowered by this cycle planner
                        // may request a template lift. Unrelated collisions
                        // remain the ordinary validator's responsibility.
                        if(high+height-top<1e-5||high<=low+1e-5)continue;
                        double amount=issue.required()-issue.available()+.10;
                        if(amount>1e-7&&(required==null||amount>required.amount()))required=new Lift(low,high,amount);
                    }
                }
            }
        }
        return required;
    }
    private static Point3 lifted(Point3 point,Lift lift){
        double weight=Math.max(0,Math.min(1,(point.y()-lift.lower())/(lift.upper()-lift.lower())));
        return new Point3(point.x(),point.y()+lift.amount()*weight,point.z());
    }
    private static InterchangeLayout.Plan lift(InterchangeLayout.Plan plan,Lift lift){
        var nodes=new HashMap<UUID,RoadGraph.Node>();var result=new ArrayList<RoadGraph.Segment>();
        for(var road:plan.roads()){
            var a=nodes.computeIfAbsent(road.start().id(),id->road.start().moved(lifted(road.start().position(),lift)));
            var b=nodes.computeIfAbsent(road.end().id(),id->road.end().moved(lifted(road.end().position(),lift)));
            var e=road.edge();var piece=e.interchange();
            if(piece!=null){
                var knots=new ArrayList<InterchangeLayout.Knot>();var reference=new ArrayList<InterchangeLayout.Knot>();
                for(int i=0;i<piece.knots().size();i++){
                    var old=piece.knots().get(i);var next=lifted(old.point(),lift);knots.add(new InterchangeLayout.Knot(next,old.width()));
                    if(!piece.reference().isEmpty()){var ref=piece.reference().get(i);reference.add(new InterchangeLayout.Knot(ref.point().add(next.sub(old.point())),ref.width()));}
                }
                piece=new InterchangeLayout.Piece(piece.group(),piece.style(),piece.order(),piece.name(),knots,reference,piece.terminalFlags(),piece.startRight(),piece.endRight());
            }
            var form=e.form();
            if(form!=null){
                var origin=road.start().position();var nextOrigin=a.position();
                java.util.function.Function<Point3,Point3> local=p->lifted(origin.add(p),lift).sub(nextOrigin);
                var rows=form.rows().stream().map(r->new RoadForm.Row(local.apply(r.center()),r.rightX(),r.rightZ(),r.width(),r.widening(),r.shift())).toList();
                var faces=form.faces().stream().map(f->new RoadForm.Face(local.apply(f.a()),local.apply(f.b()),local.apply(f.c()),f.color(),f.layer(),f.solidDepth(),f.material())).toList();
                form=new RoadForm(form.group(),form.kind(),rows,faces,form.islandAnchor()==null?null:local.apply(form.islandAnchor()),form.medianGaps(),form.priorRules());
            }
            var edge=new RoadGraph.Edge(e.id(),e.owner(),a.id(),b.id(),lifted(e.out(),lift),lifted(e.in(),lift),e.profile(),e.clearance(),e.structure(),e.rail(),e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),e.gantries(),e.supports(),e.excavation(),e.tapers(),e.alignment(),e.toll(),e.streetLights(),e.crossings(),List.of(),piece,form,e.rampOptions(),e.freeRamp());
            result.add(new RoadGraph.Segment(a,b,edge));
        }
        return new InterchangeLayout.Plan(List.copyOf(result),plan.ports().stream().map(p->nodes.getOrDefault(p.id(),p)).toList());
    }
    private static RoadGraph.Segment openSeparators(RoadGraph.Segment host,DeckClipIndex branches){
        return openSeparators(host,branches,null);
    }
    /** A free ramp owns only the gaps it cuts. Other ramps on this host survive edits and removal. */
    public static RoadGraph.Segment openSeparators(RoadGraph.Segment host,DeckClipIndex branches,UUID owner){
        var path=host.ribbon();var profile=host.edge().profile();var lanes=LaneTapers.lanes(profile);
        double motorLow=lanes.stream().mapToDouble(l->l.center()-l.width()/2).min().orElse(0),motorHigh=lanes.stream().mapToDouble(l->l.center()+l.width()/2).max().orElse(0);
        var spans=new ArrayList<>(host.edge().tapers().stream().filter(s->owner!=null||!s.opening()).toList());double x=-profile.width()/2;
        for(var band:profile.bands()){
            double right=x+band.width();
            if((right<=motorLow+1e-8||x>=motorHigh-1e-8)&&(band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.BARRIER||band.kind()==CrossSection.Kind.MEDIAN)){
                var ranges=new ArrayList<double[]>();
                for(var face:RoadEnvelope.strip(path,x,right,0,0)){
                    var candidates=new ArrayList<RoadEnvelope.Deck>();branches.collect(face.a(),face.b(),face.c(),face.c(),candidates);
                    for(var deck:candidates){
                    var overlap=RoadEnvelope.overlap(face,deck);if(!RoadEnvelope.hasArea(overlap)||overlap.stream().anyMatch(p->Math.abs(face.yAt(p)-deck.yAt(p))>.18))continue;
                    double from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY;
                    for(var p:overlap){double d=Gantries.project(path,p);from=Math.min(from,d);to=Math.max(to,d);}
                    ranges.add(new double[]{Math.max(0,from-.4),Math.min(path.length(),to+.4)});
                    }
                }
                ranges.sort(Comparator.comparingDouble(v->v[0]));var merged=new ArrayList<double[]>();
                for(var range:ranges){if(!merged.isEmpty()&&merged.get(merged.size()-1)[1]>=range[0])merged.get(merged.size()-1)[1]=Math.max(merged.get(merged.size()-1)[1],range[1]);else merged.add(range);}
                for(var range:merged)if(range[1]-range[0]>1e-7)spans.add(new LaneTapers.Span(owner==null?UUID.randomUUID():owner,band.id(),LaneTapers.PAVEMENT_OPENING,range[0],range[1],0,1));
            }
            x=right;
        }
        return spans.equals(host.edge().tapers())?host:new RoadGraph.Segment(host.start(),host.end(),host.edge().withTapers(spans));
    }
    private static boolean slowHost(RoadGraph.Segment road){
        return road.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY&&!road.edge().laneConnector()
                &&road.edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.CYCLE||b.kind()==CrossSection.Kind.WALK);
    }
    private static double smooth(double x){double t=Math.max(0,Math.min(1,x));return t*t*(3-2*t);}
    private InterchangeSlowRoutes(){}
}
