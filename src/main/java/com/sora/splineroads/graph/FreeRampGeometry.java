package com.sora.splineroads.graph;

import java.util.*;

/** Pure freeform alignment solver. The authored draft is immutable; auxiliary knots are disposable. */
public final class FreeRampGeometry {
    private static final double EPS=1e-7, SAMPLE=1.5, VERTICAL_MARGIN=.12;
    public record Issue(Point3 position,String message,boolean blocking) {}
    public record ResolvedTerminal(TerminalSpec spec,RoadGraph.Segment host,LaneTapers.Lane lane,
            double localStation,double parameter,Point3 position,Point3 tangent) {}
    public record Result(FreeRampDraft draft,ResolvedTerminal start,ResolvedTerminal end,
            List<RoadCurve> curves,List<Issue> issues,double guardStart,double guardEnd) {
        public Result { curves=List.copyOf(curves);issues=List.copyOf(issues); }
        public boolean valid(){return issues.stream().noneMatch(Issue::blocking)&&!curves.isEmpty();}
        public List<Issue> errors(){return issues.stream().filter(Issue::blocking).toList();}
        public List<Issue> warnings(){return issues.stream().filter(i->!i.blocking()).toList();}
    }
    private record Projection(double meter,double error) {}
    private record Bounds(RoadGraph.Segment road,double x0,double z0,double x1,double z1) {}
    private static final Map<RoadGraph,RoadIndex> INDICES=Collections.synchronizedMap(new WeakHashMap<>());
    /** Geometry is indexed once per immutable graph revision, never once per frame or pointer move. */
    private static final class RoadIndex {
        final long revision;
        final Map<Long,List<Bounds>> cells=new HashMap<>();
        final List<Bounds> wide=new ArrayList<>();
        RoadIndex(RoadGraph graph){
            revision=graph.revision();
            for(var edge:graph.edges()){
                var road=graph.segment(edge.id());var c=road.curve();double half=edge.profile().width()/2+2;
                double x0=Math.min(Math.min(c.start().x(),c.out().x()),Math.min(c.in().x(),c.end().x()))-half;
                double x1=Math.max(Math.max(c.start().x(),c.out().x()),Math.max(c.in().x(),c.end().x()))+half;
                double z0=Math.min(Math.min(c.start().z(),c.out().z()),Math.min(c.in().z(),c.end().z()))-half;
                double z1=Math.max(Math.max(c.start().z(),c.out().z()),Math.max(c.in().z(),c.end().z()))+half;
                if(edge.form()!=null||edge.interchange()!=null){
                    var r=road.ribbon();for(var p:r.stations()){x0=Math.min(x0,p.center().x()-half);x1=Math.max(x1,p.center().x()+half);z0=Math.min(z0,p.center().z()-half);z1=Math.max(z1,p.center().z()+half);}
                }
                var b=new Bounds(road,x0,z0,x1,z1);int ax=cell(x0),az=cell(z0),bx=cell(x1),bz=cell(z1);
                if((1L+bx-ax)*(1L+bz-az)>4096){wide.add(b);continue;}
                for(int x=ax;x<=bx;x++)for(int z=az;z<=bz;z++)cells.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(b);
            }
        }
        List<RoadGraph.Segment> query(Horizontal path,double half,UUID omit){
            var found=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var p:path.samples(SAMPLE*8)){
                double x0=p.point().x()-half,z0=p.point().z()-half,x1=p.point().x()+half,z1=p.point().z()+half;
                for(int x=cell(x0);x<=cell(x1);x++)for(int z=cell(z0);z<=cell(z1);z++)
                    for(var b:cells.getOrDefault(key(x,z),List.of()))if(!b.road.edge().alignment().equals(omit)&&b.x0<=x1&&b.x1>=x0&&b.z0<=z1&&b.z1>=z0)found.put(b.road.edge().id(),b.road);
                for(var b:wide)if(!b.road.edge().alignment().equals(omit)&&b.x0<=x1&&b.x1>=x0&&b.z0<=z1&&b.z1>=z0)found.put(b.road.edge().id(),b.road);
            }
            return List.copyOf(found.values());
        }
        static int cell(double v){return (int)Math.floor(v/64);}
        static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    }
    private static RoadIndex index(RoadGraph graph){
        synchronized(INDICES){var value=INDICES.get(graph);if(value!=null&&value.revision==graph.revision())return value;}
        // Building a large world's index may take considerably longer than one
        // frame. Client previews and the integrated server must not hold one
        // global monitor while independently building their immutable views.
        var built=new RoadIndex(graph);
        synchronized(INDICES){
            var value=INDICES.get(graph);if(value!=null&&value.revision==graph.revision())return value;
            if(built.revision==graph.revision())INDICES.put(graph,built);
        }
        return built;
    }

    /** Solver-only view: authored dependent ramps will be rebuilt against this replacement host.
     * The final server transaction still validates all dependents against the complete graph. */
    public static Set<UUID> dependencies(FreeRampDraft draft){
        var result=new LinkedHashSet<UUID>();String prefix=RampSections.ADDED_PREFIX+"free_";
        for(var terminal:List.of(draft.startTerminal(),draft.endTerminal())){
            if(terminal.hostAlignmentId()!=null)result.add(terminal.hostAlignmentId());
            String lane=terminal.laneId();
            if(lane.startsWith(prefix)&&lane.length()>prefix.length()+36&&lane.charAt(prefix.length()+36)=='_')
                try{result.add(UUID.fromString(lane.substring(prefix.length(),prefix.length()+36)));}catch(IllegalArgumentException ignored){}
        }
        result.remove(draft.alignmentId());return Set.copyOf(result);
    }
    public static RoadGraph withoutDependents(RoadGraph graph,UUID host){
        var changing=new HashSet<UUID>();changing.add(host);boolean added;
        do{
            added=false;
            for(var edge:graph.edges()){
                var draft=edge.freeRamp();if(draft==null||changing.contains(edge.alignment()))continue;
                if(dependencies(draft).stream().anyMatch(changing::contains))added|=changing.add(edge.alignment());
            }
        }while(added);
        changing.remove(host);if(changing.isEmpty())return graph;
        return RoadGraph.restore(Math.max(1,graph.revision()),graph.edges().stream().filter(e->!changing.contains(e.alignment())).map(e->graph.segment(e.id())).toList());
    }
    /** approach is the previous route point, not a direction vector; null while picking the first endpoint. */
    public static TerminalSpec infer(RoadSnapping.Hit hit,Point3 fallback,Point3 approach,RoadGraph graph){
        return infer(hit,fallback,approach,graph,null);
    }
    public static TerminalSpec infer(RoadSnapping.Hit hit,Point3 fallback,Point3 approach,RoadGraph graph,UUID editingAlignment){
        if(hit==null)return TerminalSpec.free(Objects.requireNonNull(fallback));
        var road=hit.road()==null?null:graph.segment(hit.road());
        if(road==null)return TerminalSpec.free(hit.point());
        var lanes=LaneTapers.lanes(road.edge().profile());if(lanes.isEmpty())return TerminalSpec.free(hit.point());
        var ribbon=road.ribbon();var meter=project(ribbon,hit.point()).meter();var row=ribbon.station(meter);
        LaneTapers.Lane lane=lanes.stream().filter(l->l.id().equals(hit.band())).findFirst().orElseGet(()->lanes.stream().min(Comparator.comparingDouble(l->horizontal(row.at(l.center()),hit.point()))).orElseThrow());
        int side=outerSide(road.edge().profile(),lane);
        var port=hit.mode()==RoadSnapping.Mode.NODE?ContinuationPort.at(hit.node(),graph,editingAlignment):null;
        if(port!=null&&port.road().edge().id().equals(road.edge().id())&&port.available(lane)){
            boolean atStart=road.start().id().equals(hit.node());
            return new TerminalSpec(TerminalKind.FREE_NODE,road.edge().id(),road.edge().alignment(),road.edge().paintPhase()+(atStart?0:ribbon.length()),lane.id(),side,TaperMode.AUXILIARY,LaneTapers.DEFAULT_LENGTH,TerminalSpec.DEFAULT_GUARD,hit.point(),hit.node());
        }
        TerminalKind kind=road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP?TerminalKind.RAMP_FORK:TerminalKind.LANE_TAPER;
        if(kind!=TerminalKind.RAMP_FORK&&road.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY&&approach!=null){
            var d=hit.point().sub(approach);var t=road.curve().tangent(parameterAt(road,meter));
            if(Math.abs(dotXZ(unitXZ(d),unitXZ(t)))<.72)kind=TerminalKind.SURFACE_JUNCTION;
        }
        if(kind==TerminalKind.LANE_TAPER){
            var flow=lane.flow();int outside=side;
            // New auxiliary pavement is appended outside the existing same-flow
            // lanes. Retain that actual predecessor, including a tapered lane,
            // so later planning and edits use the same physical attachment slot.
            lane=lanes.stream().filter(l->l.flow()==flow).max(Comparator.comparingDouble(l->outside*l.center())).orElse(lane);
        }
        return new TerminalSpec(kind,road.edge().id(),road.edge().alignment(),road.edge().paintPhase()+meter,lane.id(),side,TaperMode.AUXILIARY,LaneTapers.DEFAULT_LENGTH,TerminalSpec.DEFAULT_GUARD,hit.point(),null);
    }
    /** Slide across the whole host alignment; paint phase keeps stations stable across graph cuts. */
    public static TerminalSpec moveTerminal(TerminalSpec spec,Point3 pointer,RoadGraph graph){
        if(spec.kind()==TerminalKind.FREE_NODE)return TerminalSpec.free(pointer);
        RoadGraph.Segment best=null;Projection at=null;
        for(var edge:graph.edges())if(matches(spec,edge)){
            var road=graph.segment(edge.id());var p=project(road.ribbon(),pointer);
            if(at==null||p.error()<at.error()){at=p;best=road;}
        }
        if(best==null)throw new IllegalArgumentException("宿主道路已删除，请重新选择端头");
        var lanes=LaneTapers.lanes(best.edge().profile());
        String lane=lanes.stream().anyMatch(l->l.id().equals(spec.laneId()))?spec.laneId():lanes.isEmpty()?"":(spec.side()<0?lanes.get(0):lanes.get(lanes.size()-1)).id();
        return new TerminalSpec(spec.kind(),best.edge().id(),best.edge().alignment(),best.edge().paintPhase()+at.meter(),lane,spec.side(),spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),pointer,null,spec.oppositeFlow()).withDivider(spec.divider());
    }
    /** True only for a wholly unclaimed end. Lane picks use ContinuationPort. */
    public static boolean isOpenNode(UUID nodeId,RoadGraph graph,UUID editingAlignment){
        var port=ContinuationPort.at(nodeId,graph,editingAlignment);
        return port!=null&&!port.partial();
    }
    public static boolean canChooseArrivalDirection(TerminalSpec spec,RoadGraph graph){return canChooseArrivalDirection(spec,graph,null);}
    public static boolean canChooseArrivalDirection(TerminalSpec spec,RoadGraph graph,UUID editingAlignment){
        if(spec.kind()!=TerminalKind.LANE_TAPER||spec.taperMode()!=TaperMode.LANE_DROP)return false;
        var host=hostAt(spec,graph);if(host==null)return false;
        var path=host.ribbon();var row=path.station(clamp(spec.hostStation()-host.edge().paintPhase(),0,path.length()));
        String own=editingAlignment==null?null:RampSections.ADDED_PREFIX+"free_"+editingAlignment+"_";
        var lanes=LaneTapers.activeLanes(host.edge().profile(),row).stream().filter(l->own==null||!l.id().startsWith(own)).toList();
        return !lanes.isEmpty()&&lanes.stream().map(LaneTapers.Lane::flow).distinct().count()==1;
    }
    public static CrossSection.Flow terminalFlow(TerminalSpec spec,LaneTapers.Lane lane,boolean departure){
        if(spec.oppositeFlow()){
            if(departure)throw new IllegalArgumentException("反向汇入只能设置在匝道汇入端，请先调整行车方向");
            return lane.flow()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        }
        return lane.flow();
    }
    public static int terminalSide(TerminalSpec spec,CrossSection profile,LaneTapers.Lane lane){
        return outerSide(profile,lane)*(spec.oppositeFlow()?-1:1);
    }
    public static ResolvedTerminal resolve(TerminalSpec spec,RoadGraph graph,boolean reverseFlow){return resolve(spec,graph,reverseFlow,null,true);}
    public static ResolvedTerminal resolve(TerminalSpec spec,RoadGraph graph,boolean reverseFlow,CrossSection profile,boolean departure){
        return resolve(spec,graph,reverseFlow,profile,departure,null);
    }
    public static ResolvedTerminal resolve(TerminalSpec spec,RoadGraph graph,boolean reverseFlow,CrossSection profile,boolean departure,UUID editingAlignment){
        if(spec.kind()==TerminalKind.FREE_NODE){
            var node=spec.snapNodeId()==null?null:graph.node(spec.snapNodeId());
            if(spec.snapNodeId()!=null&&node==null)throw new IllegalArgumentException("续接节点已删除，请重新选择");
            Point3 tangent=new Point3(0,0,0);RoadGraph.Segment host=null;
            if(node!=null){
                var port=ContinuationPort.at(node.id(),graph,editingAlignment);
                if(port==null)throw new IllegalArgumentException("续接需要只有一条道路连接的开放端口，请重新选择道路末端");
                host=port.road();boolean atEnd=host.end().id().equals(node.id());boolean starts=departure!=reverseFlow;
                int direction=(atEnd?1:-1)*(starts?1:-1);
                tangent=unitXZ(host.curve().tangent(atEnd?1:0)).mul(direction);
                var path=host.ribbon();double meter=atEnd?path.length():0;var row=path.station(meter);
                // The end cap of an unsplit curved host follows its rendered
                // chord, which can differ from the analytic endpoint tangent.
                // Use that same lateral frame for both the socket and the new
                // motor pavement; do not open a sliver between adjacent lanes.
                tangent=new Point3(row.rightZ()*direction,tangent.y(),-row.rightX()*direction);
                var flow=atEnd==departure?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
                var candidates=port.lanes().stream().filter(l->l.flow()==flow).toList();
                if(candidates.isEmpty())throw new IllegalArgumentException("该开放端口没有此方向的车道，请切换匝道行车方向或选择另一端");
                if(port.partial()&&!spec.laneId().isEmpty()&&candidates.stream().noneMatch(l->l.id().equals(spec.laneId())))
                    throw new IllegalArgumentException("该车道方向不符或已关闭，请切换匝道行车方向或重新选道");
                var lane=candidates.stream().filter(l->l.id().equals(spec.laneId())).findFirst().orElseGet(()->candidates.stream()
                        .min(Comparator.comparingDouble(l->row.at(l.center()).distance(spec.freePosition()))).orElseThrow());
                if(!port.available(lane))throw new IllegalArgumentException("该车道已被续接，请选择相邻的空闲车道");
                int count=profile==null?1:Math.max(1,LaneTapers.lanes(profile).size());
                var ordered=new ArrayList<>(candidates);ordered.sort(Comparator.comparingDouble(LaneTapers.Lane::center));
                int size=Math.min(count,ordered.size()),selected=ordered.indexOf(lane),first=Math.max(0,Math.min(selected-size/2,ordered.size()-size));
                if(port.partial()){
                    // Never bridge a claimed lane by removing it from the ordered list.
                    if(count>size)throw new IllegalArgumentException("该方向没有足够的连续空闲车道");
                    int choice=-1;
                    for(int i=Math.max(0,selected-size+1);i<=Math.min(selected,ordered.size()-size);i++){
                        var group=ordered.subList(i,i+size);
                        if(group.stream().allMatch(port::available)&&(size==1||LaneTapers.adjacent(group.get(0),group.get(1)))){choice=i;break;}
                    }
                    if(choice<0)throw new IllegalArgumentException("所选车道组已被续接，请选择连续的空闲车道");
                    first=choice;
                }
                // A two-lane continuation occupies the adjacent group that
                // contains the chosen lane, rather than the road median.
                var low=ordered.get(first);var high=ordered.get(first+size-1);
                var center=row.at(low.center()-low.width()/2).mix(row.at(high.center()+high.width()/2),.5);
                var motor=profile==null?List.<LaneTapers.Lane>of():LaneTapers.lanes(profile);
                double motorCenter=motor.isEmpty()?0:(motor.stream().mapToDouble(l->l.center()-l.width()/2).min().orElse(0)
                        +motor.stream().mapToDouble(l->l.center()+l.width()/2).max().orElse(0))/2;
                double shift=-direction*motorCenter;
                var position=new Point3(center.x()+row.rightX()*shift,center.y()+row.crossGrade()*shift+lane.height(),center.z()+row.rightZ()*shift);
                var normalized=new TerminalSpec(TerminalKind.FREE_NODE,host.edge().id(),host.edge().alignment(),host.edge().paintPhase()+meter,
                        lane.id(),outerSide(host.edge().profile(),lane),spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),position,node.id()).withDivider(spec.divider());
                return new ResolvedTerminal(normalized,host,lane,meter,atEnd?1:0,position,tangent);
            }
            return new ResolvedTerminal(spec,host,null,0,0,node==null?spec.freePosition():node.position(),tangent);
        }
        var host=hostAt(spec,graph);
        if(host==null)throw new IllegalArgumentException("匝道宿主道路已删除，请重新选择端头");
        var ribbon=host.ribbon();double meter=clamp(spec.hostStation()-host.edge().paintPhase(),0,ribbon.length());
        var row=ribbon.station(meter);var lanes=LaneTapers.lanes(host.edge().profile());
        if(lanes.isEmpty())throw new IllegalArgumentException("端头没有可接入机动车道");
        var lane=lanes.stream().filter(l->l.id().equals(spec.laneId())).findFirst().orElseGet(()->spec.side()<0?lanes.get(0):lanes.get(lanes.size()-1));
        if(spec.oppositeFlow()){
            if(!canChooseArrivalDirection(spec,graph,editingAlignment))throw new IllegalArgumentException("反向借道汇入需要单向主路，请选择单向路段或改为同向汇入");
            var flow=lane.flow();int outside=terminalSide(spec,host.edge().profile(),lane);
            lane=lanes.stream().filter(l->l.flow()==flow).max(Comparator.comparingDouble(l->outside*l.center())).orElse(lane);
        }
        double parameter=parameterAt(host,meter);Point3 tangent=unitXZ(host.curve().tangent(parameter));
        Point3 position;
        if(spec.kind()==TerminalKind.SURFACE_JUNCTION){
            position=row.center();tangent=new Point3(0,0,0);
        }else{
            int side=terminalSide(spec,host.edge().profile(),lane);var motor=profile==null?List.of(lane):LaneTapers.lanes(profile);
            double width=profile==null?lane.width():motor.stream().mapToDouble(LaneTapers.Lane::width).sum();
            double motorCenter=profile==null?0:(motor.stream().mapToDouble(l->l.center()-l.width()/2).min().orElse(0)+motor.stream().mapToDouble(l->l.center()+l.width()/2).max().orElse(0))/2;
            int direction=(terminalFlow(spec,lane,departure)==CrossSection.Flow.REVERSE?-1:1)*(reverseFlow?-1:1);
            double offset=lane.center();
            boolean add=spec.taperMode()==TaperMode.AUXILIARY||!departure;
            if(spec.kind()==TerminalKind.RAMP_FORK)add=!departure;
            if(add)offset+=side*(lane.width()+width)/2;
            else offset-=side*Math.max(0,width-lane.width())/2;
            if(add){
                var outside=row.at(lane.center()+side*lane.width()/2);double extend=side*(width/2+(spec.oppositeFlow()?spec.divider().width:0))-direction*motorCenter;
                position=new Point3(outside.x()+row.rightX()*extend,outside.y()+row.crossGrade()*extend+lane.height(),outside.z()+row.rightZ()*extend);
            }else{
                var motorPosition=row.at(offset);double shift=-direction*motorCenter;
                position=new Point3(motorPosition.x()+row.rightX()*shift,motorPosition.y()+row.crossGrade()*shift+lane.height(),motorPosition.z()+row.rightZ()*shift);
            }
            tangent=tangent.mul(direction);
        }
        var normalized=new TerminalSpec(spec.kind(),host.edge().id(),host.edge().alignment(),host.edge().paintPhase()+meter,lane.id(),spec.oppositeFlow()||spec.side()==0?terminalSide(spec,host.edge().profile(),lane):spec.side(),spec.taperMode(),spec.taperLength(),spec.noseGuardLength(),position,spec.snapNodeId(),spec.oppositeFlow()).withDivider(spec.divider());
        return new ResolvedTerminal(normalized,host,lane,meter,parameter,position,tangent);
    }
    private static RoadGraph.Segment hostAt(TerminalSpec spec,RoadGraph graph){
        RoadGraph.Segment host=null;double best=Double.POSITIVE_INFINITY;
        for(var edge:graph.edges())if(matches(spec,edge)){
            var road=graph.segment(edge.id());double local=spec.hostStation()-edge.paintPhase();
            double distance=Math.max(0,Math.max(-local,local-road.ribbon().length()));
            if(distance<best-EPS||Math.abs(distance-best)<EPS&&edge.id().equals(spec.hostRoadId())){best=distance;host=road;}
        }
        return host;
    }
    private static boolean matches(TerminalSpec spec,RoadGraph.Edge edge){return edge.id().equals(spec.hostRoadId())||spec.hostAlignmentId()!=null&&edge.alignment().equals(spec.hostAlignmentId());}
    private static int outerSide(CrossSection profile,LaneTapers.Lane selected){
        if(Roundabouts.ring(profile))return Roundabouts.left(profile)?-1:1;
        var slots=LaneTapers.lanes(profile);double same=slots.stream().filter(l->l.flow()==selected.flow()).mapToDouble(LaneTapers.Lane::center).average().orElse(selected.center());
        var other=slots.stream().filter(l->l.flow()!=selected.flow()).mapToDouble(LaneTapers.Lane::center).average();
        return other.isPresent()&&Math.abs(same-other.getAsDouble())>EPS?(same>other.getAsDouble()?1:-1):(selected.flow()==CrossSection.Flow.FORWARD?1:-1);
    }
    private static Projection project(RoadRibbon ribbon,Point3 point){
        double error=Double.POSITIVE_INFINITY,meter=0;var rows=ribbon.stations();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);var d=b.center().sub(a.center());double den=d.x()*d.x()+d.z()*d.z();
            if(den<EPS)continue;double t=clamp(dotXZ(point.sub(a.center()),d)/den,0,1);var p=a.center().mix(b.center(),t);
            double e=horizontal(p,point);if(e<error){error=e;meter=a.length()+(b.length()-a.length())*t;}
        }
        return new Projection(meter,error);
    }
    private static double parameterAt(RoadGraph.Segment road,double meter){
        if(road.edge().form()!=null||road.edge().interchange()!=null)return clamp(meter/road.ribbon().length(),0,1);
        var samples=road.curve().parameterSamples(.025);double done=0;
        for(int i=1;i<samples.size();i++){double next=done+samples.get(i-1).at().distance(samples.get(i).at());if(meter<=next||i==samples.size()-1)return samples.get(i-1).t()+(samples.get(i).t()-samples.get(i-1).t())*clamp((meter-done)/Math.max(EPS,next-done),0,1);done=next;}
        return 1;
    }

    private record PlanSample(double meter,Point3 point,Point3 tangent) {}
    private static final class Arc {
        final RoadCurve curve;final double from,length;final double[] ts,ms;
        Arc(RoadCurve curve,double from){
            this.curve=curve;this.from=from;var samples=curve.parameterSamples(.006);ts=new double[samples.size()];ms=new double[samples.size()];
            for(int i=0;i<samples.size();i++){ts[i]=samples.get(i).t();if(i>0)ms[i]=ms[i-1]+horizontal(samples.get(i-1).at(),samples.get(i).at());}
            length=ms[ms.length-1];
        }
        double t(double s){s=clamp(s-from,0,length);int at=Arrays.binarySearch(ms,s);if(at>=0)return ts[at];int hi=-at-1,lo=hi-1;if(hi>=ms.length)return 1;return ts[lo]+(ts[hi]-ts[lo])*(s-ms[lo])/Math.max(EPS,ms[hi]-ms[lo]);}
        double s(double t){int at=Arrays.binarySearch(ts,t);if(at>=0)return from+ms[at];int hi=-at-1,lo=hi-1;if(hi>=ts.length)return from+length;return from+ms[lo]+(ms[hi]-ms[lo])*(t-ts[lo])/(ts[hi]-ts[lo]);}
    }
    /** Older continuations can already leave the host plane within a few
     * metres. Fit two tangent circular arcs on the new branch only. The
     * outside of the first arc must clear the neighbour before its grade
     * break. Never move an authored point or accept a folded inner edge. */
    private record Fan(Point3 corner,Point3 exit,Point3 tangent,double handle){}
    private static Fan separate(Surface surface,Point3 next,Collection<RoadGraph.Segment> peers,double reach){
        var end=surface.terminal;
        if(reach<=0||end.spec().snapNodeId()==null||surface.fixedGradient==null)return null;
        Point3 p=flat(end.position()),dir=flat(unitXZ(end.tangent())).mul(surface.beginning?1:-1);
        var right=dir.left();
        double run=dotXZ(next.sub(p),dir);
        if(run<=0)return null;
        var visited=new HashSet<UUID>();
        for(var peer:peers){
            var other=peer.edge().freeRamp();
            if(!ContinuationMouth.at(end.spec(),0,other)||!visited.add(other.alignmentId()))continue;
            double start=Double.POSITIVE_INFINITY,grade=Double.POSITIVE_INFINITY,offset=0;
            for(var part:peers){
                if(!part.edge().alignment().equals(other.alignmentId()))continue;
                var rows=part.ribbon().stations();
                for(int i=0;i<rows.size();i++){
                    var q=rows.get(i).center();double forward=dotXZ(q.sub(p),dir);
                    if(Math.abs(forward)<start){start=Math.abs(forward);offset=dotXZ(p.sub(q),right);}
                    if(i==0)continue;
                    var r=rows.get(i-1).center();
                    double at=Math.min(forward,dotXZ(r.sub(p),dir));
                    if(at>=-EPS&&at<reach&&(Math.abs(q.y()-surface.y(q))>1e-5||Math.abs(r.y()-surface.y(r))>1e-5))
                        grade=Math.min(grade,at);
                }
            }
            double gap=surface.half+other.profile().width()/2-Math.abs(offset);
            if(start>.01||!Double.isFinite(grade)||grade<=EPS||gap<=EPS||gap>1+EPS)continue;
            double sign=Math.signum(offset),d=gap+.035;
            if(sign*dotXZ(next.sub(p),right)<d)continue;
            double span=grade-.02;
            double radius=(span*span+d*d)/(2*d)-surface.half;
            if(radius<=surface.half+.25)continue;
            double theta=2*Math.atan2(d,span);
            var step=dir.mul(radius*Math.sin(theta)).add(right.mul(sign*radius*(1-Math.cos(theta))));
            if(dotXZ(step,dir)*3>=run)continue;
            var turn=dir.mul(Math.cos(theta)).add(right.mul(sign*Math.sin(theta)));
            return new Fan(p.add(step),p.add(step.mul(2)),turn.mul(surface.beginning?1:-1),4*radius*Math.tan(theta/4)/3);
        }
        return null;
    }

    /**
     * The first real waypoint can be straight ahead, or even on the other
     * side of the neighbour. In either case the two paved edges must have
     * separated before either leaves the port plane. Test a tangent S offset
     * in the socket's frame. Its control points are temporary, never edits to
     * the user's points. The later crossing, if any, is surveyed afresh.
     */
    private static List<Fan> offsets(Surface surface,Point3 next,Collection<RoadGraph.Segment> peers,double reach){
        var end=surface.terminal;
        if(reach<=EPS||end.spec().snapNodeId()==null)return List.of();
        var p=flat(end.position());
        var dir=flat(unitXZ(end.tangent())).mul(surface.beginning?1:-1);
        var normal=dir.left();
        double run=dotXZ(next.sub(p),dir);
        if(run<=EPS)return List.of();
        var result=new LinkedHashSet<Fan>();
        var seen=new HashSet<UUID>();
        for(var peer:peers){
            var sibling=peer.edge().freeRamp();
            if(!ContinuationMouth.at(end.spec(),0,sibling)||!seen.add(sibling.alignmentId()))continue;
            // Use the actual socket, never the projection of a loop that comes back later.
            boolean reverse=Objects.equals(end.spec().snapNodeId(),sibling.endTerminal().snapNodeId());
            double length=sibling.surfaceFrames().isEmpty()?0:sibling.surfaceFrames().get(sibling.surfaceFrames().size()-1).station();
            var parts=peers.stream().filter(s->s.edge().alignment().equals(sibling.alignmentId()))
                    .sorted(Comparator.comparingDouble(s->s.edge().paintPhase())).toList();
            var port=parts.get(reverse?parts.size()-1:0);
            var ribbon=port.ribbon();
            double at=(reverse?length:0)-port.edge().paintPhase();
            if(at<-.05||at>ribbon.length()+.05)continue;
            var socket=ribbon.station(clamp(at,0,ribbon.length())).center();
            double side=dotXZ(p.sub(socket),normal);
            if(Math.abs(side)<EPS)continue;
            double half=surface.half+sibling.profile().width()/2;
            double away=Math.signum(side),gap=half-Math.abs(side);
            double span=Math.min(run*.44,Math.max(TerminalSpec.DEFAULT_GUARD*2,half*4));
            // Measure the grade break and the inside sweep of the adjoining
            // ribbon across edge splits. A curved neighbour can close the gap
            // even on flat ground. The final fitted triangles are authoritative.
            double drift=0;
            for(var part:parts){
                var rows=part.ribbon().stations();
                for(int i=1;i<rows.size();i++){
                    var a=rows.get(i-1);var b=rows.get(i);
                    double s=part.edge().paintPhase()+(reverse?b:a).length();
                    if((reverse?length-s:s)>Math.min(reach+half,run))continue;
                    var u=a.center();var v=b.center();
                    double near=Math.min(dotXZ(u.sub(p),dir),dotXZ(v.sub(p),dir));
                    if(near>=-EPS&&(Math.abs(u.y()-surface.y(u))>1e-5||Math.abs(v.y()-surface.y(v))>1e-5))
                        span=Math.min(span,near-.15);
                    for(var q:List.of(u,v)){
                        double x=dotXZ(q.sub(p),dir);
                        if(x>=0&&x<run*.8)drift=Math.max(drift,away*dotXZ(q.sub(socket),normal));
                    }
                }
            }
            if(span<=EPS)continue;
            double base=Math.max(0,gap)+.08;
            for(double move:new double[]{base,base+drift,base+drift+surface.half,base+drift+surface.half*2}){
                if(move>=span)continue;
                // For a symmetric pair of circular arcs spanning L by h,
                // the corner is at (L/2,h/2) and R=(L²+h²)/(4h).
                double radius=(span*span+move*move)/(4*move);
                if(radius<=surface.half+.25)continue;
                double angle=2*Math.atan2(move,span);
                var delta=dir.mul(span).add(normal.mul(away*move));
                var turn=dir.mul(Math.cos(angle)).add(normal.mul(away*Math.sin(angle)));
                result.add(new Fan(p.add(delta.mul(.5)),p.add(delta),turn.mul(surface.beginning?1:-1),4*radius*Math.tan(angle/4)/3));
            }
            // Where the user's next point is on the far side, an early return
            // would cross in the guard itself. A longer free curve gives both
            // elevation branches room to reach clearance before crossing.
            double lead=Math.min(run*.365,3*TerminalSpec.DEFAULT_GUARD);
            for(double k:new double[]{1.2,2,3.2,4}){
                double shift=half*k;
                if(shift<=lead*.6)result.add(new Fan(null,p.add(dir.mul(lead)).add(normal.mul(away*shift)),null,0));
            }
        }
        return List.copyOf(result);
    }
    private static double maximumGrade(List<RoadCurve> curves){
        double grade=0;
        for(var c:curves)for(int i=0;i<=16;i++){
            var t=c.tangent(i/16.);
            grade=Math.max(grade,Math.abs(t.y())/Math.max(EPS,horizontalLength(t)));
        }
        return grade;
    }
    private static final class Horizontal {
        final List<Arc> arcs=new ArrayList<>();final List<Double> waypointMeters=new ArrayList<>();double length;
        Horizontal(List<Point3> points,List<Double> tension,Point3 firstTangent,Point3 lastTangent){this(points,tension,firstTangent,lastTangent,0,0);}
        Horizontal(List<Point3> original,List<Double> originalTension,Point3 firstTangent,Point3 lastTangent,double startLead,double endLead){
            this(original,originalTension,firstTangent,lastTangent,startLead,endLead,false,false,null,null);
        }
        Horizontal(List<Point3> original,List<Double> originalTension,Point3 firstTangent,Point3 lastTangent,double startLead,double endLead,boolean fromNode,boolean toNode,Fan first,Fan last){
            var points=new ArrayList<>(original);var tension=new ArrayList<>(originalTension);var authored=new ArrayList<Integer>();
            for(int i=1;i<original.size()-1;i++)authored.add(i);
            if(first!=null)startLead=0;
            if(last!=null)endLead=0;
            if(startLead>0){var lead=points.get(0).add(flat(unitXZ(firstTangent)).mul(startLead));if(horizontal(lead,points.get(1))<.02)startLead=0;else{points.add(1,lead);tension.add(1,1d);for(int i=0;i<authored.size();i++)authored.set(i,authored.get(i)+1);}}
            if(endLead>0){var lead=points.get(points.size()-1).sub(flat(unitXZ(lastTangent)).mul(endLead));if(horizontal(lead,points.get(points.size()-2))<.02)endLead=0;else{points.add(points.size()-1,lead);tension.add(tension.size()-1,1d);}}
            if(first!=null&&first.corner()==null){
                points.add(1,first.exit());tension.add(1,1d);
                for(int i=0;i<authored.size();i++)authored.set(i,authored.get(i)+1);
                first=null;
            }
            if(last!=null&&last.corner()==null){
                points.add(points.size()-1,last.exit());tension.add(tension.size()-1,1d);
                last=null;
            }
            if(first!=null){
                points.add(1,first.exit());points.add(1,first.corner());tension.addAll(1,List.of(1d,1d));
                for(int i=0;i<authored.size();i++)authored.set(i,authored.get(i)+2);
            }
            if(last!=null){
                points.add(points.size()-1,last.exit());points.add(points.size()-1,last.corner());
                tension.addAll(tension.size()-1,List.of(1d,1d));
            }
            var tangents=new ArrayList<Point3>();
            for(int i=0;i<points.size();i++){
                Point3 v;
                if(i==0)v=horizontalLength(firstTangent)>EPS?unitXZ(firstTangent):unitXZ(points.get(1).sub(points.get(0)));
                else if(i==points.size()-1)v=horizontalLength(lastTangent)>EPS?unitXZ(lastTangent):unitXZ(points.get(i).sub(points.get(i-1)));
                else if(first!=null&&i<=2)v=i==1?first.tangent():unitXZ(firstTangent);
                else if(last!=null&&i>=points.size()-3)v=i==points.size()-2?last.tangent():unitXZ(lastTangent);
                else if(i==1&&(startLead>0||fromNode&&parallelLead(points.get(1).sub(points.get(0)),firstTangent)))v=unitXZ(firstTangent);
                else if(i==points.size()-2&&(endLead>0||toNode&&parallelLead(points.get(i+1).sub(points.get(i)),lastTangent)))v=unitXZ(lastTangent);
                else{
                    var a=unitXZ(points.get(i).sub(points.get(i-1)));var b=unitXZ(points.get(i+1).sub(points.get(i)));
                    v=unitXZ(a.add(b));if(horizontalLength(v)<EPS)v=unitXZ(points.get(i+1).sub(points.get(i-1)));
                    if(horizontalLength(v)<EPS)v=a;
                }
                tangents.add(v);
            }
            for(int i=0;i<points.size()-1;i++){
                double distance=horizontal(points.get(i),points.get(i+1));
                double out=Math.min(distance*.48,distance/3*tension.get(i));double in=Math.min(distance*.48,distance/3*tension.get(i+1));
                var a=flat(points.get(i));var b=flat(points.get(i+1));
                // The next point's outgoing heading must not pull the first
                // Bézier handle back across the neighbouring continuation.
                if(fromNode&&first==null&&i==0&&points.size()>2)in=fanHandle(in,b.sub(a),tangents.get(i),tangents.get(i+1));
                if(toNode&&last==null&&i==points.size()-2&&points.size()>2)out=fanHandle(out,b.sub(a),tangents.get(i+1),tangents.get(i));
                if(first!=null&&i<2)in=out=first.handle();
                if(last!=null&&i>=points.size()-3)in=out=last.handle();
                var c=new RoadCurve(a,a.add(flat(tangents.get(i)).mul(out)),b.sub(flat(tangents.get(i+1)).mul(in)),b);
                var arc=new Arc(c,length);arcs.add(arc);length+=arc.length;if(authored.contains(i+1))waypointMeters.add(length);
            }
        }
        private static boolean parallelLead(Point3 chord,Point3 port){
            return dotXZ(chord,port)>EPS&&Math.abs(dotXZ(chord,port.left()))<=EPS;
        }
        private static double fanHandle(double handle,Point3 chord,Point3 port,Point3 next){
            var lateral=port.left();
            double shift=dotXZ(chord,lateral),turn=dotXZ(next,lateral);
            return shift*turn>EPS?Math.min(handle,.65*shift/turn):handle;
        }
        PlanSample at(double meter){
            meter=clamp(meter,0,length);Arc arc=arcs.get(arcs.size()-1);for(var a:arcs)if(meter<=a.from+a.length+EPS){arc=a;break;}
            double t=arc.t(meter);return new PlanSample(meter,arc.curve.at(t),unitXZ(arc.curve.tangent(t)));
        }
        List<PlanSample> samples(double step){
            var meters=new TreeSet<Double>();meters.add(0d);meters.add(length);for(var a:arcs){meters.add(a.from);meters.add(a.from+a.length);}
            int n=Math.max(1,(int)Math.ceil(length/step));if(n>20000)throw new IllegalArgumentException("匝道长度超出预览资源预算");
            for(int i=1;i<n;i++)meters.add(length*i/n);return meters.stream().map(this::at).toList();
        }
    }
    private static final class Surface {
        final ResolvedTerminal terminal;final List<RoadGraph.Segment> hosts;final Map<UUID,RoadRibbon> ribbons=new HashMap<>();final Point3 fixedGradient;final double fixedIntercept;final double half;final boolean beginning;final double total;
        Surface(ResolvedTerminal t,RoadGraph graph,double half,boolean beginning,double total){
            terminal=t;this.half=half;this.beginning=beginning;this.total=total;
            hosts=t.host()==null?List.of():graph.edges().stream().filter(e->e.alignment().equals(t.host().edge().alignment())).map(e->graph.segment(e.id())).toList();
            for(var h:hosts)ribbons.put(h.edge().id(),h.ribbon());
            Point3 fixed=null;double intercept=0;
            if(t.host()!=null){
                var row=ribbons.get(t.host().edge().id()).station(t.localStation());var tangent=unitXZ(t.host().curve().tangent(t.parameter()));
                var candidate=new Point3(tangent.x()*tangent.y()+row.rightX()*row.crossGrade(),0,tangent.z()*tangent.y()+row.rightZ()*row.crossGrade());
                double constant=t.position().y()-candidate.x()*t.position().x()-candidate.z()*t.position().z();boolean planar=true;
                for(var h:hosts)for(var r:ribbons.get(h.edge().id()).stations())for(double lateral:new double[]{-h.edge().profile().width()/2,0,h.edge().profile().width()/2}){
                    var p=r.at(lateral);double lift=t.lane()==null?0:t.lane().height();
                    if(Math.abs(p.y()+lift-(candidate.x()*p.x()+candidate.z()*p.z()+constant))>1e-7)planar=false;
                }
                if(planar){fixed=candidate;intercept=constant;}
            }
            fixedGradient=fixed;fixedIntercept=intercept;
        }
        boolean joined(){return terminal.host()!=null&&(terminal.spec().tangentLocked()||terminal.spec().kind()==TerminalKind.SURFACE_JUNCTION||terminal.spec().snapNodeId()!=null);}
        RoadGraph.Segment nearest(Point3 p){RoadGraph.Segment best=terminal.host();double distance=Double.POSITIVE_INFINITY;for(var h:hosts){var q=project(ribbons.get(h.edge().id()),p);if(q.error()<distance){distance=q.error();best=h;}}return best;}
        double y(Point3 p){
            if(fixedGradient!=null)return fixedGradient.x()*p.x()+fixedGradient.z()*p.z()+fixedIntercept;
            var host=nearest(p);if(host==null)return terminal.position().y();var path=ribbons.get(host.edge().id());var proj=project(path,p);var row=path.station(proj.meter());
            double t=parameterAt(host,proj.meter());var tangent=host.curve().tangent(t);double len=horizontalLength(tangent);
            double along=len<EPS?0:dotXZ(p.sub(row.center()),tangent)/len;
            double across=(p.x()-row.center().x())*row.rightX()+(p.z()-row.center().z())*row.rightZ();
            double height=terminal.lane()==null?0:terminal.lane().height();
            return row.center().y()+across*row.crossGrade()+along*(len<EPS?0:tangent.y()/len)+height;
        }
        Point3 gradient(Point3 p){
            if(fixedGradient!=null)return fixedGradient;
            double d=.02;
            double gx=(y(new Point3(p.x()+d,p.y(),p.z()))-y(new Point3(p.x()-d,p.y(),p.z())))/(2*d);
            double gz=(y(new Point3(p.x(),p.y(),p.z()+d))-y(new Point3(p.x(),p.y(),p.z()-d)))/(2*d);
            return new Point3(gx,0,gz);
        }
        boolean overlaps(Point3 p,Point3 section){
            var h=nearest(p);if(h==null)return false;var path=ribbons.get(h.edge().id());var proj=project(path,p);var row=path.station(proj.meter());
            var t=h.curve().tangent(parameterAt(h,proj.meter()));double along=dotXZ(p.sub(row.center()),unitXZ(t));
            // At a continuation the end plane is flat. A round cap of
            // radius half would consume up to half a lane of free run.
            double reach=section==null?half:half*Math.abs(dotXZ(section,unitXZ(t)));
            if((proj.meter()<EPS&&along< -reach-EPS)||(proj.meter()>path.length()-EPS&&along>reach+EPS))return false;
            double lateral=(p.x()-row.center().x())*row.rightX()+(p.z()-row.center().z())*row.rightZ();
            // An auxiliary lane changes the nominal profile width and its centre. Use
            // the actual mapped ribbon boundaries, including collapsed taper lanes.
            var left=row.at(-h.edge().profile().width()/2).sub(row.center());
            var right=row.at(h.edge().profile().width()/2).sub(row.center());
            double lo=left.x()*row.rightX()+left.z()*row.rightZ(),hi=right.x()*row.rightX()+right.z()*row.rightZ();
            return lateral+half>Math.min(lo,hi)+1e-6&&lateral-half<Math.max(lo,hi)-1e-6;
        }
        double contact(Horizontal path,boolean continuation){
            if(!joined())return 0;
            double nose=0;boolean seen=false;
            for(var sample:path.samples(.75)){
                double distance=sample.meter();var row=beginning?sample:path.at(total-distance);
                boolean overlap=overlaps(row.point(),continuation?row.tangent().left():null);
                if(overlap){nose=distance;seen=true;}else if(seen||distance>terminal.spec().noseGuardLength()){break;}
            }
            return nose;
        }
        double guard(double nose){
            if(!joined())return 0;
            double after=terminal.spec().tangentLocked()?terminal.spec().noseGuardLength():2;
            return Math.min(total,Math.max(after,nose+after));
        }
        boolean owns(RoadGraph.Segment other,double meter,double guard){
            double distance=beginning?meter:total-meter;
            if(terminal.host()==null||!other.edge().alignment().equals(terminal.host().edge().alignment()))return false;
            if(joined())return distance<=guard+EPS;
            double mouth=terminal.spec().kind()==TerminalKind.SURFACE_JUNCTION?other.edge().profile().width()/2+half+2:half+2;
            return distance<=mouth;
        }
    }
    private record Knot(double s,double y,boolean hard,Double slope) {}
    /** Monotone cubic Hermite avoids phantom humps between unchanged equal-height constraints. */
    private static final class Elevation {
        final double[] s,y,m;
        Elevation(Collection<Knot> knots){
            var list=knots.stream().sorted(Comparator.comparingDouble(Knot::s)).toList();int n=list.size();s=new double[n];y=new double[n];m=new double[n];
            for(int i=0;i<n;i++){s[i]=list.get(i).s;y[i]=list.get(i).y;}
            var d=new double[n-1];for(int i=0;i<n-1;i++)d[i]=(y[i+1]-y[i])/Math.max(EPS,s[i+1]-s[i]);
            for(int i=0;i<n;i++){
                if(list.get(i).slope()!=null)m[i]=list.get(i).slope();
                else if(i==0)m[i]=d[0];else if(i==n-1)m[i]=d[n-2];
                else if(d[i-1]*d[i]<=0)m[i]=0;
                else{double h0=s[i]-s[i-1],h1=s[i+1]-s[i],w1=2*h1+h0,w2=h1+2*h0;m[i]=(w1+w2)/(w1/d[i-1]+w2/d[i]);}
            }
        }
        double y(double at){
            if(at<=s[0])return y[0]+m[0]*(at-s[0]);if(at>=s[s.length-1])return y[y.length-1]+m[m.length-1]*(at-s[s.length-1]);
            int i=Arrays.binarySearch(s,at);if(i>=0)return y[i];i=-i-2;double h=s[i+1]-s[i],t=(at-s[i])/h;
            return (2*t*t*t-3*t*t+1)*y[i]+(t*t*t-2*t*t+t)*h*m[i]+(-2*t*t*t+3*t*t)*y[i+1]+(t*t*t-t*t)*h*m[i+1];
        }
    }
    private record Obstacle(double meter,double below,double above,Point3 point,RoadGraph.Segment host) {}
    private record Crossing(RoadGraph.Segment host,List<Obstacle> points) {}
    private static List<Obstacle> obstacles(Horizontal path,List<RoadGraph.Segment> candidates,FreeRampDraft draft,Surface a,Surface b,double ga,double gb){
        var faces=new ArrayList<RoadEnvelope.Deck>();var owners=new IdentityHashMap<RoadEnvelope.Deck,RoadGraph.Segment>();
        for(var host:candidates)for(var face:RoadEnvelope.decks(host.ribbon(),host.edge().profile(),host.edge().clearance())){faces.add(face);owners.put(face,host);}
        var index=new DeckClipIndex(faces);var result=new ArrayList<Obstacle>();double half=draft.profile().width()/2;
        double top=draft.profile().bands().stream().mapToDouble(CrossSection.Band::height).max().orElse(0);
        var nearby=new ArrayList<RoadEnvelope.Deck>();var samples=path.samples(SAMPLE);var present=new ArrayList<Set<UUID>>();
        for(var sample:samples){
            var right=sample.tangent().left();var left=sample.point().sub(right.mul(half));var end=sample.point().add(right.mul(half));nearby.clear();index.collect(left,end,left,end,nearby);
            var ranges=new LinkedHashMap<UUID,double[]>();var roads=new HashMap<UUID,RoadGraph.Segment>();
            for(var face:nearby){
                var host=owners.get(face);if(a.owns(host,sample.meter(),ga)||b.owns(host,sample.meter(),gb))continue;
                var cover=RoadEnvelope.projectedLine(left,end,face);if(cover==null||cover[1]-cover[0]<1e-8)continue;
                double y0=face.yAt(left.mix(end,cover[0])),y1=face.yAt(left.mix(end,cover[1]));
                double clearance=Math.max(draft.clearance(),host.edge().clearance());
                double lower=Math.min(y0,y1)-face.thickness()-clearance-top;
                double upper=Math.max(y0,y1)+clearance+RoadEnvelope.THICKNESS;
                var limits=ranges.computeIfAbsent(host.edge().id(),id->new double[]{Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY});
                limits[0]=Math.min(limits[0],lower);limits[1]=Math.max(limits[1],upper);roads.put(host.edge().id(),host);
            }
            present.add(Set.copyOf(ranges.keySet()));
            for(var entry:ranges.entrySet())result.add(new Obstacle(sample.meter(),entry.getValue()[0],entry.getValue()[1],sample.point(),roads.get(entry.getKey())));
        }
        // Sweep between stations as well: a narrow perpendicular road can fit entirely between two samples.
        for(int i=1;i<samples.size();i++){
            var first=samples.get(i-1);var last=samples.get(i);var ar=first.tangent.left().mul(half);var br=last.tangent.left().mul(half);
            // Interpolate station through the XZ clipper's unused Y coordinate.
            // Projecting onto the centre chord moves the corners of a curved
            // row off their station, producing two clearance knots millimetres apart.
            var start=new Point3(first.point.x(),first.meter,first.point.z());
            var end=new Point3(last.point.x(),last.meter,last.point.z());
            var al=start.sub(ar);var ah=start.add(ar);var bl=end.sub(br);var bh=end.add(br);
            nearby.clear();index.collect(al,ah,bl,bh,nearby);var events=new LinkedHashMap<UUID,double[]>();var hosts=new HashMap<UUID,RoadGraph.Segment>();
            for(var face:nearby){
                var host=owners.get(face);var id=host.edge().id();if(present.get(i-1).contains(id)&&present.get(i).contains(id))continue;
                for(var quad:List.of(new RoadEnvelope.Deck(al,ah,bh,0,0),new RoadEnvelope.Deck(al,bh,bl,0,0))){
                    var overlap=RoadEnvelope.overlap(quad,face);if(!RoadEnvelope.hasArea(overlap))continue;
                    double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY,from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY;
                    for(var p:overlap){
                        double at=clamp(p.y(),first.meter,last.meter);
                        from=Math.min(from,at);to=Math.max(to,at);
                        double y=face.yAt(p);low=Math.min(low,y);high=Math.max(high,y);
                    }
                    if(a.owns(host,(from+to)/2,ga)||b.owns(host,(from+to)/2,gb))continue;
                    double clearance=Math.max(draft.clearance(),host.edge().clearance());
                    var e=events.computeIfAbsent(id,k->new double[]{Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY});
                    e[0]=Math.min(e[0],from);e[1]=Math.max(e[1],to);e[2]=Math.min(e[2],low-face.thickness()-clearance-top);e[3]=Math.max(e[3],high+clearance+RoadEnvelope.THICKNESS);hosts.put(id,host);
                }
            }
            for(var event:events.entrySet()){var e=event.getValue();for(double at:new double[]{e[0],(e[0]+e[1])/2,e[1]})result.add(new Obstacle(at,e[2],e[3],path.at(at).point(),hosts.get(event.getKey())));}
        }
        return result;
    }
    private static List<Crossing> crossings(List<Obstacle> obstacles){
        var byHost=new LinkedHashMap<UUID,List<Obstacle>>();for(var o:obstacles)byHost.computeIfAbsent(o.host.edge().id(),k->new ArrayList<>()).add(o);
        var result=new ArrayList<Crossing>();
        for(var list:byHost.values()){
            list.sort(Comparator.comparingDouble(Obstacle::meter));var group=new ArrayList<Obstacle>();double last=-1e9;
            for(var o:list){
                if(o.meter-last>SAMPLE*2.01&&!group.isEmpty()){result.add(new Crossing(group.get(0).host,List.copyOf(group)));group.clear();}
                if(!group.isEmpty()&&o.meter-last<=EPS){
                    // Keep both clearance bounds at a shared survey/sweep row.
                    var prev=group.get(group.size()-1);
                    group.set(group.size()-1,new Obstacle(prev.meter,Math.min(prev.below,o.below),Math.max(prev.above,o.above),prev.point,prev.host));
                }else{group.add(o);last=o.meter;}
            }
            if(!group.isEmpty())result.add(new Crossing(group.get(0).host,List.copyOf(group)));
        }
        result.sort(Comparator.comparingDouble(c->c.points.get(0).meter));return result;
    }
    private static double derivative(java.util.function.DoubleUnaryOperator fn,double at,double total){double lo=Math.max(0,at-.01),hi=Math.min(total,at+.01);return (fn.applyAsDouble(hi)-fn.applyAsDouble(lo))/Math.max(EPS,hi-lo);}

    /** Pointer feedback only. No graph-wide collision scan or construction planning is done here.
     * A background solve must still approve the draft before construction. */
    public static Result preview(FreeRampDraft draft,RoadGraph graph){
        ResolvedTerminal a,b;
        try{a=resolve(draft.startTerminal(),graph,draft.reverseFlow(),draft.profile(),!draft.reverseFlow(),draft.alignmentId());b=resolve(draft.endTerminal(),graph,draft.reverseFlow(),draft.profile(),draft.reverseFlow(),draft.alignmentId());}
        catch(IllegalArgumentException ex){return new Result(draft,null,null,List.of(),List.of(new Issue(draft.startTerminal().freePosition(),ex.getMessage(),true)),0,0);}
        var points=new ArrayList<Point3>();var tensions=new ArrayList<Double>();points.add(a.position());tensions.add(1d);
        for(var wp:draft.waypoints()){points.add(wp.position());tensions.add(wp.tension());}points.add(b.position());tensions.add(1d);
        for(int i=1;i<points.size();i++)if(horizontal(points.get(i-1),points.get(i))<.02)return new Result(draft,a,b,List.of(),List.of(),0,0);
        var path=horizontal(draft,a,b,points,tensions);
        var knots=new TreeMap<Double,Knot>();
        knots.put(0d,new Knot(0,a.position().y(),true,a.spec().tangentLocked()?a.tangent().y():null));
        knots.put(path.length,new Knot(path.length,b.position().y(),true,b.spec().tangentLocked()?b.tangent().y():null));
        for(int i=0;i<draft.waypoints().size();i++){
            var wp=draft.waypoints().get(i);double s=path.waypointMeters.get(i),baseline=a.position().y()+(b.position().y()-a.position().y())*s/path.length;
            double y=wp.elevationMode()==ElevationMode.RELATIVE?baseline+wp.position().y():wp.elevationMode()==ElevationMode.AUTO&&draft.autoElevation()?baseline:wp.position().y();
            knots.put(s,new Knot(s,y,true,null));
        }
        var elevation=new Elevation(knots.values());var curves=new ArrayList<RoadCurve>();
        for(var arc:path.arcs){
            var c=arc.curve;double y0=elevation.y(arc.from),y1=elevation.y(arc.from+arc.length);
            double d0=derivative(elevation::y,arc.from,path.length)*horizontalLength(c.tangent(0));
            double d1=derivative(elevation::y,arc.from+arc.length,path.length)*horizontalLength(c.tangent(1));
            curves.add(new RoadCurve(new Point3(c.start().x(),y0,c.start().z()),new Point3(c.out().x(),y0+d0/3,c.out().z()),new Point3(c.in().x(),y1-d1/3,c.in().z()),new Point3(c.end().x(),y1,c.end().z())));
        }
        return new Result(draft,a,b,curves,List.of(),0,0);
    }

    /** Measure the first continuous contact with each sibling over its curve cuts.
     * Only this connected component inherits the host plane. Later crossings
     * on the same alignment remain normal clearance constraints. */
    private static double joint(ResolvedTerminal end,boolean start,double total,List<Obstacle> obstacles,Map<UUID,RoadGraph.Segment> deferred){
        if(end.spec().snapNodeId()==null)return 0;
        var groups=new LinkedHashMap<UUID,List<Obstacle>>();
        for(var o:obstacles){
            var peer=o.host.edge().freeRamp();
            if(ContinuationMouth.at(end.spec(),0,peer))groups.computeIfAbsent(peer.alignmentId(),id->new ArrayList<>()).add(o);
        }
        var handled=Collections.newSetFromMap(new IdentityHashMap<Obstacle,Boolean>());
        double result=0;
        for(var group:groups.values()){
            group.sort(Comparator.comparingDouble(o->start?o.meter:total-o.meter));
            double last=0;
            for(var o:group){
                double d=start?o.meter:total-o.meter;
                if(d-last>SAMPLE+1e-5)break;
                last=d;
                deferred.put(o.host.edge().id(),o.host);
                handled.add(o);
                // Include the short chord between the last sample and the
                // clipped edge. Exact fitted motor and deck checks still follow.
                result=Math.max(result,Math.min(total,d+SAMPLE));
            }
        }
        if(!handled.isEmpty())obstacles.removeIf(handled::contains);
        return result;
    }

    // At a later crossing with a climbing continuation the extremal deck
    // corner can change much faster than the roadway itself. Propagate its
    // clearance requirement in both directions. Underpasses only move lower,
    // overpasses only higher. Leave room for a zero-slope Hermite transition.
    private static double[] crossingEnvelope(List<Obstacle> points,boolean over){
        int n=points.size();
        double[] y=new double[n];
        for(int i=0;i<n;i++)y[i]=over?points.get(i).above:-points.get(i).below;
        double grade=.145/1.5;
        for(int i=1;i<n;i++)y[i]=Math.max(y[i],y[i-1]-grade*(points.get(i).meter-points.get(i-1).meter));
        for(int i=n-2;i>=0;i--)y[i]=Math.max(y[i],y[i+1]-grade*(points.get(i+1).meter-points.get(i).meter));
        return y;
    }

    /** Feasible heights at a station. Keep the gaps between the bands: taking
     * just min/max would incorrectly connect the two sides through a deck. */
    private record Band(double lo,double hi) {}
    private static final class Section {
        final double s;
        final List<Obstacle> decks=new ArrayList<>();
        List<Band> reachable;
        Knot anchor;
        Section(double s){this.s=s;}
        void project(Section previous,double slope,double margin,FreeRampDraft draft){
            var active=new ArrayList<Band>();
            if(previous==null)active.add(new Band(anchor.y,anchor.y));
            else {
                double delta=(s-previous.s)*slope;
                for(var b:previous.reachable){
                    double low=b.lo-delta,high=b.hi+delta;
                    if(!active.isEmpty()&&active.get(active.size()-1).hi>=low-EPS){
                        var last=active.remove(active.size()-1);low=last.lo;
                    }
                    active.add(new Band(low,high));
                }
                if(anchor!=null){
                    boolean possible=active.stream().anyMatch(b->anchor.y>=b.lo-EPS&&anchor.y<=b.hi+EPS);
                    active.clear();if(possible)active.add(new Band(anchor.y,anchor.y));
                }
            }
            for(var o:decks){
                var left=new ArrayList<Band>();
                double under=o.below-margin,over=o.above+margin;
                for(var b:active){
                    if(b.lo<=under&&draft.structure()!=RoadGraph.Structure.ELEVATED)
                        left.add(new Band(b.lo,Math.min(b.hi,under)));
                    if(b.hi>=over&&!draft.structure().tunnel())
                        left.add(new Band(Math.max(b.lo,over),b.hi));
                }
                active=left;
            }
            reachable=active;
        }
        double nearest(double wanted,double low,double high){
            double best=Double.NaN,cost=Double.POSITIVE_INFINITY;
            for(var b:reachable){
                double l=Math.max(b.lo,low),h=Math.min(b.hi,high);
                if(l>h+EPS)continue;
                double y=anchor==null?clamp(wanted,l,h):anchor.y;
                if(Math.abs(y-wanted)<cost){cost=Math.abs(y-wanted);best=y;}
            }
            return best;
        }
    }

    /** Solve the whole vertical corridor, including both sides of a crossing
     * and all intervening manual controls, before inserting any automatic Y.
     * Short cubic easing at the ends of a long grade leaves most of the
     * distance for the actual ascent / descent. No grade check on user input. */
    private static void fairGrade(TreeMap<Double,Knot> knots,List<Obstacle> obstacles,FreeRampDraft draft,
                                  double from,double to){
        if(!draft.autoElevation()||obstacles.isEmpty()||from>=to)return;
        boolean repair=false;
        Knot prior=null;
        for(var k:knots.values()){
            if(prior!=null&&(!prior.hard||!k.hard)&&Math.abs(k.y-prior.y)>.098*(k.s-prior.s)){repair=true;break;}
            prior=k;
        }
        var original=new Elevation(knots.values());
        if(!repair)for(var o:obstacles){
            double y=original.y(o.meter);
            if(y>o.below+.025&&y<o.above-.025){repair=true;break;}
        }
        if(!repair)return;
        var hard=new TreeMap<Double,Knot>();
        var map=new TreeMap<Double,Section>();
        for(var k:knots.values())if(k.hard){
            hard.put(k.s,k);
            if(k.s>=from&&k.s<=to)map.computeIfAbsent(k.s,Section::new).anchor=k;
        }
        if(!map.containsKey(from)||!map.containsKey(to))return;
        var authored=new Elevation(hard.values());
        for(var o:obstacles)if(o.meter>=from&&o.meter<=to){
            map.computeIfAbsent(o.meter,Section::new).decks.add(o);
        }
        var rows=new ArrayList<>(map.values());
        // A hard control inside a deck, or immediately next to one, must not
        // generate a wall a fraction of a metre long. The unmodified authored
        // profile is still checked and the real clearance error remains visible.
        double natural=0;
        for(var k:hard.values())if(k.s>from&&k.s<=to){
            var before=hard.lowerEntry(k.s).getValue();
            natural=Math.max(natural,Math.abs(k.y-before.y)/(k.s-before.s));
        }
        // The suggested grade is not a construction limit. For a short
        // transition retain the gentlest available branch, including where
        // the old plan was legitimately steeper than the recommendation.
        // Only the automatic correction has a finite run-in: spread one
        // clearance height over the ordinary socket apron, never a single
        // sample. Steeper authored grades remain governed by the user.
        double preferred=Math.max(.145,natural);
        double compact=Math.max(preferred,draft.clearance()/TerminalSpec.DEFAULT_GUARD);
        var rates=new ArrayList<>(List.of(.098,.122,.139,preferred));
        for(double trial=preferred*1.2;trial<compact;trial*=1.2)rates.add(trial);
        if(compact>preferred)rates.add(compact);
        for(double rate:rates){
            Section prev=null;
            for(var row:rows){
                row.project(prev,rate,VERTICAL_MARGIN,draft);
                if(row.reachable.isEmpty())break;
                prev=row;
            }
            if(prev!=rows.get(rows.size()-1))continue;
            var fit=new TreeMap<>(hard);
            double y=prev.anchor.y;
            for(int i=rows.size()-2;i>0;i--){
                var r=rows.get(i);
                double limit=(rows.get(i+1).s-r.s)*rate;
                y=r.nearest(authored.y(r.s),y-limit,y+limit);
                if(!Double.isFinite(y))break;
                if(r.anchor==null)fit.put(r.s,new Knot(r.s,y,false,null));
            }
            if(!Double.isFinite(y))continue;
            var profile=new Elevation(fit.values());
            var eased=new TreeMap<>(fit);
            for(int i=0;i<profile.s.length;i++){
                double s=profile.s[i];var knot=fit.get(s);
                if(s<from||s>to)continue;
                eased.put(s,new Knot(s,knot.y,knot.hard,profile.m[i]));
                if(i==0||profile.s[i-1]<from)continue;
                double span=s-profile.s[i-1],slope=(profile.y[i]-profile.y[i-1])/span;
                if(span<2*SAMPLE||Math.abs(slope)<.07)continue;
                double ramp=Math.min(.16,Math.max(.035,1-Math.abs(slope)/.148));
                double m0=profile.m[i-1],m1=profile.m[i];
                double cruise=(slope-ramp*.5*(m0+m1))/(1-ramp);
                double d=span*ramp;
                eased.put(s-span+d,new Knot(s-span+d,profile.y[i-1]+.5*d*(m0+cruise),false,cruise));
                eased.put(s-d,new Knot(s-d,profile.y[i]-.5*d*(m1+cruise),false,cruise));
            }
            knots.clear();knots.putAll(eased);return;
        }
        // No continuous automatic route from these fixed heights. Use the
        // authored profile and let the ordinary clearance test identify the
        // actual collision. This does not restrict manual grades or turn a
        // successful manual clearance into an artificial grade violation.
        knots.clear();knots.putAll(hard);
    }

    public static Result solve(FreeRampDraft draft,RoadGraph graph){
        return solve(draft,graph,null,null);
    }
    private static Result solve(FreeRampDraft draft,RoadGraph graph,Fan first,Fan lastFan){
        var issues=new ArrayList<Issue>();ResolvedTerminal a,b;
        try{a=resolve(draft.startTerminal(),graph,draft.reverseFlow(),draft.profile(),!draft.reverseFlow(),draft.alignmentId());b=resolve(draft.endTerminal(),graph,draft.reverseFlow(),draft.profile(),draft.reverseFlow(),draft.alignmentId());}
        catch(IllegalArgumentException ex){return new Result(draft,null,null,List.of(),List.of(new Issue(draft.startTerminal().freePosition(),ex.getMessage(),true)),0,0);}
        var points=new ArrayList<Point3>();var tensions=new ArrayList<Double>();points.add(a.position());tensions.add(1d);
        for(var p:draft.waypoints()){points.add(p.position());tensions.add(p.tension());}points.add(b.position());tensions.add(1d);
        for(int i=1;i<points.size();i++)if(horizontal(points.get(i-1),points.get(i))<.02){
            issues.add(new Issue(points.get(i),"相邻途径点在平面上重合，请移动或删除该点",true));return new Result(draft,a,b,List.of(),issues,0,0);
        }
        var path=first==null&&lastFan==null?horizontal(draft,a,b,points,tensions):
                new Horizontal(points,tensions,a.tangent(),b.tangent(),localLead(a,b,points.get(1),true),localLead(b,a,points.get(points.size()-2),false),
                        a.spec().snapNodeId()!=null,b.spec().snapNodeId()!=null,first,lastFan);
        var sa=new Surface(a,graph,draft.profile().width()/2,true,path.length);var sb=new Surface(b,graph,draft.profile().width()/2,false,path.length);
        // A forced placement respects explicit anchors, endpoint geometry
        // and user elevations. It does not reroute around occupied space.
        boolean forced=ForceBuild.enabled();
        var guards=forced?new double[]{0,0}:guards(path,sa,sb,draft,issues);
        var candidates=index(graph).query(path,draft.profile().width()/2+16,draft.alignmentId());
        List<Obstacle> obstacles=forced?List.of():obstacles(path,candidates,draft,sa,sb,guards[0],guards[1]);
        var deferred=new LinkedHashMap<UUID,RoadGraph.Segment>();
        double jointA=joint(a,true,path.length,obstacles,deferred);
        double jointB=joint(b,false,path.length,obstacles,deferred);
        double ga=Math.max(guards[0],jointA),gb=Math.max(guards[1],jointB);
        // An inseparable pair with different heights must not finish on
        // the wrong plane even in an invalid preview.
        if(ga+gb>=path.length-EPS&&(jointA>0||jointB>0)){
            double check=clamp(path.length-gb,0,path.length);
            if(Math.abs(sa.y(path.at(check).point())-sb.y(path.at(check).point()))>.001
                    ||Math.abs(sa.y(path.at(ga).point())-sb.y(path.at(ga).point()))>.001){
                issues.add(new Issue(path.at(check).point(),"相邻续接车道尚未分离，无法在共用路肩内升降，请向外调整路径",true));
                return new Result(draft,a,b,List.of(),issues,guards[0],guards[1]);
            }
        }
        var knots=new TreeMap<Double,Knot>();
        knots.put(0d,new Knot(0,a.position().y(),true,sa.joined()?a.tangent().y():null));
        knots.put(path.length,new Knot(path.length,b.position().y(),true,sb.joined()?b.tangent().y():null));
        if(ga>0&&ga<path.length)knots.put(ga,new Knot(ga,sa.y(path.at(ga).point()),true,derivative(s->sa.y(path.at(s).point()),ga,path.length)));
        if(gb>0&&gb<path.length){double at=path.length-gb;knots.put(at,new Knot(at,sb.y(path.at(at).point()),true,derivative(s->sb.y(path.at(s).point()),at,path.length)));}
        for(int i=0;i<draft.waypoints().size();i++){
            var wp=draft.waypoints().get(i);double s=path.waypointMeters.get(i);
            if(wp.elevationMode()!=ElevationMode.AUTO||!draft.autoElevation()){
                double y=wp.elevationMode()==ElevationMode.RELATIVE?a.position().y()+(b.position().y()-a.position().y())*s/path.length+wp.position().y():wp.position().y();
                if(s<ga-EPS&&Math.abs(y-sa.y(path.at(s).point()))>.001||s>path.length-gb+EPS&&Math.abs(y-sb.y(path.at(s).point()))>.001)
                    issues.add(new Issue(new Point3(wp.position().x(),y,wp.position().z()),"锁定高度使接入区域路面重叠，请把途径点移出主线路幅或调整高度",true));
                knots.put(s,new Knot(s,y,true,null));
            }
        }
        if(draft.autoElevation()){
            // Each contiguous crossing chooses its own over/under branch. This permits mixed crossings.
            for(var crossing:crossings(obstacles)){
                var base=new Elevation(knots.values());double aboveCost=0,belowCost=0;boolean needs=false;
                for(var o:crossing.points){double y=base.y(o.meter);needs|=y>o.below+EPS&&y<o.above-EPS;aboveCost+=Math.pow(Math.max(0,o.above+VERTICAL_MARGIN-y),2);belowCost+=Math.pow(Math.max(0,y-o.below+VERTICAL_MARGIN),2);}
                if(!needs)continue;
                boolean lockedConflict=false;
                for(var hard:knots.values())if(hard.hard&&hard.s>=crossing.points.get(0).meter-.01&&hard.s<=crossing.points.get(crossing.points.size()-1).meter+.01){
                    var near=crossing.points.stream().min(Comparator.comparingDouble(o->Math.abs(o.meter-hard.s))).orElseThrow();
                    if(hard.y>near.below+.025&&hard.y<near.above-.025){lockedConflict=true;break;}
                }
                // A hard height inside a real deck cannot be made feasible by inserting
                // two automatic near-vertical spikes on either side of that same point.
                // Keep the continuous authored shape and let the final clearance pass
                // identify the actual conflict for the player.
                if(lockedConflict)continue;
                boolean over=draft.structure()==RoadGraph.Structure.ELEVATED||!draft.structure().tunnel()&&aboveCost<=belowCost+1e-8*Math.max(1,belowCost);
                // A nearby manually locked point decides the feasible side, never moves itself.
                for(var hard:knots.values())if(hard.hard&&hard.s>=crossing.points.get(0).meter-.01&&hard.s<=crossing.points.get(crossing.points.size()-1).meter+.01){
                    var near=crossing.points.stream().min(Comparator.comparingDouble(o->Math.abs(o.meter-hard.s))).orElseThrow();
                    if(hard.y>=near.above)over=true;else if(hard.y<=near.below)over=false;
                }
                var peer=crossing.host.edge().freeRamp();
                boolean sibling=ContinuationMouth.at(a.spec(),0,peer)||ContinuationMouth.at(b.spec(),0,peer);
                double[] envelope=sibling&&knots.subMap(crossing.points.get(0).meter,true,crossing.points.get(crossing.points.size()-1).meter,true).isEmpty()
                        ?crossingEnvelope(crossing.points,over):null;
                for(int i=0;i<crossing.points.size();i++){
                    var o=crossing.points.get(i);
                    if(o.meter<=ga+EPS||o.meter>=path.length-gb-EPS)continue;
                    double limit=envelope!=null?envelope[i]:(over?o.above:-o.below);
                    double target=over?Math.max(base.y(o.meter),limit+VERTICAL_MARGIN):Math.min(base.y(o.meter),-limit-VERTICAL_MARGIN);
                    var nearest=knots.floorEntry(o.meter);var next=knots.ceilingEntry(o.meter);Knot exact=knots.get(o.meter);
                    if(exact!=null&&exact.hard)continue;
                    if(nearest!=null&&nearest.getValue().hard&&Math.abs(nearest.getKey()-o.meter)<.05||next!=null&&next.getValue().hard&&Math.abs(next.getKey()-o.meter)<.05)continue;
                    knots.put(o.meter,new Knot(o.meter,target,false,null));
                }
            }
        }
        fairGrade(knots,obstacles,draft,ga,path.length-gb);
        var elevation=new Elevation(knots.values());
        java.util.function.DoubleUnaryOperator height=s->{
            if(sa.joined()&&s<=ga+EPS)return sa.y(path.at(s).point());
            if(sb.joined()&&s>=path.length-gb-EPS)return sb.y(path.at(s).point());
            return elevation.y(s);
        };
        for(var o:obstacles){double y=height.applyAsDouble(o.meter);if(y>o.below+.025&&y<o.above-.025){issues.add(new Issue(new Point3(o.point.x(),y,o.point.z()),"道路净空不足，请调整高度、延长路径或移动端头",true));if(issues.stream().filter(Issue::blocking).count()>20)break;}}
        var curves=new ArrayList<RoadCurve>();
        for(var arc:path.arcs){
            var cuts=new TreeSet<Double>();cuts.add(0d);cuts.add(1d);
            for(double s:knots.keySet())if(s>arc.from+EPS&&s<arc.from+arc.length-EPS)cuts.add(arc.t(s));
            if(ga>arc.from+EPS&&ga<arc.from+arc.length-EPS)cuts.add(arc.t(ga));double endGuard=path.length-gb;
            if(endGuard>arc.from+EPS&&endGuard<arc.from+arc.length-EPS)cuts.add(arc.t(endGuard));
            double prev=0;for(double cut:cuts){if(cut>prev+1e-9)fitVertical(arc,prev,cut,height,path.length,curves,0,sa,sb,ga,gb);prev=cut;}
        }
        double peak=0;Point3 peakAt=a.position();double radius=Double.POSITIVE_INFINITY;Point3 radiusAt=a.position();
        for(var curve:curves)for(int i=0;i<=8;i++){
            double t=i/8.;var v=curve.tangent(t);double run=horizontalLength(v);if(run<EPS)continue;double grade=Math.abs(v.y()/run);if(grade>peak){peak=grade;peakAt=curve.at(t);}
            double dt=.001;var q=curve.tangent(clamp(t+dt,0,1)).sub(curve.tangent(clamp(t-dt,0,1))).mul(1/Math.max(EPS,clamp(t+dt,0,1)-clamp(t-dt,0,1)));double cross=Math.abs(v.x()*q.z()-v.z()*q.x());double r=run*run*run/Math.max(EPS,cross);if(r<radius){radius=r;radiusAt=curve.at(t);}
        }
        if(peak>.08)issues.add(new Issue(peakAt,String.format(java.util.Locale.ROOT,"最大纵坡 %.1f%%，可拉长路线使坡度更平缓",peak*100),false));
        if(radius<Math.max(8,draft.profile().width()*1.25))issues.add(new Issue(radiusAt,String.format(java.util.Locale.ROOT,"局部转弯半径 %.1fm，建议移动途径点使弯道更圆润",radius),false));
        if(!forced)selfClearance(curves,draft,issues);
        // A centre or opposite-direction pointer can resolve to a different lane.
        // Save the actual continuation so a later neighbour cannot invalidate its own re-edit.
        var fitted=draft;
        if(a.spec().snapNodeId()!=null&&!a.spec().laneId().equals(draft.startTerminal().laneId()))fitted=fitted.withStartTerminal(a.spec());
        if(b.spec().snapNodeId()!=null&&!b.spec().laneId().equals(draft.endTerminal().laneId()))fitted=fitted.withEndTerminal(b.spec());
        var frames=new ArrayList<>(surfaceFrames(curves,sa,sb,ga,gb));
        if(frames.size()>=2){
            if(jointA>0)frames.set(0,frames.get(0).withJoint(jointA));
            int last=frames.size()-1;
            if(jointB>0)frames.set(last,frames.get(last).withJoint(jointB));
        }
        fitted=fitted.withSurfaceFrames(frames);
        var conflict=forced?null:ContinuationMouth.conflict(fitted,curves,deferred.values());
        if(conflict!=null&&first==null&&lastFan==null){
            Fan startFan=separate(sa,points.get(1),deferred.values(),jointA);
            Fan endFan=separate(sb,points.get(points.size()-2),deferred.values(),jointB);
            if(startFan!=null||endFan!=null){
                var adjusted=solve(draft,graph,startFan,endFan);
                if(adjusted.valid())return adjusted;
            }
            var starts=offsets(sa,points.get(1),deferred.values(),jointA);
            var ends=offsets(sb,points.get(points.size()-2),deferred.values(),jointB);
            Result best=null;
            double bestGrade=Double.POSITIVE_INFINITY;
            for(int i=0;i<Math.max(starts.size(),ends.size());i++){
                Fan f=starts.isEmpty()?null:starts.get(Math.min(i,starts.size()-1));
                Fan l=ends.isEmpty()?null:ends.get(Math.min(i,ends.size()-1));
                var shifted=solve(draft,graph,f,l);
                if(!shifted.valid())continue;
                double grade=maximumGrade(shifted.curves());
                if(grade<=.15)return shifted;
                if(grade<bestGrade){best=shifted;bestGrade=grade;}
            }
            if(best!=null)return best;
        }
        if(conflict!=null)issues.add(new Issue(conflict,"相邻续接车道重叠或道路净空不足，请调整路径或高度",true));
        return new Result(fitted,a,b,curves,issues,ga,gb);
    }
    private static void fitVertical(Arc arc,double t0,double t1,java.util.function.DoubleUnaryOperator height,double total,List<RoadCurve> out,int depth,Surface a,Surface b,double ga,double gb){
        RoadCurve sub=part(arc.curve,t0,t1);double s0=arc.s(t0),s1=arc.s(t1);
        var p0=sub.start();var p1=sub.end();double y0=height.applyAsDouble(s0),y1=height.applyAsDouble(s1);
        double d0=verticalDerivative(arc,t0,height,total),d1=verticalDerivative(arc,t1,height,total);
        // At a common mouth use the exact host tangent. A symmetric
        // difference across the start of the climb leaks a tiny grade into
        // the previous (planar) cubic and makes shared shoulders noncoplanar.
        if(a.terminal.spec().snapNodeId()!=null&&a.fixedGradient!=null){
            if(s0<=ga+EPS)d0=dotXZ(a.fixedGradient,arc.curve.tangent(t0));
            if(s1<=ga+EPS)d1=dotXZ(a.fixedGradient,arc.curve.tangent(t1));
        }
        if(b.terminal.spec().snapNodeId()!=null&&b.fixedGradient!=null){
            if(s0>=total-gb-EPS)d0=dotXZ(b.fixedGradient,arc.curve.tangent(t0));
            if(s1>=total-gb-EPS)d1=dotXZ(b.fixedGradient,arc.curve.tangent(t1));
        }
        var c=new RoadCurve(new Point3(p0.x(),y0,p0.z()),new Point3(sub.out().x(),y0+d0*(t1-t0)/3,sub.out().z()),new Point3(sub.in().x(),y1-d1*(t1-t0)/3,sub.in().z()),new Point3(p1.x(),y1,p1.z()));
        double error=0;
        for(double t:new double[]{.25,.5,.75}){double original=t0+(t1-t0)*t;double s=arc.s(original);var p=c.at(t);double desired=height.applyAsDouble(s);
            // On protected regions use the exact host surface at this cubic's actual XZ.
            if(a.joined()&&s<=ga+EPS)desired=a.y(p);else if(b.joined()&&s>=total-gb-EPS)desired=b.y(p);
            error=Math.max(error,Math.abs(p.y()-desired));}
        boolean protectedPart=s0<ga+EPS||s1>total-gb-EPS;double tolerance=protectedPart?.0002:.015;
        if(error>tolerance&&depth<14){double middle=(t0+t1)/2;fitVertical(arc,t0,middle,height,total,out,depth+1,a,b,ga,gb);fitVertical(arc,middle,t1,height,total,out,depth+1,a,b,ga,gb);}
        else out.add(c);
    }
    private static double verticalDerivative(Arc arc,double t,java.util.function.DoubleUnaryOperator height,double total){
        double s=arc.s(t);
        return derivative(height,s,total)*horizontalLength(arc.curve.tangent(t));
    }
    private static RoadCurve part(RoadCurve c,double from,double to){if(to<1)c=c.split(to).first();if(from>0)c=c.split(from/to).second();return c;}
    private static void selfClearance(List<RoadCurve> curves,FreeRampDraft draft,List<Issue> issues){
        var samples=new ArrayList<Point3>();var station=new ArrayList<Double>();double length=0;
        for(var c:curves){var points=c.samples(.08);for(int i=samples.isEmpty()?0:1;i<points.size();i++){var p=points.get(i);if(!samples.isEmpty())length+=horizontal(samples.get(samples.size()-1),p);samples.add(p);station.add(length);}}
        // Exact segment intersections catch a self-crossing loop while excluding ordinary neighbouring spans.
        for(int i=1;i<samples.size();i++)for(int j=1;j<i-1;j++){
            if(station.get(i-1)-station.get(j)<draft.profile().width()*1.2)continue;
            var a=samples.get(i-1);var b=samples.get(i);var c=samples.get(j-1);var d=samples.get(j);double ax=b.x()-a.x(),az=b.z()-a.z(),bx=d.x()-c.x(),bz=d.z()-c.z(),det=ax*bz-az*bx;
            if(Math.abs(det)<EPS)continue;double cx=c.x()-a.x(),cz=c.z()-a.z(),u=(cx*bz-cz*bx)/det,v=(cx*az-cz*ax)/det;
            if(u<=EPS||u>=1-EPS||v<=EPS||v>=1-EPS)continue;var first=a.mix(b,u);var second=c.mix(d,v);
            if(Math.abs(first.y()-second.y())<draft.clearance()+RoadEnvelope.THICKNESS-.025){issues.add(new Issue(first,"匝道自身交叉处净空不足，请调整途径点高度",true));return;}
        }
    }
    private static List<FreeRampDraft.SurfaceFrame> surfaceFrames(List<RoadCurve> curves,Surface a,Surface b,double ga,double gb){
        var result=new ArrayList<FreeRampDraft.SurfaceFrame>();double spatial=0,planar=0;Point3 previous=null;
        for(var c:curves)for(var p:c.samples(.025)){
            if(previous!=null){spatial+=previous.distance(p);planar+=horizontal(previous,p);}previous=p;
            double wa=a.joined()?clamp(1-Math.max(0,planar-ga)/12,0,1):0;
            double wb=b.joined()?clamp(1-Math.max(0,a.total-gb-planar)/12,0,1):0;
            Point3 gradient;
            if(wa>0&&wb>0){var one=a.gradient(p);var two=b.gradient(p);gradient=one.mul(wa/(wa+wb)).add(two.mul(wb/(wa+wb)));}
            else if(wa>0)gradient=a.gradient(p).mul(wa*wa*(3-2*wa));else if(wb>0)gradient=b.gradient(p).mul(wb*wb*(3-2*wb));else gradient=new Point3(0,0,0);
            var frame=new FreeRampDraft.SurfaceFrame(spatial,gradient.x(),gradient.z());
            if(!result.isEmpty()&&Math.abs(result.get(result.size()-1).station()-spatial)<1e-8)result.set(result.size()-1,frame);else result.add(frame);
        }
        // Keep station geometry without copying redundant constant-gradient runs into every segment.
        var compact=new ArrayList<FreeRampDraft.SurfaceFrame>();
        for(var frame:result){
            if(compact.size()>=2){var x=compact.get(compact.size()-2);var y=compact.get(compact.size()-1);double f=(y.station()-x.station())/Math.max(EPS,frame.station()-x.station());
                if(Math.abs(y.gradientX()-(x.gradientX()+(frame.gradientX()-x.gradientX())*f))<1e-8&&Math.abs(y.gradientZ()-(x.gradientZ()+(frame.gradientZ()-x.gradientZ())*f))<1e-8)compact.remove(compact.size()-1);
            }
            compact.add(frame);
        }
        return List.copyOf(compact);
    }
    /** Full host plane inheritance, including the longitudinal gradient projected across a turning ramp. */
    public static RoadRibbon ribbon(Result solved){return applySurfaceFrames(CircularRoute.ribbon(solved.curves()),solved.draft(),0);}
    public static RoadRibbon applySurfaceFrames(RoadRibbon path,RoadGraph.Edge edge){return applySurfaceFrames(path,edge.freeRamp(),edge.paintPhase());}
    public static RoadRibbon applySurfaceFrames(RoadRibbon path,FreeRampDraft draft,double startStation){
        if(draft==null||draft.surfaceFrames().isEmpty())return path;
        var frames=draft.surfaceFrames();var rows=new ArrayList<RoadRibbon.Station>();
        for(var row:path.stations()){
            double station=startStation+row.length();int lo=0,hi=frames.size()-1;
            while(hi-lo>1){int mid=(lo+hi)/2;if(frames.get(mid).station()<station)lo=mid;else hi=mid;}
            var a=frames.get(lo);var b=frames.get(hi);double t=clamp((station-a.station())/Math.max(EPS,b.station()-a.station()),0,1);
            double gx=a.gradientX()+(b.gradientX()-a.gradientX())*t,gz=a.gradientZ()+(b.gradientZ()-a.gradientZ())*t;
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),row.length(),row.widthScale(),row.widening(),gx*row.rightX()+gz*row.rightZ()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    public static double baselineAt(FreeRampDraft draft,Point3 point,RoadGraph graph){
        var a=resolve(draft.startTerminal(),graph,draft.reverseFlow(),draft.profile(),!draft.reverseFlow(),draft.alignmentId());var b=resolve(draft.endTerminal(),graph,draft.reverseFlow(),draft.profile(),draft.reverseFlow(),draft.alignmentId());
        var points=new ArrayList<Point3>();var tension=new ArrayList<Double>();points.add(a.position());tension.add(1d);for(var wp:draft.waypoints()){points.add(wp.position());tension.add(wp.tension());}points.add(b.position());tension.add(1d);
        var path=horizontal(draft,a,b,points,tension);var nearest=path.samples(1).stream().min(Comparator.comparingDouble(p->horizontal(p.point,point))).orElseThrow();return a.position().y()+(b.position().y()-a.position().y())*nearest.meter/path.length;
    }
    private static double lead(ResolvedTerminal terminal,Point3 next,boolean start){
        if(!terminal.spec().tangentLocked())return 0;
        double guard=Math.max(terminal.spec().noseGuardLength(),terminal.lane()==null?0:terminal.lane().width());
        return horizontal(terminal.position(),next)<guard*3?guard:0;
    }
    private static boolean continuationToTaper(ResolvedTerminal node,ResolvedTerminal taper){
        return node.spec().kind()==TerminalKind.FREE_NODE&&node.spec().snapNodeId()!=null
            &&taper.spec().kind()==TerminalKind.LANE_TAPER&&node.host()!=null&&taper.host()!=null;
    }
    private static double localLead(ResolvedTerminal t,ResolvedTerminal other,Point3 next,boolean start){
        double length=lead(t,next,start);
        if(length<=0||!continuationToTaper(other,t))return length;
        // Never push a synthetic nose beyond the last authored waypoint.
        // Preserve the tangent at the socket, even on a very short link.
        double forward=dotXZ(next.sub(t.position()),unitXZ(t.tangent()))*(start?1:-1);
        return forward<length*2?0:length;
    }
    private static Horizontal horizontal(FreeRampDraft draft,ResolvedTerminal a,ResolvedTerminal b,List<Point3> original,List<Double> tensions){
        var points=original;var weights=tensions;
        if(draft.waypoints().isEmpty()&&a.spec().tangentLocked()&&b.spec().tangentLocked()
                &&a.host()!=null&&b.host()!=null&&Math.abs(a.position().y()-b.position().y())>.035){
            var tangent=unitXZ(a.tangent());var delta=b.position().sub(a.position());
            double along=dotXZ(delta,tangent),across=Math.abs(delta.x()*tangent.z()-delta.z()*tangent.x());
            // Stacked parallel carriageways otherwise produce a straight ribbon which
            // remains half a shoulder inside both roads for its whole length. Give the
            // unshaped connector an outside corridor before solving its vertical grade.
            if(along>draft.profile().width()*4&&dotXZ(tangent,unitXZ(b.tangent()))>.95&&across<draft.profile().width()*2){
                var ar=a.host().ribbon().station(a.localStation());var br=b.host().ribbon().station(b.localStation());
                var outward=unitXZ(new Point3(ar.rightX()*a.spec().side()+br.rightX()*b.spec().side(),0,ar.rightZ()*a.spec().side()+br.rightZ()*b.spec().side()));
                if(horizontalLength(outward)>.5){
                    double offset=Math.max(draft.profile().width()*2,Math.min(24,along*.14));
                    var middle=a.position().mix(b.position(),.5).add(outward.mul(offset));
                    points=List.of(a.position(),middle,b.position());weights=List.of(1d,1d,1d);
                }
            }
        }
        return new Horizontal(points,weights,a.tangent(),b.tangent(),localLead(a,b,points.get(1),true),localLead(b,a,points.get(points.size()-2),false),
                a.spec().snapNodeId()!=null,b.spec().snapNodeId()!=null,null,null);
    }
    private static boolean openGroup(ResolvedTerminal t,FreeRampDraft d){
        return t.spec().snapNodeId()!=null&&t.host()!=null&&t.lane()!=null
                &&LaneTapers.lanes(t.host().edge().profile()).stream().filter(l->l.flow()==t.lane().flow()).count()>LaneTapers.lanes(d.profile()).size();
    }
    private static double[] guards(Horizontal path,Surface a,Surface b,FreeRampDraft draft,List<Issue> issues){
        boolean fromNode=continuationToTaper(a.terminal,b.terminal),toNode=continuationToTaper(b.terminal,a.terminal);
        double contactA=a.contact(path,fromNode),contactB=b.contact(path,toNode);
        double ga=a.guard(contactA),gb=b.guard(contactB);
        // Leave a planar apron for the next lane when a first branch climbs.
        // This is an optional run, shortened below for locked points and for
        // short ramps. A built sibling's actual contact is measured separately.
        if(openGroup(a.terminal,draft))ga=Math.max(ga,Math.min(path.length,2*TerminalSpec.DEFAULT_GUARD));
        if(openGroup(b.terminal,draft))gb=Math.max(gb,Math.min(path.length,2*TerminalSpec.DEFAULT_GUARD));
        // Nose contact is physical; the additional level run is a preference. Reserve
        // a usable transition before optional protection lengths consume the route.
        double rise=Math.abs(a.terminal.position().y()-b.terminal.position().y());
        double reserve=rise>.001?Math.min(path.length*.6,Math.max(4,rise*4)):0;
        if(fromNode||toNode||openGroup(a.terminal,draft)||openGroup(b.terminal,draft)){
            // Compress only the optional level runs. A zero-slope Hermite
            // transition peaks at 1.5 times the mean grade. Include the
            // actual host planes when planning around overlapping guards.
            double delta=Math.abs(a.y(path.at(ga).point())-b.y(path.at(path.length-gb).point()));
            reserve=Math.max(reserve,1.5*Math.max(rise,delta)/.145);
        }
        for(int i=0;i<draft.waypoints().size();i++){
            var p=draft.waypoints().get(i);if(p.elevationMode()==ElevationMode.AUTO&&draft.autoElevation())continue;
            double s=path.waypointMeters.get(i),y=p.elevationMode()==ElevationMode.RELATIVE?a.terminal.position().y()+(b.terminal.position().y()-a.terminal.position().y())*s/path.length+p.position().y():p.position().y();
            if(s>contactA+EPS&&s<ga&&Math.abs(y-a.y(path.at(s).point()))>.001)ga=Math.max(contactA,s-Math.min(8,(s-contactA)*.75));
            if(path.length-s>contactB+EPS&&path.length-s<gb&&Math.abs(y-b.y(path.at(s).point()))>.001)gb=Math.max(contactB,path.length-s-Math.min(8,(path.length-s-contactB)*.75));
        }
        if(ga+gb+reserve>path.length){
            double available=Math.max(0,path.length-contactA-contactB-reserve),extra=ga+gb-contactA-contactB;
            double fraction=extra>EPS?Math.min(1,available/extra):0;
            ga=contactA+(ga-contactA)*fraction;gb=contactB+(gb-contactB)*fraction;
        }
        if(ga+gb>=path.length-1e-4&&rise>.001){
            // Infeasible physical contacts remain a collision, but the preview must
            // remain a continuous curve rather than switching between two heights.
            boolean physicallyOverlapping=contactA+contactB>=path.length-1e-4;
            if(physicallyOverlapping)issues.add(new Issue(path.at(path.length/2).point(),"匝道仍与两层主线路幅重叠，请向外移动途径点留出升降空间",true));
            double available=Math.max(0,path.length-reserve),scale=available/Math.max(EPS,ga+gb);
            ga*=scale;gb*=scale;
        }
        return new double[]{ga,gb};
    }
    private static double clamp(double v,double a,double b){return Math.max(a,Math.min(b,v));}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static double horizontalLength(Point3 a){return Math.hypot(a.x(),a.z());}
    private static double dotXZ(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static Point3 flat(Point3 p){return new Point3(p.x(),0,p.z());}
    private static Point3 unitXZ(Point3 p){double l=horizontalLength(p);return l<EPS?new Point3(0,0,0):p.mul(1/l);}
    private FreeRampGeometry(){}
}
