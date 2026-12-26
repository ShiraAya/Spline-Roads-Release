package com.sora.splineroads.graph;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Automatic 3.0 exit signs use the same complete ramp mouths as pavement and rail openings. */
public final class InterchangeSigns {
    private record Obstacle(List<RoadEnvelope.Deck> decks,double minX,double maxX,double minZ,double maxZ) {
        static Obstacle of(RoadGraph.Segment road){
            var path=road.ribbon();var profile=road.edge().profile();
            return of(RoadEnvelope.decks(path,profile,road.edge().clearance()));
        }
        static Obstacle of(List<RoadEnvelope.Deck> decks){
            double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=minX,maxZ=maxX;
            for(var deck:decks)for(var p:List.of(deck.a(),deck.b(),deck.c())){
                minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());
            }
            return new Obstacle(decks,minX,maxX,minZ,maxZ);
        }
    }
    private record Placement(RoadGraph.Segment host,Gantries.Gantry sign){}
    private record ExitStation(RampMouths.Alignment route,RoadRibbon.Station station,double distance,List<RampMouths.Alignment> chain){}
    private record Leg(RampMouths.Alignment route,double start,List<RampMouths.Alignment> chain){}

    /** Shared exit stems can end at the nose. Continue through their real outgoing
     * branches instead of extrapolating a post into empty air or omitting the sign. */
    private static List<ExitStation> noseStations(RampMouths.Mouth mouth,RampMouths.Layout layout){
        var result=new ArrayList<ExitStation>();var pending=new ArrayDeque<Leg>();
        pending.add(new Leg(mouth.ramp(),0,List.of(mouth.ramp())));var seen=Collections.newSetFromMap(new IdentityHashMap<RampMouths.Alignment,Boolean>());
        double first=mouth.nose()+1,last=mouth.nose()+48;
        while(!pending.isEmpty()){
            var leg=pending.removeFirst();if(!seen.add(leg.route())||leg.start()>last)continue;
            double end=leg.start()+leg.route().path().length();
            for(double distance=Math.max(first,Math.ceil(leg.start()+.2));distance<=Math.min(last,end-.2);distance+=1)
                result.add(new ExitStation(leg.route(),leg.route().fromEnd(mouth.start(),distance-leg.start()),distance,leg.chain()));
            if(end>=last)continue;
            UUID next=mouth.start()?leg.route().pieces().get(leg.route().pieces().size()-1).end().id():leg.route().pieces().get(0).start().id();
            for(var candidate:layout.alignments())if(candidate.profile().roadClass().connector()
                    &&(mouth.start()?candidate.pieces().get(0).start().id():candidate.pieces().get(candidate.pieces().size()-1).end().id()).equals(next)){
                var chain=new ArrayList<>(leg.chain());chain.add(candidate);pending.add(new Leg(candidate,end,List.copyOf(chain)));
            }
        }
        result.sort(Comparator.comparingDouble(ExitStation::distance));return result;
    }

    /** Geometry may use a nearby opposing connector as a coplanar clipping host.
     * That contact is not a drivable outgoing fork and must not acquire a sign. */
    static boolean outgoing(RampMouths.Mouth mouth){
        var draft=mouth.ramp().pieces().get(0).edge().freeRamp();
        if(draft==null?!mouth.start():mouth.start()==draft.reverseFlow())return false;
        if(draft!=null){
            var endpoint=mouth.start()?mouth.ramp().pieces().get(0).start():mouth.ramp().pieces().get(mouth.ramp().pieces().size()-1).end();
            if(endpoint.socket()!=null)return nativeThroughLane(mouth,endpoint.socket().hostNode());
        }
        var station=mouth.host().path().station(mouth.hostMeter());
        var flow=RampMouths.dot(mouth.direction(),RampMouths.tangent(station))<0?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        return LaneTapers.lanes(mouth.host().profileAt(mouth.hostMeter())).stream().anyMatch(l->l.flow()==flow);
    }
    /** A FORK must have a real straight branch after the socket. The joined
     * ribbon retains the preceding section's seam width, so inspect the actual
     * outgoing work piece, in vehicle travel direction, just beyond the node. */
    private static boolean nativeThroughLane(RampMouths.Mouth mouth,UUID node){
        for(var host:mouth.host().pieces()){
            boolean start=host.start().id().equals(node),end=host.end().id().equals(node);
            if(!start&&!end)continue;
            var path=host.ribbon();double length=path.length();if(length<1e-7)continue;
            var away=RampMouths.tangent(path.station(start?0:length)).mul(start?1:-1);
            if(RampMouths.dot(mouth.direction(),away)<=0)continue;
            var flow=start?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            double inset=Math.min(1e-4,length/2);
            var after=path.station(start?inset:length-inset);
            if(LaneTapers.activeLanes(host.edge().profile(),after).stream().anyMatch(l->l.flow()==flow))return true;
        }
        return false;
    }

    /** Called after final template fitting. Repeating it keeps IDs and authored text and never duplicates a frame. */
    public static InterchangeLayout.Plan decorate(InterchangeLayout.Plan plan){
        var layout=RampMouths.layout(plan.roads());
        var mouths=layout.mouths().stream().filter(InterchangeSigns::outgoing)
            .filter(m->m.ramp().pieces().get(0).edge().interchange()!=null)
            .sorted(Comparator.comparingInt(m->m.ramp().pieces().get(0).edge().interchange().order())).toList();
        if(mouths.isEmpty())return plan;
        var automatic=new HashSet<UUID>();var prior=new HashMap<UUID,Gantries.Gantry>();
        for(var road:plan.roads()){
            var piece=road.edge().interchange();
            if(piece!=null&&road.edge().profile().roadClass().connector())automatic.add(id(piece));
            if(piece!=null&&!road.edge().laneConnector()){
                automatic.add(advanceId(piece,false));automatic.add(advanceId(piece,true));
            }
            for(var sign:road.edge().gantries())prior.put(sign.id(),sign);
        }
        var obstacles=plan.roads().stream().map(Obstacle::of).toList();
        var existingPavement=new DeckClipIndex(obstacles.stream().flatMap(o->o.decks().stream()).toList());
        var additions=new HashMap<UUID,List<Gantries.Gantry>>();var occupied=new ArrayList<Point3>();
        for(var road:plan.roads())for(var sign:road.edge().gantries())if(!automatic.contains(sign.id()))occupied.add(sign.anchor());
        var generated=new HashSet<UUID>();
        for(var mouth:mouths){
            var piece=mouth.ramp().pieces().get(0).edge().interchange();
            var signId=id(piece);if(!generated.add(signId))continue;
            var placement=place(mouth,layout,signId,obstacles,occupied,existingPavement,new SignPavement.NoseSurvey());
            if(placement==null)continue; // A fitted, obstructed approach must not receive a sign inside another deck.
            var sign=placement.sign();var previous=prior.get(signId);
            if(previous!=null&&previous.kind()==Gantries.Kind.FORK)sign=retainContent(sign,previous);
            additions.computeIfAbsent(placement.host().edge().id(),k->new ArrayList<>()).add(sign);
            occupied.add(sign.anchor());
        }
        advanceSigns(layout,mouths,prior,obstacles,occupied,additions);
        var roads=new ArrayList<RoadGraph.Segment>();
        for(var road:plan.roads()){
            var signs=new ArrayList<Gantries.Gantry>();
            for(var sign:road.edge().gantries())if(!automatic.contains(sign.id()))signs.add(sign);
            signs.addAll(additions.getOrDefault(road.edge().id(),List.of()));
            roads.add(signs.equals(road.edge().gantries())?road:new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs)));
        }
        return new InterchangeLayout.Plan(List.copyOf(roads),plan.ports());
    }
    private static UUID advanceId(InterchangeLayout.Piece main,boolean reverse){
        return UUID.nameUUIDFromBytes(("sr3:interchange-advance:"+main.group()+":"+main.order()+":"+reverse).getBytes(StandardCharsets.UTF_8));
    }
    /** One diagram per incoming carriageway. The first branching point sets
     * the available lead-in. Other exits, including those on a shared stem,
     * belong on this diagram even if no individual fork post will fit. */
    private static void advanceSigns(RampMouths.Layout layout,List<RampMouths.Mouth> exits,
            Map<UUID,Gantries.Gantry> prior,List<Obstacle> obstacles,List<Point3> occupied,
            Map<UUID,List<Gantries.Gantry>> additions){
        boolean highway=layout.alignments().stream().filter(a->!a.laneConnector())
            .allMatch(a->a.profile().roadClass()==CrossSection.RoadClass.HIGHWAY);
        for(var host:layout.alignments()){
            var edge=host.pieces().get(0).edge();var main=edge.interchange();
            if(main==null||host.laneConnector())continue;
            for(boolean reverse:new boolean[]{false,true}){
                double length=host.path().length(),first=Double.POSITIVE_INFINITY;
                var starters=new ArrayList<RampMouths.Alignment>();
                int side=0;
                for(var mouth:exits)if(mouth.host()==host){
                    var tangent=RampMouths.tangent(mouth.hostAt(0));
                    if((RampMouths.dot(mouth.direction(),tangent)<0)!=reverse)continue;
                    double station=reverse?length-mouth.hostMeter():mouth.hostMeter();
                    if(station<first){first=station;side=mouth.side()*(reverse?-1:1);}
                    starters.add(mouth.ramp());
                }
                // T/Y stem ends in two ramp lanes rather than a continuing
                // alignment. Its split is an end face, not a lateral mouth.
                boolean terminal=!reverse&&InterchangeLayout.terminalTransition(edge)!=null;
                if(terminal){
                    var end=host.fromEnd(false,0);
                    for(var arm:layout.alignments())if(arm.laneConnector()
                            &&arm.fromEnd(true,0).center().distance(end.center())<6
                            &&RampMouths.dot(RampMouths.tangent(arm.fromEnd(true,0)),RampMouths.tangent(end))>.9)
                        starters.add(arm);
                    first=Math.min(first,length);
                }
                if(starters.isEmpty()||first<5)continue;
                var inbound=RampMouths.tangent(host.fromEnd(!reverse,first)).mul(reverse?-1:1);
                var routes=diagram(layout,exits,starters,inbound,side,terminal);
                if(routes.stream().noneMatch(b->b.side()!=0))continue;
                var id=advanceId(main,reverse);
                var words=new LinkedHashMap<String,GuideSigns.Legend>();
                for(var route:routes){
                    String label=route.side()==0?"直行":route.side()<0?"左转":"右转";
                    words.put(route.id(),GuideSigns.Legend.EMPTY.with(GuideSigns.Field.MAIN,label));
                }
                // Many authored approaches have only 30 m before the taper.
                // Stay inside the road and quote the actual distance to it.
                for(double lead=Math.min(100,first-3);lead>=2;lead-=2){
                    double at=reverse?length-first+lead:first-lead;
                    var road=host.owner(at);var row=host.path().station(at);var center=row.center();
                    if(occupied.stream().anyMatch(p->p.distance(center)<6))continue;
                    var flow=reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
                    if(LaneTapers.lanes(road.edge().profile()).stream().noneMatch(l->l.flow()==flow))continue;
                    words.put(GuideSigns.HEADER,GuideSigns.Legend.EMPTY.with(GuideSigns.Field.EXIT,highway?"JCT":"IC")
                            .with(GuideSigns.Field.DISTANCE,Math.round(lead)+" m"));
                    double norm=Math.hypot(row.rightX(),row.rightZ());
                    var sign=new Gantries.Gantry(id,center,Math.max(5.5,road.edge().clearance()+.65),
                            Gantries.Kind.JUNCTION,reverse,"","",256).withRoutes(routes).withLegends(words)
                            .withPost(center,new Gantries.ForkPost(row.rightX()/norm,row.rightZ()/norm,false));
                    if(!clear(sign,road,obstacles))continue;
                    var previous=prior.get(id);
                    if(previous!=null)sign=retainContent(sign,previous);
                    additions.computeIfAbsent(road.edge().id(),key->new ArrayList<>()).add(sign);
                    occupied.add(center);break;
                }
            }
        }
    }
    private static List<GuideSigns.Branch> diagram(RampMouths.Layout layout,List<RampMouths.Mouth> exits,
            List<RampMouths.Alignment> starters,Point3 inbound,int side,boolean terminal){
        var routes=new ArrayList<GuideSigns.Branch>();
        if(!terminal)routes.add(GuideSigns.THROUGH);
        var seen=Collections.newSetFromMap(new IdentityHashMap<RampMouths.Alignment,Boolean>());
        var pending=new ArrayDeque<>(starters);
        while(!pending.isEmpty()){
            var arm=pending.removeFirst();
            if(!seen.add(arm))continue;
            var piece=arm.pieces().get(0).edge().interchange();
            if(piece==null||InterchangeLayout.weavingSide(arm.profile())!=0)continue;
            // A second movement may depart from an intermediate ramp station
            // or a common end node. Do not count the shared stem as a turn.
            for(var exit:exits)if(exit.host()==arm)pending.add(exit.ramp());
            UUID end=arm.pieces().get(arm.pieces().size()-1).end().id();
            for(var next:layout.alignments())if(next.laneConnector()&&next.pieces().get(0).start().id().equals(end))
                pending.add(next);
            if(piece.name().startsWith("共用汇"))continue;
            var out=RampMouths.tangent(arm.fromEnd(false,0));
            double turn=inbound.x()*out.z()-inbound.z()*out.x();
            int direction=Math.abs(turn)<.12?side:turn<0?-1:1;
            if(direction==0)continue;
            var form=piece.name().endsWith(" 环绕")?GuideSigns.Form.LOOP:
                piece.name().contains("非定向")?GuideSigns.Form.INDIRECT:GuideSigns.Form.DIRECT;
            routes.add(new GuideSigns.Branch(routeKey("turn:",arm),direction,form,""));
        }
        return routes;
    }
    /** Stable ownership makes generated nose signs part of the ramp's edit/undo/delete transaction. */
    public static UUID freeRampSignId(UUID alignment){
        return UUID.nameUUIDFromBytes(("sr3:free-ramp-exit:"+alignment).getBytes(StandardCharsets.UTF_8));
    }
    public static List<RoadGraph.Segment> decorateFreeRamps(Collection<RoadGraph.Segment> source,UUID alignment){
        return decorateFreeRamps(source,alignment,null);
    }
    public static List<RoadGraph.Segment> decorateFreeRamps(Collection<RoadGraph.Segment> source,UUID alignment,Gantries.Gantry previous){
        var roads=List.copyOf(source);var automatic=freeRampSignId(alignment);
        var ramp=roads.stream().filter(r->r.edge().alignment().equals(alignment)&&r.edge().freeRamp()!=null).findFirst().orElse(null);
        if(ramp==null)return roads;
        var draft=ramp.edge().freeRamp();var terminal=draft.reverseFlow()?draft.endTerminal():draft.startTerminal();
        if(terminal.kind()!=TerminalKind.LANE_TAPER&&terminal.kind()!=TerminalKind.RAMP_FORK)return roads;
        var hosts=new HashSet<UUID>();hosts.add(alignment);
        if(terminal.hostAlignmentId()!=null)hosts.add(terminal.hostAlignmentId());
        var group=roads.stream().filter(r->hosts.contains(r.edge().alignment())).toList();
        var layout=RampMouths.layout(group);
        var mouths=layout.mouths().stream().filter(m->m.ramp().pieces().get(0).edge().alignment().equals(alignment)&&outgoing(m)).toList();
        if(mouths.isEmpty())return withoutGeneratedSign(roads,automatic);
        // Survey only geometry near this nose. A remote road must not make every drag rebuild its deck.
        double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
        for(var mouth:mouths)for(double d:List.of(0d,mouth.nose(),mouth.nose()+48)){
            var p=mouth.rampAt(d).center();minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());
        }
        var nearby=new ArrayList<RoadGraph.Segment>();var occupied=new ArrayList<Point3>();
        for(var road:roads){
            if(near(road,minX-32,minZ-32,maxX+32,maxZ+32))nearby.add(road);
            for(var sign:road.edge().gantries())if(sign.id().equals(automatic)){if(previous==null)previous=sign;}else occupied.add(sign.anchor());
        }
        var obstacles=nativeObstacles(roads,nearby);
        var pavement=new DeckClipIndex(obstacles.stream().flatMap(o->o.decks().stream()).toList());
        Placement placement=null;
        for(var mouth:mouths){placement=place(mouth,layout,automatic,obstacles,occupied,pavement,null);if(placement!=null)break;}
        var result=new ArrayList<RoadGraph.Segment>();
        for(var road:roads){
            var signs=new ArrayList<Gantries.Gantry>();
            for(var sign:road.edge().gantries())if(!sign.id().equals(automatic))signs.add(sign);
            if(placement!=null&&road.edge().id().equals(placement.host().edge().id())){
                var sign=placement.sign();if(previous!=null&&previous.kind()==Gantries.Kind.FORK)sign=retainContent(sign,previous);signs.add(sign);
            }
            result.add(signs.equals(road.edge().gantries())?road:new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs)));
        }
        return List.copyOf(result);
    }
    /** Work cuts resample native road edges after the automatic sign was surveyed.
     * Trim only its existing slab against that final pavement; the saved frame,
     * text and owner stay fixed. An unsafe frame is left for normal validation. */
    public static List<RoadGraph.Segment> conformFreeRampPavement(List<RoadGraph.Segment> changed,Collection<RoadGraph.Segment> source){
        var roads=List.copyOf(source);var automatic=new HashSet<UUID>();
        for(var road:roads)if(road.edge().freeRamp()!=null)automatic.add(freeRampSignId(road.edge().alignment()));
        if(automatic.isEmpty())return changed;
        var result=new ArrayList<RoadGraph.Segment>();
        for(var road:changed){
            var signs=new ArrayList<Gantries.Gantry>();
            for(var sign:road.edge().gantries()){
                var fitted=sign;var post=sign.post();
                if(automatic.contains(sign.id())&&sign.kind()==Gantries.Kind.FORK&&post!=null&&!post.hidden()&&!post.pavement().isEmpty()){
                    var points=Gantries.frameParts(sign,road.ribbon(),road.edge().profile(),false).stream().flatMap(p->p.top().stream()).toList();
                    if(!points.isEmpty()){
                        double minX=points.stream().mapToDouble(Point3::x).min().orElseThrow(),maxX=points.stream().mapToDouble(Point3::x).max().orElseThrow();
                        double minZ=points.stream().mapToDouble(Point3::z).min().orElseThrow(),maxZ=points.stream().mapToDouble(Point3::z).max().orElseThrow();
                        var nearby=roads.stream().filter(r->near(r,minX,minZ,maxX,maxZ)).toList();var obstacles=nativeObstacles(roads,nearby);
                        // Most work cuts leave the slab unchanged. This also keeps
                        // repeated preparation of the same geometry exactly stable.
                        if(!clear(sign,road,obstacles)){
                            var pavement=new DeckClipIndex(obstacles.stream().flatMap(o->o.decks().stream()).toList());
                            int rotation=sign.pose().rotation();var origin=sign.anchor().add(sign.pose().offset());
                            var faces=rotation==0?post.pavement():post.pavement().stream().map(f->new Gantries.PadFace(
                                    FacilityTransform.rotateVector(f.a(),rotation),FacilityTransform.rotateVector(f.b(),rotation),FacilityTransform.rotateVector(f.c(),rotation))).toList();
                            faces=SignPavement.uncovered(faces,origin,pavement);
                            if(rotation!=0)faces=faces.stream().map(f->new Gantries.PadFace(unrotate(f.a(),rotation),unrotate(f.b(),rotation),unrotate(f.c(),rotation))).toList();
                            if(!faces.isEmpty()&&faces.size()<=512&&SignPavement.supports(faces,sign.anchor(),post.rightX(),post.rightZ())){
                                var candidate=sign.withPost(sign.anchor(),new Gantries.ForkPost(post.rightX(),post.rightZ(),post.hidden(),faces));
                                if(clear(candidate,road,obstacles))fitted=candidate;
                            }
                        }
                    }
                }
                signs.add(fitted);
            }
            result.add(signs.equals(road.edge().gantries())?road:new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs)));
        }
        return List.copyOf(result);
    }
    private static Point3 unrotate(Point3 point,int rotation){
        var back=FacilityTransform.rotateVector(point,-rotation);var axis=FacilityTransform.rotateVector(new Point3(1,0,0),rotation);
        double norm=axis.x()*axis.x()+axis.z()*axis.z();return new Point3(back.x()/norm,back.y(),back.z()/norm);
    }
    private static List<RoadGraph.Segment> withoutGeneratedSign(List<RoadGraph.Segment> roads,UUID automatic){
        var result=new ArrayList<RoadGraph.Segment>();
        for(var road:roads){
            var signs=road.edge().gantries().stream().filter(g->!g.id().equals(automatic)).toList();
            result.add(signs.equals(road.edge().gantries())?road:new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(signs)));
        }
        return List.copyOf(result);
    }
    /** Socket mouths are resampled and fitted to their host before validation.
     * Their exact edges can differ from the raw ribbon even in XZ. Use that
     * finished pavement both to clip the nose slab and to clear the sign frame. */
    private static List<Obstacle> nativeObstacles(List<RoadGraph.Segment> roads,List<RoadGraph.Segment> nearby){
        var incidents=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:roads)for(var node:List.of(road.start(),road.end()))
            incidents.computeIfAbsent(node.id(),k->new ArrayList<>()).add(road);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> near=node->incidents.getOrDefault(node,List.of());
        var ribbons=new HashMap<UUID,RoadRibbon>();
        java.util.function.Function<RoadGraph.Segment,RoadRibbon> ribbon=road->ribbons.computeIfAbsent(road.edge().id(),id->road.ribbon());
        var decks=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        java.util.function.Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surface=road->decks.computeIfAbsent(road.edge().id(),
            id->RoadEnvelope.decks(ribbon.apply(road),road.edge().profile(),road.edge().clearance()));
        var result=new ArrayList<Obstacle>();
        for(var road:nearby){
            var path=RampMouthSurface.apply(ribbon.apply(road),road,near,ribbon);
            var fitted=RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance());
            result.add(Obstacle.of(RampMouthSurface.conform(fitted,path,road,near,ribbon,surface)));
        }
        return List.copyOf(result);
    }
    private static boolean near(RoadGraph.Segment road,double minX,double minZ,double maxX,double maxZ){
        var curve=road.curve();var points=List.of(curve.start(),curve.out(),curve.in(),curve.end());
        double margin=road.edge().profile().width()+8;
        return points.stream().mapToDouble(Point3::x).max().orElseThrow()+margin>=minX
                &&points.stream().mapToDouble(Point3::x).min().orElseThrow()-margin<=maxX
                &&points.stream().mapToDouble(Point3::z).max().orElseThrow()+margin>=minZ
                &&points.stream().mapToDouble(Point3::z).min().orElseThrow()-margin<=maxZ;
    }
    /** Rebuilding a current FORK keeps the player's edits while updating its generated placement. */
    private static Gantries.Gantry retainContent(Gantries.Gantry shape,Gantries.Gantry previous){
        var legends=new LinkedHashMap<String,GuideSigns.Legend>(shape.legends());legends.putAll(previous.legends());
        var result=SignText.content(shape,previous.text(),previous.secondary(),previous.lanes(),legends).withPose(previous.pose());
        return Gantries.hidden(previous)?Gantries.visibility(result,true):result;
    }
    static UUID id(InterchangeLayout.Piece piece){
        return UUID.nameUUIDFromBytes(("sr3:interchange-exit:"+piece.group()+":"+piece.order()).getBytes(StandardCharsets.UTF_8));
    }
    private static Placement place(RampMouths.Mouth mouth,RampMouths.Layout layout,UUID id,List<Obstacle> obstacles,List<Point3> occupied,DeckClipIndex existingPavement,SignPavement.NoseSurvey survey){
        var host=mouth.host();var ramp=mouth.ramp();
        int direction=RampMouths.dot(mouth.direction(),RampMouths.tangent(host.path().station(mouth.hostMeter())))<0?-1:1;
        int side=mouth.side()*direction;
        String branchId=routeKey("exit:",ramp);
        var alternatives=new ArrayList<Placement>();
        // This is the confirmation sign at the physical nose, not an advance gantry.
        // Keep the normal edge placement when it fits, then use the actual gap.
        // A shallow split can fit the full pedestal centrally while leaving too
        // little space on one side of a fixed 0.32 m edge offset.
        for(var candidate:noseStations(mouth,layout)){
            var rampStation=candidate.station();var main=RampMouths.project(host.path(),rampStation.center()).station();
            var road=host.owner(Math.max(0,Math.min(host.path().length(),main.length())));
            var flow=direction>0?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var lanes=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.flow()==flow).toList();
            if(lanes.isEmpty())continue;
            var outer=lanes.stream().max(Comparator.comparingDouble(l->mouth.side()*l.center())).orElseThrow();
            double half=candidate.route().profile().width()/2;
            var a=rampStation.at(-half);var b=rampStation.at(half);
            int rampSide=RampMouths.project(host.path(),a).distance()<RampMouths.project(host.path(),b).distance()?-1:1;
            var edge=rampSide<0?a:b;
            var feet=footCandidates(mouth,rampStation,edge,rampSide);
            var origin=feet.get(0);
            var branch=new GuideSigns.Branch(branchId,side,form(mouth),outer.id());
            var routes=new ArrayList<GuideSigns.Branch>();routes.add(branch);
            // A ramp fork has two destinations. The continuing ramp must have its own
            // separately editable panel rather than disappearing behind an exit-only sign.
            if(host.profile().roadClass().connector())routes.add(new GuideSigns.Branch(
                routeKey("continue:",host),-side,GuideSigns.Form.DIRECT,outer.id()));
            var legends=new LinkedHashMap<String,GuideSigns.Legend>();
            for(var route:routes)legends.put(route.id(),GuideSigns.Legend.EMPTY);
            var approach=host.path().station(mouth.hostMeter());
            var surveyed=SignPavement.uncovered(SignPavement.survey(mouth,candidate.chain(),candidate.distance(),origin,survey),origin,existingPavement);
            if(surveyed.isEmpty()||surveyed.size()>512)continue;
            // The plate can overhang the departing ramp, whose requested
            // headroom may be greater than the mainline's inherited value.
            double clearance=Math.max(road.edge().clearance(),candidate.route().pieces().stream().mapToDouble(r->r.edge().clearance()).max().orElse(0));
            for(var foot:feet){
                var shift=origin.sub(foot);
                var pavement=shift.distance(new Point3(0,0,0))<1e-10?surveyed:surveyed.stream()
                    .map(f->new Gantries.PadFace(f.a().add(shift),f.b().add(shift),f.c().add(shift))).toList();
                if(!SignPavement.supports(pavement,foot,direction*approach.rightX(),direction*approach.rightZ()))continue;
                var sign=new Gantries.Gantry(id,foot,Math.max(5.5,clearance+.65),
                        Gantries.Kind.FORK,false,"","",256)
                    .withRoutes(routes).withLegends(legends)
                    .withPost(foot,new Gantries.ForkPost(direction*approach.rightX(),direction*approach.rightZ(),false,pavement));
                if(occupied.stream().anyMatch(p->Math.abs(p.y()-sign.anchor().y())<2&&Math.hypot(p.x()-sign.anchor().x(),p.z()-sign.anchor().z())<5))continue;
                if(foot==origin){if(clear(sign,road,obstacles))return new Placement(road,sign);}
                else alternatives.add(new Placement(road,sign));
            }
        }
        // Preserve any normal legal edge position before using a central seat.
        // The failed stations' measured slabs are reused; do not survey twice.
        for(var alternative:alternatives)if(clear(alternative.sign(),alternative.host(),obstacles))return alternative;
        return null;
    }
    private static List<Point3> footCandidates(RampMouths.Mouth mouth,RoadRibbon.Station row,Point3 edge,int side){
        // Apply a physical metre offset after the lateral map. Station.at ignores
        // widthScale when a nonuniform widening map is present.
        double n=Math.hypot(row.rightX(),row.rightZ());
        var result=new ArrayList<Point3>();
        result.add(edge.add(new Point3(row.rightX(),row.crossGrade(),row.rightZ()).mul(side*.32/n)));
        var hostEdge=SignPavement.nearestHostEdge(mouth,edge);
        for(double fraction:new double[]{.5,.35,.65}){
            var foot=edge.mix(hostEdge,fraction);
            if(result.stream().noneMatch(p->p.distance(foot)<1e-7))result.add(foot);
        }
        return List.copyOf(result);
    }
    private static boolean clear(Gantries.Gantry sign,RoadGraph.Segment road,List<Obstacle> obstacles){
        var parts=Gantries.frameParts(sign,road.ribbon(),road.edge().profile(),false);
        double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=minX,maxZ=maxX;
        var solids=new ArrayList<RoadEnvelope.Deck>();
        for(var part:parts){
            solids.addAll(part.collision());
            for(var p:part.top()){
                minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());
            }
        }
        for(var obstacle:obstacles){
            if(obstacle.maxX()<minX||obstacle.minX()>maxX||obstacle.maxZ()<minZ||obstacle.minZ()>maxZ)continue;
            for(var deck:obstacle.decks())for(var solid:solids)if(RoadEnvelope.check(solid,deck)!=null)return false;
        }
        return true;
    }
    private static String routeKey(String prefix,RampMouths.Alignment route){
        var edge=route.pieces().get(0).edge();
        return prefix+(edge.interchange()==null?edge.alignment():edge.interchange().order());
    }
    private static GuideSigns.Form form(RampMouths.Mouth mouth){
        double winding=0;var rows=mouth.ramp().path().stations();
        for(int i=1;i<rows.size();i++){
            var a=RampMouths.tangent(rows.get(i-1));var b=RampMouths.tangent(rows.get(i));
            winding+=Math.atan2(a.x()*b.z()-a.z()*b.x(),a.x()*b.x()+a.z()*b.z());
        }
        return Math.abs(winding)>Math.PI?GuideSigns.Form.LOOP:GuideSigns.Form.DIRECT;
    }
    private InterchangeSigns(){}
}
