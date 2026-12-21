package com.sora.splineroads.graph;

import java.util.*;

/** Builds a saved turning group using the same station, band and junction types as ordinary roads. */
final class NativeTurn {
    static boolean redirects(RoadGraph.TurnKey key,UUID source,UUID destination,String receivingLane){
        return key.to().equals(destination)&&(key.from().equals(source)||key.target().equals(receivingLane));
    }
    static int approachIndex(List<List<RoadJunctions.Arm>> chains,UUID hostNode){
        for(int i=0;i<chains.size();i++)for(var a:chains.get(i)){
            if((a.starts()?a.segment().end():a.segment().start()).id().equals(hostNode))return i;
        }
        throw new IllegalArgumentException("独立转向接点没有连接到原路臂");
    }
    static Map<Integer,List<RoadGraph.Segment>> connectorSections(List<List<RoadJunctions.Arm>> chains,List<RoadGraph.Segment> existing){
        var lookup=new HashMap<UUID,RoadGraph.Segment>();
        for(var section:existing)lookup.put(section.start().id(),section);
        var routes=new TreeMap<Integer,List<RoadGraph.Segment>>();var visited=new HashSet<UUID>();
        for(var first:existing)if(first.start().socket()!=null){
            var parts=new ArrayList<RoadGraph.Segment>();var next=first;
            while(next!=null&&visited.add(next.edge().id())){
                parts.add(next);if(next.end().socket()!=null)break;
                next=lookup.get(next.end().id());
            }
            if(next==null||next.end().socket()==null||routes.put(approachIndex(chains,first.start().socket().hostNode()),parts)!=null)
                throw new IllegalArgumentException("独立转向道的分段连接不完整");
        }
        if(visited.size()!=existing.size())throw new IllegalArgumentException("独立转向道缺少起点或终点");
        return routes;
    }
    private static RoadGraph.Node socket(List<RoadGraph.Segment> roads,RoadGraph.Node center,double meters,
            Point3 location,LaneTapers.Lane lane,RoadGraph.Node prior){
        if(prior!=null)return prior.moved(location);
        RoadGraph.Node seam=center;var profile=roads.get(0).edge().profile();
        for(int i=0;i<roads.size();i++){
            var road=roads.get(i);boolean forward=road.start().id().equals(seam.id());double length=road.ribbon().length();
            if(meters<length-1e-4){
                var parts=RoadJunctions.splitAtMeters(road,forward?meters:length-meters);
                seam=parts.get(0).end();roads.remove(i);
                roads.addAll(i,forward?parts:List.of(parts.get(1),parts.get(0)));break;
            }
            seam=forward?road.end():road.start();meters-=length;
            if(meters<1e-4)break;
        }
        var ports=new ArrayList<UUID>();
        for(var road:roads){
            if(road.start().id().equals(seam.id()))ports.add(road.edge().startPort());
            if(road.end().id().equals(seam.id()))ports.add(road.edge().endPort());
        }
        if(ports.size()!=2)throw new IllegalArgumentException("独立转向接点需要两侧连续的接路，请延长道路");
        var socket=new RoadGraph.LaneSocket(seam.id(),lane.id(),ports.get(0),ports.get(1),0,null,SlowCrossings.requires(profile,lane));
        return new RoadGraph.Node(UUID.randomUUID(),location,Map.of(),socket);
    }
    static List<RoadGraph.Segment> plan(RoadJunctions.Hub hub,List<List<RoadJunctions.Arm>> chains,
            SlipTurns.Choice choice,boolean left,UUID owner,SlipTurns.Ground ground,List<RoadGraph.Segment> previous,java.util.function.Function<UUID,List<RoadGraph.Segment>> neighbors){
        var oldRoutes=connectorSections(chains,previous);
        for(var old:previous)if(old.edge().profile().id().endsWith("_left")!=left)
            throw new IllegalArgumentException("同一路口的独立转向须使用相同通行侧");
        var targets=new TreeMap<Integer,Integer>();
        for(var entry:oldRoutes.entrySet()){
            var route=entry.getValue();
            targets.put(entry.getKey(),approachIndex(chains,route.get(route.size()-1).end().socket().hostNode()));
        }
        int from=-1,to=-1;
        for(int i=0;i<chains.size();i++){
            var id=chains.get(i).get(0).segment().edge().id();
            if(id.equals(choice.from()))from=i;
            if(id.equals(choice.to()))to=i;
        }
        targets.put(from,to);
        var group=previous.isEmpty()?UUID.randomUUID():previous.get(0).edge().form().group();
        var profile=new CrossSection("slip_turn_"+(left?"left":"right"),1,List.of(
            StandardSections.band("inside",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5),
            StandardSections.band("forward",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),
            StandardSections.band("outside",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5)),false,Map.of(),CrossSection.RoadClass.TURN_LANE);
        var arms=new ArrayList<List<RoadGraph.Segment>>();
        for(var chain:chains){
            var parts=new ArrayList<RoadGraph.Segment>();
            for(var a:chain){
                var s=a.segment();parts.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withForm(null)));
            }
            arms.add(parts);
        }
        var islands=new ArrayList<TurnCrosswalks>();
        var layouts=new ArrayList<TurnGeometry>();var turns=new ArrayList<RoadGraph.Segment>();
        var center=hub.node();var rules=new HashMap<>(center.rules());
        record Ends(RoadGraph.Node from,RoadGraph.Node to){}
        var sockets=new HashMap<Integer,Ends>();
        for(var e:targets.entrySet()){
            int i=e.getKey(),j=e.getValue();var old=oldRoutes.getOrDefault(i,List.of());
            var turn=new TurnGeometry(hub,chains,i,j,old);layouts.add(turn);
            var rows=turn.ribbon.stations();var p=rows.get(0).center();var q=rows.get(rows.size()-1).center();
            var a=socket(arms.get(i),center,turn.departure,p,turn.entry.lane(),old.isEmpty()?null:old.get(0).start());
            var b=socket(arms.get(j),center,turn.arrival,q,turn.exit.lane(),old.isEmpty()?null:old.get(old.size()-1).end());
            sockets.put(i,new Ends(a,b));
        }
        var finishedArms=new ArrayList<List<RoadJunctions.Arm>>();
        for(var sections:arms){
            var at=center;var chain=new ArrayList<RoadJunctions.Arm>();
            for(var section:sections){
                var arm=RoadJunctions.Arm.at(section,at);chain.add(arm);at=arm.starts()?section.end():section.start();
            }
            finishedArms.add(chain);
        }
        for(var turn:layouts){
            int i=turn.source,j=turn.target;var old=oldRoutes.getOrDefault(i,List.of());
            var a=sockets.get(i).from();var b=sockets.get(i).to();
            var rows=turn.ribbon.stations();var p=rows.get(0).center();
            // A prior turn already owns the group ID, even when a new turn
            // is enumerated before it by the current incident-road order.
            UUID id=old.isEmpty()?(previous.isEmpty()&&turns.isEmpty()?group:UUID.randomUUID()):old.get(0).edge().id();
            var edge=old.size()==1?old.get(0).edge().withProfile(profile):new RoadGraph.Edge(id,owner,a.id(),b.id(),
                    rows.get(1).center(),rows.get(rows.size()-2).center(),profile,5).withRampOptions(old.isEmpty()?null:old.get(0).edge().rampOptions());
            var crossings=new TurnCrosswalks(turn,hub,chains,finishedArms);islands.add(crossings);
            var surface=new TurnSurface(p);surface.bypass(turn,crossings,ground);
            var form=new RoadForm(group,RoadForm.Kind.CLASSIC_TURN,rows(turn.ribbon,p,5),surface.faces,turn.corner.sub(p));
            var source=TrafficSignals.port(chains.get(i).get(0));var dest=TrafficSignals.port(chains.get(j).get(0));
            var prior=new HashMap<RoadGraph.TurnKey,Boolean>();
            if(!old.isEmpty())prior.putAll(old.get(0).edge().form().priorRules());
            for(var option:hub.options())if(redirects(option.key(),source,dest,b.socket().lane())){
                var key=option.key();
                if(old.isEmpty()&&center.rules().containsKey(key))prior.put(key,center.rules().get(key));
                rules.put(key,false);
            }
            var rebuilt=new RoadGraph.Segment(a,b,edge.withForm(form.withPriorRules(prior)));
            if(old.size()<=1)turns.add(rebuilt);
            else repartition(rebuilt,old,turns,profile);

        }
        center=new RoadGraph.Node(center.id(),center.position(),rules,center.socket(),center.signals(),center.curveCut(),center.oneSide(),center.mainPort(),center.furniture());
        var mouths=new ArrayList<RoadGraph.Segment>();
        for(var arm:arms){
            var s=arm.get(0);
            s=new RoadGraph.Segment(center.id().equals(s.start().id())?center:s.start(),center.id().equals(s.end().id())?center:s.end(),s.edge());
            arm.set(0,s);mouths.add(s);
        }
        var runs=new ArrayList<TurnApproach>();var fullArms=new HashMap<UUID,RoadJunctions.Arm>();
        for(var arm:arms){
            var run=new TurnApproach(center,arm);runs.add(run);
            fullArms.put(arm.get(0).edge().id(),run.arm());
        }
        var nativeHub=RoadJunctions.turningHub(center,mouths,arm->fullArms.get(arm.segment().edge().id()));
        if(nativeHub==null)throw new IllegalArgumentException("独立转向接点距路口太近，请延长接路");
        var throughWalks=JunctionMarkings.throughWalks(List.copyOf(fullArms.values()));
        var sideBranches=RoadJunctions.sideBranches(center,List.copyOf(fullArms.values()));
        var output=new ArrayList<RoadGraph.Segment>();
        var centerSurfaces=new ArrayList<TurnSurface>();
        for(var road:mouths)centerSurfaces.add(new TurnSurface(road.start().position()));
        for(var f:nativeHub.deck())if(f.strip()!=-2)centerSurfaces.get(0).tri(f.a(),f.b(),f.c(),RoadForm.Layer.DECK,TurnSurface.ASPHALT,"",0);
        for(var patch:nativeHub.paint()){
            var mid=patch.a().add(patch.c()).mul(.5);var delta=mid.sub(center.position());
            int nearest=0;double best=-Double.MAX_VALUE;
            for(int i=0;i<chains.size();i++){
                var arm=chains.get(i).get(0);double dot=delta.x()*arm.x()+delta.z()*arm.z();
                if(dot>best){best=dot;nearest=i;}
            }
            boolean redirected=false;
            for(var t:layouts){
                var a=chains.get(t.source).get(0);var b=chains.get(t.target).get(0);
                double det=a.x()*b.z()-a.z()*b.x();
                if((delta.x()*b.z()-delta.z()*b.x())/det>0&&(a.x()*delta.z()-a.z()*delta.x())/det>0){redirected=true;break;}
            }
            var layer=switch(patch.kind()){case WALK->RoadForm.Layer.WALK;case CURB,WALK_WALL,TACTILE,TACTILE_RIDGE->RoadForm.Layer.WALL;default->RoadForm.Layer.PAINT;};
            if(redirected&&layer!=RoadForm.Layer.PAINT){
                if(layer==RoadForm.Layer.WALK)centerSurfaces.get(nearest).quad(patch.a(),patch.b(),patch.c(),patch.d(),RoadForm.Layer.DECK,TurnSurface.ASPHALT,"");
                continue;
            }
            var material=layer==RoadForm.Layer.WALK?patch.material():"";
            int color=switch(patch.kind()){case TACTILE,TACTILE_RIDGE->TurnSurface.TACTILE;case WALK,CURB,WALK_WALL->TurnSurface.ASPHALT;default->TurnSurface.WHITE;};
            if(layer==RoadForm.Layer.PAINT)runs.get(nearest).paint(patch,color,islands);
            else centerSurfaces.get(nearest).quad(patch.a(),patch.b(),patch.c(),patch.d(),layer,color,material);
        }
        var mouth=new TurnMouthSurface(center.position());mouth.reserveIslands(islands);
        var contactSurfaces=new ArrayList<TurnSurface>();
        var contactIndices=new ArrayList<Integer>();
        for(int i=0;i<arms.size();i++){
            var near=center;double meter=0,cut=nativeHub.cuts().get(mouths.get(i).edge().id());
            int index=0;
            var run=runs.get(i);var mouthArm=run.arm();
            double stop=JunctionMarkings.stopDistance(mouthArm.segment(),mouthArm.starts(),cut);
            double crossingEnd=JunctionMarkings.crossingEnd(mouthArm.segment(),mouthArm.starts(),cut);
            boolean paintedCrossing=crossingEnd>cut&&crossingEnd<=mouthArm.ribbon().length()
                    &&(sideBranches.isEmpty()||sideBranches.contains(mouthArm));
            double paintCut=paintedCrossing?crossingEnd:cut;
            double begin=JunctionMarkings.passageStart(cut,crossingEnd);
            var landingSides=throughWalks.values().stream().map(walk->walk.side(mouthArm.segment().edge().id())).filter(sign->sign!=0).toList();
            for(var road:arms.get(i)){
                var path=road.ribbon();boolean starts=road.start().id().equals(near.id());double end=meter+path.length();
                var surface=new TurnSurface(road.start().position());
                var section=road.edge().profile();double low=-section.width()/2,high=-low;
                var openings=new ArrayList<RoadRibbon.Pavement>();
                for(var t:layouts){
                    if(i!=t.source&&i!=t.target)continue;
                    boolean entry=i==t.source;double fork=entry?t.departure:t.arrival;
                    if((meter+end)/2>fork)continue;
                    var side=entry?t.entry:t.exit;
                    // Side offsets on a continuation whose author drew it in reverse change sign.
                    double sign=starts==chains.get(i).get(0).starts()?1:-1;
                    double limit=(side.edge()-(entry?0:side.sign()*side.lane().width()))*sign;
                    if(side.sign()*sign>0)high=Math.min(high,limit);else low=Math.max(low,limit);
                    if(entry){
                        double openingFrom=starts?t.departure-t.lead-meter:end-t.departure;
                        double until=starts?t.departure-meter:end-t.departure+t.lead;
                        // The auxiliary lane owns the dashed opening. Only remove the original
                        // host edge beside that lead-in; the island and other road arms keep their lines.
                        for(var line:RoadPaint.lines(section))if(Math.abs(line.x()-side.edge()*sign)<.6)
                            openings.add(new RoadRibbon.Pavement(openingFrom,until,line.x()-.001,line.x()+.001));
                    }
                }
                for(int side:landingSides){
                    double at=starts?cut-meter:end-cut;
                    path=path.withSidewalkLanding(section,at,side*(mouthArm.starts()==starts?1:-1));
                }
                if(paintedCrossing){
                    double localStart=starts?begin-meter:end-crossingEnd,localEnd=starts?crossingEnd-meter:end-begin;
                    path=path.withCrossingRange(section,localStart,localEnd,x->true);
                }
                var clipped=path;
                if(meter==0){
                    clipped=path.trim(starts?cut:0,starts?path.length():path.length()-cut);
                }
                var far=starts?road.end():road.start();
                var adjoining=neighbors.apply(far.id());
                boolean outerJoin=index+1<arms.get(i).size()||adjoining.size()==2&&adjoining.stream().anyMatch(s->
                        !s.edge().id().equals(road.edge().id())&&s.edge().alignment().equals(road.edge().alignment())&&s.edge().profile().sameBaseAs(section));
                surface.approach(road,clipped,low,high,starts?paintCut-meter:0,starts?path.length():end-paintCut,
                        crossingEnd<=mouthArm.ribbon().length(),starts?index>0:outerJoin,starts?outerJoin:index>0,
                        starts,starts?stop-meter:end-stop,openings);
                TurnCrosswalks.trimApproach(surface,islands);
                surface.faces.addAll(run.markings.get(index++).faces);
                if(meter==0){
                    mouth.reserve(surface);contactSurfaces.add(surface);contactIndices.add(output.size());
                }
                var form=new RoadForm(group,RoadForm.Kind.CLASSIC_ARM,rows(road.ribbon(),road.start().position(),section.width()),surface.faces);
                output.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(form)));
                meter=end;near=starts?road.end():road.start();
            }
        }
        mouth.assign(centerSurfaces,contactSurfaces);
        for(int i=0;i<contactIndices.size();i++){
            int index=contactIndices.get(i);var s=output.get(index);var f=s.edge().form();
            var form=new RoadForm(group,f.kind(),f.rows(),contactSurfaces.get(i).faces);
            output.set(index,new RoadGraph.Segment(s.start(),s.end(),s.edge().withForm(form)));
        }
        output.addAll(turns);return List.copyOf(output);
    }
    private static List<RoadForm.Row> rows(RoadRibbon path,Point3 origin,double width){
        return path.stations().stream().map(s->new RoadForm.Row(s.center().sub(origin),s.rightX(),s.rightZ(),s.widthScale()*width,s.widening(),s.widening()==null?0:s.widening().shift())).toList();
    }
    private static void repartition(RoadGraph.Segment road,List<RoadGraph.Segment> old,List<RoadGraph.Segment> result,CrossSection profile){
        var path=road.ribbon();double begin=0;var a=road.start();
        for(int i=0;i<old.size();i++){
            var part=old.get(i);boolean last=i==old.size()-1;
            double end=last?path.length():Gantries.project(path,part.end().position());
            if(end<=begin+1e-6)throw new IllegalArgumentException("独立转向分段无法投影到重建曲线");
            var b=last?road.end():part.end().moved(path.station(end).center());
            var form=RoadFormSplit.within(road,path,begin,end,a.position());
            result.add(new RoadGraph.Segment(a,b,part.edge().withProfile(profile).withForm(form)));begin=end;a=b;
        }
    }
    private NativeTurn(){}
}
