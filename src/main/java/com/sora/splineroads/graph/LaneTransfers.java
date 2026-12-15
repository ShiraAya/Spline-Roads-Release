package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** A selected lane can become an ascending or descending ramp. The saved
 * socket and curve are the ownership record; only their first continuous
 * projected contact with that lane is transferred.  Other lanes are never masks. */
public final class LaneTransfers {
    private record Host(RoadGraph.Segment road,LaneTapers.Lane lane,RoadRibbon path,double from,double to,double prefix) {}
    private record Result(Map<UUID,List<RoadEnvelope.Deck>> masks,double length) {
        private static final Result EMPTY=new Result(Map.of(),0);
    }

    public static Map<UUID,List<RoadEnvelope.Deck>> plan(List<RoadGraph.Segment> route,LaneJunctions.Target target,
                                                        boolean arrival,Collection<RoadGraph.Segment> hosts) {
        return compute(route,target,arrival,hosts,RoadGraph.Segment::ribbon).masks();
    }

    /** Positive distance along the host's travel direction (backwards for an arrival). */
    public static double approachLength(LaneJunctions.Target target,List<RoadGraph.Segment> route,
                                        Collection<RoadGraph.Segment> hosts,boolean departure) {
        return compute(route,target,!departure,hosts,RoadGraph.Segment::ribbon).length();
    }

    /** Selected-lane centre points, ordered away from the socket in the required
     * travel direction. Work seams and the exact requested final station survive. */
    public static List<Point3> guide(LaneJunctions.Target target,boolean arrival,
                                     Collection<RoadGraph.Segment> hosts,double length) {
        if(target==null||!Double.isFinite(length)||length<=0)return List.of();
        var points=new ArrayList<Point3>();
        for(var host:chain(target,arrival,hosts,RoadGraph.Segment::ribbon)){
            double remaining=length-host.prefix();if(remaining<=1e-8)break;
            double run=Math.min(Math.abs(host.to()-host.from()),remaining),sign=Math.signum(host.to()-host.from());
            var ticks=new TreeSet<Double>();ticks.add(0d);ticks.add(run);
            for(double d=1;d<run;d+=1)ticks.add(d);
            for(var row:host.path().stations()){
                double d=(row.length()-host.from())*sign;if(d>0&&d<run)ticks.add(d);
            }
            for(double d:ticks){
                var p=host.path().station(host.from()+sign*d).at(host.lane().center()).add(new Point3(0,host.lane().height(),0));
                if(points.isEmpty()||points.get(points.size()-1).distance(p)>1e-8)points.add(p);
            }
            if(run>=remaining-1e-8)break;
        }
        return List.copyOf(points);
    }

    /** The same polygon subtraction is used by routing, committed decks and rendering. */
    public static List<RoadEnvelope.Deck> clip(List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> masks) {
        if(masks.isEmpty()||faces.isEmpty())return faces;
        var index=new DeckClipIndex(masks);var nearby=new ArrayList<RoadEnvelope.Deck>();
        var result=new ArrayList<RoadEnvelope.Deck>();boolean changed=false;
        for(var face:faces){
            nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
            var cut=LaneJunctions.clip(face,nearby);changed|=cut.size()!=1||cut.get(0)!=face;result.addAll(cut);
        }
        return changed?List.copyOf(result):faces;
    }

    /** The saved native surface can contain real holes and moved band edges.
     * Rebuilding it from an uncut profile strip would fill those holes. */
    public static List<RoadEnvelope.Deck> originalDecks(RoadGraph.Segment road,RoadRibbon path){
        var edge=road.edge();var form=edge.surfaceForm();
        return form==null||!form.classic()&&form.faces().isEmpty()?RoadEnvelope.decks(path,edge.profile(),edge.clearance())
                :form.decks(road.start().position(),edge.clearance(),path,edge.profile());
    }

    /** Apply the same physical ownership to saved deck and paint triangles.
     * Other levels, walls, equipment and existing holes retain their geometry. */
    public static List<RoadForm.Face> formFaces(RoadForm form,Point3 origin,Collection<RoadEnvelope.Deck> masks){
        if(masks.isEmpty())return CurveGuidance.keepCenterFaces(form.faces());
        var index=new DeckClipIndex(List.copyOf(new LinkedHashSet<>(masks)));var nearby=new ArrayList<RoadEnvelope.Deck>();
        var result=new ArrayList<RoadForm.Face>();boolean changed=false;
        for(var face:form.faces()){
            boolean paving=face.layer()==RoadForm.Layer.DECK||face.layer()==RoadForm.Layer.WALK||face.layer()==RoadForm.Layer.PAINT
                    ||face.layer()==RoadForm.Layer.BUS_PAVEMENT||face.layer()==RoadForm.Layer.CYCLE_PAVEMENT;
            if(!paving){result.add(face);continue;}
            var deck=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
            if(Math.abs(deck.area())<1e-10){result.add(face);continue;}
            nearby.clear();index.collect(deck.a(),deck.b(),deck.c(),deck.c(),nearby);
            var cuts=new ArrayList<RoadEnvelope.Deck>();
            for(var cut:nearby){
                var overlap=RoadEnvelope.overlap(deck,cut);
                if(RoadEnvelope.hasArea(overlap)&&overlap.stream().allMatch(p->Math.abs(deck.yAt(p)-cut.yAt(p))<=.05)){
                    // Paint sits just above its deck. Preserve that lift while
                    // subtracting the same footprint on the paint's own plane.
                    var a=new Point3(cut.a().x(),deck.yAt(cut.a()),cut.a().z());
                    var b=new Point3(cut.b().x(),deck.yAt(cut.b()),cut.b().z());
                    var c=new Point3(cut.c().x(),deck.yAt(cut.c()),cut.c().z());
                    cuts.add(new RoadEnvelope.Deck(a,b,c,0,0));
                }
            }
            var clipped=LaneJunctions.clip(deck,cuts);
            if(clipped.size()==1&&clipped.get(0)==deck){result.add(face);continue;}
            changed=true;for(var part:clipped)result.add(new RoadForm.Face(part.a().sub(origin),part.b().sub(origin),part.c().sub(origin),
                    face.color(),face.layer(),face.solidDepth(),face.material()));
        }
        return CurveGuidance.keepCenterFaces(changed?List.copyOf(result):form.faces());
    }

    private static Result compute(List<RoadGraph.Segment> route,LaneJunctions.Target target,boolean arrival,
                                  Collection<RoadGraph.Segment> supplied,Function<RoadGraph.Segment,RoadRibbon> ribbons) {
        boolean ordinary=!route.isEmpty()&&route.get(0).edge().ordinaryGradeConnection();
        if(target==null||route.isEmpty()||RampOptions.outer(target)&&!ordinary)return Result.EMPTY;
        // The freeform planner owns lane additions/removals through TerminalKind and
        // LaneTapers. Re-inferring ownership from an approximate centre height would
        // misclassify a two-lane auxiliary mouth whose socket lies on a lane boundary.
        if(route.stream().anyMatch(road->road.edge().freeRamp()!=null))return Result.EMPTY;
        if(ordinary?!ordinaryHost(target.host()):target.host().edge().form()!=null||target.host().edge().interchange()!=null)return Result.EMPTY;
        var hosts=ordinary?ordinaryHosts(target,supplied,ribbons):chain(target,arrival,supplied,ribbons);if(hosts.isEmpty())return Result.EMPTY;
        var source=new ArrayList<RoadEnvelope.Deck>();var owners=new IdentityHashMap<RoadEnvelope.Deck,Host>();
        for(var host:hosts){
            if(Math.abs(host.to()-host.from())<1e-7)continue;
            var lane=host.lane();var path=host.path().trim(Math.min(host.from(),host.to()),Math.max(host.from(),host.to()));
            for(var face:ordinary?ordinaryFaces(host,path,target.side()):RoadEnvelope.strip(path,lane.center()-lane.width()/2,lane.center()+lane.width()/2,lane.height(),host.road().edge().clearance())){
                source.add(face);owners.put(face,host);
            }
        }
        var index=new DeckClipIndex(source);var nearby=new ArrayList<RoadEnvelope.Deck>();
        var result=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();boolean graded=false,started=false;double extent=0;
        outer:for(int step=0;step<route.size();step++){
            var road=route.get(arrival?route.size()-1-step:step);var path=ribbons.apply(road);
            var strips=new HashMap<Integer,List<RoadEnvelope.Deck>>();
            for(var face:RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance()))
                strips.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(face);
            int count=path.stations().size()-1;
            for(int k=0;k<count;k++){
                int strip=arrival?count-k:k+1;boolean touches=false;
                var center=path.stations().get(strip-1).center().mix(path.stations().get(strip).center(),.5);
                for(var ramp:strips.getOrDefault(strip,List.of())){
                    nearby.clear();index.collect(ramp.a(),ramp.b(),ramp.c(),ramp.c(),nearby);
                    for(var face:nearby){
                        var polygon=RoadEnvelope.overlap(face,ramp);if(!RoadEnvelope.hasArea(polygon))continue;
                        touches=true;var host=owners.get(face);
                        if(ordinary){
                            polygon=interference(polygon,face,ramp);
                            if(!RoadEnvelope.hasArea(polygon))continue;
                        }
                        // A raw route has not received the host's crossfall yet.
                        // Its transverse corner error must not turn an ordinary
                        // coplanar mouth into an ownership transfer.
                        graded|=Math.abs(center.y()-face.yAt(center))>1e-4;
                        for(var point:polygon){
                            double meter=stationXZ(host.path(),point);
                            extent=Math.max(extent,host.prefix()+Math.max(0,Math.signum(host.to()-host.from())*(meter-host.from())));
                        }
                        var masks=result.computeIfAbsent(host.road().edge().id(),id->new ArrayList<>());
                        for(int i=2;i<polygon.size();i++){
                            var mask=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
                            if(Math.abs(mask.area())>1e-10)masks.add(mask);
                        }
                    }
                }
                if(!touches){if(started)break outer;return Result.EMPTY;}started=true;
            }
        }
        if(!graded)return Result.EMPTY;
        var immutable=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();result.forEach((id,faces)->immutable.put(id,List.copyOf(faces)));
        return new Result(Map.copyOf(immutable),extent);
    }

    /** An angled endpoint cap can cross the host's work seam by a fraction of
     * its width. Use both physical halves of this one connected host family;
     * the first continuous ramp footprint, not a graph seam, bounds the cut. */
    private static List<Host> ordinaryHosts(LaneJunctions.Target target,Collection<RoadGraph.Segment> supplied,
            Function<RoadGraph.Segment,RoadRibbon> ribbons){
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:supplied)roads.put(road.edge().id(),road);roads.put(target.host().edge().id(),target.host());
        var result=new ArrayList<Host>();
        for(var road:roads.values()){
            if(!road.edge().alignment().equals(target.host().edge().alignment())||!ordinaryHost(road))continue;
            var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(target.lane().id())).findFirst().orElse(null);
            if(lane==null)continue;var path=ribbons.apply(road);result.add(new Host(road,lane,path,0,path.length(),0));
        }
        return List.copyOf(result);
    }
    private static boolean ordinaryHost(RoadGraph.Segment road){
        var edge=road.edge();var form=edge.form();var piece=edge.interchange();
        return !edge.profile().roadClass().connector()&&edge.toll()==null&&edge.rail().sources().isEmpty()
                &&(form==null||form.kind()==RoadForm.Kind.ACCESS_HOST||form.kind()==RoadForm.Kind.SLIP_HOST)
                &&(piece==null||!piece.junctionFill()&&InterchangeLayout.mainRoadId(piece.style(),piece.name())!=null);
    }
    /** Only the selected physical lane and immediately adjoining outer
     * shoulders are transferable. Neighbouring motor, cycle, walking and
     * planting bands retain their full pavement and clearance reservations. */
    private static List<RoadEnvelope.Deck> ordinaryFaces(Host host,RoadRibbon path,int pickedSide){
        var profile=host.road().edge().profile();var bands=profile.bands();int selected=-1;
        for(int i=0;i<bands.size();i++)if(bands.get(i).id().equals(host.lane().id()))selected=i;
        if(selected<0)return List.of();
        int side=pickedSide!=0?pickedSide:host.lane().center()<0?-1:1;
        var allowed=new HashSet<Integer>();allowed.add(selected);
        for(int i=selected+side;i>=0&&i<bands.size();i+=side){
            var shoulder=bands.get(i);
            if(shoulder.kind()!=CrossSection.Kind.SHOULDER||Math.abs(shoulder.height()-host.lane().height())>1e-6
                    ||shoulder.direction()!=CrossSection.Flow.NONE&&shoulder.direction()!=host.lane().flow())break;allowed.add(i);
        }
        var faces=new ArrayList<RoadEnvelope.Deck>();double left=-profile.width()/2;
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);double right=left+band.width();
            if(allowed.contains(i))faces.addAll(RoadEnvelope.strip(path,left,right,band.height(),host.road().edge().clearance()));left=right;
        }
        if(host.road().edge().form()==null||host.road().edge().surfaceForm().faces().isEmpty())return List.copyOf(faces);
        // Station.at maps every band boundary through the surveyed width and
        // lateral map. Intersect that band footprint with actual saved deck
        // triangles; its nominal strip is never substituted for the real road.
        var index=new DeckClipIndex(faces);var nearby=new ArrayList<RoadEnvelope.Deck>();var actual=new ArrayList<RoadEnvelope.Deck>();
        for(var face:originalDecks(host.road(),host.path())){
            nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
            for(var strip:nearby){
                var polygon=RoadEnvelope.overlap(face,strip);if(!RoadEnvelope.hasArea(polygon))continue;
                for(int i=2;i<polygon.size();i++){
                    var part=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
                    if(Math.abs(part.area())>1e-10)actual.add(part);
                }
            }
        }
        return List.copyOf(actual);
    }
    /** Retain pavement where it is already vertically clear. The two affine
     * half-planes bound the actual solid/clearance overlap of these triangles;
     * no entire-lane or entire-route collision exception is introduced. */
    private static List<Point3> interference(List<Point3> polygon,RoadEnvelope.Deck host,RoadEnvelope.Deck ramp){
        var below=clipHeight(polygon,p->host.clearance()+ramp.thickness()+1e-7-ramp.yAt(p)+host.yAt(p));
        return clipHeight(below,p->ramp.clearance()+host.thickness()+1e-7+ramp.yAt(p)-host.yAt(p));
    }
    private static List<Point3> clipHeight(List<Point3> polygon,java.util.function.ToDoubleFunction<Point3> value){
        if(polygon.isEmpty())return polygon;var result=new ArrayList<Point3>();
        var a=polygon.get(polygon.size()-1);double da=value.applyAsDouble(a);
        for(var b:polygon){
            double db=value.applyAsDouble(b);if((da<0)!=(db<0))result.add(a.mix(b,da/(da-db)));
            if(db>=0)result.add(b);a=b;da=db;
        }
        return result;
    }

    private static List<Host> chain(LaneJunctions.Target target,boolean arrival,Collection<RoadGraph.Segment> supplied,
                                    Function<RoadGraph.Segment,RoadRibbon> ribbons) {
        var byId=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var road:supplied)byId.put(road.edge().id(),road);byId.put(target.host().edge().id(),target.host());
        var incident=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:byId.values())for(var node:List.of(road.start(),road.end()))incident.computeIfAbsent(node.id(),id->new ArrayList<>()).add(road);
        var result=new ArrayList<Host>();var road=target.host();var lane=target.lane();var path=ribbons.apply(road);
        double from=road.edge().interchange()==null?stationXZ(path,road.curve().at(target.parameter())):target.parameter()*path.length(),prefix=0;
        boolean forward=(lane.flow()==CrossSection.Flow.FORWARD)!=arrival;var seen=new HashSet<UUID>();
        while(seen.size()<256&&seen.add(road.edge().id())){
            double to=forward?path.length():path.stations().get(0).length();result.add(new Host(road,lane,path,from,to,prefix));prefix+=Math.abs(to-from);
            var node=forward?road.end():road.start();var arms=incident.getOrDefault(node.id(),List.of());if(arms.size()!=2)break;
            var current=road;var next=arms.stream().filter(s->!s.edge().id().equals(current.edge().id())&&s.edge().alignment().equals(current.edge().alignment())).findFirst().orElse(null);
            if(next==null||next.edge().form()!=null||next.edge().interchange()!=null||next.edge().toll()!=null)break;
            var selected=LaneTapers.lanes(next.edge().profile()).stream().filter(l->l.id().equals(target.lane().id())).findFirst().orElse(null);if(selected==null)break;
            forward=next.start().id().equals(node.id());road=next;lane=selected;path=ribbons.apply(road);from=forward?path.stations().get(0).length():path.length();
        }
        return result;
    }

    private static double stationXZ(RoadRibbon path,Point3 p) {
        double best=Double.POSITIVE_INFINITY,meter=path.stations().get(0).length();var rows=path.stations();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);double dx=b.center().x()-a.center().x(),dz=b.center().z()-a.center().z(),square=dx*dx+dz*dz;
            double t=square<1e-16?0:Math.max(0,Math.min(1,((p.x()-a.center().x())*dx+(p.z()-a.center().z())*dz)/square));
            double ex=p.x()-a.center().x()-t*dx,ez=p.z()-a.center().z()-t*dz,error=ex*ex+ez*ez;
            if(error<best){best=error;meter=a.length()+(b.length()-a.length())*t;}
        }
        return meter;
    }

    /** Recreate masks solely from saved sockets and continuous work pieces. */
    public static Map<UUID,List<RoadEnvelope.Deck>> connected(RoadGraph.Segment seed,
            Function<UUID,List<RoadGraph.Segment>> incident,Function<UUID,List<RoadGraph.Segment>> attached,
            Function<RoadGraph.Segment,RoadRibbon> ribbons) {
        var family=new LinkedHashMap<UUID,RoadGraph.Segment>();var pending=new ArrayDeque<RoadGraph.Segment>();pending.add(seed);
        while(!pending.isEmpty()&&family.size()<256){
            var road=pending.removeFirst();if(family.putIfAbsent(road.edge().id(),road)!=null)continue;
            for(var node:List.of(road.start(),road.end())){
                if(node.socket()!=null)continue;var arms=incident.apply(node.id());if(arms.size()!=2)continue;
                for(var peer:arms)if(peer.edge().alignment().equals(seed.edge().alignment())&&!family.containsKey(peer.edge().id()))pending.addLast(peer);
            }
        }
        var handled=new HashSet<UUID>();var result=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var host:family.values())for(var node:List.of(host.start(),host.end()))for(var branch:attached.apply(node.id())){
            for(var socket:List.of(branch.start(),branch.end())){
                if(socket.socket()==null||!socket.socket().hostNode().equals(node.id())||!LaneJunctions.attached(socket,host)||handled.contains(socket.id()))continue;
                if(!branch.edge().laneConnector()||branch.edge().profile().roadClass()==CrossSection.RoadClass.TURN_LANE||branch.edge().form()!=null||branch.edge().interchange()!=null)continue;
                var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(socket.socket().lane())).findFirst().orElse(null);if(lane==null)continue;
                boolean arrival=branch.end().id().equals(socket.id());
                boolean ordinary=branch.edge().ordinaryGradeConnection();
                if(!ordinary&&host.start().id().equals(node.id())!=((lane.flow()==CrossSection.Flow.FORWARD)!=arrival))continue;
                var target=new LaneJunctions.Target(host,lane,host.start().id().equals(node.id())?0:1,0,socket.socket().side());if(RampOptions.outer(target)&&!ordinary)continue;
                handled.add(socket.id());
                var route=route(branch,socket,incident);var masks=compute(route,target,arrival,family.values(),ribbons).masks();
                masks.forEach((id,faces)->result.computeIfAbsent(id,k->new ArrayList<>()).addAll(faces));
            }
        }
        var immutable=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();result.forEach((id,faces)->immutable.put(id,List.copyOf(faces)));return Map.copyOf(immutable);
    }

    private static List<RoadGraph.Segment> route(RoadGraph.Segment first,RoadGraph.Node socket,Function<UUID,List<RoadGraph.Segment>> incident) {
        boolean arrival=first.end().id().equals(socket.id());var result=new ArrayList<RoadGraph.Segment>();var seen=new HashSet<UUID>();var road=first;var entry=socket;
        while(seen.size()<256&&seen.add(road.edge().id())){
            result.add(road);var exit=road.start().id().equals(entry.id())?road.end():road.start();if(exit.socket()!=null)break;
            var arms=incident.apply(exit.id());if(arms.size()!=2)break;var current=road;
            var next=arms.stream().filter(s->!s.edge().id().equals(current.edge().id())&&s.edge().alignment().equals(first.edge().alignment())).findFirst().orElse(null);
            if(next==null)break;entry=exit;road=next;
        }
        if(arrival)Collections.reverse(result);return List.copyOf(result);
    }

    private LaneTransfers(){}
}
