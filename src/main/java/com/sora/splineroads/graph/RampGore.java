package com.sora.splineroads.graph;

import java.util.*;

/** 3.0 merge paint is measured from real motor bands and clipped to the actual paved union. */
public final class RampGore {
    private static final double STEP=.5, BORDER=.18;
    // Paint-only masks have no pavement strip. Distinguish the measured ramp
    // outline from ordinary gore fill when cutting an interpolated edge line.
    static final int OWN_OUTLINE=-2;
    private record Vertex(Point3 point,double stripe){}
    private static final class PaintCell {
        final List<Point3> polygon;final double minX,minY,minZ,maxX,maxY,maxZ;
        PaintCell(List<Point3> polygon){
            this.polygon=polygon;double x=Double.POSITIVE_INFINITY,y=x,z=x,xx=Double.NEGATIVE_INFINITY,yy=xx,zz=xx;
            for(var p:polygon){x=Math.min(x,p.x());y=Math.min(y,p.y());z=Math.min(z,p.z());xx=Math.max(xx,p.x());yy=Math.max(yy,p.y());zz=Math.max(zz,p.z());}
            minX=x;minY=y;minZ=z;maxX=xx;maxY=yy;maxZ=zz;
        }
        boolean touches(PaintCell other){return minX<other.maxX-1e-9&&maxX>other.minX+1e-9&&minZ<other.maxZ-1e-9&&maxZ>other.minZ+1e-9&&minY-other.maxY<=.36&&other.minY-maxY<=.36;}
    }
    private record Row(Point3 left,Point3 right,double along){
        Point3 middle(){return left.mix(right,.5);}
    }
    private record Surface(RoadEnvelope.Deck face,RampMouths.Alignment road){
        // The same face object is indexed in several cells. Value hashing would recursively
        // hash every station, work piece and saved surface of its entire alignment per query.
        @Override public boolean equals(Object other){return this==other;}
        @Override public int hashCode(){return System.identityHashCode(this);}
    }
    private static final class Grid<T> {
        final Map<Long,List<T>> cells=new HashMap<>();
        private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
        void add(T item,Point3... points){
            double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
            for(var p:points){minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());}
            for(int x=(int)Math.floor(minX/8);x<=(int)Math.floor(maxX/8);x++)for(int z=(int)Math.floor(minZ/8);z<=(int)Math.floor(maxZ/8);z++)
                cells.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(item);
        }
        Set<T> near(Point3... points){
            double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
            for(var p:points){minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());}
            var result=new LinkedHashSet<T>();
            for(int x=(int)Math.floor(minX/8);x<=(int)Math.floor(maxX/8);x++)for(int z=(int)Math.floor(minZ/8);z<=(int)Math.floor(maxZ/8);z++)
                result.addAll(cells.getOrDefault(key(x,z),List.of()));
            return result;
        }
    }
    /** Read-only saved triangles occupy rectangles of 8 m cells. Visit a face at the first
     * cell shared with the query, in the same cell and insertion order as Grid.near. */
    private static void collectSaved(Grid<RoadEnvelope.Deck> grid,RoadEnvelope.Deck query,List<RoadEnvelope.Deck> result){
        result.clear();
        int x0=firstCell(query.a().x(),query.b().x(),query.c().x()),z0=firstCell(query.a().z(),query.b().z(),query.c().z());
        int x1=lastCell(query.a().x(),query.b().x(),query.c().x()),z1=lastCell(query.a().z(),query.b().z(),query.c().z());
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            var bucket=grid.cells.get(Grid.key(x,z));
            if(bucket==null)continue;
            for(var face:bucket){
                if(x!=x0&&x!=firstCell(face.a().x(),face.b().x(),face.c().x()))continue;
                if(z!=z0&&z!=firstCell(face.a().z(),face.b().z(),face.c().z()))continue;
                result.add(face);
            }
        }
    }
    private static int firstCell(double a,double b,double c){return (int)Math.floor(Math.min(a,Math.min(b,c))/8);}
    private static int lastCell(double a,double b,double c){return (int)Math.floor(Math.max(a,Math.max(b,c))/8);}

    public static final class Layout {
        private record PaintSite(UUID ramp,UUID host,boolean start,int side,double opening,double nose,boolean sharedLane,boolean emergencyShoulder,
                                 List<Point3> outline,List<RoadGraph.Segment> owners,List<RoadEnvelope.Deck> pavement){}
        private final RampMouths.Layout geometry;
        private final Map<UUID,RampMouths.Alignment> roads=new HashMap<>();
        private final Map<UUID,List<RoadFixtures.Part>> parts=new HashMap<>();
        private final Map<UUID,List<RoadEnvelope.Deck>> masks=new HashMap<>();
        private final Grid<Surface> pavement=new Grid<>();
        private final Map<RampMouths.Alignment,Set<UUID>> hostGroups=new IdentityHashMap<>();
        private final Grid<Surface> motorPavement=new Grid<>();
        private final Grid<Surface> slowPavement=new Grid<>();
        private final Grid<Surface> nativeMotor=new Grid<>();
        private Grid<RoadEnvelope.Deck> closed=new Grid<>();
        private Map<RoadEnvelope.Deck,UUID> closedOwners=new IdentityHashMap<>();
        private final Grid<PaintCell> painted=new Grid<>();
        private final List<PaintSite> paintSites;
        public Layout(Collection<RoadGraph.Segment> source){this(RampMouths.layout(source),null);}
        public Layout(Collection<RoadGraph.Segment> source,Layout previous){this(RampMouths.layout(source),previous);}
        public Layout(RampMouths.Layout geometry){this(geometry,null);}
        private Layout(RampMouths.Layout geometry,Layout previous){
            this.geometry=geometry;
            for(var alignment:geometry.alignments()){
                for(var piece:alignment.pieces()){
                    roads.put(piece.edge().id(),alignment);
                    var form=piece.edge().form();
                    if(form!=null&&form.kind()==RoadForm.Kind.ACCESS_HOST)
                        hostGroups.computeIfAbsent(alignment,k->new HashSet<>()).add(form.group());
                }
                boolean surveyed=alignment.pieces().stream().allMatch(p->p.edge().surfaceForm()!=null&&!p.edge().surfaceForm().faces().isEmpty());
                if(surveyed)for(var piece:alignment.pieces())for(var face:piece.edge().surfaceForm().faces())if(face.layer()==RoadForm.Layer.DECK){
                    var origin=piece.start().position();var a=origin.add(face.a());var b=origin.add(face.b());var c=origin.add(face.c());
                    var deck=new RoadEnvelope.Deck(a,b,c,0,-1);
                    if(Math.abs(deck.area())>1e-9)pavement.add(new Surface(deck,alignment),a,b,c);
                }
                var rows=alignment.path().stations();double half=alignment.profile().width()/2;
                for(int i=1;i<rows.size();i++){
                    var a=rows.get(i-1);var b=rows.get(i);
                    var al=a.at(-half);var ar=a.at(half);var bl=b.at(-half);var br=b.at(half);
                    if(!surveyed)addSurface(pavement,alignment,al,ar,br,bl);
                }
                indexMotorPavement(alignment);
                if(alignment.pieces().get(0).edge().interchange()==null&&alignment.laneConnector())
                    indexNativeMotor(alignment);
            }
            boolean interchange=geometry.alignments().stream().allMatch(a->a.pieces().stream().allMatch(p->p.edge().interchange()!=null));
            paintSites=interchange?paintSites():List.of();
            // Chunk subscriptions often extend a main road far away from every real
            // nose. Rebuild the rail/pavement index, but reuse paint when its measured
            // outlines, local supporting triangles and owning work pieces are identical.
            boolean reuse=interchange&&previous!=null&&paintSites.equals(previous.paintSites)&&roads.keySet().containsAll(previous.parts.keySet());
            if(reuse){closed=previous.closed;closedOwners=previous.closedOwners;parts.putAll(previous.parts);}
            else for(var mouth:geometry.mouths())paint(mouth);
            for(var run:geometry.alignments())if(accessLink(run))access(run);
            for(var run:geometry.alignments())if(!accessLink(run)&&run.pieces().get(0).edge().interchange()==null&&run.terminal(true)&&run.terminal(false)&&run.laneConnector()&&run.profile().roadClass()!=CrossSection.RoadClass.TURN_LANE&&InterchangeLayout.weavingSide(run.profile())==0
                    &&geometry.mouths().stream().noneMatch(m->m.ramp()==run))parallel(run);
            parts.replaceAll((key,value)->List.copyOf(value));
        }
        private List<PaintSite> paintSites(){
            var result=new ArrayList<PaintSite>();
            for(var mouth:geometry.mouths()){
                var outline=new ArrayList<Point3>();outline.add(mouth.direction());
                var row=mouth.hostAt(0);outline.add(new Point3(row.rightX(),0,row.rightZ()));
                double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
                for(double d=-18;d<=mouth.nose()+5.000001;d+=STEP){
                    for(var p:List.of(hostEdge(mouth,d),innerEdge(mouth,d),outerEdge(mouth,d))){
                        outline.add(p);minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());
                    }
                }
                var owners=new ArrayList<RoadGraph.Segment>();var ramp=mouth.ramp();
                double from=mouth.start()?-18:ramp.path().length()-mouth.nose()-5,to=mouth.start()?mouth.nose()+5:ramp.path().length()+18;
                for(int i=0;i<ramp.pieces().size();i++){
                    var piece=ramp.pieces().get(i);double first=ramp.offsets().get(i),last=first+piece.ribbon().length();
                    if(last>=from-1e-7&&first<=to+1e-7)owners.add(piece);
                }
                var support=pavement.near(new Point3(minX-2,0,minZ-2),new Point3(maxX+2,0,maxZ+2)).stream().map(Surface::face).toList();
                result.add(new PaintSite(ramp.pieces().get(0).edge().alignment(),mouth.host().pieces().get(0).edge().alignment(),mouth.start(),mouth.side(),mouth.opening(),mouth.nose(),sharedConnectorLane(mouth),RampMouths.emergencyShoulder(mouth),
                        List.copyOf(outline),List.copyOf(owners),support));
            }
            return List.copyOf(result);
        }
        public RampMouths.Layout geometry(){return geometry;}
        public List<RoadFixtures.Part> parts(UUID id){return parts.getOrDefault(id,List.of());}
        /** Shared lanes already paint their own dashed inner line. The collector
         * deck starts at the host motor edge and only covers the outer half of
         * a stripe centred on that edge. Mask the whole stripe on the host only,
         * clipped to this work piece and the actually loaded collector span.
         * Keep these masks local to this layout even when nose paint is reused. */
        private void weavingMasks(RoadGraph.Segment main,Set<RoadEnvelope.Deck> result){
            if(main.edge().interchange()==null||main.edge().laneConnector())return;
            var path=main.ribbon();
            for(var lane:geometry.alignments()){
                int inner=InterchangeLayout.weavingSide(lane.profile());
                if(inner==0||!InterchangeLayout.same(main.edge(),lane.pieces().get(0).edge()))continue;
                double offset=inner*lane.profile().width()/2;
                double start=RampMouths.project(path,lane.fromEnd(true,0).at(offset)).station().length();
                double end=RampMouths.project(path,lane.fromEnd(false,0).at(offset)).station().length();
                double from=Math.min(start,end),to=Math.max(start,end);
                if(to-from<1e-6)continue;
                var rows=path.stations();
                for(int i=1;i<rows.size();i++){
                    double lo=Math.max(from,rows.get(i-1).length()),hi=Math.min(to,rows.get(i).length());
                    if(hi-lo<1e-6)continue;
                    var mid=path.station((lo+hi)/2);
                    var shared=RampMouths.project(lane.path(),mid.center()).station();
                    if(Math.abs(RampMouths.dot(RampMouths.tangent(mid),RampMouths.tangent(shared)))<.94)continue;
                    int side=RampMouths.dot(shared.center().sub(mid.center()),new Point3(mid.rightX(),0,mid.rightZ()))<0?-1:1;
                    double edge=RampMouths.motorPaintEdge(main.edge().profile(),side);
                    var hostPoint=mid.at(edge);var inside=shared.at(offset);
                    // The painted centre on a narrow shoulder is inset by 20 cm.
                    if(Math.abs(inside.y()-hostPoint.y())>.12||inside.distance(hostPoint)>.55)continue;
                    var a=path.station(lo);var b=path.station(hi);
                    result.addAll(triangles(List.of(a.at(edge-.26),a.at(edge+.26),b.at(edge+.26),b.at(edge-.26))));
                }
            }
        }
        public List<RoadEnvelope.Deck> masks(UUID id){
            return masks.computeIfAbsent(id,key->{
                var run=roads.get(id);if(run==null)return List.of();
                var piece=run.pieces().stream().filter(s->s.edge().id().equals(id)).findFirst().orElseThrow();
                var result=new LinkedHashSet<RoadEnvelope.Deck>();double half=piece.edge().profile().width()/2;
                weavingMasks(piece,result);
                var rows=piece.ribbon().stations();
                for(int i=1;i<rows.size();i++)for(var face:closed.near(rows.get(i-1).at(-half),rows.get(i-1).at(half),rows.get(i).at(-half),rows.get(i).at(half))){
                    var owner=closedOwners.get(face);
                    if(owner==null)result.add(face);
                    else if(owner.equals(piece.edge().alignment()))
                        result.add(piece.edge().profile().roadClass()==CrossSection.RoadClass.RAMP
                                ?new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,OWN_OUTLINE):face);
                }
                var draft=piece.edge().freeRamp();
                boolean continuation=draft!=null&&(draft.startTerminal().snapNodeId()!=null||draft.endTerminal().snapNodeId()!=null);
                if(continuation||piece.edge().interchange()!=null&&(piece.edge().interchange().diamondRamp()||run.pieces().stream()
                        .anyMatch(s->s.start().socket()!=null&&s.start().socket().side()==0||s.end().socket()!=null&&s.end().socket().side()==0))){
                    // Only the ramp's own outlines stop where its guardrails open onto the
                    // lower carriageway. The neighbouring lane dividers have a different owner.
                    for(int i=1;i<rows.size();i++)for(int side:new int[]{-1,1}){
                        var a=rows.get(i-1);var b=rows.get(i);
                        var edgeA=a.at(side*half);var edgeB=b.at(side*half);
                        var innerA=edgeA.add(new Point3(-side*a.rightX()*.44,0,-side*a.rightZ()*.44));
                        var innerB=edgeB.add(new Point3(-side*b.rightX()*.44,0,-side*b.rightZ()*.44));
                        for(var hit:railCuts(run,innerA,innerB,edgeA,edgeB,true)){
                            var p=edgeA.mix(edgeB,hit[0]);var q=edgeA.mix(edgeB,hit[1]);
                            result.addAll(triangles(List.of(p,q,innerA.mix(innerB,hit[1]),innerA.mix(innerB,hit[0]))));
                        }
                    }
                }
                return List.copyOf(result);
            });
        }
        public List<RoadEnvelope.Deck> uncovered(RoadEnvelope.Deck face){
            List<RoadEnvelope.Deck> remaining=List.of(face);
            for(var cut:closed.near(face.a(),face.b(),face.c())){
                var next=new ArrayList<RoadEnvelope.Deck>();
                for(var piece:remaining){
                    var shared=RoadEnvelope.overlap(piece,cut);
                    if(!RoadEnvelope.hasArea(shared)){next.add(piece);continue;}
                    // A grade-split mouth can meet a flat host within millimetres. Test the
                    // actual overlap, not all vertices of the much larger original paint face.
                    var heights=shared.stream().map(p->new Vertex(on(piece,p),piece.yAt(p)-cut.yAt(p))).toList();
                    var local=clip(clip(heights,-.04,true),.04,false);
                    if(local.size()<3){next.add(piece);continue;}
                    List<RoadEnvelope.Deck> visible=List.of(piece);
                    for(var plane:triangles(local.stream().map(Vertex::point).toList())){
                        var after=new ArrayList<RoadEnvelope.Deck>();
                        for(var part:visible)after.addAll(RoadEnvelope.subtract(part,plane));
                        visible=after;
                    }
                    next.addAll(visible);
                }
                remaining=next;if(remaining.isEmpty())break;
            }
            return remaining;
        }
        /** A join in the middle of one path has one surveyed frame. Never
         * continue a rail from a different branch, socket or width step. */
        public Streetscape.RailClip railClip(UUID id){
            var run=roads.get(id);
            if(run==null)return (a,b,e,f)->List.of(new LaneJunctions.Line(a,b));
            var road=run.pieces().stream().filter(r->r.edge().id().equals(id)).findFirst().orElseThrow();
            int piece=run.pieces().indexOf(road);
            double offset=run.offsets().get(piece);
            return new Streetscape.RailClip(){
                public List<LaneJunctions.Line> exposed(Point3 a,Point3 b,Point3 e,Point3 f){return rails(id,a,b,e,f);}
                public double phase(double fallback){return run.pieces().get(0).edge().paintPhase()+offset;}
                final Set<Point3> sharedPosts=new HashSet<>();
                public boolean ownsPost(Point3 foot){return sharedPosts.stream().noneMatch(p->p.distance(foot)<.03);}
                public Point3 stitch(Point3 foot,Point3 edge){
                    // A cut at the intersection of two exposed outlines needs a
                    // common inset vertex. A height cut or a real opening has no
                    // matching outside edge and keeps its own beam end.
                    var visited=Collections.newSetFromMap(new IdentityHashMap<RampMouths.Alignment,Boolean>());
                    for(var surface:pavement.near(edge)){
                        var other=surface.road();if(other==run||!visited.add(other))continue;
                        var projected=RampMouths.project(other.path(),edge);
                        int side=projected.lateral()<0?-1:1;
                        var station=projected.station();
                        var boundary=station.at(side*other.profile().width()/2);
                        if(boundary.distance(edge)>.35)continue;
                        // On a bend, the centreline projection and the actual
                        // outside chord intersect at different stations.
                        var match=SignPavement.nearestEdge(other,side,edge);
                        station=other.station(match.meter());boundary=match.point();
                        if(Math.abs(boundary.y()-edge.y())>.06||Math.hypot(boundary.x()-edge.x(),boundary.z()-edge.z())>.03)continue;
                        var peer=other.owner(station.length());var peerEdge=peer.edge();
                        boolean raised=peerEdge.structure()==RoadGraph.Structure.ELEVATED||peerEdge.supports().raised(other.localMeter(station.length()),side);
                        boolean freeway=peerEdge.profile().roadClass()==CrossSection.RoadClass.HIGHWAY;
                        if(!raised&&!freeway&&peerEdge.profile().roadClass()!=CrossSection.RoadClass.RAMP)continue;
                        double inset=(raised?freeway?.31:.21:.15)/Math.hypot(station.rightX(),station.rightZ());
                        var q=boundary.sub(new Point3(station.rightX(),0,station.rightZ()).mul(side*inset));
                        var shared=foot.distance(q)<.02?foot:foot.mix(q,.5);
                        // A ramp terminal supplies its end post. Away from
                        // the terminal the through rail owns the support, even
                        // when the overlap ends exactly at a sample boundary.
                        boolean ours=road.edge().freeRamp()!=null,theirs=peerEdge.freeRamp()!=null;
                        boolean keep=supplies(road.edge(),peerEdge);
                        if(ours!=theirs){
                            var branch=ours?run:other;
                            double at=ours?RampMouths.project(run.path(),edge).station().length():match.meter();
                            keep=ours==(Math.min(at,branch.path().length()-at)<.03);
                        }
                        if(!keep&&!(freeway&&raised))sharedPosts.add(shared);
                        return shared;
                    }
                    return foot;
                }
                public RoadRibbon.Station joint(boolean start,int side){
                    int other=piece+(start?-1:1);
                    if(other<0||other>=run.pieces().size())return null;
                    var peer=run.pieces().get(other);
                    var at=run.path().station(run.offsets().get(start?piece:other));
                    if(!peer.edge().profile().equals(road.edge().profile())){
                        var here=road.ribbon();var there=peer.ribbon();
                        var r=here.station(start?0:here.length());var p=there.station(start?there.length():0);
                        if(r.at(side*road.edge().profile().width()/2).distance(p.at(side*peer.edge().profile().width()/2))<1e-5)return r;
                        return null;
                    }
                    return at;
                }
            };
        }
        /** Exact exposed intervals; hatching does not remove the outside guardrail. */
        public List<LaneJunctions.Line> rails(UUID id,Point3 a,Point3 b,Point3 edgeA,Point3 edgeB){
            var ours=roads.get(id);if(ours==null)return List.of(new LaneJunctions.Line(a,b));
            var cuts=railCuts(ours,a,b,edgeA,edgeB,false);
            cuts.sort(Comparator.comparingDouble(v->v[0]));double from=0;var result=new ArrayList<LaneJunctions.Line>();
            for(var cut:cuts){if(cut[0]>from+1e-7)result.add(new LaneJunctions.Line(a.mix(b,from),a.mix(b,cut[0])));from=Math.max(from,cut[1]);}
            if(from<1-1e-7)result.add(new LaneJunctions.Line(a.mix(b,from),b));
            return result;
        }
        private List<double[]> railCuts(RampMouths.Alignment ours,Point3 a,Point3 b,Point3 edgeA,Point3 edgeB,boolean landingOnly){
            var cuts=new ArrayList<double[]>();
            // Coverage belongs to the actual pavement boundary, not the inset rail
            // centre. Highway parapets and ramp rails use different physical insets;
            // intersecting those inset footprints could hide both at the same join.
            var outsideA=justOutside(edgeA,a);var outsideB=justOutside(edgeB,b);
            for(var surface:pavement.near(edgeA,edgeB,outsideA,outsideB))if(surface.road()!=ours){
                if(landingOnly){
                    var owner=ours.pieces().get(0).edge();
                    if(owner.interchange()!=null){
                        if(!hostGroups.getOrDefault(surface.road(),Set.of()).contains(owner.interchange().group()))continue;
                    }else{
                        // Two continuations share an apron. Their outer paint
                        // should start at the exposed rail, not form an X.
                        var own=owner.freeRamp();var peer=surface.road().pieces().get(0).edge().freeRamp();
                        if(own==null||peer==null||own.alignmentId().equals(peer.alignmentId())
                                ||!ContinuationMouth.at(own.startTerminal(),0,peer)&&!ContinuationMouth.at(own.endTerminal(),0,peer))continue;
                    }
                }
                boolean owns=supplies(surface.road().pieces().get(0).edge(),ours.pieces().get(0).edge());
                // At coincident outside edges exactly one alignment owns the rail.
                // Else probe just outside so an internal triangle diagonal can never
                // be mistaken for an exposed road boundary.
                var hit=covered(owns?edgeA:outsideA,owns?edgeB:outsideB,surface.face());if(hit!=null)cuts.add(hit);
            }
            return cuts;
        }
        private static Point3 justOutside(Point3 edge,Point3 rail){
            var outward=edge.sub(rail);double n=Math.hypot(outward.x(),outward.z());
            return n>1e-9?edge.add(outward.mul(.00001/n)):edge;
        }
        private void addSurface(Grid<Surface> grid,RampMouths.Alignment alignment,Point3 a,Point3 b,Point3 c,Point3 d){
            for(var face:triangles(List.of(a,b,c,d)))grid.add(new Surface(face,alignment),face.a(),face.b(),face.c());
        }
        private void indexNativeMotor(RampMouths.Alignment alignment){
            for(var piece:alignment.pieces()){
                var lanes=LaneTapers.lanes(piece.edge().profile());var rows=piece.ribbon().stations();
                for(int laneIndex=0;laneIndex<lanes.size();laneIndex++){
                    var lane=lanes.get(laneIndex);
                    // Preserve the narrow painted boundary, but never reserve an
                    // invented island inside the actual travelling carriageway.
                    // Adjacent motor bands share one continuous protected surface.
                    double lo=lane.center()-lane.width()/2+.16,hi=lane.center()+lane.width()/2-.16;
                    if(laneIndex>0&&LaneTapers.adjacent(lanes.get(laneIndex-1),lane))lo-=.16;
                    if(laneIndex+1<lanes.size()&&LaneTapers.adjacent(lane,lanes.get(laneIndex+1)))hi+=.16;
                    var height=new Point3(0,lane.height(),0);
                    for(int i=1;i<rows.size();i++){
                        var a=rows.get(i-1);var b=rows.get(i);
                        addSurface(nativeMotor,alignment,a.at(lo).add(height),a.at(hi).add(height),b.at(hi).add(height),b.at(lo).add(height));
                    }
                }
            }
        }
        /** A shoulder may carry a gore. A cycle track, footway or planted
         * separator is never an alternative support surface for motorway ink. */
        private void indexMotorPavement(RampMouths.Alignment alignment){
            for(var piece:alignment.pieces()){
                var path=piece.ribbon();double left=-piece.edge().profile().width()/2;
                var form=piece.edge().surfaceForm();var saved=new Grid<RoadEnvelope.Deck>();
                if(form!=null){
                    var seen=new HashSet<RoadEnvelope.Deck>();
                    for(var face:form.decks(piece.start().position(),0))
                        if(Math.abs(face.area())>=1e-12&&seen.add(face))saved.add(face,face.a(),face.b(),face.c());
                }
                var nearby=new ArrayList<RoadEnvelope.Deck>();
                for(var band:piece.edge().profile().bands()){
                    double right=left+band.width();
                    boolean motor=band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS||band.kind()==CrossSection.Kind.SHOULDER;
                    boolean slow=band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK;
                    if(motor||slow||band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.BARRIER||band.kind()==CrossSection.Kind.MEDIAN)
                        for(var raw:RoadEnvelope.strip(path,left,right,band.height(),0)){
                            // Shoulder closures and separator openings can have
                            // an exact zero-width row. Such a triangle has no
                            // pavement plane and cannot support projected ink.
                            if(Math.abs(raw.area())<1e-12)continue;
                            double meter=(path.stations().get(raw.strip()-1).length()+path.stations().get(raw.strip()).length())/2;
                            if(!motor&&!slow&&!path.dividerOpening(meter,(left+right)/2,0))continue;
                            var target=slow?slowPavement:motorPavement;
                            if(form==null)target.add(new Surface(band.kind()==CrossSection.Kind.WALK?raw.withContact(RoadEnvelope.Contact.SIDEWALK):raw,alignment),raw.a(),raw.b(),raw.c());
                            else {
                                collectSaved(saved,raw,nearby);
                                for(var actual:nearby){
                                    var overlap=RoadEnvelope.overlap(raw,actual);
                                    if(!RoadEnvelope.hasArea(overlap)||overlap.stream().anyMatch(p->Math.abs(raw.yAt(p)-actual.yAt(p))>.001))continue;
                                    for(var face:triangles(overlap.stream().map(p->on(actual,p)).toList()))
                                        target.add(new Surface(face,alignment),face.a(),face.b(),face.c());
                                }
                            }
                        }
                    left=right;
                }
            }
        }
        /** Median access is a grade split. Both lane boundaries follow the surveyed 3.0 deck. */
        private void access(RampMouths.Alignment link){
            for(boolean start:new boolean[]{true,false}){
                var tip=link.fromEnd(start,0);RampMouths.Alignment host=null;RampMouths.Projection projection=null;
                for(var candidate:geometry.alignments()){
                    var f=candidate.pieces().get(0).edge().surfaceForm();
                    if(f==null||f.kind()!=RoadForm.Kind.ACCESS_HOST||!f.group().equals(link.pieces().get(0).edge().surfaceForm().group()))continue;
                    var q=RampMouths.project(candidate.path(),tip.center());
                    if(Math.abs(q.station().center().y()-tip.center().y())>.08||Math.abs(RampMouths.dot(RampMouths.tangent(tip),RampMouths.tangent(q.station())))<.94)continue;
                    if(projection==null||q.distance()<projection.distance()){host=candidate;projection=q;}
                }
                if(host==null)continue;
                var mouth=new RampMouths.Mouth(link,host,start,1,projection.station().length(),0,0);
                double forward=RampMouths.dot(mouth.direction(),RampMouths.tangent(projection.station()))>0?1:-1;
                double approach=Math.min(18,forward>0?projection.station().length():host.path().length()-projection.station().length());
                for(int side:new int[]{-1,1}){
                    var rawEdge=tip.at(side*link.profile().width()/2);var q=RampMouths.project(host.path(),rawEdge);
                    double offset=q.lateral();var profile=host.profileAt(q.station().length());
                    // The selected reservation ends on a real motor-band boundary, including asymmetric lanes.
                    double closest=offset,best=.8;
                    for(var lane:LaneTapers.lanes(profile))for(double boundary:new double[]{lane.center()-lane.width()/2,lane.center()+lane.width()/2}){
                        double error=Math.abs(boundary-offset);if(error<best){closest=boundary;best=error;}
                    }
                    offset=closest*host.profile().width()/profile.width();
                    for(double d=-approach;d<0;d+=STEP){
                        double end=Math.min(0,d+STEP);var a=host.station(projection.station().length()+forward*d);var b=host.station(projection.station().length()+forward*end);
                        var first=a.at(offset);var last=b.at(offset);maskStroke(first,last,.36);
                        if((d+approach+STEP/2)%3<1.5)stroke(mouth,first,last,.15);
                        var innerA=plainAt(a,offset);var innerB=plainAt(b,offset);
                        if(Math.max(innerA.distance(first),innerB.distance(last))>.15){
                            var polygon=List.of(innerA,first,last,innerB);mask(polygon);
                            var axis=mouth.direction();var normal=new Point3(tip.rightX()*side,0,tip.rightZ()*side);
                            hatch(mouth,polygon.stream().map(p->new Vertex(p,(RampMouths.dot(p.sub(tip.center()),axis)+RampMouths.dot(p.sub(tip.center()),normal))/Math.sqrt(2))).toList(),.3,2);
                            stroke(mouth,innerA,innerB,BORDER);stroke(mouth,first,last,BORDER);
                        }
                    }
                    double distance=Math.min(96,link.path().length());
                    for(double d=0;d<distance;d+=STEP){
                        double end=Math.min(distance,d+STEP);var a=link.fromEnd(start,d);var b=link.fromEnd(start,end);
                        var ha=host.station(projection.station().length()+forward*d);var hb=host.station(projection.station().length()+forward*end);
                        if(Math.abs(a.center().y()-ha.center().y())>Math.max(7,link.owner(start?d:link.path().length()-d).edge().clearance()+.5))break;
                        var first=ha.at(offset);var last=hb.at(offset);maskStroke(first,last,.36);stroke(mouth,first,last,.15);
                        if(d<30){
                            first=inward(a.at(side*link.profile().width()/2),a,-side,.15);
                            last=inward(b.at(side*link.profile().width()/2),b,-side,.15);
                            maskStroke(first,last,.36);stroke(mouth,first,last,.15);
                        }
                    }
                }
                return;
            }
        }
        private void parallel(RampMouths.Alignment ramp){
            for(var host:geometry.alignments()){
                if(host.laneConnector())continue;boolean connected=true;
                for(double d=0;d<=ramp.path().length();d=Math.min(ramp.path().length(),d+2)){
                    var at=ramp.path().station(d);var q=RampMouths.project(host.path(),at.center());
                    if(q.distance()>(host.profile().width()*q.station().widthScale()+ramp.profile().width()*at.widthScale())/2-.05
                            ||Math.abs(q.station().center().y()-at.center().y())>.06||Math.abs(RampMouths.dot(RampMouths.tangent(at),RampMouths.tangent(q.station())))<.995){connected=false;break;}
                    if(d==ramp.path().length())break;
                }
                if(!connected)continue;
                var at=RampMouths.project(host.path(),ramp.path().station(0).center());
                var mouth=new RampMouths.Mouth(ramp,host,true,at.lateral()<0?-1:1,at.station().length(),0,0);
                for(double d=0;d<ramp.path().length()-1e-7;d+=1.5){
                    double end=Math.min(ramp.path().length(),d+1.5);var a=hostEdge(mouth,d);var b=hostEdge(mouth,end);maskStroke(a,b,.36);
                    if(((int)Math.round(d/1.5)&1)==0)stroke(mouth,a,b,.15);
                }
                break;
            }
        }
        private static boolean sharedConnectorLane(RampMouths.Mouth mouth){
            var host=mouth.host();var ramp=mouth.ramp();
            if(!host.laneConnector()||InterchangeLayout.weavingSide(host.profile())!=0)return false;
            var at=mouth.hostAt(0);var profile=host.profileAt(at.length());
            var lanes=LaneTapers.lanes(profile);
            if(lanes.size()!=1||LaneTapers.lanes(ramp.profileAt(mouth.start()?0:ramp.path().length())).size()!=1)return false;
            // Authored branches may share one full-width connector before separating.
            // That shared lane is not an auxiliary lane beside a through carriageway.
            // A true side-by-side connector starts outside the host motor lane, while
            // A narrowing child can still begin inside that same lane; its width
            // does not turn the shared stem into a parallel auxiliary lane.
            var lane=lanes.get(0);double scale=host.profile().width()/profile.width();
            var center=at.at(lane.center()*scale);var delta=mouth.origin().sub(center);
            double n=Math.hypot(at.rightX(),at.rightZ());
            double lateral=Math.abs((delta.x()*at.rightX()+delta.z()*at.rightZ())/n);
            return lateral<lane.width()*scale*at.widthScale()*n/2-1e-5;
        }
        private static RoadGraph.Node socket(RampMouths.Mouth mouth){
            var pieces=mouth.ramp().pieces();var edge=pieces.get(mouth.start()?0:pieces.size()-1);
            var node=mouth.start()?edge.start():edge.end();return node.socket()==null?null:node;
        }
        private static boolean explicitLaneTransfer(RampMouths.Mouth mouth){
            var node=socket(mouth);if(node==null||!mouth.start())return false;
            for(var host:mouth.host().pieces())for(var span:host.edge().tapers())
                if(span.id().equals(node.id())&&!span.lane().startsWith(RampSections.ADDED_PREFIX))return true;
            return false;
        }
        private static boolean auxiliaryGuide(RampMouths.Mouth mouth){
            var node=socket(mouth);
            // Authored free ramps transfer their endpoint lanes to the branch.
            // The shared mouth still needs a dashed guide after those host
            // bands close; merely erasing the old outer edge left no line.
            return node==null||node.socket().side()!=0||freeTerminal(mouth)!=null;
        }
        private static TerminalSpec freeTerminal(RampMouths.Mouth mouth){
            var draft=mouth.ramp().pieces().get(0).edge().freeRamp();
            if(draft==null)return null;
            var terminal=mouth.start()?draft.startTerminal():draft.endTerminal();
            return terminal.kind()==TerminalKind.LANE_TAPER||terminal.kind()==TerminalKind.RAMP_FORK?terminal:null;
        }
        private static Point3 guideEdge(RampMouths.Mouth mouth,double distance){
            var terminal=freeTerminal(mouth);
            if(terminal==null)return hostEdge(mouth,distance);
            // The free-ramp lane boundary continues at the retained motor edge,
            // not the old shoulder stripe 0.3 m inside the departing lane.
            // Read the actual work piece: the preceding endpoint still has the
            // transferred lanes, while the downstream host closes them at once.
            var at=mouth.hostAt(distance);double direction=RampMouths.dot(mouth.direction(),RampMouths.tangent(at))<0?-1:1;
            // At an arrival the exact endpoint belongs to the downstream, newly
            // widened piece. The guide approaches it on the upstream piece.
            var host=mouth.host().owner(at.length()+direction*1e-6);
            double offset=mouth.host().offsets().get(mouth.host().pieces().indexOf(host));
            var row=host.ribbon().station(at.length()-offset);
            return row.at(RampMouths.motorEdge(host.edge().profile(),mouth.side()));
        }
        private void paint(RampMouths.Mouth mouth){
            var terminal=socket(mouth);var piece=mouth.ramp().pieces().get(0).edge().interchange();
            // The parallel diamond lands inside a reserved second outside
            // traffic lane. Its neighbouring outside lane remains a through
            // lane, so an outer-edge gore must never span that lane.
            if(terminal!=null&&terminal.socket().side()==0&&piece!=null)return;
            // The ordinary exposed edge strips already outline a one-lane fork/merge.
            // Synthesizing a host-edge guide here drew a dashed/solid line down its
            // shared single-lane stem, sometimes for more than ninety metres.
            if(sharedConnectorLane(mouth)){
                // Different sampled vertical curves can be a few millimetres apart
                // before the fork separates. Erase only the edges inside the other
                // pavement, using each owner's real plane for the paint mask.
                for(double d=0;d<Math.max(0,mouth.nose()-8);d+=1){
                    double end=Math.min(mouth.nose()-8,d+1);
                    var ha=mouth.hostAt(d);var hb=mouth.hostAt(end);
                    var ra=mouth.rampAt(d);var rb=mouth.rampAt(end);
                    int inner=(ha.center().x()-ra.center().x())*ra.rightX()+(ha.center().z()-ra.center().z())*ra.rightZ()>0?1:-1;
                    maskSharedEdge(hostOutline(mouth,d),hostOutline(mouth,end),
                        ha.at(mouth.side()*(mouth.host().profile().width()/2+.00001)),
                        hb.at(mouth.side()*(mouth.host().profile().width()/2+.00001)),mouth.host(),mouth.ramp());
                    maskSharedEdge(innerEdge(mouth,d),innerEdge(mouth,end),
                        ra.at(inner*mouth.ramp().profile().width()/2),rb.at(inner*mouth.ramp().profile().width()/2),mouth.ramp(),mouth.host());
                }
                // The median rail is the physical split of this one-lane stem.
                // Suppress the two pointed edge-line tips immediately before it;
                // a shared lane needs neither an auxiliary divider nor a white V.
                final double noseMaskStep=1.0;
                for(double d=Math.max(0,mouth.nose()-8);d<mouth.nose()+.5;d+=noseMaskStep){
                    double end=Math.min(mouth.nose()+.5,d+noseMaskStep);
                    maskNoseEdge(hostOutline(mouth,d),hostOutline(mouth,end),mouth.host());
                    maskNoseEdge(innerEdge(mouth,d),innerEdge(mouth,end),mouth.ramp());
                }
                return;
            }
            // The landing can already differ from the host by a few millimetres
            // while its pavement still covers the host's outside outline. Exact
            // coplanar lane clipping then leaves a short old shoulder stripe next
            // to the gore. Erase that owner's outline only where the real ramp
            // continues beyond it, using the same measured landing tolerance as
            // the mouth. This does not cut the motor divider or the exposed edge
            // after the two pavements actually separate.
            for(double d=0;d<mouth.nose();d+=1){
                double end=Math.min(mouth.nose(),d+1);
                var a=mouth.hostAt(d);var b=mouth.hostAt(end);
                double outside=mouth.side()*(mouth.host().profile().width()/2+.00001);
                maskSharedEdge(hostOutline(mouth,d),hostOutline(mouth,end),a.at(outside),b.at(outside),mouth.host(),mouth.ramp());
                if((piece!=null||freeTerminal(mouth)!=null)&&!mouth.host().laneConnector()){
                    // At a widening the old inner outline belongs to the
                    // ramp. Mask just the covered part of that outline on
                    // its own plane, retaining the host guide and both
                    // exposed edges beyond the physical nose.
                    var x=mouth.rampAt(d);var y=mouth.rampAt(end);
                    double inner=Math.copySign(mouth.ramp().profile().width()/2,
                        (a.center().x()-x.center().x())*x.rightX()+(a.center().z()-x.center().z())*x.rightZ());
                    maskSharedEdge(innerEdge(mouth,d),innerEdge(mouth,end),x.at(inner),y.at(inner),mouth.ramp(),mouth.host());
                }
            }
            // A whole-lane exit has already handed its pavement to the branch;
            // a retained-lane exit has its own reservation surface. Neither is
            // a second auxiliary merge or a second synthetic triangular gore.
            if(explicitLaneTransfer(mouth)){retainedReservation(mouth);return;}
            double begin=Math.max(mouth.opening()+2,mouth.nose()-28);
            if(mouth.opening()<.5)begin=Math.max(-18,mouth.nose()-28);
            begin=Math.min(begin,mouth.nose()-2);
            if(!RampMouths.emergencyShoulder(mouth)){
                // Without a shoulder, only the actual separated wedge is a gore.
                // A long collapsed island on the shared approach overpainted the
                // collector's dashed divider with a second, parallel solid line.
                begin=Math.max(0,begin);
                while(begin<mouth.nose()-1){
                    var row=mouth.hostAt(begin);var outward=new Point3(row.rightX()*mouth.side(),0,row.rightZ()*mouth.side());
                    if(RampMouths.dot(innerEdge(mouth,begin).sub(hostEdge(mouth,begin)),outward)>.04)break;
                    begin+=.5;
                }
            }
            // Only an actual emergency shoulder can continue into a striped shoulder
            // transition. Without it this widening is the usable entry/exit lane, not
            // a forbidden island. The physical nose still receives its own gore below.
            if(mouth.opening()>2&&RampMouths.emergencyShoulder(mouth))
                taper(mouth,Math.min(mouth.opening(),Math.max(0,begin-2)));
            // A continuous parallel transfer section is open. Its divider is dashed once, in one shared phase.
            // A narrowing ramp is already a usable auxiliary lane before it reaches full
            // width. Replacing only the section after opening left the old host edge solid.
            double guideFrom=Math.min(0,begin),guideTo=Math.max(guideFrom,begin);
            for(double d=guideFrom;d<guideTo-1e-7;d+=STEP){
                double e=Math.min(guideTo,d+STEP);var a=guideEdge(mouth,d);var b=guideEdge(mouth,e);
                maskStroke(a,b,.36);
                if(auxiliaryGuide(mouth))guideDash(mouth,a,b,(d+e)/2-guideFrom,false);
            }
            var rows=new ArrayList<Row>();var previous=gore(mouth,begin,begin);double along=0;
            rows.add(new Row(previous[0],previous[1],0));
            for(double d=begin;d<mouth.nose()-1e-7;d+=STEP){
                double to=Math.min(mouth.nose(),d+STEP);var next=gore(mouth,to,begin);
                along+=previous[0].mix(previous[1],.5).distance(next[0].mix(next[1],.5));
                rows.add(new Row(next[0],next[1],along));previous=next;
            }
            // Select complete chevrons before tessellating them into road-surface cells.
            // Clipping a repeating pattern independently at the last row produced a loose
            // half-V, a cut-off arm or a tiny triangular spur at the physical nose.
            double travel=mouth.start()?1:-1;var last=rows.get(rows.size()-1);
            double endWidth=last.middle().distance(last.left());
            double lastStripe=Math.min(last.along(),last.along()-travel*endWidth)/Math.sqrt(2)-.2;
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1);var b=rows.get(i);var middle0=a.middle();var middle1=b.middle();
                if(a.left().distance(a.right())<1e-6&&b.left().distance(b.right())<1e-6)continue;
                mask(List.of(a.left(),a.right(),b.right(),b.left()));
                for(int side=0;side<2;side++){
                    var edge0=side==0?a.left():a.right();var edge1=side==0?b.left():b.right();
                    stroke(mouth,edge0,edge1,BORDER);maskStroke(edge0,edge1,.34);
                    double w0=middle0.distance(edge0),w1=middle1.distance(edge1);
                    hatch(mouth,List.of(new Vertex(middle0,a.along()/Math.sqrt(2)),new Vertex(edge0,(a.along()-travel*w0)/Math.sqrt(2)),
                            new Vertex(edge1,(b.along()-travel*w1)/Math.sqrt(2)),new Vertex(middle1,b.along()/Math.sqrt(2))),.45,1.45,0,lastStripe);
                }
            }
            // Only independent longitudinal tails; never draw a bar across an unpaved gap.
            for(double d=mouth.nose();d<mouth.nose()+4.5;d+=STEP){
                double to=d+STEP;var a=gore(mouth,d,begin);var b=gore(mouth,to,begin);
                if(a[0].distance(a[1])<1e-6&&b[0].distance(b[1])<1e-6)continue;
                for(int side=0;side<2;side++){stroke(mouth,a[side],b[side],BORDER);maskStroke(a[side],b[side],.34);}
            }
            completeGuide(mouth,rows,begin);
        }
        private void guideDash(RampMouths.Mouth mouth,Point3 a,Point3 b,double phase,boolean sharedDivider){
            if(phase%3>=1.5)return;
            var dash=RampGore.stroke(a,b,.15);
            if(!dash.isEmpty())ink(mouth,dash,sharedDivider);
        }
        // The nominal gore can begin well before it has any width. Continue
        // the existing auxiliary divider only over its leading collapsed rows.
        // Leave the masks and the chainage of the chevrons untouched.
        private void completeGuide(RampMouths.Mouth mouth,List<Row> rows,double begin){
            var terminal=freeTerminal(mouth);
            if(terminal==null||terminal.kind()!=TerminalKind.LANE_TAPER||terminal.taperMode()!=TaperMode.AUXILIARY
                    ||mouth.host().laneConnector()||begin<0)return;
            Point3 previous=null;
            for(int i=0;i<rows.size();i++){
                var row=rows.get(i);double d=begin+i*STEP;
                if(d>=mouth.nose()||row.left().distance(row.right())>=1e-6)break;
                var host=mouth.hostAt(d);var ramp=mouth.rampAt(d);
                if(host.length()<0||host.length()>mouth.host().path().length()
                        ||Math.abs(RampMouths.dot(RampMouths.tangent(ramp),RampMouths.tangent(host)))<.94)break;
                // The retained host lane owns the boundary where the two
                // ribbons overlap. All branch lane centres must be outside it.
                var edge=guideEdge(mouth,d);
                var lanes=LaneTapers.lanes(mouth.ramp().profileAt(ramp.length()));
                if(lanes.isEmpty())break;
                for(var lane:lanes){
                    var delta=ramp.at(lane.center()).sub(edge);
                    if(mouth.side()*(delta.x()*host.rightX()+delta.z()*host.rightZ())<=0)return;
                }
                if(previous!=null)guideDash(mouth,previous,edge,d-STEP/2,true);
                previous=edge;
            }
        }
        private void retainedReservation(RampMouths.Mouth mouth){
            var socket=socket(mouth);if(socket==null)return;
            var raw=new ArrayList<RoadEnvelope.Deck>();
            for(var host:mouth.host().pieces()){
                var spans=host.edge().tapers().stream().filter(span->span.temporary()&&span.painted()&&
                        (span.id().equals(socket.id())||span.id().equals(UUID.nameUUIDFromBytes((socket.id()+":exit:"+span.lane()).getBytes(java.nio.charset.StandardCharsets.UTF_8))))).toList();
                if(spans.isEmpty())continue;
                var region=LaneReservationPaint.nativeRegion(host,spans,mouth.side());raw.addAll(region.faces());
                for(var mask:region.masks())mask(List.of(mask.a(),mask.b(),mask.c()),mouth.host());
            }
            if(raw.isEmpty())return; // A permanent whole-lane departure has no retained island.
            var cuts=new Grid<RoadEnvelope.Deck>();var path=mouth.ramp().path();double half=mouth.ramp().profile().width()/2;
            double limit=Math.min(path.length(),mouth.nose()+2);
            // Use the actual mesh rows, including every work-piece cap. A
            // separate half-metre grid can cut across a cap and move the new
            // border off the branch's real painted edge at that join.
            var cutStations=new TreeSet<Double>();cutStations.add(0d);cutStations.add(limit);
            for(var row:path.stations()){
                double at=mouth.start()?row.length():path.length()-row.length();if(at>0&&at<limit)cutStations.add(at);
            }
            Double previous=null;
            for(double b:cutStations){
                if(previous==null){previous=b;continue;}double a=previous;previous=b;
                var first=mouth.rampAt(a);var last=mouth.rampAt(b);
                // The cut boundary shares the branch's painted inside edge.
                // It is not an arbitrary parallel line inside a through lane.
                var al=inward(first.at(-half),first,1,.2);var ar=inward(first.at(half),first,-1,.2);
                var bl=inward(last.at(-half),last,1,.2);var br=inward(last.at(half),last,-1,.2);
                for(var face:triangles(List.of(al,ar,br,bl)))cuts.add(face,face.a(),face.b(),face.c());
            }
            var region=new ArrayList<RoadEnvelope.Deck>();
            for(var face:raw){
                List<RoadEnvelope.Deck> remaining=List.of(face);
                for(var cut:cuts.near(face.a(),face.b(),face.c())){
                    var next=new ArrayList<RoadEnvelope.Deck>();
                    for(var part:remaining){
                        var overlap=RoadEnvelope.overlap(part,cut);
                        if(!RoadEnvelope.hasArea(overlap)||overlap.stream().anyMatch(p->Math.abs(part.yAt(p)-cut.yAt(p))>.18)){next.add(part);continue;}
                        next.addAll(RoadEnvelope.subtract(part,new RoadEnvelope.Deck(on(part,cut.a()),on(part,cut.b()),on(part,cut.c()),0,-1)));
                    }
                    remaining=next;if(remaining.isEmpty())break;
                }
                region.addAll(remaining);
            }
            if(region.isEmpty())return;
            for(var edge:LaneReservationPaint.outline(region))stroke(mouth,edge.a(),edge.b(),.15);
            double phase=mouth.host().pieces().get(0).edge().paintPhase();
            for(var face:region){
                var polygon=new ArrayList<Vertex>();
                for(var p:List.of(face.a(),face.b(),face.c())){
                    var projected=RampMouths.project(mouth.host().path(),p);
                    polygon.add(new Vertex(p,projected.station().length()+mouth.side()*projected.lateral()+phase));
                }
                hatch(mouth,polygon,.22,2.8);
            }
        }
        private void taper(RampMouths.Mouth mouth,double length){
            if(length<3)return;
            var start=hostEdge(mouth,0);var finish=outerEdge(mouth,length);var axis=mouth.direction();
            var normal=new Point3(mouth.hostAt(0).rightX()*mouth.side(),0,mouth.hostAt(0).rightZ()*mouth.side());
            Point3 previousInner=start,previousOuter=outerEdge(mouth,0);
            double firstStripe=Math.max(0,(RampMouths.dot(previousOuter.sub(start),axis)+RampMouths.dot(previousOuter.sub(start),normal))/Math.sqrt(2));
            double lastStripe=(RampMouths.dot(finish.sub(start),axis)+RampMouths.dot(finish.sub(start),normal))/Math.sqrt(2)-.2;
            for(double d=0;d<length-1e-7;d+=STEP){
                double to=Math.min(length,d+STEP);var inner=start.mix(finish,to/length);var outer=outerEdge(mouth,to);
                var polygon=List.of(previousInner,previousOuter,outer,inner);mask(polygon);
                var vertices=polygon.stream().map(p->new Vertex(p,(RampMouths.dot(p.sub(start),axis)+RampMouths.dot(p.sub(start),normal))/Math.sqrt(2))).toList();
                hatch(mouth,vertices,.3,2.0,firstStripe,lastStripe);
                stroke(mouth,previousInner,inner,BORDER);stroke(mouth,previousOuter,outer,BORDER);
                maskStroke(previousInner,inner,.34);maskStroke(previousOuter,outer,.34);
                previousInner=inner;previousOuter=outer;
            }
        }
        private Point3[] gore(RampMouths.Mouth mouth,double distance,double begin){
            var host=hostEdge(mouth,distance);var ramp=innerEdge(mouth,distance);
            var row=mouth.hostAt(distance);var outward=new Point3(row.rightX()*mouth.side(),0,row.rightZ()*mouth.side());
            double opening=RampMouths.dot(ramp.sub(host),outward);
            if(opening<0)ramp=host;
            double t=Math.max(0,Math.min(1,(distance-begin)/Math.min(6,Math.max(.5,mouth.nose()-begin))));t=t*t*(3-2*t);
            return new Point3[]{host,host.mix(ramp,t)};
        }
        private void hatch(RampMouths.Mouth mouth,List<Vertex> polygon,double width,double pitch){
            hatch(mouth,polygon,width,pitch,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY);
        }
        private void hatch(RampMouths.Mouth mouth,List<Vertex> polygon,double width,double pitch,double first,double last){
            double lo=polygon.stream().mapToDouble(Vertex::stripe).min().orElseThrow(),hi=polygon.stream().mapToDouble(Vertex::stripe).max().orElseThrow();
            for(double stripe=Math.floor(lo/pitch)*pitch;stripe<hi-1e-9;stripe+=pitch){
                if(stripe<first-1e-9||stripe+width>last+1e-9)continue;
                var clipped=clip(clip(polygon,stripe,true),stripe+width,false);
                if(clipped.size()>2)ink(mouth,clipped.stream().map(Vertex::point).toList());
            }
        }
        private void stroke(RampMouths.Mouth mouth,Point3 a,Point3 b,double width){var polygon=RampGore.stroke(a,b,width);if(!polygon.isEmpty())ink(mouth,polygon);}
        private void ink(RampMouths.Mouth mouth,List<Point3> polygon){ink(mouth,polygon,false);}
        private void ink(RampMouths.Mouth mouth,List<Point3> polygon,boolean sharedDivider){
            // Remove repeated corners before convex clipping: a zero-length cut edge
            // classifies a polygon as both inside and outside and duplicates whole faces.
            polygon=clean(polygon);var planes=triangles(polygon);if(planes.isEmpty())return;
            if(!convex(polygon)){
                for(var face:planes)ink(mouth,List.of(face.a(),face.b(),face.c()),sharedDivider);return;
            }
            // Union the original paint cells before projecting/triangulating. Cutting
            // already-tessellated triangles multiplied tiny fragments at every border.
            var cellPaint=new PaintCell(polygon);List<List<Point3>> remaining=List.of(polygon);
            for(var prior:painted.near(polygon.toArray(Point3[]::new))){
                if(!cellPaint.touches(prior))continue;
                var next=new ArrayList<List<Point3>>();
                for(var piece:remaining){
                    var shared=intersect(piece,prior.polygon);
                    if(!RoadEnvelope.hasArea(shared)){next.add(piece);continue;}
                    next.addAll(subtract(piece,prior.polygon));
                }
                remaining=next;if(remaining.isEmpty())return;
            }
            painted.add(cellPaint,polygon.toArray(Point3[]::new));
            // A shared lane divider belongs on the retained motor edge even
            // where the ramp ribbon overlaps it. Gore ink still excludes lanes.
            for(var cell:remaining)for(var raw:triangles(cell))for(var support:grounded(raw))
            for(var piece:sharedDivider?List.of(support):outsideNativeMotor(mouth,support)){
                if(Math.abs(piece.area())<1e-8)continue;
                
                var center=piece.a().add(piece.b()).add(piece.c()).mul(1d/3);
                double meter=RampMouths.project(mouth.ramp().path(),center).station().length();var owner=mouth.ramp().owner(meter);
                var lift=new Point3(0,RoadPaint.SURFACE_LIFT+.016,0);
                var p=(piece.area()>0?piece.b():piece.a()).add(lift);var q=(piece.area()>0?piece.a():piece.b()).add(lift);var tip=piece.c().add(lift);
                double width=Math.hypot(q.x()-p.x(),q.z()-p.z());if(width<1e-6)continue;
                // Preserve the Y component of the base edge as well as X/Z; flattening
                // this edge lifts or buries individual triangles on graded pavement.
                var right=q.sub(p).mul(1/width);
                parts.computeIfAbsent(owner.edge().id(),k->new ArrayList<>()).add(new RoadFixtures.Part(p.mix(q,.5),tip,width,.008,
                        0xff000000|RoadPaint.WHITE_COLOR,false,true,right,new Point3(0,0,0),RoadFixtures.Surface.ROAD_MARKING));
            }
        }
        private List<RoadEnvelope.Deck> outsideNativeMotor(RampMouths.Mouth mouth,RoadEnvelope.Deck paint){
            if(socket(mouth)==null)return List.of(paint);
            List<RoadEnvelope.Deck> remaining=List.of(paint);
            for(var surface:nativeMotor.near(paint.a(),paint.b(),paint.c())){
                if(surface.road()!=mouth.ramp())continue;
                var deck=surface.face();var next=new ArrayList<RoadEnvelope.Deck>();
                for(var part:remaining){
                    var shared=RoadEnvelope.overlap(part,deck);
                    if(!RoadEnvelope.hasArea(shared)||shared.stream().anyMatch(p->Math.abs(part.yAt(p)-deck.yAt(p))>.18)){
                        next.add(part);continue;
                    }
                    next.addAll(RoadEnvelope.subtract(part,new RoadEnvelope.Deck(on(part,deck.a()),on(part,deck.b()),on(part,deck.c()),0,-1)));
                }
                remaining=next;if(remaining.isEmpty())break;
            }
            return remaining;
        }
        private void maskStroke(Point3 a,Point3 b,double width){var polygon=RampGore.stroke(a,b,width);if(!polygon.isEmpty())mask(polygon);}
        private void maskSharedEdge(Point3 a,Point3 b,Point3 edgeA,Point3 edgeB,RampMouths.Alignment owner,RampMouths.Alignment other){
            var ranges=new ArrayList<double[]>();
            for(var surface:pavement.near(edgeA,edgeB))if(surface.road()==other){
                var hit=covered(edgeA,edgeB,surface.face(),.12);if(hit!=null)ranges.add(hit);
            }
            ranges.sort(Comparator.comparingDouble(r->r[0]));double from=Double.NaN,to=Double.NaN;
            for(var range:ranges){
                if(Double.isNaN(from)){from=range[0];to=range[1];}
                else if(range[0]<=to+1e-7)to=Math.max(to,range[1]);
                else {maskNoseEdge(a.mix(b,from),a.mix(b,to),owner);from=range[0];to=range[1];}
            }
            if(!Double.isNaN(from))maskNoseEdge(a.mix(b,from),a.mix(b,to),owner);
        }
        private void maskNoseEdge(Point3 a,Point3 b,RampMouths.Alignment owner){
            var direction=b.sub(a);double length=Math.hypot(direction.x(),direction.z());
            if(length<1e-7)return;
            // Neighbouring samples must overlap. Butt-jointed masks leave numerical
            // slivers where their diagonals cut the same long paint strip at a curve.
            var overlap=direction.mul(.01/length);
            var polygon=RampGore.stroke(a.sub(overlap),b.add(overlap),.48);
            if(!polygon.isEmpty())mask(polygon,owner);
        }
        private void mask(List<Point3> polygon){mask(polygon,null);}
        private void mask(List<Point3> polygon,RampMouths.Alignment owner){
            for(var raw:triangles(polygon))for(var face:grounded(raw,owner)){
                closed.add(face,face.a(),face.b(),face.c());
                // Erasing one internal stripe must not erase a neighbouring road's
                // exposed outline where their inset stripes nearly coincide.
                if(owner!=null)closedOwners.put(face,owner.pieces().get(0).edge().alignment());
            }
        }
        /** Project each clipped piece onto the one authoritative pavement that actually occupies it. */
        private List<RoadEnvelope.Deck> grounded(RoadEnvelope.Deck face){return grounded(face,null);}
        private List<RoadEnvelope.Deck> grounded(RoadEnvelope.Deck face,RampMouths.Alignment owner){
            List<RoadEnvelope.Deck> remaining=List.of(face);var result=new ArrayList<RoadEnvelope.Deck>();
            for(var surface:motorPavement.near(face.a(),face.b(),face.c())){
                // A nose erases its owner's edge. An almost coincident sibling can
                // still have a different plane and leave that edge's paint uncut.
                if(owner!=null&&surface.road()!=owner)continue;
                var deck=surface.face();var next=new ArrayList<RoadEnvelope.Deck>();
                for(var piece:remaining){
                    var shared=RoadEnvelope.overlap(piece,deck);
                    if(!RoadEnvelope.hasArea(shared)||shared.stream().anyMatch(p->Math.abs(piece.yAt(p)-deck.yAt(p))>.18)){next.add(piece);continue;}
                    var flat=new RoadEnvelope.Deck(on(piece,deck.a()),on(piece,deck.b()),on(piece,deck.c()),0,-1);
                    next.addAll(RoadEnvelope.subtract(piece,flat));
                    result.addAll(triangles(shared.stream().map(p->on(deck,p)).toList()));
                }
                remaining=next;if(remaining.isEmpty())break;
            }
            if(owner!=null)return result;
            // The pedestrian/cycle floor owns a marked crossing. A raw ramp
            // triangle beneath that floor is not permission to paint over it.
            var clear=new ArrayList<RoadEnvelope.Deck>();
            for(var part:result){
                List<RoadEnvelope.Deck> remainingInk=List.of(part);
                for(var slow:slowPavement.near(part.a(),part.b(),part.c())){
                    var surface=slow.face();var next=new ArrayList<RoadEnvelope.Deck>();
                    double limit=surface.contact()==RoadEnvelope.Contact.SIDEWALK?.6:.18;
                    for(var ink:remainingInk){
                        var overlap=RoadEnvelope.overlap(ink,surface);
                        if(!RoadEnvelope.hasArea(overlap)||overlap.stream().anyMatch(p->Math.abs(ink.yAt(p)-surface.yAt(p))>limit)){next.add(ink);continue;}
                        next.addAll(RoadEnvelope.subtract(ink,new RoadEnvelope.Deck(on(ink,surface.a()),on(ink,surface.b()),on(ink,surface.c()),0,-1)));
                    }
                    remainingInk=next;if(remainingInk.isEmpty())break;
                }
                clear.addAll(remainingInk);
            }
            return clear;
        }
    }
    /** Single socket compatibility uses the same native model, never the legacy paint generator. */
    public static List<RoadFixtures.Part> plan(RoadGraph.Segment ramp,boolean start,List<RoadGraph.Segment> hosts){
        if(hosts.isEmpty())return List.of();var roads=new ArrayList<>(hosts);roads.add(ramp);var layout=RampMouths.layout(roads);
        var mouths=layout.mouths().stream().filter(m->m.ramp().pieces().contains(ramp)&&m.start()==start).toList();
        if(!start&&mouths.isEmpty())return List.of();
        return new Layout(new RampMouths.Layout(layout.alignments(),mouths)).parts(ramp.edge().id());
    }
    private static boolean accessLink(RampMouths.Alignment run){
        var form=run.pieces().get(0).edge().surfaceForm();return form!=null&&form.kind()==RoadForm.Kind.ACCESS_LINK;
    }
    private static Point3 plainAt(RoadRibbon.Station row,double offset){
        double lateral=offset*row.widthScale();return new Point3(row.center().x()+row.rightX()*lateral,row.center().y()+lateral*row.crossGrade(),row.center().z()+row.rightZ()*lateral);
    }
    /** Bake native access guidance into the same saved surface and cut older lane paint beneath it. */
    public static List<RoadGraph.Segment> accessForms(List<RoadGraph.Segment> source){
        var layout=new Layout(RampMouths.layout(source));var output=new ArrayList<RoadGraph.Segment>();
        for(var road:source){
            var form=road.edge().surfaceForm();if(form==null){output.add(road);continue;}
            var origin=road.start().position();var faces=new ArrayList<RoadForm.Face>();var masks=layout.masks(road.edge().id());
            for(var face:form.faces()){
                if(face.layer()!=RoadForm.Layer.PAINT||masks.isEmpty()){faces.add(face);continue;}
                var world=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,-1);
                for(var piece:layout.uncovered(world))faces.add(new RoadForm.Face(piece.a().sub(origin),piece.b().sub(origin),piece.c().sub(origin),face.color(),face.layer(),face.solidDepth(),face.material()));
            }
            for(var part:layout.parts(road.edge().id())){
                var polygon=part.top().stream().map(p->p.sub(origin).sub(new Point3(0,RoadPaint.SURFACE_LIFT,0))).toList();
                for(var face:triangles(polygon))faces.add(new RoadForm.Face(face.a(),face.b(),face.c(),RoadPaint.WHITE_COLOR,RoadForm.Layer.PAINT));
            }
            output.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(new RoadForm(form.group(),form.kind(),form.rows(),faces,form.islandAnchor(),form.medianGaps(),form.priorRules()))));
        }
        return List.copyOf(output);
    }
    private static boolean supplies(RoadGraph.Edge a,RoadGraph.Edge b){
        if(InterchangeLayout.same(a,b))return InterchangeLayout.suppliesPavement(a,b);
        if(a.laneConnector()!=b.laneConnector())return !a.laneConnector();
        return a.alignment().compareTo(b.alignment())<0;
    }
    private static Point3 hostEdge(RampMouths.Mouth mouth,double distance){
        var row=mouth.hostAt(distance);var profile=mouth.host().profileAt(row.length());
        double edge=RampMouths.motorPaintEdge(profile,mouth.side())*mouth.host().profile().width()/profile.width();
        return row.at(edge);
    }
    private static Point3 hostOutline(RampMouths.Mouth mouth,double distance){
        var row=mouth.hostAt(distance);var profile=mouth.host().profileAt(row.length());
        double offset=mouth.side()*(profile.width()/2-.2)*mouth.host().profile().width()/profile.width();
        return row.at(offset);
    }
    private static Point3 innerEdge(RampMouths.Mouth mouth,double distance){
        var row=mouth.rampAt(distance);var host=mouth.hostAt(distance);double toward=(host.center().x()-row.center().x())*row.rightX()+(host.center().z()-row.center().z())*row.rightZ()>0?1:-1;
        return inward(row.at(toward*mouth.ramp().profile().width()/2),row,(int)-toward,.2);
    }
    private static Point3 outerEdge(RampMouths.Mouth mouth,double distance){
        var row=mouth.rampAt(distance);var host=mouth.hostAt(distance);int toward=(host.center().x()-row.center().x())*row.rightX()+(host.center().z()-row.center().z())*row.rightZ()>0?1:-1;
        var ramp=inward(row.at(-toward*mouth.ramp().profile().width()/2),row,toward,.2);
        var main=inward(host.at(mouth.side()*mouth.host().profile().width()/2),host,-mouth.side(),.2);
        var outward=new Point3(host.rightX()*mouth.side(),0,host.rightZ()*mouth.side());
        return RampMouths.dot(ramp.sub(main),outward)>0?ramp:main;
    }
    private static Point3 inward(Point3 point,RoadRibbon.Station row,int sign,double distance){double n=Math.hypot(row.rightX(),row.rightZ());return point.add(new Point3(sign*row.rightX()*distance/n,0,sign*row.rightZ()*distance/n));}
    private static Point3 on(RoadEnvelope.Deck face,Point3 p){return new Point3(p.x(),face.yAt(p),p.z());}
    private static List<Point3> stroke(Point3 a,Point3 b,double width){
        var d=b.sub(a);double length=Math.hypot(d.x(),d.z());if(length<1e-7)return List.of();
        var normal=new Point3(-d.z()/length*width/2,0,d.x()/length*width/2);
        return List.of(a.add(normal),a.sub(normal),b.sub(normal),b.add(normal));
    }
    private static List<RoadEnvelope.Deck> triangles(List<Point3> polygon){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(int i=2;i<polygon.size();i++){var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,-1);if(Math.abs(face.area())>1e-9)result.add(face);}
        return result;
    }
    private static List<Point3> clean(List<Point3> polygon){
        if(polygon.size()<2)return polygon;var result=new ArrayList<Point3>();var prior=polygon.get(polygon.size()-1);
        for(var p:polygon){if(Math.hypot(p.x()-prior.x(),p.z()-prior.z())>1e-9)result.add(p);prior=p;}return result;
    }
    private static double cross(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
    private static double winding(List<Point3> polygon){double area=0;for(int i=2;i<polygon.size();i++)area+=cross(polygon.get(0),polygon.get(i-1),polygon.get(i));return Math.signum(area);}
    private static boolean convex(List<Point3> polygon){double sign=winding(polygon);for(int i=0;i<polygon.size();i++)if(sign*cross(polygon.get(i),polygon.get((i+1)%polygon.size()),polygon.get((i+2)%polygon.size()))< -1e-9)return false;return true;}
    private static List<Point3> clip(List<Point3> polygon,Point3 a,Point3 b,double sign){
        if(polygon.isEmpty())return polygon;var result=new ArrayList<Point3>();var first=polygon.get(polygon.size()-1);double before=sign*cross(a,b,first);
        for(var last:polygon){double after=sign*cross(a,b,last);if((before>=0)!=(after>=0))result.add(first.mix(last,before/(before-after)));if(after>=0)result.add(last);first=last;before=after;}return clean(result);
    }
    private static List<Point3> intersect(List<Point3> polygon,List<Point3> cut){double sign=winding(cut);for(int i=0;i<cut.size()&&!polygon.isEmpty();i++)polygon=clip(polygon,cut.get(i),cut.get((i+1)%cut.size()),sign);return polygon;}
    private static List<List<Point3>> subtract(List<Point3> polygon,List<Point3> cut){
        var output=new ArrayList<List<Point3>>();double sign=winding(cut);
        for(int i=0;i<cut.size()&&polygon.size()>2;i++){var a=cut.get(i);var b=cut.get((i+1)%cut.size());var outside=clip(polygon,a,b,-sign);if(RoadEnvelope.hasArea(outside))output.add(outside);polygon=clip(polygon,a,b,sign);}return output;
    }
    private static List<Vertex> clip(List<Vertex> polygon,double limit,boolean above){
        if(polygon.isEmpty())return polygon;var result=new ArrayList<Vertex>();var a=polygon.get(polygon.size()-1);
        for(var b:polygon){boolean first=above?a.stripe()>=limit:a.stripe()<=limit,last=above?b.stripe()>=limit:b.stripe()<=limit;
            if(first!=last){double t=(limit-a.stripe())/(b.stripe()-a.stripe());result.add(new Vertex(a.point().mix(b.point(),t),limit));}
            if(last)result.add(b);a=b;
        }
        return result;
    }
    private static double[] covered(Point3 a,Point3 b,RoadEnvelope.Deck face){
        return covered(a,b,face,.06);
    }
    private static double[] covered(Point3 a,Point3 b,RoadEnvelope.Deck face,double tolerance){
        var range=RoadEnvelope.projectedLine(a,b,face);if(range==null)return null;
        double da=a.y()-face.yAt(a),db=b.y()-face.yAt(b),slope=db-da;
        if(Math.abs(slope)<1e-12)return Math.abs(da)<=tolerance?range:null;
        double lo=(-tolerance-da)/slope,hi=(tolerance-da)/slope;if(lo>hi){double t=lo;lo=hi;hi=t;}
        range[0]=Math.max(range[0],lo);range[1]=Math.min(range[1],hi);return range[1]>range[0]+1e-8?range:null;
    }
    private RampGore(){}
}
