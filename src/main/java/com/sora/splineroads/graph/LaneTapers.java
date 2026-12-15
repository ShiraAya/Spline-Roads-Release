package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Local lane-to-lane movement measured along the host road, from the player's anchor to the junction mouth. */
public final class LaneTapers {
    public static final double DEFAULT_LENGTH=32;
    public static final String CLOSED_EDGE="__sr_closed_edge__";
    /** A local width transition of the connector's own paved shoulder. It never consumes a motor lane. */
    public static final String SHOULDER_EDGE="__sr_shoulder_edge__";
    /** A real vehicle crossing opens an outside separator without deleting its
     * neighbouring pedestrian or bicycle band. The original profile is retained. */
    public static final String PAVEMENT_OPENING="__sr_pavement_opening__";
    public record Lane(String id,CrossSection.Flow flow,double center,double width,double height){}
    /** A last lane can close at its inner boundary without inventing a receiving traffic lane. */
    public static Lane receiver(CrossSection profile,Span span){
        var slots=lanes(profile);return receiver(slots,profile,lane(slots,span.lane()),span.receiver());
    }
    private static Lane receiver(List<Lane> slots,CrossSection profile,Lane source,String id){
        if(!CLOSED_EDGE.equals(id))return lane(slots,id);
        int side=source.id().startsWith(RampSections.ADDED_PREFIX)?RampSections.addedSide(profile,source):RampOptions.outerSide(profile,source);
        return new Lane(CLOSED_EDGE,source.flow(),source.center()-side*source.width()/2,0,source.height());
    }
    public record Span(UUID id,String lane,String receiver,double from,double to,double begin,double end,double closedAt,double reopenAt,boolean painted,double outerBegin,double outerEnd){
        public Span(UUID id,String lane,String receiver,double from,double to,double begin,double end){this(id,lane,receiver,from,to,begin,end,1,1,false,begin,end);}
        public Span(UUID id,String lane,String receiver,double from,double to,double begin,double end,double closedAt,double reopenAt){this(id,lane,receiver,from,to,begin,end,closedAt,reopenAt,false,begin,end);}
        public Span(UUID id,String lane,String receiver,double from,double to,double begin,double end,double closedAt,double reopenAt,boolean painted){this(id,lane,receiver,from,to,begin,end,closedAt,reopenAt,painted,begin,end);}
        public Span withOuter(double first,double last){return new Span(id,lane,receiver,from,to,begin,end,closedAt,reopenAt,painted,first,last);}
        public boolean shoulder(){return SHOULDER_EDGE.equals(receiver);}
        public boolean opening(){return PAVEMENT_OPENING.equals(receiver);}
        public boolean separateOuter(){return !shoulder()&&!temporary()&&(Math.abs(outerBegin-begin)>1e-10||Math.abs(outerEnd-end)>1e-10);}
        public double outerShift(double station){double t=outerProgress(station);return separateOuter()?t*t*(3-2*t):shift(station);}
        public boolean temporary(){return reopenAt<1;}
        public double shift(double station){
            double t=progress(station);
            // A shoulder's phase and end widths are separate. Keeping the same
            // end fractions on every work piece preserves one smooth curve.
            if(shoulder())return outerBegin+(outerEnd-outerBegin)*t*t*(3-2*t);
            if(temporary())t=t<closedAt?t/closedAt:t<=reopenAt?1:(1-t)/(1-reopenAt);
            return t*t*(3-2*t);
        }
        public Span{
            Objects.requireNonNull(id);
            if(!(closedAt>0&&closedAt<=reopenAt&&reopenAt<=1)||lane==null||receiver==null||lane.equals(receiver)||!Double.isFinite(from)||!Double.isFinite(to)||
                Math.min(from,to)<0||from==to||!(begin>=0&&begin<=1&&end>=0&&end<=1&&outerBegin>=0&&outerBegin<=1&&outerEnd>=0&&outerEnd<=1)||reopenAt<1&&begin>=end)throw new IllegalArgumentException("无效的合流区间");
        }
        public Span slice(double lower,double upper){
            if(opening()){
                double a=Math.max(lower,Math.min(from,to)),b=Math.min(upper,Math.max(from,to));
                return b-a<=1e-7?null:new Span(id,lane,receiver,a-lower,b-lower,0,1);
            }
            if(shoulder()){
                double bound=Double.isFinite(upper)?upper:Math.max(lower+1,Math.max(from,to));
                if(bound<=lower+1e-7)return null;
                double start=Math.max(lower,Math.min(bound,from)),finish=Math.max(lower,Math.min(bound,to));
                if(Math.abs(start-finish)<1e-7){
                    double meter=(lower+bound)/2;if(shift(meter)<=1e-9)return null;
                    return new Span(id,lane,receiver,to>from?0:bound-lower,to>from?bound-lower:0,
                            progress(meter),progress(meter),1,1,false,outerBegin,outerEnd);
                }
                return new Span(id,lane,receiver,start-lower,finish-lower,progress(start),progress(finish),1,1,false,outerBegin,outerEnd);
            }
            if(temporary()){
                double a=Math.max(lower,Math.min(from,to)),b=Math.min(upper,Math.max(from,to));if(a>=b-1e-7)return null;
                double start=to>from?a:b,finish=to>from?b:a;
                return new Span(id,lane,receiver,start-lower,finish-lower,progress(start),progress(finish),closedAt,reopenAt,painted);
            }
            // A permanent drop also owns the downstream work pieces. Keep its
            // fully closed state when an edit splits beyond the taper itself.
            double endBound=Double.isFinite(upper)?upper:Math.max(lower+1,Math.max(from,to));
            if(endBound<=lower+1e-7)return null;
            double start=Math.max(lower,Math.min(endBound,from)),finish=Math.max(lower,Math.min(endBound,to));
            if(Math.abs(start-finish)<1e-7){
                double weight=progress((lower+endBound)/2);if(weight<=1e-9)return null;
                double outside=outerProgress((lower+endBound)/2);
                return new Span(id,lane,receiver,to>from?0:endBound-lower,to>from?endBound-lower:0,weight,weight,1,1,painted,outside,outside);
            }
            return new Span(id,lane,receiver,start-lower,finish-lower,progress(start),progress(finish),1,1,painted,outerProgress(start),outerProgress(finish));
        }
        private double progress(double station){
            double f=Math.max(0,Math.min(1,(station-from)/(to-from)));
            return begin+(end-begin)*f;
        }
        private double outerProgress(double station){
            double f=Math.max(0,Math.min(1,(station-from)/(to-from)));
            return outerBegin+(outerEnd-outerBegin)*f;
        }
    }
    public record Piece(RoadGraph.Segment road,Span span){}
    public static List<Span> within(List<Span> spans,double from,double to){
        return spans.stream().map(s->s.slice(from,to)).filter(Objects::nonNull).toList();
    }
    public static List<Span> reproject(List<Span> spans,RoadRibbon original,RoadRibbon changed){
        var result=new ArrayList<Span>();
        for(var s:spans){
            double a=Gantries.project(changed,original.station(s.from).center()),b=Gantries.project(changed,original.station(s.to).center());
            if((b-a)*(s.to-s.from)<=1e-8)throw new IllegalArgumentException("调整后合流区间不再有效，请先移除合流");
            result.add(new Span(s.id,s.lane,s.receiver,a,b,s.begin,s.end,s.closedAt,s.reopenAt,s.painted,s.outerBegin,s.outerEnd));
        }
        return List.copyOf(result);
    }
    public static void validate(CrossSection profile,List<Span> spans){
        if(spans.isEmpty())return;
        var slots=lanes(profile);var ids=new HashSet<UUID>();
        for(var s:spans){
            boolean valid;
            if(s.opening())valid=!s.temporary()&&!s.painted()&&profile.bands().stream().anyMatch(b->b.id().equals(s.lane())&&(b.kind()==CrossSection.Kind.PLANTING||b.kind()==CrossSection.Kind.BARRIER||b.kind()==CrossSection.Kind.MEDIAN));
            else if(s.shoulder())valid=!s.temporary()&&!s.painted()&&shoulderSide(profile,s.lane())!=0;
            else{var a=lane(slots,s.lane);var b=receiver(slots,profile,a,s.receiver);valid=adjacent(a,b);}
            if(!ids.add(s.id)||!valid)
                throw new IllegalArgumentException("横截面与已设合流不一致");
            for(var other:spans)if(s!=other&&s.lane.equals(other.lane)&&
                Math.min(Math.max(s.from,s.to),Math.max(other.from,other.to))-Math.max(Math.min(s.from,s.to),Math.min(other.from,other.to))>1e-6)
                throw new IllegalArgumentException("同一车道的合流范围发生重叠");
        }
    }
    public record Plan(double requested,double length,List<Piece> pieces){}
    private record Step(RoadGraph.Segment road,Lane lane,Lane receiver,double from,double to){}
    public static List<Lane> lanes(CrossSection section){
        double left=-section.width()/2;var lanes=new ArrayList<Lane>();
        for(var b:section.bands()){
            if((b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS)&&b.direction()!=CrossSection.Flow.NONE)
                lanes.add(new Lane(b.id(),b.direction(),left+b.width()/2,b.width(),b.height()));
            left+=b.width();
        }
        return List.copyOf(lanes);
    }
    /** Nominal bands survive undo and re-edit; a fully closed band carries no traffic. */
    public static double physicalWidth(Lane lane,RoadRibbon.Station row){
        return row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2));
    }
    public static List<Lane> activeLanes(CrossSection section,RoadRibbon.Station row){
        return lanes(section).stream().filter(lane->physicalWidth(lane,row)>1e-5).toList();
    }
    public static CrossSection.Flow oneWayFlow(CrossSection section,RoadRibbon.Station row){
        var flow=CrossSection.Flow.NONE;
        for(var lane:activeLanes(section,row)){
            if(lane.flow()==CrossSection.Flow.BOTH||flow!=CrossSection.Flow.NONE&&flow!=lane.flow())return CrossSection.Flow.NONE;
            flow=lane.flow();
        }
        return flow;
    }
    /** Only real local opposing carriageways need a central separator. */
    public static boolean opposingTraffic(CrossSection section,RoadRibbon.Station row){
        boolean forward=false,reverse=false;
        for(var lane:lanes(section))if(physicalWidth(lane,row)>1e-5){
            forward|=lane.flow()==CrossSection.Flow.FORWARD;
            reverse|=lane.flow()==CrossSection.Flow.REVERSE;
            if(forward&&reverse)return true;
        }
        return false;
    }
    private static Lane lane(List<Lane> lanes,String key){
        return lanes.stream().filter(l->l.id().equals(key)).findFirst().orElseThrow(()->new IllegalArgumentException("所选车道已改变"));
    }
    public static boolean adjacent(Lane a,Lane b){
        return !a.id.equals(b.id)&&a.flow==b.flow&&Math.abs(Math.abs(a.center-b.center)-(a.width+b.width)/2)<1e-7;
    }
    private static int shoulderSide(CrossSection profile,String id){
        var slots=lanes(profile);if(slots.isEmpty())return 0;
        double min=slots.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow();
        double max=slots.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow(),x=-profile.width()/2;
        for(var band:profile.bands()){
            double right=x+band.width();
            if(band.id().equals(id))return band.kind()!=CrossSection.Kind.SHOULDER?0:right<=min+1e-8?-1:x>=max-1e-8?1:0;
            x=right;
        }
        return 0;
    }
    private static Lane shoulder(CrossSection profile,String id){
        double x=-profile.width()/2;
        for(var band:profile.bands()){
            if(band.id().equals(id))return new Lane(id,band.direction(),x+band.width()/2,band.width(),band.height());
            x+=band.width();
        }
        throw new IllegalArgumentException("匝道边带已改变");
    }
    public static Plan plan(UUID id,RoadGraph.Segment first,String source,String target,double anchor,double requested,
                            Function<UUID,List<RoadGraph.Segment>> incident){
        if(!Double.isFinite(requested)||requested<=0||!Double.isFinite(anchor)||anchor<0||anchor>first.ribbon().length())
            throw new IllegalArgumentException("请检查接入点里程与渐变长度");
        var road=first;double station=anchor,travelled=0;var steps=new ArrayList<Step>();var visited=new HashSet<UUID>();
        var slots=lanes(road.edge().profile());var lane=lane(slots,source);var receiver=lane(slots,target);
        if(!adjacent(lane,receiver))
            throw new IllegalArgumentException("合流的两条车道应相邻并同向");
        while(travelled<requested-1e-7&&visited.add(road.edge().id())){
            boolean forward=lane.flow()==CrossSection.Flow.FORWARD;
            var exit=forward?road.end():road.start();var arms=incident.apply(exit.id());double length=road.ribbon().length();
            double mouth=forward?length:0;
            if(arms.size()>2){
                var hub=RoadJunctions.hub(exit,arms);
                if(hub==null)throw new IllegalArgumentException("请先调整路口接入区，当前无法确定入口边界");
                double cut=hub.cuts().get(road.edge().id());mouth=forward?length-cut:cut;
            }
            double available=forward?mouth-station:station-mouth;
            if(available>1e-7){
                double take=Math.min(available,requested-travelled),end=station+(forward?take:-take);
                steps.add(new Step(road,lane,receiver,station,end));travelled+=take;
            }
            if(travelled>=requested-1e-7||arms.size()!=2)break;
            var next=arms.get(0).edge().id().equals(road.edge().id())?arms.get(1):arms.get(0);
            boolean entersAtStart=next.start().id().equals(exit.id());var downstream=lanes(next.edge().profile());
            var flow=entersAtStart?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var following=continuation(downstream,lane,flow);var receiving=continuation(downstream,receiver,flow);
            if(following==null||receiving==null||!adjacent(following,receiving))break;
            road=next;lane=following;receiver=receiving;station=entersAtStart?0:road.ribbon().length();
        }
        if(steps.isEmpty())throw new IllegalArgumentException("接入点已经到达路口，当前方向没有渐变空间");
        var pieces=new ArrayList<Piece>();double used=0;
        for(var step:steps){
            double begin=used/travelled;used+=Math.abs(step.to-step.from);
            pieces.add(new Piece(step.road,new Span(id,step.lane.id,step.receiver.id,step.from,step.to,begin,Math.min(1,used/travelled))));
        }
        return new Plan(requested,travelled,List.copyOf(pieces));
    }
    private static Lane continuation(List<Lane> lanes,Lane old,CrossSection.Flow flow){
        double offset=flow==old.flow?old.center:-old.center;
        for(var lane:lanes)if(lane.flow==flow&&lane.id.equals(old.id)&&Math.abs(lane.center-offset)<.01)return lane;
        for(var lane:lanes)if(lane.flow==flow&&Math.abs(lane.center-offset)<.01&&Math.abs(lane.width-old.width)<.01)return lane;
        return null;
    }
    /** Extend a completed permanent merge across subsequent ordinary work pieces. */
    public static Plan extendClosed(Plan plan,Function<UUID,List<RoadGraph.Segment>> incident){
        if(plan.pieces().isEmpty())return plan;
        var pieces=new ArrayList<>(plan.pieces());var last=pieces.get(pieces.size()-1);
        var road=last.road();var span=last.span();var visited=new HashSet<UUID>();
        for(var piece:pieces)visited.add(piece.road().edge().id());
        var source=lane(lanes(road.edge().profile()),span.lane());
        var receiver=receiver(road.edge().profile(),span);
        while(visited.size()<4096){
            boolean forward=source.flow()==CrossSection.Flow.FORWARD;
            var exit=forward?road.end():road.start();var arms=incident.apply(exit.id());
            if(exit.socket()!=null||arms.size()!=2)break;
            var prior=road;
            var next=arms.stream().filter(r->!r.edge().id().equals(prior.edge().id())).findFirst().orElseThrow();
            var edge=next.edge();
            if(edge.form()!=null||edge.interchange()!=null||edge.toll()!=null||!edge.rail().sources().isEmpty()||!visited.add(edge.id()))break;
            boolean enters=next.start().id().equals(exit.id());var flow=enters?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var slots=lanes(edge.profile());var following=continuation(slots,source,flow);
            var receiving=following!=null&&CLOSED_EDGE.equals(span.receiver())?receiver(slots,edge.profile(),following,CLOSED_EDGE):continuation(slots,receiver,flow);
            if(following==null||receiving==null||!adjacent(following,receiving))break;
            double length=next.ribbon().length();
            pieces.add(new Piece(next,new Span(span.id(),following.id(),receiving.id(),enters?0:length,enters?length:0,1,1)));
            road=next;source=following;receiver=receiving;
        }
        return new Plan(plan.requested(),plan.length(),List.copyOf(pieces));
    }
    private static double mapped(RoadRibbon.Station row,double lateral){
        return row.widening()==null?lateral*row.widthScale():row.widening().offset(lateral);
    }
    /** One source of truth for permanent lane widths, pavement, collision and furniture.
     * Span shift is the removed fraction: 0→1 drops a lane, 1→0 adds it, and
     * 1→1 carries a completed drop across a construction work seam. */
    public static RoadRibbon shape(RoadRibbon path,CrossSection profile,List<Span> spans){
        if(spans.isEmpty())return path;
        for(var span:spans)if(span.opening())path=path.withDividerOpening(profile,span.from(),span.to(),span.lane());
        var active=spans.stream().filter(s->!s.temporary()&&!s.opening()).toList();if(active.isEmpty())return path;
        var slots=lanes(profile);var medians=centralBands(profile);var ticks=new TreeSet<Double>();
        double lo=path.stations().get(0).length(),hi=path.length();
        for(var row:path.stations())ticks.add(row.length());
        for(var span:active){
            double from=Math.max(lo,Math.min(span.from(),span.to())),to=Math.min(hi,Math.max(span.from(),span.to()));
            for(double d=from;d<to;d+=1)addTick(ticks,d);if(to>=lo&&to<=hi)addTick(ticks,to);
        }
        double profileWidth=profile.width();
        var boundaries=new TreeSet<Double>();double x=-profileWidth/2;boundaries.add(x);
        for(var band:profile.bands()){x+=band.width();boundaries.add(x);}
        var rows=new ArrayList<RoadRibbon.Station>();
        for(double meter:ticks){
            var row=path.station(meter);var mapping=new ArrayList<RoadRibbon.Lateral>();
            var strongest=new LinkedHashMap<String,Span>();
            for(var span:active){var old=strongest.get(span.lane());if(old==null||span.shift(meter)>old.shift(meter))strongest.put(span.lane(),span);}
            // Every cross-section boundary uses the same winning spans at this station.
            // Resolve their lane geometry once, retaining the original application order.
            var adjustments=new ArrayList<StationTaper>(strongest.size());
            for(var span:strongest.values()){
                var source=span.shoulder()?shoulder(profile,span.lane()):lane(slots,span.lane());
                int side=span.shoulder()?shoulderSide(profile,span.lane()):
                        source.center()>receiver(slots,profile,source,span.receiver()).center()?1:-1;
                double left=mapped(row,source.center()-source.width()/2),right=mapped(row,source.center()+source.width()/2);
                var buffer=span.separateOuter()?outerBuffer(profile,side):null;
                adjustments.add(new StationTaper(side,left,right,span.shift(meter),buffer,buffer==null?0:span.outerShift(meter)));
            }
            for(double at:boundaries){
                double base=mapped(row,at),target=base;
                for(var taper:adjustments){
                    int side=taper.side();double left=taper.left(),right=taper.right(),removed=taper.removed();
                    if(side>0)target-=Math.max(0,Math.min(right-left,base-left))*removed;
                    else target+=Math.max(0,Math.min(right-left,right-base))*removed;
                    var buffer=taper.buffer();
                    if(buffer!=null){
                        double share=Math.max(0,Math.min(1,(at-buffer[0])/(buffer[1]-buffer[0])));
                        target+=side*(right-left)*(removed-taper.outerRemoved())*share;
                    }
                }
                mapping.add(new RoadRibbon.Lateral(at,target));
            }
            mapping=collapseMedians(mapping,row,slots,medians);
            var shape=new RoadRibbon.Widening(-profileWidth/2,profileWidth/2,0,0,1,mapping);
            double width=mapping.get(mapping.size()-1).to()-mapping.get(0).to();
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),meter,width/profileWidth,shape,row.crossGrade()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    private record StationTaper(int side,double left,double right,double removed,double[] buffer,double outerRemoved){}
    private record CentralBand(double left,double right,CrossSection.Flow leftFlow,CrossSection.Flow rightFlow){}
    /** A physical separator belongs to opposite motor carriageways on its two sides. */
    public static boolean centralBand(CrossSection profile,int index){
        var bands=profile.bands();var band=bands.get(index);
        if(band.kind()!=CrossSection.Kind.MEDIAN&&band.kind()!=CrossSection.Kind.PLANTING
                &&band.kind()!=CrossSection.Kind.BARRIER&&band.kind()!=CrossSection.Kind.NOISE_WALL)return false;
        CrossSection.Flow before=CrossSection.Flow.NONE,after=CrossSection.Flow.NONE;
        for(int i=index-1;i>=0;i--)if(bands.get(i).kind()==CrossSection.Kind.MOTOR||bands.get(i).kind()==CrossSection.Kind.BUS){before=bands.get(i).direction();break;}
        for(int i=index+1;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.MOTOR||bands.get(i).kind()==CrossSection.Kind.BUS){after=bands.get(i).direction();break;}
        return before!=CrossSection.Flow.NONE&&after!=CrossSection.Flow.NONE&&before!=after;
    }
    private static List<CentralBand> centralBands(CrossSection profile){
        var bands=profile.bands();var result=new ArrayList<CentralBand>();double x=-profile.width()/2;
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);double left=x;x+=band.width();
            if(band.kind()!=CrossSection.Kind.MEDIAN&&band.kind()!=CrossSection.Kind.PLANTING
                    &&band.kind()!=CrossSection.Kind.BARRIER&&band.kind()!=CrossSection.Kind.NOISE_WALL)continue;
            CrossSection.Flow before=CrossSection.Flow.NONE,after=CrossSection.Flow.NONE;
            for(int j=i-1;j>=0;j--)if(bands.get(j).kind()==CrossSection.Kind.MOTOR||bands.get(j).kind()==CrossSection.Kind.BUS){before=bands.get(j).direction();break;}
            for(int j=i+1;j<bands.size();j++)if(bands.get(j).kind()==CrossSection.Kind.MOTOR||bands.get(j).kind()==CrossSection.Kind.BUS){after=bands.get(j).direction();break;}
            if(before!=CrossSection.Flow.NONE&&after!=CrossSection.Flow.NONE&&before!=after)
                result.add(new CentralBand(left,x,before,after));
        }
        return result;
    }
    /** A divider belongs to both carriageways. Contract it toward the surviving
     * side as the final lane disappears; the surviving lane's world position is
     * unchanged. The same mapping governs pavement, collision and furniture. */
    private static ArrayList<RoadRibbon.Lateral> collapseMedians(ArrayList<RoadRibbon.Lateral> mapping,
            RoadRibbon.Station original,List<Lane> lanes,List<CentralBand> medians){
        if(medians.isEmpty())return mapping;
        var widthMap=new RoadRibbon.Widening(0,0,0,0,1,mapping);
        record Contraction(double left,double right,double removed,int side){}
        var changes=new ArrayList<Contraction>();
        for(var median:medians){
            double leftRatio=0,rightRatio=0;
            for(var lane:lanes){
                double lo=lane.center()-lane.width()/2,hi=lane.center()+lane.width()/2;
                double base=Math.max(1e-9,mapped(original,hi)-mapped(original,lo));
                double ratio=Math.max(0,Math.min(1,(widthMap.offset(hi)-widthMap.offset(lo))/base));
                if(hi<=median.left()+1e-7&&lane.flow()==median.leftFlow())leftRatio=Math.max(leftRatio,ratio);
                if(lo>=median.right()-1e-7&&lane.flow()==median.rightFlow())rightRatio=Math.max(rightRatio,ratio);
            }
            double removed=1-Math.min(leftRatio,rightRatio);
            if(removed>1e-9)changes.add(new Contraction(widthMap.offset(median.left()),widthMap.offset(median.right()),removed,leftRatio<rightRatio?-1:1));
        }
        if(changes.isEmpty())return mapping;
        var next=new ArrayList<RoadRibbon.Lateral>();
        for(var point:mapping){
            double target=point.to();
            for(var change:changes){
                double width=change.right()-change.left();
                target+=change.side()<0?Math.max(0,Math.min(width,change.right()-point.to()))*change.removed()
                        :-Math.max(0,Math.min(width,point.to()-change.left()))*change.removed();
            }
            next.add(new RoadRibbon.Lateral(point.from(),target));
        }
        return next;
    }
    /** Slicing a taper subtracts accumulated lengths measured in world space.
     * Their error can exceed the ULP of the much smaller local station, so use
     * a nanometre floor as well. Otherwise translating a road far from the
     * origin creates duplicate, zero-area strips that break a continuous mouth. */
    private static void addTick(NavigableSet<Double> ticks,double meter){
        double epsilon=Math.max(1e-9,64*Math.ulp(Math.max(1,Math.abs(meter))));
        var before=ticks.floor(meter);if(before!=null&&meter-before<=epsilon)return;
        var after=ticks.ceiling(meter);if(after!=null&&after-meter<=epsilon)return;
        ticks.add(meter);
    }
    /** Only the explicit, initially zero-width buffer absorbs an independent
     * side-band movement. Every configured shoulder and slow band keeps its width. */
    private static double[] outerBuffer(CrossSection profile,int side){
        double edge=side<0?Double.POSITIVE_INFINITY:Double.NEGATIVE_INFINITY;
        for(var lane:lanes(profile))edge=side<0?Math.min(edge,lane.center()-lane.width()/2):Math.max(edge,lane.center()+lane.width()/2);
        double x=-profile.width()/2;
        for(var band:profile.bands()){
            double right=x+band.width();
            if(band.id().startsWith(RampSections.SIDE_BUFFER_PREFIX)&&
                    (side>0?x>=edge-1e-8:right<=edge+1e-8))return side>0?new double[]{x,right}:new double[]{right,x};
            x=right;
        }
        return null;
    }
    public static List<Point3> path(RoadRibbon ribbon,CrossSection profile,Span span){
        if(span.shoulder()||span.opening())return List.of();
        return line(ribbon,profile,span,false);
    }
    public static List<Point3> guide(RoadRibbon ribbon,CrossSection profile,Span span){
        if(!span.temporary()||span.painted())return List.of(); // The actual edge or hatch surface owns these borders.
        return line(ribbon,profile,span,true);
    }
    private static List<Point3> line(RoadRibbon ribbon,CrossSection profile,Span span,boolean boundary){
        var slots=lanes(profile);var source=lane(slots,span.lane);var target=receiver(slots,profile,source,span.receiver);
        double side=Math.signum(source.center-target.center);
        double a=boundary?source.center+side*source.width/2:source.center;
        double b=boundary?source.center-side*source.width/2:target.center;
        var stations=new TreeSet<Double>();stations.add(span.from);stations.add(span.to);
        for(var s:ribbon.stations())if(s.length()>Math.min(span.from,span.to)&&s.length()<Math.max(span.from,span.to))stations.add(s.length());
        int count=Math.max(1,(int)Math.ceil(Math.abs(span.to-span.from)));
        for(int i=1;i<count;i++)stations.add(span.from+(span.to-span.from)*i/count);
        var out=new ArrayList<Point3>();
        for(double m:span.from<span.to?stations:stations.descendingSet()){
            double f=span.shift(m);
            var p=ribbon.station(m).at(a+(b-a)*f);
            out.add(new Point3(p.x(),p.y()+source.height+(boundary?0:(target.height-source.height)*f),p.z()));
        }
        return List.copyOf(out);
    }
    private LaneTapers(){}
}
