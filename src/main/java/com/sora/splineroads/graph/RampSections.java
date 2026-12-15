package com.sora.splineroads.graph;

import java.util.*;

/** Builds the selected lane topology as part of the same reversible ramp transaction. */
public final class RampSections {
    public static final String ADDED_PREFIX="sr_ramp_";
    public static final String SIDE_BUFFER_PREFIX="sr_side_buffer_";
    public static double offset(CrossSection profile,String id,RampOptions options,boolean departure) {
        return offset(profile,id,options,departure,null);
    }
    /** Align motor bands rather than the centre of a possibly asymmetric paved section. */
    public static double offset(CrossSection profile,String id,RampOptions options,boolean departure,CrossSection ramp) {
        var lane=lane(profile,id);int side=RampOptions.outerSide(profile,lane);
        boolean extra=departure?options.exit()==RampOptions.Exit.AUXILIARY:
                options.entry()==RampOptions.Entry.ADD_LANE||options.entry()==RampOptions.Entry.AUXILIARY;
        if(ramp==null)return extra?side*lane.width():0;
        var motor=LaneTapers.lanes(ramp);if(motor.isEmpty())throw new IllegalArgumentException("匝道断面缺少机动车道");
        double left=motor.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow();
        double right=motor.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
        double width=right-left,center=(left+right)/2,flow=lane.flow()==CrossSection.Flow.FORWARD?1:-1;
        return (extra?side*(lane.width()+width)/2:-side*(width-lane.width())/2)-flow*center;
    }
    public record MouthExtension(double left,double right){}
    /** Extra real host pavement on either side of the selected original lane.
     * The branch owns the upstream ADD/arrival auxiliary lane and downstream
     * departure auxiliary lane; only MERGE has an outer host relief lane in the
     * direction in which its shared mouth is measured. */
    public static MouthExtension mouthExtension(CrossSection profile,String id,RampOptions options,boolean departure,CrossSection ramp){
        var selected=lane(profile,id);int side=RampOptions.outerSide(profile,selected);
        double width=LaneTapers.lanes(ramp).stream().mapToDouble(LaneTapers.Lane::width).sum();
        boolean extra=departure?options.exit()==RampOptions.Exit.AUXILIARY:
                options.entry()==RampOptions.Entry.ADD_LANE||options.entry()==RampOptions.Entry.AUXILIARY;
        double inward=extra?0:Math.max(0,width-selected.width());
        double outward=!departure&&options.entry()==RampOptions.Entry.MERGE_LANE||extra&&SlowCrossings.requires(profile,selected)?width:0;
        return side>0?new MouthExtension(-inward,outward):new MouthExtension(-outward,inward);
    }
    public static LaneJunctions.Choice choice(LaneJunctions.Choice pick,RoadGraph.Segment host,RampOptions options,boolean departure) {
        return choice(pick,host,options,departure,null);
    }
    public static LaneJunctions.Choice choice(LaneJunctions.Choice pick,RoadGraph.Segment host,RampOptions options,boolean departure,CrossSection ramp) {
        return pick==null?null:new LaneJunctions.Choice(pick.road(),pick.lane(),pick.side(),pick.revision(),pick.alignment(),offset(host.edge().profile(),pick.lane(),options,departure,ramp));
    }
    public static RoadGraph.Segment moveEndpoints(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions options) {
        var a=move(draft.start(),from,options,true,draft.edge().profile());var b=move(draft.end(),to,options,false,draft.edge().profile());
        if(a==draft.start()&&b==draft.end())return draft;
        var out=draft.edge().out().add(a.position().sub(draft.start().position()));
        var in=draft.edge().in().add(b.position().sub(draft.end().position()));
        return draft.reshaped(a,b,out,in);
    }
    private static RoadGraph.Node move(RoadGraph.Node node,LaneJunctions.Target target,RampOptions options,boolean departure,CrossSection ramp) {
        if(target==null)return node;
        double amount=offset(target.host().edge().profile(),target.lane().id(),options,departure,ramp);if(Math.abs(amount)<1e-9)return node;
        var ribbon=target.host().ribbon();var center=target.host().curve().at(target.parameter());
        var row=ribbon.station(Gantries.project(ribbon,center));
        var delta=row.at(target.lane().center()+amount).sub(row.at(target.lane().center()));
        return node.moved(node.position().add(delta));
    }
    /** Match each ramp shoulder to the real host pavement at its socket, then
     * smoothly restore the authored shoulder width. Motor bands remain full
     * width. The saved spans travel with work-piece splitting and undo/storage,
     * so rendering and clearance use the same footprint through segment.ribbon(). */
    public static List<RoadGraph.Segment> shoulderTapers(List<RoadGraph.Segment> route,
            LaneJunctions.Target from,LaneJunctions.Target to,RampOptions options){
        if(route.isEmpty())return route;
        var clean=new ArrayList<RoadGraph.Segment>();var lengths=new ArrayList<Double>();double total=0;
        for(var road:route){
            var spans=road.edge().tapers().stream().filter(s->!s.shoulder()).toList();
            var part=spans.size()==road.edge().tapers().size()?road:new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans));
            clean.add(part);double length=part.ribbon().length();lengths.add(length);total+=length;
        }
        if(total<1e-6)return List.copyOf(clean);
        var cuts=new ArrayList<ShoulderCut>();
        shoulderCuts(cuts,clean.get(0),from,options,true,total);
        shoulderCuts(cuts,clean.get(clean.size()-1),to,options,false,total);
        if(cuts.isEmpty())return List.copyOf(clean);
        var out=new ArrayList<RoadGraph.Segment>();double used=0;
        for(int i=0;i<clean.size();i++){
            var road=clean.get(i);double length=lengths.get(i);var spans=new ArrayList<>(road.edge().tapers());
            for(var cut:cuts){
                double a=Math.max(used,cut.from()),b=Math.min(used+length,cut.to());if(b-a<1e-7)continue;
                if(road.edge().profile().bands().stream().noneMatch(band->band.id().equals(cut.band())&&band.kind()==CrossSection.Kind.SHOULDER))
                    throw new IllegalArgumentException("匝道边带在渐变区内不连续，请保持同一横断面");
                spans.add(new LaneTapers.Span(cut.id(),cut.band(),LaneTapers.SHOULDER_EDGE,a-used,b-used,
                        (a-cut.from())/(cut.to()-cut.from()),(b-cut.from())/(cut.to()-cut.from()),1,1,false,cut.begin(),cut.end()));
            }
            out.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans)));used+=length;
        }
        return List.copyOf(out);
    }
    private record ShoulderCut(UUID id,String band,double from,double to,double begin,double end){}
    private static void shoulderCuts(List<ShoulderCut> out,RoadGraph.Segment ramp,LaneJunctions.Target target,
            RampOptions options,boolean departure,double total){
        if(target==null)return;
        var profile=ramp.edge().profile();var motor=LaneTapers.lanes(profile);if(motor.isEmpty())return;
        double motorLeft=motor.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow();
        double motorRight=motor.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
        var path=ramp.ribbon();var end=path.station(departure?0:path.length());
        double norm=Math.hypot(end.rightX(),end.rightZ());if(norm<1e-9)return;
        var host=target.host();var hostProfile=host.edge().profile();var hostPath=host.ribbon();
        double station=host.edge().interchange()!=null?target.parameter()*hostPath.length():Gantries.project(hostPath,host.curve().at(target.parameter()));
        var row=hostPath.station(station);double[] edges=pavedCarriageway(hostProfile,target.lane());
        int outside=RampOptions.outerSide(hostProfile,target.lane());
        boolean extra=departure?options.exit()==RampOptions.Exit.AUXILIARY:
                options.entry()==RampOptions.Entry.ADD_LANE||options.entry()==RampOptions.Entry.AUXILIARY||options.entry()==RampOptions.Entry.MERGE_LANE;
        Point3 left=row.at(edges[0]),right=row.at(edges[1]);
        if(extra){
            double width=motorRight-motorLeft;var delta=new Point3(row.rightX()*outside*width,0,row.rightZ()*outside*width);
            if(outside<0)left=left.add(delta);else right=right.add(delta);
        }
        double a=across(left.sub(end.center()),end,norm),b=across(right.sub(end.center()),end,norm);
        double availableLeft=Math.min(a,b),availableRight=Math.max(a,b);
        for(int side:new int[]{-1,1}){
            double width=side<0?motorLeft+profile.width()/2:profile.width()/2-motorRight;if(width<=1e-8)continue;
            double x=-profile.width()/2;var bands=new ArrayList<CrossSection.Band>();boolean onlyShoulders=true;
            for(var band:profile.bands()){
                double rightBand=x+band.width();
                if(side<0?rightBand<=motorLeft+1e-8:x>=motorRight-1e-8){
                    if(band.kind()!=CrossSection.Kind.SHOULDER)onlyShoulders=false;else bands.add(band);
                }
                x=rightBand;
            }
            if(!onlyShoulders||bands.isEmpty())continue;
            double boundary=side<0?motorLeft:motorRight;
            double motorEdge=across(end.at(boundary).sub(end.center()),end,norm);
            var extent=end.at(boundary+side*width).sub(end.at(boundary));double physicalWidth=Math.hypot(extent.x(),extent.z());
            double available=Math.max(0,side<0?motorEdge-availableLeft:availableRight-motorEdge);
            double collapsed=Math.max(0,Math.min(1,1-available/Math.max(1e-9,physicalWidth)));if(collapsed<1e-6)continue;
            // Spread a wide shoulder's change over a smooth approach. Keep
            // room for both mouths when the whole ramp is shorter than that.
            double transition=Math.min(total*.45,Math.max(40,12*physicalWidth*collapsed));
            double lo=departure?0:total-transition,hi=departure?transition:total;
            for(var band:bands){
                UUID id=UUID.nameUUIDFromBytes((ramp.edge().alignment()+":shoulder:"+departure+":"+band.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.add(new ShoulderCut(id,band.id(),lo,hi,departure?collapsed:0,departure?0:collapsed));
            }
        }
    }
    private static double across(Point3 delta,RoadRibbon.Station frame,double norm){return (delta.x()*frame.rightX()+delta.z()*frame.rightZ())/norm;}
    /** The selected carriageway's flat motor-and-shoulder footprint; a raised
     * walk or cycle band cannot silently become a ramp's paved throat. */
    private static double[] pavedCarriageway(CrossSection profile,LaneTapers.Lane selected){
        var slots=LaneTapers.lanes(profile).stream().filter(l->l.flow()==selected.flow()).toList();
        double left=slots.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow();
        double right=slots.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
        var positions=new ArrayList<double[]>();double x=-profile.width()/2;
        for(var band:profile.bands()){positions.add(new double[]{x,x+band.width()});x+=band.width();}
        boolean changed;do{changed=false;
            for(int i=0;i<profile.bands().size();i++){
                var band=profile.bands().get(i);if(band.kind()!=CrossSection.Kind.SHOULDER||Math.abs(band.height()-selected.height())>1e-6)continue;
                var at=positions.get(i);
                if(Math.abs(at[1]-left)<1e-8){left=at[0];changed=true;}
                if(Math.abs(at[0]-right)<1e-8){right=at[1];changed=true;}
            }
        }while(changed);
        return new double[]{left,right};
    }
    /** An already inserted band's physical side survives a traffic-direction edit.
     * Traffic flow alone cannot recover which edge of a one-way road was widened. */
    public static int addedSide(CrossSection profile,LaneTapers.Lane added){
        var original=LaneTapers.lanes(profile).stream().filter(l->!l.id().startsWith(ADDED_PREFIX))
                .min(Comparator.comparingDouble(l->Math.abs(l.center()-added.center()))).orElse(null);
        return original==null?RampOptions.outerSide(profile,added):added.center()>original.center()?1:-1;
    }
    /** Inserting an outer lane must not move the opposite carriageway or the old lane centres. */
    public static RoadRibbon baseShape(RoadRibbon path,CrossSection profile) {
        boolean added=false;for(var band:profile.bands())if(band.id().startsWith(ADDED_PREFIX)||band.id().startsWith(SIDE_BUFFER_PREFIX)){added=true;break;}
        if(!added)return path;
        double shift=0;var slots=LaneTapers.lanes(profile);
        for(var lane:slots)if(lane.id().startsWith(ADDED_PREFIX))shift+=addedSide(profile,lane)*lane.width()/2;
        var buffers=new ArrayList<double[]>();double offset=-profile.width()/2;
        for(var band:profile.bands()){
            double right=offset+band.width();
            if(band.id().startsWith(ADDED_PREFIX)&&band.id().endsWith("_divider")){
                // The separator is new pavement on the same side as its owned
                // arrival lanes; include it in the nominal-center correction.
                String owner=band.id().substring(0,band.id().length()-"divider".length());
                final double center=(offset+right)/2;
                var adjacent=slots.stream().filter(l->l.id().startsWith(owner))
                        .min(Comparator.comparingDouble(l->Math.abs(l.center()-center))).orElseThrow();
                shift+=addedSide(profile,adjacent)*band.width()/2;
            }
            if(band.id().startsWith(SIDE_BUFFER_PREFIX)){
                final double center=(offset+right)/2;
                var nearest=LaneTapers.lanes(profile).stream().min(Comparator.comparingDouble(l->Math.abs(l.center()-center))).orElseThrow();
                int side=center>nearest.center()?1:-1;shift+=side*band.width()/2;
                buffers.add(new double[]{offset,right,side});
            }
            offset=right;
        }
        if(Math.abs(shift)<1e-9&&buffers.isEmpty())return path;
        var bounds=new ArrayList<Double>();double x=-profile.width()/2;bounds.add(x);
        for(var band:profile.bands()){x+=band.width();bounds.add(x);}
        var rows=new ArrayList<RoadRibbon.Station>();
        for(var row:path.stations()){
            var mapping=new ArrayList<RoadRibbon.Lateral>();
            for(double at:bounds){
                var p=row.at(at).sub(row.center());double lateral=(p.x()*row.rightX()+p.z()*row.rightZ())/(row.rightX()*row.rightX()+row.rightZ()*row.rightZ())+shift;
                // A nominal buffer supplies a distinct pair of mapping knots
                // when a custom cycle/walk band directly adjoins the motor lane.
                // It starts at zero physical width; only a side-band transition
                // expands it, so existing lane and footway positions stay exact.
                for(var buffer:buffers){
                    double side=buffer[2],width=buffer[1]-buffer[0];
                    lateral-=side*Math.max(0,Math.min(width,side>0?at-buffer[0]:buffer[1]-at));
                }
                mapping.add(new RoadRibbon.Lateral(at,lateral));
            }
            double width=mapping.get(mapping.size()-1).to()-mapping.get(0).to();
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),row.length(),width/profile.width(),new RoadRibbon.Widening(-profile.width()/2,profile.width()/2,0,0,1,mapping),row.crossGrade()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    public static RoadJunctions.Layout apply(RoadJunctions.Layout layout,Collection<RoadGraph.Segment> nearby,
            LaneJunctions.Target departure,LaneJunctions.Target arrival,RampOptions options) {
        return apply(layout,nearby,departure,arrival,options,List.of());
    }
    public static RoadJunctions.Layout apply(RoadJunctions.Layout layout,Collection<RoadGraph.Segment> nearby,
            LaneJunctions.Target departure,LaneJunctions.Target arrival,RampOptions options,Collection<RoadGraph.Segment> rampRoute) {
        if(options.exit()==RampOptions.Exit.DIRECT&&options.entry()==RampOptions.Entry.DIRECT)return layout;
        var state=new State(layout,nearby,rampRoute);
        if(departure!=null&&options.exit()!=RampOptions.Exit.DIRECT)state.endpoint(departure,options,true);
        if(arrival!=null&&options.entry()!=RampOptions.Entry.DIRECT)state.endpoint(arrival,options,false);
        return state.finish(layout);
    }
    private record Step(RoadGraph.Segment road,LaneTapers.Lane selected,double from,double to,double begin,double end) {}
    private static final class State {
        final LinkedHashMap<UUID,RoadGraph.Segment> roads=new LinkedHashMap<>(),before=new LinkedHashMap<>(),after=new LinkedHashMap<>();
        final List<RoadGraph.Segment> rampRoute;
        State(RoadJunctions.Layout layout,Collection<RoadGraph.Segment> nearby,Collection<RoadGraph.Segment> rampRoute) {
            this.rampRoute=List.copyOf(rampRoute);
            for(var road:nearby)roads.put(road.edge().id(),road);
            for(var road:layout.before()){before.put(road.edge().id(),road);roads.remove(road.edge().id());}
            for(var road:layout.after()){roads.put(road.edge().id(),road);after.put(road.edge().id(),road);}
        }
        void replace(RoadGraph.Segment road) {
            var id=road.edge().id();if(!after.containsKey(id))before.putIfAbsent(id,roads.get(id));
            after.put(id,road);roads.put(id,road);
        }
        List<RoadGraph.Segment> incident(UUID node) {
            return roads.values().stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).toList();
        }
        RoadGraph.Node socket(LaneJunctions.Target target,boolean departure) {
            RoadGraph.Node best=null;double distance=Double.POSITIVE_INFINITY;
            var at=target.host().edge().interchange()==null?target.host().curve().at(target.parameter()):
                    target.host().ribbon().station(target.parameter()*target.host().ribbon().length()).center();
            for(var road:after.values()){
                var n=departure?road.start():road.end();var s=n.socket();
                if(s==null||!s.lane().equals(target.lane().id()))continue;
                for(var host:incident(s.hostNode()))if(host.edge().alignment().equals(target.host().edge().alignment())){
                    var p=host.start().id().equals(s.hostNode())?host.start().position():host.end().position();
                    double d=p.distance(at);if(d<distance){distance=d;best=n;}
                }
            }
            if(best!=null)return best;
            throw new IllegalArgumentException("未找到匝道车道接点");
        }
        List<Step> chain(RoadGraph.Node socket,LaneJunctions.Target target,boolean downstream,double limit) {
            var result=new ArrayList<Step>();var seen=new HashSet<UUID>();UUID node=socket.socket().hostNode();double used=0;
            String laneId=target.lane().id();
            while(used<limit-1e-7){
                var candidates=new ArrayList<RoadGraph.Segment>();
                for(var road:incident(node)){
                    if(seen.contains(road.edge().id())||!road.edge().alignment().equals(target.host().edge().alignment()))continue;
                    var selected=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElse(null);
                    if(selected==null)continue;
                    boolean enters=road.start().id().equals(node),travel=selected.flow()==CrossSection.Flow.FORWARD;
                    if(enters==(downstream?travel:!travel))candidates.add(road);
                }
                if(candidates.size()!=1)break;
                var road=candidates.get(0);if(!seen.add(road.edge().id()))break;
                if(road.edge().form()!=null||road.edge().interchange()!=null||road.edge().toll()!=null)
                    throw new IllegalArgumentException("此处的保存式道路需要先接出普通路段，再调整车道数量");
                var selected=lane(road.edge().profile(),laneId);
                boolean enters=road.start().id().equals(node);double length=road.ribbon().length();
                double distance=Math.min(length,limit-used);
                result.add(new Step(road,selected,enters?0:length,enters?distance:length-distance,used,used+distance));used+=distance;
                node=enters?road.end().id():road.start().id();
                if(distance<length-1e-7||incident(node).size()!=2)break;
                // Only the selected authored alignment is changed. A real junction ends the operation.
            }
            return result;
        }
        void endpoint(LaneJunctions.Target target,RampOptions options,boolean departure) {
            var node=socket(target,departure);
            double transfer=transferLength(node,target,departure);
            if(departure&&options.exit()!=RampOptions.Exit.AUXILIARY&&RampOptions.outer(target)){
                outerExit(node,target,options.exit()==RampOptions.Exit.KEEP_LANE);return;
            }
            if(departure&&options.exit()!=RampOptions.Exit.AUXILIARY){
                boolean keep=options.exit()==RampOptions.Exit.KEEP_LANE;
                double ordinary=keep?Math.max(48,target.lane().width()*16):Math.max(24,target.lane().width()*8);
                double requested=ordinary+(keep?transfer:0);
                var downstream=chain(node,target,true,keep?requested:Double.POSITIVE_INFINITY);
                if(downstream.isEmpty())throw new IllegalArgumentException("汇出点后没有可调整的主路，请将接点移入路段");
                var first=downstream.get(0);double anchor=first.from();
                if(!keep&&transfer>1e-7){
                    first=downstream.stream().filter(step->step.end()>transfer+1e-7).findFirst()
                            .orElseThrow(()->new IllegalArgumentException("内侧匝道升降引段之后没有主路渐变空间，请调整接点"));
                    anchor=first.from()+Math.signum(first.to()-first.from())*Math.max(0,transfer-first.begin());
                }
                var receiver=receiver(first.road().edge().profile(),first.selected());
                if(receiver==null){
                    var steps=keep?chain(node,target,true,requested):downstream;
                    double transition=Math.min(requested,steps.get(steps.size()-1).end());
                    for(var step:steps){
                        var road=roads.get(step.road().edge().id());var spans=new ArrayList<>(road.edge().tapers());
                        double begin=Math.min(1,step.begin()/transition),end=Math.min(1,step.end()/transition);
                        double finish=step.begin()>=transition?step.to():step.from()+Math.signum(step.to()-step.from())*Math.min(Math.abs(step.to()-step.from()),transition-step.begin());
                        spans.add(keep?new LaneTapers.Span(node.id(),step.selected().id(),LaneTapers.CLOSED_EDGE,step.from(),finish,begin,end,.18,.28,true):
                                new LaneTapers.Span(node.id(),step.selected().id(),LaneTapers.CLOSED_EDGE,step.from(),finish,begin,end));
                        replace(new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans)));
                    }
                    return;
                }
                var plan=LaneTapers.plan(node.id(),first.road(),first.selected().id(),receiver.id(),anchor,requested,this::incident);
                if(!keep)plan=LaneTapers.extendClosed(plan,this::incident);
                double closed=transfer>1e-7?Math.min(.18,ordinary*.18/plan.length()):.18;
                double reopen=transfer>1e-7?Math.min(.98,Math.max(closed,(transfer+ordinary*.28)/plan.length())):.28;
                for(var piece:plan.pieces()){
                    var road=roads.get(piece.road().edge().id());var v=piece.span();
                    var span=keep?new LaneTapers.Span(v.id(),v.lane(),v.receiver(),v.from(),v.to(),v.begin(),v.end(),closed,reopen,true):v;
                    var spans=new ArrayList<>(road.edge().tapers());spans.add(span);replace(new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans)));
                }
                return;
            }
            String added=ADDED_PREFIX+node.id();
            double ordinaryApproach=Math.max(24,target.lane().width()*8);
            double arrivalContact=!departure&&options.entry()==RampOptions.Entry.MERGE_LANE&&RampOptions.outer(target)?mouthLength(node,target,false):0;
            double approach=ordinaryApproach+(!departure&&options.entry()==RampOptions.Entry.MERGE_LANE?Math.max(transfer,arrivalContact):0);
            var up=chain(node,target,false,approach);
            double tail=departure?Math.max(16,target.lane().width()*4):options.entry()==RampOptions.Entry.ADD_LANE?Double.POSITIVE_INFINITY:
                    options.entry()==RampOptions.Entry.AUXILIARY?Math.max(64,target.lane().width()*20):Math.max(32,target.lane().width()*10);
            var down=chain(node,target,true,tail);
            if(up.isEmpty()||down.isEmpty())throw new IllegalArgumentException("新增车道需要接点前后都有主路，请将接点移入路段");
            double upLength=up.get(up.size()-1).end(),downLength=down.get(down.size()-1).end();
            var rampBands=rampMotor(node);
            boolean branchSuppliesUpstream=!departure&&(options.entry()==RampOptions.Entry.ADD_LANE||options.entry()==RampOptions.Entry.AUXILIARY);
            boolean slow=SlowCrossings.requires(target.host().edge().profile(),target.lane());
            for(var step:up)add(step,added,node.id(),branchSuppliesUpstream?1:step.begin()/upLength,branchSuppliesUpstream?1:step.end()/upLength,
                    slow&&branchSuppliesUpstream?step.begin()/upLength:Double.NaN,slow&&branchSuppliesUpstream?step.end()/upLength:Double.NaN,rampBands);
            for(var step:down){
                boolean constant=!departure&&options.entry()==RampOptions.Entry.ADD_LANE;
                // A departure takes the extra lane with it. There is no second
                // main-road taper beyond the socket underneath the diverging ramp.
                add(step,added,node.id(),departure?1:constant?0:step.begin()/downLength,departure?1:constant?0:step.end()/downLength,
                        slow&&departure?step.begin()/downLength:Double.NaN,slow&&departure?step.end()/downLength:Double.NaN,rampBands);
            }
            if(!departure&&options.entry()==RampOptions.Entry.MERGE_LANE){
                // The selected original lane owns the arrival. Its upstream
                // reservation guides through traffic into the temporary relief
                // lane; an auxiliary arrival instead owns the new outside lane.
                double closed=transfer>1e-7?Math.min(.28,ordinaryApproach*.28/upLength):Math.max(.001,Math.min(.45,(upLength-arrivalContact-4)/upLength));
                double reopen=transfer>1e-7?Math.max(closed,1-Math.min(.25,ordinaryApproach*.25/upLength)):.999;
                var reserved=RampOptions.outer(target)?departingLanes(node,target):List.of(target.lane().id());
                for(var step:up){
                    var road=roads.get(step.road().edge().id());var spans=new ArrayList<>(road.edge().tapers());
                    String receiving=added;
                    for(int i=0;i<reserved.size();i++){
                        String source=reserved.get(i);
                        UUID reservation=UUID.nameUUIDFromBytes((node.id()+":arrival-reservation:"+source).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        spans.add(new LaneTapers.Span(reservation,source,receiving,step.to(),step.from(),
                                1-step.end()/upLength,1-step.begin()/upLength,closed,reopen,true));
                        receiving=source;
                    }
                    replace(new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans)));
                }
                return;
            }
            String socketLane=added;double closest=Double.POSITIVE_INFINITY;
            for(var host:incident(node.socket().hostNode())){
                var path=host.ribbon();var row=path.station(host.start().id().equals(node.socket().hostNode())?0:path.length());
                for(var band:LaneTapers.lanes(host.edge().profile()))if(band.id().equals(added)||band.id().startsWith(added+":")){
                    var lo=row.at(band.center()-band.width()/2);var hi=row.at(band.center()+band.width()/2);
                    if(lo.distance(hi)<1e-6)continue;
                    double distance=row.at(band.center()).add(new Point3(0,band.height(),0)).distance(node.position());
                    if(distance<closest){closest=distance;socketLane=band.id();}
                }
            }
            for(var road:new ArrayList<>(after.values())){
                var a=retarget(road.start(),node,socketLane);var b=retarget(road.end(),node,socketLane);
                if(a!=road.start()||b!=road.end())replace(new RoadGraph.Segment(a,b,road.edge()));
            }
        }
        List<LaneTapers.Lane> rampMotor(RoadGraph.Node socket){
            for(var road:after.values())if(road.start().id().equals(socket.id())||road.end().id().equals(socket.id()))
                return LaneTapers.lanes(road.edge().profile());
            throw new IllegalArgumentException("未找到匝道断面");
        }
        List<String> departingLanes(RoadGraph.Node socket,LaneJunctions.Target target){
            int count=rampMotor(socket).size(),side=RampOptions.outerSide(target.host().edge().profile(),target.lane());
            var group=LaneTapers.lanes(target.host().edge().profile()).stream()
                    .filter(l->l.flow()==target.lane().flow()&&(l.center()-target.lane().center())*side<=1e-7)
                    .sorted(Comparator.comparingDouble(l->-side*l.center())).limit(count).toList();
            if(group.size()!=count)throw new IllegalArgumentException("所选主路车道不足以接出此匝道断面");
            return group.stream().map(LaneTapers.Lane::id).toList();
        }
        /** At an outer lane exit the branch owns the departing lane from the
         * socket onwards. Closing it as an ordinary lane merge left a second
         * triangular carriageway between the through road and the branch. */
        void outerExit(RoadGraph.Node socket,LaneJunctions.Target target,boolean keep){
            var ids=departingLanes(socket,target);
            double contact=mouthLength(socket,target,true);
            double requested=Math.max(48,contact+Math.max(24,target.lane().width()*8));
            var steps=chain(socket,target,true,keep?requested:Double.POSITIVE_INFINITY);
            if(steps.isEmpty())throw new IllegalArgumentException("汇出点后没有可调整的主路，请将接点移入路段");
            double length=steps.get(steps.size()-1).end();
            double reopen=Math.min(.95,Math.max(.28,(contact+4)/Math.max(1,length)));
            boolean slow=!keep&&SlowCrossings.requires(target.host().edge().profile(),target.lane());
            double outsideLength=Math.min(length,Math.max(24,ids.size()*target.lane().width()*8));
            for(var step:steps){
                var road=roads.get(step.road().edge().id());
                if(slow)road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(sideBuffer(road.edge().profile(),step.selected().id(),socket.id())));
                var spans=new ArrayList<>(road.edge().tapers());
                for(int i=0;i<ids.size();i++){
                    var source=lane(road.edge().profile(),ids.get(i));var receiving=receiver(road.edge().profile(),source);
                    String receivingId=receiving==null?LaneTapers.CLOSED_EDGE:receiving.id();
                    UUID id=i==0?socket.id():UUID.nameUUIDFromBytes((socket.id()+":exit:"+source.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    // The ramp's actual pavement masks the reserved paint. The
                    // first closed lane therefore starts at its real inner edge,
                    // not at a fabricated merge curve through the departing lane.
                    var span=keep?new LaneTapers.Span(id,source.id(),receivingId,step.from(),step.to(),step.begin()/length,step.end()/length,.001,reopen,true):
                            new LaneTapers.Span(id,source.id(),receivingId,step.from(),step.to(),1,1);
                    if(slow)span=span.withOuter(Math.min(1,step.begin()/outsideLength),Math.min(1,step.end()/outsideLength));
                    spans.add(span);
                }
                replace(new RoadGraph.Segment(road.start(),road.end(),road.edge().withTapers(spans)));
            }
        }
        /** Longitudinal extent of the actual first projected contact with the
         * selected lane, measured across host and ramp work pieces. */
        double mouthLength(RoadGraph.Node socket,LaneJunctions.Target target,boolean departure){
            var route=new LinkedHashMap<UUID,RoadGraph.Segment>();UUID alignment=null;
            for(var road:after.values())if((departure?road.start():road.end()).id().equals(socket.id())){alignment=road.edge().alignment();break;}
            if(alignment==null)return 0;
            for(var road:rampRoute)if(road.edge().alignment().equals(alignment))route.put(road.edge().id(),road);
            for(var road:after.values())if(road.edge().alignment().equals(alignment))route.put(road.edge().id(),road);
            var hostSteps=chain(socket,target,departure,Double.POSITIVE_INFINITY);
            double extent=0;var faces=new ArrayList<RoadEnvelope.Deck>();var owners=new IdentityHashMap<RoadEnvelope.Deck,Step>();
            for(var step:hostSteps){
                var path=step.road().ribbon().trim(Math.min(step.from(),step.to()),Math.max(step.from(),step.to()));
                var lane=step.selected();
                for(var face:RoadEnvelope.strip(path,lane.center()-lane.width()/2,lane.center()+lane.width()/2,lane.height(),0)){faces.add(face);owners.put(face,step);}
            }
            if(faces.isEmpty())return 0;
            var index=new DeckClipIndex(faces);var nearby=new ArrayList<RoadEnvelope.Deck>();
            var visited=new HashSet<UUID>();UUID at=socket.id();boolean touching=false;
            while(visited.size()<256){
                RoadGraph.Segment next=null;
                for(var road:route.values())if(!visited.contains(road.edge().id())&&(departure?road.start():road.end()).id().equals(at)){next=road;break;}
                if(next==null)break;visited.add(next.edge().id());var path=next.ribbon();
                var decks=RoadEnvelope.decks(path,next.edge().profile(),0);
                var strips=new TreeMap<Integer,List<RoadEnvelope.Deck>>();for(var f:decks)strips.computeIfAbsent(f.strip(),k->new ArrayList<>()).add(f);
                for(var group:(departure?strips:strips.descendingMap()).values()){
                    boolean here=false;
                    for(var face:group){
                        nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
                        for(var host:nearby){
                            var overlap=RoadEnvelope.overlap(face,host);if(!RoadEnvelope.hasArea(overlap))continue;here=true;
                            var step=owners.get(host);var hp=step.road().ribbon();
                            for(var point:overlap){double m=Gantries.project(hp,point);extent=Math.max(extent,step.begin()+Math.signum(step.to()-step.from())*(m-step.from()));}
                        }
                    }
                    if(!here&&touching)return Math.max(0,extent);touching|=here;
                }
                at=(departure?next.end():next.start()).id();
            }
            return Math.max(0,extent);
        }
        /** Keep through lanes in place until an inner ramp has cleared its selected band. */
        double transferLength(RoadGraph.Node socket,LaneJunctions.Target target,boolean departure){
            if(RampOptions.outer(target))return 0;
            var first=after.values().stream().filter(road->(departure?road.start():road.end()).id().equals(socket.id())).findFirst().orElse(null);
            if(first==null)return 0;
            var planned=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var road:rampRoute)if(road.edge().alignment().equals(first.edge().alignment()))planned.put(road.edge().id(),road);
            for(var road:after.values())if(road.edge().alignment().equals(first.edge().alignment()))planned.put(road.edge().id(),road);
            var candidates=List.copyOf(planned.values());
            var route=new ArrayList<RoadGraph.Segment>();var seen=new HashSet<UUID>();UUID current=socket.id();
            while(true){
                RoadGraph.Segment next=null;
                for(var road:candidates)if(!seen.contains(road.edge().id())&&(departure?road.start():road.end()).id().equals(current)){next=road;break;}
                if(next==null)break;seen.add(next.edge().id());route.add(next);current=(departure?next.end():next.start()).id();
            }
            if(!departure)Collections.reverse(route);
            var hosts=roads.values().stream().filter(road->road.edge().alignment().equals(target.host().edge().alignment())).toList();
            var hostChain=chain(socket,target,departure,Double.POSITIVE_INFINITY);
            if(hostChain.isEmpty())return 0;
            var step=hostChain.get(0);var host=step.road();
            var attached=new LaneJunctions.Target(host,step.selected(),host.start().id().equals(socket.socket().hostNode())?0:1,0,target.side());
            return LaneTransfers.approachLength(attached,route,hosts,departure);
        }
        void add(Step step,String added,UUID id,double begin,double end,double outerBegin,double outerEnd,List<LaneTapers.Lane> rampBands) {
            var road=roads.get(step.road().edge().id());var profile=road.edge().profile();var selected=lane(profile,step.selected().id());
            var bands=new ArrayList<>(profile.bands());int index=0;while(!bands.get(index).id().equals(selected.id()))index++;
            int side=RampOptions.outerSide(profile,selected);var source=bands.get(index);
            var spans=new ArrayList<>(road.edge().tapers());String previous=selected.id();
            for(int i=0;i<rampBands.size();i++){
                var motor=rampBands.get(side>0?i:rampBands.size()-1-i);String name=i==0?added:added+":"+i;
                var extra=new CrossSection.Band(name,CrossSection.Kind.MOTOR,selected.flow(),motor.width(),selected.height(),source.material());
                bands.add(side>0?index+i+1:index,extra);
                UUID spanId=i==0?id:UUID.nameUUIDFromBytes((id+":extra:"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if(begin>1e-9||end>1e-9){
                    var span=new LaneTapers.Span(spanId,name,previous,step.from(),step.to(),begin,end);
                    if(Double.isFinite(outerBegin))span=span.withOuter(outerBegin,outerEnd);
                    spans.add(span);
                }
                previous=name;
            }
            var expanded=new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
            if(Double.isFinite(outerBegin))expanded=sideBuffer(expanded,selected.id(),id);
            replace(new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(expanded).withTapers(spans)));
        }
        RoadJunctions.Layout finish(RoadJunctions.Layout old) {
            RoadGraph.Node last=old.end();for(var road:after.values())for(var node:List.of(road.start(),road.end()))if(node.id().equals(last.id()))last=node;
            return new RoadJunctions.Layout(List.copyOf(before.values()),List.copyOf(after.values()),old.junctions(),last);
        }
    }
    private static RoadGraph.Node retarget(RoadGraph.Node value,RoadGraph.Node old,String lane) {
        if(!value.id().equals(old.id()))return value;var s=value.socket();
        return new RoadGraph.Node(value.id(),value.position(),value.rules(),new RoadGraph.LaneSocket(s.hostNode(),lane,s.firstPort(),s.secondPort(),s.side(),s.fixedNode(),s.slowCrossing()),value.signals(),value.curveCut(),value.oneSide(),value.mainPort(),value.furniture());
    }
    private static LaneTapers.Lane lane(CrossSection profile,String id) {
        return LaneTapers.lanes(profile).stream().filter(l->l.id().equals(id)).findFirst().orElseThrow(()->new IllegalArgumentException("所选车道已改变"));
    }
    public static CrossSection sideBuffer(CrossSection profile,String selected,UUID socket){
        int side=RampOptions.outerSide(profile,lane(profile,selected));var bands=new ArrayList<>(profile.bands());
        int motor=-1;
        for(int i=side>0?bands.size()-1:0;i>=0&&i<bands.size();i-=side){
            var kind=bands.get(i).kind();if(kind==CrossSection.Kind.MOTOR||kind==CrossSection.Kind.BUS){motor=i;break;}
        }
        if(motor<0)return profile;
        boolean slow=false;
        for(int i=motor+side;i>=0&&i<bands.size();i+=side){
            var band=bands.get(i);
            if(band.id().startsWith(SIDE_BUFFER_PREFIX))return profile;
            if(band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK){slow=true;break;}
        }
        if(!slow)return profile;
        var source=bands.get(motor);
        bands.add(side>0?motor+1:motor,new CrossSection.Band(SIDE_BUFFER_PREFIX+socket,CrossSection.Kind.SHOULDER,
                CrossSection.Flow.NONE,.01,source.height(),source.material()));
        return new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    private static LaneTapers.Lane receiver(CrossSection profile,LaneTapers.Lane source) {
        return LaneTapers.lanes(profile).stream().filter(l->LaneTapers.adjacent(source,l))
                .min(Comparator.comparingDouble(l->Math.abs(l.center()))).orElse(null);
    }
    private RampSections() {}
}
