package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** A ramp's shared entrance follows the host surface, including its transverse component.
 * Only the first continuous mouth from a real socket is eligible; later crossings remain crossings. */
public final class RampMouthSurface {
    // This is the existing socket attachment tolerance, used only to identify
    // the surface to which an explicit mouth is physically fitted. Ordinary
    // deck collision and coplanar clipping retain their much tighter tolerance.
    private static final double SOCKET_SNAP=.04;
    private record Step(RoadGraph.Segment road,boolean forward){}
    private record Origin(RoadGraph.Node socket,List<Step> steps){}
    private record Grade(List<RoadEnvelope.Deck> surface,double leave,double prefix,boolean forward){}
    private static Origin origin(RoadGraph.Segment road,boolean start,Function<UUID,List<RoadGraph.Segment>> near){
        var steps=new ArrayList<Step>();var seen=new HashSet<UUID>();boolean towardStart=start;
        while(seen.size()<256&&seen.add(road.edge().id())){
            steps.add(new Step(road,towardStart));var node=towardStart?road.start():road.end();
            if(node.socket()!=null){Collections.reverse(steps);return new Origin(node,List.copyOf(steps));}
            if(!node.curveCut())return null;var arms=near.apply(node.id());if(arms.size()!=2)return null;
            var current=road;var next=arms.stream().filter(s->!s.edge().id().equals(current.edge().id())&&s.edge().alignment().equals(current.edge().alignment())).findFirst().orElse(null);
            if(next==null)return null;road=next;towardStart=road.end().id().equals(node.id());
        }
        return null;
    }
    private static List<RoadGraph.Segment> family(RoadGraph.Segment host,Function<UUID,List<RoadGraph.Segment>> near){
        var result=new LinkedHashMap<UUID,RoadGraph.Segment>();var pending=new ArrayDeque<RoadGraph.Segment>();pending.add(host);
        while(!pending.isEmpty()&&result.size()<256){var road=pending.removeFirst();if(result.putIfAbsent(road.edge().id(),road)!=null)continue;
            for(var node:List.of(road.start(),road.end())){
                if(node.socket()!=null)continue;var arms=near.apply(node.id());if(arms.size()!=2)continue;
                for(var next:arms)if(next.edge().alignment().equals(host.edge().alignment())&&!result.containsKey(next.edge().id()))pending.addLast(next);
            }
        }
        return List.copyOf(result.values());
    }
    /** First continuous contact with the already selected physical surface,
     * in the direction away from a socket.
     * The station intervals come from clipped triangles rather than fixed-step
     * probes, so even a short gap ends the mouth. A different level of a looping
     * host cannot extend this contact merely by covering the same XZ position. */
    private static double leave(RoadRibbon path,double width,boolean forward,List<RoadEnvelope.Deck> surface){
        return leave(path,RoadEnvelope.decks(path,width,0),forward,surface);
    }
    private static double leave(RoadRibbon path,List<RoadEnvelope.Deck> faces,boolean forward,List<RoadEnvelope.Deck> surface){
        var rows=path.stations();var index=new DeckClipIndex(surface);var local=new ArrayList<RoadEnvelope.Deck>();var ranges=new ArrayList<double[]>();
        for(var face:faces){
            if(face.strip()<1||face.strip()>=rows.size())continue;
            if(Math.abs(face.area())<1e-12)continue;
            var a=rows.get(face.strip()-1);var b=rows.get(face.strip());
            local.clear();index.collect(face.a(),face.b(),face.c(),face.c(),local);
            for(var owner:local){
                if(Math.abs(owner.area())<1e-12)continue;
                var shared=RoadEnvelope.overlap(face,owner);
                if(!RoadEnvelope.hasArea(shared))continue;
                double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
                for(var p:shared){double s=station(p,face,a,b);if(!forward)s=path.length()-s;low=Math.min(low,s);high=Math.max(high,s);}
                ranges.add(new double[]{low,high});
            }
        }
        ranges.sort(Comparator.comparingDouble(range->range[0]));double end=0;
        for(var range:ranges){if(range[0]>end+1e-7)break;end=Math.max(end,range[1]);}
        return end>=path.length()-1e-7?Double.POSITIVE_INFINITY:end;
    }
    private record Vertex(long x,long y,long z){
        Vertex(Point3 p){this(Math.round(p.x()*1e6),Math.round(p.y()*1e6),Math.round(p.z()*1e6));}
    }
    private record SocketEdge(Point3 a,Point3 b){}
    private static boolean onEdge(Point3 p,Point3 a,Point3 b,boolean height){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),square=dx*dx+dz*dz;if(square<1e-16)return false;
        double t=((p.x()-a.x())*dx+(p.z()-a.z())*dz)/square;
        return t>=-1e-8&&t<=1+1e-8&&Math.hypot(p.x()-a.x()-t*dx,p.z()-a.z()-t*dz)<1e-6
                &&(!height||Math.abs(p.y()-a.y()-t*(b.y()-a.y()))<=SOCKET_SNAP);
    }
    /** Intersect both roads first, then follow the connected host surface from
     * the actual socket. Another part of this alignment may return overhead;
     * its disjoint 3D contact patch is not an owner of this mouth or its easing
     * tail. No limit on a legitimate local grade mismatch is introduced. */
    static List<RoadEnvelope.Deck> contactComponent(List<RoadEnvelope.Deck> surface,List<RoadEnvelope.Deck> branch,Point3 socket){
        var index=new DeckClipIndex(branch);var candidates=new ArrayList<RoadEnvelope.Deck>();
        var owners=new ArrayList<RoadEnvelope.Deck>();var links=new ArrayList<Set<Integer>>();
        var vertices=new HashMap<Vertex,List<Integer>>();var seeds=new ArrayDeque<Integer>();
        // An auxiliary lane moves the ramp centre beyond the old pavement.
        // Its inner endpoint cross-section still shares the selected host, so
        // seed that real edge contact rather than requiring centre containment.
        var socketEdges=new LinkedHashSet<SocketEdge>();
        for(var face:branch)for(var edge:List.of(new SocketEdge(face.a(),face.b()),new SocketEdge(face.b(),face.c()),new SocketEdge(face.c(),face.a())))
            if(onEdge(socket,edge.a(),edge.b(),true))socketEdges.add(edge);
        for(var face:surface){
            if(Math.abs(face.area())<1e-12)continue;
            candidates.clear();index.collect(face.a(),face.b(),face.c(),face.c(),candidates);
            for(var other:candidates){
                var shared=RoadEnvelope.overlap(face,other);if(!RoadEnvelope.hasArea(shared))continue;
                int id=owners.size();owners.add(face);links.add(new HashSet<>());
                for(var p:shared){
                    var attached=vertices.computeIfAbsent(new Vertex(p),key->new ArrayList<>());
                    for(int peer:attached){links.get(id).add(peer);links.get(peer).add(id);}attached.add(id);
                }
                if(Math.abs(face.yAt(socket)-socket.y())<=SOCKET_SNAP){
                    double sign=Math.signum(face.area());boolean contains=face.containsXZ(socket);
                    for(int i=0;i<shared.size();i++)if(sign*side(shared.get(i),shared.get((i+1)%shared.size()),socket)<-1e-7){contains=false;break;}
                    if(!contains)for(var p:shared)for(var edge:socketEdges)if(onEdge(p,edge.a(),edge.b(),false)){contains=true;break;}
                    if(contains)seeds.add(id);
                }
            }
        }
        var selected=new LinkedHashSet<RoadEnvelope.Deck>();var seen=new HashSet<Integer>();
        while(!seeds.isEmpty()){
            int id=seeds.removeFirst();if(!seen.add(id))continue;selected.add(owners.get(id));seeds.addAll(links.get(id));
        }
        return List.copyOf(selected);
    }
    private static Grade grade(Origin origin,RoadGraph.Segment current,Function<UUID,List<RoadGraph.Segment>> near,Function<RoadGraph.Segment,RoadRibbon> ribbons){
        return grade(origin,current,near,ribbons,part->RoadEnvelope.decks(ribbons.apply(part),part.edge().profile(),part.edge().clearance()));
    }
    private static Grade grade(Origin origin,RoadGraph.Segment current,Function<UUID,List<RoadGraph.Segment>> near,Function<RoadGraph.Segment,RoadRibbon> ribbons,
            Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surfaces){
        if(origin==null)return null;var socket=origin.socket();RoadGraph.Segment host=null;LaneTapers.Lane lane=null;
        double best=Double.POSITIVE_INFINITY;var anchor=socket.position();
        for(var candidate:near.apply(socket.socket().hostNode()))if(LaneJunctions.attached(socket,candidate)){
            var found=LaneTapers.lanes(candidate.edge().profile()).stream().filter(l->l.id().equals(socket.socket().lane())).findFirst().orElse(null);
            if(found==null)continue;
            // A generated lane is present by name on both sides of a work cut,
            // but may have collapsed to zero width on one side. A map's UUID
            // order must not choose that empty half and discard the actual
            // receiving surface on the other half of the same socket.
            var path=ribbons.apply(candidate);
            for(var face:RoadEnvelope.strip(path,found.center()-found.width()/2,found.center()+found.width()/2,found.height(),0)){
                if(Math.abs(face.area())<1e-10||face.heights(anchor.x()-.01,anchor.z()-.01,anchor.x()+.01,anchor.z()+.01)==null)continue;
                double error=Math.abs(face.yAt(anchor)-anchor.y());
                if(error<=SOCKET_SNAP&&error<best){best=error;host=candidate;lane=found;}
            }
        }
        if(host==null)return null;
        var hosts=family(host,near);
        var target=new LaneJunctions.Target(host,lane,host.start().id().equals(socket.socket().hostNode())?0:1,0,0);
        if(current.edge().freeRamp()==null&&!RampOptions.outer(target)){
            // Freeform contracts already encode lane ownership in explicit host tapers.
            // Their sub-millimetre surface approximation must never be reclassified by
            // the legacy centre-height ownership heuristic below.
            // An inner lane may intentionally become the ascending/descending
            // ramp itself. That is an ownership transfer, not duplicate shared
            // pavement to flatten back onto the host. Read the saved raw route
            // so presentation corrections cannot erase this intent on refresh.
            var route=new ArrayList<RoadGraph.Segment>();for(var step:origin.steps())route.add(step.road());
            boolean arrival=!origin.steps().get(0).forward();if(arrival)Collections.reverse(route);
            if(!LaneTransfers.plan(route,target,arrival,hosts).isEmpty())return null;
        }
        var all=new ArrayList<RoadEnvelope.Deck>();
        for(var part:hosts){
            var surface=surfaces.apply(part);
            // A short work piece can end inside a wide sidewalk. Continue
            // on the recorded receiving lane so grading and clipping use
            // exactly the same motor surface on both sides of that seam.
            if(socket.socket().slowCrossing()){
                String through=SlowCrossings.continuingLane(lane.id(),part.edge().profile(),hosts);
                if(through!=null){
                    var path=ribbons.apply(part);
                    surface=SlowCrossings.atMotorPlane(surface,SlowCrossings.motorPlane(part,path,through,true));
                    // The cycle trough separates the sidewalk from the motor
                    // deck. Continue the ramp grade across that gap without
                    // inserting a second floor or changing cycle clearance.
                    if(!path.cycleSpans().isEmpty()){
                        var reference=new RoadRibbon(path.stations());
                        for(var span:path.cycleSpans())all.addAll(RoadEnvelope.strip(reference,span.left(),span.right(),lane.height(),0));
                    }
                }
            }
            all.addAll(surface);
        }
        var branch=new ArrayList<RoadEnvelope.Deck>();for(var step:origin.steps())branch.addAll(RoadEnvelope.decks(ribbons.apply(step.road()),step.road().edge().profile().width(),0));
        var footprint=contactComponent(all,branch,anchor);if(footprint.isEmpty())return null;
        double prefix=0,leave=Double.POSITIVE_INFINITY;boolean forward=true;
        for(var step:origin.steps()){
            var shape=ribbons.apply(step.road());double length=shape.length(),half=step.road().edge().profile().width()/2;
            if(!Double.isFinite(leave)){
                double local=leave(shape,half*2,step.forward(),footprint);
                if(Double.isFinite(local))leave=prefix+local;
            }
            if(step.road().edge().id().equals(current.edge().id())){forward=step.forward();break;}
            prefix+=length;if(Double.isFinite(leave)&&prefix>leave+10)return null;
        }
        return new Grade(List.copyOf(footprint),leave,prefix,forward);
    }
    private static RoadEnvelope.Deck plane(List<RoadEnvelope.Deck> faces,Point3 point){
        RoadEnvelope.Deck nearest=null;double best=Double.POSITIVE_INFINITY,error=Double.POSITIVE_INFINITY;
        for(var face:faces){
            if(Math.abs(face.area())<1e-10)continue;
            double distance=0;
            if(!face.containsXZ(point)){
                distance=Double.POSITIVE_INFINITY;
                for(var edge:List.of(new Point3[]{face.a(),face.b()},new Point3[]{face.b(),face.c()},new Point3[]{face.c(),face.a()})){
                    var a=edge[0];var b=edge[1];double dx=b.x()-a.x(),dz=b.z()-a.z(),square=dx*dx+dz*dz;
                    double f=square==0?0:Math.max(0,Math.min(1,((point.x()-a.x())*dx+(point.z()-a.z())*dz)/square));
                    distance=Math.min(distance,Math.hypot(point.x()-a.x()-dx*f,point.z()-a.z()-dz*f));
                }
            }
            double dy=Math.abs(face.yAt(point)-point.y()),metric=distance*distance+dy*dy;
            if(metric<best-1e-9||Math.abs(metric-best)<=1e-9&&dy<error){best=metric;error=dy;nearest=face;}
        }
        return nearest;
    }
    public static RoadRibbon apply(RoadRibbon path,RoadGraph.Segment road,Function<UUID,List<RoadGraph.Segment>> near,Function<RoadGraph.Segment,RoadRibbon> ribbons){
        // An ordinary grade drawing retains its authored surface. Its selected
        // host lane is cut by LaneTransfers where the two solids cannot coexist;
        // fitting it to both overlaid host planes would average their elevations.
        var edge=road.edge();if(edge.ordinaryGradeConnection()||!edge.laneConnector()||edge.profile().roadClass()==CrossSection.RoadClass.TURN_LANE||edge.form()!=null||edge.interchange()!=null||edge.toll()!=null)return path;
        var grades=new ArrayList<Grade>();
        for(boolean start:new boolean[]{true,false}){var grade=grade(origin(road,start,near),road,near,ribbons);if(grade!=null)grades.add(grade);}
        if(grades.isEmpty())return path;
        var ticks=new TreeSet<Double>();for(var row:path.stations())ticks.add(row.length());double lo=path.stations().get(0).length(),hi=path.length(),fullLength=road.ribbon().length();
        for(var grade:grades){double limit=Double.isFinite(grade.leave())?grade.leave()+10:grade.prefix()+fullLength;
            for(double d=grade.prefix();d<=Math.min(limit,grade.prefix()+fullLength);d+=.25){double local=grade.forward()?d-grade.prefix():fullLength-(d-grade.prefix());if(local>lo&&local<hi)addTick(ticks,local);}
        }
        var rows=new ArrayList<RoadRibbon.Station>();boolean changed=false;
        for(double meter:ticks){var row=path.station(meter);double cross=row.crossGrade(),height=row.center().y(),weights=0,targetCross=0,targetHeight=0;
            for(var grade:grades){double distance=grade.prefix()+(grade.forward()?meter:fullLength-meter);
                double weight=Double.isFinite(grade.leave())?Math.max(0,Math.min(1,(grade.leave()+10-distance)/8)):1;weight=weight*weight*(3-2*weight);
                if(weight==0)continue;var face=plane(grade.surface(),row.center());if(face==null)continue;
                double y=face.yAt(row.center()),gx=face.yAt(row.center().add(new Point3(1,0,0)))-y,gz=face.yAt(row.center().add(new Point3(0,0,1)))-y;
                double target=gx*row.rightX()+gz*row.rightZ();targetCross+=target*weight;targetHeight+=y*weight;weights+=weight;
            }
            if(weights>0){double weight=Math.min(1,weights);cross+=(targetCross/weights-cross)*weight;height+=(targetHeight/weights-height)*weight;}
            changed|=Math.abs(cross-row.crossGrade())>1e-12||Math.abs(height-row.center().y())>1e-12;
            rows.add(new RoadRibbon.Station(new Point3(row.center().x(),height,row.center().z()),row.rightX(),row.rightZ(),meter,row.widthScale(),row.widening(),cross));
        }
        return changed?new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps()):path;
    }
    private static void addTick(NavigableSet<Double> ticks,double meter){
        double epsilon=64*Math.ulp(Math.max(1,Math.abs(meter)));
        var before=ticks.floor(meter);if(before!=null&&meter-before<=epsilon)return;
        var after=ticks.ceiling(meter);if(after!=null&&after-meter<=epsilon)return;
        ticks.add(meter);
    }
    private static boolean eligible(RoadGraph.Segment road){
        var edge=road.edge();return !edge.ordinaryGradeConnection()&&edge.laneConnector()&&edge.profile().roadClass()!=CrossSection.RoadClass.TURN_LANE&&edge.form()==null&&edge.interchange()==null&&edge.toll()==null;
    }
    private record Partition(List<RoadEnvelope.Deck> shared,List<List<Point3>> remaining,boolean changed){}
    /** Split against the original owner planes once. An intersection can carry
     * nearly repeated vertices; rebuilding half-planes from those tiny edges
     * magnifies coordinate uncertainty and can retain the same area twice. */
    private static Partition partition(RoadEnvelope.Deck source,List<List<Point3>> polygons,RoadEnvelope.Deck owner,
            List<java.util.function.ToDoubleFunction<Point3>> limits){
        if(Math.abs(owner.area())<1e-12||source.contact()!=owner.contact())return new Partition(List.of(),polygons,false);
        var boundaries=new ArrayList<java.util.function.ToDoubleFunction<Point3>>();
        var vertices=List.of(owner.a(),owner.b(),owner.c());double sign=Math.signum(owner.area());
        for(int i=0;i<vertices.size();i++){var a=vertices.get(i);var b=vertices.get((i+1)%vertices.size());boundaries.add(p->sign*clipSide(a,b,p));}
        boundaries.addAll(limits);
        var sharedFaces=new ArrayList<RoadEnvelope.Deck>();var remaining=new ArrayList<List<Point3>>();boolean changed=false;
        for(var polygon:polygons){
            var shared=polygon;var outside=new ArrayList<List<Point3>>();
            for(var boundary:boundaries){
                if(shared.isEmpty())break;
                var piece=clipValues(shared,p->-boundary.applyAsDouble(p));
                if(RoadEnvelope.hasArea(piece))outside.add(piece);
                shared=clipValues(shared,boundary);
            }
            if(!RoadEnvelope.hasArea(shared)){remaining.add(polygon);continue;}
            addTriangles(sharedFaces,shared.stream().map(p->atPlane(p,owner)).toList(),source);
            remaining.addAll(outside);changed=true;
        }
        return new Partition(sharedFaces,remaining,changed);
    }
    private static List<RoadEnvelope.Deck> orderedOwners(RoadEnvelope.Deck source,List<RoadEnvelope.Deck> owners){
        var result=new ArrayList<>(owners);var center=source.a().add(source.b()).add(source.c()).mul(1d/3);
        result.sort(Comparator.comparingDouble(owner->Math.abs(owner.yAt(center)-source.yAt(center))));return result;
    }
    /** Distance from a socket to its first actual contact gap, within this piece. */
    static double firstMouthEnd(RoadRibbon path,double width,boolean forward,List<RoadEnvelope.Deck> surface){
        return leave(path,width,forward,surface);
    }
    /** Retain one partition until every socket has contributed its permission.
     * Re-cutting already triangulated masks can create rounding slivers; both
     * verification and installation triangulate each final polygon only once. */
    static final class Projection {
        private final RoadEnvelope.Deck source;
        private List<List<Point3>> remaining;
        private final List<RoadEnvelope.Deck> projected=new ArrayList<>();
        private boolean changed;
        Projection(RoadEnvelope.Deck source){this.source=source;remaining=List.of(List.of(source.a(),source.b(),source.c()));}
        List<RoadEnvelope.Deck> add(RoadRibbon path,List<RoadEnvelope.Deck> owners,double low,double high){
            var rows=path.stations();if(source.strip()<1||source.strip()>=rows.size()||low>=high)return List.of();
            var a=rows.get(source.strip()-1);var b=rows.get(source.strip());var shared=new ArrayList<RoadEnvelope.Deck>();
            var limits=new ArrayList<java.util.function.ToDoubleFunction<Point3>>();
            if(low>0)limits.add(p->station(p,source,a,b)-low);
            if(high<path.length())limits.add(p->high-station(p,source,a,b));
            for(var owner:orderedOwners(source,owners)){
                var patch=partition(source,remaining,owner,limits);
                shared.addAll(patch.shared());remaining=patch.remaining();changed|=patch.changed();if(remaining.isEmpty())break;
            }
            projected.addAll(shared);return List.copyOf(shared);
        }
        List<RoadEnvelope.Deck> faces(){
            if(!changed)return List.of(source);var result=new ArrayList<>(projected);
            for(var polygon:remaining)addTriangles(result,polygon,source);return List.copyOf(result);
        }
    }
    /** A crossfall per row cannot represent a host's grade seam crossing a ramp
     * triangle diagonally. Partition the actual socket mouth by host triangles;
     * every shared fragment is on its owner's exact plane. Uncovered pavement
     * stays on the ramp plane, and a later return is outside this operation. */
    public static List<RoadEnvelope.Deck> conform(List<RoadEnvelope.Deck> faces,RoadRibbon path,RoadGraph.Segment road,
            Function<UUID,List<RoadGraph.Segment>> near,Function<RoadGraph.Segment,RoadRibbon> ribbons,
            Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surfaces){
        if(!eligible(road))return faces;
        var grades=new ArrayList<Grade>();
        // apply() subdivides a curved mouth and interpolates the section
        // normals. Its final deck triangles therefore do not have exactly
        // the same contact station as the planning ribbon. Clip a free ramp
        // on the actual faces, still ending at the first gap from its socket.
        boolean free=road.edge().freeRamp()!=null;
        Function<RoadGraph.Segment,RoadRibbon> fitted=free?
                part->part.edge().id().equals(road.edge().id())?path:ribbons.apply(part):ribbons;
        for(boolean start:new boolean[]{true,false}){
            var g=grade(origin(road,start,near),road,near,fitted,surfaces);
            if(g==null)continue;
            if(free&&g.leave()>=g.prefix()){
                double local=leave(path,faces,g.forward(),g.surface());
                g=new Grade(g.surface(),g.prefix()+local,g.prefix(),g.forward());
            }
            grades.add(g);
        }
        if(grades.isEmpty())return faces;
        var rows=path.stations();double full=road.ribbon().length();var result=new ArrayList<RoadEnvelope.Deck>();boolean changed=false;
        var indexes=new IdentityHashMap<Grade,DeckClipIndex>();for(var g:grades)indexes.put(g,new DeckClipIndex(g.surface()));
        for(var face:faces){
            if(face.strip()<1||face.strip()>=rows.size()){result.add(face);continue;}
            var a=rows.get(face.strip()-1);var b=rows.get(face.strip());double lo=a.length(),hi=b.length();
            List<List<Point3>> remaining=List.of(List.of(face.a(),face.b(),face.c()));var projected=new ArrayList<RoadEnvelope.Deck>();
            for(var g:grades){
                double distance=g.prefix()+(g.forward()?lo:full-hi);
                if(distance>g.leave()+1e-7)continue;
                var owners=new ArrayList<RoadEnvelope.Deck>();indexes.get(g).collect(face.a(),face.b(),face.c(),face.c(),owners);
                var center=face.a().add(face.b()).add(face.c()).mul(1d/3);
                owners.sort(Comparator.comparingDouble(owner->Math.abs(owner.yAt(center)-face.yAt(center))));
                for(var owner:owners){
                    List<java.util.function.ToDoubleFunction<Point3>> limits=Double.isFinite(g.leave())?List.of(p->{
                        double s=station(p,face,a,b);return g.leave()-g.prefix()-(g.forward()?s:full-s);
                    }):List.of();
                    var patch=partition(face,remaining,owner,limits);
                    projected.addAll(patch.shared());remaining=patch.remaining();changed|=patch.changed();if(remaining.isEmpty())break;
                }
                if(remaining.isEmpty())break;
            }
            result.addAll(projected);for(var polygon:remaining)addTriangles(result,polygon,face);
        }
        return changed?List.copyOf(result):faces;
    }
    /** Rendering starts with one triangle pair per band, while solid decks may
     * merge adjacent level bands. Lift only authorized owner footprints into
     * each exact render triangle's plane; the owner draws the shared surface. */
    public static Map<Integer,List<RoadEnvelope.Deck>> renderMasks(RoadRibbon path,CrossSection profile,
            List<RoadEnvelope.Deck> physical,Map<Integer,List<RoadEnvelope.Deck>> owners){
        if(owners.isEmpty())return owners;
        var result=new HashMap<Integer,List<RoadEnvelope.Deck>>();var rows=path.stations();
        var fragments=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        var ownerIndexes=new HashMap<Integer,DeckClipIndex>();var candidates=new ArrayList<RoadEnvelope.Deck>();
        for(var face:physical){
            var index=ownerIndexes.computeIfAbsent(face.strip(),strip->new DeckClipIndex(owners.getOrDefault(strip,List.of())));
            candidates.clear();index.collect(face.a(),face.b(),face.c(),face.c(),candidates);
            for(var owner:candidates){
                if(!RoadEnvelope.coplanarOverlap(face,owner))continue;
                addTriangles(fragments.computeIfAbsent(face.strip(),k->new ArrayList<>()),RoadEnvelope.overlap(face,owner),face);
            }
        }
        for(var entry:owners.entrySet()){
            int strip=entry.getKey();if(strip<1||strip>=rows.size())continue;
            // Keep the ordinary coplanar masks, including transfer areas already
            // removed from the physical deck. Extra lifted masks are restricted
            // to the exact fragments which a host physically owns.
            var a=rows.get(strip-1);var b=rows.get(strip);var masks=new ArrayList<>(entry.getValue());double left=-profile.width()/2;
            var index=new DeckClipIndex(fragments.getOrDefault(strip,List.of()));
            for(var band:profile.bands()){
                double right=left+band.width(),middle=(left+right)/2;var fa=path.band(a,middle);var fb=path.band(b,middle);var rise=new Point3(0,band.height(),0);
                var al=fa.at(left).add(rise);var ar=fa.at(right).add(rise);var bl=fb.at(left).add(rise);var br=fb.at(right).add(rise);
                for(var face:List.of(new RoadEnvelope.Deck(al,ar,br,0,strip),new RoadEnvelope.Deck(al,br,bl,0,strip))){
                    var local=new ArrayList<RoadEnvelope.Deck>();index.collect(face.a(),face.b(),face.c(),face.c(),local);
                    for(var owner:local){var shared=RoadEnvelope.overlap(face,owner);if(RoadEnvelope.hasArea(shared))addTriangles(masks,shared,face);}
                }
                left=right;
            }
            if(!masks.isEmpty())result.put(strip,List.copyOf(masks));
        }
        return Map.copyOf(result);
    }
    /** Linear station coordinates on each actual ribbon triangle. This also
     * clips a mouth that ends part way through an otherwise much longer strip. */
    private static double station(Point3 p,RoadEnvelope.Deck face,RoadRibbon.Station a,RoadRibbon.Station b){
        double sa=row(face.a(),a,b),sb=row(face.b(),a,b),sc=row(face.c(),a,b);
        double wa=side(face.b(),face.c(),p)/face.area(),wb=side(face.c(),face.a(),p)/face.area();
        return wa*sa+wb*sb+(1-wa-wb)*sc;
    }
    private static double row(Point3 p,RoadRibbon.Station a,RoadRibbon.Station b){
        double first=Math.abs((p.x()-a.center().x())*a.rightZ()-(p.z()-a.center().z())*a.rightX());
        double second=Math.abs((p.x()-b.center().x())*b.rightZ()-(p.z()-b.center().z())*b.rightX());
        return first<=second?a.length():b.length();
    }
    private static double side(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
    /** Classify only clipping half-planes with their local floating-point
     * uncertainty. Repeated intersections of an existing boundary otherwise
     * alternate sides by a few coordinate ulps and manufacture sliver faces.
     * The bound scales with edge lengths and representable coordinates; it is
     * not a clearance tolerance and is not used for station interpolation. */
    private static double clipSide(Point3 a,Point3 b,Point3 p){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),px=p.x()-a.x(),pz=p.z()-a.z();
        double value=dx*pz-dz*px;
        double ex=(Math.ulp(a.x())+Math.ulp(b.x()))/2,ez=(Math.ulp(a.z())+Math.ulp(b.z()))/2;
        double qx=(Math.ulp(a.x())+Math.ulp(p.x()))/2,qz=(Math.ulp(a.z())+Math.ulp(p.z()))/2;
        double error=4*(ex*Math.abs(pz)+ez*Math.abs(px)+qx*Math.abs(dz)+qz*Math.abs(dx))
                +8*Math.ulp(Math.abs(dx*pz)+Math.abs(dz*px));
        return Math.abs(value)<=error?0:value;
    }
    private static boolean sameClippedVertex(Point3 a,Point3 b){
        // A triangle clip can reconstruct one corner through three successive
        // half-planes. Include both endpoints' accumulated rounding intervals.
        double resolution=8*(Math.max(Math.ulp(a.x()),Math.ulp(b.x()))+Math.max(Math.ulp(a.z()),Math.ulp(b.z())));
        return Math.hypot(b.x()-a.x(),b.z()-a.z())<=resolution;
    }
    private static List<Point3> cleanPolygon(List<Point3> polygon){
        if(polygon.size()<2)return polygon;
        var result=new ArrayList<Point3>();
        for(var p:polygon)if(result.isEmpty()||!sameClippedVertex(result.get(result.size()-1),p))result.add(p);
        if(result.size()>1&&sameClippedVertex(result.get(0),result.get(result.size()-1)))result.remove(result.size()-1);
        return result;
    }
    private static List<Point3> clipValues(List<Point3> polygon,java.util.function.ToDoubleFunction<Point3> value){
        if(polygon.isEmpty())return polygon;
        var result=new ArrayList<Point3>();var last=polygon.get(polygon.size()-1);double before=value.applyAsDouble(last);
        for(var p:polygon){double after=value.applyAsDouble(p);
            if((before<0)!=(after<0))result.add(last.mix(p,before/(before-after)));
            if(after>=0)result.add(p);last=p;before=after;
        }
        return cleanPolygon(result);
    }
    private static Point3 atPlane(Point3 p,RoadEnvelope.Deck plane){return new Point3(p.x(),plane.yAt(p),p.z());}
    private static void addTriangles(List<RoadEnvelope.Deck> result,List<Point3> polygon,RoadEnvelope.Deck source){
        polygon=cleanPolygon(polygon);
        for(int i=2;i<polygon.size();i++){
            var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),source.clearance(),source.strip(),source.thickness(),source.plantingSeat(),source.pier(),source.contact());
            if(Math.abs(face.area())>1e-10)result.add(face);
        }
    }
    private RampMouthSurface(){}
}
