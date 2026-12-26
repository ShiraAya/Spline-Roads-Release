package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.DoubleFunction;

/** Parallel upper/lower corridors with lane-level ramp landings and ordinary surface junctions. */
public final class DiamondLayout {
    private static final Point3 ZERO=new Point3(0,0,0);
    static final double STEP=2, HEADROOM=5.8, PLANTING_MIN=.85;
    public static boolean matches(InterchangeLayout.Style style){return style==InterchangeLayout.Style.DIAMOND||style==InterchangeLayout.Style.SPUI;}
    public static List<InterchangeLayout.MainRoad> mainRoads(InterchangeLayout.Style style){
        var out=new ArrayList<InterchangeLayout.MainRoad>();
        out.add(new InterchangeLayout.MainRoad("main_1","上层高架",List.of(1,2),false));
        out.add(new InterchangeLayout.MainRoad("main_2","下层道路 · 每向随高架加 2",List.of(3,4),true));
        out.add(new InterchangeLayout.MainRoad("main_3",style==InterchangeLayout.Style.SPUI?"横向道路":"横向道路 A",List.of(5,6),true));
        if(style==InterchangeLayout.Style.DIAMOND)out.add(new InterchangeLayout.MainRoad("main_4","横向道路 B",List.of(7,8),true));
        return List.copyOf(out);
    }
    public static InterchangeLayout.MainRoadOptions normalize(InterchangeLayout.Style style,InterchangeLayout.MainRoadOptions options){
        if(!matches(style))return options;
        var high=options.get("main_1");var ground=options.get("main_2");
        return options.with("main_2",new InterchangeLayout.Options(high.lanes()+4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,ground.lights(),ground.walk(),ground.cycle()));
    }
    public static InterchangeLayout.Plan place(InterchangeLayout.Style style,UUID owner,Point3 center,double angle,boolean mirror,boolean leftTraffic,InterchangeLayout.MainRoadOptions requested){
        var options=normalize(style,requested);var upper=options.get("main_1").profile(false);var lower=options.get("main_2").profile(false);
        if(leftTraffic){upper=StandardSections.mirror(upper);lower=StandardSections.mirror(lower);}
        double spacing=style==InterchangeLayout.Style.DIAMOND?Math.max(100,lower.width()*2.4):0;
        double junctionReserve=Math.max(48,lower.width()+12),landing=spacing+junctionReserve;
        double run=TrafficSignals.slowPath(upper)?300:200,extent=landing+run+64;
        var group=UUID.randomUUID();var roads=new ArrayList<RoadGraph.Segment>();var ports=new ArrayList<RoadGraph.Node>();
        var nodes=new HashMap<Point3,RoadGraph.Node>();
        DoubleFunction<Point3> elevated=x->transform(new Point3(x,10,0),center,angle,mirror);
        DoubleFunction<Point3> surface=x->transform(new Point3(x,0,0),center,angle,mirror);
        var upperId=UUID.randomUUID();var lowerId=UUID.randomUUID();
        var upperEnds=line(roads,nodes,owner,group,style,0,"主路 1",upperId,upper,RoadGraph.Structure.ELEVATED,elevated,-extent,extent,List.of());
        var crossings=style==InterchangeLayout.Style.SPUI?List.of(0d):List.of(-spacing,spacing);
        var lowerEnds=line(roads,nodes,owner,group,style,1,"主路 2",lowerId,lower,RoadGraph.Structure.GROUND,surface,-extent,extent,crossings);
        ports.addAll(upperEnds);ports.addAll(lowerEnds);
        for(int i=0;i<crossings.size();i++){
            final double x=crossings.get(i);var section=options.get("main_"+(i+3)).profile(false);if(leftTraffic)section=StandardSections.mirror(section);
            double reach=Math.max(96,lower.width()*2.2);
            var tips=line(roads,nodes,owner,group,style,i+2,"主路 "+(i+3),UUID.randomUUID(),section,RoadGraph.Structure.GROUND,
                    z->transform(new Point3(x,0,z),center,angle,mirror),-reach,reach,List.of(0d));
            ports.addAll(tips);
        }
        var out=connect(roads,upperId,lowerId,owner,group,style,extent-landing,extent+landing,run,mirror);
        return InterchangeSigns.decorate(new InterchangeLayout.Plan(out,ports));
    }
    private static Point3 transform(Point3 p,Point3 center,double angle,boolean mirror){
        double c=Math.cos(angle),s=Math.sin(angle),z=mirror?-p.z():p.z();
        return new Point3(center.x()+c*p.x()-s*z,center.y()+p.y(),center.z()+s*p.x()+c*z);
    }
    private static List<RoadGraph.Node> line(List<RoadGraph.Segment> roads,Map<Point3,RoadGraph.Node> nodes,UUID owner,UUID group,InterchangeLayout.Style style,int order,String name,
            UUID alignment,CrossSection profile,RoadGraph.Structure structure,DoubleFunction<Point3> positions,double from,double to,List<Double> junctions){
        var cuts=new TreeSet<Double>();cuts.add(from);cuts.add(to);cuts.addAll(junctions);
        for(double d=from+64;d<to;d+=64){boolean clear=true;for(double j:junctions)if(Math.abs(j-d)<64)clear=false;if(clear)cuts.add(d);}
        RoadGraph.Node first=null,last=null;double previous=from;
        for(double at:cuts){
            var point=positions.apply(at);boolean seam=junctions.stream().noneMatch(j->Math.abs(j-at)<.001);
            var node=nodes.computeIfAbsent(point,p->new RoadGraph.Node(UUID.randomUUID(),p,Map.of(),null,TrafficSignals.NONE,seam));
            if(first==null){first=node;last=node;continue;}
            var curve=RoadCurve.line(last.position(),node.position());
            var knots=List.of(new InterchangeLayout.Knot(last.position(),profile.width()),new InterchangeLayout.Knot(node.position(),profile.width()));
            var piece=new InterchangeLayout.Piece(group,style,order,name,knots,List.of(),(previous==from?1:0)|(at==to?2:0));
            var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,last.id(),node.id(),curve.out(),curve.in(),profile,5,structure)
                    .withAlignment(alignment).withPaintPhase(previous-from).withInterchange(piece);
            roads.add(new RoadGraph.Segment(last,node,edge));last=node;previous=at;
        }
        return List.of(first,last);
    }
    public static List<RoadGraph.Segment> connect(List<RoadGraph.Segment> source,UUID upperId,UUID lowerId,UUID owner,UUID group,InterchangeLayout.Style style,
            double firstLanding,double lastLanding,double preferredRun){
        return connect(source,upperId,lowerId,owner,group,style,firstLanding,lastLanding,preferredRun,false);
    }
    private static List<RoadGraph.Segment> connect(List<RoadGraph.Segment> source,UUID upperId,UUID lowerId,UUID owner,UUID group,InterchangeLayout.Style style,
            double firstLanding,double lastLanding,double preferredRun,boolean mirror){
        var roads=new ArrayList<>(DiamondCarriageways.prepare(source,upperId,lowerId,firstLanding,lastLanding,preferredRun,group));
        var upper=alignment(roads,upperId);var lower=alignment(roads,lowerId);
        if(firstLanding<4||lastLanding>lower.path().length()-4||firstLanding>lastLanding)
            throw new IllegalArgumentException("菱形匝道落点超出下层道路，请延长下层道路或缩小立交范围");
        var ramps=new ArrayList<RoadGraph.Segment>();var upperRamps=new ArrayList<RoadGraph.Segment>();
        var islands=new ArrayList<DiamondIslandPaint>();var upperIslands=new ArrayList<DiamondIslandPaint>();
        int order=8;
        var flows=mirror?List.of(CrossSection.Flow.REVERSE,CrossSection.Flow.FORWARD):List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE);
        for(int end:new int[]{-1,1})for(var flow:flows){
            double low=end<0?firstLanding:lastLanding;var lowerFrame=lower.path().station(low);
            var lowerProfile=lower.profileAt(low);var lowLane=landingLane(lowerProfile,flow);
            var lowPoint=lowerFrame.at(lowLane.center()).add(new Point3(0,lowLane.height(),0));
            double highProjection=Gantries.project(upper.path(),lowerFrame.center());
            var highNear=upper.path().station(highProjection);var lowerForward=RampMouths.tangent(lowerFrame);var highForward=RampMouths.tangent(highNear);
            boolean same=RampMouths.dot(lowerForward,highForward)>=0;
            var upperFlow=same?flow:opposite(flow);var highProfile=upper.profileAt(highProjection);var highLane=lane(highProfile,upperFlow,0);
            double run=Math.max(TrafficSignals.slowPath(highProfile)?300:48,Math.max(preferredRun,Math.abs(highNear.center().y()-lowPoint.y())*18));
            double sign=end*(same?1:-1),available=sign<0?highProjection-4:upper.path().length()-highProjection-4;
            run=Math.min(run,available);
            if(run<Math.max(48,Math.abs(highNear.center().y()-lowPoint.y())*12))
                throw new IllegalArgumentException("菱形匝道外侧缺少高架接坡空间，请延长上层道路或缩小路口检索范围");
            double high=highProjection+sign*run;var highFrame=upper.path().station(high);
            highProfile=upper.profileAt(high);highLane=lane(highProfile,upperFlow,0);
            int side=RampOptions.outerSide(highProfile,highLane);
            boolean direct=InterchangeLandings.direct(highProfile,highLane);
            boolean directLower=InterchangeLandings.direct(lowerProfile,lowLane);
            double mouth=InterchangeLayout.mainMouthLateral(highProfile,side,1,highProfile.width()/2,.25);
            var highPoint=highFrame.at(direct?highLane.center():side*mouth).add(new Point3(0,highLane.height(),0));
            if(highPoint.y()<=lowPoint.y()+1)throw new IllegalArgumentException("请选中上层高架和其正下方道路，两个主路需要有实际高差");
            var highSocket=socket(roads,upperId,high,highLane.id(),highPoint,direct?0:side);
            var lowSocket=socket(roads,lowerId,low,lowLane.id(),lowPoint,0);
            boolean down=(end<0)==(flow==CrossSection.Flow.FORWARD);
            var rampProfile=rampProfile(lowLane.width());
            var knots=new ArrayList<InterchangeLayout.Knot>();
            // Use the same real-pavement mouth as the other native interchanges.
            // The entire shallow descent follows the selected lower motor band;
            // no part of it reserves the outside through lane.
            int count=Math.max(32,(int)Math.ceil(highPoint.distance(lowPoint)/STEP));
            for(int i=0;i<=count;i++){
                double t=i/(double)count,y=smooth((t-.30)/.62);
                double topMeter=high+(highProjection-high)*t;var top=upper.path().station(topMeter);
                var topProfile=upper.profileAt(topMeter);var topLane=lane(topProfile,upperFlow,0);
                double groundMeter=Gantries.project(lower.path(),top.center());
                var groundFrame=lower.path().station(groundMeter);var groundLane=landingLane(lower.profileAt(groundMeter),flow);
                var groundPoint=groundFrame.at(groundLane.center()).add(new Point3(0,groundLane.height(),0));
                double growth=smooth(t*run/18);
                double width=.25+(rampProfile.width()-.25)*growth;
                double initial=InterchangeLayout.mainMouthLateral(topProfile,side,1,topProfile.width()/2,.25);
                boolean emergency=InterchangeLayout.mainMouthLateral(topProfile,side,1,1e6,.25)==1e6;
                double edge=emergency?initial:Math.abs(RampMouths.motorPaintEdge(topProfile,side));
                double inner=Math.max(edge-.2,Math.abs(RampMouths.motorEdge(topProfile,side)));
                double lateral=(initial-.125)*(1-growth)+inner*growth+width/2;
                var shared=top.at(side*lateral).add(new Point3(0,topLane.height(),0));
                var p=shared.mix(groundPoint,smooth((t-.10)/.20));
                p=new Point3(p.x(),shared.y()+(groundPoint.y()-shared.y())*y,p.z());
                if(direct){
                    // Rise along the upper lane, cross the outer bands at full height,
                    // then descend in the reserved lower lane outside the upper deck.
                    double lift=Math.max(HEADROOM+.1,InterchangeLandings.rise(highProfile,highLane));
                    double transition=smooth((t-.26)/.21);
                    var origin=top.at(topLane.center()).add(new Point3(0,topLane.height(),0));
                    var line=highPoint.add(RampMouths.tangent(highFrame).mul(-sign*t*run));
                    var shifted=line.mix(groundPoint,transition);
                    double crest=origin.y()+lift*smooth(t/.255);
                    p=new Point3(shifted.x(),crest+(groundPoint.y()-crest)*smooth((t-.46)/.54),shifted.z());
                    width=rampProfile.width()*(highLane.width()/lowLane.width()*(1-transition)+transition);
                }
                if(directLower){
                    // The surveyed lower road can curve through the landing.
                    // Keep the ramp on its tangent until the slab has risen.
                    var line=lowPoint.add(lowerForward.mul(end*(1-t)*run));
                    var straight=p.mix(line,smooth((t-.33)/.22));
                    p=new Point3(straight.x(),p.y(),straight.z());
                }
                if(i==0)p=highPoint;if(i==count)p=lowPoint;
                knots.add(new InterchangeLayout.Knot(p,width));
            }
            if(!down)Collections.reverse(knots);
            var a=down?highSocket:lowSocket;var b=down?lowSocket:highSocket;
            var first=knots.get(0).point();var last=knots.get(knots.size()-1).point();
            var piece=new InterchangeLayout.Piece(group,style,order++,"菱形匝道 · "+(end<0?"A":"B")+" · "+(down?"下高架":"上高架"),knots,List.of(),3);
            var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),first.mix(knots.get(1).point(),1./3),last.mix(knots.get(knots.size()-2).point(),1./3),rampProfile,5,RoadGraph.Structure.AUTO)
                    .withInterchange(piece);
            double length=piece.ribbon(a.position(),b.position(),rampProfile.width()).length();
            var shoulders=new ArrayList<LaneTapers.Span>();
            for(var band:rampProfile.bands())if(band.kind()==CrossSection.Kind.SHOULDER&&!direct)
                shoulders.add(new LaneTapers.Span(UUID.randomUUID(),band.id(),LaneTapers.SHOULDER_EDGE,
                        down?length*.10:length*.90,down?length*.30:length*.70,0,1,1,1,false,0,1));
            if(direct)for(var band:rampProfile.bands())if(band.kind()==CrossSection.Kind.SHOULDER)
                shoulders.add(new LaneTapers.Span(UUID.randomUUID(),band.id(),LaneTapers.SHOULDER_EDGE,0,length,0,1,1,1,false,1,1));
            edge=edge.withTapers(shoulders);
            var ramp=new RoadGraph.Segment(a,b,edge);var pieces=RoadJunctions.workSections(ramp,64);ramps.addAll(pieces);if(direct)upperRamps.addAll(pieces);
            islands.addAll(DiamondIslandPaint.survey(pieces,lower,flow,PLANTING_MIN,HEADROOM));
            if(direct)for(var island:DiamondIslandPaint.survey(pieces,upper,upperFlow,PLANTING_MIN,HEADROOM))
                if(Math.abs(island.lowEnd()-high)<run/2)upperIslands.add(island);
        }
        roads.addAll(ramps);
        var result=new ArrayList<>(reserveGround(roads,lowerId,ramps,group,islands));
        result.sort(Comparator.comparingInt((RoadGraph.Segment s)->s.edge().interchange()==null?-1:s.edge().interchange().order())
                .thenComparing(s->s.edge().alignment()).thenComparingDouble(s->s.edge().paintPhase()));
        boolean slow=roads.stream().anyMatch(r->TrafficSignals.slowPath(r.edge().profile()));
        if(!upperRamps.isEmpty()){
            result=new ArrayList<>(reserveGround(result,upperId,upperRamps,group,upperIslands));
        }
        var prepared=List.copyOf(result);
        if(slow)InterchangeLandings.verify(prepared);
        return DiamondCarriageways.trimJunctions(prepared,group);
    }
    private static CrossSection.Flow opposite(CrossSection.Flow flow){return flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;}
    static CrossSection rampProfile(double laneWidth){
        var standard=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var bands=standard.bands().stream().map(b->b.kind()==CrossSection.Kind.MOTOR?
                new CrossSection.Band(b.id(),b.kind(),b.direction(),laneWidth,b.height(),b.material(),b.planting(),b.spacing(),b.tactile()):b).toList();
        return new CrossSection(standard.id(),standard.version(),bands,standard.dashedCenter(),standard.markings(),standard.roadClass(),standard.medianConversion(),standard.lighting(),standard.bridge(),standard.speedLimit(),standard.roadName());
    }
    static LaneTapers.Lane landingLane(CrossSection profile,CrossSection.Flow flow){
        var outside=lane(profile,flow,0);
        return InterchangeLandings.direct(profile,outside)?outside:lane(profile,flow,1);
    }
    public static LaneTapers.Lane lane(CrossSection profile,CrossSection.Flow flow,int fromOutside){
        var slots=LaneTapers.lanes(profile).stream().filter(l->l.flow()==flow).toList();
        int sign=slots.isEmpty()?1:RampOptions.outerSide(profile,slots.get(0));
        var lanes=slots.stream().sorted(Comparator.comparingDouble((LaneTapers.Lane l)->sign*l.center()).reversed()).toList();
        if(lanes.size()<=fromOutside)throw new IllegalArgumentException("下层道路每向至少需要两条机动车道，匝道落点为最外侧第二车道");
        return lanes.get(fromOutside);
    }
    public static RampMouths.Alignment alignment(List<RoadGraph.Segment> roads,UUID alignment){
        return RampMouths.layout(roads.stream().filter(r->r.edge().alignment().equals(alignment)).toList()).alignments().stream()
                .max(Comparator.comparingDouble(a->a.path().length())).orElseThrow(()->new IllegalArgumentException("所选主路没有连续路径"));
    }
    /** Split a real host at its lane landing and give the ramp a stable lane socket, independent of work-section cuts. */
    static RoadGraph.Node socket(List<RoadGraph.Segment> roads,UUID alignment,double station,String lane,Point3 point,int side){
        var path=alignment(roads,alignment);var host=path.owner(station);double local=path.localMeter(station),length=host.ribbon().length();
        RoadGraph.Node seam;
        if(local<1e-5)seam=host.start();else if(local>length-1e-5)seam=host.end();else{
            var parts=RoadJunctions.splitAtMeters(host,local);roads.remove(host);roads.addAll(parts);seam=parts.get(0).end();
        }
        var ports=new ArrayList<UUID>();
        for(var road:roads)if(road.edge().alignment().equals(alignment)){
            if(road.start().id().equals(seam.id()))ports.add(road.edge().startPort());
            if(road.end().id().equals(seam.id()))ports.add(road.edge().endPort());
        }
        if(ports.isEmpty())throw new IllegalStateException("菱形匝道宿主接点不存在");
        var profile=host.edge().profile();var motor=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(lane)).findFirst().orElseThrow();
        boolean crossing=side!=0&&SlowCrossings.requires(profile,motor);
        return new RoadGraph.Node(UUID.randomUUID(),point,Map.of(),new RoadGraph.LaneSocket(seam.id(),lane,ports.get(0),ports.get(ports.size()-1),side,null,crossing));
    }
    private static double smooth(double f){f=Math.max(0,Math.min(1,f));return f*f*(3-2*f);}
    private record Cover(double from,double to,List<Point3> footprint){}
    /** Reserve only the shallow part of each ramp, retaining the lower road outside its real footprint. */
    static List<RoadGraph.Segment> reserveGround(List<RoadGraph.Segment> roads,UUID lowerId,List<RoadGraph.Segment> ramps,UUID group,List<DiamondIslandPaint> islands){
        var alignment=alignment(roads,lowerId);var offsets=new HashMap<UUID,Double>();
        for(int i=0;i<alignment.pieces().size();i++)offsets.put(alignment.pieces().get(i).edge().id(),alignment.offsets().get(i));
        // Each cut of this host surveys the same immutable ramp paths.
        var paths=new IdentityHashMap<RoadGraph.Segment,RoadRibbon>();
        var out=new ArrayList<RoadGraph.Segment>();
        for(var road:roads){
            if(!road.edge().alignment().equals(lowerId)){out.add(road);continue;}
            var raw=road.ribbon();var covers=new ArrayList<Cover>();
            for(var ramp:ramps){
                var path=paths.computeIfAbsent(ramp,RoadGraph.Segment::ribbon);
                var pb=RampMouths.project(raw,path.stations().get(0).center());
                for(int i=1;i<path.stations().size();i++){
                    var a=path.stations().get(i-1);var b=path.stations().get(i);var pa=pb;pb=RampMouths.project(raw,b.center());
                    double ga=a.center().y()-pa.station().center().y(),gb=b.center().y()-pb.station().center().y();
                    // The ramp owns its coplanar landing too. Leaving the last
                    // centimetres of host pavement underneath a descending slab
                    // creates a real thickness overlap even when its top looks level.
                    if(Math.min(ga,gb)>=HEADROOM||Math.max(ga,gb)<-1e-6)continue;
                    if(Math.max(pa.distance(),pb.distance())>road.edge().profile().width()/2+8)continue;
                    var tangent=RampMouths.tangent(pa.station());
                    double alongA=RampMouths.dot(a.center().sub(pa.station().center()),tangent),alongB=RampMouths.dot(b.center().sub(pb.station().center()),tangent);
                    if(pa.station().length()<1e-7&&pb.station().length()<1e-7&&alongA<-.1&&alongB<-.1
                            ||pa.station().length()>raw.length()-1e-7&&pb.station().length()>raw.length()-1e-7&&alongA>.1&&alongB>.1)continue;
                    double half=ramp.edge().profile().width()/2;
                    var footprint=List.of(a.at(-half),a.at(half),b.at(half),b.at(-half));
                    double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
                    for(var point:footprint){double at=RampMouths.project(raw,point).station().length();lo=Math.min(lo,at);hi=Math.max(hi,at);}
                    if(hi-lo<1e-9)continue;
                    covers.add(new Cover(Math.max(0,lo),Math.min(raw.length(),hi),footprint));
                }
            }
            double offset=offsets.get(road.edge().id());
            var paint=islands.stream().filter(s->s.affects(offset,raw.length())).toList();
            if(covers.isEmpty()&&paint.isEmpty()){out.add(road);continue;}
            if(road.edge().form()!=null&&!road.edge().form().group().equals(group)){
                // A neighbouring access can already own the pavement on the approach.
                // Only the actual ramp reservation requires an exclusive surface.
                if(covers.isEmpty()||ForceBuild.enabled()){out.add(road);continue;}
                throw new IllegalArgumentException("菱形匝道浅坡与下层道路已有接入设施范围重叠，请调整立交范围或选择其他路口");
            }
            var ticks=new TreeSet<Double>();for(var row:raw.stations())ticks.add(row.length());
            // Every projected ramp triangle used to split *all* the host bands,
            // walls and stripes. Keep the host's survey and intersect each mask
            // locally in XZ, including masks wholly inside a single survey strip.
            for(double d=STEP;d<raw.length();d+=STEP)ticks.add(d);
            var rows=new ArrayList<RoadRibbon.Station>();
            for(double tick:ticks)if(rows.isEmpty()||tick-rows.get(rows.size()-1).length()>1e-9)rows.add(raw.station(tick));
            if(rows.get(rows.size()-1).length()<raw.length())rows.set(rows.size()-1,raw.station(raw.length()));
            var path=new RoadRibbon(rows,raw.cycleSpans(),raw.curbRamps(),raw.branchSideAtStart(),raw.branchSideAtEnd(),raw.plainPavement(),raw.crossingPaintGaps());
            var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
            var planting=new HashMap<Integer,List<RoadEnvelope.Deck>>();
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1);var b=rows.get(i);
                var plane=new RoadEnvelope.Deck(a.at(0),a.at(1),b.at(1),0,i);
                for(var cover:covers)if(b.length()>cover.from()-1e-8&&a.length()<cover.to()+1e-8){
                    var list=masks.computeIfAbsent(i,k->new ArrayList<>());
                    // A survey strip can straddle the headroom threshold. Reserve exactly the
                    // low footprint, so pavement meets the planter at the same contour.
                    var shallow=heightRange(cover.footprint(),plane,Double.NEGATIVE_INFINITY,HEADROOM);
                    var flat=shallow.stream().map(p->new Point3(p.x(),plane.yAt(p),p.z())).toList();
                    for(int j=2;j<flat.size();j++)
                        list.add(new RoadEnvelope.Deck(flat.get(0),flat.get(j-1),flat.get(j),0,i));
                    // Only the reserved shallow-ramp slot becomes a low planted
                    // bed. Keep the landing and every full-height road opening
                    // clear; this is not a fill below the elevated main road.
                    var green=heightRange(cover.footprint(),plane,PLANTING_MIN,HEADROOM);
                    for(int j=2;j<green.size();j++){
                        var p=green.get(0);var q=green.get(j-1);var r=green.get(j);
                        planting.computeIfAbsent(i,k->new ArrayList<>()).add(new RoadEnvelope.Deck(
                                p,q,r,0,i));
                    }
                }
            }
            var stripes=new ArrayList<>(RoadPaint.strips(road,path,path));
            for(var island:paint)island.apply(stripes,road,path,offset);
            var form=DiamondCarriageways.surface(road,path,group,masks,stripes);
            form=DiamondCarriageways.planting(form,road,path,planting);
            out.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(form)));
        }
        return List.copyOf(out);
    }
    private static List<Point3> heightRange(List<Point3> source,RoadEnvelope.Deck ground,double low,double high){
        var points=source;
        for(int side:new int[]{1,-1}){
            double limit=side>0?low:high;var result=new ArrayList<Point3>();
            if(points.isEmpty())return List.of();
            var previous=points.get(points.size()-1);double before=side*(previous.y()-ground.yAt(previous)-limit);
            for(var point:points){
                double now=side*(point.y()-ground.yAt(point)-limit);
                if((before>=0)!=(now>=0))result.add(previous.mix(point,before/(before-now)));
                if(now>=0)result.add(point);previous=point;before=now;
            }
            points=result;
        }
        return points;
    }
    private DiamondLayout(){}
}
